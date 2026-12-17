# Jelly Lokal rebuild baseline

This application is rebuilt from StreamHub commit be5150dea9f3ec931cec85d8f8e9a0351dd864ae.
The old Jelly Lokal player implementation is intentionally not part of this baseline.
Jellyfin integration is retained from StreamHub's Jellyfin adapter: server connection,
authentication, library browsing, local-Wi-Fi network policy, media-source negotiation,
subtitles/audio tracks, resume/progress, and playback-session reporting.

The player, controls, gestures, rendering path, Android source tree, resources, dependencies,
and plain-SDK build pipeline come from the StreamHub baseline.


Current app entry opens Jellyfin library directly. The StreamHub PlayerActivity is used for Jellyfin playback, with four quick speed buttons (1x, 1.5x, 2x, 3x).
