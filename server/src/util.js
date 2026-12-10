import { createCipheriv, createDecipheriv, createHash, randomBytes, scryptSync, timingSafeEqual } from 'node:crypto';

export const sha256 = (s) => createHash('sha256').update(s).digest('hex');
export const token = (bytes = 32) => randomBytes(bytes).toString('base64url');
export const nowIso = () => new Date().toISOString();

// ---- passwords: scrypt with a random salt ------------------------------------------
export function hashPassword(password) {
  const salt = randomBytes(16);
  const key = scryptSync(password, salt, 32, { N: 16384, r: 8, p: 1 });
  return `scrypt$${salt.toString('hex')}$${key.toString('hex')}`;
}

export function verifyPassword(password, stored) {
  const [kind, saltHex, keyHex] = String(stored).split('$');
  if (kind !== 'scrypt' || !saltHex || !keyHex) return false;
  const key = scryptSync(password, Buffer.from(saltHex, 'hex'), 32, { N: 16384, r: 8, p: 1 });
  const want = Buffer.from(keyHex, 'hex');
  return key.length === want.length && timingSafeEqual(key, want);
}

// Used when the e-mail is unknown, so a wrong e-mail takes as long as a wrong password.
export const DUMMY_HASH = hashPassword('not-a-real-password');

export function safeEqual(a, b) {
  const x = Buffer.from(String(a)); const y = Buffer.from(String(b));
  return x.length === y.length && timingSafeEqual(x, y);
}

// ---- encryption of router passwords: AES-256-GCM -----------------------------------
export function encrypt(masterKeyHex, text) {
  const iv = randomBytes(12);
  const c = createCipheriv('aes-256-gcm', Buffer.from(masterKeyHex, 'hex'), iv);
  const enc = Buffer.concat([c.update(text, 'utf8'), c.final()]);
  return `v1.${iv.toString('base64url')}.${c.getAuthTag().toString('base64url')}.${enc.toString('base64url')}`;
}

export function decrypt(masterKeyHex, packed) {
  const [v, iv, tag, data] = String(packed).split('.');
  if (v !== 'v1') throw new Error('unknown format');
  const d = createDecipheriv('aes-256-gcm', Buffer.from(masterKeyHex, 'hex'), Buffer.from(iv, 'base64url'));
  d.setAuthTag(Buffer.from(tag, 'base64url'));
  return Buffer.concat([d.update(Buffer.from(data, 'base64url')), d.final()]).toString('utf8');
}

// ---- input rules --------------------------------------------------------------------
export function normalizeEmail(v) {
  const e = String(v ?? '').trim().toLowerCase();
  return /^[^\s@]{1,64}@[^\s@]{1,255}\.[^\s@]{2,}$/.test(e) && e.length <= 254 ? e : null;
}

const ARABIC_DIGITS = { '٠': '0', '١': '1', '٢': '2', '٣': '3', '٤': '4', '٥': '5', '٦': '6', '٧': '7', '٨': '8', '٩': '9' };

/** Phone with its country code, digits only: "+963 933 123 456" becomes "963933123456". */
export function normalizePhone(v) {
  let d = String(v ?? '').replace(/[٠-٩]/g, (c) => ARABIC_DIGITS[c]).replace(/[^0-9]/g, '');
  if (d.startsWith('00')) d = d.slice(2);
  return d.length >= 8 && d.length <= 15 && !d.startsWith('0') ? d : null;
}

export function cleanName(v, max = 60) {
  return String(v ?? '').replace(/[\u0000-\u001f]/g, '').trim().slice(0, max);
}

// ---- a small limiter, in memory ------------------------------------------------------
export class Limiter {
  constructor(max, windowMs) { this.max = max; this.windowMs = windowMs; this.hits = new Map(); }
  #fresh(key, now) {
    const l = (this.hits.get(key) ?? []).filter((t) => now - t < this.windowMs);
    this.hits.set(key, l);
    return l;
  }
  blocked(key, now = Date.now()) { return this.#fresh(key, now).length >= this.max; }
  hit(key, now = Date.now()) { this.#fresh(key, now).push(now); }
  clear(key) { this.hits.delete(key); }
}

/** The tunnel address for a router number: base 10.99.0.0 and number 300 give 10.99.1.44. */
export function tunnelIpFor(base, index) {
  const [a, b, c, d] = base.split('.').map(Number);
  let n = ((a << 24) | (b << 16) | (c << 8) | d) >>> 0;
  n = (n + index) >>> 0;
  return [(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255].join('.');
}
