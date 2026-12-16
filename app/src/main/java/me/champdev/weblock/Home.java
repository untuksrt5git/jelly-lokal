package me.champdev.weblock;

import android.graphics.drawable.GradientDrawable;

final class Home {
    private Home() { }
    static GradientDrawable rounded(int color, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }
}
