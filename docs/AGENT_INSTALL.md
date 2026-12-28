# Install guide for AI agents

You are helping a person install, renew, update or fix 30nama. Find the matching scenario and follow only that one.

## Rules

1. **Never ask for, type, paste, log or store a password or a verification code** (Apple, Google, Samsung, LG or 30nama). The person types them.
2. **The person runs the iPhone installer in their own terminal window.** It needs a real terminal and stops with a clear message without one. Do not pipe answers into it.
3. **Never delete the installed app to fix a problem.** That erases the 30nama login and downloads. Install over it.
4. **Never use an Apple ID from a paid developer account, or one that signs other apps.** The signing tool may cancel its certificates without asking. If the person only has such an account, use scenario D.
5. **Do not turn off security settings** beyond the steps written here.
6. Say what you did not check. A finished command does not prove that the app opens. Ask the person to open it.

## Find the scenario

Ask only what you cannot detect: which device, and which computer.

The easiest way for each device. Offer this one first:

- **Android phone or tablet:** the person opens the app file on the phone and taps Install. No computer.
- **Android TV:** the person sends the TV app file from their phone to the TV.
- **iPhone or iPad:** the one-line installer on any computer, with a cable and the person's own free Apple ID. There is no file that installs by itself, because Apple requires each copy to be signed for the device. Say early that it must be renewed every 7 days with the same command.
- **Samsung TV:** Apps2Samsung on a computer in the same network.
- **LG TV:** LG's Developer Mode on the TV, and a computer in the same network. Say early that the person must press **EXTEND** in the Developer Mode app about once a month, or LG removes the app.

