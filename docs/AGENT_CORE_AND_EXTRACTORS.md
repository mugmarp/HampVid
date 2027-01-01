# HampVid — AI Agent Reference: Core Implementations, Extractors & Signing

> **Audience:** AI coding agents and maintainers modifying HampVid's critical paths.
> **Rule:** Every path, constant, method, and invariant below is grounded in the live repository. Never assume behavior—read the target file before editing.
> **Hard Do-Not-Touch List:** `debug.keystore*`, `signingConfigs` & `signingConfig` assignments in `app/build.gradle.kts`, `local.properties` (never create/use), `metadata.json` (`name` / `majorCapabilities`), `/HampSVG.svg`, `/hampsvg.xml`, `firestore.rules`, Room schema v6 (`exportSchema = true`).

---

## 1. Critical Architectural Map

```text
app/src/main/java/com/hamp/vid/
├── HampVidApplication.kt          # Manual DI container (AppContainer pattern), startup init
├── MainActivity.kt                # Single Activity, NavHost, bottom nav/rail, PiP, FloatingMiniPlayer, global snackbars
├── data/
│   ├── YouTubeRepository.kt       # Facade over InnerTubeClient, PlayerExtractor, BrowseExtractor, SearchSuggestionsClient
│   ├── PlaybackPreferences.kt     # Interface + SharedPrefsPlaybackPreferences + InMemoryPlaybackPreferences
│   ├── SponsorBlockClient.kt      # Opt-in https://sponsor.ajay.app skip segments (never caches 429/5xx empties)
│   ├── GitHubReleaseClient.kt     # In-app update checks against api.github.com / github.com
│   ├── SubscriptionBadgeTracker.kt
│   ├── ShortsMetadataStore.kt
│   ├── AppErrorMapper.kt          # Maps HTTP/InnerTube/Auth/Download/Firestore failures -> UserFacingError
│   ├── cache/MediaPlaybackCache.kt
│   ├── captions/CaptionsService.kt # WebVTT parsing + ?pot= safe attachment
│   ├── device/AndroidVideoDecoderProbe.kt
│   ├── network/NetworkMonitor.kt
│   ├── innertube/                 # <<< EXTRACTORS, BOTGUARD, CIPHER (see §3)
│   ├── account/                   # <<< GOOGLE SIGN-IN, OAUTH, YOUTUBE DATA API SYNC (see §4)
│   ├── cloud/                     # <<< FIRESTORE SYNC, RETRY QUEUE, MERGE GATE (see §4)
│   ├── db/                        # Room v6 (HampVidDatabase, HampVidDao, HampVidEntities, LibraryRepository, LocalBackupCodec, OfflineExtrasCodec)
│   └── download/                  # Resumable SQLite-journaled download & mux pipeline (see §2.3)
├── domain/                        # Pure Kotlin logic & models (MediaSelection, DownloadsHubLogic, DownloadComposerLogic, FeedPersonalizer, AudioTrackSupport, ChannelModels, etc.)
├── playback/                      # Global Media3 host, Foreground MediaSessionService, queue manager (see §2.1)
└── ui/
    ├── navigation/HampVidRoutes.kt # @Serializable type-safe routes + SettingsGraph nested graph
    ├── home/, search/, channel/, shorts/, library/, profile/, settings/, player/
    └── components/                # HampVidComponents, VideoOptionsSheet, ErrorComponents, SignOutConfirmDialog
```

**Dependency & Build Baseline:**
- Kotlin/Compose/Material 3 + Navigation Compose `2.8.9` (`@Serializable` type-safe routes).
- `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`, Java 17.
- Media3 ExoPlayer (`exoplayer`, `dash`, `hls`, `datasource-okhttp`, `session`, `ui`).
- Room `2.7.0` with KSP (`room.schemaLocation = "$projectDir/schemas"`, `exportSchema = true`).
- OkHttp (current architecture uses a stateless shared client with no global `CookieJar`), Mozilla Rhino (BotGuard fallback + modern `player.js` evaluation).
- Firebase Auth + Cloud Firestore + `androidx.credentials` + `googleid` + `play-services-auth`.
- **Zero** ad SDKs, **zero** custom `.so` binaries, **zero** `androidx.webkit`, **zero** cleartext HTTP origins (`allowBackup="false"`, minimal permissions in `AndroidManifest.xml`).

