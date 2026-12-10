/**
 * Public website: landing links, one login for both roles, client dashboard isolation.
 * Run: node --test test/web.test.js
 */
import { test, describe, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { X509Certificate } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createServer as createHttpsServer } from 'node:https';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { loadConfig } from '../src/config.js';
import { openDb } from '../src/db.js';
import { NoneAdapter } from '../src/wg.js';
import { createApp } from '../src/app.js';
import { createOwner } from '../src/owner.js';
import { totpAt } from '../src/totp.js';
import { hashPassword, nowIso } from '../src/util.js';

let server, base, db, cfg, ownerSecret;

async function call(method, path, body, headers = {}) {
  const opts = { method, headers: { ...headers }, redirect: 'manual' };
  if (body !== undefined) { opts.headers['Content-Type'] = 'application/json'; opts.body = JSON.stringify(body); }
  const res = await fetch(base + path, opts);
  const text = await res.text();
  let json = {};
  try { json = JSON.parse(text); } catch { /* html */ }
  return { status: res.status, body: json, text, headers: res.headers };
}
const cookieOf = (r) => r.headers.get('set-cookie')?.split(';')[0];

function addAccount(email, phone, name, net, pass, disabled = 0) {
  return Number(db.prepare(
    'INSERT INTO accounts (email, phone, password_hash, full_name, network_name, created_at, disabled, activated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
  ).run(email, phone, hashPassword(pass), name, net, nowIso(), disabled, nowIso()).lastInsertRowid);
}

