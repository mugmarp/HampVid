# SnapTube 7.70.1 APK Analysis & Deep Technical Mapping to HampVid

> **Scope:** Part A preserves the full SnapTube 7.70.1 APK analysis verbatim. Part B maps every subsystem directly onto **HampVid's real codebase**—complexity, failure modes, exact existing files that would be affected, and new files/dependencies that would be required (for technical understanding only; excluded anti-bot/integrity/embedded-login mechanisms are **not** being implemented). Part C preserves the user-provided context notes and screenshot observations.

---

## Part A — SnapTube 7.70.1 APK Analysis (Verbatim)

### 1. What this is

- **Package:** `com.snaptube.premium` · versionName `7.70.1.77075001` (code `77075001`) · minSdk 21, target/compileSdk 36
- **APK:** 28.2 MB, 5 dex files, ~17,256 classes; apktool 3.0.3 output; channel marker `assets/channel.mf` = `tube_snaptubecom`
- **Nature:** a premium video/audio downloader (YouTube, TikTok, Instagram, Facebook, etc.) with a bundled "SafeBox" vault/cleaner, heavy ad monetization SDKs (ByteDance/Pangle, Mintegral, InMobi, Vungle, MoPub, PubNative), analytics (SensorsData, Firebase, AppsFlyer-style referrers), and its own YouTube extractor/player stack.

A full jadx decompile was generated at `/tmp/opencode/snaptube-jadx/sources` (159 decompile errors, but class coverage is complete); smali remains the source of truth for exact branches.

### 2. Overall verdict (short version)

**Not a classic credential-stealer.** I found no code that sends Google passwords, Google cookies, or OAuth tokens to SnapTube/C2 servers. The Google login flows stay inside the app's own WebView cookie store, and Google account sign-in is not integrated via any real `GoogleSignIn`/OAuth client.

**But it is high-risk / ToS-hostile software.** The main red flags are:

1. Deliberate YouTube anti-bot circumvention (client/UA spoofing, private Innertube clients, replayed GmsCore PoToken request, BotGuard/base.js WebView token minting).
2. Forbidden embedded Google login in WebViews (YouTube login + SafeBox identity verification with JS email autofill).
3. Aggressive permissions and exported components that leak device identifiers/referrers to any app.
4. Global cleartext HTTP permitted.
5. Weak signing key (`CN=wandoujia`, SHA1withRSA, 1024-bit RSA) — an anomaly worth verifying against the official build.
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

The file is purely your grep output, in three blocks.

#### 4a. `Macintosh|Safari|accounts\.google\.com` (lines 1–141)

- **Spoofed User-Agents everywhere.** SnapTube's YouTube engine defines many fake client profiles in `com/snaptube/dataadapter/youtube/UserAgents.smali` and `com/snaptube/extractor/pluginlib/youtube/ClientConfig$*.smali`:
  - `UserAgents.DESKTOP` → Mac Chrome 154
  - `UserAgents.IPHONE` → iPhone OS 11_0 Safari
  - `UserAgents.MAC` → Mac OS X 10_6_1 Chrome/82
  - `ClientConfig` variants impersonate `ANDROID_API 21.26.364`, `ANDROID_CREATOR 24.30.100`, `ANDROID_MUSIC 7.11.50`, `ANDROID_PRODUCER 0.111.1`, `ANDROID_TESTSUITE 1.9`, `ANDROID_VR 1.65.10/1.71.26`, `IOS_API 21.26.4`, `IOS_CREATOR`, `IOS_MUSIC`, `IOS_PRODUCER`, `DESKTOP WEB 2.20260708.00.00`, `MWEB 2.20260708.05.00`, `TV_SAMSUNG`, `TV_SIMPLY`, `WEB_SAFARI`, `WEB_EMBEDDED`, `ONESIE_*`.
  - This is deliberate client/UA spoofing to make SnapTube's requests look like official YouTube apps/browsers.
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

