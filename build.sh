#!/usr/bin/env bash
set -euo pipefail
PROFILE="${1:?usage: ./build.sh <Samsung certificate profile>}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TH="${TIZEN_HOME:-$HOME/tizen-studio}"
CLI="${TIZEN_CLI:-$TH/tools/ide/bin/tizen}"
if [[ ! -x "$CLI" ]]; then
  echo 'Install Tizen Studio, Web CLI, TV Extension and Samsung Certificate Extension, or use Apps2Samsung.' >&2
  exit 1
fi
"$ROOT/package.sh"
VERSION=$(python3 -c 'import xml.etree.ElementTree as ET,sys; print(ET.parse(sys.argv[1]).getroot().attrib["version"])' "$ROOT/tizen-app/config.xml")
STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
mkdir -p "$STAGE/web" "$STAGE/result"
unzip -q "$ROOT/dist/30nama-private-${VERSION}-unsigned.wgt" -d "$STAGE/web"
"$CLI" build-web -out "$STAGE/out" -- "$STAGE/web"
"$CLI" package -t wgt -s "$PROFILE" -o "$STAGE/result" -- "$STAGE/out"
shopt -s nullglob
WGT=("$STAGE/result/"*.wgt)
[[ ${#WGT[@]} -eq 1 ]] || { echo 'Expected one signed widget from Tizen CLI.' >&2; exit 1; }
OUT="$ROOT/dist/30nama-private-${VERSION}-signed.wgt"
cp "${WGT[0]}" "$OUT"
echo "Signed widget: $OUT"
