/**
 * Owner panel: a separate login for the app owner (not clients), protected by password + TOTP,
 * with a server-side session cookie. Every change is written to the audit log under the owner's email.
 *
 * Create the owner (prints the two-factor secret once, to add to an authenticator app):
 *   OWNER_PASSWORD='...' MASTER_KEY=... node src/owner.js create owner@example.com
 */
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { randomBytes } from 'node:crypto';
import { hashPassword, verifyPassword, sha256, nowIso, normalizeEmail, normalizePhone, cleanName, Limiter, encrypt, decrypt } from './util.js';
import { newSecret, verifyTotp, otpauthUri } from './totp.js';

const here = dirname(fileURLToPath(import.meta.url));
const UI_DIR = join(here, 'owner-ui');
const SESSION_HOURS = 12;
const COOKIE = 'owner_sid';

const HEADERS_HTML = {
  'Content-Type': 'text/html; charset=utf-8',
  'Content-Security-Policy': "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Referrer-Policy': 'no-referrer',
  'Cache-Control': 'no-store',
};

function send(res, status, body, headers = {}) {
  const payload = typeof body === 'string' ? body : JSON.stringify(body);
  const type = typeof body === 'string' ? 'text/plain; charset=utf-8' : 'application/json';
  res.writeHead(status, { 'Content-Type': type, 'Content-Length': Buffer.byteLength(payload), 'Cache-Control': 'no-store', ...headers });
  res.end(payload);
}
const fail = (res, status, msg) => send(res, status, { error: msg });

function readJson(req, maxBytes = 65536) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (c) => { total += c.length; if (total > maxBytes) reject(new Error('body too large')); else chunks.push(c); });
    req.on('end', () => { try { resolve(JSON.parse(Buffer.concat(chunks).toString() || '{}')); } catch { resolve({}); } });
    req.on('error', reject);
  });
}

function cookieValue(req, name) {
  const raw = req.headers.cookie ?? '';
  for (const part of raw.split(';')) {
    const [k, ...v] = part.trim().split('=');
    if (k === name) return v.join('=');
  }
  return null;
}

/** Create an owner with a password and a fresh TOTP secret. Returns the secret (show once). */
export function createOwner(db, cfg, email, password) {
  const e = normalizeEmail(email);
  if (!e) throw new Error('invalid email');
  if (password.length < Math.max(12, cfg.minPassword)) throw new Error('owner password must be at least 12 characters');
  if (db.prepare('SELECT id FROM owners WHERE email = ?').get(e)) throw new Error('owner already exists');
  const secret = newSecret();
  db.prepare('INSERT INTO owners (email, password_hash, totp_secret_enc, created_at) VALUES (?, ?, ?, ?)')
    .run(e, hashPassword(password), encrypt(cfg.masterKey, secret), nowIso());
  return { secret, uri: otpauthUri(secret, e) };
}

