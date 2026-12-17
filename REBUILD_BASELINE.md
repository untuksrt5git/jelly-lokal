# Jelly Lokal architecture baseline

Jelly Lokal is a dedicated Jellyfin client for Android phones, tablets and Android TV. The manifest exposes only the Jellyfin library screen, native player, download screen and download service.

## Active runtime roots

- `App`: application bootstrap, preferences and shared executors.
- `JellyfinActivity`: server connection, library browsing, item details, random movie shelf and playback handoff.
- `PlayerActivity`: native Media3 player, Jellyfin playback session, controls, gesture/seek/speed, subtitle tracks, local subtitle upload and synchronization.
- `DownloadsActivity` / `DownloadService`: local download list and background download service.
- `PlayerUi`: shared Jellyfin/player presentation, artwork cache and navigation helpers.

## Current dependency closure

The five manifest roots are compiled with `javac -sourcepath src:build`. CI currently reports **60 compiled class files** from **22 top-level Java source files**. No legacy Home, website, browser, IPTV, Stalker, Nuvio, WARP, catalog, source-management, updater, Sniffer or OpenSubtitles fetch implementation remains in `src`.

Core helper groups:

- Jellyfin transport and security: `JellyfinHttpDataSource`, `JellyfinNetworkPolicy`, `JellyfinUrlPolicy`, `JellyfinHeaderPolicy`, `JellyfinImagePolicy`.
- Jellyfin session lifecycle: `JellyfinPlayback` and `JellyfinPlaybackReporter` (Playing → Progress → Stopped).
- Native playback and UI: `PlayerActivity`, `PlayerUi`, `PlayerStats`, `SpeechMeter`.
- Subtitles: `Subs` and `SubSync`; native Jellyfin text tracks and locally uploaded subtitle files are retained.
- Downloads: `Downloads`, `DownloadsActivity`, `DownloadService`, `DownloadHeaderPolicy`, `DownloadNetworkPolicy` and `MediaUrl`.

## Playback/network boundary

- Network media playback is opened through the Jellyfin data source and validated against the configured Jellyfin origin.
- The only non-Jellyfin player inputs accepted are local `file://` and `content://` URIs used by the download screen.
- Downloads use a separate direct HTTP path with target validation, bounded manual redirects, HTTPS downgrade refusal, exact-origin cookie handling, header allowlisting and fixed connection/read timeouts. The download policy rejects private/local/reserved destinations; it must not be removed as legacy code.
- No global WARP proxy or webpage sniffing path is used.

## Build and dependencies

- Plain Android SDK build; no Gradle wrapper.
- JDK 17+, Android platform 34 and Android build-tools.
- `build.sh` compiles the five manifest roots and their transitive dependencies, then D8 creates the phone and Android TV APKs.
- Media3/ExoPlayer supplies playback, including HLS and DASH.
- Guava and failureaccess are refreshed and integrity-checked by `scripts/update-android-deps.sh`.
- AndroidX WebKit is not needed by the current app and is excluded from the dependency set.
- GitHub Actions runs the focused policy tests, builds both APKs, checks app labels/signatures and verifies SHA-256 manifests.

## Focused tests

The current test tree covers download URL policy, download header policy, Downloads parsing/segments, Jellyfin URL/header/image policies, MediaUrl normalization, PlayerStats and SubSync. MediaUrl tests cover normal media URLs, query stripping, proxy-carried media URLs and referrer parameters.

## Current verification and limits

The latest PR Validation run #289 (commit `b06e22d14ecdfcddf71b1109296bd3ca174966c0`) passed all focused policy tests, APK builds, label/signature checks and SHA-256 manifest verification. The user reports that APK #289 was installed and the tested Jellyfin/player flows work on the target device. This is user-reported device validation; no screenshots were attached to the PR, and the CI run itself does not perform physical-device testing. The reported scenarios include the Jellyfin/player flow, playback controls, resume, subtitle handling, navigation and local download playback.

Release signing is currently NOT persistent. The main-branch run #282 log explicitly reports that `KEYSTORE_B64` is not configured and uses a temporary signing identity (certificate SHA-256 `0071A890ADA5D017DD4F653E6CBBF9A711E31B1915571236B026265F11FAE435`). PR build #289 uses a different temporary certificate (`D468B8770DCFF9312D6039DBB2F50F5092E0BA6E107AD3689B0FE8BEB9F6777B`). Because the workflow creates a temporary key when the secret is absent, future main builds may also receive different certificates; a one-time clean install is NOT sufficient to guarantee update-install compatibility. Before relying on normal in-place updates, configure a permanent keystore in GitHub Actions Secrets (`KEYSTORE_B64` and `KEYSTORE_PASS`) and verify its certificate fingerprint. Until then, each newly signed build may require uninstalling the previous APK, which deletes app-private data. Back up important server details and settings first.
