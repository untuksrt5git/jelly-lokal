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

The current cleanup branch has CI validation for the current dependency closure. That confirms compilation, APK packaging and checksum verification, not playback on a physical Android device. The required device regression tests remain: Jellyfin session lifecycle, seek/gesture/speed, resume, native and uploaded subtitles with synchronization, More to Watch/back navigation, and local `file://` / `content://` playback.

Release signing is intentionally optional for the selected clean-install workflow. When `KEYSTORE_B64` and `KEYSTORE_PASS` are not configured on `main`, GitHub Actions generates a temporary signing identity. Each fresh Actions runner may generate a different certificate, so a later APK may not update-install over the previous one. Uninstall Jelly Lokal before installing a newly built APK; uninstalling removes app-private data. Back up anything important first. If seamless in-place upgrades or app-data preservation become necessary, configure a permanent keystore in GitHub Actions Secrets and compare its certificate fingerprint with the installed APK. Physical-device regression scenarios remain untested.