---

## 2. Core Functions & Critical Runtime Contracts

### 2.1 Global Playback Host & Split Minimization (`playback/`, `MainActivity.kt`)
- **`HampVidPlaybackHost.kt`**: Singleton owning the ExoPlayer instance, `PlayerRuntimeSnapshot` flow, stall watchdog, lifecycle pause/resume, and global sleep-timer enforcement.
  - **Sleep Timer Invariant:**
    - `PlaybackHostState.sleepTimerExpiredNonce: Int` increments in `PlayerViewModel.setSleepTimerMinutes()` when the countdown hits 0.
    - `HampVidPlaybackHost` initializes `lastHandledSleepTimerNonce = curState.sleepTimerExpiredNonce` in `bindViewModel()` and pauses playback globally whenever `state.sleepTimerExpiredNonce > lastHandledSleepTimerNonce` (`shouldAutoPlay = false; pausedByLifecycle = false; player.pause()`).
    - `PlayerScreen` tracks `seenSleepTimerNonce` (shows `ToastHud` when on `PlayerRoute`), and `MainActivity` tracks `lastSeenGlobalSleepTimerNonce` (shows `globalSnackbarHostState` snackbar when `!isOnPlayerRoute`). **Do NOT re-add `feedbackMessage` in `PlayerViewModel` for sleep timer expiry**, or `PlayerScreen` will double-alert.
  - **Audio-Only Track Guard:** `onRenderedFirstFrame()`, `onVideoSizeChanged()`, and `onTracksChanged()` explicitly check `audioOnlyMode` so switching to audio-only does not overwrite `hasVideoTrack` or break docked-bar routing.
  - **Track-Change Decoder Guard:** `onAvailableVideoTracksChanged` reports **supported** heights from `grp.isTrackSupported(idx)`. **Critical contract** tested by `CaptionsAndPlaybackLogicTest`: decoder-unsupported resolutions MUST be cleared even if listed in the DASH manifest—do not add a manifest-membership override that keeps unplayable resolutions selected.
- **`MainActivity.kt` Split Minimization Routing:**
  - `MiniPlayerRouting.shouldUseDockedAudioBar(audioOnlyMode, isAudioOnlyUri = isLikelyAudioOnlyUri(localUri))` decides between:
    - **Video:** `FloatingMiniPlayer` (in-app) / OS PiP (background).
    - **Audio-only:** Full-width docked `MiniPlayerBar` (in-app only when minimized; stays on watch screen while toggled) / `HampVidPlaybackService` notification (background, **never** auto-enters PiP).
  - `bottomNavVisible` reacts to `bottomNavScrollConnection` (`hideThresholdPx = 56.dp`, `showThresholdPx = 16.dp`).
  - `bottomClearanceDp` measures the actual bottom bar height via `onSizeChanged` and feeds both `FloatingMiniPlayer` and `SnackbarHost`.
- **`PlayerTrackAndRecoveryController.kt`**: Quality selection, manual resolution locks, safe AVC compatibility fallback (`switchToSafeAvcFallback`), network adaptation, and playback failure recovery. Tracks `failedPlaybackClients` from `PlaybackSource.clientName` on `403`/`410`/expiry errors and invokes `onRetryDetails(force, preserveQuality, excludeClients)` (allows immediate failover across up to `MAX_CROSS_CLIENT_RETRIES = 4` untried clients before enforcing the `30_000L` ms cooldown; cleared on `resetSessionState(resetExpiryCooldown = true)`). When a failure drops a manual quality lock, surface a user toast.
- **`PlayerViewModel.kt`**: Coordinates `PlayerQueueController`, `PlayerTrackAndRecoveryController`, `PlayerSocialAndOfflineCoordinator`, and `PlayerSponsorBlockCoordinator`.
  - `toggleAudioOnlyMode()` safely works for both online AND `offlineOnly` downloads: when `cur.offlineOnly == true`, it leaves `audioOverride = null` and flips `audioOnlyMode` without triggering online network requests.
  - `openExternalVideo()` reuses the active ViewModel if the requested `videoId` already matches (zero reload).

