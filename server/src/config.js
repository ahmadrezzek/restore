// All settings come from environment variables, so nothing secret is written in the code.
import { randomBytes } from 'node:crypto';

const num = (v, d) => (v === undefined || v === '' ? d : Number(v));

export function loadConfig(env = process.env, overrides = {}) {
  const devKey = () => randomBytes(32).toString('hex');
  const cfg = {
    port: num(env.PORT, 8080),
    host: env.HOST || '127.0.0.1',
    dbPath: env.DB_PATH || './data/server.db',
    // 32 bytes as 64 hex characters. Router passwords are encrypted with it. Losing it loses them.
    masterKey: env.MASTER_KEY || '',
    adminKey: env.ADMIN_KEY || '',
    minPassword: num(env.MIN_PASSWORD, 8),
    maxDevices: num(env.MAX_DEVICES, 3),
    trialDays: num(env.TRIAL_DAYS, 14),
    trialMaxRouters: num(env.TRIAL_MAX_ROUTERS, 1),
    graceDays: num(env.GRACE_DAYS, 3),
    enrollTokenHours: num(env.ENROLL_TOKEN_HOURS, 24),
    publicUrl: env.PUBLIC_URL || 'https://api.example.com',
    // WireGuard
    tunnelBase: env.TUNNEL_BASE || '10.99.0.0',
    // Phones get addresses in their own range inside the hub network (never the routers' range).
    vpnBase: env.VPN_BASE || '10.99.200.0',
    wgEndpoint: env.WG_ENDPOINT || 'api.example.com',
    wgPort: num(env.WG_PORT, 51820),
    wgServerPublicKey: env.WG_SERVER_PUBLIC_KEY || '',
    wgServerAddress: env.WG_SERVER_ADDRESS || '10.99.0.1',
    // How peers are added on the MikroTik in front of the server: "none" (development) or "routeros".
    wgAdapter: env.WG_ADAPTER || 'none',
    wgRouterosUrl: env.WG_ROUTEROS_URL || 'https://192.168.10.1:8443',
    wgRouterosUser: env.WG_ROUTEROS_USER || '',
    wgRouterosPassword: env.WG_ROUTEROS_PASSWORD || '',
    wgRouterosFingerprint: env.WG_ROUTEROS_FINGERPRINT || '',
    wgInterface: env.WG_INTERFACE || 'wg-isp',
    onlineSeconds: num(env.ONLINE_SECONDS, 180),
    // Ed25519 key that signs licence tokens. Created on first start.
    licenceKeyPath: env.LICENCE_KEY_PATH || './data/licence-signing.pem',
    // Public site: download link for the Android app and the owner's WhatsApp number (digits, with country code).
    apkUrl: env.APK_URL || '',
    ownerWhatsapp: (env.OWNER_WHATSAPP || '').replace(/\D/g, ''),
    // Per-IP rate limits (attempts per minute).
    loginPerMinute: num(env.LOGIN_PER_MINUTE, 10),
    ...overrides,
  };
  if (!cfg.masterKey) {
    if (env.NODE_ENV === 'production') throw new Error('MASTER_KEY is required in production');
    cfg.masterKey = devKey();
  }
  if (!/^[0-9a-fA-F]{64}$/.test(cfg.masterKey)) throw new Error('MASTER_KEY must be 64 hex characters');
  if (!cfg.adminKey) {
    if (env.NODE_ENV === 'production') throw new Error('ADMIN_KEY is required in production');
    cfg.adminKey = '';
  } else if (cfg.adminKey.length < 24) {
    throw new Error('ADMIN_KEY must be at least 24 characters');
  }
  return cfg;
}
