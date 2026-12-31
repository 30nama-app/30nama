# Instructions for agents working on this repository

**Installing the app for someone?** Use [docs/AGENT_INSTALL.md](docs/AGENT_INSTALL.md), not this file.

**Maintainers only:** if `private/OWNER.md` exists on this computer, read it before anything else. It is never in the repository, and it overrides this file. Everyone else can skip this.

@private/OWNER.md

## Which app is where

Read the files in the last column before you change an app.

| App | Code | Build | Read first |
| --- | --- | --- | --- |
| iPhone and iPad (iOS) | `ios-app/`, Swift | `./ios-app/build-public-ipa.sh` | [ios-app/README.md](ios-app/README.md), [ios-app/ARCHITECTURE.md](ios-app/ARCHITECTURE.md) |
| Samsung TV (Tizen) | `tizen-app/`, plain JavaScript | `./package.sh` | [tizen-app/README.md](tizen-app/README.md), [ARCHITECTURE.md](ARCHITECTURE.md#tv-app) |
| Android phone and tablet | `android-app/phone/`, Kotlin | `./gradlew :phone:assembleDebug` in `android-app/` | [android-app/README.md](android-app/README.md) |
| Android TV | `android-app/tv/` for the player and remote, `tizen-app/` for the screens | `./gradlew :tv:assembleDebug` in `android-app/` | [ARCHITECTURE.md](ARCHITECTURE.md#android-apps) |
| Car browser site | `car-app/` for the touch controls and the site's rules, `tizen-app/` for the screens | `./car-app/build.sh` | [car-app/README.md](car-app/README.md) |
| LG TV (webOS) | `lg-app/` for the player, remote and helper, `tizen-app/` for the screens | `./lg-app/build.sh` | [lg-app/README.md](lg-app/README.md) |

A new feature usually belongs in all five: once in `ios-app/`, once in `android-app/phone/`, and once in `tizen-app/` for all TVs.

## Keep private things out of git

- `private/`, `ios-app/Local.xcconfig`, `dist/`, `release/` and `build/` are ignored on purpose. Never add them.
- Never write a device name, device ID, network address, team ID, certificate fingerprint, account token or personal path into a tracked file.
- Only `release/` files made by `make-release.sh` may be published.
- Run `./check-private.sh` before every push. It looks through the files, every old commit and `release/`. If it finds something, stop and tell the owner.

## Keep installed apps working

- TV: keep widget ID `http://yourdomain.com/Nama30TV`, application ID `Nama30TvAp.Nama30TV`, package ID `Nama30TvAp` and the storage keys. Changing one loses every user's login.
- iPhone: keep the public identifier `app.nama30.ios`, the Keychain key `provider-session-v1` and the storage file formats readable.
- LG: keep `app.nama30.lg` and the helper ID `app.nama30.lg.service`.
- Android: keep `app.nama30.android` and `app.nama30.tv`, the storage names, and the signing key in `private/`. Android refuses an update signed with another key. The key and its password never go into git, a log or a chat.
- Raise the version in `tizen-app/config.xml` and `package.json` together. Android TV and LG read it from `package.json`. Raise `appVersion` in `android-app/phone/build.gradle.kts` with the iPhone version.
- Never use uninstalling or clearing data as a fix.

## Behavior and design

- [ARCHITECTURE.md](ARCHITECTURE.md) describes all apps and the installer. Keep technical details there, and keep the README short and in plain words for people.
- Each new title starts at the highest supported quality, unless the viewer chose another starting quality in Settings (Auto, or up to 1080p, 720p or 480p). A choice made while watching applies only to that playback.
- Ask the owner before changing the logo in `branding/`.
- Themes and award winners exist twice, in `ios-app/Nama/Resources/Catalogue.json` and `tizen-app/js/catalogue.js`. Keep both the same. The Android apps take their copy from these when they are built.
- What the apps tell OpenAI is written twice, in `ios-app/Nama/Ask/Ask.swift` and `tizen-app/js/ai.js`. Keep both the same, word for word. `node tests/ai.cjs` compares them. The Android phone app takes them from `Ask.swift` when it is built. Never put an OpenAI key in the code, a test or a log.
- The phone apps and the TV sync with each other. What one sends (`AppStore.syncOut` on iPhone, `core/Sync.kt` on Android) the other must understand (`tizen-app/js/sync.js`), also when only one of them was updated.
- Android TV shows the screens in `tizen-app/`. A change there needs a new Android TV build, and new Samsung calls need a stand-in in `android-app/tv/src/main/assets/host/before.js`. `door.js` beside it runs `tizen-app/service/phone.js`.
- LG shows the same screens. It needs a new LG build, and new Samsung calls need a stand-in in `lg-app/host/before.js`. It runs in Chromium 68, older than Samsung's, so avoid newer JavaScript and CSS.
- The Android phone app is a copy of the iPhone app. Make the same change in both. The TV remote and the sync are in `tv/`, AI is in `ask/`. It has no Siri.
- The car site is public. Never put a key, a login or a personal value in it. A new outside server must be added to the list in `car-app/build.sh`, or the browser refuses it. Upload only with `car-app/deploy.sh`, which checks first.
- After changing `install-iphone.sh`, make the same change in `install-iphone.ps1`.

## Sending a change

- `main` takes changes only through a pull request whose checks pass. Never try to push to `main`, force-push it or turn off its protection.
- [CONTRIBUTING.md](CONTRIBUTING.md) has the steps.

## Checks

- TV interface: `npm install --no-save playwright@1.56.1`, then `npm test`.
- iPhone: see [ios-app/README.md](ios-app/README.md). Android: `./gradlew :phone:assembleDebug :tv:assembleDebug` in `android-app/`. Installers: `./install-iphone.sh --check --ipa ANY_FILE`.
- Run one focused test per change unless asked for more.
