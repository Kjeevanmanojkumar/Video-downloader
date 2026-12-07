# Universal HD Video Downloader Mobile — Visual, Security & Website Compatibility Report

## 1. Visual Design & Narrow-Display Responsiveness

The Android application preserves the dark cyber navy, neon cyan, electric blue, and royal purple futuristic interface while adapting cleanly to narrow Android displays (`w320dp`) as well as standard phones and tablets:

- **Color Palette**:
  - Deep Cyber Black (`#050814`) and Cyber Navy (`#0A1024`) gradients with glassmorphic panels (`#111A3A`), Neon Cyan (`#00E5FF`), Electric Blue (`#2979FF`), and Royal Purple (`#7C4DFF` / `#B388FF`).
  - Semantic verification & diagnostic badges: Verified Green (`#00E676`), Unverified Amber (`#FFB300`), Warning Orange (`#FF6D00`), and Error Coral (`#FF1744`).
- **Narrow Display Improvements (`< 340dp` inner card width)**:
  - `MainDownloadControlCard` stacks action buttons cleanly (`Paste` + `Batch TXT` on row 1, full-width `Analyze Video Link` on row 2) and stacks `Quality` and `Output Folder` selectors vertically with `>= 48dp` touch targets.
  - `ExpandableDiagnosticCard` renders full-width readable diagnostic titles, error codes, explanations, and collapsible recovery guidance instead of clipped single-line banners.
  - `AnalyzedMediaPreviewCard` displays `UrlCategory` badges (`WEBSITE PAGE`, `DIRECT MEDIA`, `HLS / DASH`, `CLOUD SHARE`), loads video thumbnails via Coil with fallback, and stacks thumbnails above metadata on narrow widths.
  - `PurplePremiumFeaturesPanel` stacks its action buttons vertically on narrow displays.
  - Bottom `NavigationBar` renders all 5 tabs cleanly on `320dp` displays.
- **Captured Live App Screenshots**:
  - `mobile_dashboard.png`, `mobile_narrow_320dp.png`, `downloads_screen.png`, `queue_screen.png`, `history_screen.png`, `player_screen.png`, `settings_screen.png`, `premium_screen.png`.

---

## 2. Website & Cloud Source Compatibility Matrix (Honest Test Results)

This application does **not** claim universal website compatibility. Below is the verified status of each source adapter and extractor based on real automated tests (`gradle :app:testDebugUnitTest` — 18/18 tests passing):

### Adapters & Extractors Passed Real End-to-End Tests

| Adapter / Extractor | URL Category | Real Test Verification | Notes & Enforcement |
| :--- | :--- | :--- | :--- |
| **Direct Media Adapter** | `DIRECT MEDIA` | **Passed End-to-End** (real HTTP MP4 transfer, container check, SHA-256 verification) | Supports `.mp4`, `.webm`, `.mkv`, `.mov` and HTTP `Content-Type: video/*` with Byte-Range resume. |
| **Generic HTML5 / OpenGraph / JSON-LD Webpage Extractor** | `WEBSITE PAGE` | **Passed End-to-End** (real HTTP HTML5 `<video>`/`<source>`, `og:video`, JSON-LD `VideoObject`, thumbnail, duration, multi-resolution MP4 download + verification) | Differentiates webpage URLs from direct media; strips SSRF/internal IPs; blocks paywall teasers (`PREVIEW_ONLY`), login walls (`ACCESS_REQUIRED`), and EME DRM (`DRM_PROTECTED`). |
| **Adaptive Stream Adapter + HLS/DASH Segment Engine** | `HLS / DASH` | **Passed End-to-End** (real HTTP multi-variant HLS master `.m3u8` -> variant playlist -> init + sequential segment downloads -> MP4 muxing -> Room persistence -> `VERIFIED_COMPLETE` SHA-256; DASH `.mpd` multi-representation + Widevine DRM blocking) | Enforces Standard 1080p max vs Developer Pro 2K/4K/8K across HLS/DASH variants. Blocks `SAMPLE-AES`, Widevine, PlayReady, and FairPlay. |
| **Internet Archive Extractor (`archive.org`)** | `WEBSITE PAGE` | **Passed Automated Metadata Extraction Test** (`archive.org/metadata/<id>` JSON parser) | Extracts title, thumbnail, duration, and multi-resolution MP4/WebM files. |
| **Wikimedia Commons Extractor (`commons.wikimedia.org`)** | `WEBSITE PAGE` | **Passed Automated Metadata Extraction Test** (MediaWiki `videoinfo` API parser) | Extracts title, poster thumbnail, duration, resolution, and direct open-media stream. |
| **Public Video Platform Extractors (Vimeo, Dailymotion, Reddit)** | `WEBSITE PAGE` | **Passed Automated Metadata Extraction Tests** (Vimeo public player config, Dailymotion public metadata, Reddit `.json` + companion audio stream URL) | Public/unrestricted videos only; private, domain-restricted, or geo-blocked videos return clear `ACCESS_REQUIRED` / `GEO_RESTRICTION` diagnostics. |
| **TeraBox & DiskWala Cloud Share Adapters** | `CLOUD SHARE` | **Passed Automated Share Lifecycle Tests** (valid 4K/HD shares, expired links, password-protected unlock) | Detects expired links (`SESSION_EXPIRED`) and password locks (`ACCESS_REQUIRED`); enforces 1080p cap for Standard users. |

