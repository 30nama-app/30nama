# How it works

The technical side of the project. To install the app, see the [README](README.md).

- [Overview](#overview)
- [Profiles](#profiles)
- [Home, suggestions and awards](#home-suggestions-and-awards)
- [Playback](#playback)
- [TV app](#tv-app)
- [iPhone and iPad app](#iphone-and-ipad-app)
- [Android apps](#android-apps)
- [LG app](#lg-app)
- [How the iPhone installer works](#how-the-iphone-installer-works)
- [Outside services](#outside-services)
- [Build and test](#build-and-test)
- [Credits and licences](#credits-and-licences)

## Overview

| | iPhone and iPad | Samsung TV | Android phone and tablet | Android TV | LG TV |
| --- | --- | --- | --- | --- | --- |
| Folder | `ios-app/` | `tizen-app/` | `android-app/phone/` | `android-app/tv/` | `lg-app/` |
| Written in | Swift and SwiftUI | Plain JavaScript, CSS and HTML | Kotlin and Jetpack Compose | The Samsung TV screens, with a Kotlin player | The Samsung TV screens, with an LG layer |
| Needs | iOS or iPadOS 17 | Tizen 6.0 | Android 7 | Android 7 | webOS 5 (2020) |
| Players | Apple's AVPlayer, and VLC | Samsung AVPlay, and the web player (hls.js) | ExoPlayer, and VLC | ExoPlayer, and VLC | LG's own player, and the web player (hls.js) |
| Version follows | itself | itself | the iPhone app | the Samsung TV app | the Samsung TV app |
| Release file | `30nama-ios-unsigned.ipa` | `30nama-tv.wgt` | `30nama-android.apk` | `30nama-android-tv.apk` | `30nama-lg.ipk` |

The iPhone and Samsung TV apps share no code, but follow the same rules and use the same 30nama interface. There is no server of our own: each app talks to 30nama directly over HTTPS, with the user's own session.

Signing in uses 30nama's code or QR page. The apps store the session that 30nama returns, never a password. The iPhone keeps it in the Keychain. The Android phone app encrypts it with a key from the Android Keystore. The TV apps keep it in the app's private storage, which is not encrypted.

## Profiles

- **The first profile is the 30nama account itself.** Its watchlist, favorites and Continue Watching live on 30nama, so they are the same on every device. It uses the storage names from before there were profiles, so an update loses nothing.
- **Every other profile (up to five) is kept on one device.** It has its own likes, hidden titles, lists, history, positions and recent searches. It never reads the account's lists and never reports to 30nama, because 30nama has one list per account. That is also why these profiles do not sync: there is no server of our own.
- **The question "Who is watching?"** comes after signing in and once after the update. With two or more profiles it comes at every start, and on TV also after an hour in the background.
- **Shared by everyone on the device:** the sign-in, settings, downloads and the lists fetched for Home.
- **Signing out** keeps the profiles on the device. They return when the same account signs in again.

Where they are kept: on TV `n30.profiles`, and `n30.p.<id>.<key>` for each other profile (`js/profiles.js`). On iPhone and Android `profiles-<account>.json`, and `account-<account>-p-<id>.json` and `taste-<account>-p-<id>.json` for each other profile (`AppStore`).

## Home, suggestions and awards

- **Carousel:** the last unfinished title, then Picked for You, a top IMDb title, a title from one streaming service, an award winner, popular titles of the month and year, and a trending one.
- **Changing rows:** every Monday each row gets a new pool of titles. Every two hours Home shows other titles from that pool. Trending and this month refresh daily.
- **This month** means recently added or updated titles, ranked by rating and popularity. 30nama has no real monthly list.
- **Picked for You** learns from likes, hidden titles, favorites, the watchlist and what was watched. It leaves out watched, rated and started titles. Taste data stays on the device.
- **Watched:** a film counts as finished at 90%, a series after its last episode.
- **Likes count at once:** a like, favorite, watched mark or hidden title makes the app choose again and fetch new lists. The newest liked title gets a "Because you liked" row when 30nama has at least five matches.
- **More like this:** what people who watch a title also watch, from JustWatch, matched to 30nama and sorted by your taste. Titles of the same genres fill in when there are too few.
- **Fresh lists:** this month's lists and trending are read again daily, streaming services every two days, the rest weekly. None of this needs an app update. Only the themes and the older award and studio titles are bundled.
- **Streaming service rows:** titles trending in the US with IMDb 7 or higher, from JustWatch, refreshed every two days. They are matched to 30nama by name and IMDb number.
- **A service's own page** starts from up to 300 films and 300 series of it. A search at 30nama finds one title per request, so the app first reads 30nama's most saved titles rated 7 or higher, a whole page per request, and picks the service's titles out of them. Only then it searches by name. Those pages stay in memory for six hours and serve all services.
- **Studios:** a bundled list of 18. Four get a row each week.
- **Awards:** seven ceremonies with 71 categories, such as best picture, director, actors and documentary, with winners and nominees. A ceremony opens on its best film or series. Festivals list winners only, apart from the Palme d'Or. The bundled lists go up to 2025 (acting, directing and other added categories start in 1980). Later years are read from Wikipedia: weekly for the 14 best film and series awards, and for the others when they are opened. Home and the lists by year use only those 14. New studio films come from Wikidata every two weeks.
- **Hidden titles and genres** leave every row and suggestion. Search and Browse still show them, dimmed.
- **Trailers:** found by IMDb number in Cinemeta. YouTube confirms who uploaded each video.

Themes, studios and awards are in `ios-app/Nama/Resources/Catalogue.json` and `tizen-app/js/catalogue.js`. Keep both the same. The Android apps copy these files when they are built.

## Playback

- Each new title starts at the highest quality the account and device support, even on a slow connection. A manual choice applies only to that playback.
- **Auto** tries the device's own player first and falls back to the second one when a file cannot be played.
- Streams are HLS. Direct files are MP4 or MKV. Subtitles are WebVTT or SRT, and are drawn by the app.
- Protected streams that need a licence server are not supported.

## TV app

| File | Purpose |
| --- | --- |
| `js/api.js` | 30nama requests, session and cache |
| `js/profiles.js` | Who is watching, and storage per profile |
| `js/screens.js`, `js/ui.js` | Screens and search |
| `js/discover.js` | Home rows, suggestions and awards |
| `js/nav.js` | Remote control focus |
| `js/player.js` | Both players and the shared controls |
| `js/chime.js`, `js/opening-sound.js` | The opening sound. `tools/make-sound.js` makes it |
| `js/ahead.js` | Asks the helper to download a file ahead |
| `js/progress.js` | Local history |
| `service/service.js` | The helper: trailers, and downloading ahead |

The helper is a small server for this TV only. It starts when it is needed and stops after 20 idle minutes.

- **Trailers:** YouTube does not play inside a page without a web address, so the helper serves one page.
- **Downloading ahead (Samsung only):** Samsung's player keeps about 32 MB of a file, which can be a few seconds of a large one. For direct files the helper downloads ahead over three connections, also while paused, and the player reads from it. It keeps five minutes of the film ready, whatever its size, and only one minute for the first 20 seconds after a jump, so that looking around uses little data. Memory is the limit for very large files: 256 MB or 40% of what is free, so a 50 Mbit/s film gets about half a minute. What was downloaded stays until that memory is needed, so jumping back does not download it again. When the link is slower than the film, the player waits once for 20 seconds of film instead of stopping every few seconds. If the helper fails, the player opens the file itself. The Quality menu shows how much is ready.

`package.sh` makes the unsigned TV file. The TV accepts an update only when it is signed with the same Samsung certificate as the first install. `update-tv.sh` checks that before it updates in place. `build.sh` signs with Samsung's own SDK instead.

## iPhone and iPad app

See [ios-app/ARCHITECTURE.md](ios-app/ARCHITECTURE.md) for the modules, storage, players and offline downloads, and [ios-app/README.md](ios-app/README.md) for building it.

## Android apps

`android-app/` is one Gradle project with three parts:

| Part | Purpose |
| --- | --- |
| `media/` | The two players, used by both apps, and the licence texts |
| `phone/` | The phone and tablet app, a native copy of the iPhone app |
| `tv/` | The Android TV app |

**Android TV** shows the Samsung TV screens in a web view, over a native player. The build copies `tizen-app/`, leaves out the same private files as `package.sh`, and adds two scripts from `tv/src/main/assets/host/`:

- `before.js` stands in for the Samsung parts: requests, remote keys, the keyboard and the player.
- `after.js` changes the player choices to Auto, ExoPlayer and VLC.

A change in `tizen-app/` therefore reaches Android TV with the next build. The build stops with a clear message when a line it replaces is gone.

**Downloading ahead:** `media/` has the same helper as the iPhone app (`ReadAhead.kt`), for both players and both apps. ExoPlayer reads from it directly, VLC through a small server that only this device can reach. Android gives apps little memory, so the parts are kept in shared memory where Android allows it (8.1 and later), up to a third of what the device has free and 1 GB at most.

Web requests from the TV page go through the app, over HTTPS only. Both apps turn off Android's backup, so the session never leaves the device.

See [android-app/README.md](android-app/README.md) for building and signing.

## LG app

`lg-app/` shows the Samsung TV screens on LG webOS. `lg-app/build.sh` copies `tizen-app/`, leaves out the same private files as `package.sh`, swaps a few Samsung lines and packs an `.ipk`. It stops with a clear message when a line it replaces is gone.

- **Requests:** an LG app is a page without a web address, and some servers refuse those. The browser tries first. When it is refused, a small helper on the TV makes the request, over HTTPS only, and does so for that server from then on. The helper stops when the app closes.
- **Trailers:** the helper also serves the Samsung app's trailer page, to this TV only.
- **Player:** LG's own player plays streams and files. The app reads a stream's list first and hands the player only its best version, so it does not start low. When the sound is separate, it hands over the full list and asks for the highest speed. If a stream fails, the web player takes over.
- **Remote:** pointing selects, the wheel moves up and down, and holding OK opens a title's options.

It has not been run on a real LG TV yet.

## How the iPhone installer works

`install-iphone.sh` (Mac and Linux) and `install-iphone.ps1` (Windows) do the same thing:

1. Download [Impactor](https://github.com/claration/Impactor)'s command-line tool, version 2.7.3, and compare its SHA-256 fingerprint with the one written in the script.
2. Download the unsigned app from the latest release and check it against the published fingerprint.
3. Let the tool sign in to Apple. The script hides the typing and does not read the password.
4. The tool registers the device, gets a certificate and profile, signs the app and installs it over the cable.

- **Saved data:** the Apple session and signing key stay in `~/.config/30nama-installer` (Windows: `%LOCALAPPDATA%\30nama-installer`). `--sign-out` removes the session.
- **Helper server:** Apple requires device data that only Apple software can make. The tool gets it from a public server, `mac-ani.jkcoxson.com`.
- **Certificates:** when an Apple ID has too many certificates, the tool cancels old ones without asking. That only affects people who make apps or already install some from outside the App Store. They should use a different Apple ID.
- **App identity:** the tool adds the Apple team ID to `app.nama30.ios`. The same Apple ID therefore keeps the same app and its data.

## Outside services

None of these receive any account detail.

| Service | Used for |
| --- | --- |
| JustWatch | What is trending on each streaming service, and similar titles |
| Cinemeta (Stremio) and YouTube | Trailers, and episode pictures and names |
| Wikipedia and Wikidata | New award winners and studio films |
| GitHub | The trending list kept by the 30nama-apps project |
| TMDB (TV apps only) | Extra details. Off unless the user enters their own key |

## Build and test

| What | Command |
| --- | --- |
| Preview the TV app at `http://127.0.0.1:8080` | `node tizen-app/tools/devserver.js 8080` |
| Test the TV app | `npm install --no-save playwright@1.56.1`, then `npm test`. `TV_LANG=en` or `fa` runs one language |
| Test that profiles stay apart (needs only Node.js) | `node tests/profiles.cjs` |
| Test web playback (needs FFmpeg and Chrome) | `node tests/web-playback.cjs` |
| Test the installer without signing in | `./install-iphone.sh --check --ipa ANY_FILE` |
| Build the Android apps | See [android-app/README.md](android-app/README.md) |
| Build the LG app | `./lg-app/build.sh`, needs Node.js 20 |
| Build all release files | `./make-release.sh`, see [RELEASING](docs/RELEASING.md) |

The TV tests use made-up media and simulated answers, not the real 30nama service.

## Credits and licences

- The TV app is adapted from [30nama-tizenos](https://github.com/msharifi99/30nama-tizenos) by Rebin Sharifi, version 1.6.0 (MIT).
- [30nama-apps](https://github.com/thesaikodelik/30nama-apps) informed parts of both apps (MIT).
- [30nama-tv](https://github.com/Mehrdadeshghi/30nama-tv) showed that an LG app needs a helper for its requests (MIT). No code was copied.
- [MobileVLCKit](https://github.com/videolan/vlckit) 3.7.5, unmodified (LGPL 2.1 or later). Details are in the [iPhone README](ios-app/README.md#vlc-licence).
- [VLC for Android](https://code.videolan.org/videolan/vlc-android) (`libvlc-all` 3.7.8), unmodified (LGPL 2.1). Details are in the [Android README](android-app/README.md#vlc-licence).
- [AndroidX Media3 (ExoPlayer) and Jetpack Compose](https://github.com/androidx), [Kotlin](https://github.com/JetBrains/kotlin), [OkHttp](https://github.com/square/okhttp), [Coil](https://github.com/coil-kt/coil), [ZXing](https://github.com/zxing/zxing) and [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0). The licence texts are inside both Android apps.
- [hls.js](https://github.com/video-dev/hls.js) (Apache 2.0), a QR code generator (MIT) and the Vazirmatn font (OFL). Their licence files are next to them.

The rest is under the [MIT licence](LICENSE).
