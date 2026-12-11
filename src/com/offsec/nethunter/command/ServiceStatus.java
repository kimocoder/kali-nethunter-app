package com.offsec.nethunter.command;

import android.content.Context;

import com.offsec.nethunter.R;

/** Real service state for status rows; never inferred from a toggle's position or button text. */
public enum ServiceStatus {
    ON,
    OFF,
    RUNNING,
    ERROR,
    UNKNOWN;

    public static ServiceStatus of(boolean on) { return on ? ON : OFF; }

    public boolean isOn() { return this == ON; }

    /** The word for a status chip (view_tech_status_row), tinted by system_status_* at the call site. */
    public String label(Context context) {
        switch (this) {
            case ON: return context.getString(R.string.nh_cmd_status_on);
            case OFF: return context.getString(R.string.nh_cmd_status_off);
            case RUNNING: return context.getString(R.string.nh_cmd_status_running);
            case ERROR: return context.getString(R.string.nh_cmd_status_error);
            default: return context.getString(R.string.nh_cmd_status_unknown);
        }
    }
}