### 2.2 Navigation & Nested `SettingsGraph` (`ui/navigation/HampVidRoutes.kt`, `MainActivity.kt`)
- Top-level tabs: `HomeRoute`, `LibraryRoute`, `ProfileRoute`. Secondary routes: `SearchRoute`, `ChannelRoute(channelId, channelName, channelAvatar)`, `PlayerRoute`, `ShortsRoute`.
- Nested graph: `navigation<SettingsGraph>(startDestination = SettingsRoute)` contains `SettingsRoute`, `SettingsAccountRoute`, `SettingsPlaybackRoute`, `SettingsStorageRoute`, `SettingsSubscriptionsRoute`, `SettingsAppearanceRoute`, `SettingsSponsorBlockRoute`, `SettingsAboutRoute`.
- `sharedSettingsViewModel(entry)` scopes `ProfileSettingsViewModel` to `navController.getBackStackEntry<SettingsGraph>()`. Direct navigation from `ProfileScreen` into child routes (`SettingsAppearanceRoute`, `SettingsPlaybackRoute`, `SettingsSponsorBlockRoute`) works in Navigation Compose `2.8.9` and is regression-tested by `SettingsGraphNavigationTest`.
- **Library Swipe Invariant (`LibraryScreen.kt`):** NEVER wrap `HorizontalPager` inside a conditional `if (pullRefreshEnabled) PullToRefreshBox { ... } else { ... }`. Always keep `PullToRefreshBox` *inside* each individual `HorizontalPager` page so swiping across pull-refreshable (`OFFLINE`, YouTube-synced `PLAYLISTS`) and non-refreshable tabs never unmounts `HorizontalPager`.

### 2.3 Offline Download & Mux Pipeline (`data/download/`)
Zero native `.so` libraries—100% Kotlin + Android platform `MediaExtractor`/`MediaMuxer`.
- **`DownloadStore.kt`**: Separate `SQLiteOpenHelper` (`hampvid_download_jobs.db`, **version 2**, WAL enabled, `PRAGMA synchronous=FULL`).
  - `control(epoch)` fence table + `run` lease tokens (`owns(id, run)`) + `claimPublication(id)` prevent stale workers from overwriting newer attempts across process death.
  - Deterministic staging files: `.job-<id>.part`, `.job-<id>.audio.part`, `.job-<id>.processed.part`, final `job-<id>-<name>`.
  - Tracks video & audio `bytes`, `total`, `etag`, `modified` independently.
- **`TransferEngine.kt`**: HTTP Range resumable transfers.
  - `HTTP 401/403/404/410` → throws `SourceRequired(code)` to force **fresh InnerTube re-extraction** (never blindly retries dead signed CDN URLs).
  - `HTTP 408/425/429/500..599` → transient/retryable.
