# 30nama for iPhone and iPad

A SwiftUI app for iOS and iPadOS 17 and later. To install it, see the [main README](../README.md#install-on-iphone-or-ipad). The design is described in [ARCHITECTURE.md](ARCHITECTURE.md).

## Build

You need a Mac with Xcode. Fetch the video framework once (it is large, so git does not hold it):

```sh
./ios-app/fetch-vlc.sh
```

Then open `ios-app/Nama.xcodeproj` and run the **Nama** scheme. A build without signing, for the simulator:

```sh
xcodebuild -project ios-app/Nama.xcodeproj -scheme Nama -configuration Debug \
  -destination 'generic/platform=iOS Simulator' -derivedDataPath ios-app/build/DerivedData \
  CODE_SIGNING_ALLOWED=NO build
```

## Sign with your own account

Copy `Local.xcconfig.example` to `Local.xcconfig` and fill in your identifier and team. Keep both the same for every update.

`update-ios.sh` builds a signed Ad Hoc version for your own registered devices and installs it in place. It needs a paid developer account:

```sh
./ios-app/update-ios.sh --device 'My iPhone' --version 1.6.1 --build 11
```

## Public file for releases

```sh
./ios-app/build-public-ipa.sh
```

This makes `dist/public/30nama-ios-unsigned.ipa`, with no signature and nothing personal inside.

## How it behaves

- **Quality:** each title starts at the highest quality the account offers, or at the one chosen in Settings. Quality lists the rest.
- **Players:** Apple's player is used where it can play the file, and VLC for MKV and similar files. AirPlay needs Apple's player. When the app is left, the film goes on in a small window. For a file that plays in VLC this needs a stream of the same film.
- **Downloads:** saved copies always play from the device. Protected streams cannot be saved.
- **TV, Siri, sharing and AI:** see [ARCHITECTURE.md](ARCHITECTURE.md#tv-siri-sharing-and-ai). The share button is only in builds you sign with Xcode, not in the public file.
- **Home:** see [Home, suggestions and awards](../ARCHITECTURE.md#home-suggestions-and-awards).

## VLC licence

The app includes the unmodified MobileVLCKit 3.7.5 framework under LGPL 2.1 or later. `fetch-vlc.sh` downloads VideoLAN's official archive and checks its fingerprint. Licence: [MobileVLCKit-LICENSE.txt](Nama/Resources/MobileVLCKit-LICENSE.txt). Source: [VLCKit a213fd11](https://github.com/videolan/vlckit/tree/a213fd11) and [VLC 6de05adc](https://github.com/videolan/vlc/tree/6de05adc). You can replace the framework with your own compatible build and sign the app again.
