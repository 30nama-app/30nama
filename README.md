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
- **Pick up where you left off**, on a Home page that learns what you like. Started something by mistake? Hold its poster there (on a TV, hold OK) to remove it.
- **Every episode remembers where you stopped.** A tick shows the ones you finished, a thin line the ones you left halfway, and the button on the page says which one is next. Hold an episode to mark it yourself.
- **Skip the intro and the credits.** A button jumps over the opening titles. At the end credits, **Next Episode** fills up in five seconds and starts by itself. Both work for each episode where the times are known.
- **A profile for everyone at home.** Each person gets their own suggestions, lists and history. The phone and the TV have the same profiles.
- **Browse by** streaming service, film studio, theme or award, such as Oscar winners of the past decades. Winners that 30nama does not have are marked.
- **IMDb, Rotten Tomatoes and Metacritic scores** on a title's page.
- **The best picture your account offers**, every time. You can lower it while watching, or choose another starting quality in Settings.
- **Persian and English subtitles**, and trailers.
- **Hide what you don't want to see**, one title or a whole genre.
- **AI that knows your taste**, if you want it: picks for you, answers to "something short and funny", and "Will I like it?" on every title. [How it works](#let-ai-pick-for-you).
- **On phones and tablets:** download films and episodes to watch offline.
- **On iPhone and iPad:** leave the app and the film goes on in a small window.
- **In a car's browser**, such as a Tesla's: put your own copy online, [here is how](car-app/README.md).
- **Your phone as the remote** for a Samsung, LG or Android TV: type or speak, choose what to play, pause and skip. No app needed, just scan the code on the TV.
- **With the phone app too:** move a film between the phone and the TV at the same second, keep both the same by themselves, or describe what you feel like watching. On iPhone you can also ask Siri. [How to connect them](#connect-your-phone-and-tv).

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

## Connect your phone and TV

For iPhone, iPad and Android phones, with a Samsung, LG or Android TV. The phone and the TV must be on the same Wi-Fi.

1. On the TV, open 30nama and choose **Phone** in the side menu. A code appears.
2. Scan it with the phone's camera. The page that opens is already a remote.
3. To connect the app as well, tap **Connect the 30nama app** on that page, then **Connect**.

Now you can:

- Open **TV** in the app's menu. Everything is there: power, what plays, titles to play, and the TV's own buttons.
- Touch the red line and pull it to any second. Slide your finger away from it for finer steps.
- Pick the subtitles, and open **Subtitle Options** for their timing, size, color and brightness.
- Tap **Play on TV** on any title, or the TV button while watching on the phone.
- Find something to play by its title, or tap **Ask AI** and describe it: "a short funny film for tonight". Every title in the answer has a play button for the TV.
- Tap **Watch Here** on the remote to go on watching on the phone.
- Go on where you left off, on either one. The phone and the TV sync by themselves whenever both apps are open: where you left each title, ratings, lists, hidden titles, recent searches, and everything AI has for you. That goes for every profile, also when you make, rename or delete one. Only the OpenAI key stays where you typed it. To sync at once, tap the 30nama logo at the top of Home. On the TV, open the menu, go up to the logo and press OK.
- **Turn a Samsung TV on and off, change the volume and use its arrows:** once, while the TV is on, tap **Allow This Phone** under **TV** in the app and choose **Allow** on the TV.
- **Ask Siri** (iPhone and iPad), for example "Continue watching on 30nama", "Pause 30nama" or "Open 30nama on the TV". Say it like "see nama".

## Rate what you watch

Every title has one rating button with three choices. Suggestions and AI learn from it.

- **Love this:** counts the most, and adds the title to your Favorites.
- **I like this:** more like it.
- **I don't like this:** you see less like it, and it is not picked for you again. It is not hidden.

Choose the same one again to take it back. Without opening a title: hold its poster on a phone, or hold OK on the TV.

A film or series that you finish is marked as watched by itself.

**Hide** is separate from the rating. **Hide This Title** in the same menus removes a title from every list. You can still find it by searching for its name, and bring it back there or in Settings. You can also hide a whole genre.

## Let AI pick for you

In all the apps. It is optional and needs your own [OpenAI key](https://platform.openai.com/api-keys). Give that key a small spending limit.

- **Picked by AI**, a row near the top of Home, chosen from what you loved, liked, disliked and watched. What you saved for later counts only a little. It changes only when you press refresh. A list costs a few cents.
- **Ask in your own words** in Search, such as "a short funny film for tonight". A question costs one or two cents.
- **Will I like it?** on every title's page: a score from 1 to 10 for you, and what the title is like without spoilers. Usually less than a cent, a little more for a new title, which AI looks up online first. The answer stays until you ask again.
- **What AI knows about you**, read only from what you rated and watched. Less than a cent.
- **What you tell AI**: a few words of your own, such as "no horror". They are only a hint; your ratings count more.

Everything is on one **AI** page: the sparkles at the top of Home on a phone or tablet, also in Settings, and in the menu on the TV. Each profile has its own, and a sync with the TV brings it to both.

**Add the key on a phone or tablet:** open the **AI** page.

**Add the key on the TV:** open **AI → OpenAI key** in the menu, scan the code with your phone and paste the key on the page that opens. You can also type it with the TV remote. The phone and the TV each keep their own key.

## Your privacy

- You sign in on 30nama's own page. This app never sees your 30nama password.
- Your history, likes and downloads stay on your device. 30nama gets your favorites, watchlist and progress, so they work on your other devices.
- The phone and the TV talk to each other directly at home. Titles, positions, ratings, searches, remote buttons and what you and AI wrote pass between them, never your account or your OpenAI key. A key that you paste for the TV is locked before it leaves the phone, and the TV never shows it or sends it back.
- If you use AI, your question and the names of titles you loved, liked, disliked, saved or watched go to OpenAI with your own key, with the words you wrote for it. Never your account or your name. To keep your titles out of questions, turn off **Use My Taste** on the AI page. Then there are no new picks either.
- There is no tracking.
- The iPhone installer passes your Apple password to a free signing tool, which signs in to Apple. [How that works](ARCHITECTURE.md#how-the-iphone-installer-works).

## Good to know

- This project is not made or approved by 30nama, Apple, Samsung, LG or Google.
- It contains no films or series. It only plays what your own account can play.

## For developers

[ARCHITECTURE.md](ARCHITECTURE.md) explains how everything works, how to build it, and which projects it is built on. The code is under the [MIT licence](LICENSE).

Want to help? Read [CONTRIBUTING.md](CONTRIBUTING.md). Found a security problem? Follow [SECURITY.md](SECURITY.md).
