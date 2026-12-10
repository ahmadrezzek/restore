/**
 * Integration tests for the ISP server HTTP API.
 * Uses node:test, a fake WireGuard adapter, and an in-memory SQLite database.
 * Run: node --test test/
 */
import { test, describe, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { loadConfig } from '../src/config.js';
import { openDb } from '../src/db.js';
import { NoneAdapter } from '../src/wg.js';
import { createApp } from '../src/app.js';
import { verifyLicence } from '../src/licence.js';
import { createPublicKey } from 'node:crypto';

// ---- test client -------------------------------------------------------------------

function makeClient(base) {
  async function req(method, path, body, headers = {}) {
    const opts = { method, headers: { 'Content-Type': 'application/json', ...headers } };
    if (body) opts.body = JSON.stringify(body);
    const res = await fetch(base + path, opts);
    const json = await res.json().catch(() => ({}));
    return { status: res.status, body: json };
  }
  return {
    post: (path, body, h) => req('POST', path, body, h),
    get: (path, h) => req('GET', path, undefined, h),
    del: (path, h) => req('DELETE', path, undefined, h),
    auth: (token) => ({ Authorization: `Bearer ${token}` }),
  };
}

// ---- shared server setup -----------------------------------------------------------

let server, client, base;
const ADMIN_KEY = 'admin-key-for-testing-at-least-24-chars';
const ADMIN = { 'x-admin-key': ADMIN_KEY };

// Accounts are created by the app owner through the admin endpoint.
function adminPost(body) {
  return client.post('/admin/accounts', { full_name: 'Test Client', network_name: 'Test Net', ...body }, ADMIN);
}

// The owner adds a licence to the account. It authorises one router; which serial that is comes
// later, whenever the client adds their router from the app.
function adminLicence(accountId, extra = {}) {
  return client.post(`/admin/accounts/${accountId}/licences`, extra, ADMIN);
}

async function login(email, password, clientId = 'dev') {
  const r = await client.post('/auth/login', { email, password, client_id: clientId, device_name: 'Test' });
  return r.body.token;
}

before(async () => {
  const cfg = loadConfig({}, {
    masterKey: 'a'.repeat(64),
    adminKey: ADMIN_KEY,
    dbPath: ':memory:',
    maxDevices: 3,
    trialDays: 14,
    minPassword: 8,
    licenceKeyPath: ':memory:',
    loginPerMinute: 1000,
  });
  const db = openDb(':memory:');
  const wg = new NoneAdapter();
  server = createApp(db, cfg, wg);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  base = `http://127.0.0.1:${server.address().port}`;
  client = makeClient(base);
});

after(() => new Promise((resolve) => server.close(resolve)));

// ---- health ------------------------------------------------------------------------

describe('health', () => {
  test('GET /health returns ok', async () => {
    const r = await client.get('/health');
    assert.equal(r.status, 200);
    assert.equal(r.body.status, 'ok');
  });
});

// ---- account creation (owner only) -------------------------------------------------

describe('account creation', () => {
  test('public self-registration is no longer available', async () => {
    const r = await client.post('/auth/register', {
      email: 'open@example.com', phone: '963933000009', password: 'password123',
    });
    assert.equal(r.status, 404);
  });

  test('admin creation without the admin key is refused', async () => {
    const r = await client.post('/admin/accounts', {
      email: 'x@example.com', phone: '963933000008', password: 'password123', full_name: 'X', network_name: 'X',
    });
    assert.equal(r.status, 403);
  });

  test('valid account creation returns 200 and creates no licence by itself', async () => {
    const r = await adminPost({ email: 'test@example.com', phone: '963933000001', password: 'password123' });
    assert.equal(r.status, 200, JSON.stringify(r.body));
    const tok = await login('test@example.com', 'password123');
    const acct = await client.get('/account', client.auth(tok));
    assert.deepEqual(acct.body.licences, []);
  });

  test('duplicate email is rejected with 409', async () => {
    const r = await adminPost({ email: 'test@example.com', phone: '963933000002', password: 'password123' });
    assert.equal(r.status, 409);
  });

  test('invalid email is rejected with 400', async () => {
    const r = await adminPost({ email: 'not-an-email', phone: '963933000003', password: 'password123' });
    assert.equal(r.status, 400);
  });

  test('short password is rejected', async () => {
    const r = await adminPost({ email: 'short@example.com', phone: '963933000004', password: 'short' });
    assert.equal(r.status, 400);
  });

  test('invalid phone (starts with 0) is rejected', async () => {
    const r = await adminPost({ email: 'phone@example.com', phone: '0933000005', password: 'password123' });
    assert.equal(r.status, 400);
  });
});

// ---- login -------------------------------------------------------------------------

describe('login', () => {
  before(async () => {
    await adminPost({ email: 'login@example.com', phone: '963933100001', password: 'correctpass' });
  });

  test('correct credentials return a token', async () => {
    const r = await client.post('/auth/login', {
      email: 'login@example.com', password: 'correctpass', client_id: 'dev1', device_name: 'Phone',
    });
    assert.equal(r.status, 200);
    assert.ok(typeof r.body.token === 'string' && r.body.token.length > 10);
  });

  test('wrong password returns 401', async () => {
    const r = await client.post('/auth/login', {
      email: 'login@example.com', password: 'wrong', client_id: 'dev1', device_name: 'Phone',
    });
    assert.equal(r.status, 401);
  });

  test('unknown email returns 401 (not 404)', async () => {
    const r = await client.post('/auth/login', {
      email: 'nobody@example.com', password: 'password123', client_id: 'x', device_name: 'x',
    });
    assert.equal(r.status, 401);
  });
});

// ---- account -----------------------------------------------------------------------

describe('account', () => {
  let tok;
  before(async () => {
    await adminPost({ email: 'acct@example.com', phone: '963933200001', password: 'password123' });
    tok = await login('acct@example.com', 'password123', 'acct-dev');
  });

  test('GET /account returns email, name and licences', async () => {
    const r = await client.get('/account', client.auth(tok));
    assert.equal(r.status, 200);
    assert.equal(r.body.email, 'acct@example.com');
    assert.equal(r.body.network_name, 'Test Net');
    assert.ok(Array.isArray(r.body.licences));
    assert.ok(Array.isArray(r.body.devices));
  });

  test('GET /account without token returns 401', async () => {
    const r = await client.get('/account');
    assert.equal(r.status, 401);
  });
});

// ---- routers and licences ----------------------------------------------------------

describe('routers', () => {
  let tok, accountId, routerId;
  before(async () => {
    const created = await adminPost({ email: 'rt@example.com', phone: '963933300001', password: 'password123' });
    accountId = created.body.id;
    tok = await login('rt@example.com', 'password123', 'rt-dev');
  });

  test('POST /routers refuses an account with no active licence', async () => {
    const r = await client.post('/routers', { serial: 'RTR000001A', name: 'x' }, client.auth(tok));
    assert.equal(r.status, 403);
  });

  test('POST /routers with an active licence creates the router by its own serial', async () => {
    const lic = await adminLicence(accountId, { days: 30 });
    assert.equal(lic.status, 200, JSON.stringify(lic.body));
    const r = await client.post('/routers', { serial: 'rtr000001a', name: 'HQ router' }, client.auth(tok));
    assert.equal(r.status, 201, JSON.stringify(r.body));
    assert.equal(r.body.serial, 'RTR000001A');
    assert.ok(r.body.tunnel_ip.startsWith('10.99.'));
    // 10.99.0.1 belongs to the hub on the CCR and must never be given to a router.
    assert.notEqual(r.body.tunnel_ip, '10.99.0.1');
    routerId = r.body.id;
  });

  test('the same serial cannot be added twice', async () => {
    const r = await client.post('/routers', { serial: 'RTR000001A', name: 'again' }, client.auth(tok));
    assert.equal(r.status, 409);
  });

  test('one active account licence permits a second router', async () => {
    const r = await client.post('/routers', { serial: 'SECOND0001', name: 'y' }, client.auth(tok));
    assert.equal(r.status, 201);
    const routers = await client.get('/routers', client.auth(tok));
    assert.equal(routers.body.length, 2);
  });

  test('GET /routers lists the router with its serial', async () => {
    const r = await client.get('/routers', client.auth(tok));
    assert.equal(r.status, 200);
    assert.ok(r.body.some((x) => x.id === routerId && x.serial === 'RTR000001A'));
  });

  test('GET /routers/:id returns the router', async () => {
    const r = await client.get(`/routers/${routerId}`, client.auth(tok));
    assert.equal(r.status, 200);
    assert.equal(r.body.id, routerId);
  });

  test('POST /routers/:id/enroll returns a token and WireGuard config', async () => {
    const r = await client.post(`/routers/${routerId}/enroll`, {}, client.auth(tok));
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.ok(typeof r.body.enroll_token === 'string');
    assert.ok(r.body.expires_at);
  });

  test('POST /routers/:id/ping accepts the enroll token', async () => {
    const enroll = await client.post(`/routers/${routerId}/enroll`, {}, client.auth(tok));
    const ping = await client.post(
      `/routers/${routerId}/ping`,
      { public_key: 'AAAA'.repeat(11), latency_ms: 42 },
      client.auth(enroll.body.enroll_token),
    );
    assert.equal(ping.status, 200, JSON.stringify(ping.body));
  });

  test('DELETE /routers/:id removes the router and keeps its licence', async () => {
    const r = await client.del(`/routers/${routerId}`, client.auth(tok));
    assert.equal(r.status, 200);
    const check = await client.get(`/routers/${routerId}`, client.auth(tok));
    assert.equal(check.status, 404);
    const again = await client.post('/routers', { serial: 'RTR000001A', name: 'back' }, client.auth(tok));
    assert.equal(again.status, 201);
    routerId = again.body.id;
  });
});

describe('router replacement', () => {
  let tok, accountId, routerId;
  before(async () => {
    const created = await adminPost({ email: 'swap@example.com', phone: '963933310001', password: 'password123' });
    accountId = created.body.id;
    tok = await login('swap@example.com', 'password123', 'swap-dev');
    await adminLicence(accountId, { days: 30 });
    const r = await client.post('/routers', { serial: 'OLDRTR0001', name: 'Tower' }, client.auth(tok));
    routerId = r.body.id;

    // Another account's router already holds 'SPARE00002', for the duplicate-serial check below.
    const other = await adminPost({ email: 'swap-other@example.com', phone: '963933310002', password: 'password123' });
    await adminLicence(other.body.id, { days: 30 });
    const otherTok = await login('swap-other@example.com', 'password123', 'swap-other-dev');
    await client.post('/routers', { serial: 'SPARE00002', name: 'Other' }, client.auth(otherTok));
  });

  test('replacing with a serial already used by another router is refused', async () => {
    const r = await client.post(`/routers/${routerId}/replace`, { serial: 'SPARE00002' }, client.auth(tok));
    assert.equal(r.status, 409);
  });

  test('replacing keeps the account licence', async () => {
    const r = await client.post(`/routers/${routerId}/replace`, { serial: 'NEWRTR0003' }, client.auth(tok));
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.equal(r.body.serial, 'NEWRTR0003');
    const routers = await client.get('/routers', client.auth(tok));
    assert.equal(routers.body.find((x) => x.id === routerId).serial, 'NEWRTR0003');
    const acct = await client.get('/account', client.auth(tok));
    assert.equal(acct.body.licences.length, 1);
    assert.equal(acct.body.licences[0].serial, null);
  });

  test('the old serial is free again, so the router can be replaced back to it', async () => {
    const r = await client.post(`/routers/${routerId}/replace`, { serial: 'OLDRTR0001' }, client.auth(tok));
    assert.equal(r.status, 200, JSON.stringify(r.body));
    const acct = await client.get('/account', client.auth(tok));
    assert.equal(acct.body.licences[0].serial, null);
  });
});

// ---- device revocation -------------------------------------------------------------

describe('device revocation', () => {
  let tok;
  before(async () => {
    await adminPost({ email: 'rev@example.com', phone: '963933400001', password: 'password123' });
    tok = await login('rev@example.com', 'password123', 'rev-dev');
  });

  test('DELETE /auth/device revokes the token', async () => {
    const r = await client.del('/auth/device', client.auth(tok));
    assert.equal(r.status, 200);
    const r2 = await client.get('/account', client.auth(tok));
    assert.equal(r2.status, 401);
  });
});

// ---- admin -------------------------------------------------------------------------

describe('admin', () => {
  test('GET /admin/accounts with correct key returns a list', async () => {
    const r = await client.get('/admin/accounts', ADMIN);
    assert.equal(r.status, 200);
    assert.ok(Array.isArray(r.body));
    assert.ok(r.body.every((a) => 'licences' in a));
  });

  test('GET /admin/accounts without key returns 403', async () => {
    const r = await client.get('/admin/accounts');
    assert.equal(r.status, 403);
  });

  test('a wrong admin key is refused', async () => {
    const r = await client.get('/admin/accounts', { 'x-admin-key': 'x'.repeat(40) });
    assert.equal(r.status, 403);
  });
});

// ---- rate limiting -----------------------------------------------------------------

describe('rate limiting', () => {
  let limited, limitedBase;
  before(async () => {
    const cfg = loadConfig({}, {
      masterKey: 'b'.repeat(64), dbPath: ':memory:', minPassword: 8, licenceKeyPath: ':memory:',
      loginPerMinute: 2,
    });
    limited = createApp(openDb(':memory:'), cfg, new NoneAdapter());
    await new Promise((resolve) => limited.listen(0, '127.0.0.1', resolve));
    limitedBase = `http://127.0.0.1:${limited.address().port}`;
  });
  after(() => new Promise((resolve) => limited.close(resolve)));

  test('failed logins stop after the configured limit', async () => {
    const c = makeClient(limitedBase);
    const statuses = [];
    for (let i = 0; i < 3; i++) {
      const r = await c.post('/auth/login', { email: 'nobody@example.com', password: 'x', client_id: 'c', device_name: 'd' });
      statuses.push(r.status);
    }
    assert.deepEqual(statuses, [401, 401, 429]);
  });
});

// ---- licence tokens ----------------------------------------------------------------

describe('licence tokens', () => {
  let tok, publicKey, accountId, licenceId;
  before(async () => {
    const created = await adminPost({ email: 'lic@example.com', phone: '963944500001', password: 'password123' });
    accountId = created.body.id;
    tok = await login('lic@example.com', 'password123', 'lic-dev');
    const lic = await adminLicence(accountId, { days: 14 });
    licenceId = lic.body.id;
    await client.post('/routers', { serial: 'LICSERIAL01', name: 'HQ' }, client.auth(tok));
    const pk = await client.get('/licence/public-key');
    publicKey = createPublicKey(pk.body.public_key);
  });

  test('a signed-in device gets one token per licence that the app can verify', async () => {
    const r = await client.get('/licence/tokens', client.auth(tok));
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.equal(r.body.licences.length, 1);
    const payload = verifyLicence(r.body.licences[0].token, publicKey);
    assert.ok(payload, 'signature must verify');
    assert.equal(payload.account_id, accountId);
    // Account licences do not depend on router serials.
    assert.equal(payload.serial, null);
    assert.equal(payload.licence_id, licenceId);
    assert.ok(Date.parse(payload.offline_until) > Date.now());
  });

  test('a tampered token fails verification', async () => {
    const r = await client.get('/licence/tokens', client.auth(tok));
    const [body, sig] = r.body.licences[0].token.split('.');
    const forged = Buffer.from(JSON.stringify({ v: 2, account_id: 999, plan: 'pro' })).toString('base64url');
    assert.equal(verifyLicence(`${forged}.${sig}`, publicKey), null);
    assert.equal(verifyLicence(`${body}x.${sig}`, publicKey), null);
  });

  test('the owner can extend one licence', async () => {
    const before = await client.get('/licence/tokens', client.auth(tok));
    const beforeExp = Date.parse(verifyLicence(before.body.licences[0].token, publicKey).licence_expires_at);
    const r = await client.post(`/admin/licences/${licenceId}/extend`, { days: 30 }, ADMIN);
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.ok(Date.parse(r.body.expires_at) > beforeExp + 29 * 86400_000);
    const after = await client.get('/licence/tokens', client.auth(tok));
    assert.ok(Date.parse(verifyLicence(after.body.licences[0].token, publicKey).licence_expires_at) > beforeExp);
  });

  test('extend is refused without the admin key', async () => {
    const r = await client.post(`/admin/licences/${licenceId}/extend`, { days: 30 });
    assert.equal(r.status, 403);
  });

  test('a licence with zero days gets no token', async () => {
    const created = await adminPost({ email: 'expired@example.com', phone: '963944500002', password: 'password123' });
    await adminLicence(created.body.id, { days: 0 });
    const t = await login('expired@example.com', 'password123', 'exp-dev');
    const r = await client.get('/licence/tokens', client.auth(t));
    assert.equal(r.status, 200);
    assert.deepEqual(r.body.licences, []);
  });

  test('a token is refused without a device session', async () => {
    const r = await client.get('/licence/tokens');
    assert.equal(r.status, 401);
  });
});
