# Making a release

1. Raise the versions:
   - TV apps: `tizen-app/config.xml` and `package.json`.
   - iPhone: `ios-app/Nama.xcodeproj`.
   - Android phone: `appVersion` in `android-app/phone/build.gradle.kts`, the same as the iPhone.
2. On a Mac with Xcode and the Android SDK, build the release files. The LG app also needs Node.js 20 or later:

   ```sh
   ./make-release.sh
   ```

   It stops if a file holds something personal, such as your user name, home folder, network address or signing identity, or if an Android app is not signed with the release key.
3. Create a GitHub release and attach all files from `release/`. Keep the file names: the installers and guides look for them in the **latest** release.
4. Run `./install-iphone.sh --check` to confirm that the installer finds the new files.

| File | For |
| --- | --- |
| `30nama-ios-unsigned.ipa` and `.sha256` | iPhone and iPad |
| `30nama-android.apk` | Android phone and tablet |
| `30nama-tv.wgt` | Samsung TV |
| `30nama-android-tv.apk` | Android TV and Google TV |
| `30nama-lg.ipk` | LG TV |

Never attach an IPA made with `ios-app/update-ios.sh`. It contains device IDs and the signer's name.

## The Android signing key

The key and its password are in `private/`, which git ignores. Every Android update must be signed with the same key. If it is lost, people have to remove the app and lose their login and downloads. Keep a backup outside this computer.

## Updating the signing tool

Both installers pin one version of the tool and its SHA-256 fingerprints. To change it, update the version and every fingerprint in `install-iphone.sh` and `install-iphone.ps1`, using the digests on the tool's release page.
