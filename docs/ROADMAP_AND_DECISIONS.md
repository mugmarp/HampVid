# HampVid Status & Decisions

Technical reference: [`AGENT_CORE_AND_EXTRACTORS.md`](AGENT_CORE_AND_EXTRACTORS.md) · Archive: [`SNAPTUBE_7_70_1_ANALYSIS.md`](SNAPTUBE_7_70_1_ANALYSIS.md).

## Current Capabilities
- **Discovery & Social:** Personalized home feed (`For you`, `Balanced`, `Explore`), live `Subscriptions` category chip, debounced search with autocomplete, channel pages, Shorts (2-column grid + vertical pager), threaded comments (`Top`/`Newest`), and related videos.
- **Playback & Minimization:** Native Media3 ExoPlayer across an 8-client InnerTube cascade with hybrid BotGuard PoToken generation (`WebViewBotGuardPoTokenProvider` primary + `AndroidBotGuardPoTokenProvider` Rhino fallback), safe AVC fallback, manual quality locks, speed control (`0.25x`–`3.0x`), WebVTT captions, fullscreen-only aspect switching, SponsorBlock segment skipping, and global sleep timer (pauses globally with in-player HUD or global snackbar when minimized).
  - **Video:** Resizable, edge-tuckable `FloatingMiniPlayer` (in-app) and OS Picture-in-Picture (background).
  - **Audio-Only (Online & Offline):** Docked `MiniPlayerBar` (in-app when minimized) and `HampVidPlaybackService` notification (background, no PiP).
- **Player UX:** Widened center vertical swipe zone (`25/75`) for brightness/volume HUDs, pull-down title gesture for fullscreen (gated at scroll-top), Current Chapter card, `Save to…` playlist sheet, fullscreen `"More videos"` carousel, watch-screen loading skeleton, and gesture guide.
- **Offline Downloads:** JobScheduler-backed resumable transfers (`TransferEngine` + `DownloadStore` SQLite v2 WAL), progressive MP4, AAC-to-M4A demuxing, separate video/audio muxing, validation, and `FileProvider` export.
- **Library, Profile & Sync:** Swipeable Library tabs (`HorizontalPager` with per-page `PullToRefreshBox`), History search/filters/date grouping, redesigned Profile screen (2×2 library grid, `Account & Backup`, horizontal `Subscriptions` avatar strip opening channels, quick settings rows with nested `SettingsGraph` navigation), local-first Room v6 storage, optional Firebase Auth + owner-scoped Firestore sync with `cloud_hist:$uid:$videoId` retry queue, cross-account merge gate (`last_synced_uid`), opt-in sign-out data clearing, and optional YouTube Data API v3 sync.
- **Settings & Polish:** Theme modes (`Dark` / `Light` / `System`), rounded-top bottom navigation bar (`24.dp` circular hairline arc), and in-app GitHub release update checks.

## Open Engineering Items
- **Live InnerTube Verification:** Client versions (`ANDROID_VR 1.71.26`, `MWEB 2.20260708.05.00`, `TVHTML5 7.20260707.07.00`, `IOS 21.26.4`, `ANDROID 21.26.364`, `WEB`/`WEB_SAFARI 2.20260708.00.00`, `VISIONOS 0.1`, `Chrome/159.0.0.0`) and recovery fixes (`excludeClients` live retry, fail-closed `n`-param handling + `PLAYER_JS` diagnostic, non-poisoning `visitorData` caching, mid-cascade `WEB_FAMILY` + PoToken invalidation) pass offline unit tests but still need live verification on a residential mobile network (cloud VPS IPs hit `LOGIN_REQUIRED` bot gating).
- **Bottom bar corner translucency (`MainActivity.kt`):** `Scaffold` `innerPadding` currently keeps content above the bottom bar, showing solid background behind its `24.dp` outer rounded corners rather than scrolling content.
- **Home `"Top"` pill overlap (`HomeScreen.kt`):** A bottom-right tucked `FloatingMiniPlayer` can overlap the `"Top"` pill anchored at `Alignment.BottomEnd`.
- **Player channel avatar (`PlayerScreen.kt`, `PlayerFeedSections.kt`):** `VideoInfoBlock` renders initials only, and `PlayerScreen` passes `""` for `channelAvatar` into `onOpenChannel`.
- **Pull-down fullscreen hint (`PlayerFeedSections.kt`):** No subtle visual affordance indicates the title can be pulled down into fullscreen.

## Do Not Touch
- `debug.keystore*`, `signingConfigs` / `signingConfig` assignments in `app/build.gradle.kts`, `local.properties`, `metadata.json` (`name` / `majorCapabilities`), `/HampSVG.svg`, `/hampsvg.xml`, `firestore.rules`, Room schema v6 (`exportSchema = true`).
