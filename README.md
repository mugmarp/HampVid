# HampVid

A dark-first, privacy-focused Android YouTube client built natively with Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, and Room.

## Features

- **Cinematic Dark Interface**: Deep `#050507` canvas paired with `#E84A27` accents and bundled `Outfit` typography.
- **Client-Side InnerTube Discovery**: Live home feed, category filtering, debounced search, related videos, and paginated comments without mandatory API keys.
- **Native Media3 ExoPlayer**: Adaptive HLS and progressive MP4 playback with automatic multi-client fallback, quality selection, playback speed (`0.25x`–`2.0x`), WebVTT closed captions, and aspect-ratio switching.
- **Player Gestures & HUD**: Double-tap left/right seek (`-10s` / `+10s`), vertical drag brightness (left) and media volume (right) adjustments, and interactive scrubber.
- **Persistent Offline Download Manager**: JobScheduler-backed resumable transfers (`TransferEngine` + SQLite journal), progressive MP4 and AAC-demuxed `.m4a` audio downloads, storage footprint tracking, and OS Share Sheet export via `FileProvider`.
- **On-Device Room Library**: Local-first history with resume progress, liked & saved videos, custom private playlists, and local channel subscriptions.
- **Adaptive Layout**: Bottom `NavigationBar` on compact screens and `NavigationRail` on medium/expanded screens with edge-to-edge insets.

## Architecture

```text
app/src/main/java/com/hamp/vid/
├── HampVidApplication.kt
├── MainActivity.kt
├── domain/
│   └── MediaModels.kt
├── data/
│   ├── YouTubeRepository.kt
│   ├── captions/CaptionsService.kt
│   ├── db/
│   │   ├── HampVidEntities.kt
│   │   ├── HampVidDao.kt
│   │   ├── HampVidDatabase.kt
│   │   └── LibraryRepository.kt
│   ├── download/
│   │   ├── TransferEngine.kt
│   │   ├── DownloadStore.kt
│   │   ├── NativeDownloads.kt
│   │   ├── NativeDownloadService.kt
│   │   ├── PlatformAudioProcessor.kt
│   │   ├── MediaValidation.kt
│   │   ├── DownloadHelpers.kt
│   │   └── DownloadRepository.kt
│   └── innertube/
│       ├── InnerTubeConstants.kt
│       ├── InnerTubeClient.kt
│       ├── CipherDecipherer.kt
│       ├── BrowseExtractor.kt
│       └── PlayerExtractor.kt
└── ui/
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

## Build

```bash
./gradlew :app:assembleDebug
```
