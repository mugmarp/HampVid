# SnapTube 7.70.1 APK Analysis & Deep Technical Mapping to HampVid

> **Scope:** Part A archives the SnapTube 7.70.1 APK technical analysis. Part B maps each subsystem onto HampVid's codebase—complexity, failure modes, affected existing files, and required dependencies. Part C records generalized product and UX requirements (no account PII or historical session notes).

---

## Part A — SnapTube 7.70.1 APK Analysis (Verbatim)

### 1. What this is

- **Package:** `com.snaptube.premium` · versionName `7.70.1.77075001` (code `77075001`) · minSdk 21, target/compileSdk 36
- **APK:** 28.2 MB, 5 dex files, ~17,256 classes; apktool 3.0.3 output; channel marker `assets/channel.mf` = `tube_snaptubecom`
- **Nature:** a premium video/audio downloader (YouTube, TikTok, Instagram, Facebook, etc.) with a bundled "SafeBox" vault/cleaner, heavy ad monetization SDKs (ByteDance/Pangle, Mintegral, InMobi, Vungle, MoPub, PubNative), analytics (SensorsData, Firebase, AppsFlyer-style referrers), and its own YouTube extractor/player stack.

A full jadx decompile was generated at `/tmp/opencode/snaptube-jadx/sources` (159 decompile errors, but class coverage is complete); smali remains the source of truth for exact branches.

### 2. Overall verdict (short version)

**Not a classic credential-stealer.** I found no code that sends Google passwords, Google cookies, or OAuth tokens to SnapTube/C2 servers. The Google login flows stay inside the app's own WebView cookie store, and Google account sign-in is not integrated via any real `GoogleSignIn`/OAuth client.

**Notable technical & risk characteristics:**

1. Client/UA profile rotation (multiple Innertube client profiles, pre-recorded GmsCore PoToken request replay, BotGuard/`base.js` WebView token minting).
2. Embedded WebView Google login flows (YouTube login + SafeBox identity verification with JS email autofill).
3. Broad permission set and exported components exposing device identifiers/referrers to other installed apps.
4. Global cleartext HTTP permitted.
5. Legacy signing key (`CN=wandoujia`, SHA1withRSA, 1024-bit RSA) — worth verifying against the official distribution signature.
6. Extensive third-party tracking/ad SDKs.

### 3. Manifest & attack surface

**Dangerous/permission set:** `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `KILL_BACKGROUND_PROCESSES`, `GET_INSTALLED_APPS`, `REQUEST_DELETE_PACKAGES`, broad storage + foreground services + `POST_NOTIFICATIONS`. Package `<queries>` include YouTube, TikTok, Instagram, Facebook, WhatsApp, Telegram, LarkPlayer, etc.

**Cleartext:** `android:usesCleartextTraffic="true"`; `res/xml/network_security_config_release.xml` sets `<base-config cleartextTrafficPermitted="true">` globally (system trust anchors only). There is hardcoded `http://staging.api.snaptube.app/...` config traffic.

**Exported components:** ~35 exported activities/services/receivers (deep links, `ExploreActivity`, `LandingActivity`, `SchemeActivity`, `AdRedirectService`, `InstallResultReceiver`, `ProfileInstallReceiver`, etc.), plus two exported, **unpermissioned ContentProviders**:

- `com.snaptube.premium.provider.SnaptubeExportedProvider` (aliases `com.dywx.growth.provider.GuideExportedProvider`) — serves `udid` and ad/guide referrer data.
- `com.snaptube.premium.provider.UDIDProvider` (alias `com.dywx.growth.provider.UDIDProvider`) — serves UDID.

Any installed app can query these for a persistent device identifier and referrer info. `allowBackup=false`, not debuggable.

**Signing:** `Owner/Issuer: CN=wandoujia, OU=wandoujia, O=wandoulabs, L=beijing, C=CN`, serial `4c864e0c`, valid 2010–2060, **SHA1withRSA + 1024-bit RSA** (both flagged weak by `keytool`), cert SHA-256 `1B:B6:85:4E:6A:5D:AC:4C:08:AF:DE:81:67:AC:51:3B:C9:94:D9:E7:77:5A:79:5C:8B:88:2F:DE:D3:34:FE:9E`. Signature file is `META-INF/DEAMON2.RSA/.SF`. This is a genuine security weakness and worth comparing with the official Play/distribution signature — I am **not** asserting the APK was tampered with or re-signed, only that the signer is weak and unusually named.

### 4. Explanation of `inspect_snaptube.txt`

Summary of the three grep blocks from the static APK inspection:

#### 4a. `Macintosh|Safari|accounts\.google\.com` (lines 1–141)

- **Spoofed User-Agents everywhere.** SnapTube's YouTube engine defines many fake client profiles in `com/snaptube/dataadapter/youtube/UserAgents.smali` and `com/snaptube/extractor/pluginlib/youtube/ClientConfig$*.smali`:
  - `UserAgents.DESKTOP` → Mac Chrome 154
  - `UserAgents.IPHONE` → iPhone OS 11_0 Safari
  - `UserAgents.MAC` → Mac OS X 10_6_1 Chrome/82
  - `ClientConfig` variants impersonate `ANDROID_API 21.26.364`, `ANDROID_CREATOR 24.30.100`, `ANDROID_MUSIC 7.11.50`, `ANDROID_PRODUCER 0.111.1`, `ANDROID_TESTSUITE 1.9`, `ANDROID_VR 1.65.10/1.71.26`, `IOS_API 21.26.4`, `IOS_CREATOR`, `IOS_MUSIC`, `IOS_PRODUCER`, `DESKTOP WEB 2.20260708.00.00`, `MWEB 2.20260708.05.00`, `TV_SAMSUNG`, `TV_SIMPLY`, `WEB_SAFARI`, `WEB_EMBEDDED`, `ONESIE_*`.
  - This configures SnapTube's requests to identify as official YouTube clients/browsers across many fallback profiles.
