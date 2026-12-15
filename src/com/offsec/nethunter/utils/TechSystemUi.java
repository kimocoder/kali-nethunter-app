package com.offsec.nethunter.utils;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.Window;

import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.offsec.nethunter.R;

/**
 * Blends the system bars into the app: both bars take the DayNight @color/system_bg, and the
 * icon appearance (light vs dark) is derived from that colour's luminance, so night mode gets
 * light icons and day mode dark ones without touching the theme XML.
 */
public final class TechSystemUi {
    private TechSystemUi() {}

    /**
     * Call from every Activity's onCreate, after super.onCreate(). Colors the status and
     * navigation bars with the screen background resolved on the activity context, so the
     * DayNight theme picks @color/system_bg from values/ or values-night/ automatically.
     */
    public static void apply(Activity activity) {
        // Resolve on the ACTIVITY context (not the application one) for DayNight to kick in.
        int bg = ContextCompat.getColor(activity, R.color.system_bg);
        boolean lightBackground = isLight(bg);

        Window window = activity.getWindow();
        window.setStatusBarColor(bg);
        window.setNavigationBarColor(bg);

        // Compat no-ops the unsupported appearances below the API where they exist (status bar
        // icons 23, nav bar icons 27), so it is safe to hand it the controller on every device.
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller == null) return;
        // "Light status bars" means DARK icons, which is what a light background needs.
        controller.setAppearanceLightStatusBars(lightBackground);
        if (Build.VERSION.SDK_INT >= 27) {
            controller.setAppearanceLightNavigationBars(lightBackground);
        }
    }

    /**
     * WCAG relative luminance: sRGB channels linearized, then Rec. 709 luma-weighted.
     * Above 0.5 counts as a light background, i.e. it needs dark system-bar icons.
     * (system_bg day #F4F6F8 -> ~0.93 light; night #0B0E14 -> ~0.003 dark.)
     */
    private static boolean isLight(int color) {
        return relativeLuminance(Color.red(color)) * 0.2126f
                + relativeLuminance(Color.green(color)) * 0.7152f
                + relativeLuminance(Color.blue(color)) * 0.0722f > 0.5f;
    }

    private static float relativeLuminance(int channel) {
        float c = channel / 255f;
        return c <= 0.03928f ? c / 12.92f : (float) Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
