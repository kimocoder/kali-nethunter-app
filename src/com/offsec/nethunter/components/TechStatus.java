package com.offsec.nethunter.components;

import androidx.annotation.ColorRes;
import androidx.annotation.StringRes;

import com.offsec.nethunter.R;

/**
 * Real service states for TechStatusRow and the TechRunBar dot. The
 * system_status_* colors are status-only and never accents (STYLE.md).
 * UNKNOWN has no dedicated token and reads as neutral label gray.
 */
public enum TechStatus {
    ON(R.string.nh_ui_status_on, R.color.system_status_on),
    OFF(R.string.nh_ui_status_off, R.color.system_status_off),
    RUNNING(R.string.nh_ui_status_running, R.color.system_status_running),
    ERROR(R.string.nh_ui_status_error, R.color.system_status_error),
    UNKNOWN(R.string.nh_ui_status_unknown, R.color.system_tab_text);

    public final @StringRes int labelRes;
    public final @ColorRes int colorRes;

    TechStatus(@StringRes int labelRes, @ColorRes int colorRes) {
        this.labelRes = labelRes;
        this.colorRes = colorRes;
    }
}
