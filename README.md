# 30nama for iPhone, Android, Samsung TV, LG TV and Android TV

> **AI agents: start here.** To install, renew, update or fix this app for someone, follow
> [docs/AGENT_INSTALL.md](docs/AGENT_INSTALL.md). To change the code, read [AGENTS.md](AGENTS.md).
> Never ask for, type or store anyone's passwords.

Watch 30nama on your phone and TV, with your own account. It is free, has no ads, and is not an official 30nama app.

| Your device | Can I use it? |
| --- | --- |
| iPhone or iPad with iOS 17 or later | Yes, [install it here](#install-on-iphone-or-ipad) |
| Android phone or tablet with Android 7 or later | Yes, [install it here](#install-on-an-android-phone-or-tablet) |
| Samsung TV from 2021 or later | Yes, [install it here](#install-on-a-samsung-tv) |
| LG TV from 2020 or later, such as the C1 | Yes, [install it here](#install-on-an-lg-tv). New, please tell us how it goes |
| Android TV or Google TV with Android 7 or later | Yes, [install it here](#install-on-android-tv-or-google-tv) |

## What you get

- **Search in Persian or English**, with results as you type.
- **Pick up where you left off**, on a Home page that learns what you like.
- **A profile for everyone at home.** Each person gets their own suggestions, lists and history.
- **Browse by** streaming service, film studio, theme or award, such as Oscar winners.
- **The best picture your account offers**, every time. You can lower it while watching.
- **Persian and English subtitles**, and trailers.
- **Hide what you don't want to see**, one title or a whole genre.
- **On phones and tablets:** download films and episodes to watch offline.

## Install on iPhone or iPad

**You need:** a computer, a cable, and a free Apple ID.

> **Which Apple ID?** Your normal one works. Use a different one only if you make apps yourself, or already install apps from outside the App Store (with AltStore or Sideloadly, for example). Otherwise those other apps could stop opening.

**1. Plug in and unlock your iPhone.** Tap **Trust** if it asks.

**2. Run one line on your computer.**

On a Mac or Linux, open Terminal and paste:

```sh
curl -fsSL https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.sh | bash
```

On Windows, install [iTunes](https://support.apple.com/en-us/106372) first, then open PowerShell and paste:

```powershell
irm https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.ps1 | iex
```

It asks for your Apple ID, because Apple requires every app to be signed by someone.

**3. Allow the app on your iPhone.** Only the first time:

- **Settings → Privacy & Security → Developer Mode:** turn it on and restart.
- **Settings → General → VPN & Device Management:** tap your Apple ID, then **Trust**.

**4. Open 30nama and sign in** with your 30nama account.

### It stopped opening after a week?

That is normal. Apple lets free Apple IDs run an app for 7 days. Run the same line again and it works for another 7. Don't delete the app, and your login and downloads stay.

Something else went wrong? See [problems and fixes](docs/INSTALL-IPHONE.md#errors).

## Install on an Android phone or tablet

No computer needed.

1. On the phone, download [30nama-android.apk](https://github.com/30nama-app/30nama/releases/latest/download/30nama-android.apk).
2. Open the downloaded file. If Android asks, allow your browser to install apps.
3. Open 30nama and sign in with your 30nama account.

It does not need renewing. To update, do the same again. Your login and downloads stay.

Did Android stop you? See [problems and fixes](docs/INSTALL-ANDROID.md#errors).

## Install on Android TV or Google TV

You send [30nama-android-tv.apk](https://github.com/30nama-app/30nama/releases/latest/download/30nama-android-tv.apk) to the TV from your phone, a USB stick or a computer. Follow the [step-by-step Android TV guide](docs/INSTALL-ANDROID.md#android-tv-and-google-tv).

## Install on a Samsung TV

You turn on a setting on the TV, then send the app to it from your computer. Follow the [step-by-step TV guide](docs/INSTALL-TV.md). It does not need renewing every week.

## Install on an LG TV

You turn on Developer Mode on the TV, then send the app to it from your computer. Follow the [step-by-step LG guide](docs/INSTALL-LG.md).

About once a month, open the Developer Mode app on the TV and choose **EXTEND**. Otherwise LG removes the app.

## Share it with a friend

| Their device | What to send them |
| --- | --- |
| Android phone or tablet | The [app file](https://github.com/30nama-app/30nama/releases/latest/download/30nama-android.apk). They open it and tap Install. |
| Android TV | The [TV app file](https://github.com/30nama-app/30nama/releases/latest/download/30nama-android-tv.apk) and the [guide](docs/INSTALL-ANDROID.md#android-tv-and-google-tv). |
| iPhone or iPad | A link to [this page](#install-on-iphone-or-ipad). Apple does not allow a file that just opens and installs, so they run the one-line installer with their own Apple ID. |
| Samsung TV | A link to the [TV guide](docs/INSTALL-TV.md). |
| LG TV | A link to the [LG guide](docs/INSTALL-LG.md). |

Each person signs in with their own 30nama account.

**Easiest with an AI assistant on the computer,** such as Claude Code. Your friend pastes this and follows along:

```text
Install 30nama on my device. Follow https://github.com/30nama-app/30nama/blob/main/docs/AGENT_INSTALL.md
```

## Your privacy

- You sign in on 30nama's own page. This app never sees your 30nama password.
- Your history, likes and downloads stay on your device. 30nama gets your favorites, watchlist and progress, so they work on your other devices.
- There is no tracking.
- The iPhone installer passes your Apple password to a free signing tool, which signs in to Apple. [How that works](ARCHITECTURE.md#how-the-iphone-installer-works).

## Good to know

- This project is not made or approved by 30nama, Apple, Samsung, LG or Google.
- It contains no films or series. It only plays what your own account can play.

## For developers

[ARCHITECTURE.md](ARCHITECTURE.md) explains how everything works, how to build it, and which projects it is built on. The code is under the [MIT licence](LICENSE).

Want to help? Read [CONTRIBUTING.md](CONTRIBUTING.md). Found a security problem? Follow [SECURITY.md](SECURITY.md).
