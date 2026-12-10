import { Agent, request } from 'node:https';
import { connect } from 'node:tls';

export function callRouter(router, path, method = 'GET', body) {
  const payload = body === undefined ? undefined : JSON.stringify(body);
  const agent = new Agent();
  agent.createConnection = (_options, done) => {
    const socket = connect({ host: router.host, port: router.port, rejectUnauthorized: false });
    const failed = (error) => done(error);
    socket.once('error', failed);
    socket.setTimeout(8000, () => socket.destroy(new Error('RouterOS TLS timeout')));
    socket.once('secureConnect', () => {
      const fingerprint = socket.getPeerCertificate().fingerprint256?.replaceAll(':', '').toLowerCase();
      if (fingerprint !== router.fingerprint) {
        socket.destroy(new Error('RouterOS certificate mismatch'));
        return;
      }
      socket.removeListener('error', failed);
      done(null, socket);
    });
  };
  return new Promise((resolve, reject) => {
    const req = request({
      hostname: router.host, port: router.port, path: '/rest' + path, agent, method,
      headers: {
        Authorization: 'Basic ' + Buffer.from(router.username + ':' + router.password).toString('base64'),
        ...(payload ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } : {}),
      },
    }, (res) => {
      const chunks = [];
      let size = 0;
      res.on('error', reject);
      res.on('data', (chunk) => {
        size += chunk.length;
        if (size > 4 * 1024 * 1024) req.destroy(new Error('RouterOS response too large'));
        else chunks.push(chunk);
      });
      res.on('end', () => {
        if (res.statusCode < 200 || res.statusCode >= 300) { reject(new Error('RouterOS request failed')); return; }
        try {
          resolve(size ? JSON.parse(Buffer.concat(chunks)) : null);
        } catch (e) { reject(e); }
      });
    });
    req.on('error', reject);
    req.setTimeout(8000, () => req.destroy(new Error('RouterOS timeout')));
    req.end(payload);
  }).finally(() => agent.destroy());
}

export async function readRouter(router, path) {
  const rows = await callRouter(router, path);
  if (!Array.isArray(rows)) throw new Error('Unexpected RouterOS response');
  return rows;
}

const isPppoeSecret = (row) => row.service === 'pppoe' || row.service === 'any';
const validId = (id) => typeof id === 'string' && /^\*[a-f0-9]+$/i.test(id);

async function findSubscriber(router, username) {
  const name = encodeURIComponent(username);
  const rows = await readRouter(router, '/ppp/secret?name=' + name + '&.proplist=.id,name,service,comment');
  const matching = rows.filter((row) => row.name === username && isPppoeSecret(row) && validId(row['.id']));
  return matching.length === 1 ? matching[0] : null;
}

const yearSegment = /^(\d{4})\s*:\s*(.*)$/;
const monthToken = /^(paid|unpaid)(\d{1,2})$/i;

function updatePaymentComment(comment, year, month, paid) {
  const parts = comment ? comment.split('|') : [];
  let index = -1;
  let tokens = [];
  for (const [i, part] of parts.entries()) {
    const match = yearSegment.exec(part.trim());
    if (match && Number(match[1]) === year) {
      index = i;
      tokens = match[2].split(/\s+/).filter(Boolean);
    }
  }
  const updated = tokens.filter((token) => {
    const match = monthToken.exec(token);
    return !match || Number(match[2]) !== month;
  });
  updated.push((paid ? 'paid' : 'unpaid') + month);
  const segment = year + ': ' + updated.join(' ');
  if (index < 0) parts.push((parts.length ? ' ' : '') + segment);
  else parts[index] = (index ? ' ' : '') + segment + (index < parts.length - 1 ? ' ' : '');
  return parts.join('|');
}

const paymentWrites = new Set();

