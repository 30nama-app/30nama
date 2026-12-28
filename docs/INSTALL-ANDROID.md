# Install on Android

Works on Android 7 or later. The app is not in the Play Store, so you install the file yourself. It is free and does not need renewing.

| Your device | File |
| --- | --- |
| Phone or tablet | [30nama-android.apk](https://github.com/30nama-app/30nama/releases/latest/download/30nama-android.apk) |
| Android TV or Google TV | [30nama-android-tv.apk](https://github.com/30nama-app/30nama/releases/latest/download/30nama-android-tv.apk) |

Only use files from this project's release page. The same app from another site may have been changed.

## Phone and tablet

1. On the phone, download **30nama-android.apk** from the table above.
2. Open the file from the download message, or from the Files app.
3. If Android says your browser may not install apps, tap **Settings**, allow it, and go back.
4. Tap **Install**. You can turn the permission off again afterwards.
5. Open 30nama and sign in with your 30nama account.

## Android TV and Google TV

Pick the way that suits you. Each one ends with **Install** on the TV, and a question to allow the app that opens the file.

**From your phone**

1. Install **Send files to TV** from the Play Store on the phone and on the TV.
2. Download **30nama-android-tv.apk** on the phone.
3. Send it to the TV with that app, then open it on the TV. A file manager from the Play Store helps if the TV does not open it.

**With a USB stick**

1. Copy **30nama-android-tv.apk** to the stick on a computer, and plug it into the TV.
2. Open it with a file manager on the TV.

**With a computer**

1. On the TV: Settings → System → About, and press **Android TV OS build** seven times. Then turn on **USB debugging** in Developer options. If your TV has only **Wireless debugging**, it needs [pairing first](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi).
2. On a computer with Google's [platform tools](https://developer.android.com/tools/releases/platform-tools), using the TV's network address:

   ```sh
   adb connect TV_ADDRESS
   adb install -r 30nama-android-tv.apk
   ```

3. Accept the computer on the TV when it asks. Turn debugging off again when you are done.

Then open 30nama on the TV and scan the QR code with your phone to sign in.

## Update

Install the newer file over the old one. Your login, history and downloads stay. Do not remove the old app first.

## Errors

| What you see | What to do |
| --- | --- |
| "Your phone isn't allowed to install unknown apps" | Tap Settings in that message and allow the app you opened the file with. |
| Play Protect says the app is unknown | It has not seen this app before. Check that the file came from this project, then choose to install anyway. |
| Android says the developer is not verified | Google is starting this check country by country from 2027. Install from a computer with `adb`, or turn on Android's own option for unverified apps. That option makes you wait a day the first time. |
| "App not installed" | Free some space and try again. If another copy of 30nama is installed, it may come from a different place. Removing that copy also removes its login and downloads. |
| "There was a problem parsing the package" | The download is not complete, or Android is older than 7. Download it again. |
| HTTP 403 instead of a sign-in code | 30nama is refusing the connection. Try again later, or without a VPN. |
