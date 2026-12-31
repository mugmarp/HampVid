# HampVid

A dark-first, privacy-focused Android YouTube client built natively with Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, Room, and optional Firebase Auth + Cloud Firestore sync.

## Features

- **Cinematic Dark Interface & Adaptive Shell**: Deep `#050507` canvas paired with `#E84A27` accents, bundled `Outfit` typography, rounded-top bottom navigation bar (`Compact`) / navigation rail (`Medium`/`Expanded`), and theme switching (`Dark` / `Light` / `System`).
- **Client-Side InnerTube Discovery**: Live personalized home feed (`FeedMode`: `For you`, `Balanced`, `Explore`), category chips (including live `Subscriptions`), debounced search with autocomplete, channel pages, Shorts (2-column grid + vertical pager player), threaded comments (`Top`/`Newest`), related videos, and hybrid BotGuard PO token generation (`HybridPoTokenProvider`: headless WebView primary + in-process Rhino `1.8.1` fallback).
- **Native Media3 ExoPlayer & Split Minimization**: Adaptive HLS, DASH, progressive MP4, and paired video/audio playback across an 8-client InnerTube cascade with safe AVC compatibility fallback, quality locks, playback speed (`0.25x`–`3.0x`), WebVTT closed captions, fullscreen-only aspect-ratio switching, SponsorBlock segment skipping, and global sleep timer.
  - **Video:** Free-floating, resizable, edge-tuckable `FloatingMiniPlayer` (in-app) and OS Picture-in-Picture (background).
  - **Audio-Only (Online & Offline):** Full-width docked `MiniPlayerBar` (in-app when minimized) and `HampVidPlaybackService` media notification (background, no PiP).
- **Player Gestures & Controls**: Double-tap seek, widened center vertical swipe for brightness (left) / volume (right) HUDs, pull-down title gesture for fullscreen (gated at scroll-top), Current Chapter card, and fullscreen `"More videos"` carousel.
- **Persistent Offline Download Manager**: JobScheduler-backed resumable transfers (`TransferEngine` + SQLite WAL journal `DownloadStore` v2), progressive MP4, AAC-to-M4A demuxing (`PlatformAudioProcessor`), separate video/audio muxing (`PlatformVideoAudioMuxer`), media validation, storage footprint tracking, and OS Share Sheet export via `FileProvider`.
- **Local-First Room Library + Optional Cloud Sync**:
  - **Anonymous Local Mode (Default)**: Swipeable Library tabs (`HorizontalPager`), History search/filters/date grouping, likes, dislikes, saves, custom playlists, channel subscriptions, and offline downloads stay private on-device in Room SQLite (`HampVidDatabase` v6).
  - **Optional Google Sign-In & Cloud Sync**: Authenticating via Android `CredentialManager` (`GoogleAuthManager`) signs into Firebase Auth and activates owner-isolated Cloud Firestore sync (`R.string.firestore_database_id`) with cross-account merge gating and coalesced retry queuing (`CloudHistoryQueueLogic`), plus optional YouTube Data API v3 subscription/playlist sync.
- **In-App Release Updates**: Opt-in GitHub release checks via `GitHubReleaseClient`.

## Architecture

