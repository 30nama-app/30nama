#!/usr/bin/env bash
# Private in-place update. Keeps the existing application ID and Samsung author certificate.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# Personal values (TV address and signing certificate fingerprint) live in private/tv.env, which git ignores.
TV_IP_DEFAULT=''
AUTHOR_FINGERPRINT=''
if [[ -f "$ROOT/private/tv.env" ]]; then source "$ROOT/private/tv.env"; fi
TV_IP="${1:-$TV_IP_DEFAULT}"
if [[ -z "$TV_IP" || -z "$AUTHOR_FINGERPRINT" ]]; then
  echo 'Copy tv.env.example to private/tv.env and fill it in first. For a first install, see docs/INSTALL-TV.md.' >&2
  exit 1
fi
LOCAL_IP="${2:-$(ipconfig getifaddr en0)}"
DATA="$HOME/Library/Application Support/Apps2Samsung"
CERT="$DATA/Certificate/Jelly2Sams - Public"
APP_ID='Nama30TvAp.Nama30TV'
CLI="${APPS2SAMSUNG_CLI:-$HOME/Library/Application Support/30nama-tv-installer/v3.3.1/apps2samsung-cli}"
if [[ ! -x "$CLI" ]]; then
  CLI=$(command -v apps2samsung-cli || true)
fi
if [[ ! -x "$CLI" ]]; then
  echo 'Apps2Samsung CLI not found. Download the current official Apple silicon CLI release or set APPS2SAMSUNG_CLI.' >&2
  exit 1
fi
if [[ ! -f "$CERT/signed_author.cer" || ! -f "$CERT/signed_distributor.cer" || ! -f "$CERT/author.p12" || ! -f "$CERT/distributor.p12" ]]; then
  echo 'The original certificate profile is missing. Restore the existing Apps2Samsung certificate backup before updating.' >&2
  exit 1
fi
ACTUAL=$(openssl x509 -in "$CERT/signed_author.cer" -noout -sha256 -fingerprint | cut -d= -f2 | tr -d ':')
if [[ "$ACTUAL" != "$AUTHOR_FINGERPRINT" ]]; then
  echo 'Author certificate does not match the installed app. Preserve and restore the original signing identity before updating.' >&2
  exit 1
fi
openssl x509 -in "$CERT/signed_author.cer" -checkend 0 -noout >/dev/null
openssl x509 -in "$CERT/signed_distributor.cer" -checkend 0 -noout >/dev/null
VERSION=$(python3 - "$ROOT" <<'PY'
import json, sys, xml.etree.ElementTree as ET
from pathlib import Path
root = Path(sys.argv[1]); widget = ET.parse(root / 'tizen-app/config.xml').getroot()
app = widget.find('{http://tizen.org/ns/widgets}application')
assert widget.attrib['id'] == 'http://yourdomain.com/Nama30TV', 'Widget ID changed'
assert app.attrib['id'] == 'Nama30TvAp.Nama30TV' and app.attrib['package'] == 'Nama30TvAp', 'App identity changed'
assert widget.attrib['version'] == json.loads((root/'package.json').read_text())['version'], 'Version mismatch'
print(widget.attrib['version'])
PY
)
# Bound a silent local CLI session. Terminating the client does not uninstall the TV app.
run_with_idle_timeout() {
  python3 - "$@" <<'PY_RUN'
import os, select, subprocess, sys
idle = int(sys.argv[1])
process = subprocess.Popen(sys.argv[2:], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
try:
    while True:
        ready, _, _ = select.select([process.stdout], [], [], idle)
        if not ready:
            print(f'Installer produced no output for {idle} seconds; checking TV state.', file=sys.stderr, flush=True)
            process.terminate()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
            sys.exit(124)
        data = os.read(process.stdout.fileno(), 65536)
        if not data:
            sys.exit(process.wait())
        sys.stdout.buffer.write(data)
        sys.stdout.buffer.flush()
finally:
    if process.poll() is None:
        process.terminate()
PY_RUN
}

# A package-manager query confirms the original app, even after a dropped install connection.
INSTALLED=$(mktemp)
trap 'rm -f "$INSTALLED"' EXIT
read_version() {
  run_with_idle_timeout 45 "$CLI" installed --tv "$TV_IP" --local-ip "$LOCAL_IP" --data-dir "$DATA" --plain > "$INSTALLED" || return 1
  python3 - "$INSTALLED" <<'PY_VERSION'
import re, sys
from pathlib import Path
report = Path(sys.argv[1]).read_text()
match = re.search(r'v(\d+\.\d+\.\d+)\s+\[Nama30TvAp\.Nama30TV\]', report)
if not match:
    sys.exit('Existing 30nama installation or version not found. Check TV and Developer Mode.')
print(match[1])
PY_VERSION
}
if ! OLD=$(read_version); then
  echo 'Could not confirm the existing app. Restart the TV, leave it on Home, and rerun this script.' >&2
  exit 1
fi
if [[ "$OLD" != "$VERSION" ]]; then
  python3 - "$OLD" "$VERSION" <<'PY_CHECK'
import sys
old, new = (tuple(map(int, version.split('.'))) for version in sys.argv[1:])
if new <= old:
    sys.exit(f'Installed version {sys.argv[1]} is newer than {sys.argv[2]}. Update the source version first.')
print(f'In-place update: {sys.argv[1]} → {sys.argv[2]}')
PY_CHECK
  "$ROOT/package.sh"
  WGT="$ROOT/dist/30nama-private-${VERSION}-unsigned.wgt"
  # Keep the original package and Samsung author identity; never request removal.
  if ! run_with_idle_timeout 60 "$CLI" install "$WGT" --tv "$TV_IP" --local-ip "$LOCAL_IP" --data-dir "$DATA" --samsung-cert --own-id --plain; then
    echo 'The installer did not confirm completion; checking the installed version before any retry.'
  fi
  if ! CURRENT=$(read_version); then
    echo 'The TV is not responding to the version query. Restart it, leave it on Home, and rerun this script.' >&2
    exit 1
  fi
  if [[ "$CURRENT" != "$VERSION" ]]; then
    echo "TV reports $CURRENT instead of $VERSION. Leave the existing app installed; restart the TV before retrying." >&2
    exit 1
  fi
else
  echo "Version $VERSION is already installed; no reinstall needed."
fi
# Verify the existing signing identity survived the update and launch the confirmed version.
ACTUAL=$(openssl x509 -in "$CERT/signed_author.cer" -noout -sha256 -fingerprint | cut -d= -f2 | tr -d ':')
[[ "$ACTUAL" == "$AUTHOR_FINGERPRINT" ]] || { echo 'Certificate identity changed unexpectedly.' >&2; exit 1; }
run_with_idle_timeout 45 "$CLI" launch "$APP_ID" --tv "$TV_IP" --local-ip "$LOCAL_IP" --data-dir "$DATA" --plain
