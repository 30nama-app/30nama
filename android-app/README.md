# 30nama for Android

Two apps in one Gradle project: `phone/` for phones and tablets, and `tv/` for Android TV. To install them, see [INSTALL-ANDROID](../docs/INSTALL-ANDROID.md). The design is described in [ARCHITECTURE.md](../ARCHITECTURE.md#android-apps).

## Build

You need JDK 17 or later and the Android SDK. Open this folder in Android Studio, or run:

```sh
cd android-app
./gradlew :phone:assembleDebug :tv:assembleDebug
```

The files appear in `phone/build/outputs/apk/` and `tv/build/outputs/apk/`.

If Gradle cannot find the SDK, set `ANDROID_HOME`, or put `sdk.dir=YOUR_SDK_FOLDER` in `android-app/local.properties`. Git ignores that file.

## Versions

- **Phone:** `appVersion` in `phone/build.gradle.kts`. Keep it equal to the iPhone app.
- **TV:** read from `package.json`, the same as the Samsung TV app.

## Sign a release

Android accepts an update only when it is signed with the same key as the installed app. The release key is not in git. To sign with your own, make `private/android-signing.properties` in the main folder, with the key file next to it:

```properties
storeFile=YOUR_KEY.jks
storePassword=YOUR_PASSWORD
keyAlias=YOUR_ALIAS
```

Then run `./gradlew :phone:assembleRelease :tv:assembleRelease`. If you publish your own copy, change both `applicationId` values too.

## How it behaves

- **Quality:** each title starts at the highest quality the account and device support, or at the one chosen in Settings.
- **Players:** ExoPlayer first, and VLC when a file cannot be played. Picture in Picture works on phones.
- **Downloads (phone):** saved copies always play from the device. Protected streams cannot be saved.
- **Not on the phone yet:** the TV remote, the sync with a TV and the AI features of the iPhone app.
- **TV screens:** edit them in `tizen-app/`. They are copied here at build time.

## VLC licence

Both apps include the unmodified library `org.videolan.android:libvlc-all` 3.7.8 under LGPL 2.1. Source: [VLC for Android](https://code.videolan.org/videolan/vlc-android). You can replace it with your own compatible build: change the `vlc` version in `gradle/libs.versions.toml`, build, and sign the app again. The licence text is in `media/src/main/assets/licenses/`.
