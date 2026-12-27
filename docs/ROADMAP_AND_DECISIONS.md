# HampVid Roadmap & Open Work

Reference archive: [`SNAPTUBE_7_70_1_ANALYSIS.md`](SNAPTUBE_7_70_1_ANALYSIS.md).

## Phase 1 — Done & Audited
- `PlayerGestureUtils.kt`: center vertical swipe zone widened `36/64` → `25/75`.
- `PlayerGestureOverlays.kt`: opposite-side HUD preserved; fixed `tnum` width `maxOf(52.dp, (36f * fontScale + 16f).dp)`.
- `PlayerControlsOverlay.kt`: removed duplicate bottom PiP; Autoplay pill switched to `Modifier.toggleable(role = Role.Switch)` with `contentDescription` / `stateDescription`.
- `PlayerFeedSections.kt` / `PlayerSheets.kt` / `PlayerScreen.kt`: merged `Save` + `List` into `player_save_button` opening scrollable `Save to…` sheet (`navigationBarsPadding()`, pinned `Saved (Watch later)` row, long-press quick toggle).
- `LibraryScreen.kt` / `LibraryViewModel.kt`: removed Liked-tab `X` button; deleted dead `removeLike()`; added `sawBackendRefreshing` + 600ms guard on `userPullPending`.
- `MainActivity.kt`: dynamic bottom bar height via `onSizeChanged` for `FloatingMiniPlayer` and `SnackbarHost`.
- `HampVidDao.kt` / `LibraryRepository.kt` / `YouTubeSyncRepository.kt` / `ProfileScreen.kt` / `SettingsAccountScreen.kt`: `clearSyncedLikes` option on sign-out + `pendingMutationCount > 0` warning + clarified `"all cached liked videos"` copy + `Log.w` on `upsertLibraryItemProgress` failure.
- Verified: `compile_applet`, `PlayerGestureUtilsTest`, `Phase3SyncTest` (`clearSyncedLikes` false/true).

## Verified Remaining Code Gaps
- `MainActivity.kt:659`: `showFloatingMiniPlayer` ignores `audioOnlyMode`; `MiniPlayerBar.kt` (199 lines) is unused and lacks optional `onPrevious`/`onNext`.
- `MainActivity.kt:527`: guard PiP entry when `audioOnlyMode == true`.
- `PlayerScreen.kt:906–923`: `onVerticalSwipeUp` is a no-op in fullscreen; `onVerticalSwipeDown` exits fullscreen immediately without checking open overlays.
- `CloudSyncViewModel.kt:123–147`: `init` pushes all local `history`, `likes`, `dislikes`, and `saves` into the newly signed-in UID. `HampVidEntities.kt` (Room v6) has no `ownerUid` or `source` on those tables.
- `FirestoreLibraryRepository.kt:189–243`: `upsertLibraryItemProgress` uses `db.runTransaction` (fails immediately offline); `pending_sync_mutations` has no `CLOUD_HISTORY_PROGRESS` entry type.
- `PlayerControlsOverlay.kt`: Autoplay hidden on narrow portrait with queue pill; manual PiP hidden when `isFullscreen`.

## Phase 2 — Player & Minimization
- **Split minimization (`MainActivity.kt`, `MiniPlayerBar.kt`):**
  - Video → `FloatingMiniPlayer` (in-app) / OS PiP (background).
  - Audio-only → stays on watch screen when toggled; docks `MiniPlayerBar` only on minimize/exit; background uses `HampVidPlaybackService` notification (no PiP).
  - Add optional `onSkipPrevious` / `onSkipNext` queue controls to `MiniPlayerBar`.
- **Current Chapter card (`PlayerFeedSections.kt`):** replace horizontal chapter chip `LazyRow` with single card (`N / Total · time · title`, progress bar, Prev/Next, tap → `showChaptersSheet`).
- **Speed sheet (`PlayerSheets.kt`):** keep slider `0.25×–3.0×` + `−`/`+`; replace 4×3 grid with 1 row of 5 chips (`0.25`, `1.0`, `1.25`, `1.5`, `2.0`).
- **Fullscreen `"More videos"` (`PlayerScreen.kt`, `PlayerControlsOverlay.kt`):** bottom-right pill + center swipe-up opens horizontal related carousel; swipe-down dismisses carousel before exiting fullscreen.
- **`⋯` video menu:** `Play next`, `Play last`, `Save to Watch later`, `Save to playlist`, `Share` (no casting, no dead-end items).
- **Polish:** watch-screen loading skeleton + DataStore one-time 4-step gesture guide (replay in Settings → Playback).

## Phase 3 — Comments & Library
- **Comments:** compact preview card → `ModalBottomSheet` (`Top`/`Newest` sort + threaded replies & expanders).
- **Library:** Signed-In (`History >` strip, `Recents`/`Playlists`, stacked 16:9 covers + corner badges; keep `"Islamphobia"` intact) vs Local/Offline (filter chips, date-grouped size/duration).
- **History:** search bar, filter chips, date headers, progress bar, `⋯` menu.

## Phase 4 — History Write-Back Queue & Account Isolation
- Reuse `pending_sync_mutations` (Room v6) with coalesced key `"cloud_hist:$videoId"` (`TYPE_CLOUD_HISTORY_PROGRESS`) + `SetOptions.mergeFields` write + exponential backoff flush on reconnect/foreground.
- Track `lastSyncedUid` in `GoogleAuthManager`: prompt before merging local `history`/`likes`/`dislikes`/`saves` when signing into a different UID.
- Opt-in clear checkboxes on sign-out for `history` / `disliked_videos` alongside `likes`.

## Phase 5 — YouTube Shorts
- Parse `reelItemRenderer` / `shortsLockupViewModel` in `BrowseExtractor.kt`.
- 2-column Shorts cards on Home, vertical pager Shorts player, History Shorts badge, `Saved Shorts` cover.

## Do Not Touch
- `debug.keystore*`, `signingConfigs`, `local.properties`, `metadata.json` (`name`/`majorCapabilities`), `/HampSVG.svg`, `/hampsvg.xml`, `firestore.rules`, Room schema v6 (`exportSchema = true`), `"Islamphobia"` playlist.
