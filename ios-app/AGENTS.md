# 30nama iPhone and iPad

Read the root [AGENTS.md](../AGENTS.md) first. In the owner's checkout, `../private/OWNER.md` also applies.

- The app identifier comes from `Config.xcconfig`, or from an ignored `Local.xcconfig`. The Keychain service and background download names follow it, so changing it loses the login.
- Keep `provider-session-v1`, the account storage, download manifests and offline media locations readable. Keep credentials and signed media links out of logs. Only an explicit sign-out or a confirmed invalid session clears the token.
- `update-ios.sh` is for a signed private build. `build-public-ipa.sh` makes the unsigned file for releases. Never publish the first kind.
- Raise the build number on every signed export.
- Label adaptive playback and show the real resolution when known. Do not silently lower quality on slow connections.
