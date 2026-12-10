import { readSectorSettings, saveSectorSettings } from './sector-ssh.js';
/**
 * Public website: landing page, one login page for both roles, and the client dashboard.
 *   - The owner signs in with password + authenticator code and is sent to /owner.
 *   - A client signs in with email + password and is sent to /dashboard, which shows its own network.
 * The dashboard manages the signed-in client’s own router registrations.
 */
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { randomBytes } from 'node:crypto';
import { hashPassword, verifyPassword, sha256, nowIso, normalizeEmail, Limiter, encrypt, decrypt } from './util.js';

import { readSectors, readSubscribers, setSubscriberDisabled, setSubscriberPayment } from './router-read.js';

import { changeHotspotPages, hotspotPages } from './router-hotspot.js';
import { buildHotspotTemplate } from './hotspot-template.js';

const here = dirname(fileURLToPath(import.meta.url));
const UI = join(here, 'web-ui');
const SESSION_HOURS = 12;
const COOKIE = 'web_sid';
const DUMMY = hashPassword('dummy-client-password');

const htmlHeaders = () => ({
  'Content-Type': 'text/html; charset=utf-8',
  'Content-Security-Policy': "default-src 'self'; style-src 'self'; script-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Referrer-Policy': 'strict-origin-when-cross-origin',
  'Cache-Control': 'no-cache',
});

const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function send(res, status, body, headers = {}) {
  const payload = JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload), 'Cache-Control': 'no-store', ...headers });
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
  for (const part of (req.headers.cookie ?? '').split(';')) {
    const [k, ...v] = part.trim().split('=');
    if (k === name) return v.join('=');
  }
  return null;
}

/** Public links from config. Only https links are shown. */
function siteLinks(cfg) {
  const apk = /^https:\/\//.test(cfg.apkUrl ?? '') ? cfg.apkUrl : '';
  const wa = /^\d{8,15}$/.test(cfg.ownerWhatsapp ?? '') ? cfg.ownerWhatsapp : '';
  const apkBlock = apk
    ? `<a class="btn" href="${esc(apk)}" rel="noopener">تحميل تطبيق ARAM-TEK</a>`
    : '<span class="btn disabled" aria-disabled="true">تحميل التطبيق قريباً</span>';
  const waBlock = wa
    ? `<a class="btn ghost" href="https://wa.me/${esc(wa)}" rel="noopener">تواصل معنا عبر واتساب</a>`
    : '';
  return { apkBlock, waBlock, apk, waNumber: wa };
}

