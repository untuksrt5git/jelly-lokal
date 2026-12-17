package me.champdev.weblock;

/** Validates untrusted playback request headers before they reach HttpURLConnection. */
final class JellyfinHeaderPolicy {
    private JellyfinHeaderPolicy() { }

    static boolean allow(String name, String value) {
        if (name == null || value == null || name.length() > 128 || value.length() > 8192
                || !name.matches("[!#$%&'*+.^_|~0-9A-Za-z-]+")
                || value.indexOf('\\r') >= 0 || value.indexOf('\\n') >= 0) return false;
        String key = name.toLowerCase(java.util.Locale.ROOT);
        return !(key.equals("host") || key.equals("cookie") || key.equals("authorization")
                || key.equals("x-emby-token") || key.equals("content-length")
                || key.equals("connection") || key.equals("transfer-encoding")
                || key.equals("proxy-authorization") || key.startsWith("proxy-"));
    }
}
