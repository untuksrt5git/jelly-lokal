package me.champdev.weblock;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.exoplayer.ExoPlayer;

/**
 * Shared StreamHub-style playback control primitives.
 *
 * Jellyfin remains responsible for its source, authentication, track mapping and
 * session reporting; all player transport operations go through this core.
 */
final class StreamHubPlayerCore {
    static final float[] SPEEDS = {1.0f, 1.5f, 2.0f, 3.0f};

    private StreamHubPlayerCore() {}

    static boolean canSeek(ExoPlayer player) {
        if (player == null || player.isCurrentMediaItemLive()) return false;
        long duration = player.getDuration();
        return duration > 0 && duration != C.TIME_UNSET;
    }

    static long clampPosition(ExoPlayer player, long positionMs) {
        if (!canSeek(player)) return -1L;
        return Math.max(0L, Math.min(player.getDuration(), positionMs));
    }

    static boolean seekTo(ExoPlayer player, long positionMs) {
        long target = clampPosition(player, positionMs);
        if (target < 0L) return false;
        player.seekTo(target);
        return true;
    }

    static boolean seekBy(ExoPlayer player, long deltaMs) {
        if (!canSeek(player)) return false;
        return seekTo(player, player.getCurrentPosition() + deltaMs);
    }

    static boolean setSpeed(ExoPlayer player, float speed) {
        if (player == null || speed < 0.5f || speed > 3.0f) return false;
        player.setPlaybackParameters(new PlaybackParameters(speed));
        return true;
    }
}
