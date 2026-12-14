package com.offsec.nethunter;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.databinding.GpsBinding;
import com.offsec.nethunter.databinding.GpsDialogSettingsBinding;
import com.offsec.nethunter.gps.KaliGPSUpdates;
import com.offsec.nethunter.gps.LocationUpdateService;
import com.offsec.nethunter.utils.NhPaths;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;

import java.util.ArrayList;
import java.util.List;

/**
 * NOTICE: This code is part of the Kali NetHunter project.
 * It is designed to run on Android devices and provides GPS functionality.
 * It allows users to start and stop GPS providers, view satellite signals,
 * and launch Kismet with the configured settings.
 * <p>
 * This code is distributed under the GPLv3 license.
 * <p>
 * NOTE:
 *   - Added icon to show monitor mode support in wlan interfaces.
 *     TODO: Support switching between Managed, AP and Monitor mode.
 * <p>
 *   - Add support to clear output 'terminal' window.
 *   - Add support to save logs to file.
 * <p>
 *   - Feature / IDEA; add hcxdumptool support to Kali GPS service, with the NMEA support
 *     it parses GPS data and passively collects WiFi handshakes in high rate.
 * <p>
 *
 *  -- kimocoder at aircrack-ng.org
 *
 */

public class KaliGpsServiceFragment extends Fragment implements KaliGPSUpdates.Receiver {
    private static final String TAG = "KaliGpsServiceFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    // Kismet comes up in the external terminal; re-probe the launch state a few times
    // before settling, so the button never claims a start that did not happen.
    private static final int KISMET_START_RECHECKS = 6;
    private static final long KISMET_RECHECK_DELAY_MS = 5000;
    // apt update + install + venv build can outlast the default command deadline.
    private static final int SETUP_TIMEOUT_SECONDS = 3600;

    private static final String PREF_FIRST_RUN = "wardriving_first_run";
    private static final String PREF_IS_WATCH = "running_on_wearos";
    private static final String PREF_SOURCE_RTL433 = "wardriving_source_rtl433";
    private static final String PREF_SOURCE_RTLAMR = "wardriving_source_rtlamr";
    private static final String PREF_SOURCE_RTLADSB = "wardriving_source_rtladsb";
    private static final String PREF_SOURCE_MOUSEJACK = "wardriving_source_mousejack";

    // Qualcomm qcacld internal Wi-Fi: monitor mode is selected with the driver's con_mode module
    // parameter. The module name varies per device, so resolve the path like isInternalMonitorModeSupported().
    private static final String QCA_FIND_CON_MODE =
            "CM=$(ls /sys/module/*/parameters/con_mode 2>/dev/null | head -n 1); ";
    private static final String QCA_MONITOR_ON = QCA_FIND_CON_MODE +
            "if [ -n \"$CM\" ] && [ -w \"$CM\" ] && [ \"$(cat \"$CM\")\" != 4 ]; then " +
            "ip link set wlan0 down; echo 4 > \"$CM\"; sleep 3; ip link set wlan0 up; fi";
    private static final String QCA_MONITOR_OFF =
            "for i in $(seq 1 20); do pidof kismet >/dev/null || break; sleep 1; done; " + QCA_FIND_CON_MODE +
            "if [ -n \"$CM\" ] && [ -w \"$CM\" ] && [ \"$(cat \"$CM\")\" = 4 ]; then " +
            "ip link set wlan0 down; echo 0 > \"$CM\"; sleep 3; ip link set wlan0 up; " +
            "cmd wifi set-wifi-enabled enabled; fi";
    private static final String QCA_CON_MODE_PROBE = "ls /sys/module/*/parameters/con_mode";
    private static final String NEXMON_PROBE = "strings /vendor/firmware/*bcm* | grep nexmon";

