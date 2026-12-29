# Native architecture

## App and provider

- `NamaApp.swift` owns the universal SwiftUI app, compact tab navigation, regular-width split navigation and shared theme.
- `Shared/Provider.swift` implements HTTPS discovery, exact host allowlisting, the form-encoded WebTV action protocol, a two-request queue with spacing, bounded retry/backoff, a small account/language-scoped memory cache and generation checks. Credentials remain in request headers; redirects are rejected. Mutation and observer calls disable retries.
- `Shared/Models.swift` decodes variable JSON envelopes with a tolerant Codable transport representation and maps the relevant fields into UI models. IDs are converted to strings; optional fields can be absent.
- `Auth/LoginView.swift` presents the validated provider URL, code, QR and a five-second cancellable poll with a 60-second expiry. The app opens the provider's web sign-in. A transient network or HTTP 403 failure preserves the stored login.
- `Settings/Profiles.swift` holds the profile picker and editor. See [Profiles](../ARCHITECTURE.md#profiles) for the rules.
- `Shared/AppStore.swift` owns account state, the chosen profile, keychain session, ordered playback reports and local progress reconciliation. The profile is refreshed in the background.

## Catalogue and storage

Home combines 30nama's New Releases and Top 10 with rows built by `Home/Discover.swift` from `advanced_search`, `archive` and `search`, loaded one at a time in the background and cached per week in Caches. `Home/Taste.swift` holds the taste profile, stored per account in Application Support as `taste-<scope>.json`. The featured header only fills the carousel until the week's titles are ready. Browse and library use the provider menu, paged archive and list requests. Search normalizes Persian/Arabic letters, debounces 400 milliseconds and rejects stale results. Details loads metadata, list membership and entitled stream/download choices, and exposes episodes and resume. Artwork uses URLSession's local image cache and bounded memory caching.

Settings use UserDefaults. Keychain service equal to the app identifier, account `provider-session-v1`, device-local after-first-unlock accessibility. In Application Support, a separate versioned JSON file per account (hashed provider ID) holds local positions, history, recent searches and server progress observations. Each write is atomic. No signed media links are persisted in these records. The first previously unseen server observation is dated in the past, preventing an old backend value from overwriting known local progress. New changes and ordered observer reports reconcile later positions. Completed and dismissed items are excluded from Continue Watching.

## Media

`PlaybackCatalogue` merges entitled HLS and recursive download entries, attaches files to matched seasons/episodes, and can synthesize episodes from direct-file-only results. Source ranking prioritizes supported resolution, compatible HDR, bitrate when available, direct quality, release metadata and size. The TV's bounded release-title range inspection is carried over for incorrectly named direct episodes. The engine required for each source is shown in Quality.

`MediaEngine` defines the shared playback contract. `NativeEngine` implements AVPlayer, media selection and seek; `VLCEngine` wraps the pinned MobileVLCKit dynamic framework for MKV, other direct files and eligible HLS sources; `PlayerModel` loads fresh sources for new episodes, preserves position and track preferences on quality changes, saves local progress and emits ordered observer reports. `PlayerView` offers custom controls, Quality, subtitles, audio, speed, episode selection and AirPlay/PiP. External VTT/SRT is decoded in Unicode and rendered from playback time, with per-episode offset and subtitle style. Embedded media selections use AVFoundation.

HLS variant inspection reads playlists only, in bounded batches. Independent fixed variant URLs can be played directly. Masters with external media groups, session keys, variables or content steering must remain intact. Their highest choice is uncapped and marked adaptive. Lower adaptive choices set a bitrate ceiling. The Quality sheet reports actual presentation size when AVPlayer supplies it. See [Apple's bitrate documentation](https://developer.apple.com/documentation/avfoundation/avplayeritem/preferredpeakbitrate). A representative provider title is required to confirm actual highest rendition behavior, and adaptive masters cannot be guaranteed to remain at maximum quality on poor networks.

The app now has both AVPlayer and MobileVLCKit 3.7.5. The framework is fetched by `fetch-vlc.sh` from VideoLAN's production distribution, pinned to the published archive checksum and bundled as a signed dynamic framework. AVPlayer remains preferred for compatible media and its system playback features. VLC handles Matroska and other media outside AVPlayer's native format support. For a VLC HLS master, the decoder uses its documented highest adaptive logic and a height constraint for a manually selected lower variant. If a source fails, the model can attempt its alternative engine or a same-resolution source; the user retains manual control over lower quality. VLC's current video size is reported in the shared player, while AirPlay/PiP controls belong to AVPlayer. The close control binds directly to the presentation and cancels the playback tasks. Optional TMDB enrichment remains a follow-up.

Playback behavior since 1.2.0:

- VLC may report "buffering" during normal playback, so the indicator follows the playback clock instead. An early end of file is treated as a dropped connection and reopened at the same position.
- VLC opens at the resume point (`start-time`) and avoids reselecting the current audio track or speed.
- **Downloading ahead:** by themselves both players keep only seconds of a large file and stop while paused. For direct files `ReadAhead.swift` downloads ahead over three connections, also while paused, and both players read from a small server inside the app that only this device can reach. The rules are the same as on the TV: five minutes of the film, one minute for the first 20 seconds after a jump. Memory is the limit for very large files: a third of what the app may use, 1 GB at most. An 81 GB film gets a minute or more. Everything stays in memory and is gone when the player closes. If the helper cannot open a file, the player opens it directly, and after two failures it does so until the app restarts. AirPlay always opens files directly, because the television fetches them itself. In the background it stops unless the film plays on in Picture in Picture.
- Provider links fetched within five minutes are reused. Failed links are refreshed once automatically. The embedded-episode check runs while the file opens.
- At equal resolution, a fixed native stream ranks above a source that needs VLC.
- A missing stream or download list is a normal provider answer; only a failed request marks sources as partial, shown in Quality.
- Calls and unplugged headphones pause playback, VLC pauses in the background, and the screen stays awake while playing.

## Offline viewing

`PlayerModel` looks for a saved copy before any network request, in both the title page and the Downloads screen.

The Downloads section is accessible from Home, My List and Settings. Details offers a Download quality picker. The provider must have returned an entitled download file for that movie or episode; eligible native stream and file choices can be selected, and the default is the highest supported quality. Live or protected HLS without provider offline-key support is refused. MKV/MP4/M4V/MOV files use a background URLSession and HLS VOD uses AVAssetDownloadURLSession. A saved MKV file is checked with VLC before becoming ready for offline playback. For an adaptive master, an exact available variant is selected in the download configuration when its attributes are supplied. Apple validates the saved HLS asset for offline playback before the record is marked ready.

Download records and subtitle file locations are persisted per provider account under Application Support. Raw stream links are not stored in that manifest. Video and external subtitles download via background Apple sessions, with a Wi-Fi-only option enabled initially. The user can pause, resume, retry or remove items. A completed HLS package stays at the system-managed location, and file locations are stored relative to the app container to remain readable on in-place upgrades. Downloaded video and metadata do not enter iCloud backup. The app uses local sources and local watch progress when playing a downloaded title offline. Network/provider entitlement and device storage still determine which choices can be saved; real device verification is pending.

Sources: [Apple HLS persistence](https://developer.apple.com/documentation/avfoundation/using-avfoundation-to-play-and-persist-http-live-streams), [Apple background downloads](https://developer.apple.com/documentation/foundation/downloading-files-in-the-background).

## Additional reference

`thesaikodelik/30nama-apps` (MIT, commit `68aa2c4`) informed version 1.1.0. Its verified season-pack/download shape attaches size, quality, encoder and matching Persian subtitles to each file, avoiding guesses from filenames. The WebTV search flag uses true/false; advanced catalogue search sends the structured filter payload. Session invalidation now requires profile confirmation, because a playback response alone can also indicate missing entitlement. Original/stereo/5.1 playlists are grouped as alternative mixes at the same resolution, with a stereo fallback for explicitly unplayable audio. A user-selected mix affects audio, while resolution continues to default to the highest supported source. Subtitle parsing adapts the reference's Persian letter and bidirectional punctuation correction and supports importing a local subtitle file. The reference license is bundled.

## Release

`build-public-ipa.sh` makes the unsigned file for GitHub releases. `update-ios.sh` makes a signed private build and installs it in place. See [README](README.md).