export async function setSubscriberPayment(router, username, year, month, paid) {
  const key = JSON.stringify([router.host, router.port, username]);
  if (paymentWrites.has(key)) return { conflict: true };
  paymentWrites.add(key);
  try {
    const subscriber = await findSubscriber(router, username);
    if (!subscriber) return null;
    const current = String(subscriber.comment ?? '');
    const comment = updatePaymentComment(current, year, month, paid);
    if (comment.length > 250 && comment.length > current.length) return { conflict: true };
    if (comment !== current) {
      await callRouter(router, '/ppp/secret/' + encodeURIComponent(subscriber['.id']), 'PATCH', { comment });
    }
    return { year, month, paid };
  } finally {
    paymentWrites.delete(key);
  }
}

function readPayments(comment) {
  const years = new Map();
  for (const part of String(comment ?? '').split('|')) {
    const match = yearSegment.exec(part.trim());
    if (!match) continue;
    const months = new Map();
    for (const token of match[2].split(/\s+/)) {
      const parsed = monthToken.exec(token);
      const month = parsed ? Number(parsed[2]) : 0;
      if (month >= 1 && month <= 12) months.set(month, parsed[1].toLowerCase() === 'paid');
    }
    years.set(Number(match[1]), months);
  }
  return [...years].flatMap(([year, months]) => [...months].map(([month, paid]) => ({ year, month, paid })));
}

export async function setSubscriberDisabled(router, username, disabled) {
  const subscriber = await findSubscriber(router, username);
  if (!subscriber) return null;
  const name = encodeURIComponent(username);
  await callRouter(router, '/ppp/secret/' + encodeURIComponent(subscriber['.id']), 'PATCH', { disabled: String(disabled) });
  if (!disabled) return { disabled };

  try {
    const sessions = await readRouter(router, '/ppp/active?name=' + name + '&.proplist=.id,name,service');
    for (const row of sessions) {
      if (row.service === 'pppoe' && row.name === username && validId(row['.id'])) {
        await callRouter(router, '/ppp/active/' + encodeURIComponent(row['.id']), 'DELETE');
      }
    }
    return { disabled, disconnected: true };
  } catch {
    return { disabled, disconnected: false };
  }
}

export async function readSubscribers(router) {
  const [secrets, sessions] = await Promise.all([
    readRouter(router, '/ppp/secret?.proplist=name,profile,service,disabled,comment'),
    readRouter(router, '/ppp/active?.proplist=name,service'),
  ]);
  const online = new Set(sessions.filter((row) => row.service === 'pppoe').map((row) => row.name));
  return secrets.filter(isPppoeSecret).map((row) => ({
    username: String(row.name ?? ''),
    name: String(row.comment ?? '').split('|')[0].trim(),
    profile: String(row.profile ?? ''),
    disabled: row.disabled === true || row.disabled === 'true',
    online: online.has(row.name),
    payments: readPayments(row.comment),
  }));
}

export async function readSectors(router) {
  const [entries, accounts] = await Promise.all([
    readRouter(router, '/tool/netwatch?.proplist=host,status,comment'),
    readRouter(router, '/ppp/secret?.proplist=service,comment'),
  ]);
  const counts = new Map();
  for (const row of accounts.filter(isPppoeSecret)) {
    const field = String(row.comment ?? '').split('|').map(s => s.trim()).filter(s => /^sec\s*:/i.test(s)).pop();
    const id = field?.match(/^sec\s*:\s*(\d+)$/i);
    if (id) counts.set(+id[1], (counts.get(+id[1]) ?? 0) + 1);
  }
  return entries.flatMap(row => {
    const [header, ...parts] = String(row.comment ?? '').split('|').map(s => s.trim()).filter(Boolean);
    const id = header?.match(/^Sector\s+(\d+)$/i);
    if (!id) return [];
    const name = parts.find(s => !/^(az|max|br)\s*:|^\d+(\.\d+)?\s*GHz$/i.test(s));
    return [{ number: +id[1], name, host: row.host, status: row.status, count: counts.get(+id[1]) ?? 0 }];
  }).sort((a, b) => a.number - b.number);
}
