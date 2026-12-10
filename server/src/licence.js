// Signed licence tokens. The server signs with an Ed25519 private key; the app verifies with the public key.
// Token format: base64url(JSON payload) + "." + base64url(signature).
import { generateKeyPairSync, createPrivateKey, createPublicKey, sign, verify } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname } from 'node:path';

/**
 * Load the signing key from disk, creating it on first start with mode 600.
 * Path ':memory:' gives an ephemeral key, for tests only.
 */
export function loadSigningKeys(path) {
  if (path === ':memory:') {
    const { privateKey, publicKey } = generateKeyPairSync('ed25519');
    return { privateKey, publicKey };
  }
  if (!existsSync(path)) {
    mkdirSync(dirname(path), { recursive: true });
    const { privateKey } = generateKeyPairSync('ed25519');
    writeFileSync(path, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
  }
  const privateKey = createPrivateKey(readFileSync(path));
  return { privateKey, publicKey: createPublicKey(privateKey) };
}

export function signLicence(payload, privateKey) {
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  const sig = sign(null, Buffer.from(body), privateKey).toString('base64url');
  return `${body}.${sig}`;
}

/** Returns the payload when the signature is valid, otherwise null. */
export function verifyLicence(token, publicKey) {
  const [body, sig] = String(token ?? '').split('.');
  if (!body || !sig) return null;
  const ok = verify(null, Buffer.from(body), publicKey, Buffer.from(sig, 'base64url'));
  if (!ok) return null;
  try { return JSON.parse(Buffer.from(body, 'base64url').toString()); } catch { return null; }
}
