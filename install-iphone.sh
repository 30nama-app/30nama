#!/bin/bash
# Install or renew 30nama on an iPhone or iPad from a Mac or Linux computer.
#   curl -fsSL https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.sh | bash
# Options: --check (test everything except sign-in and install), --ipa FILE, --sign-out, --help
set -euo pipefail

REPO="${NAMA_REPO:-30nama-app/30nama}"
APP_FILE='30nama-ios-unsigned.ipa'
TOOL_VERSION='v2.7.3'
TOOL_URL="https://github.com/claration/Impactor/releases/download/$TOOL_VERSION"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/30nama-installer"
# The signing tool keeps its Apple session and signing key here, apart from any other copy of it.
CONFIG="${XDG_CONFIG_HOME:-$HOME/.config}/30nama-installer"

say()  { printf '%s\n' "$*"; }
step() { printf '\n== %s\n' "$*"; }
die()  { printf '\nStopped: %s\n' "$*" >&2; exit 1; }

usage() {
  say 'Install or renew 30nama on an iPhone or iPad.'
  say ''
  say '  (no option)   sign in if needed, then sign and install the app'
  say '  --check       download and verify everything, then stop before sign-in'
  say '  --ipa FILE    use an app file you already have'
  say '  --sign-out    remove the saved Apple session from this computer'
}

sha256_of() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$1" | cut -d' ' -f1
  else sha256sum "$1" | cut -d' ' -f1; fi
}

fetch() { curl -fL --retry 2 --connect-timeout 15 --progress-bar "$1" -o "$2"; }

pick_tool() {
  case "$(uname -s)/$(uname -m)" in
    Darwin/*)                   TOOL_NAME='plumesign-macos-universal'
                                TOOL_SHA='24bdc78f334f7db324d0d3ae35b1fc67d69f3f8f4a354d10b9967bc3fc261a08' ;;
    Linux/x86_64)               TOOL_NAME='plumesign-linux-x86_64'
                                TOOL_SHA='d7d631d04fd80bf134fef9a7c71f704e9ae92f3d8f7e4895f10de4236acdc177' ;;
    Linux/aarch64|Linux/arm64)  TOOL_NAME='plumesign-linux-aarch64'
                                TOOL_SHA='62e62ea95f336d145a960a6616256cf34c7e80f8fcb91751a05dff53e2485d88' ;;
    *) die 'this computer is not supported. Use a Mac, Linux or Windows computer (Windows: install-iphone.ps1).' ;;
  esac
  TOOL="$CACHE/$TOOL_VERSION-$TOOL_NAME"
}

get_tool() {
  if [[ ! -f "$TOOL" || "$(sha256_of "$TOOL")" != "$TOOL_SHA" ]]; then
    say 'Downloading the signing tool (about 20 MB)...'
    fetch "$TOOL_URL/$TOOL_NAME" "$TOOL.part" || die 'could not download the signing tool. Check the internet connection.'
    [[ "$(sha256_of "$TOOL.part")" == "$TOOL_SHA" ]] || die 'the signing tool does not match its known fingerprint. Nothing was run.'
    mv "$TOOL.part" "$TOOL"
  fi
  chmod +x "$TOOL"
  say 'Signing tool: ready'
}

get_app() {
  if [[ -n "$IPA" ]]; then
    [[ -f "$IPA" ]] || die "no such file: $IPA"
    say "App: $IPA"
    return
  fi
  local base="https://github.com/$REPO/releases/latest/download" expected
  expected=$(curl -fsSL --retry 2 --connect-timeout 15 "$base/$APP_FILE.sha256" | cut -d' ' -f1) \
    || die "could not find the app at github.com/$REPO/releases."
  [[ "$expected" =~ ^[0-9a-f]{64}$ ]] || die 'the published app fingerprint is not readable.'
  IPA="$CACHE/$APP_FILE"
  if [[ ! -f "$IPA" || "$(sha256_of "$IPA")" != "$expected" ]]; then
    say 'Downloading 30nama (about 50 MB)...'
    fetch "$base/$APP_FILE" "$IPA.part" || die 'could not download the app.'
    [[ "$(sha256_of "$IPA.part")" == "$expected" ]] || die 'the app download is damaged. Run the command again.'
    mv "$IPA.part" "$IPA"
  fi
  say 'App: ready'
}

device_connected() {
  if [[ "$(uname -s)" == Darwin ]]; then
    ioreg -p IOUSB -w0 | grep -qE 'iPhone|iPad'
  else
    grep -qsE 'iPhone|iPad' /sys/bus/usb/devices/*/product
  fi
}

tool() {
  XDG_CONFIG_HOME="$CONFIG" RUST_LOG='plumesign=info,plume_utils=info,plume_core=warn' "$TOOL" "$@"
}

