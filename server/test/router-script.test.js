/**
 * Router enrollment script and heartbeat: generation, one-time enroll token, long-term router token, metrics.
 * Run: node --test test/router-script.test.js
 */
import { test, describe, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { loadConfig } from '../src/config.js';
import { openDb } from '../src/db.js';
import { NoneAdapter } from '../src/wg.js';
import { createApp } from '../src/app.js';
import { buildEnrollScript, rsEscape } from '../src/routeros-script.js';
import { hashPassword, nowIso } from '../src/util.js';

const SERVER_KEY = 'aP3syXaeKgXOJnduePREpXCVG3eRKLxoETXgYctSOiA=';
let server, base, db, clientToken, routerId, wg;

async function call(method, path, body, headers = {}) {
  const opts = { method, headers: { ...headers } };
  if (body !== undefined) { opts.headers['Content-Type'] = 'application/json'; opts.body = JSON.stringify(body); }
  const res = await fetch(base + path, opts);
  const text = await res.text();
  let json = {};
  try { json = JSON.parse(text); } catch { /* script */ }
  return { status: res.status, body: json, text };
}

describe('script generation', () => {
  test('rsEscape protects quotes, backslashes and dollar signs', () => {
    assert.equal(rsEscape('a"b$c\\d'), 'a\\"b\\$c\\\\d');
  });

  test('the script carries the router id, the enroll token and the server key, and nothing unsafe', () => {
    const s = buildEnrollScript({
      routerId: 7, enrollToken: 'abc_DEF-123', serverPublicKey: SERVER_KEY, endpoint: '149.50.231.168',
      endpointPort: 51820, serverTunnelIp: '10.99.0.1', tunnelIp: '10.99.0.9', baseUrl: 'https://aramtek.tech',
    });
    assert.match(s, /:local rid 7/);
    assert.match(s, /:local enrollToken "abc_DEF-123"/);
    assert.match(s, new RegExp(`public-key="${SERVER_KEY.replace(/[+/=]/g, '\\$&')}"`));
    assert.match(s, /allowed-address=10\.99\.0\.0\/16/);
    assert.match(s, /address=10\.99\.0\.9\/32/);
    assert.match(s, /check-certificate=yes/);
    assert.match(s, /heartbeat/);
  });

  test('the heartbeat token is embedded as a quoted literal, not a bare word RouterOS would try to parse', () => {
    const s = buildEnrollScript({
      routerId: 7, enrollToken: 'abc_DEF-123', serverPublicKey: SERVER_KEY, endpoint: '149.50.231.168',
      endpointPort: 51820, serverTunnelIp: '10.99.0.1', tunnelIp: '10.99.0.9', baseUrl: 'https://aramtek.tech',
    });
    const m = s.match(/:local ev \("([\s\S]*)" \. \$rtoken \. "([\s\S]*)"\)/);
    assert.ok(m, 'ev expression present');
    // Undo RouterOS's own string-literal escaping (the inverse of rsEscape), as the router would at run time.
    const unescape = (t) => t.replace(/\\(.)/g, '$1');
    const before = unescape(m[1]);
    const after = unescape(m[2]);
    const TOKEN = 'FAKE-ROUTER-TOKEN-VALUE-0001';
    const storedScript = before + TOKEN + after;
    assert.match(storedScript, new RegExp(`"${TOKEN}"`), 'the token must sit inside its own quoted literal');
    assert.doesNotMatch(storedScript, new RegExp(`[^"]${TOKEN}[^"]`), 'the token must not appear as a bare, unquoted word');
    // $c/$f/$t must stay as real variable references in the stored script, not be spliced in early.
    assert.match(storedScript, /\$c|\$f|\$t/);
  });

  test('the script removes any previous ARAM-TEK setup before recreating it', () => {
    const s = buildEnrollScript({
      routerId: 7, enrollToken: 'abc_DEF-123', serverPublicKey: SERVER_KEY, endpoint: '149.50.231.168',
      endpointPort: 51820, serverTunnelIp: '10.99.0.1', tunnelIp: '10.99.0.9', baseUrl: 'https://aramtek.tech',
    });
    // The scheduler, tunnel address, peer and wg-isp interface are each removed before being added again.
    assert.match(s, /find name="aramtek-heartbeat"\]\] > 0\) do=\{remove/);
    assert.match(s, /find interface="wg-isp"\]\] > 0\) do=\{remove/);
    assert.match(s, /find name="wg-isp"\]\] > 0\) do=\{remove/);
    // The cleanup must run before the fresh `add` lines, not after.
    const cleanupEnd = s.indexOf('# --- fresh setup');
    const firstAdd = s.indexOf('add name="wg-isp"');
    assert.ok(cleanupEnd > 0 && cleanupEnd < firstAdd, 'cleanup happens before the interface is recreated');
  });

  test('unsafe input is refused rather than written into the script', () => {
    assert.throws(() => buildEnrollScript({
      routerId: 1, enrollToken: 'x"; /system reset-configuration; "', serverPublicKey: SERVER_KEY,
      endpoint: '149.50.231.168', endpointPort: 51820, serverTunnelIp: '10.99.0.1', tunnelIp: '10.99.0.2', baseUrl: 'https://aramtek.tech',
    }));
    assert.throws(() => buildEnrollScript({
      routerId: 1, enrollToken: 'abc', serverPublicKey: SERVER_KEY, endpoint: '149.50.231.168; evil',
      endpointPort: 51820, serverTunnelIp: '10.99.0.1', tunnelIp: '10.99.0.2', baseUrl: 'https://aramtek.tech',
    }));
  });
});

