#!/usr/bin/env bash
# Run as the server operator from an extracted release or Git checkout.
set -euo pipefail
source_dir=$(cd -- "$(dirname -- "$0")/../server" && pwd -P)
health_url=${1:-http://127.0.0.1:8080/health}
target=$(systemctl show isp-server.service --property=WorkingDirectory --value)
[[ "$target" = /* && "$target" != / && -d "$target/src" && -f "$target/package.json" ]] || {
  echo "Check WorkingDirectory for isp-server.service before updating." >&2
  exit 1
}
[[ "$(realpath "$target")" != "$source_dir" ]] || {
  echo "Run the update from a separate checkout or extracted release." >&2
  exit 1
}
(cd -- "$source_dir" && npm test)
release=$(node -p 'require(process.argv[1]).version' "$source_dir/package.json")

sudo bash -s -- "$source_dir" "$target" "$health_url" "$release" <<'ROOT'
set -euo pipefail
source_dir=$1 target=$2 health_url=$3 release=$4
exec 9<"$target"
flock -n 9 || { echo 'Another update is running.' >&2; exit 1; }
backup=$(mktemp -d -- "$(dirname "$target")/isp-code-backup.XXXXXXXX")
echo "Code backup: $backup"
mkdir -p -- "$backup/new" "$backup/previous" "$backup/failed"
cp -R -- "$source_dir/src" "$backup/new/src"
chmod -R u=rwX,go=rX -- "$backup/new/src"
install -m 0644 -- "$source_dir/package.json" "$backup/new/package.json"

rollback() {
  local result=$?
  trap - EXIT
  if (( result == 0 )); then return; fi
  set +e
  systemctl stop isp-server.service
  for item in src package.json; do
    if [[ -e "$backup/previous/$item" ]]; then
      if [[ -e "$target/$item" ]]; then mv -T -- "$target/$item" "$backup/failed/$item"; fi
      mv -T -- "$backup/previous/$item" "$target/$item"
    fi
  done
  systemctl start isp-server.service
  echo "Update failed. The previous code was restored. Inspect journalctl -u isp-server." >&2
  exit "$result"
}
systemctl stop isp-server.service
trap rollback EXIT
for item in src package.json; do
  mv -T -- "$target/$item" "$backup/previous/$item"
  mv -T -- "$backup/new/$item" "$target/$item"
done
systemctl start isp-server.service
curl --fail --silent --show-error --retry 8 --retry-connrefused --retry-delay 1 --max-time 5 "$health_url" |
  node -e 'const fs = require("node:fs"); const h = JSON.parse(fs.readFileSync(0,"utf8")); if (h.status !== "ok" || h.version !== process.argv[1]) process.exit(1);' "$release"
trap - EXIT
echo "ISP Manager $release is healthy."
ROOT
