# HampVid — Audit Log, Architecture Decisions & Roadmap

This document records the completed **Phase 1** implementation and deep audit fixes, the **updated security & sync decision** following the SnapTube 7.70.1 APK review, open questions pending confirmation, and the remaining roadmap (**Phases 2–5**).

> **Status:** Phase 1 complete and audited. Phases 2–5 are documented and awaiting confirmation before implementation.
> **Reference Archive:** Full SnapTube 7.70.1 APK analysis and user-provided notes live in [`SNAPTUBE_7_70_1_ANALYSIS.md`](SNAPTUBE_7_70_1_ANALYSIS.md).

---

## 1. Phase 1 — Completed & Audited

### Implemented Changes
- **Center Swipe Zone (`PlayerGestureUtils.kt`):** Widened middle vertical swipe column from `36%–64%` to **`25%–75%`** (`50%` width) while keeping touch-down zone locking and `20.dp` edge guards.
- **Opposite-Side Fixed-Width HUD (`PlayerGestureOverlays.kt`):** Kept opposite-side vertical gauges (left drag = Brightness → right edge; right drag = Volume → left edge). Locked pill width with tabular numerals (`tnum`), `maxLines = 1`, `softWrap = false`, and monotonic `fontScale` scaling (`maxOf(52.dp, (36f * fontScale + 16f).dp)`) so `"100%"` never clips or causes width jitter.
- **Player Top/Bottom Controls (`PlayerControlsOverlay.kt`):**
  - Removed duplicate bottom-bar PiP button; top-bar PiP shown when `pipSupported && showNativeVideo && !isFullscreen`.
  - Replaced filled orange `PlayCircle` / `PauseCircle` Autoplay control with a compact white track-and-thumb toggle pill.
- **Unified Save & Playlist Sheet (`PlayerFeedSections.kt`, `PlayerSheets.kt`, `PlayerScreen.kt`):**
  - Merged redundant `Save` and `List` buttons into one **`Save`** button (`player_save_button`): tap opens **`Save to…`** sheet with **`Saved (Watch later)`** pinned at the top above a divider; long-press toggles quick bookmark.
- **Library Cleanup (`LibraryScreen.kt`, `LibraryViewModel.kt`):**
  - Removed 1-tap `X` remove button from `Library → Liked` rows in both 1-column and 2-column layouts (prevents accidental unlikes and sync bypass).
  - Coordinated top-bar sync spinner with `PullToRefreshBox` via `userPullPending`.
- **Sign-Out Protection & Progress Logging (`HampVidDao.kt`, `LibraryRepository.kt`, `YouTubeSyncRepository.kt`, `ProfileSettingsViewModel.kt`, `ProfileScreen.kt`, `SettingsAccountScreen.kt`):**
  - Added `clearSyncedLikes: Boolean = false` to `clearRemoteAccountCache()` and `signOut()`.
  - Warned on sign-out when `pendingMutationCount > 0` and added an opt-in checkbox to clear cached liked videos.
  - Captured and logged `upsertLibraryItemProgress` failures in `LibraryRepository.recordHistory()` via `Log.w` (previously silently discarded).

### Phase 1 Deep Audit Fixes Applied
| Finding | Severity | Fix Applied |
|---|---|---|
| `showPlaylistSheet` could not scroll & lacked bottom system inset | High | Added `.navigationBarsPadding()` and wrapped playlists in `Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())` while keeping the header and pinned `Saved (Watch later)` row anchored (`PlayerSheets.kt`). |
| `userPullPending` could stay stuck `true` on early exit before refresh started | Medium | Tracked `sawBackendRefreshing` with a 600ms timeout guard so the flag resets immediately after a real refresh ends and auto-clears if a pull exits early (`LibraryScreen.kt`). |
| Fixed `52.dp` HUD pill risked clipping `"100%"` at large font scales | Medium | Computed fixed width dynamically from `fontScale` (`maxOf(52.dp, (36f * fontScale + 16f).dp)`) (`PlayerGestureOverlays.kt`). |
| Autoplay pill used `clickable(role = Role.Switch)` instead of `toggleable` | Medium | Switched to `Modifier.toggleable(value = autoplayOn, role = Role.Switch, ...)` with container `contentDescription` / `stateDescription` (`PlayerControlsOverlay.kt`). |
| Sign-out checkbox copy didn't clarify it clears local-only likes too | Medium | Updated label in `ProfileScreen.kt` and `SettingsAccountScreen.kt` to `"Also remove all cached liked videos (N) from this device"`. |
| Dead `LibraryViewModel.removeLike(videoId)` bypassing YouTube sync | Low | Deleted unused method (`LibraryViewModel.kt`). |
| Hardcoded `66.dp` bottom clearance could overlap scaled nav bar | Low | Measured actual `HampVidBottomBarSurface` height via `onSizeChanged` for `FloatingMiniPlayer` and `SnackbarHost` clearance (`MainActivity.kt`). |
| Missing test for `clearSyncedLikes` behavior | Low | Added assertions in `Phase3SyncTest.kt` verifying `clearRemoteAccountCache(clearSyncedLikes = false)` retains likes and `true` clears them. |

