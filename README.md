# HampVid

A dark-first, privacy-focused Android YouTube client built natively with Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, Room, and optional Firebase Auth + Cloud Firestore sync.

## Features

- **Cinematic Dark Interface**: Deep `#050507` canvas paired with `#E84A27` accents and bundled `Outfit` typography.
- **Client-Side InnerTube Discovery**: Live home feed, category filtering, debounced search, related videos, comments, and in-process Rhino BotGuard PO token generation.
- **Native Media3 ExoPlayer**: Adaptive HLS, progressive MP4, and paired video/audio playback with multi-client fallback, quality selection, playback speed (`0.25x`–`2.0x`), WebVTT closed captions, and aspect-ratio switching.
- **Player Gestures & HUD**: Double-tap left/right seek (`-10s` / `+10s`), vertical drag brightness (left) and media volume (right) adjustments, and interactive scrubber.
- **Persistent Offline Download Manager**: JobScheduler-backed resumable transfers (`TransferEngine` + SQLite journal), progressive MP4, AAC-to-M4A demuxing (`PlatformAudioProcessor`), separate video/audio muxing (`PlatformVideoAudioMuxer`), media validation, storage footprint tracking, and OS Share Sheet export via `FileProvider`.
- **Local-First Room Library + Optional Cloud Firestore Sync**:
  - **Anonymous Local Mode (Default)**: Watch history with resume progress, likes, saves, custom playlists, channel subscriptions, and offline downloads stay private on-device in Room SQLite (`HampVidDatabase`).
  - **Optional Google Sign-In & Cloud Firestore Sync**: Authenticating via Android `CredentialManager` (`GoogleAuthManager`) signs into Firebase Auth and activates real-time sync of user profiles, library items, playlists, and subscriptions in a named Cloud Firestore database (`R.string.firestore_database_id`), plus optional YouTube Data API v3 subscription/playlist sync.

## Architecture

```text
app/src/main/java/com/hamp/vid/
├── HampVidApplication.kt
├── MainActivity.kt
├── domain/
│   └── MediaModels.kt
├── data/
│   ├── YouTubeRepository.kt
│   ├── account/
│   │   ├── GoogleAuthManager.kt
│   │   ├── YouTubeAccountApi.kt
│   │   └── YouTubeSyncRepository.kt
│   ├── captions/
│   │   └── CaptionsService.kt
│   ├── cloud/
│   │   ├── CloudModels.kt
│   │   ├── CloudSyncViewModel.kt
│   │   ├── FirestoreErrorHandler.kt
│   │   └── FirestoreLibraryRepository.kt
│   ├── db/
│   │   ├── HampVidEntities.kt
│   │   ├── HampVidDao.kt
│   │   ├── HampVidDatabase.kt
│   │   └── LibraryRepository.kt
│   ├── download/
│   │   ├── DownloadHelpers.kt
│   │   ├── DownloadRepository.kt
│   │   ├── DownloadStore.kt
│   │   ├── MediaValidation.kt
│   │   ├── NativeDownloadService.kt
│   │   ├── NativeDownloads.kt
│   │   ├── PlatformAudioProcessor.kt
│   │   ├── PlatformVideoAudioMuxer.kt
│   │   └── TransferEngine.kt
│   └── innertube/
│       ├── AndroidBotGuardPoTokenProvider.kt
│       ├── BrowseExtractor.kt
│       ├── CipherDecipherer.kt
│       ├── InnerTubeClient.kt
│       ├── InnerTubeConstants.kt
│       ├── PlayerExtractor.kt
│       └── PoTokenProvider.kt
└── ui/
    ├── HampVidViewModelFactory.kt
    ├── theme/
    ├── navigation/HampVidRoutes.kt
    ├── components/HampVidComponents.kt
    ├── home/
    ├── explore/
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
Runs parsing/cipher tests, MediaSelection tests, Account API/Room migration tests (against local HTTP mock server), Download transfer/store tests, and Cloud/Compose UI Robolectric tests without network dependencies:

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

- [Audit Log, Architecture Decisions & Roadmap](docs/ROADMAP_AND_DECISIONS.md) — Phase 1 audit fixes, security & sync decision (official OAuth + Firestore retry queue vs. excluded SnapTube patterns), open items, and Phases 2–5 plan.
- [SnapTube 7.70.1 APK Analysis & User Notes](docs/SNAPTUBE_7_70_1_ANALYSIS.md) — Complete reference archive of the provided SnapTube analysis, watch-history API notes, and screenshot/UX feedback.