    // Chroot-side 1/0 checks, the old RunAsChrootOutput probes.
    private static final String KISMET_RUNNING_CHECK =
            "[[ \"`pidof kismet`\" != \"\" ]] && echo 1 || echo 0";
    private static final String KISMET_INSTALLED_CHECK =
            "[[ -f /usr/bin/kismet && -f /usr/sbin/gpsd && -f /root/venv/bin/kismet_analyzer_aplist ]] && echo 1 || echo 0";

    private static final String KISMET_SETUP_CMD =
            "apt update && apt install kismet gpsd python3-venv -y; " +
            "if [ ! -f /root/venv/bin/kismet_analyzer_aplist ];then cd /root && python3 -m venv venv && " +
            "venv/bin/pip install 'setuptools<82.0.0' 'fastkml<1.0' kismet-analyzer; " +
            "else echo 'Kismet analyzer is already installed!'; fi";
    private static final String KISMET_UPDATE_CMD =
            "apt update && apt install kismet gpsd python3-venv -y; " +
            "if [ -f /root/venv/bin/kismet_analyzer_aplist ];then cd /root && " +
            "venv/bin/pip install -U setuptools kismet-analyzer; " +
            "else echo 'Kismet analyzer is not installed yet! Please run setup first.'; fi";

    private GpsBinding binding;
    private KaliGPSUpdates.Provider gpsProvider = null;
    private Context context;
    private SharedPreferences sharedpreferences;
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private ServiceProbe.Monitor gpsdMonitor;
    // Launch state from the pidof probe, never from button text.
    private boolean kismetRunning = false;
    private boolean kismetLaunchInFlight = false;
    private int kismetRechecksLeft;
    private boolean qcaMonitorSupported = false;
    private String nexmonPrefix = "";
    private boolean wantHelpView = true;
    private boolean reattachedToRunningService = false;

    private final Runnable kismetRecheck = this::refreshKismetState;

    public KaliGpsServiceFragment() {
        // Required empty public constructor
    }

