package me.champdev.weblock;

public final class JellyfinImagePolicyTest {
    public static void main(String[] args) {
        yes(JellyfinImagePolicy.allowDimensions(1920, 1080));
        yes(JellyfinImagePolicy.allowDimensions(16384, 1));
        no(JellyfinImagePolicy.allowDimensions(0, 100));
        no(JellyfinImagePolicy.allowDimensions(-1, 100));
        no(JellyfinImagePolicy.allowDimensions(16385, 100));
        no(JellyfinImagePolicy.allowDimensions(12000, 12000));
        eq(1, JellyfinImagePolicy.sampleSize(320, 180, 360));
        eq(4, JellyfinImagePolicy.sampleSize(1920, 1080, 360));
        System.out.println("all Jellyfin image policy tests pass");
    }
    private static void yes(boolean v) { if (!v) throw new AssertionError("expected allow"); }
    private static void no(boolean v) { if (v) throw new AssertionError("expected deny"); }
    private static void eq(int a, int b) { if (a != b) throw new AssertionError(a + " != " + b); }
}
