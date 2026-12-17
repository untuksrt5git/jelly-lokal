package me.champdev.weblock;

/** Bounds checks for untrusted compressed artwork before bitmap allocation. */
final class JellyfinImagePolicy {
    private static final int MAX_DIMENSION = 16384;
    private static final long MAX_PIXELS = 64L * 1024L * 1024L;
    private JellyfinImagePolicy() { }

    static boolean allowDimensions(int width, int height) {
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION) return false;
        return (long) width * (long) height <= MAX_PIXELS;
    }

    static int sampleSize(int width, int height, int target) {
        if (!allowDimensions(width, height)) throw new IllegalArgumentException("Unsafe image dimensions");
        int safeTarget = Math.max(120, Math.min(2048, target));
        int sample = 1;
        while (Math.max(width, height) / (sample * 2L) >= safeTarget) sample *= 2;
        return sample;
    }
}
