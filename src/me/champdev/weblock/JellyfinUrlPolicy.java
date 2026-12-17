package me.champdev.weblock;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/** Removes Jellyfin's URL-carried API key; authentication is supplied by the guarded HTTP header. */
final class JellyfinUrlPolicy {
    private JellyfinUrlPolicy() { }

    static String withoutApiKey(String value) throws IOException {
        if (value == null || value.length() > 8192) throw new IOException("Invalid Jellyfin playback URL");
        final int fragmentAt = value.indexOf('#');
        final int queryAt = value.indexOf('?');
        if (queryAt < 0 || (fragmentAt >= 0 && queryAt > fragmentAt)) return value;
        final int queryEnd = fragmentAt >= 0 ? fragmentAt : value.length();
        String query = value.substring(queryAt + 1, queryEnd);
        StringBuilder kept = new StringBuilder();
        for (String pair : query.split("&", -1)) {
            if (pair.isEmpty()) continue;
            int equals = pair.indexOf('=');
            String rawKey = equals < 0 ? pair : pair.substring(0, equals);
            final String key;
            try { key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name()); }
            catch (Exception invalid) { throw new IOException("Invalid Jellyfin playback query", invalid); }
            if ("api_key".equalsIgnoreCase(key)) continue;
            if (kept.length() > 0) kept.append('&');
            kept.append(pair);
        }
        return value.substring(0, queryAt)
            + (kept.length() == 0 ? "" : "?" + kept)
            + (fragmentAt < 0 ? "" : value.substring(fragmentAt));
    }
}
