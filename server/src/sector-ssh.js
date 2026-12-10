import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { isIP } from 'node:net';
import { readFile } from 'node:fs/promises';

const exec = promisify(execFile);

async function sectorSession(accountId, routerId, host) {
  const file = process.env.ISP_SECTOR_SSH_CONFIG;
  if (!file || !isIP(host)) return null;
  const inventory = JSON.parse(await readFile(file, 'utf8'));
  const device = inventory.find(row =>
    row.accountId === accountId && row.routerId === routerId && row.host === host);
  if (!device) return null;
  const { user, keyFile, knownHosts, port = 22 } = device;
  if (!/^[a-zA-Z0-9_.][a-zA-Z0-9_.-]{0,63}$/.test(user) ||
      !Number.isInteger(port) || port < 1 || port > 65535 ||
      ![keyFile, knownHosts].every(path => typeof path === 'string' && /^\/[\w./-]+$/.test(path))) {
    throw new Error('Invalid sector SSH configuration');
  }

  return { device, args: [
    '-F', '/dev/null', '-T', '-oBatchMode=yes', '-oStrictHostKeyChecking=yes',
    '-oGlobalKnownHostsFile=/dev/null', '-oUserKnownHostsFile=' + knownHosts,
    '-oIdentitiesOnly=yes', '-oIdentityAgent=none', '-oConnectTimeout=5',
    '-i', keyFile, '-p', String(port), '-l', user, '--', host,
  ] };
}

const fields = {
  identity: 'resolv.host.1.name',
  ssid: 'wireless.1.ssid',
  frequency: 'radio.1.freq',
  channelWidth: 'radio.1.chanbw',
};

async function run(command, args, input = '') {
  const result = exec(command, args, { timeout: 12000, maxBuffer: 16384 });
  result.child.stdin.on('error', () => {});
  result.child.stdin.end(input);
  return (await result).stdout;
}

function ssh(session, command, input) {
  return run('/usr/bin/ssh', [...session.args, command], input);
}

export async function readSectorSettings(accountId, routerId, host) {
  const session = await sectorSession(accountId, routerId, host);
  if (!session) return null;
  const stdout = await ssh(session,
    "grep -E '^(resolv[.]host[.]1[.]name|wireless[.]1[.]ssid|radio[.]1[.](freq|chanbw))=' /tmp/system.cfg");
  const values = new Map(stdout.split(/\r?\n/).filter(line => line.includes('=')).map(line => {
    const separator = line.indexOf('=');
    return [line.slice(0, separator), line.slice(separator + 1)];
  }));
  return {
    ...Object.fromEntries(Object.entries(fields).map(([field, key]) => [field, values.get(key) ?? ''])),
    options: session.device.writeOptions ? {
      channels: session.device.writeOptions.channels,
      wirelessPassword: Boolean(session.device.writeOptions.wirelessPasswordKey),
      loginPassword: Boolean(session.device.writeOptions.loginPasswordKey),
    } : null,
  };
}

const activeWrites = new Set();

export async function saveSectorSettings(accountId, routerId, host, settings) {
  const session = await sectorSession(accountId, routerId, host);
  const options = session?.device.writeOptions;
  if (!options) return { status: 409 };
  if (typeof settings?.identity !== 'string' || !/^[a-zA-Z0-9][a-zA-Z0-9.-]{0,62}$/.test(settings.identity ?? '') ||
      typeof settings.ssid !== 'string' || Buffer.byteLength(settings.ssid) > 32 ||
      !settings.ssid.trim() || /[\x00-\x1f\x7f]/.test(settings.ssid) ||
      !Array.isArray(options.channels) || !options.channels.some(channel =>
        channel.frequency === settings.frequency && channel.channelWidth === settings.channelWidth) ||
      !/^\d{4}$/.test(settings.frequency ?? '') || !/^\d{1,3}$/.test(settings.channelWidth ?? '')) {
    return { status: 400 };
  }

  const lock = JSON.stringify([host, session.device.port ?? 22]);
  if (activeWrites.has(lock)) return { status: 409 };
  activeWrites.add(lock);
  try {
    const changes = new Map(Object.entries(fields).map(([field, key]) => [key, settings[field]]));
    const { wirelessPassword = '', loginPassword = '' } = settings;
    const validPassword = value => typeof value === 'string' &&
      value.length >= 8 && value.length <= 63 && !/[^ -~]/.test(value);
    if (wirelessPassword !== '') {
      if (!/^wpasupplicant\.profile\.\d+\.psk$/.test(options.wirelessPasswordKey ?? '') ||
          !(validPassword(wirelessPassword) ||
            typeof wirelessPassword === 'string' && wirelessPassword.length === 64 && /^[a-fA-F0-9]+$/.test(wirelessPassword))) return { status: 400 };
      changes.set(options.wirelessPasswordKey, wirelessPassword);
    }
    if (loginPassword !== '') {
      if (!/^users\.\d+\.password$/.test(options.loginPasswordKey ?? '') ||
          !validPassword(loginPassword)) return { status: 400 };
      const hash = (await run('/usr/bin/openssl', ['passwd', '-1', '-stdin'], loginPassword + '\n')).trim();
      if (!/^\$1\$[./A-Za-z0-9]{1,8}\$[./A-Za-z0-9]{22}$/.test(hash)) throw new Error('Password hash failed');
      changes.set(options.loginPasswordKey, hash);
    }

    const input = [...changes].map(([key, value]) => key + '=' + value).join('\n') + '\n';
    const command = [
      'umask 077',
      'stage=$(mktemp -d /tmp/isp-sector.XXXXXX) || exit 1',
      `trap 'rm -rf "$stage"' EXIT`,
      'cat > "$stage/changes" || exit 1',
      `awk '{
        key = substr($0, 1, index($0, "=") - 1)
        if (NR == FNR) { changes[key] = $0; next }
        if (key in changes) { seen[key]++; print changes[key]; next }
        print
      } END {
        for (key in changes) if (seen[key] != 1) exit 1
      }' "$stage/changes" /tmp/system.cfg > "$stage/system.cfg" || exit 1`,
      'mkdir /tmp/isp-sector-pending 2>/dev/null || { test -d /tmp/isp-sector-pending || exit 1; echo ISP_SECTOR_PENDING; exit 0; }',
      'cfgmtd -f "$stage/system.cfg" -w && echo ISP_SECTOR_SAVED',
    ].join('; ');
    const result = (await ssh(session, command, input)).trim().split(/\r?\n/).at(-1);
    if (result === 'ISP_SECTOR_PENDING') return { status: 409, pending: true };
    if (result !== 'ISP_SECTOR_SAVED') throw new Error('Sector save was not confirmed');
    return { status: 200 };
  } finally {
    activeWrites.delete(lock);
  }
}
