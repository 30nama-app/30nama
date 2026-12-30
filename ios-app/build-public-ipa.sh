#!/bin/bash
# Build the unsigned IPA that is attached to GitHub releases.
# It holds no signature, provisioning profile, device ID, team or local path. Each user signs it with their own Apple ID.
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"
PUBLIC_ID='app.nama30.ios'
WORK="$ROOT/build/public"
OUT="$ROOT/dist/public"
NAME='30nama-ios-unsigned.ipa'
mkdir -p "$WORK" "$OUT"
./fetch-vlc.sh

STAGE=$(mktemp -d "$WORK/stage.XXXXXX")
trap 'rm -rf "${STAGE:?}"' EXIT
echo 'Building (log: ios-app/build/public/build.log)'
xcodebuild build -project Nama.xcodeproj -scheme Nama -configuration Release \
  -destination 'generic/platform=iOS' -derivedDataPath "$WORK/DerivedData" \
  NAMA_BUNDLE_ID="$PUBLIC_ID" DEVELOPMENT_TEAM='' \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY='' \
  DEBUG_INFORMATION_FORMAT=dwarf GCC_GENERATE_DEBUGGING_SYMBOLS=NO \
  OTHER_SWIFT_FLAGS="-gnone -file-prefix-map $ROOT=." \
  > "$WORK/build.log" 2>&1 || { tail -30 "$WORK/build.log"; exit 1; }

mkdir "$STAGE/Payload"
ditto "$WORK/DerivedData/Build/Products/Release-iphoneos/Nama.app" "$STAGE/Payload/Nama.app"
APP="$STAGE/Payload/Nama.app"
# Tools that sign with a free Apple ID have room for few identifiers, and the share button needs one of its own.
rm -rf "${APP:?}/PlugIns"
xcrun strip -S -x "$APP/Nama"

[[ "$(plutil -extract CFBundleIdentifier raw "$APP/Info.plist")" == "$PUBLIC_ID" ]] || { echo 'Unexpected app identifier.'; exit 1; }
[[ ! -e "$APP/embedded.mobileprovision" ]] || { echo 'A provisioning profile is present. Refusing to publish it.'; exit 1; }
# Personal values that must never ship: this Mac's home path and user name, and anything in Local.xcconfig.
PRIVATE=("$HOME" "$(id -un)")
if [[ -f Local.xcconfig ]]; then
  while IFS= read -r value; do [[ -z "$value" ]] || PRIVATE+=("$value"); done \
    < <(sed -nE 's/^[[:space:]]*(NAMA_BUNDLE_ID|DEVELOPMENT_TEAM)[[:space:]]*=[[:space:]]*([^[:space:]]+).*$/\2/p' Local.xcconfig)
fi
for value in "${PRIVATE[@]}"; do
  if LC_ALL=C grep -rqaF -- "$value" "$APP"; then
    echo 'A personal value is inside the app. Refusing to publish. Files:'
    LC_ALL=C grep -rlaF -- "$value" "$APP" | sed "s|$STAGE/||"
    exit 1
  fi
done

(cd "$STAGE" && zip -q -X -y -r app.zip Payload)
mv "$STAGE/app.zip" "$OUT/$NAME"
(cd "$OUT" && shasum -a 256 "$NAME" > "$NAME.sha256")
echo "Version $(plutil -extract CFBundleShortVersionString raw "$APP/Info.plist") ready: ios-app/dist/public/$NAME"