export function createWebRoutes(db, cfg, ownerRoutes, { addRouter, routerScript }) {
  const limiter = new Limiter(cfg.loginPerMinute, 60_000);
  const secure = process.env.NODE_ENV === 'production' ? '; Secure' : '';

  function clientSession(req) {
    const raw = cookieValue(req, COOKIE);
    if (!raw) return null;
    const row = db.prepare(`
      SELECT s.id AS session_id, s.expires_at, a.* FROM web_sessions s JOIN accounts a ON a.id = s.account_id
      WHERE s.token_hash = ?
    `).get(sha256(raw));
    if (!row || Date.parse(row.expires_at) < Date.now() || row.disabled || !row.activated_at) return null;
    return row;
  }

  function audit(accountId, actor, action, detail) {
    db.prepare('INSERT INTO audit (at, account_id, actor, action, detail) VALUES (?, ?, ?, ?, ?)').run(nowIso(), accountId, actor, action, detail ?? null);
  }

  async function login(req, res, body) {
    const email = normalizeEmail(body.email);
    if (email && db.prepare('SELECT id FROM owners WHERE email = ?').get(email)) {
      // Owners use the same page, with the authenticator code, and the owner's own session.
      return ownerRoutes.loginWithBody(req, res, body);
    }
    const ip = req.socket.remoteAddress ?? 'unknown';
    if (limiter.blocked(ip)) return fail(res, 429, 'too many attempts');
    const acc = email ? db.prepare('SELECT * FROM accounts WHERE email = ?').get(email) : null;
    const pass = String(body.password ?? '');
    const passOk = verifyPassword(pass, acc?.password_hash ?? DUMMY);
    if (acc && passOk && !acc.disabled && !acc.activated_at) {
      return fail(res, 403, 'account pending activation');
    }
    if (!acc || !passOk || acc.disabled) {
      limiter.hit(ip);
      return fail(res, 401, 'invalid credentials');
    }
    limiter.clear(ip);
    const raw = randomBytes(32).toString('base64url');
    const expires = new Date(Date.now() + SESSION_HOURS * 3600_000).toISOString();
    db.prepare('INSERT INTO web_sessions (account_id, token_hash, created_at, expires_at) VALUES (?, ?, ?, ?)').run(acc.id, sha256(raw), nowIso(), expires);
    audit(acc.id, acc.email, 'web.login', 'website');
    return send(res, 200, { role: 'client', email: acc.email }, {
      'Set-Cookie': `${COOKIE}=${raw}; Path=/; HttpOnly; SameSite=Strict; Max-Age=${SESSION_HOURS * 3600}${secure}`,
    });
  }

  function dashboard(res, acc) {
    const now = Date.now();
    const licences = db.prepare('SELECT id, serial, plan, status, expires_at FROM licences WHERE account_id = ? ORDER BY id').all(acc.id)
      .map((l) => ({ ...l, active: l.status === 'active' && Date.parse(l.expires_at) > now }));
    const limit = cfg.onlineSeconds * 1000;
    const routers = db.prepare(`
      SELECT id, name, serial, tunnel_ip, enrolled_at, last_seen, latency_ms,
             (SELECT cpu FROM metrics m WHERE m.router_id = routers.id ORDER BY m.id DESC LIMIT 1) AS cpu,
             (SELECT mem_free_kb FROM metrics m WHERE m.router_id = routers.id ORDER BY m.id DESC LIMIT 1) AS mem_free_kb,
             (SELECT mem_total_kb FROM metrics m WHERE m.router_id = routers.id ORDER BY m.id DESC LIMIT 1) AS mem_total_kb
      FROM routers WHERE account_id = ? ORDER BY id
    `).all(acc.id)
      .map((r) => ({ ...r, online: !!r.last_seen && now - Date.parse(r.last_seen) < limit }));
    const activity = db.prepare('SELECT at, actor, action, detail FROM audit WHERE account_id = ? ORDER BY id DESC LIMIT 30').all(acc.id);
    send(res, 200, {
      account: { full_name: acc.full_name, network_name: acc.network_name, email: acc.email, phone: acc.phone },
      licences,
      routers,
      live: routers.some((r) => r.online),
      activity,
      app_url: siteLinks(cfg).apk || null,
    });
  }

  function page(res, file, extraHeaders = {}) {
    res.writeHead(200, { ...htmlHeaders(), ...extraHeaders });
    res.end(readFileSync(join(UI, file)));
  }

  return async function handleWeb(req, res, parts, method) {
    // Landing page
    if (method === 'GET' && parts.length === 0) {
      const { apkBlock, waBlock } = siteLinks(cfg);
      const html = readFileSync(join(UI, 'landing.html'), 'utf8')
        .replace('{{APK_BLOCK}}', apkBlock)
        .replace('{{WA_BLOCK}}', waBlock);
      res.writeHead(200, htmlHeaders());
      res.end(html);
      return true;
    }
    if (method === 'GET' && parts.length === 1 && parts[0] === 'login') { page(res, 'login.html'); return true; }
    if (method === 'GET' && parts.length === 1 && parts[0] === 'dashboard') { page(res, 'dashboard.html'); return true; }
    if (method === 'GET' && parts.length === 1 && parts[0] === 'signup') {
      const wa = siteLinks(cfg).waNumber;
      const html = readFileSync(join(UI, 'signup.html'), 'utf8').replace('{{WA_NUMBER}}', wa);
      res.writeHead(200, htmlHeaders());
      res.end(html);
      return true;
    }
    if (method === 'GET' && parts[0] === 'web' && parts[1] === 'signup.js') {
      res.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8', 'Cache-Control': 'no-cache', 'X-Content-Type-Options': 'nosniff' });
      res.end(readFileSync(join(UI, 'signup.js')));
      return true;
    }
    if (method === 'GET' && parts[0] === 'web' && parts[1] === 'site.css') {
      res.writeHead(200, { 'Content-Type': 'text/css; charset=utf-8', 'Cache-Control': 'no-cache', 'X-Content-Type-Options': 'nosniff' });
      res.end(readFileSync(join(UI, 'site.css')));
      return true;
    }
    if (method === 'GET' && parts[0] === 'web' && parts[1] === 'login.js') {
      res.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8', 'Cache-Control': 'no-cache', 'X-Content-Type-Options': 'nosniff' });
      res.end(readFileSync(join(UI, 'login.js')));
      return true;
    }
    if (method === 'GET' && parts[0] === 'web' && parts[1] === 'dashboard.js') {
      res.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8', 'Cache-Control': 'no-cache', 'X-Content-Type-Options': 'nosniff' });
      res.end(readFileSync(join(UI, 'dashboard.js')));
      return true;
    }

    if (parts[0] !== 'web' || parts[1] !== 'api') return false;

    if (method === 'POST' && parts[2] === 'login') {
      await login(req, res, await readJson(req));
      return true;
    }
    if (method === 'POST' && parts[2] === 'logout') {
      const raw = cookieValue(req, COOKIE);
      if (raw) db.prepare('DELETE FROM web_sessions WHERE token_hash = ?').run(sha256(raw));
      send(res, 200, { message: 'signed out' }, { 'Set-Cookie': `${COOKIE}=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0${secure}` });
      return true;
    }
    if (parts[2] === 'routers' && parts.length === 5 && /^\d+$/.test(parts[3]) && ['subscribers', 'hotspot', 'sectors'].includes(parts[4])) {
      const acc = clientSession(req);
      if (!acc) { fail(res, 401, 'sign in required'); return true; }
      const router = db.prepare('SELECT * FROM routers WHERE id = ? AND account_id = ?').get(Number(parts[3]), acc.id);
      if (!router) { fail(res, 404, 'not found'); return true; }
      const licensed = db.prepare("SELECT 1 FROM licences WHERE account_id = ? AND status = 'active' AND expires_at > ?")
        .get(acc.id, nowIso());
      if (!licensed) { fail(res, 403, 'active licence required'); return true; }
      if (!router.enrolled_at || !router.public_key) { fail(res, 409, 'router must be enrolled'); return true; }

      if (parts[4] === 'sectors' && !['GET', 'PATCH'].includes(method)) {
        fail(res, 405, 'method not allowed'); return true;
      }
      if (parts[4] === 'hotspot') {
        if (method !== 'POST') { fail(res, 405, 'method not allowed'); return true; }
        if (req.headers['content-type']?.split(';')[0].trim() !== 'application/json') {
          fail(res, 415, 'application/json required'); return true;
        }
        if (!router.api_user || !router.api_password_enc || !router.api_fingerprint) {
          fail(res, 409, 'configure RouterOS HTTPS first'); return true;
        }
        const body = (await readJson(req, 256 * 1024)) ?? {};
        const restore = body.action === 'restore';
        const designed = body.action === 'design' ? buildHotspotTemplate(body.template) : null;
        const id = typeof body.backupId === 'string' ? body.backupId.toLowerCase().trim() : '';
        const valid = restore ? /^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(id)
          : designed !== null || body.action === 'publish' && hotspotPages.every((name) => {
            const html = body.pages?.[name];
            return typeof html === 'string' && html.trim().length > 0 && Buffer.byteLength(html) <= 48 * 1024;
          });
        if (!valid) { fail(res, 400, 'invalid hotspot pages or backup ID'); return true; }
        try {
          const result = await changeHotspotPages({
            host: router.tunnel_ip, port: router.api_port, username: router.api_user,
            password: decrypt(cfg.masterKey, router.api_password_enc), fingerprint: router.api_fingerprint,
          }, designed ?? body.pages, restore ? id : null);
          const { status, ...payload } = result;
          if (status === 200) audit(acc.id, acc.email, restore ? 'hotspot.restore' : 'hotspot.publish', router.serial);
          send(res, status, payload);
        } catch {
          fail(res, 502, 'could not read hotspot settings or create verified backups');
        }
        return true;
      }

      if (method === 'POST') {
        if (req.headers['content-type']?.split(';')[0].trim() !== 'application/json') {
          fail(res, 415, 'application/json required'); return true;
        }
        const body = (await readJson(req)) ?? {};
        const username = String(body.username ?? '').trim();
        const password = String(body.password ?? '');
        const fingerprint = String(body.fingerprint ?? '').trim().replaceAll(':', '').toLowerCase();
        const port = Number(body.port ?? 443);
        if (!username || username.includes(':') || username.length > 64 || !password || password.length > 256 ||
          !/^[a-f0-9]{64}$/.test(fingerprint) || !Number.isInteger(port) || port < 1 || port > 65535) {
          fail(res, 400, 'invalid RouterOS credentials'); return true;
        }
        db.prepare("UPDATE routers SET api_user = ?, api_password_enc = ?, api_fingerprint = ?, api_port = ?, api_scheme = 'https' WHERE id = ?")
          .run(username, encrypt(cfg.masterKey, password), fingerprint, port, router.id);
        audit(acc.id, acc.email, 'router.api_config', router.serial);
        send(res, 200, { configured: true });
        return true;
      }

      if (method === 'GET' || method === 'PATCH') {
        if (!router.api_user || !router.api_password_enc || !router.api_fingerprint) {
          fail(res, 409, 'configure RouterOS HTTPS first'); return true;
        }
        let change;
        let payment = false;
        if (method === 'PATCH') {
          if (req.headers['content-type']?.split(';')[0].trim() !== 'application/json') {
            fail(res, 415, 'application/json required'); return true;
          }
          change = await readJson(req);
          if (parts[4] !== 'sectors') {
            payment = change?.action === 'payment';
            const correctChange = payment
              ? Number.isInteger(change.year) && change.year >= 1900 && change.year <= 9999 &&
                Number.isInteger(change.month) && change.month >= 1 && change.month <= 12 && typeof change.paid === 'boolean'
              : typeof change?.disabled === 'boolean';
            if (typeof change?.username !== 'string' || !change.username.trim() || change.username.length > 256 ||
                !correctChange) {
              fail(res, 400, 'invalid subscriber status'); return true;
            }
          }
        }
        try {
          const target = {
            host: router.tunnel_ip, port: router.api_port, username: router.api_user,
            password: decrypt(cfg.masterKey, router.api_password_enc), fingerprint: router.api_fingerprint,
          };
          if (parts[4] === 'sectors') {
            const sectors = await readSectors(target);
            const host = new URL(req.url, 'http://localhost').searchParams.get('host');
            if (host === null && method === 'PATCH') fail(res, 400, 'sector host required');
            else if (host === null) send(res, 200, { sectors });
            else if (!sectors.some(sector => sector.host === host)) fail(res, 404, 'sector not found');
            else {
              try {
                if (method === 'PATCH') {
                  const { status, pending } = await saveSectorSettings(acc.id, router.id, host, change);
                  if (status === 200) audit(acc.id, acc.email, 'sector.settings.save', router.serial + ' ' + host);
                  send(res, status, { saved: status === 200, pending });
                  return true;
                }
                const settings = await readSectorSettings(acc.id, router.id, host);
                if (settings) send(res, 200, { settings });
                else fail(res, 409, 'sector SSH is not configured');
              } catch {
                fail(res, 502, 'sector SSH operation failed');
              }
            }
          } else if (!change) send(res, 200, { subscribers: await readSubscribers(target) });
          else {
            const result = payment
              ? await setSubscriberPayment(target, change.username, change.year, change.month, change.paid)
              : await setSubscriberDisabled(target, change.username, change.disabled);
            if (!result) { fail(res, 404, 'subscriber not found'); return true; }
            if (result.conflict) { fail(res, 409, 'payment update conflict or comment limit'); return true; }
            const action = payment ? (change.paid ? 'payment.paid' : 'payment.unpaid')
              : (change.disabled ? 'subscriber.disable' : 'subscriber.enable');
            const month = payment ? ' ' + change.year + '-' + String(change.month).padStart(2, '0') : '';
            audit(acc.id, acc.email, action, router.serial + ': ' + change.username + month);
            send(res, 200, result);
          }
        } catch {
          fail(res, 502, 'RouterOS HTTPS operation failed');
        }
        return true;
      }

    }

    if (method === 'POST' && parts[2] === 'routers') {
      const acc = clientSession(req);
      if (!acc) { fail(res, 401, 'sign in required'); return true; }
      if (req.headers['content-type']?.split(';')[0].trim() !== 'application/json') {
        fail(res, 415, 'application/json required');
        return true;
      }
      if (parts.length === 3) {
        addRouter(res, acc, (await readJson(req)) ?? {});
        return true;
      }
      if (parts.length === 5 && /^\d+$/.test(parts[3]) && parts[4] === 'script') {
        routerScript(res, acc, Number(parts[3]));
        return true;
      }
    }

    if (method === 'GET' && parts[2] === 'dashboard') {
      const acc = clientSession(req);
      if (!acc) { fail(res, 401, 'sign in required'); return true; }
      dashboard(res, acc);
      return true;
    }
    fail(res, 404, 'not found');
    return true;
  };
}