```text
app/src/main/java/com/hamp/vid/
├── HampVidApplication.kt
├── MainActivity.kt
├── domain/
│   ├── AppUpdateModels.kt
│   ├── AudioTrackSupport.kt
│   ├── ChannelModels.kt
│   ├── DownloadComposerLogic.kt
│   ├── DownloadsHubLogic.kt
│   ├── FeedPersonalizer.kt
│   ├── MediaModels.kt
│   ├── MediaSelection.kt
│   ├── NetworkPolicy.kt
│   ├── SponsorBlockModels.kt
│   └── UserFacingError.kt
├── playback/
│   ├── GlobalQueueManager.kt
│   ├── HampVidPlaybackHost.kt
│   ├── HampVidPlaybackService.kt
│   ├── HampVidSessionPlayer.kt
│   ├── PlaybackContracts.kt
│   └── PlaybackEngineController.kt
├── data/
│   ├── AppErrorMapper.kt
│   ├── GitHubReleaseClient.kt
│   ├── PlaybackPreferences.kt
│   ├── ShortsMetadataStore.kt
│   ├── SponsorBlockClient.kt
│   ├── SubscriptionBadgeTracker.kt
│   ├── YouTubeRepository.kt
│   ├── account/
│   │   ├── GoogleAuthManager.kt
│   │   ├── YouTubeAccountApi.kt
│   │   └── YouTubeSyncRepository.kt
│   ├── cache/MediaPlaybackCache.kt
│   ├── captions/CaptionsService.kt
│   ├── cloud/
│   │   ├── CloudHistoryQueueLogic.kt
│   │   ├── CloudModels.kt
│   │   ├── CloudSyncViewModel.kt
│   │   ├── FirestoreErrorHandler.kt
│   │   └── FirestoreLibraryRepository.kt
│   ├── db/
│   │   ├── HampVidDao.kt
│   │   ├── HampVidDatabase.kt
│   │   ├── HampVidEntities.kt
│   │   ├── LibraryRepository.kt
│   │   ├── LocalBackupCodec.kt
│   │   └── OfflineExtrasCodec.kt
│   ├── device/AndroidVideoDecoderProbe.kt
│   ├── download/
│   │   ├── DownloadHelpers.kt
│   │   ├── DownloadRepository.kt
│   │   ├── DownloadStore.kt
│   │   ├── DownloadTransferMetrics.kt
│   │   ├── DownloadTransferPolicy.kt
│   │   ├── MediaValidation.kt
│   │   ├── NativeDownloadService.kt
│   │   ├── NativeDownloads.kt
│   │   ├── PlatformAudioProcessor.kt
│   │   ├── PlatformVideoAudioMuxer.kt
│   │   └── TransferEngine.kt
│   ├── innertube/
│   │   ├── AndroidBotGuardPoTokenProvider.kt
│   │   ├── BotGuardProtocol.kt
│   │   ├── BotGuardRhinoRuntime.kt
│   │   ├── BrowseExtractor.kt
│   │   ├── CipherDecipherer.kt
│   │   ├── HybridPoTokenProvider.kt
│   │   ├── InnerTubeClient.kt
│   │   ├── InnerTubeConstants.kt
│   │   ├── PlayerExtractor.kt
│   │   ├── PlayerJsEvaluator.kt
│   │   ├── PlayerJsParser.kt
│   │   ├── PlayerScriptRepository.kt
│   │   ├── PoTokenProvider.kt
│   │   ├── SearchSuggestionsClient.kt
│   │   └── WebViewBotGuardPoTokenProvider.kt
│   └── network/NetworkMonitor.kt
└── ui/
    ├── HampVidViewModelFactory.kt
    ├── theme/
    ├── navigation/HampVidRoutes.kt
    ├── components/
    ├── home/
    ├── search/
    ├── channel/
    ├── shorts/
    ├── library/
    ├── profile/
    ├── settings/
    └── player/
```

## Build & Signing

- **Firebase Configuration**: Local builds use `app/google-services.json` and `app/src/main/res/values/firebase_applet_config.xml` (`firestore_database_id`). In CI/release workflows, if `app/google-services.json` is omitted from Git, it is decoded from the `GOOGLE_SERVICES_JSON_BASE64` repository secret. Security rules are defined in `firestore.rules` with schema documentation in `firebase-blueprint.json`.
- **Reproducible Debug & Release CI**: Continuous integration (`.github/workflows/android.yml`) restores `debug.keystore` from `debug.keystore.base64` (or generates an ephemeral CI debug keystore via `keytool` when absent), runs deterministic unit tests + Lint, and builds APKs. Production release builds (`.github/workflows/release.yml`, triggered on `v*` tags or manual dispatch) re-sign the R8-minified APK using `apksigner` and the `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` repository secrets.

```bash
./gradlew :app:assembleDebug
```

## Testing & Verification

### 1. Deterministic JVM & Robolectric Suite (Offline)
Runs 41 test files covering InnerTube/BotGuard/cipher parsing, `MediaSelection`, Account API/Room/Cloud sync isolation, Download transfer/store/muxing, navigation, and Compose UI Robolectric tests (`@Config(sdk = [35])`) without network dependencies:

```bash
./gradlew :app:testDebugUnitTest
```

### 2. Opt-In Live InnerTube Diagnostic Probes (Network Required)
Live extraction checks against YouTube/googlevideo are gated off by default for CI determinism and can be run manually:

```bash
./gradlew :app:testDebugUnitTest -Dhampvid.liveTests=true
```

### 3. Firestore Security Rules Verification (Emulator)
Verifies owner-only isolation, schema validation, immutable audit fields, and unauthenticated deny-all behavior against `firestore.rules`:

```bash
firebase emulators:exec --only firestore "node --test firestore.test.js"
```

## Documentation

- [AI Agent Guide — Core Implementations, Extractors & Signing](docs/AGENT_CORE_AND_EXTRACTORS.md)
- [Roadmap & Decisions](docs/ROADMAP_AND_DECISIONS.md)
- [SnapTube 7.70.1 APK Analysis & Notes](docs/SNAPTUBE_7_70_1_ANALYSIS.md)