ask() { # ask VARIABLE PROMPT
  # The name must differ from every caller's variable, or the answer would be lost in this function.
  local _typed=''
  printf '%s' "$2" >/dev/tty
  IFS= read -r _typed </dev/tty || die 'no answer.'
  printf -v "$1" '%s' "$_typed"
}

signed_in() { tool account list 2>&1 | grep -q '(selected)'; }

sign_in() {
  local ok email
  step 'Sign in with an Apple ID'
  say 'Your normal Apple ID works. Use a different one only if you make apps yourself or pay for'
  say 'an Apple developer account, or already install apps from outside the App Store. Otherwise'
  say 'this tool may cancel the certificates of those other apps, and they would stop opening.'
  say ''
  say 'The password goes to the open-source signing tool, which signs in to Apple. This script never sees it.'
  say 'The tool also asks a public helper server (mac-ani.jkcoxson.com) for device data that Apple requires.'
  ask ok 'Type yes to continue: '
  [[ "$ok" == yes || "$ok" == YES || "$ok" == Yes ]] || die 'not confirmed.'
  ask email 'Apple ID email: '
  [[ -n "$email" ]] || die 'no email given.'
  say 'Type the password, press Enter, then type the 6-digit code and press Enter.'
  say 'Nothing appears while you type. That is normal.'
  local status=0
  TTY_STATE=$(stty -g </dev/tty)
  stty -echo </dev/tty
  tool account login -u "$email" </dev/tty || status=$?
  stty "$TTY_STATE" </dev/tty
  TTY_STATE=''
  return "$status"
}

sign_and_install() {
  tool sign --package "$IPA" --apple-id --register-and-install </dev/tty
}

restore_terminal() { if [[ -n "${TTY_STATE:-}" ]]; then stty "$TTY_STATE" </dev/tty || true; fi; }

main() {
  local mode=install reply
  IPA=''
  TTY_STATE=''
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --check) mode=check ;;
      --sign-out) mode=signout ;;
      --ipa) [[ $# -ge 2 ]] || die '--ipa needs a file.'; IPA="$2"; shift ;;
      -h|--help) usage; return 0 ;;
      *) usage; die "unknown option: $1" ;;
    esac
    shift
  done
  command -v curl >/dev/null 2>&1 || die 'curl is missing. Install it and run this again.'
  [[ "$(id -u)" != 0 ]] || die 'do not run this with sudo.'
  umask 077
  mkdir -p "$CACHE" "$CONFIG"
  pick_tool
  trap restore_terminal EXIT
  trap 'exit 130' INT TERM

  if [[ $mode == install ]] && ! { : </dev/tty; } 2>/dev/null; then
    die 'this needs a person at a terminal, because Apple asks for a password and a code. Open a terminal window and run it there. To test without signing in, use --check.'
  fi

  step 'Getting ready'
  get_tool
  if [[ $mode == signout ]]; then
    if signed_in; then tool account logout; else say 'No Apple session is saved.'; fi
    return 0
  fi
  get_app
  if [[ "$(uname -s)" == Linux && ! -S /var/run/usbmuxd ]]; then
    say 'Note: the usbmuxd service was not found. Install the usbmuxd package, then plug the phone in again.'
  fi
  if [[ $mode == check ]]; then
    if device_connected; then say 'iPhone or iPad: connected'; else say 'iPhone or iPad: not connected'; fi
    if signed_in; then say 'Apple ID: signed in'; else say 'Apple ID: not signed in yet'; fi
    say 'Check finished. Nothing was signed or installed.'
    return 0
  fi

  step 'Connect the iPhone or iPad'
  while ! device_connected; do
    ask reply 'Plug it in with a cable, unlock it, tap Trust, then press Enter (or type skip): '
    [[ "$reply" != skip ]] || break
  done

  if ! signed_in; then sign_in || die 'Apple did not accept the sign-in. Run the command again.'; fi

  step 'Signing and installing'
  say 'If a list of devices appears, choose yours and press Enter. Keep the phone unlocked.'
  if ! sign_and_install; then
    say ''
    say 'That did not work. A saved Apple session expires after a while, so signing in again often fixes it.'
    ask reply 'Sign in again and retry? (yes/no): '
    [[ "$reply" == y* || "$reply" == Y* ]] || die "not installed. Known errors: https://github.com/$REPO/blob/main/docs/INSTALL-IPHONE.md#errors"
    sign_in || die 'Apple did not accept the sign-in.'
    sign_and_install || die "not installed. Known errors: https://github.com/$REPO/blob/main/docs/INSTALL-IPHONE.md#errors"
  fi

  step 'Installed'
  say 'First time only, on the iPhone:'
  say '  1. Settings > Privacy & Security > Developer Mode > on, then restart.'
  say '  2. Settings > General > VPN & Device Management > your Apple ID > Trust.'
  say 'With a free Apple ID the app opens for 7 days. Run the same command again to renew it.'
  say 'Do not delete the app first: renewing over it keeps your 30nama login and downloads.'
}

main "$@"
