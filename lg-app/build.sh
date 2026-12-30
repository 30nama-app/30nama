#!/usr/bin/env bash
# Build dist/30nama-lg.ipk for LG TVs: the screens of tizen-app/, with LG's parts from this folder. Needs Node 20 or later.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
APP="$STAGE/app"; SERVICE="$STAGE/service"
mkdir -p "$APP" "$SERVICE" "$ROOT/dist"
cp -R "$ROOT/tizen-app/css" "$ROOT/tizen-app/fonts" "$ROOT/tizen-app/js" "$ROOT/tizen-app/index.html" "$ROOT/tizen-app/icon-512.png" "$ROOT/LICENSE" "$APP/"
cp -R "$ROOT/lg-app/host" "$ROOT/lg-app/appinfo.json" "$ROOT/lg-app/icon-80.png" "$ROOT/lg-app/icon-130.png" "$APP/"
cp "$ROOT/lg-app/service/"* "$SERVICE/"
cp "$ROOT/tizen-app/service/service.js" "$SERVICE/trailer.js"
cp "$ROOT/tizen-app/service/phone.js" "$SERVICE/phone.js"
rm -f "$APP/js/tmdb-token.js" "$APP/js/dev-session.js" "$APP/js/"*.example.js
find "$STAGE" -name '.DS_Store' -delete

node - "$ROOT/package.json" "$STAGE" <<'JS'
const fs = require('fs'), [, , pkg, stage] = process.argv, version = JSON.parse(fs.readFileSync(pkg)).version;
const swaps = {
  'app/index.html': [
    ['<script src="$WEBAPIS/webapis/webapis.js"></script>', `<script>window.__version = '${version}';</script><script src="host/before.js"></script>`],
    ['<script src="js/app.js"></script>', '<script src="host/after.js"></script><script src="js/app.js"></script>'],
    ['<object id="avplayObj" type="application/avplayer" style="', '<video id="avplayObj" playsinline style="background:#000;'],
    ['</object>', '</video>'],
  ],
  'app/js/config.js': [['BACK: 10009', 'BACK: 461']],
  // The helper has other work too, so the trailer page must not end it.
  'service/trailer.js': [['process.exit(0)', '0']],
  'app/appinfo.json': [['"version": "0.0.0"', `"version": "${version}"`]],
};
for (const [name, list] of Object.entries(swaps)) {
  let text = fs.readFileSync(`${stage}/${name}`, 'utf8');
  for (const [from, to] of list) {
    if (!text.includes(from)) { console.error(`${name} changed: "${from}" is gone. Update the list in lg-app/build.sh.`); process.exit(1); }
    text = text.replace(from, () => to);
  }
  fs.writeFileSync(`${stage}/${name}`, text);
}
JS

# LG's official packaging tool, at a fixed version
npm_config_ignore_scripts=true npx --yes --package=@webos-tools/cli@3.2.6 ares-package --no-minify -o "$STAGE/out" "$APP" "$SERVICE"
# LG's tool writes the name of this computer's user into the package. Pack it again without it.
python3 -I - "$STAGE/out/"*.ipk "$ROOT/dist/30nama-lg.ipk" <<'PY'
import gzip, io, sys, tarfile
def clean(packed):
    out = io.BytesIO()
    with tarfile.open(fileobj=io.BytesIO(packed)) as old, tarfile.open(fileobj=out, mode='w', format=tarfile.USTAR_FORMAT) as new:
        for item in old:
            item.uid = item.gid = 0; item.uname = item.gname = ''; item.pax_headers = {}
            item.mode = 0o755 if item.isdir() or item.mode & 0o100 else 0o644
            new.addfile(item, old.extractfile(item) if item.isfile() else None)
    return gzip.compress(out.getvalue(), 9, mtime=0)
data = open(sys.argv[1], 'rb').read()
if data[:8] != b'!<arch>\n': sys.exit('LG changed its package format. Update lg-app/build.sh.')
result, at = data[:8], 8
while at + 60 <= len(data):
    name, size = data[at:at + 16].decode().strip().rstrip('/'), int(data[at + 48:at + 58])
    part = data[at + 60:at + 60 + size]; at += 60 + size + size % 2
    if name.endswith('.gz'): part = clean(part)
    result += f'{name:<16}{0:<12}{0:<6}{0:<6}{"100644":<8}{len(part):<10}`\n'.encode() + part + b'\n' * (len(part) % 2)
open(sys.argv[2], 'wb').write(result)
PY
echo "Ready: dist/30nama-lg.ipk"
