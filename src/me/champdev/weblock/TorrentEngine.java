package me.champdev.weblock;

import android.content.Context;
import org.json.JSONArray;

/**
 * Jelly Lokal intentionally excludes the StreamHub libtorrent engine.
 * Jellyfin playback uses HTTP(S) Media3 sources and has no torrent dependency.
 * The method remains as a compile-time compatibility stub for shared, non-launcher
 * add-on code that is not part of the Jellyfin application flow.
 */
public final class TorrentEngine {
    private TorrentEngine() { }

    public static String startStream(Context context, String infoHash, int fileIndex, JSONArray trackers) throws Exception {
        throw new UnsupportedOperationException("Torrent playback is not included in Jelly Lokal.");
    }
}
