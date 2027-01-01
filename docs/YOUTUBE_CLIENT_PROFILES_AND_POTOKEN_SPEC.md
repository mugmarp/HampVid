# Client Profiles, Header Discipline & PoToken Architecture — Technical Reference

> **Purpose:** Deep, repo-grounded comparison of SnapTube 7.70.1's client-profile / User-Agent matrix and PoToken/integrity flow against HampVid's live `data/innertube/` stack.
> **Grounding rule:** Every HampVid file path, line number, constant, and behavior below is verified against the current repository. Every SnapTube fact comes strictly from `docs/SNAPTUBE_7_70_1_ANALYSIS.md` Part A (no embedded binary blobs, keys, or package signatures are reproduced here). Unverified details are explicitly tagged **[TO CONFIRM]** in §6.

---

## 1. Client Profile & User-Agent Matrix

### 1.1 HampVid Live Profiles (`data/innertube/InnerTubeConstants.kt:33–128`)

Exact order used by `PlayerExtractor.defaultPlayerClientOrder` (`data/innertube/PlayerExtractor.kt:142–151`):

| Order | Profile (`diagnosticName`) | `clientName` | Code | `clientVersion` | `isWebLike` | `osName` / `osVersion` | `deviceMake` / `deviceModel` | `platform` / `clientScreen` | `Origin` / `Referer` |
|---|---|---|---|---|---|---|---|---|---|
| 1 | `ANDROID_VR` | `ANDROID_VR` | `"28"` | `1.71.26` | `false` | `Android` / `12L` | `Oculus` / `Quest 3` | `MOBILE` / *(none)* | *(omitted)* |
| 2 | `VISIONOS` | `VISIONOS` | `"101"` | `0.1` | `true` | `visionOS` / `1.0` | *(none)* | *(none)* / *(none)* | `www.youtube.com` |
| 3 | `MWEB` | `MWEB` | `"2"` | `2.20260708.05.00` | `true` | `iOS` / `17.4.1` | *(none)* | `MOBILE` / `WATCH` | `m.youtube.com` |
| 4 | `TVHTML5` | `TVHTML5` | `"7"` | `7.20260707.07.00` | `true` | *(none)* | *(none)* | `TV` / `WATCH` | `www.youtube.com` (`referer: /tv`) |
| 5 | `IOS` | `IOS` | `"5"` | `21.26.4` | `false` | `iPhone` / `18.3.2.22D82` | `Apple` / `iPhone16,2` | `MOBILE` / `WATCH` | *(omitted)* |
| 6 | `ANDROID` | `ANDROID` | `"3"` | `21.26.364` | `false` | `Android` / `15` | `Google` / `Pixel 9` | `MOBILE` / `WATCH` | *(omitted)* |
| 7 | `WEB_SAFARI` | `WEB` | `"1"` | `2.20260708.00.00` | `true` | `Macintosh` / `10_15_7` | *(none)* | `DESKTOP` / *(none)* | `www.youtube.com` |
| 8 | `WEB` | `WEB` | `"1"` | `2.20260708.00.00` | `true` | `Windows` / `10.0` | *(none)* | `DESKTOP` / *(none)* | `www.youtube.com` |

Exact `User-Agent` strings (`InnerTubeConstants.kt:27–128`):
- `WATCH_WEB_USER_AGENT` (`WEB`): `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36`
- `WEB_SAFARI`: `Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Safari/605.1.15`
- `VISIONOS`: `Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15`
- `MWEB`: `Mozilla/5.0 (iPad; CPU OS 17_4_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4.1 Mobile/15E148 Safari/604.1`
- `TVHTML5`: `Mozilla/5.0 (SMART-TV; Linux; Tizen 6.5) AppleWebKit/538.1 (KHTML, like Gecko) Version/6.5 TV Safari/538.1`
- `ANDROID_VR`: `com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip`
- `IOS`: `com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X; en_US)`
- `ANDROID`: `com.google.android.youtube/21.26.364 (Linux; U; Android 15; US) gzip`

### 1.2 SnapTube 7.70.1 Profiles (Verified from `SNAPTUBE_7_70_1_ANALYSIS.md` Part A §4a)

Profiles observed in `com/snaptube/dataadapter/youtube/UserAgents.smali` and `com/snaptube/extractor/pluginlib/youtube/ClientConfig$*.smali`:

