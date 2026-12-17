package me.champdev.weblock;

import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** URL path normalization shared by local playback/download code; no webpage sniffing or provider dependencies. */
final class MediaUrl {
    private static final Pattern CARRIED = Pattern.compile(
        "[?&][^=&]+=(https?(?::|%3A)[^&]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEDIA = Pattern.compile(
        "(?i)\\.(m3u8|mpd|flv|vtt|srt)$");

    private MediaUrl() { }

    /** Unwraps a proxy's encoded target only when the outer URL is not itself a media file. */
    static String path(String address) {
        if (address == null || address.isEmpty()) return "";
        String url = address;
        Matcher carried = CARRIED.matcher(url);
        if (!MEDIA.matcher(plain(url)).find() && carried.find()) {
            try {
                String inner = URLDecoder.decode(carried.group(1), "UTF-8");
                if (inner.startsWith("http")) url = inner;
            } catch (Exception ignored) { }
        }
        return plain(url).toLowerCase(Locale.ROOT);
    }

    /** Removes a query and fragment from an address. */
    static String plain(String address) {
        if (address == null) return "";
        int end = address.length();
        for (char marker : new char[]{'?', '#'}) {
            int at = address.indexOf(marker);
            if (at >= 0 && at < end) end = at;
        }
        return address.substring(0, end);
    }
}
