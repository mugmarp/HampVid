# Cookie-Backed YouTube Sync-Back — Technical Architecture Specification

> **Purpose:** Reference specification mapping a cookie-authenticated YouTube session and playback telemetry (`playbackTracking`) sync-back architecture onto HampVid's live codebase.
> **Grounding rule:** Every HampVid file path, line number, class, method, and dependency below is verified against the current repository. Every SnapTube fact comes strictly from `docs/SNAPTUBE_7_70_1_ANALYSIS.md` Part A. Anything not verified from live captures or SnapTube smali is explicitly marked **[TO CONFIRM]** in §8 rather than assumed.

---

## 1. Current Baseline (Verified in HampVid)

| Layer | Current File(s) | Exact Verified State |
|---|---|---|
| Transport | `data/innertube/InnerTubeClient.kt:65–89` | Stateless `OkHttpClient` (`4.12.0`), shared `ConnectionPool(10, 5m)`, `streamingHttpClient` derivative (`readTimeout=20s`, `callTimeout=0ms`). **No `CookieJar`.** |
| DI wiring | `HampVidApplication.kt:76–125` | Single `innerTubeClient` shared by `YouTubeRepository`, `WebViewBotGuardPoTokenProvider`, `AndroidBotGuardPoTokenProvider`, and `YouTubeAccountApi`. |
| Player model | `domain/MediaModels.kt:223–243` | `LiveVideoDetails` has **no** `playbackTracking` or `cpn` fields. |
| Player extractor | `data/innertube/PlayerExtractor.kt:142–151, 172–579` | 8-client unauthenticated cascade (`ANDROID_VR`, `VISIONOS`, `MWEB`, `TVHTML5`, `IOS`, `ANDROID`, `WEB_SAFARI`, `WEB`); generates a 16-char `cpn` per call (`:196`) and discards it after the HTTP request. **0 references** to `playbackTracking`, `videostatsPlaybackUrl`, or `videostatsWatchtimeUrl`. |
| Auth model | `data/account/GoogleAuthManager.kt:61–116` | Two-axis auth: Axis 1 Firebase Auth UID (`CredentialManager 1.5.0`) + Axis 2 in-memory YouTube Data API v3 OAuth `accessToken` (`TOKEN_SOFT_TTL_MS`). Fenced by `sessionGeneration: AtomicLong` (`:104`). **No web cookie session axis.** |
| Playback host | `playback/HampVidPlaybackHost.kt` | Singleton owning shared `ExoPlayer` (`media3 1.5.1`). Progress loop runs every `250L` ms (`:645`) and calls `boundViewModel?.recordProgress(pos, dur)` (`:632`). `flushProgress` is called at `:202`, `:284`, `:1027`, `:1068`. |
| Shorts player | `ui/shorts/ShortsPlayerScreen.kt` + `ShortsPlayerViewModel.kt:327–329` | Uses its own `ExoPlayer` instance **separate** from `HampVidPlaybackHost`. Records history locally once per video ID after resolution succeeds. |
| Dependencies | `gradle/libs.versions.toml` | `okhttp = "4.12.0"`, `media3 = "1.5.1"`, `room = "2.7.0"`, `rhino = "1.8.1"`, `credentials = "1.5.0"`, `firebaseBom = "34.12.0"`. **No** `androidx.webkit`, **no** `androidx.security:security-crypto`. |
| Manifest | `app/src/main/AndroidManifest.xml` | 8 minimal permissions, `allowBackup="false"`, HTTPS-only (no `usesCleartextTraffic`). |

