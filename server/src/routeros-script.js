/**
 * RouterOS 7 scripts generated for one router. The customer pastes the enrollment script into a terminal on the router.
 *
 * What the enrollment script does on the router:
 *   1. creates the wg-isp interface (RouterOS generates the private key; it never leaves the router),
 *   2. adds the hub as a peer and gives the router its tunnel address,
 *   3. sends its PUBLIC key to the server with the one-time enroll token,
 *   4. stores the long-term router token it receives, and schedules a heartbeat every minute.
 *
 * Heartbeat reports CPU and memory, and it authenticates with the long-term token only.
 */

/** Escape text for use inside a RouterOS double-quoted string literal. */
export function rsEscape(s) {
  return String(s).replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/\$/g, '\\$');
}

// Values come from the server. Tokens are base64url, so they contain no quotes, no $ and no spaces.
const safeToken = (v) => {
  if (!/^[A-Za-z0-9_-]+$/.test(String(v))) throw new Error('unsafe token');
  return String(v);
};
const safeNumber = (v) => {
  if (!Number.isInteger(Number(v))) throw new Error('unsafe number');
  return String(Number(v));
};
const safeIp = (v) => {
  if (!/^\d{1,3}(\.\d{1,3}){3}$/.test(String(v))) throw new Error('unsafe address');
  return String(v);
};
const safeKey = (v) => {
  if (!/^[A-Za-z0-9+/=]{20,64}$/.test(String(v))) throw new Error('unsafe key');
  return String(v);
};
const safeUrl = (v) => {
  if (!/^https:\/\/[a-z0-9.-]+$/i.test(String(v))) throw new Error('unsafe url');
  return String(v);
};

/**
 * The heartbeat code that runs every minute. It is built once here, then stored in the router's
 * scheduler with the long-term token inserted at run time. The token itself is not in the paste script.
 */
function heartbeatSource(baseUrl, routerId) {
  return [
    ':local c [/system resource get cpu-load]',
    ':local f [/system resource get free-memory]',
    ':local t [/system resource get total-memory]',
    // $RTOKEN is replaced by the literal "<token>" (quoted) once the real token is known, so the
    // stored scheduler script holds a real string literal, not a bare word RouterOS would try to parse.
    `/tool fetch url="${baseUrl}/routers/${routerId}/heartbeat" http-method=post http-header-field=("Authorization: Bearer " . "$RTOKEN" . ",Content-Type: application/json") http-data=("{\\"cpu\\":" . $c . ",\\"mem_free\\":" . $f . ",\\"mem_total\\":" . $t . "}") output=none check-certificate=yes`,
  ].join('\n');
}

// Whole tunnel network. The router accepts packets from the hub and from phones that reach it through the hub.
// Must match the hub's WireGuard network (10.99.0.0/16).
const TUNNEL_NET = '10.99.0.0/16';

export function buildEnrollScript({ routerId, enrollToken, serverPublicKey, endpoint, endpointPort, serverTunnelIp, tunnelIp, baseUrl }) {
  const base = safeUrl(baseUrl);
  const rid = safeNumber(routerId);
  const tok = safeToken(enrollToken);
  const serverKey = safeKey(serverPublicKey);
  const ep = safeIp(endpoint);
  const port = safeNumber(endpointPort);
  const hubTunnel = safeIp(serverTunnelIp);
  const ownTunnel = safeIp(tunnelIp);

  // The heartbeat source is split around $RTOKEN, then escaped once for the string literal that builds $ev.
  const src = heartbeatSource(base, rid);
  const [before, after] = src.split('$RTOKEN');
  const evExpr = `("${rsEscape(before)}" . $rtoken . "${rsEscape(after)}")`;

  return [
    '# ARAM-TEK enrollment for this router. Paste the whole block into a terminal on the router.',
    '# Always safe to re-run: it first removes any previous ARAM-TEK setup on this router (scheduler,',
    '# tunnel address, peer, wg-isp interface), then builds everything fresh with a new key pair.',
    `:local base "${base}"`,
    `:local rid ${rid}`,
    `:local enrollToken "${tok}"`,
    '# --- clean up any previous ARAM-TEK setup on this router -----------------------------------',
    '/system scheduler',
    ':if ([:len [find name="aramtek-heartbeat"]] > 0) do={remove [find name="aramtek-heartbeat"]}',
    '/ip address',
    ':if ([:len [find interface="wg-isp"]] > 0) do={remove [find interface="wg-isp"]}',
    '/interface wireguard peers',
    ':if ([:len [find interface="wg-isp"]] > 0) do={remove [find interface="wg-isp"]}',
    '/interface wireguard',
    ':if ([:len [find name="wg-isp"]] > 0) do={remove [find name="wg-isp"]}',
    '# --- fresh setup ----------------------------------------------------------------------------',
    'add name="wg-isp" listen-port=13231 comment="ARAM-TEK"',
    ':local pub [/interface wireguard get [find name="wg-isp"] public-key]',
    '/interface wireguard peers',
    `add interface="wg-isp" public-key="${serverKey}" endpoint-address=${ep} endpoint-port=${port} allowed-address=${TUNNEL_NET} persistent-keepalive=25s comment="aramtek-server"`,
    '/ip address',
    `add address=${ownTunnel}/32 interface="wg-isp" comment="aramtek"`,
    ':local res [/tool fetch url=($base . "/routers/" . $rid . "/ping") http-method=post http-header-field=("Authorization: Bearer " . $enrollToken . ",Content-Type: application/json") http-data=("{\\"public_key\\":\\"" . $pub . "\\"}") output=user as-value check-certificate=yes]',
    ':local j [:deserialize from=json value=($res->"data")]',
    ':local rtoken ($j->"router_token")',
    ':if ([:len $rtoken] = 0) do={:error "enrollment failed: the server did not accept this router. Check the output above and the router clock."}',
    '/system scheduler',
    `:local ev ${evExpr}`,
    'add name="aramtek-heartbeat" interval=1m on-event=$ev',
    ':put "ARAM-TEK: enrolled fresh. Heartbeat runs every minute."',
    '',
  ].join('\n');
}
