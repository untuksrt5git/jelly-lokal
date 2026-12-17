package me.champdev.weblock;

public final class MediaUrlTest {
    private static int failures;

    private static void check(String name, String got, String expected) {
        if (!expected.equals(got)) {
            failures++;
            System.out.println("FAIL " + name + ": got " + got + " want " + expected);
        }
    }

    public static void main(String[] args) {
        check("plain media query stripped",
            MediaUrl.path("https://cdn.example/VIDEO.MP4?token=abc#part"),
            "https://cdn.example/video.mp4");
        check("proxy target unwrapped",
            MediaUrl.path("https://site.example/proxy/hls?url=https%3A%2F%2Fcdn.example%2Fhls%2Fmaster.m3u8%3Ftoken%3D1"),
            "https://cdn.example/hls/master.m3u8");
        check("media URL referrer query is not unwrapped",
            MediaUrl.path("https://cdn.example/hls/master.m3u8?ref=https%3A%2F%2Fsite.example%2Fwatch"),
            "https://cdn.example/hls/master.m3u8");
        check("plain strips fragment",
            MediaUrl.plain("content://media/video?id=10#fragment"),
            "content://media/video");
        check("null path",
            MediaUrl.path(null), "");
        check("empty path",
            MediaUrl.path(""), "");
        if (failures != 0) throw new AssertionError(failures + " media URL tests failed");
        System.out.println("all media URL tests pass");
    }
}
