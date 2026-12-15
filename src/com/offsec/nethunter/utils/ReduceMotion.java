package com.offsec.nethunter.utils;

import android.content.Context;
import android.provider.Settings;

/**
 * Reduced motion: the same probe that parks the snowfall — animator duration
 * scale 0 means the user asked for no app-driven motion. Framework widgets
 * (ripples, spinners, window transitions) already obey the setting; this gates
 * the motion the app drives itself and the things that ignore it outright,
 * like AnimatedVectorDrawable, which plays at full speed at any scale.
 */
public final class ReduceMotion {
    private ReduceMotion() {}

    /** True when the system animation scale is off. */
    public static boolean enabled(Context c) {
        return Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
    }
}