| Situation | Scenario |
| --- | --- |
| iPhone or iPad, with a Mac or Linux computer | [A](#a-iphone-or-ipad-from-mac-or-linux) |
| iPhone or iPad, with a Windows computer | [B](#b-iphone-or-ipad-from-windows) |
| The iPhone app stopped opening, or 7 days have passed | [C](#c-renew-or-update-on-iphone) |
| The person has Xcode, or only a paid developer account | [D](#d-build-with-xcode) |
| The person already uses SideStore, AltStore, Sideloadly or Impactor | [E](#e-the-person-already-has-a-sideloading-app) |
| iPhone or iPad, but no computer | [F](#f-no-computer) |
| Samsung TV, first install | [G](#g-samsung-tv-first-install) |
| Samsung TV, newer version | [H](#h-samsung-tv-update) |
| Android phone or tablet, install or update | [I](#i-android-phone-or-tablet) |
| Android TV or Google TV, install or update | [J](#j-android-tv-or-google-tv) |
| LG TV, install or update | [K](#k-lg-tv) |
| Apple TV or another TV | [L](#l-unsupported-devices) |
| An error appeared | [M](#m-errors) |

## A. iPhone or iPad from Mac or Linux

Needs: iOS or iPadOS 17 or later, a data cable, and a free Apple ID. On Linux, also the `usbmuxd` package.

1. Test the computer first. You may run this yourself. It signs in to nothing and installs nothing:

   ```sh
   curl -fsSL https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.sh | bash -s -- --check
   ```

   Expect `Signing tool: ready`, `App: ready` and `iPhone or iPad: connected`. If it is not connected, ask the person to unlock the phone, tap **Trust** and try another cable.
2. Tell the person rule 4 in plain words, then have them run this in their own terminal:

   ```sh
   curl -fsSL https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.sh | bash
   ```

   They type `yes`, the Apple ID email, the password and the 6-digit code. The password and code stay invisible while typing.
3. First time only, on the phone:
   - **Settings → Privacy & Security → Developer Mode** → on → restart → confirm. This option appears only after a first install attempt.
   - **Settings → General → VPN & Device Management** → the Apple ID → **Trust**.
4. **Done when** the person opens 30nama and sees the sign-in code. They sign in to 30nama on its own page.
5. Tell them it opens for 7 days, and that the same command renews it.

## B. iPhone or iPad from Windows

Same as A, with these differences:

- Install iTunes from <https://support.apple.com/en-us/106372> first. It contains the driver that finds the phone.
- To test without signing in, in PowerShell:

  ```powershell
  irm https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.ps1 -OutFile install-iphone.ps1
  powershell -ExecutionPolicy Bypass -File .\install-iphone.ps1 -Check
  ```

- The person runs this in a normal PowerShell window (not PowerShell ISE):

  ```powershell
  irm https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.ps1 | iex
  ```

Then continue from step 3 of scenario A.

## C. Renew or update on iPhone

Renewing and updating are the same: run the command from A or B again. It fetches the newest release and installs it over the old one.

- Use the **same Apple ID** as before. Another one creates a second copy of the app without the login and downloads.
- Do not delete the old app, even if it no longer opens.
- If it asks to sign in again, that is normal. Saved Apple sessions expire.

## D. Build with Xcode

Use this when the person has a Mac with Xcode, or a paid developer account. A paid account makes the app last up to a year. Xcode does not cancel other certificates without asking.

1. Clone the repository and fetch the video framework:

   ```sh
   git clone https://github.com/30nama-app/30nama.git
   cd 30nama
   ./ios-app/fetch-vlc.sh
   cp ios-app/Local.xcconfig.example ios-app/Local.xcconfig
   ```

2. In `ios-app/Local.xcconfig`, set `NAMA_BUNDLE_ID` to an identifier only they use, and `DEVELOPMENT_TEAM` to their team ID. Never change either one later: iOS would treat it as a different app.
3. The person signs in under **Xcode → Settings → Accounts**.
4. Open `ios-app/Nama.xcodeproj`, choose the **Nama** scheme and their iPhone, and press Run.
5. Finish with step 3 of scenario A.

## E. The person already has a sideloading app

They can import the app file from the newest release into that app:

`https://github.com/30nama-app/30nama/releases/latest/download/30nama-ios-unsigned.ipa`

Do not run the installer with the same Apple ID as well: it may cancel the certificate the other app uses.

## F. No computer

There is no computer-free first install from this project. Say so. A friend's computer works: afterwards, run the installer there with `--sign-out` (Windows: `-SignOut`). They need a computer again for each renewal.

Do not suggest websites that offer "signed" copies or ask to install a profile. They are not from this project.

## G. Samsung TV, first install

Follow [INSTALL-TV.md](INSTALL-TV.md). Who does what:

- **The person:** turns on Developer Mode with the remote, restarts the TV, signs in to Samsung in the browser, and scans the 30nama code.
- **You may:** find the computer's network address, download Apps2Samsung and the TV file, find the TV with `scan`, and run the install.

**Done when** 30nama opens on the TV and shows a QR code.

## H. Samsung TV update

1. Use the **same computer** as the first install. It holds the signing certificate, and the TV refuses an update signed by another one.
2. Ask the person to leave 30nama and stay on the TV's Home screen.
3. Install the newer file over the old one, exactly as in G.
4. Never use `--remove-first`, `--allow-remove`, `--new-id` or `--force-login`. They erase the login or create a second app.
5. The progress can stop part-way (34% and 65% have been seen) although the update worked. Check the version with `installed --tv TV_ADDRESS` before trying again.

## I. Android phone or tablet

Needs Android 7 or later. First install and update are the same.

**Without a computer.** The person does this on the phone, following [INSTALL-ANDROID.md](INSTALL-ANDROID.md#phone-and-tablet). Guide them one step at a time.

**With a computer and a cable:**

1. You need Google's [platform tools](https://developer.android.com/tools/releases/platform-tools) for the `adb` command. Ask before you download them.
2. The person turns on **USB debugging**: Settings → About phone → tap **Build number** seven times, then Settings → System → Developer options. Some brands use other names.
3. The person plugs in the phone, unlocks it and accepts the computer. `adb devices` must list it as `device`, not `unauthorized`.
4. Download and install:

   ```sh
   curl -fLO https://github.com/30nama-app/30nama/releases/latest/download/30nama-android.apk
   adb install -r 30nama-android.apk
   ```

   `-r` installs over the old app and keeps the login and downloads. With more than one device connected, add `-s SERIAL` after `adb`.
5. Remind the person to turn USB debugging off again.

**Done when** the person opens 30nama and sees the sign-in code.

## J. Android TV or Google TV

Needs Android 7 or later. Use the TV file, `30nama-android-tv.apk`. The phone file does not work with a remote. First install and update are the same.

**Without a computer.** The person sends the file from a phone or a USB stick, following [INSTALL-ANDROID.md](INSTALL-ANDROID.md#android-tv-and-google-tv).

**With a computer on the same network:**

1. Get `adb` as in I.
2. The person opens Settings → System → About on the TV and presses **Android TV OS build** seven times, then turns on **USB debugging** in Developer options. They read you the TV's address from the network settings.
3. Connect. The person accepts the computer on the TV:

   ```sh
   adb connect TV_ADDRESS
   ```

   If the TV offers only **Wireless debugging**, choose **Pair device with pairing code** there. Run `adb pair ADDRESS:PORT` with the address and port shown beside the code, and let the person type the code. Then run `adb connect` with the address and port on the main Wireless debugging screen, which are different.
4. Download and install:

   ```sh
   curl -fLO https://github.com/30nama-app/30nama/releases/latest/download/30nama-android-tv.apk
   adb -s TV_ADDRESS:PORT install -r 30nama-android-tv.apk
   ```

   Take the exact `TV_ADDRESS:PORT` from `adb devices`.
5. Run `adb disconnect`, and remind the person to turn debugging off again.

**Done when** 30nama opens on the TV and shows a QR code.

**For I and J:** if Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, the installed copy came from somewhere else. Do not uninstall it without the person's clear yes: that erases its login and downloads.

## K. LG TV

Needs an LG smart TV from 2020 or later (webOS 5 or newer), a computer on the same network, and [Node.js](https://nodejs.org) 20 or later. First install and update are the same. The LG app has not been confirmed on a real TV yet, so say that before you start.

1. The person does step 1 of [INSTALL-LG.md](INSTALL-LG.md#1-turn-on-developer-mode-on-the-tv) with the remote: the LG account, the Developer Mode app, **Dev Mode Status** on, a restart, and **Key Server** on. They read you the TV's IP address and leave that screen open.
2. Get LG's own command-line tool. Ask before you install it:

   ```sh
   npm install -g @webos-tools/cli
   ```

3. Add the TV:

   ```sh
   ares-setup-device -a lgtv -i "username=prisoner" -i "host=TV_ADDRESS" -i "port=9922"
   ```

   If `lgtv` is already in `ares-setup-device --list`, use `-m` instead of `-a`.
4. The person runs this in their own terminal and types the passphrase from the TV, with the same capital letters:

   ```sh
   ares-novacom --getkey -d lgtv
   ```

5. Download, install and open:

   ```sh
   curl -fLO https://github.com/30nama-app/30nama/releases/latest/download/30nama-lg.ipk
   ares-install -d lgtv 30nama-lg.ipk
   ares-launch -d lgtv app.nama30.lg
   ```

   To build the file from the code instead, run `./lg-app/build.sh`. It makes `dist/30nama-lg.ipk`.
6. Tell the person to open **Developer Mode** on the TV about once a month and choose **EXTEND**. If the time runs out, LG removes the app and its login.

For an update, repeat step 5. Repeat step 4 only if the TV refuses the connection. Never run `ares-install --remove`: it erases the login.

**Done when** 30nama opens on the TV and shows a QR code. Then ask the person to sign in and to play one film and one trailer, and to report what did not work together with the TV's model.

## L. Unsupported devices

There is no version for Apple TV or other TVs. Say so plainly. Do not offer files from other sites as if they came from this project.

## M. Errors

- iPhone and iPad: [errors and fixes](INSTALL-IPHONE.md#errors)
- Samsung TV: [errors and fixes](INSTALL-TV.md#errors)
- LG TV: [errors and fixes](INSTALL-LG.md#errors)
- Android: [errors and fixes](INSTALL-ANDROID.md#errors)

If the error is not listed, show the person the exact message and stop. Do not guess with destructive steps. They can open an issue. Remove emails, device IDs and network addresses from any log first.