export function createOwnerRoutes(db, cfg, wgAdapter) {
  const limiter = new Limiter(cfg.loginPerMinute, 60_000);
  const secure = process.env.NODE_ENV === 'production' ? '; Secure' : '';

  function session(req) {
    const raw = cookieValue(req, COOKIE);
    if (!raw) return null;
    const row = db.prepare('SELECT s.id, s.expires_at, o.email, o.id AS owner_id FROM owner_sessions s JOIN owners o ON o.id = s.owner_id WHERE s.token_hash = ?').get(sha256(raw));
    if (!row || Date.parse(row.expires_at) < Date.now()) return null;
    return row;
  }

  // accountId ties the entry to a client, so the client can see what the owner did on its account.
  function audit(accountId, actor, action, detail) {
    db.prepare('INSERT INTO audit (at, account_id, actor, action, detail) VALUES (?, ?, ?, ?, ?)').run(nowIso(), accountId ?? null, actor, action, detail ?? null);
  }

  function accountIdOf(parts, i) { return Number(parts[i]); }

  // Password, then TOTP. Sets the owner session cookie and sends the response.
  async function loginWithBody(req, res, body) {
      const ip = req.socket.remoteAddress ?? 'unknown';
      if (limiter.blocked(ip)) return fail(res, 429, 'too many attempts'), true;
      const owner = db.prepare('SELECT * FROM owners WHERE email = ?').get(normalizeEmail(body.email) ?? '');
      const pass = String(body.password ?? '');
      // Always run the password check to avoid a timing oracle on the email.
      const passOk = verifyPassword(pass, owner?.password_hash ?? hashPassword('dummy-owner'));
      if (!owner || !passOk) { limiter.hit(ip); return fail(res, 401, 'invalid credentials'), true; }
      const secret = decrypt(cfg.masterKey, owner.totp_secret_enc);
      if (!verifyTotp(secret, body.code)) { limiter.hit(ip); return fail(res, 401, 'invalid credentials'), true; }
      limiter.clear(ip);
      const raw = randomBytes(32).toString('base64url');
      const expires = new Date(Date.now() + SESSION_HOURS * 3600_000).toISOString();
      db.prepare('INSERT INTO owner_sessions (owner_id, token_hash, created_at, expires_at) VALUES (?, ?, ?, ?)').run(owner.id, sha256(raw), nowIso(), expires);
      audit(null, `owner:${owner.email}`, 'owner.login', ip);
      send(res, 200, { role: 'owner', email: owner.email, expires_at: expires }, {
        'Set-Cookie': `${COOKIE}=${raw}; Path=/owner; HttpOnly; SameSite=Strict; Max-Age=${SESSION_HOURS * 3600}${secure}`,
      });
      return true;
  }

  /** Returns true when the request was handled. */
  async function handleOwner(req, res, parts, method) {
    if (parts[0] !== 'owner') return false;

    // ---- static UI ----------------------------------------------------------------
    if (method === 'GET' && parts.length === 1) {
      res.writeHead(200, HEADERS_HTML);
      res.end(readFileSync(join(UI_DIR, 'index.html')));
      return true;
    }
    if (method === 'GET' && parts.length === 2 && parts[1] === 'app.js') {
      res.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' });
      res.end(readFileSync(join(UI_DIR, 'app.js')));
      return true;
    }
    if (parts[1] !== 'api') return false;

    // ---- login: password, then TOTP. Two-factor is mandatory. ---------------------
    if (method === 'POST' && parts[2] === 'login') {
      return loginWithBody(req, res, await readJson(req)), true;
    }

    // Everything below needs a valid session.
    const s = session(req);
    if (!s) return fail(res, 401, 'sign in required'), true;
    const actor = `owner:${s.email}`;

    if (method === 'POST' && parts[2] === 'logout') {
      db.prepare('DELETE FROM owner_sessions WHERE token_hash = ?').run(sha256(cookieValue(req, COOKIE)));
      audit(null, actor, 'owner.logout', null);
      send(res, 200, { message: 'signed out' }, { 'Set-Cookie': `${COOKIE}=; Path=/owner; HttpOnly; SameSite=Strict; Max-Age=0${secure}` });
      return true;
    }
    if (method === 'GET' && parts[2] === 'me') {
      send(res, 200, { email: s.email, expires_at: s.expires_at });
      return true;
    }

    if (method === 'GET' && parts[2] === 'accounts' && parts.length === 3) {
      const rows = db.prepare(`
        SELECT a.id, a.email, a.phone, a.full_name, a.network_name, a.created_at, a.disabled, a.activated_at
        FROM accounts a ORDER BY a.id DESC LIMIT 300
      `).all();
      const lic = db.prepare('SELECT id, account_id, serial, plan, status, expires_at FROM licences ORDER BY id').all();
      const byAcc = new Map();
      for (const l of lic) {
        if (!byAcc.has(l.account_id)) byAcc.set(l.account_id, []);
        byAcc.get(l.account_id).push(l);
      }
      const now = Date.now();
      send(res, 200, rows.map((a) => ({
        ...a,
        licences: (byAcc.get(a.id) ?? []).map((l) => ({ ...l, active: l.status === 'active' && Date.parse(l.expires_at) > now })),
      })));
      return true;
    }

    if (method === 'POST' && parts[2] === 'accounts' && parts.length === 3) {
      const body = await readJson(req);
      const email = normalizeEmail(body.email);
      const phone = normalizePhone(body.phone);
      const fullName = cleanName(body.full_name ?? '', 80);
      const networkName = cleanName(body.network_name ?? '', 80);
      const pass = String(body.password ?? '');
      if (!email) return fail(res, 400, 'invalid email'), true;
      if (!phone) return fail(res, 400, 'invalid phone (include country code, no leading zero)'), true;
      if (!fullName || !networkName) return fail(res, 400, 'name and network name are required'), true;
      if (pass.length < cfg.minPassword) return fail(res, 400, `password must be at least ${cfg.minPassword} characters`), true;
      if (db.prepare('SELECT id FROM accounts WHERE email = ? OR phone = ?').get(email, phone)) return fail(res, 409, 'email or phone already registered'), true;
      const id = Number(db.prepare('INSERT INTO accounts (email, phone, password_hash, full_name, network_name, created_at, activated_at) VALUES (?, ?, ?, ?, ?, ?, ?)')
        .run(email, phone, hashPassword(pass), fullName, networkName, nowIso(), nowIso()).lastInsertRowid);
      audit(id, actor, 'account.create', networkName);
      send(res, 200, { id });
      return true;
    }

    // Grants an account licence independent of its registered routers.
    if (method === 'POST' && parts[2] === 'accounts' && parts[4] === 'licences') {
      const accountId = accountIdOf(parts, 3);
      if (!db.prepare('SELECT id FROM accounts WHERE id = ?').get(accountId)) return fail(res, 404, 'account not found'), true;
      const body = await readJson(req);
      const days = Number(body.days ?? cfg.trialDays);
      if (!Number.isInteger(days) || days < 0 || days > 3650) return fail(res, 400, 'days must be 0 to 3650'), true;
      const now = nowIso();
      const expires = new Date(Date.now() + days * 86_400_000).toISOString();
      const id = Number(db.prepare("INSERT INTO licences (account_id, serial, plan, status, starts_at, expires_at, created_at) VALUES (?, NULL, 'trial', 'active', ?, ?, ?)")
        .run(accountId, now, expires, now).lastInsertRowid);
      audit(accountId, actor, 'licence.create', `+${days}d`);
      send(res, 200, { id, expires_at: expires });
      return true;
    }

    if (method === 'POST' && parts[2] === 'licences' && parts[4] === 'extend') {
      const lic = db.prepare('SELECT * FROM licences WHERE id = ?').get(Number(parts[3]));
      if (!lic) return fail(res, 404, 'licence not found'), true;
      const body = await readJson(req);
      const days = Number(body.days);
      if (!Number.isInteger(days) || days <= 0 || days > 3650) return fail(res, 400, 'days must be 1 to 3650'), true;
      const base = Math.max(Date.now(), Date.parse(lic.expires_at));
      const expires = new Date(base + days * 86_400_000).toISOString();
      db.prepare("UPDATE licences SET expires_at = ?, status = 'active' WHERE id = ?").run(expires, lic.id);
      audit(lic.account_id, actor, 'licence.extend', `${lic.serial ?? 'no router yet'} +${days}`);
      send(res, 200, { id: lic.id, expires_at: expires });
      return true;
    }

    if (method === 'POST' && parts[2] === 'accounts' && parts[4] === 'password') {
      const accountId = accountIdOf(parts, 3);
      const body = await readJson(req);
      const pass = String(body.password ?? '');
      if (pass.length < cfg.minPassword) return fail(res, 400, `password must be at least ${cfg.minPassword} characters`), true;
      const r = db.prepare('UPDATE accounts SET password_hash = ? WHERE id = ?').run(hashPassword(pass), accountId);
      if (!r.changes) return fail(res, 404, 'account not found'), true;
      // Sign the client out everywhere after a password reset.
      db.prepare('DELETE FROM devices WHERE account_id = ?').run(accountId);
      audit(accountId, actor, 'account.password_reset', 'password reset by owner');
      send(res, 200, { message: 'password changed; the client is signed out on all devices' });
      return true;
    }

    if (method === 'POST' && parts[2] === 'accounts' && parts[4] === 'activate') {
      const accountId = accountIdOf(parts, 3);
      const acc = db.prepare('SELECT id, activated_at FROM accounts WHERE id = ?').get(accountId);
      if (!acc) return fail(res, 404, 'account not found'), true;
      if (!acc.activated_at) {
        db.prepare('UPDATE accounts SET activated_at = ? WHERE id = ?').run(nowIso(), accountId);
        audit(accountId, actor, 'account.activate', null);
      }
      send(res, 200, { id: accountId, activated: true });
      return true;
    }

    if (method === 'POST' && parts[2] === 'accounts' && parts[4] === 'disabled') {
      const accountId = accountIdOf(parts, 3);
      const body = await readJson(req);
      const disabled = body.disabled ? 1 : 0;
      const r = db.prepare('UPDATE accounts SET disabled = ? WHERE id = ?').run(disabled, accountId);
      if (!r.changes) return fail(res, 404, 'account not found'), true;
      audit(accountId, actor, disabled ? 'account.disable' : 'account.enable', null);
      send(res, 200, { id: accountId, disabled: !!disabled });
      return true;
    }

    if (method === 'GET' && parts[2] === 'routers' && parts.length === 3) {
      const rows = db.prepare(`
        SELECT r.id, r.name, r.serial, r.tunnel_ip, r.enrolled_at, r.last_seen, r.latency_ms,
               a.id AS account_id, a.email, a.network_name,
               (SELECT cpu FROM metrics m WHERE m.router_id = r.id ORDER BY m.id DESC LIMIT 1) AS cpu,
               (SELECT mem_free_kb FROM metrics m WHERE m.router_id = r.id ORDER BY m.id DESC LIMIT 1) AS mem_free_kb,
               (SELECT mem_total_kb FROM metrics m WHERE m.router_id = r.id ORDER BY m.id DESC LIMIT 1) AS mem_total_kb
        FROM routers r JOIN accounts a ON a.id = r.account_id
        ORDER BY r.id DESC LIMIT 300
      `).all();
      const limit = cfg.onlineSeconds * 1000;
      const now = Date.now();
      send(res, 200, rows.map((r) => ({
        ...r,
        online: !!r.last_seen && now - Date.parse(r.last_seen) < limit,
      })));
      return true;
    }

    if (method === 'DELETE' && parts[2] === 'routers' && parts.length === 4) {
      const routerId = Number(parts[3]);
      const router = db.prepare('SELECT * FROM routers WHERE id = ?').get(routerId);
      if (!router) return fail(res, 404, 'router not found'), true;
      if (router.public_key) {
        try { await wgAdapter.removePeer({ publicKey: router.public_key }); } catch (e) { /* log but don't block */ }
      }
      db.prepare('DELETE FROM routers WHERE id = ?').run(routerId);
      audit(router.account_id, actor, 'router.remove', router.serial ?? router.name);
      send(res, 200, { message: 'router removed' });
      return true;
    }

    if (method === 'GET' && parts[2] === 'audit') {
      const rows = db.prepare('SELECT at, actor, action, detail, account_id FROM audit ORDER BY id DESC LIMIT 200').all();
      send(res, 200, rows);
      return true;
    }

    return fail(res, 404, 'not found'), true;
  }
  handleOwner.loginWithBody = loginWithBody;
  return handleOwner;
}

// ---- CLI -----------------------------------------------------------------------------

if (process.argv[1] && process.argv[1].endsWith('owner.js')) {
  const [cmd, email] = process.argv.slice(2);
  const { loadConfig } = await import('./config.js');
  const { openDb } = await import('./db.js');
  const cfg = loadConfig();
  if (cmd !== 'create' || !email) {
    console.error('usage: OWNER_PASSWORD=... owner.js create <email>');
    process.exit(2);
  }
  const pass = process.env.OWNER_PASSWORD ?? '';
  const db = openDb(cfg.dbPath);
  const { secret, uri } = createOwner(db, cfg, email, pass);
  console.log('owner created:', normalizeEmail(email));
  console.log('two-factor secret (add it to an authenticator app now; it is not shown again):', secret);
  console.log('or scan this URI:', uri);
}
