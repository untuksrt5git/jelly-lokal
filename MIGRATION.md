# Extraction inventory

Source: `untuksrt5git/StreamHub` at `3b1d9475bde67bde0133eaec7bba2c8a0254b55a`.

## Ported source layer (not yet a buildable app)

- `JellyfinActivity.java`: server URL normalization, login/authentication, encrypted-token access, library paging/search/sort, poster retrieval, and launch of playback sessions.
- `JellyfinNetworkPolicy.java`: active Wi-Fi/subnet checks, configured-origin checks, and network-bound connection opening.
- `JellyfinPlayback.java`: media-source negotiation and direct-play/transcode URL construction.
- `SecretStore.java`: AES-GCM token storage using Android Keystore. The key alias has been changed to `JellyLokal.Jellyfin.Token.v1` so the new app has an independent credential namespace.

## Remaining dependencies to extract or replace

- `PlayerActivity.java` currently contains both the shared StreamHub player and Jellyfin-specific playback, track mapping, subtitle, resume, session, progress, and recommendation code. It must be split into a Jelly Lokal player implementation; the StreamHub player must remain intact for all non-Jellyfin streams.
- `App.java` provides application context, a background executor, and TV detection. Replace with a minimal Jelly Lokal application class.
- `Home.rounded(...)` is a shared UI drawable helper. Replace with a local UI helper rather than importing StreamHub's home screen.
- Media3 libraries and player resources must be declared through the new app's own build system.
- The standalone app needs its own manifest, launcher identity, backup policy, network policy, and CI workflow.
- Settings and encrypted credentials are package-private to each Android app. Provide a deliberate export/import route if existing StreamHub Jellyfin settings need to be carried over; do not copy plaintext tokens.

## Required playback split

The new player must preserve: HLS/DASH, direct play/transcode, seeking, resume position, playback start/stop/progress reporting, audio/subtitle track identity mapping, external Jellyfin subtitles, subtitle Off/internal/external selection, and Jellyfin-only More to Watch recommendations.

A dedicated Media3 HTTP data source is required. It must manually process redirects with automatic redirects disabled, validate each destination against the configured Jellyfin origin and current Wi-Fi before opening it, and preserve range requests and seek behavior. The existing StreamHub Media3 path has a redirect validation gap and must not be copied unchanged into Jelly Lokal.

## Removal gate for StreamHub

Do not remove any Jellyfin integration from StreamHub until:

1. Jelly Lokal builds as a standalone phone and Android TV APK.
2. Login, browsing, posters, playback, seek, HLS/DASH, audio, subtitles, resume, progress, and recommendations pass automated checks and device testing.
3. A clean StreamHub build succeeds after removal.
4. A source scan confirms no remaining Jellyfin code, manifest component, permission exception, settings entry, string/resource, preference migration, or WARP special case.
5. Non-Jellyfin playback, website indexing, Nuvio, IPTV, downloads, WARP, and other StreamHub functions pass regression tests.


## Standalone foundation update (2026-12-16)

- Added an independent Gradle Android application module (applicationId `id.untuksrt5git.jellylokal`, minSdk 26) with phone/Leanback launcher entry points and a separate Jelly Lokal label.
- Added a minimal application executor and local rounded-drawable helper; JellyfinActivity no longer depends on StreamHub Home or App classes.
- Replaced the shared StreamHub player launch with JellyfinPlayerActivity.
- Added JellyfinHttpDataSource for Media3. It disables automatic redirects, validates every redirect against the exact configured origin and active Wi-Fi before opening the next connection, and forwards byte-range requests for seeking. HTTPS-to-HTTP and cross-origin redirects are rejected by JellyfinNetworkPolicy.
- Added a GitHub Actions Gradle build. The first successful debug build is run #6, commit `248bdc4ea897a7e1cdb3e0fdf1e98fbfa50fcffe`; artifact name: `Jelly-Lokal-debug`.
- This is a compile milestone only. Device playback, HLS/DASH, track mapping, external subtitles, resume persistence, Jellyfin session reporting, and More to Watch have not yet been ported or validated. Do not remove Jellyfin from StreamHub.
