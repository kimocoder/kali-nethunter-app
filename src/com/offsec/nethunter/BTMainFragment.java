package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Main tab of the Bluetooth arsenal: hci interfaces, bluebinder/dbus/bluetooth
// services, airplane mode and device scanning.
public class BTMainFragment extends BTShared {
    private Context context;
    final ShellExecuter exe = new ShellExecuter();
    private String selected_iface;
    String selected_addr;
    String selected_class;
    String selected_name;
    private final java.util.concurrent.atomic.AtomicBoolean airplaneWatcherBusy =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private int airplaneOffColor = 0xFF4D4D4D;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
    }

    @Override
    public void onResume(){
        super.onResume();
        ensureAirplaneWatcher();
        final View root = getView();
        if (root != null) {
            EXEC.execute(() -> refresh(root));

            final ImageButton btn = root.findViewById(R.id.airplaneModeButton);
            if (btn != null) {
                btn.setEnabled(true);
                btn.setAlpha(1f);
            }
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "airplane-sync");
                t.setDaemon(true);
                return t;
            }).execute(() -> {
                try {
                    ShellExecuter lx = new ShellExecuter();
                    final boolean on = "1".equals(
                            lx.RunAsRootOutput("settings get global airplane_mode_on").trim());
                    if (isAdded()) {
                        requireActivity().runOnUiThread(() -> applyAirplaneButtonStyle(btn, on));
                    }
                } catch (Throwable ignored) { }
            });
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {

        View rootView = inflater.inflate(R.layout.bt_main, container, false);
        SharedPreferences sharedpreferences = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        // Detecting watch
        final TextView BTMainDesc = rootView.findViewById(R.id.bt_maindesc);
        final TextView BTIface = rootView.findViewById(R.id.bt_if);
        final TextView BTService = rootView.findViewById(R.id.bt_service);

        Boolean iswatch = sharedpreferences.getBoolean("running_on_wearos", false);
        if (iswatch) {
            BTMainDesc.setVisibility(View.GONE);
            BTIface.setText(R.string.bt_interface);
            BTService.setText(R.string.bt_service);
        }

        // First run
        Boolean setupdone = sharedpreferences.getBoolean("bt_setup_done", false);
        if (!setupdone.equals(true)) {
            BTFragment host = (BTFragment) getParentFragment();
            if (iswatch) host.SetupDialogWatch();
            else host.SetupDialog();
        }

        // rfcomm iface
        File bt_rfcomm = new File("/dev/bluetooth/rfcomm/0");
        if (!bt_rfcomm.exists()) {
            exe.RunAsRoot("mkdir -p /dev/bluetooth/rfcomm; " +
                    "mknod -m 666 /dev/bluetooth/rfcomm/0 c 216 0; " +
                    "mknod --mode=666 /dev/rfcomm0 c 216 0");
        }

        final Spinner ifaces = rootView.findViewById(R.id.hci_interface);

        // Bluebinder or bt_smd
        final TextView Binder = rootView.findViewById(R.id.bluebinder);
        File bt_smd = new File("/sys/module/hci_smd/parameters/hcismd_set");
        if (bt_smd.exists()) {
            Binder.setText(R.string.bt_smd);
        }

        // Bluetooth interfaces
        EXEC.execute(() -> {
            String outputHCI = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep hci | cut -d: -f1");
            ArrayList<String> hciIfaces = new ArrayList<>();
            if (outputHCI.isEmpty()) {
                hciIfaces.add("None");
            } else {
                String[] ifacesArray = outputHCI.split("\n");
                hciIfaces.addAll(Arrays.asList(ifacesArray));
            }
            if (isAdded()) requireActivity().runOnUiThread(() -> ifaces.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, hciIfaces)));
        });

        ifaces.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_iface = parentView.getItemAtPosition(pos).toString();
                sharedpreferences.edit().putInt("selected_iface", ifaces.getSelectedItemPosition()).apply();
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
                // TODO document why this method is empty
            }
        });

        // Refresh Status
        ImageButton RefreshStatus = rootView.findViewById(R.id.refreshStatus);
        RefreshStatus.setOnClickListener(v -> refresh(rootView));

        final ImageButton AirplaneModeButton = rootView.findViewById(R.id.airplaneModeButton);
        final java.util.concurrent.atomic.AtomicBoolean airplaneBusy =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        // Copy refresh's exact background so both tiles match pixel-perfect.
        if (RefreshStatus != null && AirplaneModeButton != null) {
            android.graphics.drawable.Drawable rb = RefreshStatus.getBackground();
            if (rb != null && rb.getConstantState() != null) {
                AirplaneModeButton.setBackground(rb.getConstantState().newDrawable().mutate());
            }
            airplaneOffColor = extractFillColor(AirplaneModeButton.getBackground());
        }

        applyAirplaneButtonStyle(AirplaneModeButton, false);

        AirplaneModeButton.setOnClickListener(v -> {
            if (!airplaneBusy.compareAndSet(false, true)) return;

            // Immediate press feedback (scale only).
            // The icon AVD is started later, only if Bluebinder is NOT running.
            v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90)
                    .withEndAction(() -> v.animate()
                            .scaleX(1f).scaleY(1f).setDuration(120).start())
                    .start();

            final ExecutorService planeExec = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "bt-airplane");
                t.setDaemon(true);
                return t;
            });
            planeExec.execute(() -> {
                final ShellExecuter lx = new ShellExecuter();
                String errMsg = null;
                boolean turnedOn = false;
                try {
                    String bb = lx.RunAsRootOutput("pidof bluebinder").trim();
                    if (!bb.isEmpty()) {
                        errMsg = "BT Arsenal is busy, disable bluebinder first";
                        turnedOn = "1".equals(
                                lx.RunAsRootOutput("settings get global airplane_mode_on").trim());
                    } else {
                        // Bluebinder is not running — safe to play the AVD.
                        if (isAdded()) {
                            requireActivity().runOnUiThread(() -> {
                                try {
                                    android.graphics.drawable.Drawable d = AirplaneModeButton.getDrawable();
                                    if (d instanceof android.graphics.drawable.Animatable) {
                                        ((android.graphics.drawable.Animatable) d).start();
                                    }
                                } catch (Throwable ignored) { }
                            });
                        }

                        boolean airOn = "1".equals(
                                lx.RunAsRootOutput("settings get global airplane_mode_on").trim());
                        if (airOn) {
                            // Toggle OFF — per-radio restore
                            String btRaw   = lx.RunAsRootOutput("settings get global bluetooth_on").trim();
                            String wifiRaw = lx.RunAsRootOutput("settings get global wifi_on").trim();
                            String dataRaw = lx.RunAsRootOutput("settings get global mobile_data").trim();
                            java.util.List<String> c = new java.util.ArrayList<>();
                            c.add("settings put global airplane_mode_on 0");
                            c.add("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false");
                            if (!"1".equals(wifiRaw)) c.add("svc wifi enable");
                            if (!"1".equals(dataRaw)) c.add("svc data enable");
                            if (!"1".equals(btRaw)) {
                                c.add("settings put global bluetooth_on 1");
                                c.add("am broadcast -a android.bluetooth.adapter.action.STATE_CHANGED " +
                                        "--ei android.bluetooth.adapter.extra.STATE 12 " +
                                        "--ei android.bluetooth.adapter.extra.PREVIOUS_STATE 10");
                                c.add("svc bluetooth enable");
                            }
                            lx.RunAsRoot(c.toArray(new String[0]));
                            turnedOn = false;
                        } else {
                            // Toggle ON — kill radios
                            lx.RunAsRoot(new String[]{
                                    "svc bluetooth disable",
                                    "svc wifi disable",
                                    "svc data disable"
                            });
                            lx.RunAsRoot(new String[]{
                                    "settings put global bluetooth_on 0",
                                    "am broadcast -a android.bluetooth.adapter.action.STATE_CHANGED " +
                                            "--ei android.bluetooth.adapter.extra.STATE 10 " +
                                            "--ei android.bluetooth.adapter.extra.PREVIOUS_STATE 12",
                                    "settings put global airplane_mode_on 1",
                                    "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true"
                            });
                            turnedOn = true;
                        }
                    }
                } catch (Throwable t) {
                    errMsg = "Airplane toggle failed: " + t.getMessage();
                }

                final String fErr = errMsg;
                final boolean fOn = turnedOn;
                final boolean fOk = (errMsg == null);

                try {
                    if (isAdded()) {
                        requireActivity().runOnUiThread(() -> {
                            applyAirplaneButtonStyle(AirplaneModeButton, fOn);
                            AirplaneModeButton.setAlpha(1f);
                            AirplaneModeButton.setEnabled(true);
                            if (fOn) ensureAirplaneWatcher();
                            if (fOk) refresh(rootView);
                            if (fErr != null) {
                                Toast.makeText(requireActivity().getApplicationContext(),
                                        fErr, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                } catch (Throwable ignored) { }
                finally {
                    airplaneBusy.set(false);
                    planeExec.shutdown();
                }
            });
        });

        // Initial refresh
        refresh(rootView);

        // Internal bluetooth support
        final Button bluebinderButton = rootView.findViewById(R.id.bluebinder_button);
        final Button dbusButton = rootView.findViewById(R.id.dbus_button);
        final Button btButton = rootView.findViewById(R.id.bt_button);
        final Button hciButton = rootView.findViewById(R.id.hci_button);
        File hwbinder = new File("/dev/hwbinder");
        File vhci = new File("/dev/vhci");

        bluebinderButton.setOnClickListener( v -> {
            if (bluebinderButton.getText().equals("Start")) {
                if (!bt_smd.exists() && !hwbinder.exists() && !vhci.exists()) {
                    final MaterialAlertDialogBuilder confirmbuilder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
                    confirmbuilder.setTitle("Internal bluetooth support disabled");
                    confirmbuilder.setMessage("Your device does not support hwbinder, vhci, or bt_smd. Make sure your kernel config has the recommended drivers enabled in order to use internal bluetooth.");
                    confirmbuilder.setPositiveButton("Sure", (dialogInterface, i) -> {
                        bluebinderButton.setEnabled(false);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            bluebinderButton.setTextColor(getResources().getColor(R.color.translucent_white, requireContext().getTheme()));
                        } else {
                            bluebinderButton.setTextColor(Color.WHITE);
                        }
                        dialogInterface.cancel();
                    });
                    confirmbuilder.setNegativeButton("Try anyway", (dialogInterface, i) -> dialogInterface.cancel());
                    final AlertDialog alert = confirmbuilder.create();
                    alert.show();
                } else {
                    if (bt_smd.exists()) {
                        exe.RunAsRoot(new String[]{"svc bluetooth disable"});
                        exe.RunAsRoot(new String[]{"echo 0 > " + bt_smd});
                        exe.RunAsRoot(new String[]{"echo 1 > " + bt_smd});
                        exe.RunAsRoot(new String[]{"svc bluetooth enable"});
                    }
                    else {
                        File bluebinder = new File(NhPaths.CHROOT_PATH() + "/usr/sbin/bluebinder");
                        if (bluebinder.exists()) {
                            exe.RunAsRoot(new String[]{"svc bluetooth disable"});

                            // Run the Bluebinder script
                            run_cmd("echo -ne \"\\033]0;Bluebinder\\007\" && clear;bluebinder || bluebinder;exit");
                            Toast.makeText(requireActivity().getApplicationContext(), "Starting bluebinder...", Toast.LENGTH_SHORT).show();

                            // ----- Restart-safe: after bluebinder is up, if
                            //     airplane mode is ON, turn it OFF + restore
                            //     Wi-Fi/data. Uses getActivity()/getView() instead
                            //     of isAdded() so a background-kill → reopen
                            //     cycle still triggers this on the next start.
                            Executors.newSingleThreadExecutor(r -> {
                                Thread t = new Thread(r, "bb-airplane-restore");
                                t.setDaemon(true);
                                return t;
                            }).execute(() -> {
                                try {
                                    ShellExecuter lx = new ShellExecuter();
                                    String airRaw = lx.RunAsRootOutput("settings get global airplane_mode_on").trim();
                                    if (!"1".equals(airRaw)) return;

                                    final int MAX_MS  = 25000;
                                    final int POLL_MS = 400;
                                    final int NEEDED  = 3;
                                    long t0 = System.currentTimeMillis();
                                    int hits = 0;
                                    while (System.currentTimeMillis() - t0 < MAX_MS) {
                                        Activity act = getActivity();
                                        if (act == null || act.isFinishing()) return;
                                        try { Thread.sleep(POLL_MS); }
                                        catch (InterruptedException ie) { return; }
                                        if (lx.RunAsRootOutput("pidof bluebinder").trim().isEmpty()) { hits = 0; continue; }
                                        String hci = lx.RunAsRootOutput(
                                                NhPaths.APP_SCRIPTS_PATH +
                                                        "/bootkali custom_cmd hciconfig | grep hci | cut -d: -f1"
                                        ).trim();
                                        if (hci.isEmpty()) { hits = 0; continue; }
                                        hits++;
                                        if (hits < NEEDED) continue;

                                        lx.RunAsRoot(new String[]{
                                                "settings put global airplane_mode_on 0",
                                                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false",
                                                "svc wifi enable",
                                                "svc data enable"
                                        });

                                        Activity a2 = getActivity();
                                        if (a2 != null) {
                                            a2.runOnUiThread(() -> {
                                                View r = getView();
                                                if (r != null) {
                                                    ImageButton ab = r.findViewById(R.id.airplaneModeButton);
                                                    applyAirplaneButtonStyle(ab, false);
                                                    refresh(r);
                                                }
                                            });
                                        }
                                        return;
                                    }
                                } catch (Throwable ignored) { }
                            });

                        } else {
                            Toast.makeText(requireActivity().getApplicationContext(), "Bluebinder is not installed. Launching setup..", Toast.LENGTH_SHORT).show();
                            ((BTFragment) getParentFragment()).RunSetup();
                        }
                    }
                    refresh(rootView);
                }
            } else if (bluebinderButton.getText().equals("Stop")) {
                if (bt_smd.exists()) {
                    exe.RunAsRoot(new String[]{"echo 0 > " + bt_smd});
                }
                else {
                    exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd pkill bluebinder;exit"});
                    exe.RunAsRoot(new String[]{"svc bluetooth enable"});
                }
                refresh(rootView);
            }
        });

        // Services
        dbusButton.setOnClickListener( v -> {
            if (dbusButton.getText().equals("Start")) {
                exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service dbus start"});
                refresh(rootView);
            } else if (dbusButton.getText().equals("Stop")) {
                exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service dbus stop"});
                refresh(rootView);
            }
        });

        btButton.setOnClickListener( v -> EXEC.execute(() -> {
            String dbus_statusCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service dbus status | grep dbus");
            if ("dbus is running.".equals(dbus_statusCMD)) {
                boolean start = "Start".contentEquals(btButton.getText());
                exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service bluetooth " + (start ? "start" : "stop")});
                if (isAdded()) requireActivity().runOnUiThread(() -> refresh(rootView));
            } else {
                if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "Enable dbus service first!", Toast.LENGTH_SHORT).show());
            }
        }));

        hciButton.setOnClickListener( v -> {
            if (selected_iface == null || selected_iface.equals("None")) {
                Toast.makeText(requireActivity().getApplicationContext(), "No interface, please refresh or check connections!", Toast.LENGTH_SHORT).show();
                return;
            }
            EXEC.execute(() -> {
                // Verify iface exists before issuing hciconfig
                String present = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep '^" + selected_iface + ":'");
                if (present.isEmpty()) {
                    if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "Selected interface not present", Toast.LENGTH_SHORT).show());
                    return;
                }
                if ("Start".contentEquals(hciButton.getText())) {
                    exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + selected_iface + " up noscan"});
                } else {
                    exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + selected_iface + " down"});
                }
                if (isAdded()) requireActivity().runOnUiThread(() -> refresh(rootView));
            });
        });

        // Scanning
        Button StartScanButton = rootView.findViewById(R.id.start_scan);
        final TextView BTtime = rootView.findViewById(R.id.bt_time);
        ListView targets = rootView.findViewById(R.id.targets);
        ShellExecuter exe = new ShellExecuter();
        File ScanLog = new File(NhPaths.CHROOT_PATH() + "/root/blue.log");
        StartScanButton.setOnClickListener( v -> {
            if (selected_iface == null || selected_iface.equals("None")) {
                Toast.makeText(requireActivity().getApplicationContext(), "No interface selected!", Toast.LENGTH_SHORT).show();
                return;
            }
            EXEC.execute(() -> {
                // Verify iface exists before scanning
                String present = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep '^" + selected_iface + ":'");
                if (present.isEmpty()) {
                    if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "Selected interface not present", Toast.LENGTH_SHORT).show());
                    return;
                }
                String hci_current = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig "+ selected_iface + " | grep 'UP RUNNING' | cut -f2 -d$'\t'");
                if ("UP RUNNING ".equals(hci_current)) {
                    if (isAdded()) requireActivity().runOnUiThread(() -> {
                        final ArrayList<String> scanning = new ArrayList<>();
                        scanning.add("Scanning..");
                        targets.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, scanning));
                    });
                    exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd rm /root/blue.log"});
                    exe.RunAsRoot(new String[]{NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd timeout " + BTtime.getText().toString() + " bluelog -i " + selected_iface + " -ncqo /root/blue.log;hciconfig " + selected_iface + " noscan"});
                    String outputScanLog = exe.RunAsRootOutput("cat " + ScanLog);
                    if (isAdded()) requireActivity().runOnUiThread(() -> {
                        if (!outputScanLog.isEmpty()) {
                            final String[] targetsArray = outputScanLog.split("\n");
                            targets.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, targetsArray));
                        } else {
                            final ArrayList<String> notargets = new ArrayList<>();
                            notargets.add("No devices found");
                            targets.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, notargets));
                        }
                    });
                } else {
                    if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "Interface is down!", Toast.LENGTH_SHORT).show());
                }
            });
        });

        // Target selection
        targets.setOnItemClickListener((adapterView, view, i, l) -> {
            String selected_target = targets.getItemAtPosition(i).toString();
            if (selected_target.equals("No devices found"))
                Toast.makeText(requireActivity().getApplicationContext(), "No target!", Toast.LENGTH_SHORT).show();
            else {
                selected_addr = exe.RunAsRootOutput("echo " + selected_target + " | cut -d , -f 1");
                selected_class = exe.RunAsRootOutput("echo " + selected_target + " | cut -d , -f 2");
                selected_name = exe.RunAsRootOutput("echo " + selected_target + " | cut -d , -f 3");
                PreferencesData.saveString(context, "selected_address", selected_addr);
                PreferencesData.saveString(context, "selected_class", selected_class);
                PreferencesData.saveString(context, "selected_name", selected_name);
                Toast.makeText(requireActivity().getApplicationContext(), "Target selected!", Toast.LENGTH_SHORT).show();
            }
        });
        return rootView;
    }

    private void applyAirplaneButtonStyle(android.widget.ImageButton btn, boolean on) {
        if (btn == null) return;
        try {
            if (on) {
                btn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFF2F2F2));
                btn.setImageTintList(android.content.res.ColorStateList.valueOf(0xFF1C1C1E));
            } else {
                // airplaneOffColor was extracted from refresh's background.
                btn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(airplaneOffColor));
                btn.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
            }
        } catch (Throwable ignored) { }
    }

    // Extracts the solid fill color from a RippleDrawable wrapping a
    // MaterialShapeDrawable (which is what a Material 3 IconButton uses).
    private static int extractFillColor(android.graphics.drawable.Drawable d) {
        if (d == null) return 0xFF4D4D4D;
        try {
            if (d instanceof com.google.android.material.shape.MaterialShapeDrawable) {
                android.content.res.ColorStateList csl =
                        ((com.google.android.material.shape.MaterialShapeDrawable) d).getFillColor();
                if (csl != null) return csl.getDefaultColor();
            }
            if (d instanceof android.graphics.drawable.RippleDrawable) {
                android.graphics.drawable.RippleDrawable rd =
                        (android.graphics.drawable.RippleDrawable) d;
                for (int i = 0; i < rd.getNumberOfLayers(); i++) {
                    int c = extractFillColor(rd.getDrawable(i));
                    if (c != 0xFF4D4D4D) return c;
                }
            }
            if (d instanceof android.graphics.drawable.LayerDrawable) {
                android.graphics.drawable.LayerDrawable ld =
                        (android.graphics.drawable.LayerDrawable) d;
                for (int i = 0; i < ld.getNumberOfLayers(); i++) {
                    int c = extractFillColor(ld.getDrawable(i));
                    if (c != 0xFF4D4D4D) return c;
                }
            }
            if (d instanceof android.graphics.drawable.GradientDrawable) {
                // Fallback for plain <shape> drawables
                // (not exposed by the API; kept for completeness)
            }
        } catch (Throwable ignored) { }
        return 0xFF4D4D4D;
    }

    // Persistent watcher: while airplane mode is ON, poll for hci +
    // bluebinder. When both confirmed (2 consecutive hits), turn
    // airplane OFF and restore Wi-Fi/data. Exits if airplane is
    // turned off manually, or after 10 minutes.
    private void ensureAirplaneWatcher() {
        if (!airplaneWatcherBusy.compareAndSet(false, true)) return;
        Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "airplane-watcher");
            t.setDaemon(true);
            return t;
        }).execute(() -> {
            try {
                ShellExecuter lx = new ShellExecuter();
                final int POLL_MS = 2000;
                final int NEEDED = 2;
                final long MAX_RUNTIME_MS = 10L * 60L * 1000L;
                long t0 = System.currentTimeMillis();
                int hits = 0;

                while (System.currentTimeMillis() - t0 < MAX_RUNTIME_MS) {
                    Activity act = getActivity();
                    if (act == null || act.isFinishing()) return;

                    String airRaw = lx.RunAsRootOutput(
                            "settings get global airplane_mode_on").trim();
                    if (!"1".equals(airRaw)) return;

                    try { Thread.sleep(POLL_MS); }
                    catch (InterruptedException ie) { return; }

                    if (lx.RunAsRootOutput("pidof bluebinder").trim().isEmpty()) {
                        hits = 0;
                        continue;
                    }

                    String hci = lx.RunAsRootOutput(
                            NhPaths.APP_SCRIPTS_PATH +
                                    "/bootkali custom_cmd hciconfig | grep hci | cut -d: -f1"
                    ).trim();

                    if (hci.isEmpty()) { hits = 0; continue; }
                    hits++;
                    if (hits < NEEDED) continue;

                    // Confirmed: hci up + bluebinder alive. Restore.
                    lx.RunAsRoot(new String[]{
                            "settings put global airplane_mode_on 0",
                            "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false",
                            "svc wifi enable",
                            "svc data enable"
                    });

                    Activity a2 = getActivity();
                    if (a2 != null) {
                        a2.runOnUiThread(() -> {
                            View r = getView();
                            if (r != null) {
                                ImageButton ab = r.findViewById(R.id.airplaneModeButton);
                                applyAirplaneButtonStyle(ab, false);
                                refresh(r);
                            }
                        });
                    }
                    return;
                }
            } catch (Throwable ignored) {
            } finally {
                airplaneWatcherBusy.set(false);
            }
        });
    }

    // Refresh main
    private void refresh(View BTFragment) {
        final TextView Binderstatus = BTFragment.findViewById(R.id.BinderStatus);
        final TextView DBUSstatus = BTFragment.findViewById(R.id.DBUSstatus);
        final TextView BTstatus = BTFragment.findViewById(R.id.BTstatus);
        final TextView HCIstatus = BTFragment.findViewById(R.id.HCIstatus);
        final Button bluebinderButton = BTFragment.findViewById(R.id.bluebinder_button);
        final Button dbusButton = BTFragment.findViewById(R.id.dbus_button);
        final Button btButton = BTFragment.findViewById(R.id.bt_button);
        final Button hciButton = BTFragment.findViewById(R.id.hci_button);
        final Spinner ifaces = BTFragment.findViewById(R.id.hci_interface);
        SharedPreferences sharedpreferences = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        EXEC.execute(() -> {
            String outputHCI = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep hci | cut -d: -f1");
            String[] ifacesArray = outputHCI.isEmpty() ? new String[]{"None"} : outputHCI.split("\n");
            int lastiface = sharedpreferences.getInt("selected_iface", 0);

            String binder_statusCMD = exe.RunAsRootOutput("pidof bluebinder");
            File bt_smd = new File("/sys/module/hci_smd/parameters/hcismd_set");

            String dbus_statusCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service dbus status | grep dbus");
            String bt_statusCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service bluetooth status | grep bluetooth");

            // Only query hciconfig for selected iface if it exists in list
            String computedHciStatus = "";
            if (selected_iface != null && !selected_iface.equals("None") && outputHCI.contains(selected_iface)) {
                computedHciStatus = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig "+ selected_iface + " | grep 'UP RUNNING' | cut -f2 -d$'\t'");
            }
            final String hci_statusCMD = computedHciStatus;

            if (isAdded()) requireActivity().runOnUiThread(() -> {
                ifaces.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, ifacesArray));
                if (lastiface < ifacesArray.length) ifaces.setSelection(lastiface);

                if (!bt_smd.exists()) {
                    if (binder_statusCMD.isEmpty()) {
                        Binderstatus.setText(R.string.bt_stopped);
                        bluebinderButton.setText(R.string.bt_start);
                    } else {
                        Binderstatus.setText(R.string.bt_running);
                        bluebinderButton.setText(R.string.bt_stop);
                    }
                } else {
                    if (outputHCI.contains("hci0")) {
                        Binderstatus.setText(R.string.bt_enabled);
                        bluebinderButton.setText(R.string.bt_stop);
                    } else {
                        Binderstatus.setText(R.string.bt_disabled);
                        bluebinderButton.setText(R.string.bt_start);
                    }
                }

                if (dbus_statusCMD.equals("dbus is running.")) {
                    DBUSstatus.setText(R.string.bt_running);
                    dbusButton.setText(R.string.bt_stop);
                } else {
                    DBUSstatus.setText(R.string.bt_stopped);
                    dbusButton.setText(R.string.bt_start);
                }

                if (bt_statusCMD.equals("bluetooth is running.")) {
                    BTstatus.setText(R.string.bt_running);
                    btButton.setText(R.string.bt_stop);
                } else {
                    BTstatus.setText(R.string.bt_stopped);
                    btButton.setText(R.string.bt_start);
                }

                if ("UP RUNNING ".equals(hci_statusCMD)) {
                    HCIstatus.setText(R.string.bt_up);
                    hciButton.setText(R.string.bt_stop);
                } else {
                    HCIstatus.setText(R.string.bt_down);
                    hciButton.setText(R.string.bt_start);
                }
            });
        });
    }
}
