package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.bridge.Bridge;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Base shared by the BT arsenal host and its tab fragments: executor, prefs
// helper and terminal launchers.
class BTShared extends Fragment {
    static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    Activity activity;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getContext();
        activity = getActivity();
    }

    public static class PreferencesData {
        public static void saveString(Context context, String key, String value) {
            if (context != null) {
                SharedPreferences sharedPrefs = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
                sharedPrefs.edit().putString(key, value).apply();
            }
        }

        public static String getString(Context context, String key, String defaultValue) {
            if (context != null) {
                SharedPreferences sharedPrefs = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
                return sharedPrefs.getString(key, defaultValue);
            }
            return defaultValue;
        }
    }

    ////
    // Bridge side functions
    ////

    public void run_cmd(String cmd) {
        Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
        activity.startActivity(intent);
    }

    // Helper: open TerminalFragment with an initial command when in-app terminal is enabled;
    // otherwise launch the external NeoTerm bridge.
    public void run_cmd_inapp(@NonNull String cmd) {
        Activity act = getActivity();
        Context ctx = getContext();
        boolean inapp = ctx != null && ctx.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE)
                .getBoolean("inapp_terminal_enabled", false);
        if (inapp) {
            try {
                if (act instanceof androidx.appcompat.app.AppCompatActivity) {
                    androidx.appcompat.app.AppCompatActivity app = (androidx.appcompat.app.AppCompatActivity) act;
                    TerminalFragment tf = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
                    app.getSupportFragmentManager()
                            .beginTransaction()
                            .replace(R.id.container, tf)
                            .addToBackStack(null)
                            .commitAllowingStateLoss();
                    return;
                }
            } catch (Throwable t) {
                // Ignore and fallback
            }
        }
        run_cmd(cmd);
    }
}
