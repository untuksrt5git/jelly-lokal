package me.champdev.weblock;

import android.app.Application;
import android.app.UiModeManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Application bootstrap for the dedicated Jelly Lokal client. */
public class App extends Application {
    static App app;
    static SharedPreferences prefs;
    static final Handler main = new Handler(Looper.getMainLooper());
    static final ExecutorService io = Executors.newFixedThreadPool(4);
    static boolean tv;

    // The manifest package is fixed to Jelly Lokal. Compile-time constant so
    // legacy website/WARP branches guarded by this flag are removed by javac.
    static final boolean jellyfinOnly = true;

    static String flavor = "";   // "tv" or "android": selects the appropriate APK flavor

    /** Localized UI text from res/values-xx/strings_*.xml, English otherwise. */
    static String t(int id, Object... args) {
        return args.length == 0 ? app.getString(id) : app.getString(id, args);
    }

    /** Region preference retained for shared player labels; empty means unknown/disabled. */
    static String region() {
        String set = prefs.getString("region", "");
        if (!set.isEmpty()) return set.equals("-") ? "" : set;
        String country = "";
        try {
            android.telephony.TelephonyManager tm = app.getSystemService(android.telephony.TelephonyManager.class);
            if (tm != null) country = tm.getNetworkCountryIso();
            if ((country == null || country.isEmpty()) && tm != null) country = tm.getSimCountryIso();
        } catch (RuntimeException ignored) { }
        try {
            if (country == null || country.isEmpty())
                country = android.icu.util.TimeZone.getRegion(java.util.TimeZone.getDefault().getID());
        } catch (RuntimeException ignored) { }
        if (country == null || country.length() != 2) country = java.util.Locale.getDefault().getCountry();
        return country.toUpperCase(java.util.Locale.ROOT);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL) PlayerUi.images.evictAll();
    }

    @Override public void onCreate() {
        super.onCreate();
        app = this;

        // Keep the existing preference namespace so Jellyfin address, theme and
        // playback settings survive the repository/product separation.
        prefs = getSharedPreferences("fmhyplay", MODE_PRIVATE);

        // Each APK carries a small flavor marker. Old installs fall back to device mode.
        try (java.io.InputStream in = getAssets().open("flavor")) {
            byte[] bytes = new byte[16];
            int count = in.read(bytes);
            flavor = new String(bytes, 0, Math.max(0, count)).trim();
        } catch (java.io.IOException ignored) { }

        boolean looksLikeTv = getSystemService(UiModeManager.class).getCurrentModeType()
                == Configuration.UI_MODE_TYPE_TELEVISION
            || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        tv = !flavor.equals("android") && looksLikeTv;
    }
}
