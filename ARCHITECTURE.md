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
- **Every other profile (up to five) is kept by the apps.** It has its own likes, hidden titles, lists, history, positions and recent searches. It never reads the account's lists and never reports to 30nama, because 30nama has one list per account. There is no server of our own, so these profiles travel only between a phone and a TV on the same Wi-Fi.
- **The TV and the phone get the same profiles** with a sync: one made on either appears on the other with everything in it, and a new name or color follows. Each profile has a mark (`k`, `key`) that is the same everywhere. Two that were made apart are the same person when the names are equal. Deleting is remembered with its date and follows too, unless the profile was used after that. Somebody who is watching is not thrown out. `P.meet` in `js/profiles.js` and `AppStore.meet` do the same work and must stay alike.
- **The question "Who is watching?"** comes after signing in and once after the update. With two or more profiles it comes at every start, and on TV also after an hour in the background.
- **Shared by everyone on the device:** the sign-in, settings, downloads and the lists fetched for Home.
- **Signing out** keeps the profiles on the device. They return when the same account signs in again.

Where they are kept: on TV `n30.profiles`, and `n30.p.<id>.<key>` for each other profile (`js/profiles.js`). On iPhone and Android `profiles-<account>.json`, and `account-<account>-p-<id>.json` and `taste-<account>-p-<id>.json` for each other profile (`AppStore`).

## Home, suggestions and awards

- **Carousel:** the last unfinished title, then Picked for You, a top IMDb title, a title from one streaming service, an award winner, popular titles of the month and year, and a trending one.
- **Changing rows:** every Monday each row gets a new pool of titles. Every two hours Home shows other titles from that pool. Trending and this month refresh daily.
- **This month** means recently added or updated titles, ranked by rating and popularity. 30nama has no real monthly list.
- **Picked for You** learns from ratings, the watchlist and what was watched. It leaves out watched, rated and started titles. Taste data stays on the device.
- **Scores:** a title's page shows IMDb, Rotten Tomatoes and Metacritic, all from 30nama's own data. The signs are drawn three times, in `tizen-app/index.html`, `ios-app/Nama/Shared/Artwork.swift` and `ui/Scores.kt` of the Android phone app.
- **Watched:** a film is marked by itself at 90%, a series at the end of its last episode, or when the player is closed in the last tenth of it. A downloaded last episode is marked when the title's page is next opened online, because a download does not know what follows it.
- **One opinion per title:** dislike, like or love, behind one button. Love is 30nama's own Favorites list, so it also comes from and goes to other apps. The other two stay in the app's taste data. In that data, `r` is 1 for like and -1 for dislike, and `f` is love. A title with both, from before there was one button, counts as loved. Love weighs 3, like 2 and dislike -3. A title that is only in 30nama's Favorites, from its website for example, counts as loved until it is rated here. Likes are not sent to 30nama: its list knows only in or out, so another device would read them as loved.
- **Likes count at once:** a rating or watched mark makes the app choose again and fetch new lists. The newest liked title gets a "Because you liked" row when 30nama has at least five matches.
- **More like this:** what people who watch a title also watch, from JustWatch, matched to 30nama and sorted by your taste. Titles of the same genres fill in when there are too few.
- **Fresh lists:** this month's lists and trending are read again daily, streaming services every two days, the rest weekly. None of this needs an app update. Only the themes and the older award and studio titles are bundled.
- **Streaming service rows:** titles trending in the US with IMDb 7 or higher, from JustWatch, refreshed every two days. They are matched to 30nama by name and IMDb number.
- **A service's own page** starts from up to 300 films and 300 series of it. A search at 30nama finds one title per request, so the app first reads 30nama's most saved titles rated 7 or higher, a whole page per request, and picks the service's titles out of them. Only then it searches by name. Those pages stay in memory for six hours and serve all services.
- **Studios:** a bundled list of 18. Four get a row each week.
- **Awards:** seven ceremonies with 71 categories, such as best picture, director, actors and documentary, with winners and nominees. A ceremony opens on its best film or series. Festivals list winners only, apart from the Palme d'Or. The bundled lists go up to 2025 (acting, directing and other added categories start in 1980). Later years are read from Wikipedia: weekly for the 14 best film and series awards, and for the others when they are opened. Home and the lists by year use only those 14. New studio films come from Wikidata every two weeks.
- **Finding a listed title on 30nama:** 30nama's search fails with a server error on an apostrophe, and finds names by any part of them. So it is asked for the longest part without one: "s Speech" for The King's Speech. When a title is not found, its name with the year, its parts and its longest word are tried, and for a name with other signs its last word with the year ("E 2008" for WALL·E 2008). These second tries only accept the exact name or the same IMDb number. One title that fails does not hold back the rest of a list. An award title 30nama does not have stays in its place, dimmed, with "Not on 30nama". Award pages show at once from the known names and posters, and each title is looked up when it comes on screen. Answers are kept: a title found is asked for again after 30 days and a miss after two, in the background. Lists that need 30nama's own details (an award search by genre or score) still load in parts.
- **Hiding is apart from the opinion.** A disliked title stays in the lists, but is not picked for the viewer: not by AI, not in "picked for you", "because you liked" or "more like this". A hidden title leaves every list, and only searching for it still shows it, dimmed. It teaches the app nothing about genres. Hidden titles are a list of their own (`titles`, each with its time, and `t:ID` in `off` when it was taken back). Hidden genres leave every row and suggestion, and stay in Browse and Search, dimmed. Until 1.19.0 on the TV and 1.15.0 on the iPhone a dislike also hid the title. Those are now only dislikes.
- **Trailers:** found by IMDb number in Cinemeta. YouTube confirms who uploaded each video.