| Category | SnapTube Profiles / Versions Observed | Present in HampVid? |
|---|---|---|
| Mobile native | `ANDROID_API 21.26.364`, `IOS_API 21.26.4` | Yes (`ANDROID`, `IOS` match exact versions) |
| VR | `ANDROID_VR 1.65.10`, `ANDROID_VR 1.71.26` | Yes (`1.71.26`) |
| Web / MWeb | `DESKTOP WEB 2.20260708.00.00`, `MWEB 2.20260708.05.00`, `WEB_SAFARI` | Yes (`WEB`, `MWEB`, `WEB_SAFARI` match exact versions) |
| TV | `TV_SAMSUNG`, `TV_SIMPLY` | Partial (`TVHTML5` only; no `TVHTML5_SIMPLY_EMBEDDED_PLAYER` config object yet, though code `"85"` exists in `clientCode()` `:138`) |
| Embedded | `WEB_EMBEDDED` | No config object yet (though code `"56"` exists in `clientCode()` `:137`) |
| Specialized / Creator / Music / Test | `ANDROID_CREATOR 24.30.100`, `ANDROID_MUSIC 7.11.50`, `ANDROID_PRODUCER 0.111.1`, `ANDROID_TESTSUITE 1.9`, `IOS_CREATOR`, `IOS_MUSIC`, `IOS_PRODUCER`, `ONESIE_*` | No |
| Legacy UAs (`UserAgents.smali`) | `DESKTOP` (Mac Chrome 154), `IPHONE` (iPhone OS 11_0 Safari), `MAC` (Mac OS X 10_6_1 Chrome/82) | No |

> **Not documented yet in Part A:** Exact fallback order, retry eligibility, and per-client `context.client` fields sent by SnapTube's `ClientConfig$*.smali` — tagged **[TO CONFIRM]** in §6.

---

## 2. Header, Context & `?pot=` / CDN Discipline (Verified in HampVid)

### 2.1 InnerTube Request Construction (`InnerTubeConstants.kt:180–239`)
- **Always sent:** `Content-Type: application/json`, `User-Agent`, `X-YouTube-Client-Name` (numeric `clientCode`), `X-YouTube-Client-Version`, `X-Goog-Api-Format-Version: 2`, `Accept-Language`.
- **Conditional on `visitorData`:** `X-Goog-Visitor-Id` header + `context.client.visitorData`.
- **Conditional on `config.isWebLike == true`:** `Origin` and `Referer` headers (`InnerTubeConstants.kt:195–198`), plus `playbackContext.contentPlaybackContext.html5Preference = "HTML5_PREF_WANTS"` (`PlayerExtractor.kt:265`) and `serviceIntegrityDimensions.poToken` (`PlayerExtractor.kt:271–276`).
- **Conditional on `config.isEmbedded == true`:** `context.thirdParty.embedUrl` (`InnerTubeConstants.kt:230–237`).
- **Always sent in `context`:** `user.lockedSafetyMode = false`, `request.useSsl = true`, empty `internalExperimentFlags` and `consistencyTokenJars` (`InnerTubeConstants.kt:224–229`).

### 2.2 Stream URL `?pot=` & CDN Header Separation (Verified)
- **Where `?pot=` is attached:**
  - `PlayerExtractor.kt:291–296`: `activePoToken` is populated **only** when `clientConfig.isWebLike == true` (`streamingPoToken ?: playerPoToken`), else `null`.
  - `CipherDecipherer.kt:163–168`: appends `?pot=<poToken>` to resolved media URLs when `poToken` is non-blank and URL doesn't already have `pot`.
  - `CaptionsService.kt:304–305`: appends `?pot=<poToken>` to caption URLs using `HEADER_PO_TOKEN` (strips internal header before sending HTTP request at `:297`).