- **Other Safari/Chrome hits are third-party SDK noise:** Mintegral `com/mbridge/msdk/foundation/tools/z.smali` uses an ancient Galaxy Nexus Chrome 18 UA; jsoup uses Chrome 79. Not suspicious by themselves.
- **`accounts.google.com` appears in four places:**
  1. SafeBox vault login: `com/dayuwuxian/safebox/ui/login/GoogleLoginWebViewFragment.smali`.
  2. YouTube login/account switching: `YTWebViewSignInPluginImpl.smali` (`https://accounts.google.com/AccountChooser?...service=youtube...`).
  3. Bundled GMS (`com/google/android/gms/...`) e.g. `https://accounts.google.com/o/oauth2/revoke?token=`.
  4. `com/snaptube/premium/fragment/VideoWebViewFragment.smali` has a domain allowlist containing `accounts.google.com` among other sites.

#### 4b. `GoogleSignIn|requestScopes|oauth2|googleapis\.com|CookieManager` (lines 142–1058)

- **`GoogleSignIn` exists only inside bundled Play Services (`com/google/android/gms/auth/api/signin/...`).** There is **no** SnapTube code calling `GoogleSignIn`, `requestScopes`, or Google OAuth consent. The `com/snaptube/account` package is only entities/annotations/`GoogleLoginException` — no real Google account integration.
- **`oauth2`/`googleapis.com` hits are mostly inert:** GMS `Scopes` constants, `com/google/android/gms/auth/api/signin/internal/zbb.smali` revoke URL, Wire/Protobuf `type.googleapis.com/google.protobuf.*` type URLs, and actual YouTube endpoints (`youtubei.googleapis.com`) plus `deviceintegritytokens-pa.googleapis.com` (see PoToken below).
- **`CookieManager` hits are legitimate WebView cookie plumbing** plus ad SDKs: YouTube login/cookie jar, SafeBox login cookie save/restore, OkHttp cookie wrappers (`java.net.CookieManager`). No custom exfiltration found in these hits.

#### 4c. Trailing shell errors (lines 1059–1086)

The `assets/js/` and `assets/youtube/` directories contain two notable files: `assets/js/loader.js` (15,350 B) and `assets/youtube/getpo_precoded` (34,319 B).

### 5. YouTube login and request signing

- `YTWebViewSignInPluginImpl` opens `https://m.youtube.com/signin`, `/logout`, or `accounts.google.com/AccountChooser?...service=youtube&continue=http://m.youtube.com/signin...` in a WebView.
- `YTLoginUtils` considers the user logged in if the `https://youtube.com` cookie jar has `LOGIN_INFO` longer than 10 chars; it checks/clears only `YTC, GPS, VISITOR_INFO1_LIVE, PREF, LOGIN_INFO`.
- `YouTubeCookieJar` bridges WebView `CookieManager` ↔ OkHttp cookie jar: copies WebView cookies into the jar, strips selected `PREF` params (default `app=m`), persists the modified cookie list, and writes cookies back. `SessionStore.isYoutubeLogin()` checks `LOGIN_INFO`; `parseCookieStr()` builds the Cookie header.
- When logged in, `YouTubeRequester.addAuthorization` adds `origin: https://www.youtube.com` and `authorization: SAPISIDHASH <ts>_<HashUtil.hash(SAPISID, ts)>` — the standard web-client SAPISIDHASH scheme, using the SAPISID cookie obtained from the embedded WebView login.

**Assessment:** this is cookie-based YouTube web login reused for Innertube calls. Cookies stay in app-private storage. With `SAPISIDHASH` generation, the app can send authenticated requests on behalf of the user's YouTube web session; note that Google frequently blocks embedded WebView logins with *"browser or app may not be secure"*. No evidence of cookies/passwords being sent to SnapTube servers was found in the inspected code.

### 6. PoToken / integrity mechanism — the most notable finding

`assets/youtube/getpo_precoded` is a 34,319-byte protobuf: field 1 = `1`, field 2 = 34,279-byte base64 of a 25,709-byte protobuf (a pre-recorded GmsCore request), field 3 = 32 bytes. It is consumed by `smali_classes4/o/sb.smali` → jadx `o/C7310sb.java`:

- `c(Context)` reads `assets/youtube/getpo_precoded` and POSTs it to
  `https://deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken?alt=proto&key="removed API"`
  with `content-type: application/x-protobuf` and `user-agent: GmsCore/250832016`, then decodes `PotResponse`. Errors are mapped to `pot_asset_missing`, `invalid_response`, etc.