Themes, studios and awards are in `ios-app/Nama/Resources/Catalogue.json` and `tizen-app/js/catalogue.js`. Keep both the same. The Android apps copy these files when they are built.

## Playback

- Each new title starts at the highest quality the account and device support, even on a slow connection. In Settings the viewer can choose another starting quality on that device: Auto prefers a stream and lets the player follow the connection, and a limit (1080p, 720p or 480p) takes the best that fits, then the least above it. A manual choice applies only to that playback.
- **Auto** tries the device's own player first and falls back to the second one when a file cannot be played.
- **When a file does not open on the TV,** the next best one plays from the same second, and the screen says which. A lower resolution is used only when nothing better opens. When no file can jump to the saved second, the film starts from the beginning. During a film, a break in the network never changes the quality. When nothing plays, the screen and the phone say why, with the player's code and what the best file holds (such as `HEVC 10-bit, Dolby Vision, DTS`), and OK tries again. A phone can often play such a file, because it decodes without the TV's hardware.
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
| `js/phone.js` | A phone as keyboard and remote: the code on the TV, and what the phone asks for |
| `js/ai.js` | OpenAI with the viewer's own key: the row of picks, questions in Search, "Will I like it?" and the AI page |
| `js/sync.js` | The same history on the TV and in the phone apps |
| `js/progress.js` | Local history |
| `service/service.js` | The helper: trailers, and downloading ahead |
| `service/phone.js` | The helper's part for the phone, with the phone's page |

The helper is a small server for this TV only, except for the phone's page. It starts when it is needed and stops after 20 idle minutes.

