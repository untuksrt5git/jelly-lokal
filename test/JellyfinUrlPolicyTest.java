package me.champdev.weblock;

public final class JellyfinUrlPolicyTest {
    public static void main(String[] args) throws Exception {
        eq("https://media.local/Videos/1?MediaSourceId=abc&static=true",
            JellyfinUrlPolicy.withoutApiKey("https://media.local/Videos/1?api_key=secret&MediaSourceId=abc&static=true"));
        eq("http://192.168.1.5:8096/stream?X=1#part",
            JellyfinUrlPolicy.withoutApiKey("http://192.168.1.5:8096/stream?X=1&%61pi_key=secret#part"));
        eq("https://media.local/stream",
            JellyfinUrlPolicy.withoutApiKey("https://media.local/stream?api_key=secret"));
        eq("https://media.local/stream?X=1&Y=two",
            JellyfinUrlPolicy.withoutApiKey("https://media.local/stream?X=1&Y=two"));
        System.out.println("all Jellyfin URL credential tests pass");
    }
    private static void eq(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but got " + actual);
    }
}