### What SnapTube 7.70.1 Verifiably Does (From `SNAPTUBE_7_70_1_ANALYSIS.md` Part A & Verified JADX Pass)
- `YTWebViewSignInPluginImpl` loads `https://m.youtube.com/signin`, `/logout`, or `https://accounts.google.com/AccountChooser?...service=youtube&continue=http://m.youtube.com/signin...` in a WebView.
- `YTLoginUtils`: `YT_COOKIE_KEYS = {"YTC", "GPS", "VISITOR_INFO1_LIVE", "PREF", "LOGIN_INFO"}`, `YT_LOGIN_INFO_MIN_LENGTH = 10`, calls `CookieManager.flush()`.
- `YouTubeCookieJar`: `YOUTUBE_BASE_URL = "https://youtube.com"`; bridges Android `CookieManager.getCookie`/`setCookie`; `loadForRequest` / `saveFromResponse` route only YouTube hosts (`isYoutubeHost` filter); strips `PREF` param `{"app=m"}` by default (configurable via `pref.switches` `key.remove_youtube_pref_param[_list]`). Persistence is plain `SharedPreferences`/MMKV-backed `CookieManager` (not encrypted in the inspected code).
- `SessionStore.isYoutubeLogin()` checks `"LOGIN_INFO"`; `Parser.isCookieValid` checks both `LOGIN_INFO` and `getSapisid`.
- `YouTubeRequester.addAuthorization` (`YouTubeRequester.java:103–114`) sets `origin: https://www.youtube.com` and `authorization: "SAPISIDHASH " + time + "_" + HashUtil.hash(getSapisid(), time)` with **`time = new Date().getTime()` (ms)**; `HashUtil.java:19` computes lowercase UTF-8 hex **`SHA1(ts + " " + sapisid + " https://www.youtube.com")`** (space delimiter).
- `Parser.generateSapisidHeader` (`Parser.java:1040–1064`) uses the same space delimiter, origin `https://<clientConfig.getHost()>`, and **`ts = currentTimeMillis() / 1000` (seconds)**; returns `null` without cookie.
- `Parser.getSapisid` (`Parser.java:1137–1143`) prefers `__Secure-3PAPISID`, falling back to `SAPISID`; `YouTubeRequester.getSapisid` (`:168`) reads only `"SAPISID"`. Neither handles `__Secure-1PAPISID`, `SAPISID1PHASH`, or `SAPISID3PHASH`.
- **Playback telemetry confirmed:** `BaseYoutubeDataAdapter.java:2500` `trackPlayback()` reads `playbackTracking.videostatsPlaybackUrl`; `:2528` `trackWatchTime()` reads `videostatsWatchtimeUrl` (throws `IOException` if missing). Called from `YoutubePlaybackTracker$doPlaybackTrack$1:56` and `$doWatchTimeTrack$1:60` with `st`/`et`; `"final"` handling lives in `o/C8747z42.java:479`.
- `Parser.addPlayerPoToken` (`:288–381`) explicitly rejects player PoToken when logged in (`z=true`): `ExtractException(24, "login not support player pot")`.

---

## 2. Transport Isolation & OkHttp Client Topology

**Do not attach a `CookieJar` to `innerTubeClient.httpClient`.** In `HampVidApplication.kt:76–93`, `innerTubeClient.httpClient` is shared with:
- Unauthenticated InnerTube discovery (`BrowseExtractor`, `PlayerExtractor`),
- `streamingHttpClient` (GoogleVideo CDN streams — attaching Google session cookies to arbitrary CDN hosts leaks session material and interferes with caching),
- `YouTubeAccountApi` (OAuth2 Bearer requests — mixing cookies with Bearer auth causes ambiguous identity errors),
- `WebViewBotGuardPoTokenProvider` & `AndroidBotGuardPoTokenProvider` (challenge fetches).

Instead, define **three distinct OkHttp clients** derived from the same `ConnectionPool` or a separate dispatcher:

| Client Instance | Purpose | `CookieJar` | `Authorization` Header | Hosts Allowed |
|---|---|---|---|---|
| `innerTubeClient.httpClient` (existing) | Discovery, anonymous `/player`, BotGuard, Data API v3 | None | None (or explicit OAuth Bearer in `YouTubeAccountApi`) | Existing HTTPS allowlist |
| `innerTubeClient.streamingHttpClient` (existing) | ExoPlayer media + downloads | None | None | Signed `googlevideo.com` CDN |
| `webSessionHttpClient` (new) | Authenticated `/player` metadata/tracking fetch + `videostats*` pings | Dedicated `YouTubeWebCookieJar` | `SAPISIDHASH` interceptor scoped **only** to `youtube.com` origins | `www.youtube.com`, `m.youtube.com`, `s.youtube.com`, `youtubei.googleapis.com` **[TO CONFIRM host list]** |

