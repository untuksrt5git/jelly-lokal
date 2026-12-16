package me.champdev.weblock;

import android.app.Application;
import android.content.pm.PackageManager;
import android.app.UiModeManager;
import android.content.res.Configuration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class App extends Application {
    static final ExecutorService io = Executors.newFixedThreadPool(3);
    static boolean tv;
    @Override public void onCreate() {
        super.onCreate();
        UiModeManager ui = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        tv = (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
            || getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }
}
