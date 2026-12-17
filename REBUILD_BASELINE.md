# Jelly Lokal architecture baseline

Jelly Lokal is a dedicated Jellyfin client. The launcher entry point is `JellyfinActivity`; the playback screen is `PlayerActivity`; the optional download screen and service are `DownloadsActivity` and `DownloadService`.

The native player UI and playback-control implementation were retained as a shared code foundation so the app keeps its already-tested gestures, seek controls, speed controls, subtitle rendering and TV navigation. Jellyfin-specific integration is handled separately by `JellyfinActivity`, `JellyfinPlayback`, `JellyfinHttpDataSource` and the Jellyfin network/header/image policies.

## Cleanup policy

The manifest exposes only the Jellyfin library, native player, and download components. Old website-catalog, IPTV, addon and browser screens are not part of the Jelly Lokal product flow. Some shared source files still refer to helpers from the earlier player codebase because the build currently compiles the Java source tree as a whole. Do not remove those Java helpers solely because their names look unrelated: first trace every compile-time and runtime reference from `PlayerActivity`, including reflection and callbacks.

The standalone Go/WARP helper, old website JavaScript assets, previous product documentation and inherited TV banner are not needed by the Jelly Lokal build and are removed from this repository cleanup branch.

## Build pipeline

- Plain Android SDK build using JDK 17, Android platform 34 and build-tools.
- Media3/ExoPlayer handles native playback.
- Guava and failureaccess are refreshed with checksum/integrity checks by `scripts/update-android-deps.sh`.
- GitHub Actions validates the Android source policies, creates phone and TV APKs, verifies their package labels and signatures, and publishes the build artifacts.