You ran `ls -la assets/js/ assets/youtube/ and grep ...` with a stray `and`, which failed; the subsequent listing showed only two files: `assets/js/loader.js` (15,350 B) and `assets/youtube/getpo_precoded` (34,319 B). Those two turned out to be the most interesting assets.

### 5. YouTube login and request signing

- `YTWebViewSignInPluginImpl` opens `https://m.youtube.com/signin`, `/logout`, or `accounts.google.com/AccountChooser?...service=youtube&continue=http://m.youtube.com/signin...` in a WebView.
- `YTLoginUtils` considers the user logged in if the `https://youtube.com` cookie jar has `LOGIN_INFO` longer than 10 chars; it checks/clears only `YTC, GPS, VISITOR_INFO1_LIVE, PREF, LOGIN_INFO`.
- `YouTubeCookieJar` bridges WebView `CookieManager` ↔ OkHttp cookie jar: copies WebView cookies into the jar, strips selected `PREF` params (default `app=m`), persists the modified cookie list, and writes cookies back. `SessionStore.isYoutubeLogin()` checks `LOGIN_INFO`; `parseCookieStr()` builds the Cookie header.
- When logged in, `YouTubeRequester.addAuthorization` adds `origin: https://www.youtube.com` and `authorization: SAPISIDHASH <ts>_<HashUtil.hash(SAPISID, ts)>` — the standard web-client SAPISIDHASH scheme, using the SAPISID cookie obtained from the embedded WebView login.

**Assessment:** this is cookie-based YouTube web login reused for Innertube calls. Cookies stay in app-private storage. It violates Google's embedded-WebView login policy/ToS, and `SAPISIDHASH` generation means the app can act as the user's YouTube web session, but there is no evidence of cookies/passwords being shipped to SnapTube servers in the code I inspected.

### 6. PoToken / integrity bypass — the most notable finding

`assets/youtube/getpo_precoded` is a 34,319-byte protobuf: field 1 = `1`, field 2 = 34,279-byte base64 of a 25,709-byte protobuf (a pre-recorded GmsCore request), field 3 = 32 bytes. It is consumed by `smali_classes4/o/sb.smali` → jadx `o/C7310sb.java`:

- `c(Context)` reads `assets/youtube/getpo_precoded` and POSTs it to
  `https://deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken?alt=proto&key="removed API"`
  with `content-type: application/x-protobuf` and `user-agent: GmsCore/250832016`, then decodes `PotResponse`. Errors are mapped to `pot_asset_missing`, `invalid_response`, etc.