### Redirect & Non-200 Cookie Rotation Rule
- Google rotates session cookies (`SIDCC`, `__Secure-1PSIDTS`, `__Secure-3PSIDTS`) via `Set-Cookie` headers on both `200` and non-`200`/redirect responses.
- Because OkHttp calls `CookieJar.saveFromResponse(url, cookies)` on **every HTTP response including 3xx redirects** (when using an OkHttp network interceptor or native `CookieJar`), implement persistence inside `CookieJar.saveFromResponse` rather than manually reading `response.headers("Set-Cookie")` after `execute()`.
- Serialize writes atomically on a single IO dispatcher/mutex so concurrent `videostats` flushes and `/player` calls do not overwrite newer rotated cookies with stale snapshots.

---

## 3. Encrypted Cookie Storage & Session State Machine

### 3.1 Storage Format
`androidx.security:security-crypto` (`EncryptedSharedPreferences`) is deprecated and absent from `gradle/libs.versions.toml`. Use Android Keystore directly:
- Key alias: e.g. `hampvid_yt_web_cookie_key`, `AES/GCM/NoPadding`, 256-bit key in `AndroidKeyStore`.
- Persist encrypted JSON payload (IV + ciphertext + tag) in a dedicated `MODE_PRIVATE` file (not `hampvid_google_account_prefs`), excluded from backup (`allowBackup="false"` is already set in `AndroidManifest.xml`).
- Keep decrypted cookies in memory (`ConcurrentHashMap<CookieKey, StoredCookie>`) with a monotonic `cookieGeneration: AtomicLong`.

### 3.2 Third Auth Axis (Independent from `GoogleAuthManager`)
`GoogleAuthManager.kt:61–77` currently models:
1. `firebaseUid` (Firebase Auth / Firestore cloud sync)
2. `hasYouTubeScope` (YouTube Data API v3 OAuth2 Bearer token)

A cookie session is a **third independent axis**:
```kotlin
data class YouTubeWebSessionState(
    val isConnected: Boolean = false,       // LOGIN_INFO present & length > 10
    val hasSapisid: Boolean = false,        // SAPISID or __Secure-3PAPISID present
    val pageId: String? = null,             // Brand Account X-Goog-PageId [TO CONFIRM]
    val sessionGeneration: Long = 0L,       // Incremented on connect / disconnect / auth invalidation
    val lastVerifiedAtMs: Long? = null,
    val lastInvalidationReason: String? = null
)
```
- **Conflict/fencing rule:** Every in-flight authenticated `/player` call and `videostats*` ping must capture `startGen = webSession.sessionGeneration` and drop silently (and never write back rotated `Set-Cookie` headers) if `startGen != webSession.sessionGeneration` when the response arrives. This prevents a stale response from re-populating cookies after the user disconnects.
- **Disconnect / sign-out cleanup:** Clear `CookieManager.getInstance().removeAllCookies(...)` + `flush()`, clear in-memory map, delete encrypted cookie blob, increment `sessionGeneration`, and cancel pending telemetry flush jobs.

### 3.3 Required New Dependency (If Implementing WebView Isolation)
- `androidx.webkit:webkit` is currently **not** in `gradle/libs.versions.toml` or `app/build.gradle.kts`. Required only if using `WebViewFeature` APIs (e.g. `REQUESTED_WITH_HEADER_ALLOW_LIST`, cookie/storage control).

---

## 4. `SAPISIDHASH` Signing Contract (Verified from JADX)

Two distinct implementations exist in SnapTube 7.70.1:

| Site | Timestamp Unit | Origin String | Cookie Lookup |
|---|---|---|---|
| `YouTubeRequester.addAuthorization` (`:103–114`) + `HashUtil.java:19` | `new Date().getTime()` (**milliseconds**) | Hardcoded `"https://www.youtube.com"` | `YouTubeRequester.getSapisid` (`:168`): `"SAPISID"` only |
| `Parser.generateSapisidHeader` (`:1040–1064`) | `currentTimeMillis() / 1000` (**seconds**) | `"https://<clientConfig.getHost()>"` | `Parser.getSapisid` (`:1137–1143`): prefers `"__Secure-3PAPISID"`, falls back to `"SAPISID"` |