### Unsupported or Intentionally Blocked Platforms & Cases

| Platform / Source Type | Status | Behavior |
| :--- | :--- | :--- |
| **DRM Subscription Portals** (Netflix, Disney+, Prime Video, Hulu, Max, Apple TV+, Peacock, Paramount+, Hotstar, Crunchyroll) | **Blocked by Policy (`DRM_PROTECTED`)** | Displays expandable diagnostic notice explaining Widevine/PlayReady/FairPlay DRM protection. Never attempts DRM bypass. |
| **YouTube** (`youtube.com`, `youtu.be`) | **Unsupported / Platform Restricted (`ACCESS_REQUIRED`)** | Displays honest platform restriction notice explaining rolling signature ciphers and platform Terms of Service. |
| **Paywall / Preview-Only Teasers** (e.g., Faphouse teasers, `data-preview-only="true"` pages) | **Blocked (`PREVIEW_ONLY`)** | Refuses to silently substitute a short teaser clip when a full video was requested. |
| **Authenticated / Private / Geo-Blocked Pages** (HTTP 401/403/451, login walls) | **Blocked (`ACCESS_REQUIRED` / `GEO_RESTRICTION`)** | Explains clearly why access is required; never circumvents authentication. |
| **JavaScript-Blob / Obfuscated SPA Players** (pages with no HTML5/OpenGraph/JSON-LD/HLS/DASH media URLs) | **Unsupported (`UNSUPPORTED_SOURCE`)** | Reports that no publicly downloadable MP4, WebM, HLS, or DASH stream was found on the page. |

---

## 3. Security, Privacy & Licensing Safeguards

- **Android Keystore HMAC-SHA256 Licensing (`KeystoreLicenseManager`)**:
  - Developer Pro tokens are cryptographically verified via `AndroidKeyStore` (`HmacSHA256`). Tampered tokens revert to `AccountTier.STANDARD`.
  - Standard users are strictly capped at `<= 1080p` in backend enforcement across all new webpage extractors, HLS/DASH variants, cloud shares, batch TXT imports, retries, and resumes.
- **SSRF & Redirect Protection (`NetworkSecurityValidator` & `SafeExtractorHttp`)**:
  - Enforces `https://` and blocks loopback, link-local metadata (`169.254.169.254`), and private RFC1918 IP ranges on user inputs, HTTP redirects, extracted HTML media links, and HLS/DASH segment URLs.
- **Storage & Diagnostic Safety**:
  - Confines output paths to the target directory, sanitizes untrusted titles against path traversal, guards concurrent task execution per `taskId`, and redacts sensitive tokens from exported diagnostic reports.
