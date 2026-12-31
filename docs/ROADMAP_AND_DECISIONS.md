# HampVid Roadmap & Decisions

Reference docs: [`AGENT_CORE_AND_EXTRACTORS.md`](AGENT_CORE_AND_EXTRACTORS.md) · [`SNAPTUBE_7_70_1_ANALYSIS.md`](SNAPTUBE_7_70_1_ANALYSIS.md).

## Completed & Verified

### Phases 1–5 (Core Product & Parity)
- **Phase 1 — Player Controls, Gestures & Sync Safety:** Widened center vertical swipe zone (`25/75`), fixed-width `tnum` brightness/volume HUDs, merged `Save`/`List` into `player_save_button` (`Save to…` sheet), removed duplicate PiP icon and Liked-tab `X` button, added `clearSyncedLikes` + `pendingMutationCount` warning on sign-out, and dynamic bottom-bar height measurement (`onSizeChanged`) for `FloatingMiniPlayer` and `SnackbarHost`.
- **Phase 2 — Split Minimization & Player UX:** `MiniPlayerRouting.shouldUseDockedAudioBar` routes video to `FloatingMiniPlayer` / OS PiP and audio-only to docked `MiniPlayerBar` / notification (no PiP). Added Current Chapter card, streamlined Speed sheet, fullscreen `"More videos"` carousel, watch-screen loading skeleton, and gesture guide.
- **Phase 3 — Comments & Library:** Preview card → threaded `ModalBottomSheet` (`Top`/`Newest` sorting), Library History search/filter chips/date grouping, distinct Signed-In vs Local states, and swipeable `HorizontalPager` tabs.
- **Phase 4 — History Write-Back Queue & Account Isolation:** `CloudHistoryQueueLogic` with coalesced `"cloud_hist:$uid:$videoId"` keys and exponential backoff (`pending_sync_mutations`), `last_synced_uid` merge gate (`cloudMergeGateOpenForUid`), and opt-in sign-out checkboxes for `likes`, `history`, and `dislikes`.
- **Phase 5 — YouTube Shorts:** Shorts parsing in `BrowseExtractor.kt` (`reelItemRenderer` / `shortsLockupViewModel`), 2-column Shorts cards on Home, and vertical pager `ShortsPlayerScreen`.
- **Additional Features Shipped:** Channel pages (`ChannelScreen` / `ChannelViewModel`), `FeedMode` personalization (`For you` / `Balanced` / `Explore`), SponsorBlock skip segments (`SponsorBlockClient`), Theme modes (`Dark` / `Light` / `System`), and in-app GitHub release update checks (`GitHubReleaseClient`).

### Audit & Polish Passes
- **Pass 1 (Correctness):** Global `sleepTimerExpiredNonce` enforcement in `HampVidPlaybackHost` across player/mini-player/audio bar/background; active preset highlight in `PlayerSettingsSheet`; pull-down fullscreen unlocked regardless of `autoFullscreenEnabled`; `ShortsPlayerViewModel.resolveShort()` preserves real `channelId`; removed dead `manualTier` branch and surfaced toast when playback failure drops a manual quality lock; `ChannelViewModel` / `ChannelScreen` error snackbar, nav-bar clearance, and video option/download callbacks.
- **Pass 2 (Profile Redesign & Bottom Nav Corners):** Redesigned `ProfileScreen` (`HampBrandMark`, status badge, 2×2 library grid with live download size, de-shouted `Account & Backup` card above the fold, horizontal `Subscriptions` avatar strip opening channels, grouped `Library & Quick Settings` rows), channel navigation in `SettingsSubscriptionsScreen`, and rounded-top `HampVidBottomBarSurface` (`14.dp`).
- **Pass 3 (Stability, Safety & Tests):**
  - Moved `PullToRefreshBox` inside `HorizontalPager` pages (`LibraryScreen`) so tab swiping never unmounts the pager.
  - Added global snackbar feedback in `MainActivity` when the sleep timer expires outside `PlayerRoute`.
  - Switched `HampVidBottomBarSurface` hairline border from `quadraticTo` to circular `arcTo`; removed unused `cornerRadius` param from `HampVidTopBarSurface`.
  - Gated `VideoInfoBlock` pull-down fullscreen on scroll-at-top (portrait & landscape), enabled `"Play as audio"` for downloaded non-audio-only videos, and wrapped Share `startActivity` in `runCatching`.
  - Added cycle icon + snackbar feedback on Profile's `Feed mode` row and removed empty-sheet click on the empty Subscriptions card.
  - Added `SettingsGraphNavigationTest` verifying direct `ProfileRoute` → nested `SettingsGraph` child navigation resolves `getBackStackEntry<SettingsGraph>()` and pops cleanly.

## Open Optional Improvements
- **Bottom bar translucent corner peek (`MainActivity.kt`):** Currently `Scaffold`'s `innerPadding` pushes content above the bottom bar, so its `14.dp` outer rounded corners show solid background rather than scrolling feed content behind them.
- **Home `"Top"` pill vs. `FloatingMiniPlayer` (`HomeScreen.kt`):** When tucked bottom-right, `FloatingMiniPlayer` can overlap the `"Top"` pill anchored at `Alignment.BottomEnd`.
- **Player channel avatar (`PlayerScreen.kt`, `PlayerFeedSections.kt`):** `VideoInfoBlock` renders initials only, and `PlayerScreen` still passes `""` for `channelAvatar` to `onOpenChannel`.
- **Pull-down fullscreen affordance (`PlayerFeedSections.kt`):** Add a subtle visual hint when dragging down on the title is available.

## Do Not Touch
- `debug.keystore*`, `signingConfigs` / `signingConfig` assignments in `app/build.gradle.kts`, `local.properties`, `metadata.json` (`name` / `majorCapabilities`), `/HampSVG.svg`, `/hampsvg.xml`, `firestore.rules`, Room schema v6 (`exportSchema = true`), `"Islamphobia"` playlist.
