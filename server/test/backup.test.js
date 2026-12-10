/**
 * Backup round trip: snapshot a live database, encrypt, restore, and compare contents.
 * Run: node --test test/backup.test.js
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, readFileSync, rmSync, existsSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { openDb } from '../src/db.js';
import { backupDatabase, restoreBackup, prune } from '../src/backup.js';

const KEY = 'c'.repeat(64);

function seed(path) {
  const db = openDb(path);
  db.prepare("INSERT INTO accounts (email, phone, password_hash, full_name, network_name, created_at, activated_at) VALUES ('a@x.com', '963933000001', 'h', 'A', 'N', '2026-11-30T00:00:00Z', '2026-11-30T00:00:00Z')").run();
  return db;
}

test('backup is encrypted, restores to identical data, and leaves no plaintext behind', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bk-'));
  try {
    const dbPath = join(dir, 'live.db');
    const db = seed(dbPath);
    const file = backupDatabase(db, KEY, join(dir, 'bk'));
    db.close();

    const raw = readFileSync(file, 'utf8');
    assert.ok(!raw.includes('SQLite format'), 'backup must not contain plaintext database bytes');
    assert.ok(!raw.includes('a@x.com'), 'backup must not contain plaintext data');
    assert.ok(!readdirSync(join(dir, 'bk')).some((f) => f.startsWith('.tmp')), 'temporary snapshot must be removed');

    const out = join(dir, 'restored.db');
    restoreBackup(KEY, file, out);
    const r = new DatabaseSync(out);
    const row = r.prepare('SELECT email FROM accounts').get();
    r.close();
    assert.equal(row.email, 'a@x.com');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('restore with the wrong key fails', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bk-'));
  try {
    const db = seed(join(dir, 'live.db'));
    const file = backupDatabase(db, KEY, join(dir, 'bk'));
    db.close();
    assert.throws(() => restoreBackup('d'.repeat(64), file, join(dir, 'x.db')));
    assert.equal(existsSync(join(dir, 'x.db')), false);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('restore refuses to overwrite an existing file', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bk-'));
  try {
    const db = seed(join(dir, 'live.db'));
    const file = backupDatabase(db, KEY, join(dir, 'bk'));
    db.close();
    assert.throws(() => restoreBackup(KEY, file, join(dir, 'live.db')), /refusing to overwrite/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('prune keeps only the newest backups', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bk-'));
  try {
    const names = ['20261101-000000', '20261102-000000', '20261103-000000', '20261104-000000'];
    for (const n of names) writeFileSync(join(dir, `server-${n}.db.enc`), 'x');
    const removed = prune(dir, 2);
    assert.equal(removed, 2);
    assert.deepEqual(readdirSync(dir).sort(), ['server-20261103-000000.db.enc', 'server-20261104-000000.db.enc']);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