    public static KaliGpsServiceFragment newInstance(int sectionNumber) {
        KaliGpsServiceFragment fragment = new KaliGpsServiceFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
        sharedpreferences = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        ActivityResultLauncher<String> backgroundLocationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isGranted -> {
                    if (!isGranted && context != null) {
                        Toast.makeText(context, getString(R.string.nh_gps_bg_location_denied), Toast.LENGTH_SHORT).show();
                    }
                }
        );

        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(requireActivity().getApplicationContext(), getString(R.string.nh_gps_location_all_the_time), Toast.LENGTH_LONG).show();
                backgroundLocationPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
            }
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = GpsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());

        binding.gpsTextview.attachTo(consoleBuffer);
        if (consoleBuffer.snapshot().isEmpty()) {
            consoleLine(R.string.nh_gps_console_empty);
        }
        updateSatelliteReadout(0);

        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.gps_menu, menu);
                menu.findItem(R.id.action_rtlsdr).setChecked(sharedpreferences.getBoolean(PREF_SOURCE_RTL433, false));
                menu.findItem(R.id.action_rtlamr).setChecked(sharedpreferences.getBoolean(PREF_SOURCE_RTLAMR, false));
                menu.findItem(R.id.action_rtladsb).setChecked(sharedpreferences.getBoolean(PREF_SOURCE_RTLADSB, false));
                menu.findItem(R.id.action_mousejack).setChecked(sharedpreferences.getBoolean(PREF_SOURCE_MOUSEJACK, false));
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                MenuItem wifiItem = menu.findItem(R.id.action_wifi_status);
                if (wifiItem != null) {
                    if (qcaMonitorSupported) {
                        wifiItem.setIcon(R.drawable.ic_wifi_enabled);
                    } else {
                        wifiItem.setIcon(R.drawable.ic_wifi_disabled);
                    }
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                int id = menuItem.getItemId();
                if (id == R.id.action_wifi_status) {
                    Toast.makeText(requireContext(), getString(qcaMonitorSupported
                            ? R.string.nh_gps_wifi_monitor_supported
                            : R.string.nh_gps_wifi_monitor_unsupported), Toast.LENGTH_SHORT).show();
                    return true;
                } else if (id == R.id.action_info) {
                    showWardrivingDescription();
                    return true;
                } else if (id == R.id.action_settings) {
                    showSettingsDialog();
                    return true;
                } else if (id == R.id.action_rtlsdr || id == R.id.action_rtlamr ||
                        id == R.id.action_rtladsb || id == R.id.action_mousejack) {
                    // datasource picks persist and feed kismet_site.conf
                    menuItem.setChecked(!menuItem.isChecked());
                    sharedpreferences.edit().putBoolean(sourcePrefKey(id), menuItem.isChecked()).apply();
                    return true;
                } else if (id == R.id.kismet_setup) {
                    runKismetCommand(KISMET_SETUP_CMD, R.string.nh_gps_setup_started, R.string.nh_gps_setup_finished);
                    return true;
                } else if (id == R.id.kismet_update) {
                    runKismetCommand(KISMET_UPDATE_CMD, R.string.nh_gps_update_started, R.string.nh_gps_update_finished);
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        //Watch
        if (sharedpreferences.getBoolean(PREF_IS_WATCH, false)) {
            binding.watchPadding.setVisibility(View.VISIBLE);
        }

        if (!wantHelpView) {
            binding.gpsHelp.setVisibility(View.GONE);
        }

        if (reattachedToRunningService) {
            binding.switchGpsProvider.setCheckedQuietly(true);
        }

        binding.switchGpsProvider.setOnCheckedChangeListener((row, isChecked) -> {
            Log.d(TAG, "switch_gps_provider clicked: " + isChecked);
            if (isChecked) {
                startGpsProvider();
            } else {
                stopGpsProvider();
            }
        });

        binding.switchGpsd.setOnCheckedChangeListener((row, isChecked) -> {
            Log.d(TAG, "switch_gpsd clicked: " + isChecked);
            if (isChecked) {
                startChrootGpsd();
            } else {
                stopChrootGpsd();
            }
        });

        binding.gpsButtonLaunchApp.setOnClickListener(v -> {
            if (kismetRunning) {
                stopKismet();
            } else {
                launchKismet();
            }
        });
        updateLaunchButton();

        // gpsd state is real: the maintainers' ps-grep for the NMEA port, now a probe
        gpsdMonitor = ServiceProbe.monitor(gpsdCheckCommand());
        gpsdMonitor.live().observe(getViewLifecycleOwner(), status ->
                binding.switchGpsd.setCheckedQuietly(status == ServiceStatus.ON));

        probeEnvironment();
        probeKismetInstalled();

        // First run
        if (sharedpreferences.getBoolean(PREF_FIRST_RUN, true)) {
            showWardrivingDescription();
            sharedpreferences.edit().putBoolean(PREF_FIRST_RUN, false).apply();
        }

        refreshKismetState();
        refreshGpsdState();
    }

    @Override
    public void onDestroyView() {
        if (binding != null) binding.getRoot().removeCallbacks(kismetRecheck);
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // The GPS service keeps this fragment registered as its receiver while
        // it runs in the foreground; drop the host references so that link
        // cannot root a destroyed activity's whole view tree.
        context = null;
        gpsProvider = null;
    }

    private static String sourcePrefKey(int menuItemId) {
        if (menuItemId == R.id.action_rtlamr) return PREF_SOURCE_RTLAMR;
        if (menuItemId == R.id.action_rtladsb) return PREF_SOURCE_RTLADSB;
        if (menuItemId == R.id.action_mousejack) return PREF_SOURCE_MOUSEJACK;
        return PREF_SOURCE_RTL433;
    }

    private static String gpsdCheckCommand() {
        // the maintainers' check: gpsd answering on the app's NMEA port
        return "ps -ef | grep gpsd | grep " + NhPaths.GPS_PORT + " >/dev/null 2>&1 && echo 1 || echo 0";
    }

    private void consoleLine(int resId) {
        // The GPS service can deliver its first fix after this screen is gone
        // (activity destroyed, foreground service still running); getString()
        // would throw "Fragment not attached" and kill the process.
        Context ctx = context != null ? context : getContext();
        if (ctx != null) consoleBuffer.append(ctx.getString(resId));
    }

    // ---------- environment + install probes (off the main thread) ----------

    private void probeEnvironment() {
        RootCommand.run(NEXMON_PROBE).observe(getViewLifecycleOwner(), state -> {
            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded && result != null && !result.stdout.trim().isEmpty()) {
                nexmonPrefix = "LD_PRELOAD=/lib/libnexmonkali.so ";
                consoleLine(R.string.nh_gps_nexmon_detected);
            }
        });
        RootCommand.run(QCA_CON_MODE_PROBE).observe(getViewLifecycleOwner(), state -> {
            qcaMonitorSupported = state instanceof CommandState.Succeeded;
            if (isAdded()) requireActivity().invalidateMenu();
        });
    }

    private void probeKismetInstalled() {
        RootCommand.runChroot(KISMET_INSTALLED_CHECK).observe(getViewLifecycleOwner(), state -> {
            CommandResult result = state.result();
            boolean installed = state instanceof CommandState.Succeeded
                    && result != null && "1".equals(result.stdout.trim());
            if (!installed) {
                showSetupDialog();
            }
        });
    }

    // ---------- kismet launch state (real, never button text) ----------

    private void refreshKismetState() {
        RootCommand.runChroot(KISMET_RUNNING_CHECK).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            kismetRunning = state instanceof CommandState.Succeeded
                    && result != null && "1".equals(result.stdout.trim());
            if (!kismetRunning && kismetLaunchInFlight && kismetRechecksLeft-- > 0) {
                scheduleKismetRecheck();
                return;
            }
            kismetLaunchInFlight = false;
            updateLaunchButton();
        });
    }

    private void scheduleKismetRecheck() {
        View view = getView();
        if (view != null) {
            view.removeCallbacks(kismetRecheck);
            view.postDelayed(kismetRecheck, KISMET_RECHECK_DELAY_MS);
        }
    }

    private void updateLaunchButton() {
        if (binding == null) return;
        if (kismetLaunchInFlight) {
            binding.gpsButtonLaunchApp.setText(R.string.nh_gps_launching);
            binding.gpsButtonLaunchApp.setEnabled(false);
        } else {
            binding.gpsButtonLaunchApp.setText(kismetRunning ? R.string.stop_kismet : R.string.launch_kismet);
            binding.gpsButtonLaunchApp.setEnabled(true);
        }
    }

    // ---------- datasources ----------

    private void startGpsProvider() {
        if (gpsProvider != null) {
            consoleLine(R.string.nh_gps_provider_starting);
            consoleBuffer.append(getString(R.string.nh_gps_provider_udp, NhPaths.GPS_PORT));
            gpsProvider.onLocationUpdatesRequested(KaliGpsServiceFragment.this);
        }
    }

    private void stopGpsProvider() {
        if (gpsProvider != null) {
            consoleLine(R.string.nh_gps_provider_stopping);
            gpsProvider.onStopRequested();
        }
    }

    private void startChrootGpsd() {
        consoleLine(R.string.nh_gps_gpsd_starting);
        String command = NhPaths.APP_SCRIPTS_PATH + "/bootkali start_gpsd " + NhPaths.GPS_PORT;
        Log.d(TAG, command);
        RootCommand.run(consoleBuffer, command).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (state.result() != null && !state.result().isSuccess()) {
                consoleBuffer.append(state.result().describeFailure());
            }
            refreshGpsdState();
        });
    }

    private void stopChrootGpsd() {
        consoleLine(R.string.nh_gps_gpsd_stopping);
        RootCommand.run(consoleBuffer, NhPaths.APP_SCRIPTS_PATH + "/stop-gpsd").observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (state.result() != null && !state.result().isSuccess()) {
                consoleBuffer.append(state.result().describeFailure());
            }
            refreshGpsdState();
        });
    }

    private void refreshGpsdState() {
        if (gpsdMonitor != null) gpsdMonitor.refresh();
    }

    // ---------- kismet launch / stop (terminal routing kept) ----------

    private void launchKismet() {
        // Auto-start the datasources Kismet needs, like the maintainers wired it.
        if (!binding.switchGpsProvider.isChecked()) {
            consoleLine(R.string.nh_gps_provider_not_running);
            binding.switchGpsProvider.setChecked(true);
        }
        if (!binding.switchGpsd.isChecked()) {
            consoleLine(R.string.nh_gps_gpsd_not_running);
            binding.switchGpsd.setChecked(true);
        }

        String wlaniface = binding.wlanInterface.getText() != null ? binding.wlanInterface.getText().toString() : "";
        if (!wlaniface.equals("wlan0")) nexmonPrefix = "";
        wlaniface = !wlaniface.isEmpty() ? "source=" + wlaniface + "\n" : "";

        String btiface = binding.btInterface.getText() != null ? binding.btInterface.getText().toString() : "";
        btiface = !btiface.isEmpty() ? "source=" + btiface + "\n" : "";

        String conf = "log_template=%p/%n\nlog_prefix=/root/captures/\ngps=gpsd:host=localhost,port=2947\n" +
                wlaniface +
                btiface +
                (sharedpreferences.getBoolean(PREF_SOURCE_RTL433, false) ? "source=rtl433-0\n" : "") +
                (sharedpreferences.getBoolean(PREF_SOURCE_RTLAMR, false) ? "source=rtlamr-0\n" : "") +
                (sharedpreferences.getBoolean(PREF_SOURCE_RTLADSB, false) ? "source=rtladsb-0\n" : "") +
                (sharedpreferences.getBoolean(PREF_SOURCE_MOUSEJACK, false) ? "source=mousejack:name=nRF,channel_hoprate=100/sec\n" : "");

        final boolean wantQcaMonitor = nexmonPrefix.isEmpty() && wlaniface.equals("source=wlan0\n");
        final String nexmon = nexmonPrefix;

        List<String> commands = new ArrayList<>();
        // NH_PATCH_WD_BTN: toggle the phone's system location service on with the launch
        commands.add(systemGpsOnCommand());
        // internal Qualcomm Wi-Fi: switch wlan0 to monitor mode (no-op elsewhere)
        if (wantQcaMonitor) {
            commands.add(QCA_MONITOR_ON);
        }
        commands.add("echo \"" + conf + "\" > " + NhPaths.APP_SD_FILES_PATH + "/kismet_site.conf");
        commands.add(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd mv /sdcard/nh_files/kismet_site.conf /etc/kismet/");

        RootCommand.run(consoleBuffer, commands.toArray(new String[0])).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            if (result != null && !result.isSuccess()) {
                consoleBuffer.append(result.describeFailure());
            }
            // Launch Kismet right away: it adds GPS coordinates as soon as gpsd has a fix.
            // Waiting for the first position meant nothing happened at all indoors/without a fix.
            consoleLine(R.string.nh_gps_launching_terminal);
            startKismet(nexmon);
        });
        consoleLine(R.string.nh_gps_kismet_starting);
        consoleLine(R.string.nh_gps_webui_hint);
        Toast.makeText(requireActivity().getApplicationContext(), getString(R.string.nh_gps_terminal_toast), Toast.LENGTH_LONG).show();

        kismetLaunchInFlight = true;
        kismetRechecksLeft = KISMET_START_RECHECKS;
        updateLaunchButton();
        refreshKismetState();
    }

    private static String systemGpsOnCommand() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return "settings put secure location_mode 3";
        }
        return "settings put secure location_providers_allowed +gps\n" +
                "settings put secure location_providers_allowed +network";
    }

    private void startKismet(String nexmonPrefix) {
        try {
            run_cmd("echo -ne \"\\033]0;Kismet\\007\" && cmp --silent /sdcard/nh_files/modules/start-kismet /usr/bin/start-kismet || cp /sdcard/nh_files/modules/start-kismet /usr/bin/start-kismet; " +
                    "clear;" + nexmonPrefix + "/usr/bin/start-kismet; exit");
        } catch (Exception e) {
            NhPaths.showMessage(context, getString(R.string.toast_install_terminal));
        }
    }

    // NH_PATCH_WD_STOP
    private void stopKismet() {
        final boolean iswatch = sharedpreferences.getBoolean(PREF_IS_WATCH, false);
        binding.gpsButtonLaunchApp.setText(R.string.nh_gps_stopping);
        binding.gpsButtonLaunchApp.setEnabled(false);
        RootCommand.run(consoleBuffer, "kill -INT `pidof kismet`", QCA_MONITOR_OFF)
                .observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            if (result != null && !result.isSuccess()) {
                consoleBuffer.append(result.describeFailure());
            }
            // give the datasources back, like the maintainers wired it
            if (binding != null && binding.switchGpsProvider.isChecked()) {
                binding.switchGpsProvider.setChecked(false);
            }
            if (binding != null && binding.switchGpsd.isChecked()) {
                binding.switchGpsd.setChecked(false);
            }
            consoleLine(R.string.nh_gps_kismet_stopped);
            consoleLine(R.string.nh_gps_capture_saved);
            if (iswatch) {
                showWatchWipeDialog();
            } else {
                consoleLine(R.string.nh_gps_return_to_terminal);
            }
            refreshKismetState();
        });
    }

    private void showWatchWipeDialog() {
        final MaterialAlertDialogBuilder remove_session_files = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        remove_session_files.setMessage(R.string.nh_gps_erase_session_files);
        remove_session_files.setPositiveButton(R.string.nh_gps_yes, (dialogInterface, i) -> {
            RootCommand.runChroot(consoleBuffer,
                    "while pgrep -x \"kismet\" >/dev/null; do sleep 1; done; wipe -f -i -r /root/captures/Kismet-*")
                    .observe(getViewLifecycleOwner(), state -> {
                        if (state.isRunning()) return;
                        CommandResult result = state.result();
                        if (result != null && result.isSuccess()) {
                            consoleLine(R.string.nh_gps_session_files_wiped);
                        } else if (result != null) {
                            consoleBuffer.append(result.describeFailure());
                        }
                    });
            RootCommand.run("pkill start-kismet");
            dialogInterface.cancel();
        });
        remove_session_files.setNegativeButton(R.string.nh_gps_no, (dialogInterface, i) -> {
            RootCommand.run("pkill start-kismet");
            dialogInterface.cancel();
        });
        final AlertDialog alert = remove_session_files.create();
        alert.show();
    }

    // ---------- NMEA receiver ----------

    @Override
    public void onPositionUpdate(String nmeaSentences) {
        List<Integer> snrs = extractSatelliteSnrs(nmeaSentences);
        updateSatelliteSignalBars(snrs);

        consoleBuffer.append(nmeaSentences);

        // Extract and display satellite count. Only a GGA sentence carries the count;
        // a bare GSV line must not zero out the readout between fixes.
        int satelliteCount = extractSatelliteCount(nmeaSentences);
        if (nmeaSentences.contains("GGA,")) {
            updateSatelliteReadout(satelliteCount);
        }
    }

    private void updateSatelliteReadout(int satelliteCount) {
        if (binding == null) return;
        binding.gpsCurrentSatellites.setText(String.valueOf(satelliteCount));
        binding.gpsCurrentSatellites.setContentDescription(
                getString(R.string.nh_gps_satellites_cd, satelliteCount));
    }

    @Override
    public void onFirstPositionUpdate() {
        consoleLine(R.string.nh_gps_first_position);
    }

    private List<Integer> extractSatelliteSnrs(String nmeaSentences) {
        List<Integer> snrs = new ArrayList<>();
        String[] lines = nmeaSentences.split("\n");
        for (String line : lines) {
            if (line.length() > 6 && line.startsWith("$G") && line.startsWith("GSV,", 3)) {
                String[] parts = line.split(",");
                // SNR is at index 7, 11, 15, 19 for each satellite in the sentence
                for (int i = 7; i < parts.length; i += 4) {
                    try {
                        int snr = Integer.parseInt(parts[i]);
                        snrs.add(snr);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return snrs;
    }

    private void updateSatelliteSignalBars(List<Integer> snrs) {
        if (binding == null) return;
        if (snrs == null || snrs.isEmpty()) {
            binding.gpsSignalStrength.setProgress(0);
            return;
        }
        int avgSnr = 0;
        for (int snr : snrs) {
            avgSnr += snr;
        }
        avgSnr /= snrs.size();
        binding.gpsSignalStrength.setProgress(avgSnr);
    }

    // Helper method to extract satellite count from NMEA
    private int extractSatelliteCount(String nmeaSentences) {
        // accept any GNSS talker ID ($GPGGA, $GNGGA, $GLGGA, ...)
        if (nmeaSentences.matches("(?s).*\\$G[A-Z]GGA,.*")) {
            String[] parts = nmeaSentences.split(",");
            if (parts.length > 7 && parts[7].matches("\\d+")) {
                return Integer.parseInt(parts[7]);
            }
        }
        return 0;
    }

    // ---------- lifecycle ----------

    @Override
    public void onResume() {
        super.onResume();
        Log.d(TAG, "onResume");
        if (LocationUpdateService.isInstanceCreated()) {
            // a LocationUpdateService is already running
            if (binding != null) binding.switchGpsProvider.setCheckedQuietly(true);
            // make sure it has a handle to this fragment so it can display updates
            if (this.gpsProvider != null) {
                reattachedToRunningService = this.gpsProvider.onReceiverReattach(this);
            }
        } else {
            if (binding != null) binding.switchGpsProvider.setCheckedQuietly(false);
        }

        // re-probe the real kismet + gpsd state (never from the button or switch position)
        refreshKismetState();
        refreshGpsdState();
    }

    @Override
    public void onAttach(@NonNull Context context) {
        if (context instanceof KaliGPSUpdates.Provider) {
            this.gpsProvider = (KaliGPSUpdates.Provider) context;
            reattachedToRunningService = this.gpsProvider.onReceiverReattach(this);
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            wantHelpView = false;
        }
        super.onAttach(context);
    }

    // ---------- dialogs + terminal ----------

    private void showWardrivingDescription() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_gps_info_title);
        builder.setMessage(getString(R.string.gps_description));
        builder.setPositiveButton(android.R.string.ok, null);
        builder.show();
    }

    // First setup
    private void showSetupDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_gps_setup_title);
        builder.setMessage(R.string.nh_gps_setup_message);
        builder.setPositiveButton(R.string.nh_gps_install, (dialog, which) -> {
            runKismetCommand(KISMET_SETUP_CMD, R.string.nh_gps_setup_started, R.string.nh_gps_setup_finished);
        });
        builder.show();
    }

    private void runKismetCommand(String chrootCommand, int startedRes, int finishedRes) {
        consoleLine(startedRes);
        RootCommand.runChroot(SETUP_TIMEOUT_SECONDS, consoleBuffer, chrootCommand)
                .observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                consoleLine(finishedRes);
            } else if (result != null) {
                consoleBuffer.append(result.describeFailure());
            }
        });
    }

    private void showSettingsDialog() {
        GpsDialogSettingsBinding dialogBinding =
                GpsDialogSettingsBinding.inflate(LayoutInflater.from(requireContext()));
        // Every dialog in the app rides DialogStyleCompat; the bare builder
        // silently got the stock alertDialogTheme (wrong surface, no insets).
        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setView(dialogBinding.getRoot())
                .create();

        dialogBinding.dialogCloseButton.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
    }

    public void run_cmd(String cmd) {
        if (context != null) {
            @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
            context.startActivity(intent);
        }
    }
}
