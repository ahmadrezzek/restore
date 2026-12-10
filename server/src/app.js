/**
 * HTTP application: routes, middleware, all endpoints.
 * Returns a node:http server instance (not yet listening).
 *
 * Endpoints
 * ---------
 * POST /auth/login                      – return a device token
 * DELETE /auth/device                   – revoke the calling device token
 * GET  /account                         – account + its licences
 * GET  /licence/public-key              – Ed25519 public key that verifies licence tokens
 * GET  /licence/tokens                  – one signed token per active licence [device token]
 * GET  /routers                         – list routers owned by this account
 * POST /routers                         – add a router by its serial (must hold a licence for it)
 * POST /routers/:id/replace             – a failed router is replaced by a new serial; the licence moves
 * GET  /routers/:id                     – get one router (no secret fields)
 * DELETE /routers/:id                   – remove a router and its WireGuard peer
 * POST /routers/:id/enroll              – start enrollment (get token + WireGuard config)
 * POST /routers/:id/ping                – router heartbeat (authenticated by enroll token)
 * POST /admin/accounts                  – create a client account [admin key]
 * GET  /admin/accounts                  – list accounts with licence counts [admin key]
 * POST /admin/accounts/:id/licences     – add an account licence [admin key]
 * POST /admin/licences/:id/extend       – extend one licence after payment [admin key]
 * GET  /health                          – liveness probe (no auth)
 */

import { createServer } from 'node:http';
import { timingSafeEqual } from 'node:crypto';
import { loadSigningKeys, signLicence } from './licence.js';
import { hashPassword, verifyPassword, sha256, token, nowIso, normalizeEmail, normalizePhone, cleanName, Limiter, tunnelIpFor } from './util.js';
import { createOwnerRoutes } from './owner.js';
import { createWebRoutes } from './web.js';
import { buildEnrollScript } from './routeros-script.js';

// ---- tiny helpers -------------------------------------------------------------------

const json = (res, status, body) => {
  const payload = JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) });
  res.end(payload);
};
const ok = (res, body) => json(res, 200, body);
const err = (res, status, msg) => json(res, status, { error: msg });

function readBody(req, maxBytes = 65536) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (c) => { total += c.length; if (total > maxBytes) reject(new Error('body too large')); else chunks.push(c); });
    req.on('end', () => { try { resolve(JSON.parse(Buffer.concat(chunks).toString())); } catch { resolve({}); } });
    req.on('error', reject);
  });
}

// Split "GET /routers/5/enroll" into { method, parts: ['routers','5','enroll'] }.
function parse(req) {
  const url = new URL(req.url, 'http://x');
  const parts = url.pathname.replace(/^\/|\/$/g, '').split('/').filter(Boolean);
  return { method: req.method, parts };
}

// Router and licence serials: 6 to 32 letters or digits, stored upper-case.
function normaliseSerial(v) {
  const s = String(v ?? '').trim().toUpperCase();
  return /^[A-Z0-9]{6,32}$/.test(s) ? s : null;
}

// ---- auth middleware ----------------------------------------------------------------

/**
 * Authenticate by Bearer token. Returns the device row or null.
 * Also populates req.account with the full accounts row.
 */
function authenticate(req, db) {
  const auth = req.headers['authorization'] ?? '';
  if (!auth.startsWith('Bearer ')) return null;
  const raw = auth.slice(7).trim();
  const h = sha256(raw);
  const device = db.prepare('SELECT * FROM devices WHERE token_hash = ?').get(h);
  if (!device) return null;
  const account = db.prepare('SELECT * FROM accounts WHERE id = ?').get(device.account_id);
  if (!account || account.disabled || !account.activated_at) return null;
  // Update last_seen (best effort).
  db.prepare('UPDATE devices SET last_seen = ? WHERE id = ?').run(nowIso(), device.id);
  req.device = device;
  req.account = account;
  return device;
}

// ---- tunnel IP allocation ----------------------------------------------------------

