import { DatabaseSync } from 'node:sqlite';
import { mkdirSync } from 'node:fs';
import { dirname } from 'node:path';

const SCHEMA = `
CREATE TABLE IF NOT EXISTS accounts (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  email TEXT NOT NULL UNIQUE,
  phone TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  full_name TEXT,
  network_name TEXT,
  created_at TEXT NOT NULL,
  disabled INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS devices (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
  client_id TEXT NOT NULL,
  name TEXT NOT NULL,
  token_hash TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL,
  last_seen TEXT NOT NULL,
  UNIQUE (account_id, client_id)
);
-- A licence authorises the account. The serial column preserves legacy records.
CREATE TABLE IF NOT EXISTS licences (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
  serial TEXT UNIQUE,
  plan TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'active',
  starts_at TEXT NOT NULL,
  expires_at TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS licences_account ON licences(account_id);
CREATE TABLE IF NOT EXISTS vpn_peers (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
  public_key TEXT NOT NULL UNIQUE,
  tunnel_ip TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS routers (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
  name TEXT NOT NULL,
  tunnel_index INTEGER NOT NULL UNIQUE,
  tunnel_ip TEXT NOT NULL UNIQUE,
  public_key TEXT,
  enroll_hash TEXT,
  enroll_expires TEXT,
  enrolled_at TEXT,
  api_user TEXT,
  api_password_enc TEXT,
  api_port INTEGER NOT NULL DEFAULT 443,
  api_scheme TEXT NOT NULL DEFAULT 'https',
  last_seen TEXT,
  latency_ms INTEGER,
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS owners (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  email TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  totp_secret_enc TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS owner_sessions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_id INTEGER NOT NULL REFERENCES owners(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL,
  expires_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS web_sessions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL,
  expires_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS metrics (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  router_id INTEGER NOT NULL REFERENCES routers(id) ON DELETE CASCADE,
  at TEXT NOT NULL,
  online INTEGER NOT NULL,
  latency_ms INTEGER,
  clients INTEGER,
  error TEXT
);
CREATE INDEX IF NOT EXISTS metrics_router_at ON metrics(router_id, at);
CREATE TABLE IF NOT EXISTS audit (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at TEXT NOT NULL,
  account_id INTEGER,
  actor TEXT NOT NULL,
  action TEXT NOT NULL,
  detail TEXT
);
`;

export function openDb(path) {
  if (path !== ':memory:') mkdirSync(dirname(path), { recursive: true });
  const db = new DatabaseSync(path);
  db.exec('PRAGMA journal_mode = WAL; PRAGMA foreign_keys = ON;');
  db.exec(SCHEMA);
  // Databases created before these columns existed get them added in place.
  const cols = db.prepare('PRAGMA table_info(accounts)').all().map((c) => c.name);
  if (!cols.includes('full_name')) db.exec('ALTER TABLE accounts ADD COLUMN full_name TEXT');
  if (!cols.includes('network_name')) db.exec('ALTER TABLE accounts ADD COLUMN network_name TEXT');
  // Accounts created by the owner are active at once. Self sign-ups stay pending until the owner activates them.
  const acc2 = db.prepare('PRAGMA table_info(accounts)').all().map((c) => c.name);
  if (!acc2.includes('activated_at')) {
    db.exec('ALTER TABLE accounts ADD COLUMN activated_at TEXT');
    db.exec('UPDATE accounts SET activated_at = created_at');
  }
  // The old account-keyed licences table is dropped: the server has no production data yet.
  db.exec('DROP TABLE IF EXISTS licenses');
  // Licences created before this stopped requiring a serial up front: rebuild the table so `serial`
  // is nullable (SQLite cannot drop a NOT NULL constraint in place).
  const licCol = db.prepare('PRAGMA table_info(licences)').all().find((c) => c.name === 'serial');
  if (licCol && licCol.notnull) {
    db.exec(`
      CREATE TABLE licences_new (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
        serial TEXT UNIQUE,
        plan TEXT NOT NULL,
        status TEXT NOT NULL DEFAULT 'active',
        starts_at TEXT NOT NULL,
        expires_at TEXT NOT NULL,
        created_at TEXT NOT NULL
      );
      INSERT INTO licences_new (id, account_id, serial, plan, status, starts_at, expires_at, created_at)
        SELECT id, account_id, serial, plan, status, starts_at, expires_at, created_at FROM licences;
      DROP TABLE licences;
      ALTER TABLE licences_new RENAME TO licences;
      CREATE INDEX IF NOT EXISTS licences_account ON licences(account_id);
    `);
  }
  const rcols = db.prepare('PRAGMA table_info(routers)').all().map((c) => c.name);
  if (!rcols.includes('api_fingerprint')) db.exec('ALTER TABLE routers ADD COLUMN api_fingerprint TEXT');
  if (!rcols.includes('serial')) db.exec('ALTER TABLE routers ADD COLUMN serial TEXT');
  db.exec('CREATE UNIQUE INDEX IF NOT EXISTS routers_serial ON routers(serial)');
  // Long-term router token (hashed), issued at enrollment; the router uses it for heartbeats after the enroll token expires.
  if (!rcols.includes('router_token_hash') && !db.prepare('PRAGMA table_info(routers)').all().some((c) => c.name === 'router_token_hash')) {
    db.exec('ALTER TABLE routers ADD COLUMN router_token_hash TEXT');
  }
  const mcols = db.prepare('PRAGMA table_info(metrics)').all().map((c) => c.name);
  if (!mcols.includes('cpu')) db.exec('ALTER TABLE metrics ADD COLUMN cpu INTEGER');
  if (!mcols.includes('mem_free_kb')) db.exec('ALTER TABLE metrics ADD COLUMN mem_free_kb INTEGER');
  if (!mcols.includes('mem_total_kb')) db.exec('ALTER TABLE metrics ADD COLUMN mem_total_kb INTEGER');
  db.exec('CREATE INDEX IF NOT EXISTS metrics_router_latest ON metrics(router_id, id)');
  return db;
}