- **`NativeDownloadService.kt`**: `JobService` (`exported="false"`, `BIND_JOB_SERVICE`).
  - **CRITICAL `Origin`/`Referer` & `?pot=` RULE (`NativeDownloadService.kt:747, 773–790`):** `WEB_CLIENT_TAGS` (`WEB`, `MWEB`, `WEB_EMBEDDED_PLAYER`, `WEB_REMIX`, `TVHTML5`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`) gates default `Origin`/`Referer` headers on CDN downloads; sending them on `ANDROID_VR` / `IOS` / `ANDROID` signed CDN URLs causes HTTP `403`. Separately, `?pot=` query attachment runs only on web-like clients (`PlayerExtractor.kt:291–296`, `CipherDecipherer.kt:163–168`, `CaptionsService.kt:304–305`).
- **`PlatformAudioProcessor.kt` / `PlatformVideoAudioMuxer.kt` / `MediaValidation.kt`**: Platform AAC-to-M4A demux, separate video+audio muxing, and integrity checks before publication.
- **`DownloadRepository.kt`**:
  - `launchExportChooser(...)` deliberately **throws** if no activity/handler exists; callers (`exportCompletedDownload` and `LibraryViewModel.exportDownload`) MUST wrap it in `runCatching` and surface the mapped `UserFacingError`.

### 2.4 Room Database (`data/db/`)
- **`HampVidDatabase` (Room v6, `exportSchema = true`)**:
  - Tables: `history`, `likes`, `dislikes`, `saves`, `playlists`, `playlist_items`, `subscriptions`, `video_catalog`, `offline_video_extras`, `pending_sync_mutations`.
  - Keep Room schema v6 frozen unless explicitly asked to write a tested migration with exported schema JSON.
  - **`pending_sync_mutations`** handles both YouTube Data API retries and coalesced Cloud Firestore history write-backs (`CloudHistoryQueueLogic`).

---

## 3. Extractors, InnerTube, Cipher & BotGuard (`data/innertube/`)

### 3.1 File Inventory
| File | Responsibility |
|---|---|
| `InnerTubeConstants.kt` | 8 client configs, `clientCode()`, `generateCpn()` (`SecureRandom` 16-char), `buildHeaders()`, `buildContext()` |
| `InnerTubeClient.kt` | Stateless OkHttp `4.12.0` transport (shared `ConnectionPool`), bootstrap caching (`apiKey`, `visitorData`, `playerId`), skips `learnVisitor` on `LOGIN_REQUIRED`/`AGE_CHECK_REQUIRED`, mid-cascade `WEB_FAMILY` refresh + `onWebSessionInvalidated` hook, `InnerTubeCascadeException` |
| `PlayerExtractor.kt` | Multi-client `/player` extraction cascade, `LiveState` classification, `clientName` tagging on resolved sources, mid-cascade PoToken invalidation on web `LOGIN_REQUIRED`, `PLAYER_JS` diagnostic on unresolved cipher/`n` streams, caption fallback extraction |
| `BrowseExtractor.kt` | `extractBrowse()`, `extractSearch()`, `extractChannelPage()`, `parseBrowseResponse()` (including Shorts `reelItemRenderer` / `shortsLockupViewModel`) |
| `SearchSuggestionsClient.kt` | Debounced autocomplete via `suggestqueries-clients6.youtube.com` |
| `CipherDecipherer.kt` | Public facade, LRU-64 `nSolutionCache` (`nSolutionMutex`), fail-closed `return null` when `playerId`/`player.js` fails for ciphered or `n`-param URLs, `decipherForTest()` hook, `streamingData` → `PlaybackSource` mapping |
| `PlayerScriptRepository.kt` | Fetches & disk-caches YouTube `player.js`, extracts `playerId`, `signatureTimestamp`, and `WAA` API key |
| `PlayerJsParser.kt` | Regex/AST extraction of `sigOps`, `modernSig`, `sigBody`, `modernN`, `nFnBody` |
| `PlayerJsEvaluator.kt` | Fast-path Kotlin execution for `sigOps`; Mozilla Rhino `1.8.1` (`evaluateRhinoModernCall` / `evaluateRhinoTransform`) for modern JS transforms & `n`-parameter challenges |
| `PoTokenProvider.kt` | Interface + `PoTokenBundle(playerPoToken, streamingPoToken)` |
| `HybridPoTokenProvider.kt` | Primary/fallback orchestrator (WebView primary → Rhino secondary) |
| `WebViewBotGuardPoTokenProvider.kt` | Headless Chromium WebView BotGuard minter with strict host allowlist & crash cooldown |
| `AndroidBotGuardPoTokenProvider.kt` | In-process Rhino `1.8.1` BotGuard minter (`WarmBotGuardSession` cached by `visitorData`) |
| `BotGuardProtocol.kt` | Shared HTTP challenge acquisition (`/youtubei/v1/att/get` → fallback `Waa/Create` on `jnn-pa.googleapis.com`) |
| `BotGuardRhinoRuntime.kt` | Minimal DOM/crypto shim for running BotGuard JS inside Rhino on JVM/Android |

### 3.2 InnerTube Client Profiles & Fallback Cascade
Exact `defaultPlayerClientOrder` in `PlayerExtractor.kt:142-151`:
1. **`ANDROID_VR`** (`1.71.26`, code `"28"`, Oculus Quest 3, Android 12L) — non-web, no web PoToken needed.
2. **`VISIONOS`** (`0.1`, code `"101"`, visionOS 1.0, `isWebLike = true`).
3. **`MWEB`** (`2.20260708.05.00`, code `"2"`, iPadOS Safari, `isWebLike = true`, `origin = https://m.youtube.com`).
4. **`TVHTML5`** (`7.20260707.07.00`, code `"7"`, Tizen Smart TV, `isWebLike = true`).
5. **`IOS`** (`21.26.4`, code `"5"`, iPhone16,2, iPhone 18.3.2.22D82) — non-web.
6. **`ANDROID`** (`21.26.364`, code `"3"`, Pixel 9, Android 15) — non-web.
7. **`WEB_SAFARI`** (`clientName = "WEB"`, `2.20260708.00.00`, code `"1"`, macOS Safari, `isWebLike = true`, `diagnosticName = "WEB_SAFARI"`).
8. **`WEB`** (`2.20260708.00.00`, code `"1"`, Windows Chrome 159, `isWebLike = true`).

**Key Extractor Rules:**
- **Video ID Validation:** `extractPlayer` enforces `VIDEO_ID_REGEX.matches(videoId)` via `require(...)`.
- **Client Exclusions & Login Retries:**
  - `selectClientOrder(excludeClients)` filters by both `clientName` and `diagnosticName` (case-insensitive); passing `"WEB"` intentionally excludes both `WEB` and `WEB_SAFARI` (`Batch2PoTokenAndSyncTest`).
  - `selectLoginRetryClientOrder(excludeClients)` prioritizes `isWebLike` clients distinct by `clientName`.
  - `InnerTubeClient.post()` skips `learnVisitor` when `playabilityStatus.status` is `LOGIN_REQUIRED` or `AGE_CHECK_REQUIRED`. `postWithVisitorCascade()` calls `invalidateWebSession(region)` and `onWebSessionInvalidated()` once after the first web-like `LOGIN_REQUIRED` response so `PlayerExtractor` clears PoTokens mid-cascade.
- **Header Discipline (`InnerTubeConstants.buildHeaders`):**
  - Always sends `X-YouTube-Client-Name` (numeric `clientCode`), `X-YouTube-Client-Version`, `X-Goog-Api-Format-Version: 2`, `Accept-Language`.
  - Sends `X-Goog-Visitor-Id` whenever `visitorData` is available.
  - Sends `Origin` and `Referer` **only** when `config.isWebLike == true`.
- **Diagnostics:** Failures across the 8-client chain are aggregated into `InnerTubeCascadeException` (per-client tuples of client, playability/HTTP status, message). Preserve this—never flatten into a generic exception string.
- **Shorts & Channel Extraction (`BrowseExtractor.kt`):**
  - `extractChannelPage` accepts channel IDs (`UC...`) or handles; note callers must not crash on blank `channelId`.
  - `parseBrowseResponse` extracts Shorts (`reelItemRenderer` / `shortsLockupViewModel`) alongside standard videos.
  - `ShortsPlayerViewModel.resolveShort()` copies `details.channelId.takeIf { it.isNotBlank() } ?: item.channelId` so tapping the creator name in Shorts opens the real channel.

### 3.3 `player.js`, Signature Cipher & `n`-Parameter Pipeline
- **`CipherDecipherer.nSolutionCache`**: LRU-64 guarded by `nSolutionMutex`, keyed by `"$playerId:$n"`.
- **Sig resolution order:** fast-path Kotlin `sigOps` → Rhino `modernSig` → Rhino `sigBody` (`sigParam`).
- **`n`-challenge resolution order:** Rhino `modernN` → Rhino `nFnBody` (defaults param to `"a"`).
- **Guardrail:** Reject `n` results that are blank, start with `"enhanced_except_"`, or equal the unmodified input `n`. When `effectivePlayerId` is null or `loadPlayerCache()` fails for any ciphered or `n`-param URL, `CipherDecipherer` returns `null` (fail-closed) so the cascade advances, and `PlayerExtractor` appends a `PLAYER_JS` diagnostic entry if all clients fail.
- **Testing:** `CipherDecipherer.decipherForTest(playerJs, s, n)` runs completely offline against captured `player.js` fixtures.

### 3.4 Hybrid BotGuard PoToken Stack
- **Architecture:** `HybridPoTokenProvider(primary = WebViewBotGuardPoTokenProvider, fallback = AndroidBotGuardPoTokenProvider)`.
  1. Tries headless WebView BotGuard first; if it returns null/empty, falls back to Rhino `1.8.1`.
  2. Cancellation (`CancellationException`) is **always rethrown**, never swallowed.
  3. Combined failure message format: `"webview: <err> | rhino: <err>"`.
- **Challenge Acquisition (`BotGuardProtocol.fetchChallenge`):**
  1. Primary: POST `/youtubei/v1/att/get` (`engagementType = "ENGAGEMENT_TYPE_UNBOUND"`).
  2. Fallback: `https://jnn-pa.googleapis.com/$rpc/google.internal.waa.v1.Waa/Create` using `WAA_REQUEST_KEY` (public first-party client key, not a user secret).
- **WebView Isolation (`WebViewBotGuardPoTokenProvider.kt`):**
  - JS bridge name: `__hampBg`.
  - `shouldInterceptRequest` enforces `isAllowedBotGuardHost` / `isAllowedBotGuardUri` and returns HTTP `403` (`blockedResponse()`) for all unrelated sub-resources.
  - Timeouts: page load `8s`, snapshot `20s`, minter init `8s`, mint `5s`.
  - Cooldowns: `FAILURE_COOLDOWN_MS = 15_000L`, `RENDERER_CRASH_COOLDOWN_MS = 5 * 60_000L`. Always handles `onRenderProcessGone` without crashing the host process.
- **Rhino Fallback (`AndroidBotGuardPoTokenProvider.kt`):**
  - Serializes VM creation via `sessionMutex`; caches `WarmBotGuardSession` keyed by `visitorData`.
  - `FAILURE_COOLDOWN_MS = 15_000L`.
- **Current Implementation Scope:** HampVid does not currently include embedded WebView YouTube login, a `CookieManager` ↔ OkHttp `CookieJar`, `SAPISIDHASH` request signing, `playbackTracking` telemetry write-back, or pre-recorded GmsCore `getPoIntegrityToken` protobuf blobs. If any of those are added later, keep authenticated cookie sessions isolated from the stateless discovery `OkHttpClient` and split `/player` extraction because logged-in player requests reject `serviceIntegrityDimensions.poToken`.

### 3.5 Allowed Network Egress (HTTPS Only)
All hardcoded origins in `app/src/main/java/`:
- `https://www.youtube.com`, `https://m.youtube.com`, `https://i.ytimg.com`, `https://suggestqueries-clients6.youtube.com`
- `https://www.googleapis.com`, `https://jnn-pa.googleapis.com`
- `https://sponsor.ajay.app` (opt-in SponsorBlock)
- `https://api.github.com`, `https://github.com` (opt-in update checks)
- Dynamic signed `googlevideo.com` CDN streams + Google/Firebase Auth & Firestore SDK endpoints.

---

## 4. Signing, Auth, OAuth & Cloud Sync

### 4.1 Two-Axis Authentication Model (`data/account/GoogleAuthManager.kt`)
HampVid separates **identity** from **YouTube OAuth scope**:
1. **Axis 1 — Firebase Auth / Cloud Identity (`firebaseUid` / `isCloudSynced`):**
   - Uses Android Jetpack **`CredentialManager`** (`GetGoogleIdOption` / `GetSignInWithGoogleOption`) → exchanges ID token with Firebase Auth (`GoogleAuthProvider`).
   - Legacy `GoogleSignIn` fallback exists only where Credential Manager cannot serve, and `clearLegacyGoogleSignIn()` runs on sign-out.
   - **NEVER use `signInAnonymously()`.** Anonymous mode is strictly local Room-only (`firebaseUid == null`).
2. **Axis 2 — YouTube Data API v3 OAuth (`hasYouTubeScope`):**
   - Uses Play Services `Identity.getAuthorizationClient(...)` (`AuthorizationRequest`) with scopes:
     - `https://www.googleapis.com/auth/youtube` (`YOUTUBE_SCOPE`)
     - `https://www.googleapis.com/auth/userinfo.profile`
     - `https://www.googleapis.com/auth/userinfo.email`
   - **Token Storage:** `accessToken` is held **in memory only** (`@Volatile`), never written to `SharedPreferences`.
   - Soft TTL & timeouts: `TOKEN_SOFT_TTL_MS = 50 min`, `SILENT_REFRESH_TIMEOUT_MS = 4s`, `STARTUP_REFRESH_TIMEOUT_MS = 5s`, `STARTUP_REFRESH_COOLDOWN_MS = 15s`.
   - Persisted profile metadata in `hampvid_google_account_prefs`: `signed_in`, `email`, `display_name`, `avatar_url`, `last_synced_at`, `last_synced_uid`.

### 4.2 Session Fencing & Cross-Account Isolation
- **`sessionGeneration: AtomicLong`**: Incremented on session changes/sign-out. Background syncs (`YouTubeSyncRepository.syncAll`, `replayPendingMutations`, `pushLocalPlaylistToYouTube`) MUST capture `startGen = authManager.currentSessionGeneration()` and bail out if `startGen != authManager.currentSessionGeneration()`.
- **Mutexes:** `tokenRefreshMutex`, `startupRefreshMutex` (`GoogleAuthManager`), `syncMutex` (`YouTubeSyncRepository`).
- **Cloud Merge Gate (`cloudMergeGateOpenForUid`):**
  - `CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge(...)` compares the newly signed-in UID against `last_synced_uid`.
  - Startup YouTube sync (`MainActivity.kt:320-327`) MUST stay gated behind `mergeGateOpenForUid == activeUid` so signing into a different account never silently merges local history/likes/dislikes/saves into the wrong cloud account.
- **Sign-Out Cleanup:** Clears in-memory token, calls `CredentialManager.clearCredentialState`, clears legacy Google Sign-In, calls `firebaseAuth.signOut()`, and lets the user opt-in to clearing local `likes`, `history`, and `dislikes` (`SignOutConfirmDialog`).

### 4.3 YouTube Data API v3 Sync (`YouTubeAccountApi.kt`, `YouTubeSyncRepository.kt`)
- `replayPendingMutations()` invariants:
  - `subscriptionDuplicate`: fetch the existing `subscriptionId` and reconcile Room locally (do not treat as hard failure).
  - `channelNotFound` / `404` on unsubscribe: stop retrying / treat as already deleted.
  - `403` permission errors vs `429`/`5xx` retryable errors: keep them strictly separated.
  - `quotaExceeded` / `dailyLimitExceeded`: map via `AppErrorMapper` to structured quota `UserFacingError`.

### 4.4 Cloud Firestore & Retry Queue (`data/cloud/`, `firestore.rules`)
- **Named Database:** Uses `R.string.firestore_database_id` (from `app/src/main/res/values/firebase_applet_config.xml`).
- **Security Rules (`firestore.rules`, deny-by-default — DO NOT MODIFY unless explicitly requested):**
  - Owner-only: `request.auth.uid == userId`; `allow list: if false` on `users`.
  - Doc ID regex: `^[a-zA-Z0-9_\-]+$`, length 1–128 (always pass IDs through `FirestoreDocIds.safeDocId`).
  - Strict `affectedKeys().hasOnly(...)` allowlists on updates; `userId`, `videoId`, and `createdAt` immutable; timestamps must satisfy `<= request.time`; `playlists/{playlistId}.videoIds.size() <= 200`.
  - **Rule Trap:** Any `SetOptions.mergeFields` write that might *create* a missing `libraryItems/{videoId}` document must satisfy `allow create` with all required fields or Firestore returns `PERMISSION_DENIED`.
- **Offline History Queue (`CloudHistoryQueueLogic.kt`):**
  - Coalesced mutation key: `"cloud_hist:${uid.trim()}:$videoId"` (`KEY_PREFIX = "cloud_hist:"`).
  - Exponential backoff: `BASE_BACKOFF_MS = 2_000L`, `MAX_BACKOFF_MS = 5 * 60_000L`, `MAX_RETRY_ATTEMPTS = 8`.
  - Note: `FirestoreLibraryRepository.upsertLibraryItemProgress()` uses a transaction when writing directly; offline failures are classified by `isRetryableError()`.

### 4.5 APK Build, Signing & CI/CD (`app/build.gradle.kts`, `.github/workflows/`)
- **`app/build.gradle.kts` Signing Config (DO NOT MODIFY):**
  - `signingConfigs.create("debugConfig")` reads `${rootDir}/debug.keystore` (`android` / `androiddebugkey` / `android`).
  - Both `buildTypes.debug` and `buildTypes.release` reference `signingConfig = signingConfigs.getByName("debugConfig")` locally.
  - `release` enables `isMinifyEnabled = true` and `isShrinkResources = true` with `proguard-rules.pro`.
  - `versionCode` / `versionName` accept `-PversionCode=` and `-PversionName=` overrides (default `1` / `"1.0.0"`).
- **CI (`.github/workflows/android.yml`):**
  - Restores `debug.keystore` from `debug.keystore.base64` (or generates an ephemeral 2048-bit RSA keystore via `keytool` if absent).
  - Decodes `app/google-services.json` from `GOOGLE_SERVICES_JSON_BASE64` secret when omitted from Git.
  - Runs `:app:testDebugUnitTest` + Android Lint.
- **Release (`.github/workflows/release.yml`):**
  - Validates strict semver tags (`vMAJOR.MINOR.PATCH` → `major*10000 + minor*100 + patch`).
  - Fails fast if any of the 5 required secrets are missing: `GOOGLE_SERVICES_JSON_BASE64`, `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
  - Re-signs the R8-minified release APK with `apksigner` using the release keystore.
- **Never commit secrets or instruct users to use `local.properties`.**

---

## 5. Verification Commands & Test Discipline

| Check | Command | Notes |
|---|---|---|
| Compile check | `compile_applet` tool | Fast incremental build check |
| Full JVM + Robolectric suite | `./gradlew :app:testDebugUnitTest` | Offline, deterministic; pin `@Config(sdk = [35])` (matches repo Robolectric setup; API 36 throws `IllegalArgumentException`) |
| Live InnerTube probes | `./gradlew :app:testDebugUnitTest -Dhampvid.liveTests=true` | Network required; gated off by default |
| Firestore rules | `firebase emulators:exec --only firestore "node --test firestore.test.js"` | Verifies owner isolation, immutability, deny-all |

**High-Value Test Suites for Critical Paths:**
- Extractors/PoToken/Captions: `Batch2PoTokenAndSyncTest`, `BrowseExtractorMetadataTest`, `CaptionsAndPlaybackLogicTest`, `PlaybackExtractionPipelineTest`, `PlaybackReliabilityFixesTest`, `YouTubeRepositoryDiscoveryTest`.
- Auth/Sync/Cloud: `Phase3SyncTest`, `YouTubeAccountSyncTest`, `CloudSyncAndUiTest`, `Phase4HistoryQueueAndIsolationTest`, `DislikePersistenceTest`.
- Downloads: `DownloadPhase1FoundationTest`, `DownloadPhase1Test`, `DownloadPhase2ComposerTest`, `DownloadsHubLogicTest`, `TransferAndStoreTest`, `Phase5ControlsAndBackupTest`.
- Playback/UI/Nav: `SettingsGraphNavigationTest`, `AuditFixesQueueTest`, `Batch1AuditFixesTest`, `DeepAuditFixesTest`, `FloatingMiniPlayerMathTest`, `Phase3PlaybackTest`, `PlayerGestureUtilsTest`, `PlayerPipAndBackgroundTest`, `PlayerQueueLogicTest`.
