# Jelly Lokal architecture baseline

Jelly Lokal is a dedicated Jellyfin client. The launcher entry point is `JellyfinActivity`; the playback screen is `PlayerActivity`; the optional download screen and service are `DownloadsActivity` and `DownloadService`.

The native player UI and playback-control implementation were retained as a shared code foundation so the app keeps its already-tested gestures, seek controls, speed controls, subtitle rendering and TV navigation. Shared presentation and artwork behavior lives in `PlayerUi`; Jellyfin-specific integration is handled by `JellyfinActivity`, `JellyfinPlayback`, `JellyfinHttpDataSource`, `JellyfinPlaybackReporter` and the Jellyfin network/header/image policies.

## Cleanup policy

The manifest exposes only the Jellyfin library, native player, download screen and download service components. Old website-catalog, IPTV, addon and browser screens are not part of the Jelly Lokal product flow. `build.sh` starts `javac` from the five manifest roots (`App`, `JellyfinActivity`, `PlayerActivity`, `DownloadsActivity` and `DownloadService`) and lets `-sourcepath src:build` resolve compile-time dependencies. This narrows the compiler roots; it does not mean every inherited class has been pruned. Build #221 compiled 179 classes, and legacy helpers such as `Home`, `WebActivity`, `Catalog` and Nuvio classes still appear in the dependency closure. Do not delete those Java helpers solely because their names look unrelated: first trace compile-time and runtime references, including reflection and callbacks.

The standalone Go/WARP helper, old website JavaScript assets, previous product documentation and inherited TV banner are not needed by the Jelly Lokal build and are removed from this repository cleanup branch.

## Build pipeline

- Plain Android SDK build using JDK 17, Android platform 34 and Android build-tools; no Gradle wrapper is required.
- `build.sh` compiles the five manifest entry points and their transitive Java dependencies, then uses D8 to produce the phone and TV APKs.
- Media3/ExoPlayer handles native playback.
- Guava and failureaccess are refreshed from Maven Central by `scripts/update-android-deps.sh`; downloaded artifacts are integrity-checked before use.
- GitHub Actions validates the Android source policies, creates phone and TV APKs, verifies package labels and signatures, and publishes a ZIP artifact containing both APKs and their checksums.