- **Episodes (all apps):** besides the last position of a title, each episode has a record of its own: position, length, when, whether it was watched (from 95%, or when the next one is started during the end credits), and when that was decided. The two times are separate, so an episode that is started again stays watched, and a sync keeps the newest of each part. The record is found by season and number (`2x5`; `Episode.key`, `epKey` in `js/progress.js`), because file numbers change. At most 4000 are kept, by the titles used last. A title goes on with the episode played last, also when a later one was seen before; after a finished one comes the next. Opening any other episode starts it where it was left. Names and pictures that 30nama lacks come from TMDB on a TV where it is connected, else from Cinemeta. Without a name the number is shown.
- **Skip intro, recap and end credits (all apps):** the times 30nama gives for its own file come first. Where it has none, IntroDB is asked by IMDb number, season and episode, then TheIntroDB (`D.skips` in `js/discover.js`, `SkipTimes` on phones). Without an answer there is no button. A web page may not read IntroDB, so a TV can depend on TheIntroDB. An intro longer than five minutes is ignored. The times come from viewers of other releases, so they can be a few seconds off. A phone keeps them with a download.
- **Next episode (all apps):** its button shows by itself when the end credits start, fills with colour for five seconds and then starts the next episode, unless "Next episode autoplay" is off. The start of the credits is 30nama's own time, else the one from the lists above, else the last six seconds. A time from outside counts only when it is after 60% of the file and before its last six seconds. When a scene follows the credits (the list says so, or they end more than 30 seconds before the file does), the button does not count down. It also waits while the film is paused or a list is open, and "Credits" keeps the credits on. On the phones an episode also counts as ended when the picture stops in its last five seconds, because some streams are shorter than the length they give.
- **Restart and previous episode (all apps):** two small buttons, under the time bar on phones and first in the Up menu on a TV.
- **Lists of episodes (all apps)** open at the episode that plays or comes next, which is marked. On a phone's title page the ones before it are behind one row.
- **Trailers:** YouTube does not play inside a page without a web address, so the helper serves one page.
- **4K mode (Samsung only):** direct files are opened in Samsung's 4K mode. The TV refuses older formats in it (XviD in an MKV) and reports a failed connection, so a file that does not open is tried once more without that mode, before any other file.
- **Removing from Continue Watching** treats a title as never played: its position, its place in History and what the suggestions and the AI know from it go, here and after a sync on the phone. Its rating and watched mark stay, and so do the records of its episodes: years of ticks should not go with one press. 30nama refuses to remove a title that is not on its own list; that counts as removed.
- **Downloading ahead (Samsung only):** Samsung's player keeps about 32 MB of a file, which can be a few seconds of a large one. For direct files the helper downloads ahead over three to six connections, also while paused, and the player reads from it. The server limits each connection, so while less than a minute is ready one more is added every two seconds, up to six. When the server refuses, only the extra ones are given up and tried again later. A short server error (502, about once a minute) only repeats that piece. It keeps five minutes of the film ready, whatever its size, and only one minute for the first 20 seconds after a jump, so that looking around uses little data. Memory is the limit for very large files: 256 MB or 40% of what is free, so a 50 Mbit/s film gets about half a minute. What was downloaded stays until that memory is needed, so jumping back does not download it again. When the link is slower than the film, the player waits once for 20 seconds of film instead of stopping every few seconds. If the helper fails, the player opens the file itself. The Quality menu shows how much is ready.
- **Phone as keyboard and remote (all TVs):** after the viewer opens the code (Phone in the side menu, the phone button beside the microphone in Search, the Up menu of the player, or Settings), the helper opens a second server on the home network, port 8131. It answers only under an address with a random key, which the TV shows as a QR code. `GET /KEY` is the page, `GET /KEY/state` says what is shown and played, and `POST /KEY` takes text for the open field or an order: `{"do": "play", "id": …, "s": …, "e": …, "t": …}`, `open`, `continue`, `who`, `toggle`, `pause`, `resume`, `next`, `stop`, `skip`, `seek`, `by`, `sub`, `look` (timing, size, color and brightness of the subtitles). The key is kept, so a phone finds the TV again. The server closes ten minutes after the app is gone.
- **What passes there:** names, pictures, positions and orders. The account and stream links never do. Whoever is on the home network and knows the address can control the player and see titles, nothing more. The page is plain HTTP, so browsers do not let it use the microphone itself: speaking works through the phone's keyboard.
- **Keys typed on the phone (OpenAI, TMDB):** the page is plain HTTP, so the phone locks a key before sending it. The secret for that is 26 random characters, new at each start of the app, kept in memory only. It is in the QR code after `#`, a part of an address that browsers never send, so it goes from the TV's screen to the camera and not over the network. The page derives a keystream and a check value with HMAC-SHA256. The TV refuses a key that is not locked, or was changed on the way, and never sends back what is in such a field. An address that was typed or saved has no valid secret, and the page then asks to scan the code. This stops listening on the Wi-Fi. It cannot stop somebody who changes the page itself on its way to the phone, so a key with a small spending limit, or typing it with the TV's own keyboard, is safer still.
- **Sync:** the phone app (iPhone or Android) starts it, because the TV cannot reach a phone. `POST /KEY/sync` first puts the profiles of both together, and then carries for each profile what the phone app knows: the second each title was left at, the record of every episode, marks, hidden titles and genres, recent searches, AI picks, the viewer's own words for AI, "Use my taste", the last question and its answer, what AI said about their taste and about titles (the latest 150), and what was taken back. Never the account, a key or a stream link. How a device plays (language, quality, subtitle look, player) stays its own. The TV answers with its own, and both keep the newest of each. A mark has three parts with a time of their own: the opinion, watched and the watchlist. So love on the phone and a later like on the TV becomes like on both, and a film marked as watched on the phone stays watched. After a sync the phone app takes a title out of 30nama's Favorites when the newer answer is not love. It never adds one then. Both must be signed in to the same account, which is compared with a short number made from the account and the key. A profile is found by its name, and is made on the TV only when the viewer taps Sync. It happens by itself at every chance while both apps are open: when either app or the remote opens, after something was watched, rated or answered by AI on either, when another profile is chosen, when the phone app is left, before the phone starts a title on the TV or turns it off, and otherwise every five minutes.
- **Turning the TV on and off, volume and arrows (phone apps, Samsung):** to turn it on, the app sends a wake-up packet and the power key over Samsung's own remote channel, then opens 30nama through the TV's port 8001. The other buttons use the same channel. The TV has to allow it once.
- **Text from anything else:** an app or an AI that writes down speech can send `POST http://TV:8131/KEY` with `{"text": "Project Hail Mary", "done": true}`. `done` shows the results. The answer is 409 while the app is closed.

