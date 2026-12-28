# Install on iPhone or iPad

The commands are in the [README](../README.md#install-on-iphone-or-ipad). This page explains what happens and how to fix problems.

## What the command does

1. Downloads a signing tool ([Impactor](https://github.com/claration/Impactor) 2.7.3) and checks its fingerprint.
2. Downloads 30nama from this project's releases and checks that the file is complete.
3. Asks you to sign in with an Apple ID, because Apple requires every app to be signed by someone.
4. Signs the app for your device and installs it over the cable.

## Options

| Mac and Linux | Windows | What it does |
| --- | --- | --- |
| `--check` | `-Check` | Tests everything, then stops before sign-in |
| `--ipa FILE` | `-Ipa FILE` | Uses an app file you already have |
| `--sign-out` | `-SignOut` | Removes the saved Apple session from this computer |

With the one-line command on Mac or Linux, add options like this:

```sh
curl -fsSL https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.sh | bash -s -- --check
```

## Limits of a free Apple ID

These are Apple's rules, not this project's:

- The app opens for 7 days, then needs renewing.
- At most 3 apps installed this way on one device.
- At most 10 new app identifiers in 7 days.

## Errors

| What you see | What to do |
| --- | --- |
| `No devices connected` | Unlock the phone, tap **Trust**, try another cable. Windows: install iTunes. Linux: install `usbmuxd`. |
| No Developer Mode in Settings | Run the installer once, then look again. The option appears after a first attempt. |
| "Untrusted Developer" when opening | Settings → General → VPN & Device Management → your Apple ID → Trust. The phone needs internet for this. |
| "App is no longer available" or it closes at once | The 7 days are over. Run the command again. Do not delete the app. |
| Apple rejects the password or code | Sign in once at <https://account.apple.com> to clear any warning, then try again. |
| `0xe8008015`, no valid profile found | Turn on Developer Mode, restart the phone, and run the command again. |
| `0xe8008018`, identity no longer valid | The certificate was cancelled. Run the command again and choose to sign in again. |
| `0xe8008024`, profile is banned | Apple refused this Apple ID. Try a different free Apple ID. |
| `install Status is not an unsigned integer` | Reported on iOS 27.2 with the signing tool. Restart the phone and try again. If it stays, use [Xcode](AGENT_INSTALL.md#d-build-with-xcode). |
| Maximum number of apps reached | Remove another app that you installed this way. |

**iOS 27.2 and later:** some people report that free signing tools fail on these versions. If the command keeps failing, [Xcode on a Mac](AGENT_INSTALL.md#d-build-with-xcode) is the most reliable way.
