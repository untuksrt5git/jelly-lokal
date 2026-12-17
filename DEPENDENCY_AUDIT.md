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

## PlayerActivity legacy dependency map — phase 7

The player is a shared implementation transplanted from the earlier StreamHub player. The following groups are distinct legacy branches; they are not Jellyfin server-reporting or core Media3 playback code.

| Group | Current call sites / coupling | State |
| --- | --- | --- |
| IPTV / live-channel navigation | `Home.java` and `IptvActivity.java` still own legacy playlist/history/channel screens. The `PlayerActivity` live-channel shelf, channel +/- and channel retry/report hooks have been detached in phase 7. | No longer referenced directly by `PlayerActivity`. `Iptv.java` remains pulled by the unregistered legacy `Home` / `IptvActivity` cycle; do not delete it until that separate UI branch is removed. The `mime` extra is retained for local download media type and download/resume guards. |
| Online catalog / episodes | `Catalog.Title seriesInfo`, `moreShelf()`, `pageEpisode()`, `loadSkips()`, `loadSeries()`, `episodeStep()`, `playEpisode()`, `episodesPanel()`, `TitleActivity` handoff. | Legacy-only. Keep episode/skip UI behavior separate from Jellyfin playback before removing catalog classes. |
| Browser / page integration | `WebActivity.active` is consulted for page title, server/quality selection, show metadata, stream changes, subtitle lookup and episode flow. Several callbacks return to the active page. | Legacy-only but widely coupled. Must replace page-derived state with Jellyfin intent/metadata before detaching `WebActivity.java`. |
| Nuvio / addon fallback | Non-Jellyfin URL guard, Nuvio-specific unsupported-container WebView fallback, HTTP/DNS provider failover and next-provider intents in `onPlayerError()`; `NuvioResolverActivity` and `NuvioNetworkGuard`. | Legacy-only. The Jellyfin media path is separately validated by `JellyfinNetworkPolicy`; preserve that boundary while removing non-Jellyfin retries. |
| WARP / generic transport | `routeThroughWarp()`, `PublicMediaDataSource` and legacy proxy restoration. | Legacy-only. Audit global proxy restoration and source factory selection before detaching. |
| Casting | The old player button, receiver pairing, remote activity-result and PIP guard, plus the Home overlay-permission row. | **Removed in phase 5.** Build #204 excluded `Cast`, `Chromecast` and `Dlna`; Build #206 passed after their source files were deleted. |
| Third-party trackers / sign-in | Player-side Simkl, PunchPlay, Trakt and anime-list calls, plus legacy Home settings and AuthActivity callbacks. | Player hooks detached in phase 4; Home settings/auth UI removed in phase 6. Jellyfin `Playing / Progress / Stopped` remains owned by `JellyfinPlaybackReporter`. Build #208 excluded `AniList`, `Mal`, `Simkl`, `PunchPlay`, `Trakt`, `AuthActivity` and `AnimeSync`; their source files are deleted in this commit. |
| Subtitle / audio / resume | Media3 native Jellyfin tracks, `jellyfinAudioStreamIndex` / `jellyfinSubtitleStreamIndex`, side-loaded subtitle selection, local upload, `Subs`, `SubFetch`, `SubSync`, resume and seek callbacks. | Shared/core playback behavior. Retain unless a dedicated replacement has equivalent track/reporting tests. |

Do not delete a legacy source file solely because its Activity is absent from the manifest. First remove its last active call sites and callback registrations, then measure the source closure and inspect reflection/class-name references.

## Current build behavior

`build.sh` starts `javac` from the five manifest components (`App`, `JellyfinActivity`, `PlayerActivity`, `DownloadsActivity`, and `DownloadService`) with `-sourcepath src:build`. `javac` follows compile-time references automatically. This narrows the declared roots, but it does not itself guarantee source pruning.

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

The Android build now invokes javac from the five components registered in AndroidManifest.xml: App, JellyfinActivity, PlayerActivity, DownloadsActivity and DownloadService. The source path is src:build, so javac follows compile-time dependencies automatically. This avoids a manually maintained list of helper files and makes new compile-time dependencies visible to the compiler.

**Measured dependency-closure changes:**

- Build #198 (before method-level separation): 204 compiled classes.
- Build #200 (third-party scrobbling removed from `PlayerActivity`): 203 compiled classes; `AnimeSync` was excluded. Artifact ZIP: 6,023,955 bytes.
- Build #204 (disabled Cast UI/lifecycle detached): 191 compiled classes; `Cast`, `Chromecast` and `Dlna` were excluded. Artifact ZIP: 5,990,004 bytes.
- Build #206 (Cast source files deleted): 191 compiled classes; Build and PR validation succeeded. Artifact ZIP: 5,989,995 bytes.
- Build #208 (legacy tracker account UI/auth removed from `Home`): 181 compiled classes; `AniList`, `Mal`, `Simkl`, `PunchPlay`, `Trakt`, `AuthActivity` and `AnimeSync` were excluded. Artifact ZIP: 5,957,234 bytes (SHA-256 `3711a6dfb13be752c71d786ed5e3d2621cdc6468cbd15aa36cafaca5d59c2e9e`).