- **Where CDN `Origin`/`Referer` are gated:**
  - `NativeDownloadService.kt:747, 773–790`: `WEB_CLIENT_TAGS` (`WEB`, `MWEB`, `WEB_EMBEDDED_PLAYER`, `WEB_REMIX`, `TVHTML5`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`) gates **default `Origin`/`Referer` headers** on CDN download requests (`?c=` query param). Sending those headers on `ANDROID_VR`/`IOS`/`ANDROID` signed URLs triggers HTTP `403` rejections.

---

## 3. PoToken & Integrity Stack Comparison

| Dimension | SnapTube 7.70.1 (Part A §6) | HampVid Current (`data/innertube/`) |
|---|---|---|
| Logged-out `/player` PoToken | Static asset `assets/youtube/getpo_precoded` (34,319 B), read fresh on each cache miss by `o/C7310sb.c(context)` and POSTed to `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken?alt=proto` (`UA: GmsCore/250832016`), wrapped with `visitorData` into `serviceIntegrityDimensions.poToken`. `Parser.addPlayerPoToken` (`:288–381`) gates on `key.is_po_token_enabled` (default `true`) and `isPlayerPotRequired \|\| isPlayerPotRecommended` (`required` throws `ExtractException(24)` on failure; `recommended` skips). | `HybridPoTokenProvider.kt:9–66`: tries `WebViewBotGuardPoTokenProvider` (headless Chromium WebView) first, falls back to `AndroidBotGuardPoTokenProvider` (Rhino `1.8.1`). Injects `serviceIntegrityDimensions.poToken` on `isWebLike` clients only (`PlayerExtractor.kt:271–276`). |
| `?pot=` on streams / subtitles | `Parser.addPoToken` (`:382–409`): appends `?pot=` only when `isGvsPotRequired` and **not live** (`!c5756lW0.v`). | `PlayerExtractor.kt:291–296` supplies `activePoToken` on `isWebLike` clients only; appended by `CipherDecipherer.kt:163–168` and `CaptionsService.kt:304–305`. |
| Provider selection | `Parser.getPoTokenProvider` (`:1109–1113`, API ≥ 24): `usesBaseJsPatchPoToken = {ONESIE_MWEB, YOUTUBEWEB_HTML_MOBILE, MWEB, WEB_EMBEDDED}` → `potoken/b`; all others → `potoken/c`; API < 24 → `GE0`/`JE0`. | Always `WebViewBotGuardPoTokenProvider` primary → `AndroidBotGuardPoTokenProvider` (Rhino `1.8.1`) fallback. |
| Challenge endpoint | Static `getpo_precoded` asset (no periodic asset refresh; minted response fetched fresh on miss) for `/player`; `BaseJsPatchPoTokenProvider` (`potoken/b`) / `BotGuardPoTokenProvider` (`potoken/c`) for other surfaces. | `BotGuardProtocol.kt:40–150`: primary `/youtubei/v1/att/get` (`engagementType = "ENGAGEMENT_TYPE_UNBOUND"`), fallback `jnn-pa.googleapis.com/$rpc/google.internal.waa.v1.Waa/Create` and `www.youtube.com/api/jnn/v1/Create` (`WAA_REQUEST_KEY` `:22`). |
| Logged-in `/player` PoToken | Explicitly rejected (`z=true`): `ExtractException(24, "login not support player pot")`. | No logged-in cookie `/player` calls exist yet (see `docs/YOUTUBE_COOKIE_SYNCBACK_SPEC.md`). |
| Cache key & TTL | Keyed by `visitorData`, expiry `max(5 min, pot.time - 1800 s)`; prefs `youtube_po_token`/`youtube_visitor_data` (~5-day default for web surface). | `WarmWebViewSession` / `WarmBotGuardSession` keyed by `visitorData`, `FAILURE_COOLDOWN_MS = 15_000L` (`AndroidBotGuardPoTokenProvider.kt:59`), `RENDERER_CRASH_COOLDOWN_MS = 5 * 60_000L` (`WebViewBotGuardPoTokenProvider.kt`). |
| WebView isolation | Multiple WebView surfaces (BotGuard, login, video browsing). | Headless WebView isolated strictly to `WebViewBotGuardPoTokenProvider` (JS bridge `__hampBg`, host allowlist returning HTTP `403` for unrelated requests). |
| Failure diagnostics | `pot_asset_missing`, `invalid_response`, `ExtractException(24)`. | Combined `"webview: <err> | rhino: <err>"` (`HybridPoTokenProvider.kt:47–50`), surfaced as `BOTGUARD` entry in `InnerTubeCascadeException` (`PlayerExtractor.kt:456–458, 479–481`). |
| Rotation / maintenance profile | High fragility: static captured protobuf, pinned `GmsCore` UA, hardcoded package signature/AES key break on backend schema/check rotation. | Sensitive to `/att/get` / `Waa/Create` schema changes, BotGuard interpreter DOM requirements (especially Rhino shims), and IP-reputation thresholds. |

---

## 4. Cascade, `LOGIN_REQUIRED` & Known HampVid Profile Risks

### 4.1 Current Recovery Flow (Verified)
1. `InnerTubeClient.post()` (`InnerTubeClient.kt:496–499`) skips `learnVisitor()` when `playabilityStatus.status` is `LOGIN_REQUIRED` or `AGE_CHECK_REQUIRED` so poisoned `visitorData` is not persisted.
2. `InnerTubeClient.postWithVisitorCascade()` (`InnerTubeClient.kt:572–576`) triggers `invalidateWebSession(region)` and `onWebSessionInvalidated()` **once** on the first web-like `LOGIN_REQUIRED` response; `PlayerExtractor.kt:283–287` clears `poTokenProvider` session and local PoToken maps mid-cascade.
3. If the entire 8-client pass fails with no partial source and any web-like client returned `LOGIN_REQUIRED`, `PlayerExtractor.kt:429–468` invalidates again and runs a second pass over `selectLoginRetryClientOrder(excludeClients)` (`isWebLike`, distinct by `clientName`).
4. During playback, `PlayerTrackAndRecoveryController.kt` excludes failing `PlaybackSource.clientName` values across up to `MAX_CROSS_CLIENT_RETRIES = 4` retries on `403`/`410`/expiry errors before applying a `30_000L` ms cooldown.

### 4.2 Concrete Structural Mismatches in HampVid's Current Profiles
- **`VISIONOS` at slot #2 (`InnerTubeConstants.kt:107–116`, `PlayerExtractor.kt:144`):** Configured with `clientVersion = "0.1"`, `isWebLike = true`, and a macOS Safari UA (`Version/17.0`). Because `isWebLike = true`, it triggers full web bootstrap (`sw.js_data` / `iframe_api` / `sts` / `HybridPoTokenProvider`) right after `ANDROID_VR`. Notably, LibreTube recently returned `"VISIONOS player response is not valid"` on the same network test.
- **`WEB_SAFARI` vs `WEB` deduplication (`PlayerExtractor.kt:168`):** Both share `clientName = "WEB"`, so `selectLoginRetryClientOrder()` (`distinctBy { it.clientName }`) drops `WEB` on the login retry pass and keeps only `WEB_SAFARI` (because `WEB_SAFARI` appears before `WEB` at index 7 vs 8).
- **Non-web clients never receive `poToken` (`PlayerExtractor.kt:241–254, 271, 291–296`):** `ANDROID_VR`, `IOS`, and `ANDROID` send `visitorData` (when warmed) but never `serviceIntegrityDimensions.poToken` or `?pot=`. On flagged IPs where unattested mobile clients get `LOGIN_REQUIRED`, only the `isWebLike` profiles attempt PoToken generation via `HybridPoTokenProvider`—and if both WebView BotGuard and Rhino fail on-device, those clients also go out unattested.
- **No `WEB_EMBEDDED_PLAYER` / `TVHTML5_SIMPLY_EMBEDDED_PLAYER` profile objects:** `clientCode()` maps `"56"` and `"85"`, and `NativeDownloadService.WEB_CLIENT_TAGS` recognizes them, but `InnerTubeConstants` defines no `InnerTubeClientConfig` for either.
- **Cross-check note on `BrowseExtractor.kt:438, 464`:** Home browse uses `[WEB, MWEB]` and search uses `[ANDROID, WEB]`. Neither calls `poTokenProvider`. If `Balanced` mode falls back to search and `ANDROID`/`WEB` fail or return shorts-only while `fetchShortsFeed` succeeds, `HomeScreen.kt:558–603` renders **Continue watching** + **Shorts** with no empty-feed error banner.

---

## 5. Error Mapping Check (`data/AppErrorMapper.kt:417–468`)
- `InnerTubeCascadeException` aggregates per-client `(client, playabilityStatus/HTTP code, message)` plus optional `PLAYER_JS` and `BOTGUARD` entries (`PlayerExtractor.kt:447–458, 470–481`).
- `AppErrorMapper.mapInnerTubeCascade()` maps `LOGIN_REQUIRED` (or verification phrasing) to a verification error while preserving the full raw cascade string in `technicalDetails` (viewable from the player error details sheet).

---

## 6. SnapTube Browse / Search / Comments / Shorts Routing & Remaining Gaps

### Verified Non-Player Routing (From JADX)
- **Feed, Search, Comments:** driven by `com.snaptube.dataadapter.youtube` (`BaseDataAdapter` hitting `/youtubei/v1/browse`, `/next`, `/search`, `https://www.youtube.com?pbj=1`, plus `youtubei.googleapis.com` for `ONESIE`), **not** the extractor `ClientConfig` enum.
- **Shorts / Reels:** uses `REEL_API_ANDROID` and `/youtubei/v1/reel/reel_item_watch` (`Parser.fetchReelBgmResponse`, `ReelItemWatchRequest`).
- **SABR:** `SabrFormatStrategy.f` defines a 6-client SABR set.

### Remaining Open Items (Still Genuinely Unknown)
*(Closed from JADX: `Parser.addPlayerPoToken`, `Parser.addPoToken`, `Parser.getPoTokenProvider`, `getpo_precoded` static-asset/fresh-mint behavior, and browse/search/comments/shorts routing.)*

1. **HampVid on-device error details:** From a failing video's error details sheet in HampVid, the exact `All player clients failed: ...` string including any `BOTGUARD` (`webview: ... | rhino: ...`) and `PLAYER_JS` entries — the key diagnostic for why HampVid failed on the same WiFi where SnapTube worked.
2. **Per-profile `ClientConfig*.smali` boolean matrix & fallback order:** Exact `isPlayerPotRequired`, `isPlayerPotRecommended`, `isGvsPotRequired`, `clientVersion`, and `/player` call order for each SnapTube `ClientConfig` profile.
