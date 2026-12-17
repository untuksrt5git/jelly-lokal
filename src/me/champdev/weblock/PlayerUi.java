package me.champdev.weblock;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.util.LruCache;
import android.view.View;
import android.widget.Toast;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared Jelly Lokal player/library primitives, independent from the legacy Home screen. */
final class PlayerUi {
    static final int ACCENT = 0xFF28B8FF;

    // Shared bounded bitmap cache for Jellyfin artwork, used by library and player.
    static final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>(
            (int) Math.min(Runtime.getRuntime().maxMemory() / 6, 64L << 20)) {
        @Override protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getAllocationByteCount();
        }
    };
    static final java.util.concurrent.ExecutorService imagePool =
        java.util.concurrent.Executors.newFixedThreadPool(3);
    static final Map<String, List<java.util.function.Consumer<Bitmap>>> loading = new HashMap<>();
    static final Map<String, Long> failed = new java.util.concurrent.ConcurrentHashMap<>();
    static final long IMAGE_DISK_MAX = 200L << 20;

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** A turning arc, drawn frame by frame from the clock. The stock ProgressBar stands still where the system's animations are off (Mi TV), which looks like a hang. */
    static class Spinner extends View {
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Spinner(Context c) {
            super(c);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setColor(ACCENT);
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            float side = Math.min(getWidth(), getHeight()), w = side / 9;
            float x = (getWidth() - side) / 2 + w, y = (getHeight() - side) / 2 + w;
            paint.setStrokeWidth(w);
            cv.rotate(android.os.SystemClock.uptimeMillis() % 900 * 0.4f, getWidth() / 2f, getHeight() / 2f);   // a turn in 0.9 s
            cv.drawArc(x, y, x + side - 2 * w, y + side - 2 * w, 0, 270, false, paint);
            postInvalidateOnAnimation();   // only while it is drawn: hidden, it stops
        }
    }

    static GradientDrawable rounded(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    static Runnable holdRun;
    static boolean held;   // a Back hold already sent us Home: the release must not go back one more screen

    /**
     * Holding Back for 3 seconds goes Home from any screen (a remote has no Home button on screen). Call it first in dispatchKeyEvent;
     * true means the key is used up (the release that ends a hold). A normal press is left to the screen.
     */
    static boolean holdBack(Activity a, android.view.KeyEvent e) {
        if (e.getKeyCode() != android.view.KeyEvent.KEYCODE_BACK) return false;
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0 && a.getClass() != JellyfinActivity.class) {
                App.main.removeCallbacks(holdRun);
                held = false;
                holdRun = () -> { held = true; Toast.makeText(App.app, App.t(R.string.home_going), Toast.LENGTH_SHORT).show(); goHome(a); };
                App.main.postDelayed(holdRun, 3000);
            }
            return held;
        }
        App.main.removeCallbacks(holdRun);
        boolean was = held;
        held = false;
        return was;
    }

    static void goHome(Activity a) {
        a.startActivity(new Intent(a, JellyfinActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    static void show(ImageView into, Bitmap bitmap, View placeholder) {
        into.setImageBitmap(bitmap);
        if (placeholder != null) placeholder.setVisibility(View.GONE);
    }

    static Bitmap anySize(String url) {
        for (Map.Entry<String, Bitmap> e : images.snapshot().entrySet()) if (e.getKey().startsWith(url + "@")) return e.getValue();
        return null;
    }

    void show(ImageView into, Bitmap b, View placeholder) {
        into.setImageBitmap(b);
        if (placeholder != null) placeholder.setVisibility(View.GONE);
    }

    /** Jellyfin artwork uses the configured server origin only, with no credential redirects. */
    private static InputStream openImageStream(String address) throws Exception {
        java.net.URL target = new java.net.URL(address);
        JellyfinNetworkPolicy.validateConfiguredMedia(App.app, target);
        String token = SecretStore.get(App.app, "jellyfin_token");
        if (token.isEmpty()) throw new SecurityException("Jellyfin session is unavailable");
        java.net.HttpURLConnection connection = JellyfinNetworkPolicy.openConnection(App.app, target);
        connection.setConnectTimeout(9000);
        connection.setReadTimeout(15000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "image/*");
        connection.setRequestProperty("X-Emby-Token", token);
        try {
            int status = connection.getResponseCode();
            long length = connection.getContentLengthLong();
            if (status < 200 || status >= 300 || length > 8L * 1024 * 1024) {
                throw new IOException(status >= 300 && status < 400
                    ? "Jellyfin image redirect blocked" : status < 200 || status >= 300
                    ? "Jellyfin image HTTP " + status : "Jellyfin image exceeds the 8 MB limit");
            }
            return new java.io.FilterInputStream(connection.getInputStream()) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { connection.disconnect(); }
                }
            };
        } catch (Exception error) {
            connection.disconnect();
            throw error;
        }
    }

    static Bitmap fetch(String url) {
        return fetch(url, 480, "");
    }

    /** Pictures nobody has looked at for 60 days leave the disk (reading one counts as looking), and the oldest go first when the folder passes 200 MB. */
    static void trimImages() {
        File[] all = new File(App.app.getFilesDir(), "img").listFiles();
        if (all == null) return;
        long old = System.currentTimeMillis() - 60L * 24 * 3600 * 1000, total = 0;
        java.util.Arrays.sort(all, java.util.Comparator.comparingLong(File::lastModified).reversed());   // newest first
        for (File f : all) {
            total += f.length();
            boolean stale = f.getName().endsWith(".tmp") && System.currentTimeMillis() - f.lastModified() > 3600000;   // not one being written now
            if (f.lastModified() < old || total > IMAGE_DISK_MAX || stale) f.delete();
        }
    }

    static Bitmap fetch(String url, int min) {
        return fetch(url, min, "");
    }

    static Bitmap fetch(String url, int min, String referer) {
        Long bad = failed.get(url);
        if (bad != null && System.currentTimeMillis() - bad < 90 * 1000) return null;   // short cooldown: transient host failures can recover quickly
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1").digest(url.getBytes("UTF-8"));
            StringBuilder name = new StringBuilder();
            for (byte x : sha) name.append(String.format("%02x", x));
            // Kept in app storage (not cache) so Continue watching posters survive cache clears
            File dir = new File(App.app.getFilesDir(), "img");
            dir.mkdirs();
            File f = new File(dir, name.toString());
            if (!f.exists()) {
                File tmp = new File(dir, name + "." + Thread.currentThread().getId() + ".tmp");   // two sizes of one picture can load at once
                Exception downloadError = null;
                for (int attempt = 0; attempt < 2; attempt++) {
                    try (InputStream in = openImageStream(url); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[16384];
                        long total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            total += n;
                            if (total > 8L * 1024 * 1024) throw new IOException("Image exceeds the 8 MB limit");
                            out.write(buf, 0, n);
                        }
                        downloadError = null;
                        break;
                    } catch (Exception e) {
                        downloadError = e;
                        tmp.delete();
                        if (attempt == 0) {
                            try { Thread.sleep(450); } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new IOException("Image retry interrupted", interrupted);
                            }
                        }
                    }
                }
                if (downloadError != null) throw downloadError;
                if (!tmp.renameTo(f)) return null;
            } else if (System.currentTimeMillis() - f.lastModified() > 24L * 3600 * 1000) f.setLastModified(System.currentTimeMillis());
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) {
                android.util.Log.w("JellyLokalPoster", "Invalid image bounds; mime=" + o.outMimeType
                    + ", bytes=" + f.length() + ", host=" + android.net.Uri.parse(url).getHost());
            } else {
                android.util.Log.d("JellyLokalPoster", "Image bounds=" + o.outWidth + "x" + o.outHeight
                    + ", mime=" + o.outMimeType + ", host=" + android.net.Uri.parse(url).getHost());
            }
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= min) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            // No bigger than it is shown: a 500 px poster on a 280 px card was four times the memory it needed
            int w = o.outWidth / o.inSampleSize;
            if (w > min * 1.2f) { o.inScaled = true; o.inDensity = w; o.inTargetDensity = min; }
            // Photos on cards need no see-through layer: half the memory (big backdrops keep full colour for their soft shades)
            if (min <= 400 && "image/jpeg".equals(o.outMimeType)) o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b != null) b.setDensity(Bitmap.DENSITY_NONE);   // the scaling above was ours, not a screen density
            if (b == null) {
                android.util.Log.w("JellyLokalPoster", "Bitmap decode failed; mime=" + o.outMimeType
                    + ", bounds=" + o.outWidth + "x" + o.outHeight + ", bytes=" + f.length()
                    + ", host=" + android.net.Uri.parse(url).getHost());
                f.delete();
                failed.put(url, System.currentTimeMillis());
            }
            return b;
        } catch (Exception e) {
            android.util.Log.w("JellyLokalPoster", "Poster fetch failed; host=" + android.net.Uri.parse(url).getHost()
                + ", reason=" + e.getClass().getSimpleName() + ": " + e.getMessage());
            failed.put(url, System.currentTimeMillis());
            return null;
        } catch (OutOfMemoryError e) {
            images.evictAll();
            return null;
        }
    }

}