before(async () => {
  cfg = loadConfig({}, {
    masterKey: 'f'.repeat(64), dbPath: ':memory:', minPassword: 8, licenceKeyPath: ':memory:',
    loginPerMinute: 1000, wgServerPublicKey: 'A'.repeat(43) + '=', publicUrl: 'https://isp.example.net', wgEndpoint: '192.0.2.10', apkUrl: 'https://downloads.example.com/aramtek.apk', ownerWhatsapp: '963933111222',
  });
  db = openDb(':memory:');
  ownerSecret = createOwner(db, cfg, 'owner@example.com', 'owner-password-123').secret;
  const mine = addAccount('me@example.com', '963933800001', 'Ahmad Test', 'Test Net', 'my-password-1');
  addAccount('other@example.com', '963933800002', 'Other', 'Secret Net', 'other-password-2');
  addAccount('off@example.com', '963933800003', 'Off', 'Off Net', 'off-password-3', 1);
  db.prepare("INSERT INTO licences (account_id, serial, plan, status, starts_at, expires_at, created_at) VALUES (?, 'WEBSERIAL01', 'trial', 'active', ?, ?, ?)")
    .run(mine, nowIso(), new Date(Date.now() + 10 * 86_400_000).toISOString(), nowIso());
  const routerId = Number(db.prepare("INSERT INTO routers (account_id, name, serial, tunnel_index, tunnel_ip, created_at, last_seen) VALUES (?, 'Tower', 'WEBSERIAL01', 2, '10.99.0.2', ?, NULL)")
    .run(mine, nowIso()).lastInsertRowid);
  db.prepare('INSERT INTO metrics (router_id, at, online, cpu, mem_free_kb, mem_total_kb) VALUES (?, ?, 1, 9, 400, 1000)').run(routerId, nowIso());
  server = createApp(db, cfg, new NoneAdapter());
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => new Promise((resolve) => server.close(resolve)));

describe('landing page', () => {
  test('serves the page with the app download and the owner WhatsApp link', async () => {
    const r = await call('GET', '/');
    assert.equal(r.status, 200);
    assert.match(r.headers.get('content-security-policy'), /script-src 'self'/);
    assert.match(r.text, /href="https:\/\/downloads\.example\.com\/aramtek\.apk"/);
    assert.match(r.text, /href="https:\/\/wa\.me\/963933111222"/);
    assert.match(r.text, /ميزات التطبيق/);
    assert.doesNotMatch(r.text, /\{\{/, 'no unfilled placeholders');
  });

  test('a non-https download link is not shown', async () => {
    const other = createApp(openDb(':memory:'), loadConfig({}, { masterKey: 'a'.repeat(64), apkUrl: 'javascript:alert(1)', ownerWhatsapp: 'abc' }), new NoneAdapter());
    await new Promise((resolve) => other.listen(0, '127.0.0.1', resolve));
    const r = await fetch(`http://127.0.0.1:${other.address().port}/`).then((x) => x.text());
    other.close();
    assert.doesNotMatch(r, /javascript:/);
    assert.doesNotMatch(r, /wa\.me/);
    assert.match(r, /قريباً/);
  });

  test('login and dashboard pages and their scripts are served', async () => {
    assert.equal((await call('GET', '/login')).status, 200);
    assert.equal((await call('GET', '/dashboard')).status, 200);
    assert.equal((await call('GET', '/web/login.js')).status, 200);
    assert.equal((await call('GET', '/web/dashboard.js')).status, 200);
    assert.equal((await call('GET', '/web/site.css')).status, 200);
  });
});

describe('one login for both roles', () => {
  test('a wrong password is refused', async () => {
    const r = await call('POST', '/web/api/login', { email: 'me@example.com', password: 'wrong-password' });
    assert.equal(r.status, 401);
  });

  test('a disabled client cannot sign in', async () => {
    const r = await call('POST', '/web/api/login', { email: 'off@example.com', password: 'off-password-3' });
    assert.equal(r.status, 401);
  });

  test('the client signs in and is told its role', async () => {
    const r = await call('POST', '/web/api/login', { email: 'me@example.com', password: 'my-password-1' });
    assert.equal(r.status, 200, r.text);
    assert.equal(r.body.role, 'client');
    assert.match(r.headers.get('set-cookie'), /web_sid=.*HttpOnly.*SameSite=Strict/);
    globalThis.clientCookie = cookieOf(r);
  });

  test('the owner signs in with the authenticator code and is told its role', async () => {
    const r = await call('POST', '/web/api/login', { email: 'owner@example.com', password: 'owner-password-123', code: totpAt(ownerSecret, Date.now()) });
    assert.equal(r.status, 200, r.text);
    assert.equal(r.body.role, 'owner');
    assert.match(r.headers.get('set-cookie'), /owner_sid=.*Path=\/owner/);
    globalThis.ownerCookie = cookieOf(r);
    const me = await call('GET', '/owner/api/me', undefined, { Cookie: globalThis.ownerCookie });
    assert.equal(me.status, 200);
  });

  test('the owner without the code is refused', async () => {
    const r = await call('POST', '/web/api/login', { email: 'owner@example.com', password: 'owner-password-123' });
    assert.equal(r.status, 401);
  });
});

describe('client dashboard', () => {
  test('refused without a session', async () => {
    const r = await call('GET', '/web/api/dashboard');
    assert.equal(r.status, 401);
  });

  test('shows only the client’s own network, licence, router and activity', async () => {
    const r = await call('GET', '/web/api/dashboard', undefined, { Cookie: globalThis.clientCookie });
    assert.equal(r.status, 200, r.text);
    assert.equal(r.body.account.network_name, 'Test Net');
    assert.equal(r.body.licences.length, 1);
    assert.equal(r.body.licences[0].active, true);
    assert.equal(r.body.routers.length, 1);
    assert.equal(r.body.routers[0].online, false);
    // The website dashboard shows the same CPU/memory health the app and owner panel see.
    assert.equal(r.body.routers[0].cpu, 9);
    assert.equal(r.body.routers[0].mem_free_kb, 400);
    assert.equal(r.body.live, false, 'no live data while the router is offline');
    assert.ok(!JSON.stringify(r.body).includes('Secret Net'), 'no other account data');
    assert.ok(!JSON.stringify(r.body).includes('password'), 'no password fields');
  });

  test('the owner’s session cannot open the client dashboard', async () => {
    const r = await call('GET', '/web/api/dashboard', undefined, { Cookie: globalThis.ownerCookie });
    assert.equal(r.status, 401);
  });

  test('the client’s session cannot open the owner panel', async () => {
    const r = await call('GET', '/owner/api/accounts', undefined, { Cookie: globalThis.clientCookie });
    assert.equal(r.status, 401);
  });

  test('a licensed client adds a second router and generates its setup script', async () => {
    const headers = { Cookie: globalThis.clientCookie };
    const add = await call('POST', '/web/api/routers', { name: 'Branch', serial: 'WEBBRANCH01' }, headers);
    assert.equal(add.status, 201, add.text);
    const dashboard = await call('GET', '/web/api/dashboard', undefined, headers);
    assert.equal(dashboard.body.routers.length, 2);
    assert.ok(dashboard.body.routers.some((router) => router.id === add.body.id && router.serial === 'WEBBRANCH01'));
    const path = `/web/api/routers/${add.body.id}/script`;
    const setup = await call('POST', path, {}, headers);
    assert.equal(setup.status, 200, setup.text);
    assert.equal(setup.headers.get('cache-control'), 'no-store');
    assert.ok(setup.text.includes(`:local rid ${add.body.id}`));
    const replacement = await call('POST', path, {}, headers);
    assert.equal(replacement.status, 200);
    assert.notEqual(replacement.text, setup.text);
  });

  test('web router operations require a client session and active licence', async () => {
    const router = { name: 'Branch', serial: 'WEBBRANCH02' };
    assert.equal((await call('POST', '/web/api/routers', router)).status, 401);
    assert.equal((await call('POST', '/web/api/routers', router, { Cookie: globalThis.ownerCookie })).status, 401);
    const other = await call('POST', '/web/api/login', { email: 'other@example.com', password: 'other-password-2' });
    assert.equal(other.status, 200);
    assert.equal((await call('POST', '/web/api/routers', router, { Cookie: cookieOf(other) })).status, 403);
  });

  test('an active licence does not grant access to another account’s router script', async () => {
    const foreign = db.prepare("SELECT id FROM accounts WHERE email = 'other@example.com'").get();
    const inserted = db.prepare("INSERT INTO routers (account_id, name, serial, tunnel_index, tunnel_ip, created_at) VALUES (?, 'Foreign', 'WEBFOREIGN01', 99, '10.99.0.99', ?)")
      .run(foreign.id, nowIso());
    const result = await call('POST', `/web/api/routers/${inserted.lastInsertRowid}/script`, {}, { Cookie: globalThis.clientCookie });
    assert.equal(result.status, 404);
    const stored = db.prepare('SELECT enroll_hash FROM routers WHERE id = ?').get(inserted.lastInsertRowid);
    assert.equal(stored.enroll_hash, null);
  });

  test('reads PPPoE over pinned RouterOS HTTPS and keeps secrets out of the web response', async (t) => {
    const fixture = mkdtempSync(join(tmpdir(), 'isp-router-tls-'));
    t.after(() => rmSync(fixture, { recursive: true, force: true }));
    const certPath = join(fixture, 'certificate.pem');
    const keyPath = join(fixture, 'key.pem');
    execFileSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
      '-subj', '/CN=mock-router', '-keyout', keyPath, '-out', certPath], { stdio: 'ignore' });
    const cert = readFileSync(certPath);
    let calls = 0;
    let disabled = false;
    let connected = true;
    let comment = 'Customer | private details | sec:3 | 2025: paid3 | 2026: paid1 unpaid2';
    const files = new Map([
      ['flash/hotspot/login.html', { id: '*A', contents: 'old login' }],
      ['flash/hotspot/status.html', { id: '*B', contents: 'old status' }],
      ['flash/hotspot/logout.html', { id: '*C', contents: 'old logout' }],
    ]);
    const writes = [];
    let nextFileId = 13;
    const mock = createHttpsServer({ key: readFileSync(keyPath), cert }, (req, res) => {
      calls++;
      const wanted = 'Basic ' + Buffer.from('reader:router-password').toString('base64');
      if (req.headers.authorization !== wanted) { res.writeHead(401).end(); return; }
      const route = new URL(req.url, 'http://fixture');
      if (route.pathname === '/rest/ip/hotspot') {
        res.end(JSON.stringify([{ profile: 'guest', disabled: 'false' }]));
        return;
      }
      if (route.pathname === '/rest/ip/hotspot/profile') {
        res.end(JSON.stringify([{ name: 'guest', 'html-directory': 'flash/hotspot' }]));
        return;
      }
      if (route.pathname.startsWith('/rest/file')) {
        const id = decodeURIComponent(route.pathname.slice('/rest/file/'.length));
        const entry = [...files].find(([, value]) => value.id === id);
        if (req.method === 'GET') {
          if (id && entry) res.end(JSON.stringify({ contents: entry[1].contents }));
          else {
            const name = route.searchParams.get('name');
            res.end(JSON.stringify(files.has(name) ? [{ name, '.id': files.get(name).id }] : []));
          }
          return;
        }
        let payload = '';
        req.on('data', (chunk) => { payload += chunk; });
        req.on('end', () => {
          const body = JSON.parse(payload);
          const name = req.method === 'PUT' ? body.name : entry[0];
          files.set(name, { id: entry?.[1].id ?? '*' + (nextFileId++).toString(16), contents: body.contents });
          writes.push(name);
          res.end('{}');
        });
        return;
      }
      if (req.method === 'PATCH' && req.url === '/rest/ppp/secret/*1') {
        let payload = '';
        req.on('data', (chunk) => { payload += chunk; });
        req.on('end', () => {
          const change = JSON.parse(payload);
          if ('disabled' in change) disabled = change.disabled === 'true';
          if ('comment' in change) comment = change.comment;
          res.end(JSON.stringify({ disabled: String(disabled) }));
        });
      } else if (req.method === 'DELETE' && req.url === '/rest/ppp/active/*2') {
        connected = false;
        res.writeHead(204).end();
      } else if (req.url.startsWith('/rest/tool/netwatch?')) {
        res.end(JSON.stringify([{host: '10.0.1.1', status: 'up', comment: 'Sector 3 | North | 5 GHz'},
          {host: '10.0.1.2', status: 'down', comment: 'Dish 7'}]));
      } else if (req.url.startsWith('/rest/ppp/secret?')) {
        res.end(JSON.stringify([{ '.id': '*1', name: 'customer', profile: '10M', service: 'pppoe', disabled: String(disabled),
          comment, password: 'subscriber-password' }]));
      } else if (req.url.startsWith('/rest/ppp/active?')) {
        res.end(JSON.stringify(connected ? [{ '.id': '*2', name: 'customer', service: 'pppoe' }] : []));
      } else res.writeHead(404).end();
    });
    await new Promise((resolve) => mock.listen(0, '127.0.0.1', resolve));
    t.after(() => new Promise((resolve) => mock.close(resolve)));
    const row = db.prepare("SELECT id FROM routers WHERE serial = 'WEBBRANCH01'").get();
    db.prepare("UPDATE routers SET tunnel_ip = '127.0.0.1', enrolled_at = ?, public_key = 'mock' WHERE id = ?")
      .run(nowIso(), row.id);
    const url = `/web/api/routers/${row.id}/subscribers`;
    const headers = { Cookie: globalThis.clientCookie };
    const config = { username: 'reader', password: 'router-password', port: mock.address().port };
    assert.equal((await call('POST', url, { ...config, fingerprint: '0'.repeat(64) }, headers)).status, 200);
    assert.equal((await call('GET', url, undefined, headers)).status, 502);
    assert.equal(calls, 0, 'a mismatched certificate must never receive the request or credentials');
    const fingerprint = new X509Certificate(cert).fingerprint256;
    assert.equal((await call('POST', url, { ...config, fingerprint }, headers)).status, 200);
    const result = await call('GET', url, undefined, headers);
    assert.equal(result.status, 200, result.text);
    assert.deepEqual(result.body.subscribers, [{
      username: 'customer', name: 'Customer', profile: '10M', disabled: false, online: true,
      payments: [{ year: 2025, month: 3, paid: true }, { year: 2026, month: 1, paid: true },
        { year: 2026, month: 2, paid: false }],
    }]);
    const sectors = await call('GET', url.replace('/subscribers', '/sectors'), undefined, headers);
    assert.deepEqual(sectors.body.sectors, [{ number: 3, name: 'North', host: '10.0.1.1', status: 'up', count: 1 }]);
    const missing = await call('PATCH', url, { username: 'someone-else', disabled: true }, headers);
    assert.equal(missing.status, 404);
    const stopped = await call('PATCH', url, { username: 'customer', disabled: true }, headers);
    assert.deepEqual(stopped.body, { disabled: true, disconnected: true });
    assert.equal(disabled, true);
    assert.equal(connected, false);
    const enabled = await call('PATCH', url, { username: 'customer', disabled: false }, headers);
    assert.deepEqual(enabled.body, { disabled: false });
    assert.equal(disabled, false);
    const payment = await call('PATCH', url, {
      action: 'payment', username: 'customer', year: 2026, month: 2, paid: true,
    }, headers);
    assert.equal(payment.status, 200, payment.text);
    assert.deepEqual(payment.body, { year: 2026, month: 2, paid: true });
    assert.equal(comment, 'Customer | private details | sec:3 | 2025: paid3 | 2026: paid1 paid2');
    const invalid = await call('PATCH', url, {
      action: 'payment', username: 'customer', year: 2026, month: 13, paid: true,
    }, headers);
    assert.equal(invalid.status, 400);
    const hotspotUrl = `/web/api/routers/${row.id}/hotspot`;
    const pages = { 'login.html': 'new login', 'status.html': 'new status', 'logout.html': 'new logout' };
    const malformed = await call('POST', hotspotUrl, { action: 'publish', pages: { 'login.html': 'only login' } }, headers);
    assert.equal(malformed.status, 400);
    assert.equal(writes.length, 0);
    const published = await call('POST', hotspotUrl, { action: 'publish', pages }, headers);
    assert.equal(published.status, 200, published.text);
    const backupId = published.body.backupId;
    assert.ok(backupId);
    assert.deepEqual(writes.slice(0, 3), Object.keys(pages).map((name) => `flash/hotspot/${name}.${backupId}.bak`));
    assert.equal(files.get('flash/hotspot/login.html').contents, 'new login');
    const restored = await call('POST', hotspotUrl, { action: 'restore', backupId }, headers);
    assert.equal(restored.status, 200, restored.text);
    assert.equal(files.get('flash/hotspot/login.html').contents, 'old login');
    assert.equal(files.get('flash/hotspot/status.html').contents, 'old status');
    assert.equal(files.get('flash/hotspot/logout.html').contents, 'old logout');
    assert.equal(files.get(`flash/hotspot/login.html.${restored.body.backupId}.bak`).contents, 'new login');
    const design = await call('POST', hotspotUrl, { action: 'design', template: {
      theme: 'emerald', name: 'Guest <net> $(username)', phone: '12345', welcome: 'Welcome', points: 'Shop A\nShop B',
    } }, headers);
    assert.equal(design.status, 200, design.text);
    const loginHtml = files.get('flash/hotspot/login.html').contents;
    assert.ok(loginHtml.includes('Guest &lt;net&gt; &#36;(username)'));
    assert.ok(loginHtml.includes('action="$(link-login-only)"'));
    assert.ok(loginHtml.includes('hotspotDoLogin'));
    assert.ok(loginHtml.includes('Shop A<br>Shop B'));
    assert.ok(files.get('flash/hotspot/status.html').contents.includes('$(link-logout)'));
    assert.ok(files.get('flash/hotspot/logout.html').contents.includes('$(link-login)'));
    const beforeInvalidDesign = writes.length;
    const invalidDesign = await call('POST', hotspotUrl, { action: 'design', template: {
      theme: '__proto__', name: 'Guest',
    } }, headers);
    assert.equal(invalidDesign.status, 400);
    assert.equal(writes.length, beforeInvalidDesign);
    const stored = db.prepare('SELECT api_password_enc FROM routers WHERE id = ?').get(row.id);
    assert.ok(!stored.api_password_enc.includes(config.password));
  });

  test('logout ends the client session', async () => {
    const out = await call('POST', '/web/api/logout', {}, { Cookie: globalThis.clientCookie });
    assert.equal(out.status, 200);
    const r = await call('GET', '/web/api/dashboard', undefined, { Cookie: globalThis.clientCookie });
    assert.equal(r.status, 401);
  });
});
