/**
 * Owner panel: password + TOTP login, session cookie, protected API, audit trail.
 * Run: node --test test/owner.test.js
 */
import { test, describe, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { loadConfig } from '../src/config.js';
import { openDb } from '../src/db.js';
import { NoneAdapter } from '../src/wg.js';
import { createApp } from '../src/app.js';
import { createOwner } from '../src/owner.js';
import { totpAt, verifyTotp, base32Encode, base32Decode } from '../src/totp.js';

const OWNER_EMAIL = 'owner@example.com';
const OWNER_PASS = 'owner-password-123';

let server, base, db, cfg, secret, cookie;

async function call(method, path, body, headers = {}) {
  const opts = { method, headers: { ...headers } };
  if (body !== undefined) {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(body);
  }
  const res = await fetch(base + path, { ...opts, redirect: 'manual' });
  const text = await res.text();
  let json = {};
  try { json = JSON.parse(text); } catch { /* html or empty */ }
  return { status: res.status, body: json, text, headers: res.headers };
}

const withCookie = () => ({ Cookie: cookie });

before(async () => {
  cfg = loadConfig({}, {
    masterKey: 'e'.repeat(64),
    dbPath: ':memory:',
    minPassword: 8,
    licenceKeyPath: ':memory:',
    loginPerMinute: 1000,
    trialDays: 14,
  });
  db = openDb(':memory:');
  secret = createOwner(db, cfg, OWNER_EMAIL, OWNER_PASS).secret;
  server = createApp(db, cfg, new NoneAdapter());
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => new Promise((resolve) => server.close(resolve)));

describe('TOTP', () => {
  test('matches the RFC 6238 SHA-1 test vector (6 digits at t=59s)', () => {
    const rfcSecret = base32Encode(Buffer.from('12345678901234567890'));
    assert.equal(totpAt(rfcSecret, 59_000), '287082');
  });

  test('base32 round-trips', () => {
    const b = Buffer.from([0, 1, 2, 250, 251, 252, 253, 254, 255]);
    assert.deepEqual(base32Decode(base32Encode(b)), b);
  });

  test('a code from the wrong step is refused', () => {
    const now = Date.now();
    const old = totpAt(secret, now - 5 * 60_000);
    assert.equal(verifyTotp(secret, old, now), false);
  });
});

describe('owner login', () => {
  test('the panel page is served with a strict content security policy', async () => {
    const r = await call('GET', '/owner');
    assert.equal(r.status, 200);
    assert.match(r.headers.get('content-security-policy'), /script-src 'self'/);
    assert.equal(r.headers.get('x-frame-options'), 'DENY');
    assert.match(r.text, /<title>/);
  });

  test('protected endpoints refuse requests without a session', async () => {
    const r = await call('GET', '/owner/api/accounts');
    assert.equal(r.status, 401);
  });

  test('wrong password is refused even with the right code', async () => {
    const r = await call('POST', '/owner/api/login', { email: OWNER_EMAIL, password: 'nope-nope-nope', code: totpAt(secret, Date.now()) });
    assert.equal(r.status, 401);
  });

  test('right password with a wrong code is refused', async () => {
    const wrong = totpAt(secret, Date.now() - 120_000);
    const r = await call('POST', '/owner/api/login', { email: OWNER_EMAIL, password: OWNER_PASS, code: wrong });
    assert.equal(r.status, 401);
  });

  test('right password and code open a session cookie', async () => {
    const r = await call('POST', '/owner/api/login', { email: OWNER_EMAIL, password: OWNER_PASS, code: totpAt(secret, Date.now()) });
    assert.equal(r.status, 200, r.text);
    const setCookie = r.headers.get('set-cookie');
    assert.match(setCookie, /owner_sid=/);
    assert.match(setCookie, /HttpOnly/);
    assert.match(setCookie, /SameSite=Strict/);
    cookie = setCookie.split(';')[0];
  });

  test('the session identifies the owner', async () => {
    const r = await call('GET', '/owner/api/me', undefined, withCookie());
    assert.equal(r.status, 200);
    assert.equal(r.body.email, OWNER_EMAIL);
  });
});

describe('owner actions', () => {
  let accountId, licenceId;

  test('create a client account', async () => {
    const r = await call('POST', '/owner/api/accounts', {
      full_name: 'Client One', email: 'client1@example.com', phone: '963933700001',
      network_name: 'Net One', password: 'client-pass-1',
    }, withCookie());
    assert.equal(r.status, 200, r.text);
    accountId = r.body.id;
  });

  test('add a licence to the account (no serial yet: the client attaches it to their own router)', async () => {
    const r = await call('POST', `/owner/api/accounts/${accountId}/licences`, { days: 10 }, withCookie());
    assert.equal(r.status, 200, r.text);
    licenceId = r.body.id;
  });

  test('the account list shows the licence as active, with no serial until a router is added', async () => {
    const r = await call('GET', '/owner/api/accounts', undefined, withCookie());
    const acc = r.body.find((a) => a.id === accountId);
    assert.ok(acc);
    assert.equal(acc.licences.length, 1);
    assert.equal(acc.licences[0].serial, null);
    assert.equal(acc.licences[0].active, true);
  });

  test('extend the licence', async () => {
    const r = await call('POST', `/owner/api/licences/${licenceId}/extend`, { days: 30 }, withCookie());
    assert.equal(r.status, 200, r.text);
    assert.ok(Date.parse(r.body.expires_at) > Date.now() + 39 * 86_400_000);
  });

  test('disable and re-enable the account', async () => {
    const off = await call('POST', `/owner/api/accounts/${accountId}/disabled`, { disabled: true }, withCookie());
    assert.equal(off.body.disabled, true);
    const on = await call('POST', `/owner/api/accounts/${accountId}/disabled`, { disabled: false }, withCookie());
    assert.equal(on.body.disabled, false);
  });

  test('a password reset is accepted', async () => {
    const r = await call('POST', `/owner/api/accounts/${accountId}/password`, { password: 'client-pass-2' }, withCookie());
    assert.equal(r.status, 200, r.text);
  });

  test('the audit trail records the owner’s actions', async () => {
    const r = await call('GET', '/owner/api/audit', undefined, withCookie());
    assert.equal(r.status, 200);
    const actions = r.body.map((x) => x.action);
    for (const expected of ['owner.login', 'account.create', 'licence.create', 'licence.extend', 'account.password_reset']) {
      assert.ok(actions.includes(expected), `missing audit action ${expected}`);
    }
    assert.ok(r.body.every((x) => !x.actor || x.actor.startsWith('owner:') || x.actor === 'owner'));
  });

  test('logout ends the session', async () => {
    const out = await call('POST', '/owner/api/logout', {}, withCookie());
    assert.equal(out.status, 200);
    const after = await call('GET', '/owner/api/me', undefined, withCookie());
    assert.equal(after.status, 401);
  });
});

describe('routers and client activity', () => {
  let ownerCookie, clientToken, otherAccountId, clientAccountId;

  test('owner signs in again and creates a client with a licence and a router', async () => {
    const r = await call('POST', '/owner/api/login', { email: OWNER_EMAIL, password: OWNER_PASS, code: totpAt(secret, Date.now()) });
    assert.equal(r.status, 200);
    ownerCookie = r.headers.get('set-cookie').split(';')[0];

    const a = await call('POST', '/owner/api/accounts', {
      full_name: 'Client Two', email: 'client2@example.com', phone: '963933700002',
      network_name: 'Net Two', password: 'client-pass-2',
    }, { Cookie: ownerCookie });
    clientAccountId = a.body.id;

    const other = await call('POST', '/owner/api/accounts', {
      full_name: 'Other', email: 'other@example.com', phone: '963933700003',
      network_name: 'Net Three', password: 'other-pass-3',
    }, { Cookie: ownerCookie });
    otherAccountId = other.body.id;

    await call('POST', `/owner/api/accounts/${clientAccountId}/licences`, { serial: 'ROUTERTWO1', days: 30 }, { Cookie: ownerCookie });

    const login = await call('POST', '/auth/login', { email: 'client2@example.com', password: 'client-pass-2', client_id: 'c2', device_name: 'phone' });
    clientToken = login.body.token;
    const add = await call('POST', '/routers', { serial: 'ROUTERTWO1', name: 'Tower' }, { Authorization: `Bearer ${clientToken}` });
    assert.equal(add.status, 201, add.text);
  });

  test('the owner sees the router, marked offline because it has never reported', async () => {
    const r = await call('GET', '/owner/api/routers', undefined, { Cookie: ownerCookie });
    assert.equal(r.status, 200);
    const row = r.body.find((x) => x.serial === 'ROUTERTWO1');
    assert.ok(row, 'router listed');
    assert.equal(row.online, false);
    assert.equal(row.email, 'client2@example.com');
  });

  test('a router that reported recently is marked online', async () => {
    const enroll = await call('POST', `/routers/${(await call('GET', '/routers', undefined, { Authorization: `Bearer ${clientToken}` })).body[0].id}/enroll`, {}, { Authorization: `Bearer ${clientToken}` });
    const rid = enroll.body.tunnel_ip && (await call('GET', '/routers', undefined, { Authorization: `Bearer ${clientToken}` })).body[0].id;
    const ping = await call('POST', `/routers/${rid}/ping`, { public_key: 'BBBB'.repeat(11), latency_ms: 9 }, { Authorization: `Bearer ${enroll.body.enroll_token}` });
    assert.equal(ping.status, 200, ping.text);
    const r = await call('GET', '/owner/api/routers', undefined, { Cookie: ownerCookie });
    assert.equal(r.body.find((x) => x.serial === 'ROUTERTWO1').online, true);
  });

  test('the owner can remove a router, and the client no longer sees it', async () => {
    const before = await call('GET', '/routers', undefined, { Authorization: `Bearer ${clientToken}` });
    const routerId = before.body.find((x) => x.serial === 'ROUTERTWO1').id;

    const missing = await call('DELETE', '/owner/api/routers/999999', undefined, { Cookie: ownerCookie });
    assert.equal(missing.status, 404);

    const r = await call('DELETE', `/owner/api/routers/${routerId}`, undefined, { Cookie: ownerCookie });
    assert.equal(r.status, 200, r.text);

    const after = await call('GET', '/routers', undefined, { Authorization: `Bearer ${clientToken}` });
    assert.ok(!after.body.find((x) => x.id === routerId), 'router gone for the client');

    const audit = await call('GET', '/owner/api/audit', undefined, { Cookie: ownerCookie });
    assert.ok(audit.body.some((x) => x.action === 'router.remove' && x.account_id === clientAccountId));
  });

  test('deleting a router requires the owner session', async () => {
    const r = await call('DELETE', '/owner/api/routers/1');
    assert.equal(r.status, 401);
  });

  test('the client sees owner actions on its own account, not other accounts', async () => {
    const r = await call('GET', '/account/activity', undefined, { Authorization: `Bearer ${clientToken}` });
    assert.equal(r.status, 200);
    const actions = r.body.map((x) => x.action);
    assert.ok(actions.includes('account.create'), 'client sees its creation');
    assert.ok(actions.includes('licence.create'), 'client sees the licence added by the owner');
    assert.ok(r.body.every((x) => !String(x.detail).includes('Net Three')), 'no other account leaks');
    const owners = r.body.filter((x) => String(x.actor).startsWith('owner:'));
    assert.ok(owners.length >= 2, 'owner actions are visible to the client');
  });

  test('account info still works at its own path', async () => {
    const r = await call('GET', '/account', undefined, { Authorization: `Bearer ${clientToken}` });
    assert.equal(r.status, 200);
    assert.equal(r.body.email, 'client2@example.com');
  });
});
