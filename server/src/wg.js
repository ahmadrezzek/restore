// Adds and removes WireGuard peers on the MikroTik that sits in front of the server.
import { request } from 'node:https';
import { request as httpRequest } from 'node:http';

/** "none": only remembers the calls. For development and tests. */
export class NoneAdapter {
  constructor() { this.peers = new Map(); }
  async addPeer({ publicKey, tunnelIp, comment }) { this.peers.set(publicKey, { tunnelIp, comment }); }
  async removePeer({ publicKey }) { this.peers.delete(publicKey); }
}

/** RouterOS 7 REST: /interface/wireguard/peers. Uses a limited user, kept in the environment. */
export class RouterOsAdapter {
  constructor(cfg) { this.cfg = cfg; }

  #call(method, path, body) {
    const u = new URL(this.cfg.wgRouterosUrl + '/rest' + path);
    const secure = u.protocol === 'https:';
    const payload = body ? JSON.stringify(body) : undefined;
    const opts = {
      method, hostname: u.hostname, port: u.port || (secure ? 443 : 80), path: u.pathname + u.search, timeout: 8000,
      headers: {
        Authorization: 'Basic ' + Buffer.from(`${this.cfg.wgRouterosUser}:${this.cfg.wgRouterosPassword}`).toString('base64'),
        ...(payload ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } : {}),
      },
    };
    if (secure) {
      // The MikroTik has a self-signed certificate. When its fingerprint is given, only that certificate is accepted.
      opts.rejectUnauthorized = false;
      const want = this.cfg.wgRouterosFingerprint.replace(/:/g, '').toLowerCase();
      if (want) opts.checkServerIdentity = (_h, cert) => (cert.fingerprint256.replace(/:/g, '').toLowerCase() === want ? undefined : new Error('certificate fingerprint mismatch'));
    }
    return new Promise((resolve, reject) => {
      const req = (secure ? request : httpRequest)(opts, (res) => {
        let data = '';
        res.on('data', (c) => (data += c));
        res.on('end', () => {
          if (res.statusCode >= 200 && res.statusCode < 300) resolve(data ? JSON.parse(data) : null);
          else reject(new Error(`RouterOS ${res.statusCode}: ${data.slice(0, 200)}`));
        });
      });
      req.on('timeout', () => req.destroy(new Error('RouterOS timeout')));
      req.on('error', reject);
      if (payload) req.write(payload);
      req.end();
    });
  }

  async addPeer({ publicKey, tunnelIp, comment }) {
    await this.#call('PUT', '/interface/wireguard/peers', {
      interface: this.cfg.wgInterface, 'public-key': publicKey, 'allowed-address': `${tunnelIp}/32`, comment,
    });
  }

  async removePeer({ publicKey }) {
    const found = await this.#call('GET', `/interface/wireguard/peers?public-key=${encodeURIComponent(publicKey)}`);
    for (const p of found ?? []) await this.#call('DELETE', `/interface/wireguard/peers/${encodeURIComponent(p['.id'])}`);
  }
}

export function createAdapter(cfg) {
  return cfg.wgAdapter === 'routeros' ? new RouterOsAdapter(cfg) : new NoneAdapter();
}