- **Exact digest formula (both sites):** lowercase UTF-8 hex `SHA1("$ts $sapisid $origin")` (single ASCII space delimiter).
- **Header format:** `Authorization: SAPISIDHASH ${ts}_${sha1Hex}` paired with `Origin: $origin`.
- **Inconsistency note:** Standard YouTube web clients use Unix epoch **seconds** (matching `Parser.generateSapisidHeader`); `YouTubeRequester`'s millisecond timestamp is a quirk inside SnapTube itself. Neither path implements `__Secure-1PAPISID`, `SAPISID1PHASH`, or `SAPISID3PHASH`.
- **Host scoping guard (critical):** Only attach `Authorization: SAPISIDHASH ...` and `Origin` to `youtube.com` / `youtubei.googleapis.com` API endpoints expecting it; confirm whether `s.youtube.com/api/stats/...` expects `SAPISIDHASH` or cookies only via live capture (§8).

---

## 5. Split `/player` Extraction Contract

SnapTube's own code hits the constraint:
`ExtractException(24, "login not support player pot")`

Because of that constraint, a single `/player` call **cannot** satisfy both goals when YouTube requires a player `poToken` for playback on the user's IP:

1. **Stream extraction call (unauthenticated, existing `PlayerExtractor.kt`):**
   - Uses stateless `innerTubeClient.httpClient`.
   - Runs `defaultPlayerClientOrder` (`PlayerExtractor.kt:142–151`) and `HybridPoTokenProvider` (`serviceIntegrityDimensions.poToken` on web-like clients).
   - Populates `LiveVideoDetails.nativePlaybackCandidates`, `captionTracks`, `storyboardSpec`, `chapters`.
2. **Authenticated tracking call (cookie-backed, new parallel/async call):**
   - Uses `webSessionHttpClient` with `Cookie` + `SAPISIDHASH` + `WEB` (or `MWEB`) context and **no** `serviceIntegrityDimensions.poToken`.
   - Extracts **only** `playbackTracking` URLs (and optionally authenticated `playabilityStatus` / `videoDetails` checks if needed).
   - Must **never** block player startup or fail playback if it errors — if it fails (network error, `LOGIN_REQUIRED`, expired cookies), playback continues normally using Call #1 and local Room/Firestore history continues working.
   - **[TO CONFIRM]:** Whether the `cpn` sent in Call #2 must equal the `cpn` sent in the subsequent `videostats*` pings, and whether `cpn` in Call #1 has to match Call #2 (typically Call #2's `cpn` is locked to the `playbackTracking` session returned by Call #2).

### Proposed Model Addition (`domain/MediaModels.kt`)
`LiveVideoDetails` (`MediaModels.kt:223–243`) currently has no tracking fields. Adding a nullable, non-breaking field keeps unauthenticated callers unaffected:
```kotlin
data class PlaybackTrackingUrls(
    val videostatsPlaybackUrl: String? = null,
    val videostatsWatchtimeUrl: String? = null,
    val videostatsDelayplayUrl: String? = null,
    val videostatsAtrUrl: String? = null,
    val cpn: String,
    val playerClientName: String,
    val fetchedAtMs: Long,
    val sessionGeneration: Long
)
```
Add `val playbackTracking: PlaybackTrackingUrls? = null` as a separate holder in `PlayerViewModel` / `HampVidPlaybackHost` (preferred over embedding inside `LiveVideoDetails`, because `LiveVideoDetails` is cached by `YouTubeRepository` and must never cache session-bound tracking URLs across accounts or videos!).

> **Cache hazard:** Never store `PlaybackTrackingUrls` inside `YouTubeRepository`'s shared response cache. Tracking URLs carry signed session parameters (`ei`, `plid`, `of`, `vm`, `cl` — **[TO CONFIRM exact list]**) tied to the specific `cpn`, video open, and cookie session generation.

---

## 6. Playback Telemetry State Machine (`videostatsPlaybackUrl` / `videostatsWatchtimeUrl`)

