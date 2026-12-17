package me.champdev.weblock;

public final class JellyfinHeaderPolicyTest {
    public static void main(String[] args) {
        yes(JellyfinHeaderPolicy.allow("Referer", "https://media.local/page"));
        yes(JellyfinHeaderPolicy.allow("Origin", "https://media.local"));
        yes(JellyfinHeaderPolicy.allow("User-Agent", "JellyLokal/1"));
        no(JellyfinHeaderPolicy.allow("Host", "evil.example"));
        no(JellyfinHeaderPolicy.allow("Cookie", "sid=secret"));
        no(JellyfinHeaderPolicy.allow("Authorization", "Bearer secret"));
        no(JellyfinHeaderPolicy.allow("X-Emby-Token", "secret"));
        no(JellyfinHeaderPolicy.allow("X-Test", "ok\\r\\nHost: evil.example"));
        no(JellyfinHeaderPolicy.allow("X-Test", repeat('a', 8193)));
        System.out.println("all Jellyfin header policy tests pass");
    }
    private static String repeat(char c, int count) {
        StringBuilder b = new StringBuilder(count);
        for (int i = 0; i < count; i++) b.append(c);
        return b.toString();
    }
    private static void yes(boolean value) { if (!value) throw new AssertionError("expected allow"); }
    private static void no(boolean value) { if (value) throw new AssertionError("expected deny"); }
}
