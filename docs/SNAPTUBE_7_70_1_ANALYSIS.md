# Reference Analysis: SnapTube 7.70.1 APK & User-Provided Notes

> **Status:** Reference research archive provided by the project owner. **Not** an implementation spec for HampVid—see [`ROADMAP_AND_DECISIONS.md`](ROADMAP_AND_DECISIONS.md#3-sync-architecture--security-decision-updated-phase-4) for which patterns are explicitly excluded and why.

---

## Part A — SnapTube 7.70.1 APK Analysis (Provided Verbatim)

# SnapTube 7.70.1 — APK Analysis

## 1. What this is

- **Package:** `com.snaptube.premium` · versionName `7.70.1.77075001` (code `77075001`) · minSdk 21, target/compileSdk 36
- **APK:** 28.2 MB, 5 dex files, ~17,256 classes; apktool 3.0.3 output; channel marker `assets/channel.mf` = `tube_snaptubecom`
- **Nature:** a premium video/audio downloader (YouTube, TikTok, Instagram, Facebook, etc.) with a bundled "SafeBox" vault/cleaner, heavy ad monetization SDKs (ByteDance/Pangle, Mintegral, InMobi, Vungle, MoPub, PubNative), analytics (SensorsData, Firebase, AppsFlyer-style referrers), and its own YouTube extractor/player stack.

A full jadx decompile was generated at `/tmp/opencode/snaptube-jadx/sources` (159 decompile errors, but class coverage is complete); smali remains the source of truth for exact branches.

---

## 2. Overall verdict (short version)

**Not a classic credential-stealer.** I found no code that sends Google passwords, Google cookies, or OAuth tokens to SnapTube/C2 servers. The Google login flows stay inside the app's own WebView cookie store, and Google account sign-in is not integrated via any real `GoogleSignIn`/OAuth client.

**But it is high-risk / ToS-hostile software.** The main red flags are:

1. Deliberate YouTube anti-bot circumvention (client/UA spoofing, private Innertube clients, replayed GmsCore PoToken request, BotGuard/base.js WebView token minting).
2. Forbidden embedded Google login in WebViews (YouTube login + SafeBox identity verification with JS email autofill).
3. Aggressive permissions and exported components that leak device identifiers/referrers to any app.
4. Global cleartext HTTP permitted.
5. Weak signing key (`CN=wandoujia`, SHA1withRSA, 1024-bit RSA) — an anomaly worth verifying against the official build.
6. Extensive third-party tracking/ad SDKs.

---

## 3. Manifest & attack surface

**Dangerous/permission set:** `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `KILL_BACKGROUND_PROCESSES`, `GET_INSTALLED_APPS`, `REQUEST_DELETE_PACKAGES`, broad storage + foreground services + `POST_NOTIFICATIONS`. Package `<queries>` include YouTube, TikTok, Instagram, Facebook, WhatsApp, Telegram, LarkPlayer, etc.

**Cleartext:** `android:usesCleartextTraffic="true"`; `res/xml/network_security_config_release.xml` sets `<base-config cleartextTrafficPermitted="true">` globally (system trust anchors only). There is hardcoded `http://staging.api.snaptube.app/...` config traffic.

**Exported components:** ~35 exported activities/services/receivers (deep links, `ExploreActivity`, `LandingActivity`, `SchemeActivity`, `AdRedirectService`, `InstallResultReceiver`, `ProfileInstallReceiver`, etc.), plus two exported, **unpermissioned ContentProviders**:

- `com.snaptube.premium.provider.SnaptubeExportedProvider` (aliases `com.dywx.growth.provider.GuideExportedProvider`) — serves `udid` and ad/guide referrer data.
- `com.snaptube.premium.provider.UDIDProvider` (alias `com.dywx.growth.provider.UDIDProvider`) — serves UDID.

Any installed app can query these for a persistent device identifier and referrer info. `allowBackup=false`, not debuggable.

**Signing:** `Owner/Issuer: CN=wandoujia, OU=wandoujia, O=wandoulabs, L=beijing, C=CN`, serial `4c864e0c`, valid 2010–2060, **SHA1withRSA + 1024-bit RSA** (both flagged weak by `keytool`), cert SHA-256 `1B:B6:85:4E:6A:5D:AC:4C:08:AF:DE:81:67:AC:51:3B:C9:94:D9:E7:77:5A:79:5C:8B:88:2F:DE:D3:34:FE:9E`. Signature file is `META-INF/DEAMON2.RSA/.SF`. This is a genuine security weakness and worth comparing with the official Play/distribution signature — I am **not** asserting the APK was tampered with or re-signed, only that the signer is weak and unusually named.

---

## 4. Explanation of `inspect_snaptube.txt`

The file is purely your grep output, in three blocks.

### 4a. `Macintosh|Safari|accounts\.google\.com` (lines 1–141)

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

### 4b. `GoogleSignIn|requestScopes|oauth2|googleapis\.com|CookieManager` (lines 142–1058)

- **`GoogleSignIn` exists only inside bundled Play Services (`com/google/android/gms/auth/api/signin/...`).** There is **no** SnapTube code calling `GoogleSignIn`, `requestScopes`, or Google OAuth consent. The `com/snaptube/account` package is only entities/annotations/`GoogleLoginException` — no real Google account integration.
- **`oauth2`/`googleapis.com` hits are mostly inert:** GMS `Scopes` constants, `com/google/android/gms/auth/api/signin/internal/zbb.smali` revoke URL, Wire/Protobuf `type.googleapis.com/google.protobuf.*` type URLs, and actual YouTube endpoints (`youtubei.googleapis.com`) plus `deviceintegritytokens-pa.googleapis.com` (see PoToken below).
- **`CookieManager` hits are legitimate WebView cookie plumbing** plus ad SDKs: YouTube login/cookie jar, SafeBox login cookie save/restore, OkHttp cookie wrappers (`java.net.CookieManager`). No custom exfiltration found in these hits.

### 4c. Trailing shell errors (lines 1059–1086)

You ran `ls -la assets/js/ assets/youtube/ and grep ...` with a stray `and`, which failed; the subsequent listing showed only two files: `assets/js/loader.js` (15,350 B) and `assets/youtube/getpo_precoded` (34,319 B). Those two turned out to be the most interesting assets.

---

## 5. YouTube login and request signing

- `YTWebViewSignInPluginImpl` opens `https://m.youtube.com/signin`, `/logout`, or `accounts.google.com/AccountChooser?...service=youtube&continue=http://m.youtube.com/signin...` in a WebView.
- `YTLoginUtils` considers the user logged in if the `https://youtube.com` cookie jar has `LOGIN_INFO` longer than 10 chars; it checks/clears only `YTC, GPS, VISITOR_INFO1_LIVE, PREF, LOGIN_INFO`.
- `YouTubeCookieJar` bridges WebView `CookieManager` ↔ OkHttp cookie jar: copies WebView cookies into the jar, strips selected `PREF` params (default `app=m`), persists the modified cookie list, and writes cookies back. `SessionStore.isYoutubeLogin()` checks `LOGIN_INFO`; `parseCookieStr()` builds the Cookie header.
- When logged in, `YouTubeRequester.addAuthorization` adds `origin: https://www.youtube.com` and `authorization: SAPISIDHASH <ts>_<HashUtil.hash(SAPISID, ts)>` — the standard web-client SAPISIDHASH scheme, using the SAPISID cookie obtained from the embedded WebView login.

**Assessment:** this is cookie-based YouTube web login reused for Innertube calls. Cookies stay in app-private storage. It violates Google's embedded-WebView login policy/ToS, and `SAPISIDHASH` generation means the app can act as the user's YouTube web session, but there is no evidence of cookies/passwords being shipped to SnapTube servers in the code I inspected.

---

## 6. PoToken / integrity bypass — the most notable finding

`assets/youtube/getpo_precoded` is a 34,319-byte protobuf: field 1 = `1`, field 2 = 34,279-byte base64 of a 25,709-byte protobuf (a pre-recorded GmsCore request), field 3 = 32 bytes. It is consumed by `smali_classes4/o/sb.smali` → jadx `o/C7310sb.java`:

- `c(Context)` reads `assets/youtube/getpo_precoded` and POSTs it to
  `https://deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken?alt=proto&key="removed API"`
  with `content-type: application/x-protobuf` and `user-agent: GmsCore/250832016`, then decodes `PotResponse`. Errors are mapped to `pot_asset_missing`, `invalid_response`, etc.
- `a(visitorData, PotResponse)` packages a `PotDescriptor(time=26, input=visitorData, pkgName="com.google.android.youtube", pkgSignature=<hardcoded 32-byte value>, token=potResponse.desc)`, AES-GCM encrypts it with a hardcoded key, prefixes 5 hardcoded bytes, and wraps it as `ServiceIntegrityDimensions.Container.Content(encryptData, tokenData=potResponse.backup)`.
- `Parser.addPlayerPoToken` (in `com/snaptube/extractor/pluginlib/youtube/Parser.java`) rejects player PoToken for logged-in sessions (`ExtractException(24, "login not support player pot")`) and for logged-out uses the cached `C7310sb` result keyed by `visitorData` with a `max(5 min, (time or 7200) - 1800s)` expiry, injecting `context.client.visitorData` and `serviceIntegrityDimensions.poToken` into the player request.
- For other surfaces, `BaseJsPatchPoTokenProvider` (`potoken.b`, patches YouTube's `base.js`) and `BotGuardPoTokenProvider` (`potoken.c`, runs BotGuard JS in WebView) mint tokens on-device for API ≥ 24; below 24 it falls back to `GE0.a`. `AbstractC5899m71.B()` returns persisted `youtube_po_token`/`youtube_visitor_data` prefs (default ~5-day expiry); `addPoToken` appends `?pot=<token>` to GoogleVideo URLs/subtitles.

**Assessment:** this is a deliberate reimplementation of YouTube's GmsCore integrity/PoToken mechanism, including **replaying a hardcoded/captured GmsCore request** and local BotGuard/base.js execution to defeat YouTube's bot checks. It's clearly against YouTube ToS, fragile (tokens/keys/APKs rotate), and explains why the app spoofs so many official clients. The hardcoded AES key / pre-recorded blob are not user secrets, but they are an anti-abuse bypass.

---

## 7. SafeBox "Google login" (vault identity verification)

`com/dayuwuxian/safebox/ui/login/GoogleLoginWebViewFragment` is not a SnapTube account login. It is used for SafeBox password-reset/identity verification (`key_security_email`, `key_old_cookie`; events like `locked_page_forget_verify`, `click_vault_setting_set_email_verify`). It loads `https://accounts.google.com/signin/v2/identifier?`, injects JS on page finished to fill `identifierId` with the saved email and click `identifierNext`, and on page start detects `https://myaccount.google.com`, stops loading, treats it as verified, and finishes. `B1()` clears/saves Google cookies; `D1()` restores the old cookie on failure.

**Assessment:** the actual Google password is typed into the real Google page; SnapTube only autofills the email and checks that navigation reached `myaccount.google.com`. I found no exfiltration of the password or Google cookies. However, this is still a forbidden embedded-Google-login pattern with JS DOM manipulation, and it stores the user's Google email/cookies in app-private prefs. It is brittle and security-questionable (it can be fooled if the WebView lands on `myaccount.google.com` in unexpected ways), but not credential theft as written.

---

## 8. Other notable assets / behavior

- `assets/js/loader.js`: webpack bundle injected into SnapTube's YouTube WebView to intercept page video/playlist data (`youtube-intercept-video`, `youtube-intercept-playlist`, `sendYouTubePlaylist`, bridge name `snaptube@`, `evalAllowed`). Used for in-app YouTube download/playback.
- Hardcoded Google API keys (Innertube web keys etc.): *(redacted by user)*
- Backend/telemetry domains: `snaptubeapp.com`, `api.snaptube.app`, `staging.api.snaptube.app`, `dl-master.snaptube.app`, `mp.getsnap.link`, `api-event.falconnet.app`, `config.ad.falconnet.app`, `*.thejeu.com`, `dl-st.mb-cdn.com`, `d3rxegl586f1ks.cloudfront.net`, `snaptube-eb104.firebaseio.com`.
- `assets/ad_block_host` (38 KB host blocklist), `full_sites.json` (supported site list), `lang.pack`, `toolbar/model.tbv` (2.5 MB toolbar model).
- Native libs: media/utility libs (`libvideo_v1`, `libmp3cvt`, `libmatrix-hookcommon`/`pthreadhook` Tencent Matrix, `libmmkv`, `libpglarmor`, `libfastmd5_v1`, `libimagehash`, `libzstd-jni`, `libcrashlytics`, `libbuffer_pgl`, `libfile_lock_pgl`).

---

## 9. Bottom line

| Area | Finding |
|---|---|
| Credential theft / exfiltration | **No evidence found.** Passwords/cookies are not sent to SnapTube servers in inspected code. |
| Unsafe Google login | **Yes** — embedded WebView Google login for YouTube and SafeBox; SafeBox autofills email via JS. ToS violation; trust depends on WebView integrity. |
| YouTube anti-bot bypass | **Yes, explicit** — spoofed clients/UAs, replayed GmsCore `getPoIntegrityToken` blob, BotGuard/base.js PoToken generation, `pot=` injection. |
| Privacy/tracking | **High** — many ad/analytics SDKs, package queries, UDID/referrer exported providers readable by any app. |
| Network security | **Weak** — cleartext HTTP allowed app-wide; hardcoded staging HTTP endpoints. |
| App hardening / signing | **Weak** — SHA1/RSA-1024 `CN=wandoujia` cert; large exported surface; many dangerous permissions. |

If your goal is to judge whether this APK is "malware": it does not look like an infostealer. If your goal is "is it safe/trustworthy and compliant": it is **not** — it's a ToS-circumventing downloader with aggressive permissions, tracking, cleartext traffic, a weak signing certificate, and exported identifier providers. Treat the signing certificate as something to verify against the official SnapTube release before trusting the binary provenance.

---

## Part B — Additional User-Provided Notes & Context

### 1. Watch-History Write-Back Background (User-Provided Analysis)
- Google deprecated and removed watch-history (`HL`) read/write support from YouTube Data API v3 years ago.
- Third-party clients like Snaptube, SmartTube, and Grayjay use embedded WebView session cookies (`SAPISID`, `SID`, `HSID`, `SSID`, `APISID`) + `SAPISIDHASH` and InnerTube telemetry (`videostatsPlaybackUrl` / `videostatsWatchtimeUrl`, `state=playing`, `cmt`, `st`, `et`) plus `FEhistory` / `/youtubei/v1/like/like` / `/youtubei/v1/subscription/subscribe` / `/youtubei/v1/browse/edit_playlist`.
- **API key question answered:** Both the removed `key=` on `deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken` and the redacted InnerTube web keys are generic, public first-party client keys identifying Google's own apps/projects—not private developer or user secrets. Redacting them from shared text is good practice.

### 2. Player UX & Gesture Notes (From User's Screenshots & Feedback)
- **Top-bar & bottom-bar redundancy:** Remove duplicate PiP icons; keep top-left downward chevron (`⌄`) consistently for minimizing into the in-app miniplayer.
- **Unified `Save` button:** Merge redundant `Save` + `List` buttons under the title into one `Save` action opening the playlist picker directly.
- **Gestures:**
  - Swiping down (or tapping `⌄`) minimizes to the in-app miniplayer above the bottom navigation tabs (never overlapping tab buttons, showing the live video frame).
  - Swiping up in portrait enters fullscreen; swiping down exits fullscreen.
  - Horizontal drag scrubs/seeks timeline; pinch-to-zoom toggles fill vs. original framing.
  - Middle vertical swipe column widened (`25%–75%`) for vertical navigation; keep opposite-side Brightness/Volume HUD gauges with fixed width so `"100%"` never causes horizontal expansion.
- **Split Minimization (Visha Player Pattern):**
  - Video mode uses `FloatingMiniPlayer` in-app and OS PiP out-of-app.
  - Audio-only mode stays on the watch screen when toggled; the docked full-width audio bar activates **only** when minimizing/leaving the player, and background playback uses the media notification (no OS PiP).
- **Speed Sheet:** Keep continuous slider up to `3.0×` + `−`/`+` + 1 sleek row of 5 chips (`0.25`, `1.0 Normal`, `1.25`, `1.5`, `2.0`).
- **Other Requested UX Details:**
  - Easy access to chapters (compact Current Chapter card → vertical `Chapters` sheet instead of long horizontal swipe).
  - Comments redesign (preview card → bottom sheet with `Top`/`Newest` sort + threaded replies).
  - Video `⋯` options menu (**no casting**).
  - Library arrangement (Signed-In vs. Local) and stacked playlist covers with badges.
  - Fullscreen `"More videos"` / next videos via swipe-up in landscape.
  - **YouTube Shorts** deferred to a separate later phase (Phase 5).
- **Observed Live Library Snapshot (from attached screenshots):**
  - Account shown: `Mark Paul` (`markpaulmu@gmail.com`) — `17` History, `496` Liked, `0` Saved, `364` Subscriptions, `22` Playlists (including `later`, `Africa-tech-innovation`, `political`, `Songs`, `Real solutions`, `Scams in UG`, `AI skills`, `Biblia`, `Temp`, `Islamphobia`).
  - Settings showed `0.0 MB offline · 17 watched`, `364 channels · 1 new`, Appearance `Dark`, SponsorBlock `Markers only · 6 categories`, `v1.0.0`.
  - Earlier screenshot bugs resolved in Phase 1: floating miniplayer overlapping bottom nav bar (`Library` tab), `X` remove buttons on `Liked` rows, duplicate red sync spinner overlapping playlist row 1 (`later`), duplicate PiP icon on watch screen, and separate `Save` + `List` buttons.