### Verification Summary
- `compile_applet`: **Build succeeded** after Phase 1 audit fixes.
- `PlayerGestureUtilsTest` (center `25%–75%` swipe zone): **Passed**.
- `Phase3SyncTest` (including `clearRemoteAccountCache(clearSyncedLikes)` assertions): **Passed** (`BUILD SUCCESSFUL`).
- Full `:app:testDebugUnitTest`: **Passed** before final audit polish.

---

## 2. Open Items Pending Confirmation

Before starting Phase 2, confirm these remaining decisions:
1. **Phase 4 sync implementation:** Confirm replacing the earlier cookie-sync draft with **official Google OAuth + Firebase/Firestore Cloud Backup** featuring a **coalesced offline retry queue** for watch history and resume progress.
2. **Account-switch cleanup on sign-out:** `history` and `disliked_videos` are currently retained on sign-out (only `liked_videos` has an opt-in clear checkbox, and because `liked_videos` has no `source` column in Room v6, that checkbox clears *all* cached likes). Decide whether sign-out should also clear or offer checkboxes for `history` and `disliked_videos` so switching accounts cannot merge Account A's data into Account B's Cloud Backup.
3. **Top-bar edge cases:** Confirm whether to keep:
   - Autoplay hidden on narrow portrait screens when a queue pill is shown (still available in the Queue sheet).
   - Manual PiP button hidden in fullscreen (`!state.isFullscreen`, relying on Android 12+ auto-PiP).

---

## 3. Sync Architecture & Security Decision (Updated Phase 4)

### Decision: Drop Cookie Impersonation & Integrity-Bypass Approaches
Following review of the **SnapTube 7.70.1 APK analysis**, HampVid **supersedes** the earlier Option B cookie-sync draft and will **not** implement SnapTube's anti-bot, integrity-bypass, or embedded Google login stack.

