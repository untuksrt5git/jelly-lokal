# Jelly Lokal dependency audit — phase 2

Audit base: `chore/jelly-lokal-cleanup`  
Launcher package: `id.untuksrt5git.jellylokal`

## Runtime roots

The Android manifest exposes only these app components:

- `App` — application bootstrap and shared executors/preferences.
- `JellyfinActivity` — Jellyfin sign-in, library, details, shelves and playback handoff.
- `PlayerActivity` — the shared native playback UI, controls and Jellyfin playback session.
- `DownloadsActivity` and `DownloadService` — download UI and foreground service.

The old Home/website, browser, IPTV, addon, cast and source-management activities are not manifest entry points.

## Confirmed removals in phase 2

| Path | Finding | Action |
| --- | --- | --- |
| `me/champdev/weblock/Sniffer.java` | An old second copy outside the source roots used by `build.sh`; the compiled implementation is `src/me/champdev/weblock/Sniffer.java`. | Removed. |
| `src/com/stremio/mobile/server/JniStreamingServerController.java` | No source, manifest or build-script caller; its `stream_server` native library is not packaged. | Removed. |

The compiled `src/me/champdev/weblock/Sniffer.java` remains. It is still referenced by player/download compatibility code.

## Application bootstrap isolation

`App.jellyfinOnly` is now a compile-time constant because the APK package is fixed by the manifest. The application bootstrap no longer initializes or migrates old website features, updater/catalog state, WARP, blocklists, or the old WebLock favorite. The existing preference namespace `fmhyplay` is retained deliberately so Jellyfin address, theme and playback settings are not wiped.

## Shared player dependencies retained

These classes are not safe to delete based on filename or manifest registration alone:

- `Home.java` still supplies shared player helpers used by `PlayerActivity` and `JellyfinActivity`: rounded backgrounds, accent colors, density conversion, spinner, back/Home navigation, and the shared image cache/loader.
- `JellyfinHttpDataSource`, `JellyfinNetworkPolicy`, `JellyfinHeaderPolicy`, `JellyfinImagePolicy`, `JellyfinPlayback`, and `JellyfinUrlPolicy` are part of the Jellyfin authenticated media and artwork path.
- `Downloads`, `DownloadsActivity`, `DownloadService`, and `DownloadHeaderPolicy` are retained because the download screen/service is still registered.
- `PlayerStats`, `Subs`, `SubFetch`, `SubSync`, `SpeechMeter`, `Skips`, and other player helpers are referenced by the transplanted player implementation. Their call paths need method-level separation before removal.

## Legacy code still present — not yet safe to delete

`PlayerActivity` still contains shared compatibility methods and direct references to older browser, Nuvio/addon, IPTV/channel, subtitle-provider, cast, and metadata integrations. The fact that those screens are not registered does not make the references disappear: the current plain-SDK build compiles the entire `src/` tree and D8 packages every compiled class.

The next cleanup must separate the player into (1) Jellyfin playback/control code and (2) optional legacy source/browser adapters, then build from an explicit source list or apply a separately validated shrink pass. Do not remove `Warp.java`, `NuvioNetworkGuard.java`, `WebActivity.java`, `Catalog.java`, `Iptv.java`, `Cast.java`, `Subs.java` or related helpers until the remaining player call sites and runtime callbacks have been moved or removed.

## Current build behavior

`build.sh` still compiles every Java file under `src/`. Phase 2 has removed only source files proven to be outside that dependency closure and isolated the application bootstrap; it has not yet reduced the compile root to only the manifest components.

## Player UI helper extraction — phase 3

The active player and Jellyfin library no longer call utility methods on the legacy Home activity.

- Added PlayerUi.java for density conversion, rounded backgrounds, the animated spinner, Home/Back navigation to Jellyfin, shared artwork cache, and Jellyfin-only image loading.
- PlayerActivity, JellyfinActivity and App now call PlayerUi directly.
- IPTV category naming is owned by Iptv.groupName; the legacy Home method remains only as a delegating compatibility wrapper.
- Home.java retains thin wrappers/aliases for its legacy code while sharing the same bounded bitmap cache.
- The new artwork loader uses the configured Jellyfin origin, X-Emby-Token, no credential redirects, an 8 MB cap, and the existing sampling/RGB_565 policy.

## Jellyfin playback-session extraction — phase 3

The Playing / Progress / Stopped session-report lifecycle has been moved from PlayerActivity into JellyfinPlaybackReporter.java.

- The reporter owns the serialized single-thread queue and its start/pending/stopped state.
- PlayerActivity supplies the current Media3 player position and selected Jellyfin audio/subtitle indices, and reads reporter state through small accessors for retry/UI decisions.
- Requests retain the configured-origin network policy, X-Emby token and MediaBrowser authorization headers, disabled redirects, bounded error-body reads, and queue ordering.
- Player controls, seek/gesture implementation, Media3 track selection and subtitle UI remain in PlayerActivity and are not changed by this extraction.

## Manifest-rooted compilation

The Android build now invokes javac from the five components registered in AndroidManifest.xml: App, JellyfinActivity, PlayerActivity, DownloadsActivity and DownloadService. The source path is src:build, so javac follows compile-time dependencies automatically. Unreferenced legacy source files are no longer compiled or passed to D8 by default. This is safer than maintaining a hand-written list of dozens of helper files and means a newly introduced direct dependency is picked up automatically.

Runtime-only or reflection-only dependencies still require an explicit audit. The current manifest and active-root sources were checked for reflective class loading before switching the compiler roots. The build prints the number of compiled classes as a visibility aid.