### 6.1 Core Parameters (Standard YouTube Web Protocol — Exact SnapTube Subset **[TO CONFIRM]**)
- `cpn`: 16-char alphanumeric/`-_` generated via `InnerTubeConstants.generateCpn()` (`InnerTubeConstants.kt:143–147`), **locked for the entire playback session** (one open → close cycle of one video). Re-opening or replaying the video generates a fresh `cpn` and fresh Call #2.
- `st` / `et`: start/end media position in seconds (decimal, e.g. `0.000`–`12.430`). Multiple comma-separated segments (`st=0.0,15.2&et=10.0,22.8`) when flushing batched intervals.
- `cmt`: current media time in seconds at flush moment.
- `state`: `"playing"` | `"paused"` | `"ended"` (or omitted/`final=1` on release **[TO CONFIRM exact enum values accepted by current endpoint]**).
- `final`: `"1"` on terminal flush (video ended, replaced, or session released).
- `lact`: time in ms since last user interaction (`SystemClock.elapsedRealtime() - lastInteractionMs`).
- `fmt` / `afmt`: active video/audio `itag` from `PlaybackSource.formatId` (`MediaModels.kt:45`) if reported.
- `ns=yt`, `ver=2`, `el=detailpage` (or `shortspage` for Shorts), `hl`, `gl`, `muted`, `volume`, `rt` (wall-clock elapsed seconds since playback start).
- **Speed-adjusted delta guard (`playbackSpeed` up to `3.0×`):**
  - HampVid supports continuous playback speed `0.25×`–`3.0×` (see `PlaybackPreferences` / `HampVidPlaybackHost.kt:856–858`).
  - Media delta `(et - st)` must never exceed `(wallClockDeltaSeconds * currentSpeed) + smallTolerance` (e.g. `1.0s`). If a seek or buffer jump creates a larger gap, close the previous segment at the last polled media position and start a new segment at the post-seek position instead of reporting a bogus jump segment.

### 6.2 Exact Hook Points in HampVid's Existing Files

| Playback Event | Exact HampVid Location | Required Telemetry Action |
|---|---|---|
| New online video loaded | `PlayerViewModel.kt:1474–1487` (`loadDetailsInternal.onSuccess`) | Launch Call #2 async (skip if `state.offlineOnly == true` or web session disconnected). Do not reuse cached `PlaybackTrackingUrls`. |
| First play (`isPlaying` `false → true`) | `HampVidPlaybackHost.kt:400–405` (`onIsPlayingChanged`) | On first play for this `cpn`, fire `videostatsPlaybackUrl` once (`playbackSent = true`); start segment at `currentPos`. |
| Periodic tick (every `250L` ms) | `HampVidPlaybackHost.kt:613–648` (`startProgressLoop`) | Advance `lastMediaPosSec` using `pos / 1000.0`. Skip segment accumulation while `isUserScrubbing == true` (`:87`). Flush `videostatsWatchtimeUrl` (`state=playing`) at a fixed interval (e.g. first at `5–10s`, then every `30–40s` **[TO CONFIRM cadence]**). |
| Seek / discontinuity / SponsorBlock skip | `HampVidPlaybackHost.kt:496–506` (`onPositionDiscontinuity`) & `:640–642` (SponsorBlock auto-skip) | Close active segment at pre-seek `lastMediaPosSec`, flush with `state=paused` (or queue segment), reset active segment start to `newPosition.positionMs`. |
| Pause / audio focus loss / lifecycle stop | `HampVidPlaybackHost.kt:402–405` (`onIsPlayingChanged(false)`) | Close active segment and flush `videostatsWatchtimeUrl` with `state=paused`. |
| Speed change (`0.25×–3.0×`) | `HampVidPlaybackHost.kt:580–582, 856–858` (`setPlaybackSpeed`) | Close active segment at old speed boundary (optional flush) and update `activeSpeed` before continuing so wall-clock validation stays accurate. |
| Video ended (`STATE_ENDED`) | `HampVidPlaybackHost.kt:532–544` (`onPlaybackStateChanged`) | Close active segment at `durationMs`, flush with `final=1`, mark `sessionFinalized = true` so `releaseAll()` doesn't double-send `final=1`. |
| Session close / video swap / release | `HampVidPlaybackHost.kt:279–289` (`closeSession`), `:1110` (`releaseAll`) | If `!sessionFinalized`, send final flush (`final=1`). Reset tracker state before binding next video. |
| Offline video (`state.offlineOnly`) | `PlayerViewModel.kt:1023–1031` | **Skip all telemetry** unless you explicitly decide to fetch online tracking URLs while connected (generally undesirable offline). |
| Shorts player | `ShortsPlayerScreen.kt` + `ShortsPlayerViewModel.kt:327–329` | Uses a **separate** `ExoPlayer` instance — needs its own tracker instance attached to the settled page (`pagerState.settledPage`), firing `final=1` on swipe away or dispose. |