- `a(visitorData, PotResponse)` packages a `PotDescriptor(time=26, input=visitorData, pkgName="com.google.android.youtube", pkgSignature=<hardcoded 32-byte value>, token=potResponse.desc)`, AES-GCM encrypts it with a hardcoded key, prefixes 5 hardcoded bytes, and wraps it as `ServiceIntegrityDimensions.Container.Content(encryptData, tokenData=potResponse.backup)`.
- `Parser.addPlayerPoToken` (in `com/snaptube/extractor/pluginlib/youtube/Parser.java`) rejects player PoToken for logged-in sessions (`ExtractException(24, "login not support player pot")`) and for logged-out uses the cached `C7310sb` result keyed by `visitorData` with a `max(5 min, (time or 7200) - 1800s)` expiry, injecting `context.client.visitorData` and `serviceIntegrityDimensions.poToken` into the player request.
- For other surfaces, `BaseJsPatchPoTokenProvider` (`potoken.b`, patches YouTube's `base.js`) and `BotGuardPoTokenProvider` (`potoken.c`, runs BotGuard JS in WebView) mint tokens on-device for API ≥ 24; below 24 it falls back to `GE0.a`. `AbstractC5899m71.B()` returns persisted `youtube_po_token`/`youtube_visitor_data` prefs (default ~5-day expiry); `addPoToken` appends `?pot=<token>` to GoogleVideo URLs/subtitles.

**Assessment:** this is a deliberate reimplementation of YouTube's GmsCore integrity/PoToken mechanism, including **replaying a hardcoded/captured GmsCore request** and local BotGuard/base.js execution to defeat YouTube's bot checks. It's clearly against YouTube ToS, fragile (tokens/keys/APKs rotate), and explains why the app spoofs so many official clients. The hardcoded AES key / pre-recorded blob are not user secrets, but they are an anti-abuse bypass.

### 7. SafeBox "Google login" (vault identity verification)

`com/dayuwuxian/safebox/ui/login/GoogleLoginWebViewFragment` is not a SnapTube account login. It is used for SafeBox password-reset/identity verification (`key_security_email`, `key_old_cookie`; events like `locked_page_forget_verify`, `click_vault_setting_set_email_verify`). It loads `https://accounts.google.com/signin/v2/identifier?`, injects JS on page finished to fill `identifierId` with the saved email and click `identifierNext`, and on page start detects `https://myaccount.google.com`, stops loading, treats it as verified, and finishes. `B1()` clears/saves Google cookies; `D1()` restores the old cookie on failure.

**Assessment:** the actual Google password is typed into the real Google page; SnapTube only autofills the email and checks that navigation reached `myaccount.google.com`. I found no exfiltration of the password or Google cookies. However, this is still a forbidden embedded-Google-login pattern with JS DOM manipulation, and it stores the user's Google email/cookies in app-private prefs. It is brittle and security-questionable (it can be fooled if the WebView lands on `myaccount.google.com` in unexpected ways), but not credential theft as written.

### 8. Other notable assets / behavior

- `assets/js/loader.js`: webpack bundle injected into SnapTube's YouTube WebView to intercept page video/playlist data (`youtube-intercept-video`, `youtube-intercept-playlist`, `sendYouTubePlaylist`, bridge name `snaptube@`, `evalAllowed`). Used for in-app YouTube download/playback.
- Hardcoded Google API keys (Innertube web keys etc.): *(redacted by user)*
- Backend/telemetry domains: `snaptubeapp.com`, `api.snaptube.app`, `staging.api.snaptube.app`, `dl-master.snaptube.app`, `mp.getsnap.link`, `api-event.falconnet.app`, `config.ad.falconnet.app`, `*.thejeu.com`, `dl-st.mb-cdn.com`, `d3rxegl586f1ks.cloudfront.net`, `snaptube-eb104.firebaseio.com`.
- `assets/ad_block_host` (38 KB host blocklist), `full_sites.json` (supported site list), `lang.pack`, `toolbar/model.tbv` (2.5 MB toolbar model).
- Native libs: media/utility libs (`libvideo_v1`, `libmp3cvt`, `libmatrix-hookcommon`/`pthreadhook` Tencent Matrix, `libmmkv`, `libpglarmor`, `libfastmd5_v1`, `libimagehash`, `libzstd-jni`, `libcrashlytics`, `libbuffer_pgl`, `libfile_lock_pgl`).

### 9. Bottom line

| Area | Finding |
|---|---|
| Credential theft / exfiltration | **No evidence found.** Passwords/cookies are not sent to SnapTube servers in inspected code. |
| Unsafe Google login | **Yes** — embedded WebView Google login for YouTube and SafeBox; SafeBox autofills email via JS. ToS violation; trust depends on WebView integrity. |
| YouTube anti-bot bypass | **Yes, explicit** — spoofed clients/UAs, replayed GmsCore `getPoIntegrityToken` blob, BotGuard/base.js PoToken generation, `pot=` injection. |
| Privacy/tracking | **High** — many ad/analytics SDKs, package queries, UDID/referrer exported providers readable by any app. |
| Network security | **Weak** — cleartext HTTP allowed app-wide; hardcoded staging HTTP endpoints. |
| App hardening / signing | **Weak** — SHA1/RSA-1024 `CN=wandoujia` cert; large exported surface; many dangerous permissions. |

---

## Part B — Technical Mapping to HampVid (Complexity, Affected Files & Added Files)

Verified against HampVid's current repo (`okhttp 4.12.0`, `mozilla-rhino 1.8.1`, `credentials 1.5.0`, **no** `androidx.webkit`, **no** `security-crypto`, **no** `playbackTracking`/`CookieJar` anywhere in `app/src/main/java/`).

### Summary Complexity & File-Impact Matrix

| # | SnapTube Subsystem | Complexity (If Added to HampVid) | Existing HampVid Files That Would Be Affected | New Files / Dependencies That Would Be Added | HampVid Status |
|---|---|---|---|---|---|
| 1 | **Manifest, cleartext, UDID providers, ad SDKs, weak signing** | N/A (Regression) | `AndroidManifest.xml`, `app/build.gradle.kts`, `gradle/libs.versions.toml` | `network_security_config.xml`, 2 exported `ContentProvider`s, ad SDK artifacts | **Excluded** — HampVid has 8 permissions, HTTPS-only, 1 exported `MediaSessionService`, zero trackers. |
| 2 | **18+ Client / UA Spoofing Matrix** (`UserAgents.smali`, `ClientConfig$*.smali`) | Low–Medium (High maintenance churn) | `data/innertube/InnerTubeConstants.kt`, `data/innertube/PlayerExtractor.kt` (`:120–127`), `data/download/NativeDownloadService.kt` (`:747, 783`) | None (client registry expansion only) | **Already covered** by HampVid's 8 profiles (`ANDROID_VR`, `VISIONOS`, `MWEB`, `TVHTML5`, `IOS`, `ANDROID`, `WEB_SAFARI`, `WEB`). |
| 3 | **Embedded WebView YouTube Login + Cookie Jar + `SAPISIDHASH`** (`YTWebViewSignInPluginImpl`, `YTLoginUtils`, `YouTubeCookieJar`, `SessionStore`, `YouTubeRequester`) | **High** | `gradle/libs.versions.toml`, `app/build.gradle.kts`, `data/innertube/InnerTubeClient.kt` (currently stateless OkHttp `4.12.0`), `data/account/GoogleAuthManager.kt`, `data/account/YouTubeSyncRepository.kt`, `ui/settings/SettingsAccountScreen.kt`, `ui/profile/ProfileScreen.kt` | `androidx.webkit` dep; encrypted cookie store (Keystore AES-256-GCM); OkHttp rotating `CookieJar`; `SAPISIDHASH` signer; ephemeral WebView login screen; disconnect/wipe handler; unit tests | **Excluded** — ToS/Google embedded-WebView login violation + broad session risk + Google *"not secure"* login blocks. |
| 4 | **Playback Telemetry Write-Back** (`videostatsPlaybackUrl` / `videostatsWatchtimeUrl` + `cpn` + `state=playing/paused/final`) | **High** | `data/innertube/PlayerExtractor.kt` (currently **0** `playbackTracking` matches), `domain/MediaModels.kt`, `ui/player/PlayerViewModel.kt`, `playback/HampVidPlaybackHost.kt`, `data/innertube/InnerTubeClient.kt` | `PlaybackTrackingUrls` parser; telemetry scheduler (`cpn` lock, seek/pause/flush, `3.0×` speed delta guard, cookie-rotation capture, `state=paused` & `final=1` lifecycle hooks) | **Excluded** (cookie-backed YouTube endpoint); HampVid tracks watch history in Room + Firestore instead. |
| 5 | **PoToken / GmsCore Integrity Replay** (`assets/youtube/getpo_precoded`, `o/C7310sb`, `deviceintegritytokens-pa.googleapis.com`, `BaseJsPatchPoTokenProvider`, `BotGuardPoTokenProvider`) | **Very High** (High rotation fragility) | `data/innertube/PoTokenProvider.kt`, `data/innertube/AndroidBotGuardPoTokenProvider.kt`, `data/innertube/BotGuardProtocol.kt`, `data/innertube/PlayerExtractor.kt`, `data/captions/CaptionsService.kt` (`:296–305`) | Pre-recorded protobuf asset (`getpo_precoded`), protobuf wire decoder, forged descriptor/AES-GCM wrapper, WebView BotGuard/base.js runner (replacing zero-WebView Rhino) | **Excluded** — GmsCore attestation replay / descriptor forgery. HampVid already runs in-process Mozilla Rhino (`1.8.1`) via `BotGuardRhinoRuntime`. |
| 6 | **SafeBox Embedded Google Login + JS Email Autofill** (`GoogleLoginWebViewFragment`) | Medium (High policy/security risk) | `ui/settings/` (if vault existed), `data/account/GoogleAuthManager.kt` | Vault auth WebView screen, JS DOM injection handler, cookie restore prefs | **Excluded / N/A** — HampVid has no SafeBox vault and uses `CredentialManager` (`1.5.0`). |
| 7 | **WebView Page/Playlist Interception Bundle** (`assets/js/loader.js`, `snaptube@` bridge) | **High** | `data/innertube/BrowseExtractor.kt`, `data/innertube/PlayerExtractor.kt`, `data/YouTubeRepository.kt` | `assets/js/loader.js` webpack bundle, hidden WebView host, `@JavascriptInterface` bridge | **Excluded / Unnecessary** — HampVid parses InnerTube JSON directly over stateless OkHttp with zero WebView renderer overhead. |
| 8 | **Redacted API Keys** | N/A | `data/innertube/BotGuardProtocol.kt:22` (`WAA_REQUEST_KEY`) | None | Public first-party Google client identifiers, not user credentials or private secrets. |

### Subsystem-by-Subsystem Technical Deep Dive

#### 1. Manifest, Network Security & Attack Surface
- **SnapTube:** 8+ high-risk permissions (`REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `KILL_BACKGROUND_PROCESSES`, `GET_INSTALLED_APPS`, `REQUEST_DELETE_PACKAGES`), global `usesCleartextTraffic="true"`, ~35 exported components, 2 exported unpermissioned UDID/referrer `ContentProvider`s, SHA1withRSA 1024-bit cert, and 6+ ad SDKs.
- **HampVid (`app/src/main/AndroidManifest.xml`, 68 lines):** exactly 8 minimal permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`, `RUN_USER_INITIATED_JOBS`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`), `allowBackup="false"`, HTTPS-only (no `usesCleartextTraffic`), 1 exported service (`HampVidPlaybackService` for `MediaSessionService`), `NativeDownloadService` / `DownloadControlReceiver` / `FileProvider` all `exported="false"`.
- **Technical takeaway:** Copying any of SnapTube's manifest, cleartext, tracking, or provider surface would be a pure security regression with zero benefit for HampVid.

#### 2. InnerTube Client Matrix & Header Discipline
- **SnapTube:** maintains 18+ client configs and multiple fake `UserAgents.smali` strings (`Mac Chrome 154`, `iPhone OS 11_0`, `Mac OS X 10_6_1 Chrome/82`, `ANDROID_CREATOR`, `ANDROID_TESTSUITE`, `ONESIE_*`, etc.).
- **HampVid (`InnerTubeConstants.kt`, `PlayerExtractor.kt:120–127`):** maintains 8 ordered configs (`ANDROID_VR`, `VISIONOS`, `MWEB`, `TVHTML5`, `IOS`, `ANDROID`, `WEB_SAFARI`, `WEB`) with `SecureRandom` 16-char `generateCpn()`.
- **Existing safeguard (`NativeDownloadService.kt:747, 783`):** explicitly gates `?pot=` query injection to `WEB_CLIENT_TAGS` (`WEB`, `MWEB`, `WEB_EMBEDDED_PLAYER`, `WEB_REMIX`, `TVHTML5`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`), preventing CDN HTTP 403s on `ANDROID_VR`/`IOS`/`ANDROID` signed URLs.
- **Complexity if expanded:** Low to add configs, **high ongoing breakage** because YouTube frequently deprecates client versions (e.g. `ANDROID_CREATOR` / `ANDROID_TESTSUITE`) and changes format gating per client.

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
- **Verified gap in HampVid:** `grep` across `app/src/main/java/` returns **0 matches** for `playbackTracking`, `videostatsPlaybackUrl`, `videostatsWatchtimeUrl`, or `CookieJar`.
- **Why complexity is High:**
  - SnapTube relies on a **split client rule** (`login not support player pot`): authenticated `WEB` requests fetch signed `playbackTracking` URLs while unauthenticated mobile/VR clients fetch media streams—requiring two coordinated `/player` calls per video open (doubling latency and failure surface).
  - Telemetry URLs carry signed query params (`cl`, `ei`, `plid`, `vm`, `of`) tied to a single 16-char `cpn`; mis-matching `cpn`, attaching `SAPISIDHASH` to `s.youtube.com`, sending stale `st`/`et` deltas at `2.75×`/`3.0×` playback speed, or missing `state=paused` on seek / `final=1` on release causes YouTube's backend to **silently drop** history writes with HTTP 204 (making bugs hard to diagnose).
  - **Blast radius:** 5 existing files (`PlayerExtractor.kt`, `MediaModels.kt`, `PlayerViewModel.kt`, `HampVidPlaybackHost.kt`, `InnerTubeClient.kt`) + 2 new telemetry modules.

#### 5. PoToken / Integrity Architecture (`getpo_precoded` vs. HampVid's Rhino VM)
- **SnapTube's hybrid stack:**
  1. Logged-out player PoToken: reads 34,319-byte `assets/youtube/getpo_precoded`, POSTs to `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken` with `UA: GmsCore/250832016`, wraps result into AES-GCM-encrypted `ServiceIntegrityDimensions` using a hardcoded key and `pkgName="com.google.android.youtube"` / hardcoded 32-byte `pkgSignature`. Caches per `visitorData` for `max(5 min, (time ?: 7200) - 1800s)`.
  2. Logged-in player PoToken: **explicitly rejected** (`ExtractException(24, "login not support player pot")`).
  3. Other surfaces (streaming/subtitles): `BaseJsPatchPoTokenProvider` (patches YouTube's `base.js`) and `BotGuardPoTokenProvider` (runs BotGuard JS inside a WebView on API ≥ 24), appending `?pot=<token>` to GoogleVideo/subtitle URLs.
- **HampVid's actual stack:**
  - `AndroidBotGuardPoTokenProvider.kt` (`:14–120`) + `BotGuardProtocol.kt` (`:20–100`) run an **in-process Mozilla Rhino `1.8.1` VM** (`BotGuardRhinoRuntime`) against `/youtubei/v1/att/get` (fallback: `Waa/Create`).
  - Zero Chromium/WebView process overhead (saves tens of MB of RAM and avoids WebView renderer crashes/double-logging playback).
  - Caches `WarmBotGuardSession` keyed by `visitorData` with a `15_000L` ms cooldown (`FAILURE_COOLDOWN_MS`).
  - `CaptionsService.kt:296–305` and `CipherDecipherer.kt:154–228` already handle `?pot=` query attachment safely.
- **Why adopting SnapTube's `getpo_precoded` path would hurt HampVid:**
  - Very high fragility: static captured GmsCore protobuf blobs, spoofed `GmsCore` version strings, hardcoded package signatures, and AES keys break whenever Google rotates integrity proto schemas or backend checks.
  - Also constitutes an explicit GmsCore attestation/integrity bypass.

#### 6. SafeBox Google Login (`GoogleLoginWebViewFragment`)
- **What it actually is:** vault password-reset verification, **not** YouTube login. Injects JS to fill `identifierId`, clicks `identifierNext`, watches for navigation to `myaccount.google.com`, and stores/restores Google cookies in private prefs.
- **Why it does not apply to HampVid:** HampVid has no SafeBox/vault feature, uses official `CredentialManager` (`1.5.0`) + Firebase Auth, and avoids brittle DOM-scraping URL checks (landing on `myaccount.google.com` via redirect or alternate flow can produce false verification).

#### 7. `assets/js/loader.js` Webpack Interception Bundle
- **What it actually is:** 15,350-byte injected webpack script using a `@JavascriptInterface` bridge (`snaptube@`, `evalAllowed`) to scrape video/playlist metadata out of rendered YouTube WebView pages.
- **Technical trade-off vs HampVid:** HampVid's stateless OkHttp `InnerTubeClient` + `BrowseExtractor.kt` + `PlayerExtractor.kt` avoids spawning a WebView renderer for discovery, keeps memory low, and fails cleanly with typed `InnerTubeCascadeException` diagnostics instead of opaque DOM breakage.

#### 8. Note on Redacted API Keys
- Both keys removed from the SnapTube report—the `key=` on `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken` and YouTube's InnerTube web API keys—are **public first-party client keys** shipped inside Google's own binaries/HTML (identifying project/quota, not user accounts or private server secrets).
- HampVid likewise references the public `WAA_REQUEST_KEY` constant in `BotGuardProtocol.kt:22`. Redacting keys when sharing logs/reports remains good practice.

---

## Part C — User-Provided Notes & Screenshot Snapshot

### Live Library Snapshot (From Attached Screenshots)
- **Account:** `Mark Paul` (`markpaulmu@gmail.com`)
- **Counters:** `17` History · `496` Liked · `0` Saved · `364` Subscriptions · `22` Playlists
- **Visible playlists:** `later`, `Africa-tech-innovation`, `political`, `Songs`, `Real solutions`, `Scams in UG`, `AI skills`, `Biblia`, `Temp`, `Islamphobia` (do not alter/rename).
- **Settings snapshot:** `0.0 MB offline · 17 watched`, `364 channels · 1 new`, Appearance `Dark`, SponsorBlock `Markers only · 6 categories`, `v1.0.0`.
- **Bugs seen in screenshots & already resolved in Phase 1:** floating miniplayer overlapping bottom nav bar (`Library` tab), `X` remove buttons on `Liked` rows, duplicate red sync spinner over playlist row 1 (`later`), duplicate PiP icon on watch screen, and redundant `Save` + `List` buttons.

### Core UX Requirements Captured From User Feedback
- **Top-left `⌄`** solely for minimizing; remove duplicate PiP icons; opposite-side Brightness/Volume HUD gauges with fixed width (no widening to `100%`); widened `25%–75%` center vertical swipe column.
- **Visha Player split minimization:** Video → `FloatingMiniPlayer` (in-app) / OS PiP (background); Audio-only → stays on watch screen when toggled, docks full-width `MiniPlayerBar` only on minimize/exit, background via media notification (no PiP).
- **Speed sheet:** continuous slider `0.25×–3.0×` + `−`/`+` + 1 sleek row of 5 chips (`0.25`, `1.0 Normal`, `1.25`, `1.5`, `2.0`).
- **Chapters:** compact Current Chapter card opening existing vertical `Chapters` sheet.
- **Comments:** preview card → bottom sheet (`Top`/`Newest` + threaded replies).
- **Options menu (`⋯`):** no casting (`Play on different device`), no dead-end items.
- **Library:** distinct Signed-In vs Local layouts, stacked 16:9 playlist covers + corner badges, History search/date grouping.
- **Fullscreen `"More videos"`:** horizontal carousel via center swipe-up or bottom-right pill; swipe-down dismisses first.
- **YouTube Shorts:** separate Phase 5 milestone.