The active player marker `PlayerActivity.current` remains intentionally: `WebActivity` still reads it in a legacy callback guard. A first attempt to remove that field failed compilation; the field and its onCreate/onDestroy lifecycle were restored without restoring the Cast feature.
- Phase 7 detached IPTV channel controls, player channel navigation, IPTV live retry and health callbacks from `PlayerActivity`; `mime` remains for local download playback.


Runtime-only or reflection-only dependencies still require explicit audit. Before deleting more source files, detach the legacy branches from PlayerActivity and inspect any class-name strings/callbacks that could load optional code dynamically. Keep the current source closure intact until that method-level split has its own passing build and playback regression test.


## PlayerActivity web/catalog isolation — phase 8

Commit `2389dd4e5e2a7976a02d705a917f24e20987c45b` removes the remaining direct browser/catalog playback branches from `PlayerActivity`:

- Removed the online `Catalog` recommendation fallback and the `TitleActivity` handoff. The player recommendation action now targets the connected Jellyfin server only; `jellyfinMoreShelf()` and `playJellyfinItem()` remain.
- Removed page-owned server and quality selection. Video quality selection now uses Media3 tracks; audio and subtitle track selection remain native Media3.
- Removed legacy catalog episode discovery, previous/next episode actions, site-based Sub/Dub switching, and the legacy skip-intro/recap/credits overlay.
- Removed webpage Continue Watching position writes and page-specific resume lookup from the player.
- The page-derived title is no longer read from `WebActivity`; the player uses the title supplied in its launch Intent.

The following playback paths are intentionally retained:

- Jellyfin authenticated Media3 playback, same-origin/network validation, selected stream metadata and `JellyfinPlaybackReporter` Playing/Progress/Stopped lifecycle.
- Media3 native video/audio/subtitle selection, inline/remote subtitle fetch, OpenSubtitles helpers, local subtitle upload, subtitle timing/synchronization and `Subs` preferences.
- The shared player controls/gesture/seek/speed implementation, PlayerUi artwork helpers and picture-in-picture lifecycle.
- Local download playback. `DownloadsActivity.play()` still calls `PlayerActivity.open()` with a local `file://` or `content://` URI and the `mime` extra. Keep this route when continuing cleanup.

**Measured build result:**

- Before this phase, Build #217 at `b23aa061ef564b31147ac5b60b80eb04c24495ca` compiled 181 classes; its uploaded ZIP was 5,955,665 bytes.
- Build #219 at `2389dd4e5e2a7976a02d705a917f24e20987c45b` compiled 179 classes from the manifest dependency closure. `Skips` is now excluded. Uploaded ZIP: 5,942,633 bytes; SHA-256: `82cc7c132aebef6674984ecf6c0a0de2ae6f9778745d1aee1209ec0439c450c9`.
- Build #219 and pull-request validation #218 both completed successfully.

This is a two-class reduction from Build #217, not proof that the whole inherited browser/catalog stack has been pruned. `Catalog`, `Home`, `WebActivity`, `Nuvio`, `Warp`, and other legacy top-level classes are still in the compiler closure through other classes. Do not delete those files until the remaining `Home`/legacy activity dependency cycle, runtime reflection, manifest and callback references have been separately audited.

Physical-device playback regression tests have **not** been run as part of CI. Before merging, verify on the target device: Jellyfin Playing → Progress → Stopped, seek/gesture/speed, resume, native and uploaded subtitles including sync, More to Watch, back navigation to Jellyfin, and local downloaded-file playback. Build #219 is CI-validated only; the PR remains open and unmerged.


## Repository cleanup — phase 9

This phase removes repository-only material that no longer tests or supports the Jelly Lokal product flow, without mass-deleting Java classes that remain in the compiler dependency closure.

Removed:
- `src/me/champdev/weblock/Skips.java`: the class was excluded from the 179-class manifest-rooted build closure after the legacy skip-intro UI was detached.
- `test/SkipsTest.java`: its only subject was the excluded `Skips` class.
- `test/DlnaTest.java`: the DLNA/casting implementation had already been removed; this stale test referenced the deleted `Dlna` class.
- Legacy website/catalog and provider test fixtures: `CatalogTest.java`, `HistoryTest.java`, `PlatformTest.java`, `SourcesTest.java`, `StalkerTest.java`, `fake_stalker.py`, and the catalog/series/TMDB JSON fixtures. These exercised inherited online-catalog, page-history, platform, source-list and Stalker portal features, not the Jellyfin client flow.

Retained test coverage includes Jellyfin URL/header/image policies, the download header and download logic, Nuvio network destination validation still referenced by the inherited player source closure, player statistics, stream sniffing, subtitle retrieval and subtitle synchronization. The `test/stubs` tree remains because `SnifferTest` explicitly compiles against those Android stubs.

No manifest roots, runtime resources, native-player libraries, Media3 dependencies, subtitle code or download code were removed in this phase. The build still has inherited source coupling; the cleanup does not claim that old website/IPTV classes have been removed from the APK. CI must pass on this commit before considering this phase complete.