**AI (all apps):** the app talks to OpenAI's Responses API directly, with the viewer's own key and `store: false`. The key is in the app's private storage on the TV, which is not encrypted, in the Keychain on the iPhone, and encrypted with the Android Keystore on an Android phone. It is never synced. Each request carries lists of titles, newest first: loved, liked, watched and disliked, not interested in (turned down unseen), watched to the end, watched in part, stopped early, on the watchlist (also what was saved on 30nama's site, fetched once a day), hidden genres, and for picks also what was suggested before. The watchlist is described to OpenAI as a weak hint, since saving a title does not mean liking it, and it is never the only thing to go by. OpenAI returns names in a fixed form. Only titles that 30nama has are shown, and watched or hidden ones are left out again on the device. `gpt-6.2-sol` chooses titles. The cheaper `gpt-6-luna` writes "Will I like it?" and what the choices of a profile say. For "Will I like it?" it also gets what 30nama's page says about the title, and for titles of this year and the last it may search the web, because it may not know them; the pages it used are named under the answer. The viewer's own words are sent as a hint that counts less than the lists, and never for the summary of their taste. Every answer is kept per profile until it is asked for again (`aiMine` and `aiChat` on the TV, `ai-….json` on a phone). The row of picks changes only when the viewer refreshes it, and the newest list is synced between the phone and the TV. The instructions for OpenAI exist twice, in `ios-app/Nama/Ask/Ask.swift` and `tizen-app/js/ai.js`; `tests/ai.cjs` checks that they are the same. The Android phone app takes them from `Ask.swift` when it is built.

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

**Android TV** shows the Samsung TV screens in a web view, over a native player. The build copies `tizen-app/`, leaves out the same private files as `package.sh`, and adds three scripts from `tv/src/main/assets/host/`:

- `before.js` stands in for the Samsung parts: requests, remote keys, the keyboard and the player.
- `door.js` runs the Samsung helper's `service/phone.js` inside the page, for a phone as remote and for the sync. `Door.kt` holds the socket on the home network.
- `after.js` changes the player choices to Auto, ExoPlayer and VLC.

A change in `tizen-app/` therefore reaches Android TV with the next build. The build stops with a clear message when a line it replaces is gone.

**Downloading ahead:** `media/` has the same helper as the iPhone app (`ReadAhead.kt`), for both players and both apps. ExoPlayer reads from it directly, VLC through a small server that only this device can reach. Android gives apps little memory, so the parts are kept in shared memory where Android allows it (8.1 and later), up to a third of what the device has free and 1 GB at most.