describe('enrollment and heartbeat over HTTP', () => {
  before(async () => {
    const cfg = loadConfig({}, {
      masterKey: 'd'.repeat(64), dbPath: ':memory:', minPassword: 8, licenceKeyPath: ':memory:',
      loginPerMinute: 1000, publicUrl: 'https://aramtek.tech', wgServerPublicKey: SERVER_KEY,
      wgEndpoint: '149.50.231.168', wgPort: 51820,
    });
    db = openDb(':memory:');
    const acc = Number(db.prepare(
      'INSERT INTO accounts (email, phone, password_hash, full_name, network_name, created_at, activated_at) VALUES (?, ?, ?, ?, ?, ?, ?)',
    ).run('rs@example.com', '963933900001', hashPassword('router-pass-1'), 'RS', 'RS Net', nowIso(), nowIso()).lastInsertRowid);
    db.prepare("INSERT INTO licences (account_id, serial, plan, status, starts_at, expires_at, created_at) VALUES (?, 'SCRIPTSN01', 'trial', 'active', ?, ?, ?)")
      .run(acc, nowIso(), new Date(Date.now() + 86_400_000).toISOString(), nowIso());
    wg = new NoneAdapter();
    server = createApp(db, cfg, wg);
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    base = `http://127.0.0.1:${server.address().port}`;
    const login = await call('POST', '/auth/login', { email: 'rs@example.com', password: 'router-pass-1', client_id: 'rs', device_name: 'rs' });
    clientToken = login.body.token;
    const add = await call('POST', '/routers', { serial: 'SCRIPTSN01', name: 'Mast' }, { Authorization: `Bearer ${clientToken}` });
    routerId = add.body.id;
  });
  after(() => new Promise((resolve) => server.close(resolve)));

  let enrollToken;
  test('the client gets a script with a fresh enroll token', async () => {
    const r = await call('GET', `/routers/${routerId}/script`, undefined, { Authorization: `Bearer ${clientToken}` });
    assert.equal(r.status, 200, r.text);
    const m = r.text.match(/:local enrollToken "([^"]+)"/);
    assert.ok(m, 'token present');
    enrollToken = m[1];
    assert.ok(!r.text.includes('PRIVATE'), 'no private key material');
  });

  test('the script is refused without a session', async () => {
    const r = await call('GET', `/routers/${routerId}/script`);
    assert.equal(r.status, 401);
  });

  test('the router enrolls with its public key and receives a long-term token', async () => {
    const r = await call('POST', `/routers/${routerId}/ping`, { public_key: 'PUBKEYROUTER0000000000000000000000000001=' }, { Authorization: `Bearer ${enrollToken}` });
    assert.equal(r.status, 200, r.text);
    assert.ok(typeof r.body.router_token === 'string' && r.body.router_token.length > 20);
    globalThis.routerToken = r.body.router_token;
  });

  test('the enroll token cannot be used a second time', async () => {
    const r = await call('POST', `/routers/${routerId}/ping`, { public_key: 'PUBKEYROUTER0000000000000000000000000001=' }, { Authorization: `Bearer ${enrollToken}` });
    assert.equal(r.status, 401);
  });

  test('heartbeats with the long-term token store CPU and memory', async () => {
    const r = await call('POST', `/routers/${routerId}/heartbeat`, { cpu: 12, mem_free: 500000, mem_total: 1000000 }, { Authorization: `Bearer ${globalThis.routerToken}` });
    assert.equal(r.status, 200, r.text);
    const row = db.prepare('SELECT cpu, mem_free_kb, mem_total_kb FROM metrics WHERE router_id = ? ORDER BY id DESC LIMIT 1').get(routerId);
    // 500000 bytes and 1000000 bytes, stored as kilobytes
    assert.deepEqual({ ...row }, { cpu: 12, mem_free_kb: 488, mem_total_kb: 977 });
  });

  test('a heartbeat with a wrong token is refused', async () => {
    const r = await call('POST', `/routers/${routerId}/heartbeat`, { cpu: 1 }, { Authorization: 'Bearer nope' });
    assert.equal(r.status, 401);
  });

  test('a heartbeat with out-of-range values is clamped, not trusted', async () => {
    await call('POST', `/routers/${routerId}/heartbeat`, { cpu: 9999, mem_free: -5 }, { Authorization: `Bearer ${globalThis.routerToken}` });
    const row = db.prepare('SELECT cpu, mem_free_kb FROM metrics WHERE router_id = ? ORDER BY id DESC LIMIT 1').get(routerId);
    assert.equal(row.cpu, 100);
    assert.equal(row.mem_free_kb, null);
  });

  test('the router is marked online after a heartbeat', async () => {
    const r = await call('GET', '/routers', undefined, { Authorization: `Bearer ${clientToken}` });
    const row = r.body.find((x) => x.id === routerId);
    assert.ok(row.last_seen);
    // The client sees its router's latest CPU/memory too, not just the owner panel.
    assert.equal(row.cpu, 100);
    assert.equal(row.mem_free_kb, null);
  });

  test('a fresh script run (new key pair) replaces the old hub peer instead of being rejected', async () => {
    assert.ok(wg.peers.has('PUBKEYROUTER0000000000000000000000000001='), 'old peer present before re-enroll');

    const s = await call('GET', `/routers/${routerId}/script`, undefined, { Authorization: `Bearer ${clientToken}` });
    const token2 = s.text.match(/:local enrollToken "([^"]+)"/)[1];

    const r = await call('POST', `/routers/${routerId}/ping`, { public_key: 'PUBKEYROUTER0000000000000000000000000002=' }, { Authorization: `Bearer ${token2}` });
    assert.equal(r.status, 200, r.text);

    assert.ok(!wg.peers.has('PUBKEYROUTER0000000000000000000000000001='), 'stale hub peer removed');
    assert.ok(wg.peers.has('PUBKEYROUTER0000000000000000000000000002='), 'new hub peer added');

    const row = db.prepare('SELECT public_key FROM routers WHERE id = ?').get(routerId);
    assert.equal(row.public_key, 'PUBKEYROUTER0000000000000000000000000002=');
  });
});
