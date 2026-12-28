#!/usr/bin/env bash
# Create a clean W3C widget archive for signing by Tizen Studio or Apps2Samsung.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION=$(python3 -c 'import xml.etree.ElementTree as ET,sys; print(ET.parse(sys.argv[1]).getroot().attrib["version"])' "$ROOT/tizen-app/config.xml")
STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
cp -R "$ROOT/tizen-app/css" "$ROOT/tizen-app/fonts" "$ROOT/tizen-app/js" "$ROOT/tizen-app/service" "$STAGE/"
cp "$ROOT/tizen-app/config.xml" "$ROOT/tizen-app/index.html" "$ROOT/tizen-app/icon.png" "$ROOT/tizen-app/icon-512.png" "$ROOT/LICENSE" "$STAGE/"
rm -f "$STAGE/js/tmdb-token.js" "$STAGE/js/dev-session.js" "$STAGE/js/"*.example.js
find "$STAGE" -name '.DS_Store' -delete
mkdir -p "$ROOT/dist"
OUT="$ROOT/dist/30nama-private-${VERSION}-unsigned.wgt"
(cd "$STAGE" && zip -q -X -r "$STAGE/package.zip" config.xml index.html icon.png icon-512.png LICENSE css fonts js service)
mv "$STAGE/package.zip" "$OUT"
unzip -tq "$OUT"
echo "Ready for device signing: $OUT"