### 6.3 Failure Semantics (Why Bugs Are Hard to Spot)
- YouTube's `videostats*` endpoints commonly return **`HTTP 204 No Content`** even when a ping is **ignored/dropped** due to:
  - Mismatched `cpn` vs. the `/player` Call #2 response,
  - Stale/missing `Cookie` or invalid `SAPISIDHASH`,
  - `st`/`et` gap violating server-side playback-rate checks,
  - YouTube Watch History being paused in the user's Google account settings,
  - Sending `state=final` before `videostatsPlaybackUrl` was ever sent.
- Build a debug ring-buffer log (redacting cookies & `Authorization`) capturing `(videoId, cpn, endpoint, httpStatus, st, et, state, final, sessionGen)` so real-device tests can diagnose silent drops immediately.

---

## 7. Security, Privacy & Regression Guardrails

- **No session leakage across accounts:** Compare `webSession.sessionGeneration` before attaching headers and before saving `Set-Cookie`.
- **No cookie leakage to non-YouTube hosts:** Verify `url.host` inside both `CookieJar` and the `SAPISIDHASH` interceptor.
- **No cross-contamination with Room/Firestore:** `PlayerSocialAndOfflineCoordinator.flushProgress` (`:208`) continues writing Room + Firestore independently; cookie telemetry failures must never trigger user-facing playback error snackbars or stop playback.
- **Existing tests stay green:** Keep `InnerTubeClient`, `PlayerExtractor.extractPlayer(...)`, and `LiveVideoDetails` backward-compatible so all existing JVM/Robolectric tests (`Batch2PoTokenAndSyncTest`, `PlaybackExtractionPipelineTest`, `PlaybackReliabilityFixesTest`, `Phase4HistoryQueueAndIsolationTest`) require zero changes to existing assertions.

---

## 8. Remaining Open Items (Still Genuinely Unknown)

*(Closed from SnapTube 7.70.1 JADX: `YouTubeRequester.addAuthorization`/`HashUtil.hash`, `Parser.generateSapisidHeader`, `Parser.getSapisid`, `YouTubeCookieJar`/`YTLoginUtils`/`SessionStore`, and confirmation that `BaseYoutubeDataAdapter:2500/2528` + `YoutubePlaybackTracker` + `o/C8747z42.java:479` send `videostatsPlaybackUrl` and `videostatsWatchtimeUrl`.)*

Still unverified without a live capture or product decision:

1. **One sanitized logged-in `/player` JSON `playbackTracking` object:** keys and query param **names** only (values redacted) for `videostatsPlaybackUrl`, `videostatsWatchtimeUrl`, `videostatsDelayplayUrl`, `videostatsAtrUrl`, plus which `clientName`/`clientVersion` returned it and exact `baseUrl` host (`s.youtube.com` vs `www.youtube.com`).
2. **Exact `videostats*` cadence & `final=1` triggers:** exact flush interval, initial ping timing, and `state` values sent by `YoutubePlaybackTracker$doWatchTimeTrack$1` and `o/C8747z42.java:479`.
3. **Host allowlist & `s.youtube.com` auth:** whether `s.youtube.com/api/stats/...` requires cookies only or also `SAPISIDHASH`.
4. **Product decisions:**
   - Whether **Brand Accounts** (`X-Goog-PageId` / account chooser) should be supported or primary channel only.
   - Whether **Shorts** (`ShortsPlayerScreen.kt`, separate `ExoPlayer`) should also send playback telemetry.
   - Whether **offline-downloaded** videos skip telemetry entirely (recommended) or defer/queue.
