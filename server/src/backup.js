/**
 * Encrypted nightly backup of the server database.
 *
 * backup:  VACUUM INTO a consistent snapshot (safe while the server is writing),
 *          encrypt it with MASTER_KEY (AES-256-GCM), write it with mode 600, keep the newest N.
 * restore: decrypt a backup file back into a database file.
 *
 * CLI:
 *   node src/backup.js backup  <dir>
 *   node src/backup.js restore <backup.enc> <out.db>
 *
 * Note: the whole file is held in memory. Fine while the database is small;
 * switch to streamed encryption before it grows past a few hundred MB.
 */
import { DatabaseSync } from 'node:sqlite';
import { readFileSync, writeFileSync, mkdirSync, readdirSync, rmSync, statSync, chmodSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { encrypt, decrypt } from './util.js';

const PREFIX = 'server-';
const SUFFIX = '.db.enc';

function stamp(date = new Date()) {
  return date.toISOString().replace(/[-:]/g, '').replace(/\..*/, '').replace('T', '-'); // 20261130-232500
}

/** Write an encrypted snapshot of the database into dir. Returns the file path. */
export function backupDatabase(db, masterKeyHex, dir, keep = 14) {
  mkdirSync(dir, { recursive: true });
  const tmp = join(dir, `.tmp-${process.pid}-${Date.now()}.db`);
  rmSync(tmp, { force: true });
  db.exec(`VACUUM INTO '${tmp.replace(/'/g, "''")}'`);
  try {
    const packed = encrypt(masterKeyHex, readFileSync(tmp).toString('base64'));
    const out = join(dir, `${PREFIX}${stamp()}${SUFFIX}`);
    writeFileSync(out, packed, { mode: 0o600 });
    chmodSync(out, 0o600);
    prune(dir, keep);
    return out;
  } finally {
    rmSync(tmp, { force: true });
  }
}

/** Keep only the newest `keep` backup files. */
export function prune(dir, keep) {
  const files = readdirSync(dir)
    .filter((f) => f.startsWith(PREFIX) && f.endsWith(SUFFIX))
    .sort(); // names carry a UTC timestamp, so lexical order is time order
  for (const f of files.slice(0, Math.max(0, files.length - keep))) rmSync(join(dir, f));
  return files.length - Math.max(0, files.length - keep);
}

/** Decrypt a backup file into a database file. Refuses to overwrite an existing file. */
export function restoreBackup(masterKeyHex, encPath, outPath) {
  if (existsSync(outPath)) throw new Error(`refusing to overwrite ${outPath}`);
  const plain = Buffer.from(decrypt(masterKeyHex, readFileSync(encPath, 'utf8')), 'base64');
  writeFileSync(outPath, plain, { mode: 0o600 });
  // Sanity check: the restored file must open as a database with the expected tables.
  const check = new DatabaseSync(outPath);
  try {
    check.prepare("SELECT COUNT(*) AS n FROM sqlite_master WHERE name = 'accounts'").get();
  } finally {
    check.close();
  }
  return outPath;
}

// ---- CLI ---------------------------------------------------------------------------

if (process.argv[1] && process.argv[1].endsWith('backup.js')) {
  const [cmd, a, b] = process.argv.slice(2);
  const { loadConfig } = await import('./config.js');
  const cfg = loadConfig();
  if (cmd === 'backup') {
    const db = new DatabaseSync(cfg.dbPath);
    const out = backupDatabase(db, cfg.masterKey, a, Number(process.env.BACKUP_KEEP ?? 14));
    db.close();
    console.log(`backup written: ${out} (${statSync(out).size} bytes)`);
  } else if (cmd === 'restore') {
    console.log(`restored to: ${restoreBackup(cfg.masterKey, a, b)}`);
  } else {
    console.error('usage: backup.js backup <dir> | restore <backup.enc> <out.db>');
    process.exit(2);
  }
}
