#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p Vendor
archive_url='https://download.videolan.org/pub/cocoapods/prod/MobileVLCKit-3.7.5-a213fd11-6de05adc.tar.xz'
expected_sha='a76f7a6cfcde4209b56f943e6e18400659d8a7a93ff482f8b1d059468d11e6be'
if [[ -f Vendor/MobileVLCKit.xcframework/Info.plist && -f Vendor/MobileVLCKit.sha256 ]] &&
   [[ "$(cat Vendor/MobileVLCKit.sha256)" == "$expected_sha" ]]; then
    exit 0
fi
if [[ -e Vendor/MobileVLCKit.xcframework ]]; then
    echo 'Existing MobileVLCKit framework has no matching verified version marker. Inspect it before replacing.'
    exit 1
fi
staging=$(mktemp -d "${TMPDIR:-/tmp}/nama-vlc.XXXXXX")
trap 'rm -rf "$staging"' EXIT
curl --fail --location --retry 2 --connect-timeout 15 --max-time 600 --silent --show-error "$archive_url" -o "$staging/vlc.tar.xz"
actual=$(shasum -a 256 "$staging/vlc.tar.xz" | awk '{print $1}')
[[ "$actual" == "$expected_sha" ]] || { echo 'MobileVLCKit checksum mismatch.'; exit 1; }
mkdir "$staging/extracted"
tar -xJf "$staging/vlc.tar.xz" -C "$staging/extracted" --strip-components 1 MobileVLCKit-binary/MobileVLCKit.xcframework MobileVLCKit-binary/COPYING.txt MobileVLCKit-binary/NEWS.txt
mv "$staging/extracted/MobileVLCKit.xcframework" Vendor/
cp "$staging/extracted/COPYING.txt" Vendor/COPYING.txt
cp "$staging/extracted/NEWS.txt" Vendor/NEWS.txt
echo "$expected_sha" > Vendor/MobileVLCKit.sha256
