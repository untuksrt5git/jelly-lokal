# Jelly Lokal

Standalone Android client for a Jellyfin server on the same trusted Wi-Fi network.

## Migration status

This repository is the destination for the Jellyfin-only application extracted from StreamHub. StreamHub's general web player and non-Jellyfin features remain separate and must continue to work.

- [x] Establish isolated destination repository.
- [ ] Port Jellyfin server setup, authentication, and encrypted credential storage.
- [ ] Port library browsing, search, sorting, paging, posters, and themes.
- [ ] Port dedicated native playback, including HLS/DASH, seek, resume, and progress reporting.
- [ ] Port audio/subtitle track mapping, external subtitles, and Jellyfin recommendations.
- [ ] Implement a Jellyfin-only HTTP data source with validated same-origin redirects.
- [ ] Build phone and Android TV variants.
- [ ] Remove Jellyfin code, permissions, settings, and network exceptions from StreamHub only after this app passes its checks.
- [ ] Run regression tests and a clean StreamHub build after extraction.

## Security boundary

- Outbound connections only; no local HTTP server, receiver, discovery service, or inbound listener.
- Jellyfin server must be on the active Wi-Fi network and on the same local subnet.
- Media, images, API requests, and subtitles stay on the configured Jellyfin origin.
- Redirects are validated before a connection is made; HTTPS downgrade and cross-origin redirects are rejected.
- Credentials use Android Keystore-backed encryption.
- No Nuvio, IPTV, website indexer, browser, Cast, DLNA, WARP, or generic LAN scanning features.

## Compatibility

- Minimum Android version: Android 8.0 (API 26).
- Phone and Android TV layouts.
- Native Media3 playback with HLS/DASH and subtitle/audio track selection.

## Source project

The extraction source is untuksrt5git/StreamHub, branch experiment/nuvio-keyless-universal-providers. The shared StreamHub player must not be removed or weakened as part of the migration; Jellyfin-specific playback behavior is being separated into this app.
