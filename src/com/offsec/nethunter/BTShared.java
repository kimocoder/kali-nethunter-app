package com.offsec.nethunter;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.bridge.Bridge;

import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Base shared by the BT arsenal host and its tab fragments: executor, prefs
// helper, terminal launchers and the runtime permission plumbing.
class BTShared extends Fragment {
    static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    Activity activity;

    private final ActivityResultLauncher<String> btConnectPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) {
                    Toast.makeText(requireActivity().getApplicationContext(), "Bluetooth connect permission granted", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(requireActivity().getApplicationContext(), "Bluetooth connect permission denied", Toast.LENGTH_SHORT).show();
                }
            });

    // Request multiple permissions in one go when needed (Android 12+ BT + storage/media read)
    private final ActivityResultLauncher<String[]> permissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                // Give a compact summary for any critical denials
                boolean btDenied = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Boolean conn = result.get(Manifest.permission.BLUETOOTH_CONNECT);
                    Boolean scan = result.get(Manifest.permission.BLUETOOTH_SCAN);
                    btDenied = (conn != null && !conn) || (scan != null && !scan);
                }
                boolean mediaDenied = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Boolean audio = result.get(Manifest.permission.READ_MEDIA_AUDIO);
                    mediaDenied = (audio != null && !audio);
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Boolean read = result.get(Manifest.permission.READ_EXTERNAL_STORAGE);
                    mediaDenied = (read != null && !read);
                }
                if (btDenied) {
                    Toast.makeText(requireContext(), "Bluetooth permissions denied; some features may be limited.", Toast.LENGTH_SHORT).show();
                }
                if (mediaDenied) {
                    Toast.makeText(requireContext(), "Media permissions denied; file browsing/playback may fail.", Toast.LENGTH_SHORT).show();
                }
            });

    private void ensureRuntimePermissions() {
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            // Request SCAN as well for completeness on API 31+
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        }
        // Media/file read for audio/text selections
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.READ_MEDIA_AUDIO);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }
        if (!missing.isEmpty()) {
            permissionsLauncher.launch(missing.toArray(new String[0]));
        }
    }

    private void ensureAllFilesAccessIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                if (!Environment.isExternalStorageManager()) {
                    Toast.makeText(requireContext(), "Grant 'All files access' to enable file browsing from this screen.", Toast.LENGTH_LONG).show();
                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
                    startActivity(intent);
                }
            } catch (Throwable ignored) { }
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        // Ensure required runtime permissions
        ensureRuntimePermissions();
        ensureAllFilesAccessIfNeeded();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_CONNECT)
                        != PackageManager.PERMISSION_GRANTED) {
            btConnectPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT);
        }
    }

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

    // Helper: open TerminalFragment with an initial command; if not possible, fallback to legacy bridge
    private void run_cmd_inapp(@NonNull String cmd) {
        Activity act = getActivity();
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
        run_cmd(cmd);
    }
}
