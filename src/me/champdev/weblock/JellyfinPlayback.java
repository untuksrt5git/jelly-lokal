package me.champdev.weblock;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;

/** Shared Jellyfin source negotiation for library playback and in-player recommendations. */
final class JellyfinPlayback {
    private JellyfinPlayback() { }

    static JSONObject selectSource(JSONArray sources) throws IOException {
        if (sources == null || sources.length() == 0) throw new IOException("Jellyfin returned no media source");
        JSONObject best = null;
        int bestScore = -1;
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.optJSONObject(i);
            if (source == null) continue;
            boolean directPlay = source.optBoolean("SupportsDirectPlay", false);
            boolean directStream = source.optBoolean("SupportsDirectStream", false);
            boolean transcoding = source.optBoolean("SupportsTranscoding", false);
            String directUrl = source.optString("DirectPlayUrl", "");
            String transcodeUrl = source.optString("TranscodingUrl", "");
            // Preserve original quality whenever the server says the source can be
            // played without transcoding. A TranscodingUrl may be present even when
            // DirectPlay/DirectStream is supported; it must not win merely by existing.
            int score = !directUrl.isEmpty() ? 6
                : directPlay ? 5
                : directStream ? 4
                : !transcodeUrl.isEmpty() ? 3
                : transcoding ? 2 : -1;
            if (score > bestScore) {
                best = source;
                bestScore = score;
            }
        }
        if (best == null || bestScore < 0) throw new IOException("Jellyfin has no supported playback route");
        return best;
    }

    static String playMethod(JSONObject source) {
        // Match selectSource(): prefer the server's no-transcode routes even when
        // Jellyfin also advertises a TranscodingUrl for the same media source.
        if (!source.optString("DirectPlayUrl", "").isEmpty()
                || source.optBoolean("SupportsDirectPlay", false))
            return "DirectPlay";
        if (source.optBoolean("SupportsDirectStream", false))
            return "DirectStream";
        if (!source.optString("TranscodingUrl", "").isEmpty()
                || source.optBoolean("SupportsTranscoding", false))
            return "Transcode";
        return "";
    }

    static String streamUrl(String server, String itemId, JSONObject source) throws IOException {
        String direct = source.optString("DirectPlayUrl", "");
        String transcode = source.optString("TranscodingUrl", "");
        String method = playMethod(source);
        String url;
        if ("DirectPlay".equals(method) && !direct.isEmpty()) {
            url = direct;
        } else if ("Transcode".equals(method) && !transcode.isEmpty()) {
            url = transcode;
        } else {
            StringBuilder endpoint = new StringBuilder(trimSlash(server))
                .append("/Videos/").append(Uri.encode(itemId)).append("/stream?");
            String sourceId = source.optString("Id", "");
            if (!sourceId.isEmpty()) endpoint.append("MediaSourceId=").append(Uri.encode(sourceId)).append("&");
            if ("DirectStream".equals(method) || "DirectPlay".equals(method)) endpoint.append("static=true");
            url = endpoint.toString();
        }
        if (url == null || url.trim().isEmpty()) throw new IOException("Jellyfin returned an empty playback URL");
        if (!url.startsWith("http://") && !url.startsWith("https://"))
            url = trimSlash(server) + (url.startsWith("/") ? "" : "/") + url;
        return withoutApiKey(url);
    }

    /** Remove URL credentials from server-provided playback URLs; the transport supplies X-Emby-Token. */
    static String withoutApiKey(String value) throws IOException {
        try {
            Uri parsed = Uri.parse(value);
            String query = parsed.getEncodedQuery();
            if (query == null || query.isEmpty()) return value;
            Uri.Builder clean = parsed.buildUpon().clearQuery();
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) continue;
                int equals = pair.indexOf('=');
                String key = Uri.decode(equals < 0 ? pair : pair.substring(0, equals));
                if ("api_key".equalsIgnoreCase(key)) continue;
                String val = Uri.decode(equals < 0 ? "" : pair.substring(equals + 1));
                clean.appendQueryParameter(key, val);
            }
            return clean.build().toString();
        } catch (RuntimeException invalid) { throw new IOException("Invalid Jellyfin playback URL", invalid); }
    }

    private static String trimSlash(String value) {
        String out = value == null ? "" : value.trim();
        while (out.endsWith("/")) out = out.substring(0, out.length() - 1);
        return out;
    }
}