function nextTunnelIndex(db) {
  // Index 1 (10.99.0.1) is the hub's own address on the CCR, so routers start at 2.
  const used = new Set(db.prepare('SELECT tunnel_index FROM routers').all().map((r) => r.tunnel_index));
  for (let i = 2; i < 65535; i++) if (!used.has(i)) return i;
  throw new Error('tunnel space exhausted');
}

// ---- public WireGuard config block -------------------------------------------------

function wgClientConfig(router, cfg) {
  return [
    '[Interface]',
    `PrivateKey = <ROUTER_PRIVATE_KEY>`,
    `Address = ${router.tunnel_ip}/32`,
    '',
    '[Peer]',
    `PublicKey = ${cfg.wgServerPublicKey}`,
    `Endpoint = ${cfg.wgEndpoint}:${cfg.wgPort}`,
    `AllowedIPs = ${cfg.wgServerAddress}/32`,
    'PersistentKeepalive = 25',
  ].join('\n');
}

// ---- application factory -----------------------------------------------------------

export function createApp(db, cfg, wgAdapter) {
  const keys = loadSigningKeys(cfg.licenceKeyPath);
  // Rate limiters are per app instance, so each server (and each test server) keeps its own counts.
  const loginLimiter = new Limiter(cfg.loginPerMinute, 60_000);
  const ownerRoutes = createOwnerRoutes(db, cfg, wgAdapter);
  const webRoutes = createWebRoutes(db, cfg, ownerRoutes, { addRouter, routerScript });

  // Constant-time check of the owner's admin key.
  const adminAuthorised = (req) => {
    const got = Buffer.from(String(req.headers['x-admin-key'] ?? '').trim());
    const want = Buffer.from(String(cfg.adminKey ?? ''));
    return want.length > 0 && got.length === want.length && timingSafeEqual(got, want);
  };

  const audit = (accountId, actor, action, detail) =>
    db.prepare('INSERT INTO audit (at, account_id, actor, action, detail) VALUES (?, ?, ?, ?, ?)')
      .run(nowIso(), accountId, actor, action, detail);

  // An active licence authorises the account and its registered routers.
  function activeLicence(res, accountId) {
    const lic = db.prepare(
      "SELECT * FROM licences WHERE account_id = ? AND status = 'active' AND expires_at > ? ORDER BY expires_at DESC LIMIT 1",
    ).get(accountId, nowIso());
    if (!lic) { err(res, 403, 'no active licence for this account'); return null; }
    return lic;
  }

  function addRouter(res, account, body) {
    const serial = normaliseSerial(body?.serial);
    if (!serial) return err(res, 400, 'serial is required');
    if (!activeLicence(res, account.id)) return;
    if (db.prepare('SELECT id FROM routers WHERE serial = ?').get(serial)) return err(res, 409, 'this router is already added');
    const name = cleanName(body.name ?? 'Router', 60);
    const index = nextTunnelIndex(db);
    const tunnelIp = tunnelIpFor(cfg.tunnelBase, index);
    const now = nowIso();
    const id = Number(db.prepare(
      'INSERT INTO routers (account_id, name, serial, tunnel_index, tunnel_ip, created_at) VALUES (?, ?, ?, ?, ?, ?)',
    ).run(account.id, name, serial, index, tunnelIp, now).lastInsertRowid);
    audit(account.id, account.email, 'router.add', serial);
    return json(res, 201, { id, name, serial, tunnel_ip: tunnelIp });
  }

  function routerScript(res, account, routerId) {
    if (!activeLicence(res, account.id)) return;
    const router = db.prepare('SELECT * FROM routers WHERE id = ? AND account_id = ?').get(routerId, account.id);
    if (!router) return err(res, 404, 'not found');
    if (!cfg.wgServerPublicKey || !cfg.publicUrl.startsWith('https://') || cfg.publicUrl.includes('example.com')) {
      return err(res, 503, 'server is not configured for enrollment (PUBLIC_URL and WG_SERVER_PUBLIC_KEY must be set)');
    }
    const raw = token(32);
    const expires = new Date(Date.now() + cfg.enrollTokenHours * 3600_000).toISOString();
    const script = buildEnrollScript({
      routerId, enrollToken: raw,
      serverPublicKey: cfg.wgServerPublicKey,
      endpoint: cfg.wgEndpoint, endpointPort: cfg.wgPort,
      serverTunnelIp: cfg.wgServerAddress,
      tunnelIp: router.tunnel_ip,
      baseUrl: cfg.publicUrl,
    });
    db.prepare('UPDATE routers SET enroll_hash = ?, enroll_expires = ? WHERE id = ?').run(sha256(raw), expires, routerId);
    audit(account.id, account.email, 'router.script', router.serial ?? router.name);
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-store', 'Content-Length': Buffer.byteLength(script) });
    res.end(script);
  }

  async function handle(req, res) {
    const ip = req.socket.remoteAddress ?? 'unknown';

    try {
      const { method, parts } = parse(req);

      // ---- health -------------------------------------------------------------------
      if (method === 'GET' && parts[0] === 'health') {
        return ok(res, { status: 'ok', ts: nowIso() });
      }

      // ---- public website: landing, login for both roles, client dashboard (see web.js) ---
      if (await webRoutes(req, res, parts, method)) return;

      // ---- owner panel (own login with password + TOTP; see owner.js) --------------
      if (await ownerRoutes(req, res, parts, method)) return;

      // ---- admin: create a client account (no licence yet) --------------------------
      if (method === 'POST' && parts[0] === 'admin' && parts[1] === 'accounts' && parts.length === 2) {
        if (!adminAuthorised(req)) return err(res, 403, 'forbidden');
        const body = await readBody(req);
        const email = normalizeEmail(body.email);
        const phone = normalizePhone(body.phone);
        const fullName = cleanName(body.full_name ?? '', 80);
        const networkName = cleanName(body.network_name ?? '', 80);
        const pass = String(body.password ?? '');
        if (!email) return err(res, 400, 'invalid email');
        if (!phone) return err(res, 400, 'invalid phone (include country code, no leading zero)');
        if (!fullName) return err(res, 400, 'full_name is required');
        if (!networkName) return err(res, 400, 'network_name is required');
        if (pass.length < cfg.minPassword) return err(res, 400, `password must be at least ${cfg.minPassword} characters`);
        if (db.prepare('SELECT id FROM accounts WHERE email = ? OR phone = ?').get(email, phone)) {
          return err(res, 409, 'email or phone already registered');
        }
        const now = nowIso();
        const accountId = Number(db.prepare(
          'INSERT INTO accounts (email, phone, password_hash, full_name, network_name, created_at, activated_at) VALUES (?, ?, ?, ?, ?, ?, ?)',
        ).run(email, phone, hashPassword(pass), fullName, networkName, now, now).lastInsertRowid);
        audit(accountId, 'owner', 'account.create', networkName);
        return ok(res, { id: accountId, message: 'account created' });
      }

      // ---- admin: list accounts with their licence counts ---------------------------
      if (method === 'GET' && parts[0] === 'admin' && parts[1] === 'accounts' && parts.length === 2) {
        if (!adminAuthorised(req)) return err(res, 403, 'forbidden');
        const accounts = db.prepare(`
          SELECT a.id, a.email, a.phone, a.full_name, a.network_name, a.created_at, a.disabled,
                 COUNT(l.id) AS licences,
                 SUM(CASE WHEN l.status = 'active' AND l.expires_at > ? THEN 1 ELSE 0 END) AS active_licences
          FROM accounts a LEFT JOIN licences l ON l.account_id = a.id
          GROUP BY a.id ORDER BY a.id DESC LIMIT 200
        `).all(nowIso());
        return ok(res, accounts);
      }

      // ---- admin: add a licence to an account ---------------------------------------
      if (method === 'POST' && parts[0] === 'admin' && parts[1] === 'accounts' && parts[3] === 'licences' && parts.length === 4) {
        if (!adminAuthorised(req)) return err(res, 403, 'forbidden');
        const accountId = Number(parts[2]);
        if (!db.prepare('SELECT id FROM accounts WHERE id = ?').get(accountId)) return err(res, 404, 'account not found');
        const body = await readBody(req);
        const plan = cleanName(body.plan ?? 'trial', 20);
        const days = body.days === undefined ? cfg.trialDays : Number(body.days);
        if (!Number.isInteger(days) || days < 0 || days > 3650) return err(res, 400, 'days must be an integer from 0 to 3650');
        const now = nowIso();
        const expiresAt = new Date(Date.now() + days * 86_400_000).toISOString();
        const id = Number(db.prepare(
          "INSERT INTO licences (account_id, serial, plan, status, starts_at, expires_at, created_at) VALUES (?, NULL, ?, 'active', ?, ?, ?)",
        ).run(accountId, plan, now, expiresAt, now).lastInsertRowid);
        audit(accountId, 'owner', 'licence.create', `+${days}d`);
        return ok(res, { id, expires_at: expiresAt });
      }

      // ---- admin: extend one licence after payment ----------------------------------
      if (method === 'POST' && parts[0] === 'admin' && parts[1] === 'licences' && parts[3] === 'extend' && parts.length === 4) {
        if (!adminAuthorised(req)) return err(res, 403, 'forbidden');
        const lic = db.prepare('SELECT * FROM licences WHERE id = ?').get(Number(parts[2]));
        if (!lic) return err(res, 404, 'licence not found');
        const body = await readBody(req);
        const days = Number(body.days);
        if (!Number.isInteger(days) || days <= 0 || days > 3650) return err(res, 400, 'days must be an integer from 1 to 3650');
        const base = Math.max(Date.now(), Date.parse(lic.expires_at));
        const newExpiry = new Date(base + days * 86_400_000).toISOString();
        db.prepare("UPDATE licences SET expires_at = ?, status = 'active' WHERE id = ?").run(newExpiry, lic.id);
        audit(lic.account_id, 'owner', 'licence.extend', `${lic.serial ?? 'no router yet'} +${days}`);
        return ok(res, { id: lic.id, serial: lic.serial, expires_at: newExpiry });
      }

      // ---- self sign-up: the account stays pending until the owner activates it ------
      if (method === 'POST' && parts[0] === 'auth' && parts[1] === 'signup') {
        if (loginLimiter.blocked(ip)) return err(res, 429, 'too many attempts');
        const body = await readBody(req);
        const email = normalizeEmail(body.email);
        const phone = normalizePhone(body.phone);
        const fullName = cleanName(body.full_name ?? '', 80);
        const networkName = cleanName(body.network_name ?? '', 80);
        const pass = String(body.password ?? '');
        if (!email) return err(res, 400, 'invalid email');
        if (!phone) return err(res, 400, 'invalid phone (include country code, no leading zero)');
        if (!fullName) return err(res, 400, 'full name is required');
        if (!networkName) return err(res, 400, 'network name is required');
        if (pass.length < Math.max(8, cfg.minPassword)) return err(res, 400, 'password must be at least 8 characters');
        if (db.prepare('SELECT id FROM accounts WHERE email = ? OR phone = ?').get(email, phone)) {
          loginLimiter.hit(ip);
          return err(res, 409, 'email or phone already registered');
        }
        const id = Number(db.prepare(
          'INSERT INTO accounts (email, phone, password_hash, full_name, network_name, created_at) VALUES (?, ?, ?, ?, ?, ?)',
        ).run(email, phone, hashPassword(pass), fullName, networkName, nowIso()).lastInsertRowid);
        audit(id, email, 'account.signup', networkName);
        return json(res, 201, { id, pending: true, message: 'account created; it becomes active after the owner confirms it' });
      }

      // ---- login -------------------------------------------------------------------
      if (method === 'POST' && parts[0] === 'auth' && parts[1] === 'login') {
        if (loginLimiter.blocked(ip)) return err(res, 429, 'too many login attempts');
        const body = await readBody(req);
        const email = normalizeEmail(body.email);
        const clientId = cleanName(body.client_id ?? 'unknown', 60);
        const deviceName = cleanName(body.device_name ?? 'unknown', 60);
        const pass = String(body.password ?? '');
        if (!email) { loginLimiter.hit(ip); return err(res, 400, 'invalid email'); }
        const account = db.prepare('SELECT * FROM accounts WHERE email = ?').get(email);
        // Always verify to avoid timing oracle.
        const hash = account?.password_hash ?? hashPassword('dummy');
        const passOk = verifyPassword(pass, hash);
        if (!account || !passOk) { loginLimiter.hit(ip); return err(res, 401, 'invalid credentials'); }
        if (account.disabled) return err(res, 403, 'account disabled');
        if (!account.activated_at) return err(res, 403, 'account pending activation');
        // Check device cap.
        const deviceCount = db.prepare('SELECT COUNT(*) AS n FROM devices WHERE account_id = ?').get(account.id).n;
        const existing = db.prepare('SELECT * FROM devices WHERE account_id = ? AND client_id = ?').get(account.id, clientId);
        if (!existing && deviceCount >= cfg.maxDevices) return err(res, 403, `device limit reached (${cfg.maxDevices})`);
        loginLimiter.clear(ip);
        const raw = token();
        const h = sha256(raw);
        const now = nowIso();
        if (existing) {
          db.prepare('UPDATE devices SET token_hash = ?, name = ?, last_seen = ? WHERE id = ?').run(h, deviceName, now, existing.id);
        } else {
          db.prepare('INSERT INTO devices (account_id, client_id, name, token_hash, created_at, last_seen) VALUES (?, ?, ?, ?, ?, ?)').run(account.id, clientId, deviceName, h, now, now);
        }
        audit(account.id, email, 'login', deviceName);
        return ok(res, { token: raw });
      }

      // ---- revoke device -----------------------------------------------------------
      if (method === 'DELETE' && parts[0] === 'auth' && parts[1] === 'device') {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        db.prepare('DELETE FROM devices WHERE id = ?').run(req.device.id);
        return ok(res, { message: 'device revoked' });
      }

      // ---- account info ------------------------------------------------------------
      if (method === 'GET' && parts[0] === 'account' && parts.length === 1) {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        const licences = db.prepare('SELECT id, serial, plan, status, expires_at FROM licences WHERE account_id = ?').all(req.account.id);
        const devices = db.prepare('SELECT client_id, name, last_seen FROM devices WHERE account_id = ?').all(req.account.id);
        return ok(res, {
          email: req.account.email,
          phone: req.account.phone,
          full_name: req.account.full_name,
          network_name: req.account.network_name,
          created_at: req.account.created_at,
          licences,
          devices,
        });
      }

      // ---- client activity: everything done on this account, including the owner's maintenance ----
      if (method === 'GET' && parts[0] === 'account' && parts[1] === 'activity') {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        const rows = db.prepare(
          'SELECT at, actor, action, detail FROM audit WHERE account_id = ? ORDER BY id DESC LIMIT 200',
        ).all(req.account.id);
        return ok(res, rows);
      }

      // ---- licence: public key for the app -----------------------------------------
      if (method === 'GET' && parts[0] === 'licence' && parts[1] === 'public-key') {
        return ok(res, { public_key: keys.publicKey.export({ type: 'spki', format: 'pem' }) });
      }

      // ---- licence: one signed token per active licence of the account ------------
      if (method === 'GET' && parts[0] === 'licence' && parts[1] === 'tokens') {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        const now = Date.now();
        const rows = db.prepare("SELECT * FROM licences WHERE account_id = ? AND status = 'active'").all(req.account.id);
        const licences = [];
        for (const lic of rows) {
          const expires = Date.parse(lic.expires_at);
          if (now >= expires) continue;
          // The app must come back online before offline_until (graceDays, capped at expiry).
          const offlineUntil = new Date(Math.min(now + cfg.graceDays * 86_400_000, expires)).toISOString();
          const token = signLicence({
            v: 2,
            account_id: req.account.id,
            licence_id: lic.id,
            serial: lic.serial,
            plan: lic.plan,
            licence_expires_at: lic.expires_at,
            issued_at: new Date(now).toISOString(),
            offline_until: offlineUntil,
          }, keys.privateKey);
          licences.push({ licence_id: lic.id, serial: lic.serial, token, offline_until: offlineUntil });
        }
        return ok(res, { licences });
      }

      // ---- list routers ------------------------------------------------------------
      if (method === 'GET' && parts[0] === 'routers' && parts.length === 1) {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        const routers = db.prepare(`
          SELECT id, name, serial, tunnel_ip, public_key, enrolled_at, last_seen, latency_ms, api_port, api_scheme,
                 (SELECT cpu FROM metrics m WHERE m.router_id = routers.id ORDER BY m.id DESC LIMIT 1) AS cpu,
                 (SELECT mem_free_kb FROM metrics m WHERE m.router_id = routers.id ORDER BY m.id DESC LIMIT 1) AS mem_free_kb,
                 (SELECT mem_total_kb FROM metrics m WHERE m.router_id = routers.id ORDER BY m.id DESC LIMIT 1) AS mem_total_kb
          FROM routers WHERE account_id = ?
        `).all(req.account.id);
        return ok(res, routers);
      }

      // ---- add router by serial: the account needs an active licence ---------
      if (method === 'POST' && parts[0] === 'routers' && parts.length === 1) {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        const body = await readBody(req);
        return addRouter(res, req.account, body);
      }

      // ---- phone VPN: the app generates its own key pair; the server registers only the public key ----
      if (method === 'POST' && parts[0] === 'account' && parts[1] === 'vpn' && parts.length === 2) {
        if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
        if (!activeLicence(res, req.account.id)) return;
        const body = await readBody(req);
        const pub = String(body.public_key ?? '');
        if (!/^[A-Za-z0-9+/]{43}=$/.test(pub)) return err(res, 400, 'invalid public key');
        const existing = db.prepare('SELECT account_id, tunnel_ip FROM vpn_peers WHERE public_key = ?').get(pub);
        if (existing && existing.account_id !== req.account.id) return err(res, 409, 'key already registered');
        let tunnelIp = existing?.tunnel_ip;
        if (!tunnelIp) {
          const n = db.prepare('SELECT COUNT(*) AS n FROM vpn_peers').get().n;
          if (n >= 250) return err(res, 503, 'no VPN addresses left');
          tunnelIp = tunnelIpFor(cfg.vpnBase, n + 2);
          db.prepare('INSERT INTO vpn_peers (account_id, public_key, tunnel_ip, created_at) VALUES (?, ?, ?, ?)')
            .run(req.account.id, pub, tunnelIp, nowIso());
          try {
            await wgAdapter.addPeer({ publicKey: pub, tunnelIp, comment: `phone ${req.account.email}` });
          } catch (e) {
            db.prepare('DELETE FROM vpn_peers WHERE public_key = ?').run(pub);
            return err(res, 502, 'could not register the phone with the hub, try again');
          }
          audit(req.account.id, req.account.email, 'vpn.register', tunnelIp);
        }
        return ok(res, {
          tunnel_ip: tunnelIp,
          server_public_key: cfg.wgServerPublicKey,
          endpoint: cfg.wgEndpoint,
          endpoint_port: cfg.wgPort,
          hub_address: cfg.wgServerAddress,
          allowed_ips: `${cfg.tunnelBase}/16`,
        });
      }

      // ---- single-router endpoints ---------------------------------------------------
      if (parts[0] === 'routers' && parts.length >= 2) {
        const routerId = Number(parts[1]);
        if (!Number.isInteger(routerId) || routerId < 1) return err(res, 400, 'invalid router id');

        // GET /routers/:id
        if (method === 'GET' && parts.length === 2) {
          if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
          const router = db.prepare(`
            SELECT id, name, serial, tunnel_ip, public_key, enrolled_at, last_seen, latency_ms, api_port, api_scheme, created_at
            FROM routers WHERE id = ? AND account_id = ?
          `).get(routerId, req.account.id);
          if (!router) return err(res, 404, 'not found');
          return ok(res, router);
        }

        // DELETE /routers/:id — the licence stays with its serial, so the same router can be added again.
        if (method === 'DELETE' && parts.length === 2) {
          if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
          const router = db.prepare('SELECT * FROM routers WHERE id = ? AND account_id = ?').get(routerId, req.account.id);
          if (!router) return err(res, 404, 'not found');
          if (router.public_key) {
            try { await wgAdapter.removePeer({ publicKey: router.public_key }); } catch (e) { /* log but don't block */ }
          }
          db.prepare('DELETE FROM routers WHERE id = ?').run(routerId);
          audit(req.account.id, req.account.email, 'router.remove', router.serial ?? router.name);
          return ok(res, { message: 'router removed' });
        }

        // POST /routers/:id/replace — a failed router is replaced by a new serial. The account licence stays in place.
        if (method === 'POST' && parts.length === 3 && parts[2] === 'replace') {
          if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
          const router = db.prepare('SELECT * FROM routers WHERE id = ? AND account_id = ?').get(routerId, req.account.id);
          if (!router) return err(res, 404, 'not found');
          const body = await readBody(req);
          const newSerial = normaliseSerial(body.serial);
          if (!newSerial) return err(res, 400, 'serial is required');
          if (newSerial === router.serial) return err(res, 400, 'the new serial is the same as the current one');
          if (!activeLicence(res, req.account.id)) return;
          if (db.prepare('SELECT id FROM routers WHERE serial = ?').get(newSerial)) {
            return err(res, 409, 'serial already in use');
          }
          // Remove the old peer first. If that fails nothing changes, so no stale peer is left on the hub.
          if (router.public_key) {
            try { await wgAdapter.removePeer({ publicKey: router.public_key }); }
            catch (e) { return err(res, 502, 'could not remove the old peer from the hub; try again'); }
          }
          db.prepare('UPDATE routers SET serial = ?, public_key = NULL, enroll_hash = NULL, enroll_expires = NULL, enrolled_at = NULL, router_token_hash = NULL, last_seen = NULL, latency_ms = NULL, api_user = NULL, api_password_enc = NULL, api_fingerprint = NULL WHERE id = ?').run(newSerial, router.id);
          audit(req.account.id, req.account.email, 'router.replace', `${router.serial} -> ${newSerial}`);
          return ok(res, { id: router.id, serial: newSerial, tunnel_ip: router.tunnel_ip, message: 'router replaced; enroll it again' });
        }

        // POST /routers/:id/enroll — returns a one-time enrollment token and WireGuard client config.
        if (method === 'POST' && parts[2] === 'enroll') {
          if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
          if (!activeLicence(res, req.account.id)) return;
          const router = db.prepare('SELECT * FROM routers WHERE id = ? AND account_id = ?').get(routerId, req.account.id);
          if (!router) return err(res, 404, 'not found');
          const raw = token(32);
          const h = sha256(raw);
          const expires = new Date(Date.now() + cfg.enrollTokenHours * 3600_000).toISOString();
          db.prepare('UPDATE routers SET enroll_hash = ?, enroll_expires = ? WHERE id = ?').run(h, expires, routerId);
          audit(req.account.id, req.account.email, 'router.enroll_start', router.serial ?? router.name);
          const wgConfig = cfg.wgServerPublicKey ? wgClientConfig(router, cfg) : null;
          return ok(res, { enroll_token: raw, expires_at: expires, wg_config: wgConfig, tunnel_ip: router.tunnel_ip });
        }

        // GET /routers/:id/script — a fresh one-time enroll token inside a RouterOS script the customer pastes.
        if (method === 'GET' && parts.length === 3 && parts[2] === 'script') {
          if (!authenticate(req, db)) return err(res, 401, 'unauthorised');
          return routerScript(res, req.account, routerId);
        }

        // POST /routers/:id/ping — enrollment. The one-time enroll token authenticates the router.
        // The first call with its public key adds the WireGuard peer on the hub and returns the long-term router token.
        if (method === 'POST' && parts[2] === 'ping') {
          const auth = req.headers['authorization'] ?? '';
          if (!auth.startsWith('Bearer ')) return err(res, 401, 'unauthorised');
          const raw = auth.slice(7).trim();
          const router = db.prepare('SELECT * FROM routers WHERE id = ? AND enroll_hash = ?').get(routerId, sha256(raw));
          if (!router) return err(res, 401, 'invalid enroll token');
          if (router.enroll_expires && new Date(router.enroll_expires) < new Date()) return err(res, 401, 'enroll token expired');
          const body = await readBody(req);
          const publicKey = cleanName(body.public_key ?? '', 100);
          if (!publicKey) return err(res, 400, 'public_key is required');
          // A fresh script always resets the router's own wg-isp interface, so it gets a new key pair
          // each time it is run. If this router already has a different key on the hub, replace that
          // peer rather than rejecting the request: the old key is gone from the router, so keeping its
          // hub-side peer around would only leave a stale, unreachable entry.
          if (router.public_key && router.public_key !== publicKey) {
            try { await wgAdapter.removePeer({ publicKey: router.public_key }); } catch (e) { /* may already be gone */ }
          }
          if (!router.public_key || router.public_key !== publicKey) {
            const owner = db.prepare('SELECT email FROM accounts WHERE id = ?').get(router.account_id);
            try {
              await wgAdapter.addPeer({ publicKey, tunnelIp: router.tunnel_ip, comment: `${owner?.email ?? 'unknown'} ${router.serial ?? router.id}` });
            } catch (e) {
              return err(res, 502, `wg peer registration failed: ${e.message}`);
            }
          }
          const longToken = token(32);
          const now = nowIso();
          // The enroll token is single-use: clearing it here means a second run needs a new script.
          db.prepare(`
            UPDATE routers SET public_key = ?, enrolled_at = COALESCE(enrolled_at, ?), router_token_hash = ?,
              enroll_hash = NULL, enroll_expires = NULL, last_seen = ? WHERE id = ?
          `).run(publicKey, now, sha256(longToken), now, router.id);
          audit(router.account_id, `router:${router.id}`, 'router.enrolled', router.serial ?? router.name);
          return ok(res, { message: 'ok', tunnel_ip: router.tunnel_ip, router_token: longToken });
        }

        // POST /routers/:id/heartbeat — every minute from the router. Authenticated by the long-term router token.
        if (method === 'POST' && parts[2] === 'heartbeat') {
          const auth = req.headers['authorization'] ?? '';
          if (!auth.startsWith('Bearer ')) return err(res, 401, 'unauthorised');
          const router = db.prepare('SELECT * FROM routers WHERE id = ? AND router_token_hash = ?').get(routerId, sha256(auth.slice(7).trim()));
          if (!router) return err(res, 401, 'invalid router token');
          const body = await readBody(req);
          const num = (v, max) => (Number.isFinite(Number(v)) && Number(v) >= 0 ? Math.min(Math.round(Number(v)), max) : null);
          const cpu = num(body.cpu, 100);
          // RouterOS reports memory in bytes; stored in kilobytes.
          const toKb = (bytes) => { const n = num(bytes, 2 ** 40); return n === null ? null : Math.round(n / 1024); };
          const memFree = toKb(body.mem_free);
          const memTotal = toKb(body.mem_total);
          const now = nowIso();
          db.prepare('UPDATE routers SET last_seen = ? WHERE id = ?').run(now, router.id);
          db.prepare('INSERT INTO metrics (router_id, at, online, cpu, mem_free_kb, mem_total_kb) VALUES (?, ?, 1, ?, ?, ?)')
            .run(router.id, now, cpu, memFree, memTotal);
          return ok(res, { message: 'ok' });
        }
      }

      return err(res, 404, 'not found');
    } catch (e) {
      if (e.message === 'body too large') return err(res, 413, 'body too large');
      if (process.env.DEBUG_ERRORS) console.error(e);
      return err(res, 500, 'internal error');
    }
  }

  return createServer(handle);
}
