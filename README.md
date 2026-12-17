<p align="center">
  <img src="branding/jelly-lokal-banner.svg" alt="Jelly Lokal — your Jellyfin library, a real Android player" width="100%">
</p>

# Jelly Lokal

**Jelly Lokal** is a dedicated Jellyfin client for Android phones, tablets and Android TV. It connects to a Jellyfin server that you control and plays your library with a native Android media player.

## Features

- Connect to a Jellyfin server using its address and your Jellyfin account.
- Browse Movies and Series, search the library, and sort the results.
- View Continue Watching and Newly Added shelves, plus a random movie shelf in the Movies view.
- Open item details, resume playback, and report playback progress to Jellyfin.
- Use the native player with subtitle and audio-track selection, picture-in-picture on supported phone and tablet devices, and quick playback speeds (1×, 1.5×, 2× and 3×).
- Choose the Jellyfin screen theme: Midnight blue, OLED black or Graphite.

Jelly Lokal does not host or provide media. Your Jellyfin server, library access and media files remain under your control.

## Requirements

- Android 8.0 (API 26) or later.
- A reachable Jellyfin server and a valid account.
- For private/LAN servers, the Android device must be allowed to reach the server on the local network.

## Build

The project uses a plain Android SDK build (no Gradle wrapper).

Requirements: JDK 17+, Android SDK platform 34 and Android build-tools.

```sh
./build.sh
```

Before compiling, the build refreshes the pinned Android Guava and failureaccess artifacts from Maven Central and verifies their integrity. The build produces separate Android TV and phone/tablet APKs.

For a TV build with WebView debugging enabled:

```sh
DEBUG_TV=1 ./build.sh
```

## Project layout

- `src/me/champdev/weblock/JellyfinActivity.java`: Jellyfin connection, library, item details and playback handoff.
- `src/me/champdev/weblock/PlayerActivity.java`: native playback UI and controls.
- `src/me/champdev/weblock/JellyfinPlayback.java`, `JellyfinHttpDataSource.java` and `JellyfinPlaybackReporter.java`: stream negotiation, authenticated media delivery and playback-session reporting.
- `src/me/champdev/weblock/PlayerUi.java`: shared player and Jellyfin artwork/UI helpers.
- `src/me/champdev/weblock/Downloads.java`, `DownloadsActivity.java` and `DownloadService.java`: retained download-manager code. A download action is not currently exposed for Jellyfin library playback.
- `res/`: application and player resources.

See [REBUILD_BASELINE.md](REBUILD_BASELINE.md) for the current architecture and notes about retained shared player helpers.