**Phone and tablet:** the same pages, stores and rules as the iPhone app. `ask/` is AI, `tv/` the remote and the sync (`TVLink.kt`), `core/Sync.kt` puts two histories together. The TV has no certificate, so `tv/HomeNet.kt` talks to it over a plain socket, to home addresses only; the rest of the app cannot open an unprotected address.

Web requests from the TV page go through the app, over HTTPS only. Both apps turn off Android's backup, so the session never leaves the device.

See [android-app/README.md](android-app/README.md) for building and signing.

## LG app

`lg-app/` shows the Samsung TV screens on LG webOS. `lg-app/build.sh` copies `tizen-app/`, leaves out the same private files as `package.sh`, swaps a few Samsung lines and packs an `.ipk`. It stops with a clear message when a line it replaces is gone.

- **Requests:** an LG app is a page without a web address, and some servers refuse those. The browser tries first. When it is refused, a small helper on the TV makes the request, over HTTPS only, and does so for that server from then on. The helper stops when the app closes.
- **Trailers:** the helper also serves the Samsung app's trailer page, to this TV only.
- **Player:** LG's own player plays streams and files. The app reads a stream's list first and hands the player only its best version, so it does not start low. When the sound is separate, it hands over the full list and asks for the highest speed. If a stream fails, the web player takes over.
- **Remote:** pointing selects, the wheel moves up and down, and holding OK opens a title's options.

It has not been run on a real LG TV yet.

## Car browser site

`car-app/` makes a website from the same TV screens, for the browser of a car such as a Tesla, with controls for a finger. `car-app/build.sh` writes it to `dist/car` and `car-app/deploy.sh` puts it on your own Firebase project. [car-app/README.md](car-app/README.md) has the steps.

- **Only files are online.** There is no server code, database or login of its own, so there is nothing there to steal. The browser talks to 30nama directly, and the viewer's session stays in that browser.
- **What may go online is a list.** The build copies only named files, and `check-private.sh dist/car` looks for keys and personal values before every upload.
- **The browser is told what the page may do:** HTTPS only, no scripts from elsewhere, and requests only to the listed servers. No other site can show it in a frame, and search engines are asked to stay away.
- **Left out:** AI and TMDB (no key belongs on a website), trailers, and lists by streaming service (JustWatch refuses other websites). Files that a browser cannot play, such as MKV, are not offered.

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
| IntroDB and TheIntroDB | Where the intro, recap and end credits of an episode are. IntroDB's data is under the ODbL and asks for the credit line in About |
| Wikipedia and Wikidata | New award winners and studio films |
| GitHub | The trending list kept by the 30nama-apps project |
| TMDB (TV apps only) | Extra details. Off unless the user enters their own key |
| OpenAI | AI picks, questions, "Will I like it?" and what AI says about a profile's taste. It gets titles and the viewer's own words. Off unless the user enters their own key |

## Build and test

| What | Command |
| --- | --- |
| Preview the TV app at `http://127.0.0.1:8080` | `node tizen-app/tools/devserver.js 8080` |
| Test the TV app | `npm install --no-save playwright@1.56.1`, then `npm test`. `TV_LANG=en` or `fa` runs one language |
| Test everything AI does against a pretend OpenAI, also that both apps ask it the same way | `node tests/ai.cjs` |
| Test a phone as keyboard and remote, locked keys and the sync | `node tests/phone.cjs` |
| Test what the TV player does when files fail | `node tests/player.cjs` |
| Test that profiles stay apart (needs only Node.js) | `node tests/profiles.cjs` |
| Test web playback (needs FFmpeg and Chrome) | `node tests/web-playback.cjs` |
| Test the installer without signing in | `./install-iphone.sh --check --ipa ANY_FILE` |
| Build the Android apps | See [android-app/README.md](android-app/README.md) |
| Build the LG app | `./lg-app/build.sh`, needs Node.js 20 |
| Build the car site, without uploading it | `./car-app/build.sh`, needs Node.js 20 |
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