#### Explicitly Excluded Patterns
- **No GmsCore integrity / PoToken replay:** Never bundle or replay captured `getpo_precoded` protobuf blobs to `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken`, forge `ServiceIntegrityDimensions` / package signatures, or embed hardcoded AES-GCM keys.
- **No client-attestation spoofing matrices:** Do not spoof official client/User-Agent attestation stacks to evade YouTube bot/integrity checks.
- **No embedded Google login WebViews or JS injection:** Do not load `accounts.google.com` sign-in flows inside an embedded WebView, inject email-autofill/DOM scripts (SafeBox pattern), or inject webpack interception bundles (`loader.js`).
- **No cookie extraction / `SAPISIDHASH` client impersonation:** Do not extract Google session cookies (`LOGIN_INFO`, `SAPISID`, etc.) or sign unofficial `youtubei` requests with `SAPISIDHASH` to impersonate a first-party web client.
- **No SnapTube security/privacy regressions:** Keep strict HTTPS (no global cleartext traffic), no exported unpermissioned UDID/referrer `ContentProvider`s, no unnecessary dangerous permissions (`REQUEST_INSTALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, etc.), no third-party ad/tracking SDKs, and no weak SHA-1/RSA-1024 signing.

#### Note on Redacted API Keys in the SnapTube Analysis
- The API keys removed from the pasted analysis report—the `key=` parameter on `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken` and the YouTube web-client keys—are **generic, public first-party client keys** (identifying Google's own apps/projects, not private user secrets or OAuth tokens).
- Redacting keys when sharing logs/reports remains good hygiene, though those specific keys do not expose any user's Google account.

### Retained Compliant Architecture
- **Primary Auth:** Official Google Sign-In via Android `CredentialManager` (`GoogleAuthManager`).
- **YouTube Sync:** Official scoped **YouTube Data API v3** OAuth for subscriptions, playlists, and likes (note: Google deprecated and removed watch-history read/write endpoints from YouTube Data API v3).
- **Watch History & Resume Sync:** **HampVid Cloud Backup (Firebase Auth + Cloud Firestore)** via `FirestoreLibraryRepository`, backed by a **local Room database (schema v6)** as the offline source of truth.
- **Honest UI Labeling:** Clearly label **HampVid / Cloud Watch History** separately from YouTube-synced playlists/likes/subscriptions so users always know what syncs to their Google account vs. HampVid Cloud Backup.

---

## 4. Confirmed Product & UX Decisions

- **Brightness / Volume HUD:** Opposite-side vertical gauges (drag left → gauge on right; drag right → gauge on left), fixed font-scale-aware width, `tnum`.
- **Center Swipe Column:** `25%–75%` width (`50%`) with touch-down zone locking and `20.dp` edge guards.
- **Dual Miniplayer (Visha Player Pattern):**
  - **Video mode:** Minimizing in-app opens `FloatingMiniPlayer` (draggable/resizable corner window); leaving the app triggers native OS **Picture-in-Picture (PiP)**.
  - **Audio-only mode:** Toggling Audio stays on the watch screen (does **not** immediately collapse). Only minimize/exit actions (`⌄`, swipe down, back/away) dock the full-width **`MiniPlayerBar`** above the bottom tabs. Leaving the app continues background audio with the media notification (no OS PiP window).
- **Playback Speed Sheet:** Continuous slider (`0.25×`–`3.0×`) + `−`/`+` step buttons + **1 sleek row of 5 chips** (`0.25`, `1.0 Normal`, `1.25`, `1.5`, `2.0`).
- **Save Action:** Single unified `Save` button opening `Save to…` picker with `Saved (Watch later)` pinned at the top (long-press toggles quick bookmark).
- **Liked Videos:** No 1-tap `X` button on `Library → Liked` rows.
- **Options Menu (`⋯`):** **No casting** (`Play on different device`) and **no dead-end** `Not interested` / `Report` items.
- **Sign-Out Dialog:** Warn when `pendingMutationCount > 0` and include opt-in checkbox to clear cached liked videos.
- **YouTube Shorts:** Deferred to **Phase 5** so core fixes, player sheets, library redesign, and reliable sync land cleanly first.

---

## 5. Phased Execution Roadmap

### Phase 1 — Core Fixes, Player Polish & Gestures *(Done & Audited)*
- Center `25%–75%` swipe zone, fixed font-scale-aware opposite-side HUD, cleaned player controls (`toggleable` Autoplay switch, no duplicate bottom PiP), unified `Save to…` scrollable sheet, removed Liked-tab `X` button, coordinated pull-to-refresh indicator, dynamic bottom-bar clearance, sign-out warnings + `clearSyncedLikes` checkbox, and dead `removeLike()` removal.

### Phase 2 — Visha-Style Audio Docked Bar, Fullscreen `"More videos"` & Player Sheets
- Split minimization routing by `audioOnlyMode` + route state:
  - Video → `FloatingMiniPlayer` (in-app) / OS PiP (out-of-app).
  - Audio-only → revived & polished docked `MiniPlayerBar` (only after minimize/exit; optional Prev/Next when queued) / media notification (out-of-app).
- Compact **Current Chapter card** (`N / Total · Timestamp · Title`, progress bar, Prev/Next, tap → existing vertical `Chapters` sheet).
- Redesigned **Playback Speed sheet** (`0.25×–3.0×` slider + `−`/`+` + 5 chips: `0.25, 1.0, 1.25, 1.5, 2.0`).
- Fullscreen **`"More videos"` horizontal carousel** (bottom-right pill + center swipe-up in fullscreen; swipe-down dismisses carousel before exiting fullscreen).
- Consistent **`⋯` video options menu** (working `Play next` / `Play last` queue actions, `Save to Watch later`, `Save to playlist`, `Share`; no casting).
- **Loading skeleton shimmer** and one-time **4-step gesture tutorial overlay** (with Settings replay entry).

### Phase 3 — Comments Bottom Sheet & Library Redesign
- Replace endless inline comments with a compact preview card opening a **Comments bottom sheet** (`Top` / `Newest` sort + threaded replies with expanders).
- Distinct **Library** layouts for **Signed-In** (horizontal `History >` strip, `Recents` / `Playlists` chips, stacked 16:9 playlist covers with corner type badges) vs **Local / Offline** (filter chips, date-grouped downloads with duration + size).
- Upgraded **History screen** (search bar, filter chips, date headers such as `Today` / `Yesterday`, progress bar, `⋯` menu).
- Keep user's existing playlist names intact (including `"Islamphobia"`).

### Phase 4 — Resilient Official OAuth & Firestore Watch-History Sync
- Upgrade `LibraryRepository.recordHistory()` from `Log.w`-only writes to a **coalesced offline retry queue** with backoff and clear sync status indicators.
- Resolve sign-out / account-switch isolation for `history` and `disliked_videos`.
- Verify zero data loss across offline → online transitions and account switches using official Google OAuth + Firebase Auth / Firestore Cloud Backup.

### Phase 5 — YouTube Shorts *(Dedicated Milestone)*
- Parse Shorts items (`reelItemRenderer` / `shortsLockupViewModel`) in browse feeds.
- Add 2-column Shorts cards on Home, dedicated vertical swipe Shorts player (right-side action rail + creator/Subscribe bar), Shorts badges in History, and `Saved Shorts` cover styling.

---

## 6. Protected Files & Scope Guardrails

Do **not** modify these unless explicitly requested:
- `debug.keystore*` and `signingConfigs` in `app/build.gradle.kts`
- `local.properties`
- `metadata.json` (`name` and `majorCapabilities`)
- `/HampSVG.svg` and `/hampsvg.xml`
- `firestore.rules`
- Room database schema (`version = 6`, `exportSchema = true`) — no unexpected schema migrations
- User's real YouTube playlist `"Islamphobia"`
