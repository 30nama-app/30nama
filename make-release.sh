#!/bin/bash
# Build the files that are attached to a GitHub release, into release/ (ignored by git).
set -euo pipefail
cd "$(dirname "$0")"
[[ -f private/android-signing.properties ]] || { echo 'The Android signing key is missing. See docs/RELEASING.md.'; exit 1; }
VERSION=$(python3 -c 'import xml.etree.ElementTree as ET; print(ET.parse("tizen-app/config.xml").getroot().attrib["version"])')
[[ "$(plutil -extract version raw -o - package.json)" == "$VERSION" ]] || { echo 'The versions in tizen-app/config.xml and package.json differ.'; exit 1; }

./package.sh
./lg-app/build.sh
./ios-app/build-public-ipa.sh
(cd android-app && ./gradlew -q :phone:assembleRelease :tv:assembleRelease)

mkdir -p release
cp "dist/30nama-private-$VERSION-unsigned.wgt" release/30nama-tv.wgt
cp dist/30nama-lg.ipk release/
cp ios-app/dist/public/30nama-ios-unsigned.ipa ios-app/dist/public/30nama-ios-unsigned.ipa.sha256 release/
cp android-app/phone/build/outputs/apk/release/phone-release.apk release/30nama-android.apk
cp android-app/tv/build/outputs/apk/release/tv-release.apk release/30nama-android-tv.apk

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
SIGNER=$(ls -d "$SDK"/build-tools/*/apksigner | sort -V | tail -1)
for apk in release/*.apk; do
  "$SIGNER" verify --print-certs "$apk" | grep -q 'certificate DN: CN=30nama$' || { echo "$apk is not signed with the release key."; exit 1; }
done
./check-private.sh
ls -l release