- `a(visitorData, PotResponse)` packages a `PotDescriptor(time=26, input=visitorData, pkgName="com.google.android.youtube", pkgSignature=<hardcoded 32-byte value>, token=potResponse.desc)`, AES-GCM encrypts it with a hardcoded key, prefixes 5 hardcoded bytes, and wraps it as `ServiceIntegrityDimensions.Container.Content(encryptData, tokenData=potResponse.backup)`.
- `Parser.addPlayerPoToken` (in `com/snaptube/extractor/pluginlib/youtube/Parser.java`) rejects player PoToken for logged-in sessions (`ExtractException(24, "login not support player pot")`) and for logged-out uses the cached `C7310sb` result keyed by `visitorData` with a `max(5 min, (time or 7200) - 1800s)` expiry, injecting `context.client.visitorData` and `serviceIntegrityDimensions.poToken` into the player request.
- For other surfaces, `BaseJsPatchPoTokenProvider` (`potoken.b`, patches YouTube's `base.js`) and `BotGuardPoTokenProvider` (`potoken.c`, runs BotGuard JS in WebView) mint tokens on-device for API ≥ 24; below 24 it falls back to `GE0.a`. `AbstractC5899m71.B()` returns persisted `youtube_po_token`/`youtube_visitor_data` prefs (default ~5-day expiry); `addPoToken` appends `?pot=<token>` to GoogleVideo URLs/subtitles.

**Assessment:** this reimplements YouTube's GmsCore integrity/PoToken flow by replaying a bundled GmsCore request (`assets/youtube/getpo_precoded`) to `deviceintegritytokens-pa.googleapis.com` for logged-out `/player` calls, combined with local BotGuard/`base.js` execution for streaming/subtitle `?pot=` tokens. Practically, the hardcoded AES key and pre-recorded protobuf are sensitive to backend schema/version rotation, and explain why SnapTube still clears IP-reputation gates when unattested clients hit `LOGIN_REQUIRED`.

### 7. SafeBox "Google login" (vault identity verification)

`com/dayuwuxian/safebox/ui/login/GoogleLoginWebViewFragment` is not a SnapTube account login. It is used for SafeBox password-reset/identity verification (`key_security_email`, `key_old_cookie`; events like `locked_page_forget_verify`, `click_vault_setting_set_email_verify`). It loads `https://accounts.google.com/signin/v2/identifier?`, injects JS on page finished to fill `identifierId` with the saved email and click `identifierNext`, and on page start detects `https://myaccount.google.com`, stops loading, treats it as verified, and finishes. `B1()` clears/saves Google cookies; `D1()` restores the old cookie on failure.

**Assessment:** the actual Google password is typed into the real Google page; SnapTube only autofills the email and checks that navigation reached `myaccount.google.com`. No exfiltration of the password or Google cookies was found. Technically, this uses an embedded Google login WebView with JS DOM manipulation, persists the user's Google email/cookies in app-private prefs, and is brittle (it can produce false positives if navigation lands on `myaccount.google.com` via another path).

### 8. Other notable assets / behavior

- `assets/js/loader.js`: webpack bundle injected into SnapTube's YouTube WebView to intercept page video/playlist data (`youtube-intercept-video`, `youtube-intercept-playlist`, `sendYouTubePlaylist`, bridge name `snaptube@`, `evalAllowed`). Used for in-app YouTube download/playback.
- Hardcoded Google API keys (InnerTube web keys etc.): *(redacted)*
- Backend/telemetry domains: `snaptubeapp.com`, `api.snaptube.app`, `staging.api.snaptube.app`, `dl-master.snaptube.app`, `mp.getsnap.link`, `api-event.falconnet.app`, `config.ad.falconnet.app`, `*.thejeu.com`, `dl-st.mb-cdn.com`, `d3rxegl586f1ks.cloudfront.net`, `snaptube-eb104.firebaseio.com`.
- `assets/ad_block_host` (38 KB host blocklist), `full_sites.json` (supported site list), `lang.pack`, `toolbar/model.tbv` (2.5 MB toolbar model).
- Native libs: media/utility libs (`libvideo_v1`, `libmp3cvt`, `libmatrix-hookcommon`/`pthreadhook` Tencent Matrix, `libmmkv`, `libpglarmor`, `libfastmd5_v1`, `libimagehash`, `libzstd-jni`, `libcrashlytics`, `libbuffer_pgl`, `libfile_lock_pgl`).

### 9. Bottom line

| Area | Finding |
|---|---|
| Credential theft / exfiltration | **No evidence found.** Passwords/cookies are not sent to SnapTube servers in inspected code. |
| Embedded Google login | **Yes** — embedded WebView Google login for YouTube and SafeBox; SafeBox autofills email via JS. Trust depends on WebView integrity and may trigger Google browser blocks. |
| YouTube PoToken / client rotation | **Yes, explicit** — multiple client/UA profiles, replayed GmsCore `getPoIntegrityToken` blob, BotGuard/`base.js` PoToken generation, `pot=` injection. |
| Privacy/tracking | **High** — many ad/analytics SDKs, package queries, UDID/referrer exported providers readable by any app. |
| Network security | **Weak** — cleartext HTTP allowed app-wide; hardcoded staging HTTP endpoints. |
| App hardening / signing | **Legacy/weak** — SHA1/RSA-1024 `CN=wandoujia` cert; large exported surface; broad permission set. |

---

## Part B — Technical Mapping to HampVid (Complexity, Affected Files & Added Files)

Verified against HampVid's current repo (`okhttp 4.12.0`, `mozilla-rhino 1.8.1`, `credentials 1.5.0`, **no** `androidx.webkit`, **no** `security-crypto`, **no** `playbackTracking`/`CookieJar` anywhere in `app/src/main/java/`).

### Summary Complexity & File-Impact Matrix

| # | SnapTube Subsystem | Complexity (If Added to HampVid) | Existing HampVid Files That Would Be Affected | New Files / Dependencies That Would Be Added | HampVid Status |
|---|---|---|---|---|---|
| 1 | **Manifest, cleartext, UDID providers, ad SDKs, legacy signing** | N/A (Unrelated / regression) | `AndroidManifest.xml`, `app/build.gradle.kts`, `gradle/libs.versions.toml` | `network_security_config.xml`, 2 exported `ContentProvider`s, ad SDK artifacts | **Not applicable** — HampVid uses 8 permissions, HTTPS-only, 1 exported `MediaSessionService`, zero trackers. |
| 2 | **18+ Client / UA Matrix** (`UserAgents.smali`, `ClientConfig$*.smali`) | Low–Medium (Ongoing version churn) | `data/innertube/InnerTubeConstants.kt`, `data/innertube/PlayerExtractor.kt` (`:142–151`), `data/download/NativeDownloadService.kt` (`:747, 779`) | None (client registry expansion only) | **Partially covered** by HampVid's 8 profiles (`ANDROID_VR`, `VISIONOS`, `MWEB`, `TVHTML5`, `IOS`, `ANDROID`, `WEB_SAFARI`, `WEB`). |
| 3 | **Embedded WebView YouTube Login + Cookie Jar + `SAPISIDHASH`** (`YTWebViewSignInPluginImpl`, `YTLoginUtils`, `YouTubeCookieJar`, `SessionStore`, `YouTubeRequester`) | **High** | `gradle/libs.versions.toml`, `app/build.gradle.kts`, `data/innertube/InnerTubeClient.kt` (currently stateless OkHttp `4.12.0`), `data/account/GoogleAuthManager.kt`, `data/account/YouTubeSyncRepository.kt`, `ui/settings/SettingsAccountScreen.kt`, `ui/profile/ProfileScreen.kt` | `androidx.webkit` dep; encrypted cookie store (Keystore AES-256-GCM); OkHttp rotating `CookieJar`; `SAPISIDHASH` signer; ephemeral WebView login screen; disconnect/wipe handler; unit tests | **Not implemented** — HampVid currently uses `CredentialManager` + YouTube Data API v3 OAuth instead of a web cookie jar. |
| 4 | **Playback Telemetry Write-Back** (`videostatsPlaybackUrl` / `videostatsWatchtimeUrl` + `cpn` + `state=playing/paused/final`) | **High** | `data/innertube/PlayerExtractor.kt` (currently **0** `playbackTracking` matches), `domain/MediaModels.kt`, `ui/player/PlayerViewModel.kt`, `playback/HampVidPlaybackHost.kt`, `data/innertube/InnerTubeClient.kt` | `PlaybackTrackingUrls` parser; telemetry scheduler (`cpn` lock, seek/pause/flush, `3.0×` speed delta guard, cookie-rotation capture, `state=paused` & `final=1` lifecycle hooks) | **Not implemented** — requires a YouTube web session cookie jar to persist server-side watch history; HampVid currently stores history in Room + Firestore. |
| 5 | **PoToken / GmsCore Integrity Request** (`assets/youtube/getpo_precoded`, `o/C7310sb`, `deviceintegritytokens-pa.googleapis.com`, `BaseJsPatchPoTokenProvider`, `BotGuardPoTokenProvider`) | **Very High** (Rotation fragility) | `data/innertube/PoTokenProvider.kt`, `HybridPoTokenProvider.kt`, `WebViewBotGuardPoTokenProvider.kt`, `AndroidBotGuardPoTokenProvider.kt`, `BotGuardProtocol.kt`, `PlayerExtractor.kt`, `data/captions/CaptionsService.kt` (`:304–305`) | Pre-recorded protobuf asset (`getpo_precoded`), protobuf wire decoder, AES-GCM descriptor wrapper | **Not implemented** (GmsCore path) — HampVid runs `HybridPoTokenProvider` (headless WebView BotGuard primary + in-process Rhino `1.8.1` fallback). |
| 6 | **SafeBox Embedded Google Login + JS Email Autofill** (`GoogleLoginWebViewFragment`) | Medium | `ui/settings/` (if vault existed), `data/account/GoogleAuthManager.kt` | Vault auth WebView screen, JS DOM injection handler, cookie restore prefs | **N/A** — HampVid has no SafeBox vault feature and uses `CredentialManager` (`1.5.0`). |
| 7 | **WebView Page/Playlist Interception Bundle** (`assets/js/loader.js`, `snaptube@` bridge) | **High** | `data/innertube/BrowseExtractor.kt`, `data/innertube/PlayerExtractor.kt`, `data/YouTubeRepository.kt` | `assets/js/loader.js` webpack bundle, hidden WebView host, `@JavascriptInterface` bridge | **Not implemented** — HampVid parses InnerTube JSON directly over stateless OkHttp (WebView is isolated to `WebViewBotGuardPoTokenProvider`). |
| 8 | **Redacted API Keys** | N/A | `data/innertube/BotGuardProtocol.kt:22` (`WAA_REQUEST_KEY`) | None | Public first-party Google client identifiers, not user credentials or private secrets. |

### Subsystem-by-Subsystem Technical Deep Dive

#### 1. Manifest, Network Security & Attack Surface
- **SnapTube:** 8+ high-risk permissions (`REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `KILL_BACKGROUND_PROCESSES`, `GET_INSTALLED_APPS`, `REQUEST_DELETE_PACKAGES`), global `usesCleartextTraffic="true"`, ~35 exported components, 2 exported unpermissioned UDID/referrer `ContentProvider`s, SHA1withRSA 1024-bit cert, and 6+ ad SDKs.
- **HampVid (`app/src/main/AndroidManifest.xml`, 67 lines):** exactly 8 minimal permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`, `RUN_USER_INITIATED_JOBS`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`), `allowBackup="false"`, HTTPS-only (no `usesCleartextTraffic`), 1 exported service (`HampVidPlaybackService` for `MediaSessionService`), `NativeDownloadService` / `DownloadControlReceiver` / `FileProvider` all `exported="false"`.
- **Technical takeaway:** Copying any of SnapTube's manifest, cleartext, tracking, or provider surface would be a pure security regression with zero benefit for HampVid.

#### 2. InnerTube Client Matrix & Header Discipline
- **SnapTube:** maintains 18+ client configs and multiple fake `UserAgents.smali` strings (`Mac Chrome 154`, `iPhone OS 11_0`, `Mac OS X 10_6_1 Chrome/82`, `ANDROID_CREATOR`, `ANDROID_TESTSUITE`, `ONESIE_*`, etc.).
- **HampVid (`InnerTubeConstants.kt`, `PlayerExtractor.kt:142–151`):** maintains 8 ordered configs (`ANDROID_VR`, `VISIONOS`, `MWEB`, `TVHTML5`, `IOS`, `ANDROID`, `WEB_SAFARI`, `WEB`) with `SecureRandom` 16-char `generateCpn()`.
- **Existing safeguard (`NativeDownloadService.kt:747, 773–790`):** gates default `Origin`/`Referer` headers on CDN downloads to `WEB_CLIENT_TAGS` (`WEB`, `MWEB`, `WEB_EMBEDDED_PLAYER`, `WEB_REMIX`, `TVHTML5`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`), preventing CDN HTTP 403s on `ANDROID_VR`/`IOS`/`ANDROID` signed URLs (`?pot=` query attachment is handled separately in `CipherDecipherer.kt:163–168` and `CaptionsService.kt:304–305`).
- **Complexity if expanded:** Low to add configs, **high ongoing breakage** because YouTube frequently deprecates client versions (e.g. `ANDROID_CREATOR` / `ANDROID_TESTSUITE`) and changes format gating per client.
- **Detailed profile matrix & PoToken comparison:** see `docs/YOUTUBE_CLIENT_PROFILES_AND_POTOKEN_SPEC.md`.

#### 3. Cookie-Based Auth (`YTWebViewSignInPluginImpl` + `YouTubeCookieJar` + `SAPISIDHASH`)
- **How SnapTube works technically:**
  1. Opens `m.youtube.com/signin` or `accounts.google.com/AccountChooser?...service=youtube` inside a WebView.
  2. `YTLoginUtils` checks `LOGIN_INFO` (> 10 chars) and manages `YTC`, `GPS`, `VISITOR_INFO1_LIVE`, `PREF`, `LOGIN_INFO`.
  3. `YouTubeCookieJar` copies WebView `CookieManager` entries into OkHttp, strips `PREF` `app=m`, persists them, and syncs cookies back.
  4. `YouTubeRequester.addAuthorization` injects `origin: https://www.youtube.com` and `authorization: SAPISIDHASH <ts>_<sha1(ts + SAPISID + origin)>`.
- **Why complexity is High in HampVid:**
  - `InnerTubeClient.kt` (`:65–89`) is currently **stateless** with a shared `ConnectionPool` and `streamingHttpClient` derivative — adding a cookie jar affects connection reuse, cache isolation between anonymous discovery and authenticated calls, and logout races.
  - `app/build.gradle.kts` has **no** `androidx.webkit` (needed to strip `X-Requested-With`) and **no** encrypted cookie store (`EncryptedSharedPreferences` is deprecated, so raw Keystore AES-256-GCM envelope storage would be required).
  - Cookie rotation (`SIDCC`, `__Secure-1PSIDTS`, `__Secure-3PSIDTS`) silently breaks sessions if `Set-Cookie` headers are dropped on non-200 or redirect responses.
  - Conflicts with HampVid's existing two-axis session model in `GoogleAuthManager.kt` (`firebaseUid` vs `hasYouTubeScope`), requiring a **third** independent auth state + Brand Account `X-Goog-PageId` handling + conflict rules with `YouTubeSyncRepository` (`syncMutex`).
  - **Failure modes:** Google blocks embedded WebViews (*"This browser or app may not be secure"*), triggers *"New sign-in on Mac OS"* security emails when spoofing macOS Safari, and invalidates cookies unpredictably with `LOGIN_REQUIRED`.
  - **Blast radius:** 7 existing files modified + ~6 new files/test suites + 1 new Gradle dependency.

#### 4. Watch-History Telemetry (`playbackTracking` / `videostats*`)
- **Verified in SnapTube JADX:** `BaseYoutubeDataAdapter.java:2500` (`trackPlayback`) reads `playbackTracking.videostatsPlaybackUrl`, `:2528` (`trackWatchTime`) reads `videostatsWatchtimeUrl`, invoked by `YoutubePlaybackTracker$doPlaybackTrack$1:56` / `$doWatchTimeTrack$1:60` with `st`/`et` (`"final"` in `o/C8747z42.java:479`).
- **Verified gap in HampVid:** `grep` across `app/src/main/java/` returns **0 matches** for `playbackTracking`, `videostatsPlaybackUrl`, `videostatsWatchtimeUrl`, or `CookieJar`.
- **Why complexity is High:**
  - SnapTube relies on a **split client rule** (`login not support player pot`): authenticated `WEB` requests fetch signed `playbackTracking` URLs while unauthenticated mobile/VR clients fetch media streams—requiring two coordinated `/player` calls per video open (doubling latency and failure surface).
  - Telemetry URLs carry signed query params (`cl`, `ei`, `plid`, `vm`, `of`) tied to a single 16-char `cpn`; mis-matching `cpn`, sending stale `st`/`et` deltas at `2.75×`/`3.0×` playback speed, or missing `state=paused` on seek / `final=1` on release causes YouTube's backend to **silently drop** history writes with HTTP 204 (making bugs hard to diagnose).
  - **Blast radius:** 5 existing files (`PlayerExtractor.kt`, `MediaModels.kt`, `PlayerViewModel.kt`, `HampVidPlaybackHost.kt`, `InnerTubeClient.kt`) + 2 new telemetry modules.
  - **Detailed spec & open questions:** see `docs/YOUTUBE_COOKIE_SYNCBACK_SPEC.md`.

#### 5. PoToken / Integrity Architecture (`getpo_precoded` vs. HampVid's Hybrid BotGuard)
- **SnapTube's hybrid stack:**
  1. Logged-out player PoToken: reads 34,319-byte `assets/youtube/getpo_precoded`, POSTs to `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken` with `UA: GmsCore/250832016`, wraps result into AES-GCM-encrypted `ServiceIntegrityDimensions` using a hardcoded key and `pkgName="com.google.android.youtube"` / hardcoded 32-byte `pkgSignature`. Caches per `visitorData` for `max(5 min, (time ?: 7200) - 1800s)`.
  2. Logged-in player PoToken: **explicitly rejected** (`ExtractException(24, "login not support player pot")`).
  3. Other surfaces (streaming/subtitles): `BaseJsPatchPoTokenProvider` (patches YouTube's `base.js`) and `BotGuardPoTokenProvider` (runs BotGuard JS inside a WebView on API ≥ 24), appending `?pot=<token>` to GoogleVideo/subtitle URLs.
- **HampVid's actual stack (`data/innertube/`):**
  - `HybridPoTokenProvider.kt` (`:9–66`) tries **`WebViewBotGuardPoTokenProvider.kt`** (headless Chromium WebView BotGuard, `shouldInterceptRequest` at `:336–342`, `blockedResponse()` HTTP `403` at `:625–626`) **first**, then falls back to **`AndroidBotGuardPoTokenProvider.kt`** (in-process Mozilla Rhino `1.8.1` VM via `BotGuardRhinoRuntime.kt`).
  - Both share `BotGuardProtocol.kt` (`:20–100`): acquires challenge from `/youtubei/v1/att/get` (fallback: `Waa/Create` with `WAA_REQUEST_KEY`).
  - Combined error reporting emits `"webview: <err> | rhino: <err>"` (`HybridPoTokenProvider.kt:47–50`); `AndroidBotGuardPoTokenProvider` caches `WarmBotGuardSession` keyed by `visitorData` with a `15_000L` ms cooldown (`FAILURE_COOLDOWN_MS`).
  - `CaptionsService.kt:304–305` and `CipherDecipherer.kt:149, 170–231` handle `?pot=` query attachment safely; `CipherDecipherer` drops ciphered/`n`-param URLs when `player.js` cannot be resolved.
  - `InnerTubeClient.kt` skips `learnVisitor()` on `LOGIN_REQUIRED`/`AGE_CHECK_REQUIRED` and triggers `invalidateWebSession(region)` + `onWebSessionInvalidated()` mid-cascade on the first web-like `LOGIN_REQUIRED`.
- **Key trade-offs of the `getpo_precoded` path:**
  - High maintenance fragility: static captured GmsCore protobuf blobs, pinned `GmsCore` version strings, hardcoded package signatures, and AES keys break when Google rotates integrity proto schemas or server checks.
  - Because `player` PoTokens are rejected on logged-in calls (`ExtractException(24, "login not support player pot")`), supporting both logged-in history telemetry and PoToken-backed streaming requires splitting `/player` calls between authenticated and unauthenticated clients.

#### 6. SafeBox Google Login (`GoogleLoginWebViewFragment`)
- **What it actually is:** vault password-reset verification, **not** YouTube login. Injects JS to fill `identifierId`, clicks `identifierNext`, watches for navigation to `myaccount.google.com`, and stores/restores Google cookies in private prefs.
- **Why it does not apply to HampVid:** HampVid has no SafeBox/vault feature, uses official `CredentialManager` (`1.5.0`) + Firebase Auth, and avoids brittle DOM-scraping URL checks (landing on `myaccount.google.com` via redirect or alternate flow can produce false verification).

#### 7. `assets/js/loader.js` Webpack Interception Bundle
- **What it actually is:** 15,350-byte injected webpack script using a `@JavascriptInterface` bridge (`snaptube@`, `evalAllowed`) to scrape video/playlist metadata out of rendered YouTube WebView pages.
- **Technical trade-off vs HampVid:** HampVid's stateless OkHttp `InnerTubeClient` + `BrowseExtractor.kt` + `PlayerExtractor.kt` keeps metadata/feed discovery free of WebView rendering, isolating WebView strictly to `WebViewBotGuardPoTokenProvider`, and fails with typed `InnerTubeCascadeException` diagnostics instead of opaque DOM breakage.

#### 8. Note on Redacted API Keys
- Both keys removed from the SnapTube report—the `key=` on `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken` and YouTube's InnerTube web API keys—are **public first-party client keys** shipped inside Google's own binaries/HTML (identifying project/quota, not user accounts or private server secrets).
- HampVid likewise references the public `WAA_REQUEST_KEY` constant in `BotGuardProtocol.kt:22`. Redacting keys when sharing logs/reports remains good practice.

#### 9. Cipher / `n`-Parameter / `player.js` Pipeline Comparison
- **SnapTube:** bundles `BaseJsPatchPoTokenProvider` (`potoken.b`) patching YouTube's `base.js` alongside native extractor logic.
- **HampVid (`data/innertube/`):** cleanly decomposed across 4 dedicated files:
  - `CipherDecipherer.kt`: facade with `nSolutionCache` (LRU-64, guarded by `nSolutionMutex`), `extractWaaApiKey()`, `getSignatureTimestamp()`, `extractPlayerId()`, and deterministic `decipherForTest()` hook.
  - `PlayerScriptRepository.kt`: fetches and disk-caches YouTube `player.js` (`initDiskCache`).
  - `PlayerJsParser.kt`: parses `sigOps` and `modernSig` descriptor calls.
  - `PlayerJsEvaluator.kt`: applies fast-path `sigOps` directly in Kotlin and falls back to Rhino `1.8.1` (`evaluateRhinoModernCall`) when encountering modern JS transforms.
- **Maintenance difference:** HampVid's isolated parser/evaluator allows offline regression testing against captured `player.js` fixtures without spinning up a WebView or patching assets inside smali.

#### 10. Download Engine, Muxing & Native Libraries
- **SnapTube:** ships native C/C++ media and utility libs (`libvideo_v1`, `libmp3cvt`, `libzstd-jni`, `libmmkv`, `libfastmd5_v1`, `libimagehash`, `libpglarmor`, `libmatrix-hookcommon`/`pthreadhook`, `libbuffer_pgl`, `libfile_lock_pgl`) — larger ABI footprint, native crash surface, closed-source behavior.
- **HampVid (`data/download/`, 11 Kotlin files, zero custom `.so` binaries):**
  - `DownloadStore.kt`: raw `SQLiteOpenHelper` (`hampvid_download_jobs.db`, version 2, WAL enabled, `PRAGMA synchronous=FULL`) with `control(epoch)` fence table, `jobs` table tracking separate `bytes`/`total`/`etag`/`modified` and `audioBytes`/`audioTotal`/`audioEtag`/`audioModified`, `run` lease tokens (`owns(id, run)`), `claimPublication(id)`, and deterministic staging files (`.job-<id>.part`, `.job-<id>.audio.part`, `.job-<id>.processed.part`, `job-<id>-<name>`).
  - `TransferEngine.kt`: HTTP Range resumable transfer engine distinguishing re-extraction errors (`401`, `403`, `404`, `410` → `SourceRequired`) from transient retries (`408`, `425`, `429`, `500..599`).
  - `NativeDownloadService.kt`: `JobService` (`exported="false"`, `BIND_JOB_SERVICE`) orchestrating resumable jobs and avoiding `?pot=` on non-web clients (`:783`).
  - `PlatformAudioProcessor.kt`, `PlatformVideoAudioMuxer.kt`, `MediaValidation.kt`: Android platform `MediaExtractor`/`MediaMuxer` processing and output validation instead of FFmpeg/`libmp3cvt`.

#### 11. Storage & Persistence Topology
| Store | SnapTube | HampVid | Crash / Migration Notes |
|---|---|---|---|
| Library / History / Queue | Prefs + internal DB + `MMKV` | **`HampVidDatabase` (Room v6, `exportSchema = true`)**: `history`, `likes`, `dislikes`, `saves`, `playlists`, `playlist_items`, `subscriptions`, `video_catalog`, `offline_video_extras`, `pending_sync_mutations` | Atomic Room `@Transaction` writes; `history`/`likes`/`dislikes`/`saves` lack `ownerUid`/`source` columns. |
| Download Journal | App DB / MMKV | **`DownloadStore` (SQLite v2, WAL + `synchronous=FULL`)** | Isolated from Room migrations; `run` tokens + `epoch` fence prevent stale-worker overwrites across process death. |
| Preferences | SharedPreferences + MMKV | **`SharedPrefsPlaybackPreferences`** (`PlaybackPreferences.kt`) | Interface-backed with `InMemoryPlaybackPreferences` for JVM tests; stores auth metadata, quality/download caps, hold speed, seek step, controls timeout. |
| Auth Cookies / Tokens | WebView `CookieManager` ↔ serialized cookie list | **`GoogleAuthManager`** in-memory OAuth token (`TOKEN_SOFT_TTL_MS`) + Firebase Auth session | No long-lived Google web session cookies persisted anywhere. |
| Cloud Backup | None (Firebase used for analytics/config `snaptube-eb104.firebaseio.com`) | **Cloud Firestore** (`FirestoreLibraryRepository.kt`, named DB via `R.string.firestore_database_id`) | Owner-scoped under `/users/{userId}` with strict `firestore.rules` (see §13). |

#### 12. Concurrency, Session Generation & Fault Isolation
- **Session fencing (`GoogleAuthManager.kt`):** `sessionGeneration: AtomicLong`, `sessionLock`, `tokenRefreshMutex`, `startupRefreshMutex` ensure an in-flight `replayPendingMutations()` or `syncAll()` from Session A cannot mutate Room after sign-out or switch to Session B (`if (startGen != authManager.currentSessionGeneration()) return`).
- **Sync serialization (`YouTubeSyncRepository.kt`):** `syncMutex` guards `syncAll()` and `pushLocalPlaylistToYouTube()`; `replayPendingMutations()` (`:294–360`) handles `subscriptionDuplicate` gracefully by fetching the existing `subscriptionId` and merging locally, treats `404` on unsubscribe as already deleted, and isolates permission errors (`403`) vs retryable errors (`429`/`5xx`).
- **BotGuard isolation (`AndroidBotGuardPoTokenProvider.kt`):** `sessionMutex` prevents thundering-herd VM creation; `FAILURE_COOLDOWN_MS = 15_000L` caps retry storms.
- **Discovery diagnostics (`InnerTubeClient.kt:33–55`):** `InnerTubeCascadeException` records per-client failure tuples `(client, playabilityStatus/HTTP code, message)` across the entire 8-client fallback chain instead of opaque `ExtractException(24)` errors.

#### 13. Firestore Schema, `firestore.rules` & Write-Cost Reality Check
- **`FirestoreLibraryRepository.kt` (11 public `suspend fun` methods):** `upsertUserProfile`, `upsertLibraryItemProgress`, `setVideoLiked`, `setVideoDisliked`, `setVideoSaved`, `upsertPlaylist`, `deletePlaylist`, `upsertSubscription`, `deleteSubscription`, `clearAllCloudDataForUser`, `pushLocalSnapshotToCloud`.
- **`firestore.rules` (213 lines, deny-by-default):**
  - Strict owner isolation (`request.auth.uid == userId`), `isValidId` (`^[a-zA-Z0-9_\-]+$`, 1–128 chars; enforced via `FirestoreDocIds.safeDocId`), no `users` collection `list` (`allow list: if false`).
  - **Field allowlists & immutability:** `libraryItems/{videoId}` enforces exact `affectedKeys().hasOnly(...)` combinations on update (`title`, `channel`, `thumbnail`, `watchProgress`, `lastWatchedAtMs`, `updatedAt`, etc.) and locks `userId`, `videoId`, and `createdAt` immutable. `playlists/{playlistId}` caps `videoIds.size() <= 200`. All timestamps checked against `<= request.time`.
- **Write-cost & offline implication:**
  - `upsertLibraryItemProgress()` (`:189–243`) currently runs a `db.runTransaction` every 10s of playback = **1 document read + 1 write per heartbeat** (6 reads + 6 writes/minute/viewer), AND transactions **fail immediately offline** (unlike queued non-transactional writes or batched flush on pause/seek/stop).
  - Any future `SetOptions.mergeFields` optimization must still supply every required field from `allow create` (`userId`, `videoId`, `title`, `channel`, `thumbnail`, `liked`, `saved`, `watchProgress`, `lastWatchedAtMs`, `createdAt`, `updatedAt`) when a document might not yet exist, or `firestore.rules` will reject it with `PERMISSION_DENIED`.

#### 14. Binary Footprint, Memory & Runtime Surface
- **SnapTube:** 28.2 MB APK, 5 dex files, ~17,256 classes, Tencent Matrix native hook libs (`libmatrix-hookcommon`/`pthreadhook`), MMKV, 6+ ad monetization SDKs, multiple WebView hosts (`YTWebViewSignInPluginImpl`, `GoogleLoginWebViewFragment`, `VideoWebViewFragment`, `BotGuardPoTokenProvider`).
- **HampVid:** Single-module Kotlin/Compose/Media3 app, R8-minified in release builds (`.github/workflows/release.yml`), zero ad/analytics SDKs, zero custom `.so` binaries, one foreground `MediaSessionService` (`HampVidPlaybackService.kt`), and WebView isolated exclusively to `WebViewBotGuardPoTokenProvider` (with Rhino `1.8.1` fallback).

#### 15. Error & Status-Code Taxonomy Across HampVid
| Signal / Code | Where Handled | HampVid Behavior |
|---|---|---|
| `HTTP 401/403/404/410` (CDN) | `TransferEngine.kt:92`, `NativeDownloadService.kt:143, 287` | Throws `SourceRequired(code)` to trigger fresh URL/client re-extraction (never blindly retries dead signed URLs). |
| `HTTP 403` (missing/bad `pot`) | `NativeDownloadService.kt:779`, `PlayerTrackAndRecoveryController.kt:684, 703` | Avoids web PoTokens on non-web clients; detects expired URL `403` and excludes failing `clientName` on retry. |
| `HTTP 408/425/429/500..599` | `TransferEngine.kt:93`, `SponsorBlockClient.kt:90`, `YouTubeSyncRepository.kt:419` | Marked transient/retryable; SponsorBlock avoids caching empty results on `429`/`5xx`. |
| `quotaExceeded` / `dailyLimitExceeded` | `YouTubeAccountApi.kt:671`, `AppErrorMapper.kt:248, 492` | Surfaces structured quota-exceeded `UserFacingError`. |
| `subscriptionDuplicate` | `YouTubeSyncRepository.kt:324, 546`, `AppErrorMapper.kt:500` | Fetches existing `subscriptionId` and reconciles Room without failing sync. |
| `channelNotFound` / `404` | `YouTubeSyncRepository.kt:320` | Stops retrying missing channel; treats `404` on unsubscribe as success. |
| `LOGIN_REQUIRED` / `AGE_CHECK_REQUIRED` | `PlayerExtractor.kt:283, 429`, `InnerTubeClient.kt:497, 572`, `AppErrorMapper.kt:426–434` | Avoids poisoning `visitorData`, refreshes `WEB_FAMILY` + PoTokens mid-cascade, and maps structured verification/age-gate errors. |
| `HTTP 403` (WebView sub-resource) | `WebViewBotGuardPoTokenProvider.kt:336–342, 625–626` | Intentionally blocks unrelated network requests inside headless BotGuard WebView. |

#### 16. CI, Signing & Supply-Chain Comparison
- **SnapTube:** `CN=wandoujia`, `SHA1withRSA` + 1024-bit RSA (both flagged weak by `keytool`), `META-INF/DEAMON2.RSA/.SF`, valid 2010–2060, hardcoded `http://staging.api.snaptube.app/...`.
- **HampVid:**
  - `.github/workflows/android.yml` (358 lines): Temurin JDK 17, `debug.keystore.base64` restore (or ephemeral 2048-bit RSA debug cert fallback), `GOOGLE_SERVICES_JSON_BASE64` decode + JSON validation, cached Robolectric SDK 35 artifacts verified via SHA-512 checksum, runs `:app:testDebugUnitTest` + Android Lint.
  - `.github/workflows/release.yml` (355 lines): strict semver tag validation (`vMAJOR.MINOR.PATCH`, deterministic `major*10000 + minor*100 + patch` `versionCode`), fails fast if any of the 5 release/Firebase secrets are missing, R8-minified release build signed via `apksigner` using `RELEASE_KEYSTORE_BASE64`.

#### 17. Network Endpoint & Egress Audit (Verified via `grep` across `app/src/main/java/`)
- **SnapTube (Part A §8):** `snaptubeapp.com`, `api.snaptube.app`, `staging.api.snaptube.app`, `dl-master.snaptube.app`, `mp.getsnap.link`, `api-event.falconnet.app`, `config.ad.falconnet.app`, `*.thejeu.com`, `dl-st.mb-cdn.com`, `d3rxegl586f1ks.cloudfront.net`, `snaptube-eb104.firebaseio.com`, plus ad SDK endpoints.
- **HampVid (all hardcoded HTTP/HTTPS origins in `app/src/main/java/`):**
  - `https://www.youtube.com` (InnerTube API + watch/bootstrap)
  - `https://m.youtube.com` (`MWEB` origin/referer)
  - `https://i.ytimg.com` (thumbnails)
  - `https://suggestqueries-clients6.youtube.com` (search autocomplete)
  - `https://www.googleapis.com` (YouTube Data API v3 + OAuth userinfo)
  - `https://jnn-pa.googleapis.com` (BotGuard/WAA challenge/integrity endpoint)
  - `https://sponsor.ajay.app` (SponsorBlock skip segments, opt-in)
  - `https://api.github.com` & `https://github.com` (in-app release update check)
  - *(Plus dynamic signed `googlevideo.com` CDN streams returned by InnerTube and Google/Firebase SDK endpoints for Auth & Firestore.)*
- **Zero** HTTP cleartext origins anywhere in HampVid source code.

#### 18. Testability & Verification Surface
- **SnapTube:** logic spread across smali/obfuscated classes (`o/C7310sb`), static binary assets (`getpo_precoded`), WebView DOM hooks (`loader.js`), and ad SDKs — hard to verify deterministically offline.
- **HampVid (42 JVM/Robolectric test files under `app/src/test/java/`):**
  - **Account/Cloud:** `Phase3SyncTest`, `YouTubeAccountSyncTest`, `CloudSyncAndUiTest`, `Phase4HistoryQueueAndIsolationTest`, `DislikePersistenceTest`.
  - **Downloads:** `DownloadPhase1FoundationTest`, `DownloadPhase1Test`, `DownloadPhase2ComposerTest`, `DownloadsHubLogicTest`, `TransferAndStoreTest`, `Phase5ControlsAndBackupTest`.
  - **InnerTube/PoToken:** `Batch2PoTokenAndSyncTest`, `BrowseExtractorMetadataTest`, `CaptionsAndPlaybackLogicTest`, `PlaybackExtractionPipelineTest`, `PlaybackReliabilityFixesTest`, `YouTubeRepositoryDiscoveryTest`.
  - **Domain/Error:** `AppErrorMapperTest`, `MediaSelectionTest`, `Phase2ResilienceTest`.
  - **Player/UI/Nav/Shorts/Settings/Theme:** `AuditFixesQueueTest`, `AuditFixesFeedTest`, `Batch1AuditFixesTest`, `Batch3SyncUiTest`, `DeepAuditFixesTest`, `FloatingMiniPlayerMathTest`, `HampBrandMarkLaunchTest`, `Phase3CommentsAndLibraryTest`, `Phase3PlaybackTest`, `Phase4OfflineAndExportTest`, `Phase4PreferencesTest`, `Phase4StructuredErrorTest`, `Phase5EnhancementsTest`, `Phase5ShortsTest`, `Phase6ThemeModeTest`, `Phase7FeaturesTest`, `Phase8SponsorBlockTest`, `Phase9AboutUpdateTest`, `PlayerGestureUtilsTest`, `PlayerPipAndBackgroundTest`, `PlayerQueueLogicTest`, `SettingsGraphNavigationTest`.
  - **Additional gates:** opt-in live probes (`-Dhampvid.liveTests=true`) and Firestore emulator rules suite (`firebase emulators:exec --only firestore "node --test firestore.test.js"`).

---

## Part C — Product & UX Requirements Summary

- **Top bar & gestures:** top-left `⌄` dedicated solely to minimizing (no duplicate PiP icon); fixed-width opposite-side Brightness/Volume HUDs; widened `25%–75%` center vertical swipe column.
- **Split minimization:** Video → `FloatingMiniPlayer` (in-app) / OS PiP (background); Audio-only → stays on watch screen when toggled, docks full-width `MiniPlayerBar` only on minimize/exit, background via media notification (no PiP).
- **Speed sheet:** continuous slider `0.25×–3.0×` + `−`/`+` + 1 row of 5 chips (`0.25`, `1.0 Normal`, `1.25`, `1.5`, `2.0`).
- **Chapters & Comments:** compact Current Chapter card opening vertical `Chapters` sheet; Comments preview card opening bottom sheet (`Top`/`Newest` + threaded replies).
- **Options menu (`⋯`):** no casting (`Play on different device`), no dead-end items.
- **Library:** distinct Signed-In vs Local layouts, stacked 16:9 playlist covers + corner badges, History search/date grouping.
- **Fullscreen `"More videos"`:** horizontal carousel via center swipe-up or bottom-right pill; swipe-down dismisses first.
- **Shorts:** 2-column grid opening into a vertical pager player.
