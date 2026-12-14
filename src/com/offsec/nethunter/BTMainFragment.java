package com.offsec.nethunter;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.components.TechToggleRow;
import com.offsec.nethunter.databinding.BtMainBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ReduceMotion;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Main tab of the Bluetooth arsenal: hci interfaces, bluebinder/dbus/bluetooth
 * services, airplane mode and device scanning.
 *
 * Every service row is a TechToggleRow driven by a ServiceProbe.Monitor: the
 * switch position is set only from what the system reports, never from button
 * text or a start/stop exit code. Taps run start/stop through RootCommand with
 * the row held busy, then the monitor re-probes. All root I/O goes through the
 * command package; the airplane-mode restore watcher is a main-handler chain
 * of RootCommand runs that dies with the view.
 */
public class BTMainFragment extends BTShared {

    private static final String HCI_SMD_PARAM = "/sys/module/hci_smd/parameters/hcismd_set";
    private static final String CHROOT_BLUE_LOG = "/root/blue.log";
    private static final String BLUEBINDER_BIN = "/usr/sbin/bluebinder";
    private static final int PROBE_SECONDS = 8;
    /** Poll cadence and confirmation window for the airplane-restore watcher. */
    private static final long AIRPLANE_POLL_MS = 2000L;
    private static final int AIRPLANE_CONFIRM_HITS = 2;
    private static final long AIRPLANE_WATCH_MAX_MS = 10L * 60L * 1000L;

    private BtMainBinding binding;
    private ArrayAdapter<String> ifaceAdapter;
    private ArrayAdapter<String> targetsAdapter;
    private SharedPreferences prefs;
    private boolean isWatch;
    private String noneIface;

    private ServiceProbe.Monitor binderMonitor;
    private ServiceProbe.Monitor dbusMonitor;
    private ServiceProbe.Monitor bluetoothMonitor;
    private ServiceProbe.Monitor activeHciMonitor;
    /** The hci check names the selected interface, so the monitor is re-looked-up on selection changes. */
    private final Observer<ServiceStatus> hciObserver = status ->
            renderServiceRow(binding == null ? null : binding.hciRow, status);

    private String selectedIface;

    private CommandState.Running activeScan;
    private final AtomicBoolean airplaneBusy = new AtomicBoolean(false);
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean airplaneWatchActive;
    private int airplaneWatchHits;
    private long airplaneWatchStartedAt;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = BtMainBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());
        prefs = requireContext().getSharedPreferences("com.offsec.nethunter", 0);
        isWatch = prefs.getBoolean("running_on_wearos", false);
        airplaneBusy.set(false);
        noneIface = getString(R.string.nh_btmain_iface_none);
        if (isWatch) binding.btMaindesc.setVisibility(View.GONE);

        // First run
        if (!prefs.getBoolean("bt_setup_done", false)) {
            BTFragment host = (BTFragment) getParentFragment();
            if (host != null) {
                if (isWatch) host.SetupDialogWatch();
                else host.SetupDialog();
            }
        }

        // rfcomm node some tools expect; off the main thread now
        if (!new File("/dev/bluetooth/rfcomm/0").exists()) {
            RootCommand.run("mkdir -p /dev/bluetooth/rfcomm",
                    "mknod -m 666 /dev/bluetooth/rfcomm/0 c 216 0",
                    "mknod --mode=666 /dev/rfcomm0 c 216 0");
        }

        // Bluetooth interfaces
        ifaceAdapter = new ArrayAdapter<>(requireContext(), R.layout.nh_btmain_spinner_item, new ArrayList<>());
        binding.hciInterface.setAdapter(ifaceAdapter);
        binding.hciInterface.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View itemView, int pos, long id) {
                selectedIface = parent.getItemAtPosition(pos).toString();
                prefs.edit().putInt("selected_iface", pos).apply();
                onSelectedIfaceChanged();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // spinners always keep a selection
            }
        });

        // Bluebinder or bt_smd
        boolean smd = new File(HCI_SMD_PARAM).exists();
        binding.bluebinderRow.setLabel(getString(smd ? R.string.bt_smd : R.string.nh_btmain_binder));
        binderMonitor = ServiceProbe.monitor(binderCheckCommand());
        dbusMonitor = ServiceProbe.monitor(dbusCheckCommand());
        bluetoothMonitor = ServiceProbe.monitor(bluetoothCheckCommand());

        wireServiceRow(binding.bluebinderRow, binderMonitor, this::onBinderToggled);
        wireServiceRow(binding.dbusRow, dbusMonitor,
                start -> finishServiceToggle(getString(R.string.nh_btmain_dbus), dbusMonitor,
                        start
                                ? RootCommand.runChrootDetached("service dbus start")
                                : RootCommand.runChroot("service dbus stop")));
        wireServiceRow(binding.bluetoothRow, bluetoothMonitor, this::onBluetoothToggled);
        binding.hciRow.setOnCheckedChangeListener((row, checked) -> {
            hciMonitor().override(ServiceStatus.RUNNING);
            onHciToggled(checked);
        });

        binding.refreshStatus.setOnClickListener(v -> refreshAll());
        binding.airplaneModeButton.setOnClickListener(v -> toggleAirplaneMode());

        // Targets
        targetsAdapter = new ArrayAdapter<>(requireContext(), R.layout.nh_btmain_target_item, new ArrayList<>());
        binding.targets.setAdapter(targetsAdapter);
        binding.targets.setOnItemClickListener(this::onTargetClicked);
        setTargets(Collections.<String>emptyList(), R.string.nh_btmain_targets_empty_title);

        binding.btRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ui_runbar_idle));
        binding.btRunbar.setOnRunListener(this::onRunTapped);
        binding.btRunbar.setSecondaryListener(this::clearOutput);

        onSelectedIfaceChanged();
        refreshAll();
        syncAirplaneButton();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding == null) return;
        refreshAll();
        syncAirplaneButton();
        ensureAirplaneRestoreWatch();
    }

    @Override
    public void onDestroyView() {
        stopAirplaneRestoreWatch();
        if (activeHciMonitor != null) {
            activeHciMonitor.live().removeObserver(hciObserver);
            activeHciMonitor = null;
        }
        binding = null;
        super.onDestroyView();
    }

    // ---- probe commands (ServiceProbe contract: stdout "1"/"0" decides) ----

    private String binderCheckCommand() {
        if (new File(HCI_SMD_PARAM).exists()) {
            // bt_smd devices: the driver's own hci0 is the state
            return NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep -q '^hci0:' && echo 1 || echo 0";
        }
        return "pidof bluebinder >/dev/null && echo 1 || echo 0";
    }

    private String dbusCheckCommand() {
        return NhPaths.APP_SCRIPTS_PATH
                + "/bootkali custom_cmd service dbus status | grep -q 'dbus is running' && echo 1 || echo 0";
    }

    private String bluetoothCheckCommand() {
        return NhPaths.APP_SCRIPTS_PATH
                + "/bootkali custom_cmd service bluetooth status | grep -q 'bluetooth is running' && echo 1 || echo 0";
    }

    private String hciCheckCommand() {
        String iface = usableIface();
        if (iface == null) return "echo 0";
        return NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + iface
                + " | grep -q 'UP RUNNING' && echo 1 || echo 0";
    }

    private ServiceProbe.Monitor hciMonitor() {
        return ServiceProbe.monitor(hciCheckCommand());
    }

    // ---- service rows: switch state from probes only ----

    private interface ServiceToggle {
        void run(boolean start);
    }

    private void wireServiceRow(TechToggleRow row, ServiceProbe.Monitor monitor, ServiceToggle toggle) {
        monitor.live().observe(getViewLifecycleOwner(), status -> renderServiceRow(row, status));
        row.setOnCheckedChangeListener((rowView, checked) -> {
            monitor.override(ServiceStatus.RUNNING);
            toggle.run(checked);
        });
    }

    private void renderServiceRow(@Nullable TechToggleRow row, ServiceStatus status) {
        if (row == null) return;
        switch (status) {
            case ON:
                setRowBusy(row, false);
                row.setCheckedQuietly(true);
                break;
            case OFF:
                setRowBusy(row, false);
                row.setCheckedQuietly(false);
                break;
            case RUNNING:
                setRowBusy(row, true);
                break;
            default:
                // ERROR/UNKNOWN: leave the switch where the last probe put it, let the user act
                setRowBusy(row, false);
                break;
        }
    }

    private void setRowBusy(TechToggleRow row, boolean busy) {
        row.setEnabled(!busy);
        row.setAlpha(busy ? 0.5f : 1f);
        View control = row.findViewById(R.id.tech_toggle_switch);
        if (control != null) control.setEnabled(!busy);
    }

    /** Common tail of a toggle run: report failures in the console, then re-probe. */
    private void finishServiceToggle(String label, ServiceProbe.Monitor monitor, LiveData<CommandState> run) {
        run.observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            if (result != null && !result.isSuccess()) reportToggleFailure(label, result);
            monitor.refresh();
        });
    }

    private void reportToggleFailure(String label, CommandResult result) {
        if (binding == null) return;
        binding.btConsole.appendLine(label + ": " + result.describeFailure());
        binding.btRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_btmain_toggle_failed, label));
    }

    private void reportToggleBlocked(String label, String reason) {
        if (binding == null) return;
        binding.btConsole.appendLine(label + ": " + reason);
        binding.btRunbar.setStatus(TechStatus.ERROR, label + ": " + reason);
    }

    // ---- bluebinder / bt_smd ----

    private void onBinderToggled(boolean start) {
        String label = getString(new File(HCI_SMD_PARAM).exists() ? R.string.bt_smd : R.string.nh_btmain_binder);
        if (new File(HCI_SMD_PARAM).exists()) {
            if (start) {
                finishServiceToggle(label, binderMonitor, RootCommand.run(
                        "svc bluetooth disable",
                        "echo 0 > " + HCI_SMD_PARAM,
                        "echo 1 > " + HCI_SMD_PARAM,
                        "svc bluetooth enable"));
            } else {
                finishServiceToggle(label, binderMonitor, RootCommand.run("echo 0 > " + HCI_SMD_PARAM));
            }
            return;
        }
        if (start) {
            if (!new File("/dev/hwbinder").exists() && !new File("/dev/vhci").exists()) {
                showBinderUnsupportedDialog();
                return;
            }
            startBluebinder();
        } else {
            stopBluebinder();
        }
    }

    private void showBinderUnsupportedDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_btmain_binder_unsupported_title);
        builder.setMessage(R.string.nh_btmain_binder_unsupported_message);
        builder.setPositiveButton(R.string.nh_btmain_binder_unsupported_sure, (dialog, which) ->
                // acknowledged: no internal bluetooth for this device; row returns to its probed state
                binderMonitor.refresh());
        builder.setNegativeButton(R.string.nh_btmain_binder_unsupported_try, (dialog, which) -> startBluebinder());
        builder.show();
    }

    private void startBluebinder() {
        if (!new File(NhPaths.CHROOT_PATH() + BLUEBINDER_BIN).exists()) {
            NhPaths.showMessage(requireContext(), getString(R.string.nh_btmain_binder_missing));
            BTFragment host = (BTFragment) getParentFragment();
            if (host != null) host.RunSetup();
            binderMonitor.refresh();
            return;
        }
        RootCommand.run("svc bluetooth disable").observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            if (result == null || !result.isSuccess()) {
                if (result != null) reportToggleFailure(getString(R.string.nh_btmain_binder), result);
                binderMonitor.refresh();
                return;
            }
            // Bluebinder itself runs in a terminal the user controls; the row stays
            // busy until the next probe (on resume) reports the real state.
            run_cmd("echo -ne \"\\033]0;Bluebinder\\007\" && clear;bluebinder || bluebinder;exit");
            NhPaths.showMessage(requireContext(), getString(R.string.nh_btmain_binder_starting));
            binderMonitor.override(ServiceStatus.RUNNING);
            ensureAirplaneRestoreWatch();
        });
    }

    private void stopBluebinder() {
        RootCommand.runChroot("pkill bluebinder").observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            // pkill exits 1 when nothing was running — the goal is still met
            if (result != null && !result.isSuccess() && result.exitCode != 1) {
                reportToggleFailure(getString(R.string.nh_btmain_binder), result);
            }
            finishServiceToggle(getString(R.string.nh_btmain_binder), binderMonitor,
                    RootCommand.run("svc bluetooth enable"));
        });
    }

    // ---- dbus-dependent bluetooth service ----

    private void onBluetoothToggled(boolean start) {
        String label = getString(R.string.nh_btmain_bt_service);
        RootCommand.runChroot(PROBE_SECONDS + 5, null, "service dbus status")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result != null && result.stdout.contains("dbus is running")) {
                        finishServiceToggle(label, bluetoothMonitor,
                                start
                                        ? RootCommand.runChrootDetached("service bluetooth start")
                                        : RootCommand.runChroot("service bluetooth stop"));
                    } else {
                        reportToggleBlocked(label, getString(R.string.nh_btmain_dbus_first));
                        bluetoothMonitor.refresh();
                    }
                });
    }

    // ---- hci interface up/down ----

    private void onHciToggled(boolean start) {
        String label = getString(R.string.bt_interface);
        String iface = usableIface();
        if (iface == null) {
            reportToggleBlocked(label, getString(R.string.nh_btmain_no_iface_refresh));
            hciMonitor().refresh();
            return;
        }
        RootCommand.runChroot(PROBE_SECONDS + 5, null, "hciconfig | grep -q '^" + iface + ":'")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result != null && result.isSuccess()) {
                        finishServiceToggle(label, hciMonitor(), RootCommand.runChroot(
                                "hciconfig " + iface + (start ? " up noscan" : " down")));
                    } else {
                        reportToggleBlocked(label, getString(R.string.nh_btmain_iface_missing));
                        hciMonitor().refresh();
                    }
                });
    }

    // ---- interfaces spinner ----

    private void onSelectedIfaceChanged() {
        if (binding == null) return;
        String iface = usableIface();
        binding.hciRow.setDescription(iface == null ? getString(R.string.nh_btmain_iface_none) : iface);
        ServiceProbe.Monitor next = hciMonitor();
        if (activeHciMonitor != null && activeHciMonitor != next) {
            activeHciMonitor.live().removeObserver(hciObserver);
        }
        activeHciMonitor = next;
        activeHciMonitor.live().observe(getViewLifecycleOwner(), hciObserver);
        activeHciMonitor.refresh();
    }

    private void reloadInterfaces() {
        RootCommand.run(PROBE_SECONDS + 5, null,
                        NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep hci | cut -d: -f1")
                .observe(getViewLifecycleOwner(), state -> {
                    if (binding == null || state.isRunning() || state.result() == null) return;
                    List<String> ifaces = new ArrayList<>();
                    CommandResult result = state.result();
                    if (result.isSuccess()) {
                        for (String line : result.stdout.split("\n")) {
                            String name = line.trim();
                            if (ShellExecuter.isValidInterfaceName(name)) ifaces.add(name);
                        }
                    }
                    if (ifaces.isEmpty()) ifaces.add(getString(R.string.nh_btmain_iface_none));
                    if (sameTargets(ifaceAdapter, ifaces)) return;
                    int saved = prefs.getInt("selected_iface", 0);
                    ifaceAdapter.clear();
                    ifaceAdapter.addAll(ifaces);
                    ifaceAdapter.notifyDataSetChanged();
                    binding.hciInterface.setSelection(saved < ifaces.size() ? saved : 0);
                });
    }

    private static boolean sameTargets(ArrayAdapter<String> adapter, List<String> list) {
        if (adapter.getCount() != list.size()) return false;
        for (int i = 0; i < list.size(); i++) {
            if (!list.get(i).equals(adapter.getItem(i))) return false;
        }
        return true;
    }

    // ---- refresh ----

    private void refreshAll() {
        if (binding == null) return;
        binderMonitor.refresh();
        dbusMonitor.refresh();
        bluetoothMonitor.refresh();
        hciMonitor().refresh();
        reloadInterfaces();
    }

    // ---- scanning + targets ----

    private void onRunTapped() {
        if (activeScan != null) {
            activeScan.cancel();
            return;
        }
        startScan();
    }

    private void startScan() {
        if (binding == null) return;
        String iface = usableIface();
        if (iface == null) {
            binding.btRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_btmain_no_iface));
            return;
        }
        int seconds = parseScanSeconds();
        binding.btRunbar.setBusy(true);
        binding.btRunbar.setRunEnabled(false);
        binding.btRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_btmain_status_scanning));
        binding.btConsole.appendLine(getString(R.string.nh_btmain_scan_started, iface, seconds));
        // loading > empty > content: bluelog runs for a user-set number of
        // seconds, so the targets pane waits under the skeleton — the old
        // fake "Scanning…" text row is gone.
        targetsAdapter.clear();
        targetsAdapter.notifyDataSetChanged();
        binding.targets.setVisibility(View.GONE);
        binding.targetsEmpty.setVisibility(View.GONE);
        binding.targetsSkeleton.setVisibility(View.VISIBLE);

        RootCommand.runChroot(PROBE_SECONDS + 5, null, "hciconfig | grep -q '^" + iface + ":'")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result == null || !result.isSuccess()) {
                        finishScanWithError(getString(R.string.nh_btmain_iface_missing), result);
                        return;
                    }
                    RootCommand.runChroot(PROBE_SECONDS + 5, null, "hciconfig " + iface + " | grep -q 'UP RUNNING'")
                            .observe(getViewLifecycleOwner(), state2 -> {
                                if (state2.isRunning()) return;
                                CommandResult result2 = state2.result();
                                if (result2 == null || !result2.isSuccess()) {
                                    finishScanWithError(getString(R.string.nh_btmain_iface_down), result2);
                                    return;
                                }
                                runBluelog(iface, seconds);
                            });
                });
    }

    private void runBluelog(String iface, int seconds) {
        // bluelog opens -o in append mode; remove the prior log so old scans never linger
        // bluelog runs until the timeout kills it (exit 124): that is the normal
        // end of a scan, not a failure
        String scan = "rm -f " + CHROOT_BLUE_LOG + "; "
                + "timeout " + seconds + " bluelog -i " + iface + " -ncqo " + CHROOT_BLUE_LOG
                + "; err=$?; hciconfig " + iface + " noscan; [ \"$err\" -eq 0 ] || [ \"$err\" -eq 124 ]";
        RootCommand.runChroot(seconds + 60, null, scan).observe(getViewLifecycleOwner(), state -> {
            if (binding == null) return;
            if (state instanceof CommandState.Running) {
                activeScan = (CommandState.Running) state;
                binding.btRunbar.setRunEnabled(true);
                binding.btRunbar.setRunLabel(R.string.bt_stop);
                return;
            }
            activeScan = null;
            binding.btRunbar.setRunEnabled(false);
            binding.btRunbar.setRunLabel(R.string.nh_btmain_scan);
            CommandResult result = state.result();
            if (state instanceof CommandState.Cancelled) {
                finishScanWithError(getString(R.string.nh_btmain_scan_cancelled), result);
            } else if (result != null && result.isSuccess()) {
                readScanResults();
            } else {
                finishScanWithError(getString(R.string.nh_btmain_scan_failed), result);
            }
        });
    }

    private void readScanResults() {
        RootCommand.run(PROBE_SECONDS + 5, null,
                        "cat " + ShellExecuter.shellEscape(NhPaths.CHROOT_PATH() + CHROOT_BLUE_LOG))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || state.result() == null) return;
                    CommandResult result = state.result();
                    if (!result.isSuccess()) {
                        // The bluelog run "succeeded" but its log is unreadable:
                        // that is a failed probe, not an empty scan. Reporting
                        // "none found" here claimed a result we never read.
                        finishScanWithError(getString(R.string.nh_btmain_results_unavailable), result);
                        return;
                    }
                    List<String> found = new ArrayList<>();
                    for (String line : result.stdout.split("\n")) {
                        if (!line.trim().isEmpty()) found.add(line.trim());
                    }
                    finishScan(found);
                });
    }

    private void finishScan(List<String> found) {
        if (binding == null) return;
        binding.btRunbar.setBusy(false);
        binding.btRunbar.setRunEnabled(true);
        setTargets(found, R.string.nh_btmain_targets_none_found);
        if (found.isEmpty()) {
            binding.btRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_btmain_targets_none_found));
        } else {
            binding.btRunbar.setStatus(TechStatus.ON,
                    getString(R.string.nh_btmain_status_devices_found, found.size()));
        }
    }

    private void finishScanWithError(String reason, @Nullable CommandResult result) {
        if (binding == null) return;
        binding.btRunbar.setBusy(false);
        binding.btRunbar.setRunEnabled(true);
        binding.btRunbar.setRunLabel(R.string.nh_btmain_scan);
        binding.btRunbar.setStatus(TechStatus.ERROR, reason);
        if (result != null && !result.isSuccess()) binding.btConsole.appendLine(result.describeFailure());
        // The pane must not keep the loading skeleton or a cheerful
        // empty card: the scan did not finish, and a rescan is the way out.
        targetsAdapter.clear();
        targetsAdapter.notifyDataSetChanged();
        binding.targetsSkeleton.setVisibility(View.GONE);
        binding.targets.setVisibility(View.GONE);
        binding.targetsEmpty.setTone(TechEmptyView.TONE_ERROR);
        binding.targetsEmpty.setTitle(reason);
        binding.targetsEmpty.setDetail(result != null && !result.isSuccess()
                ? result.describeFailure() : null);
        binding.targetsEmpty.setRetryListener(this::startScan);
        binding.targetsEmpty.setVisibility(View.VISIBLE);
    }

    private int parseScanSeconds() {
        int seconds = 10;
        try {
            seconds = Integer.parseInt(binding.btTime.getText().toString().trim());
        } catch (NumberFormatException ignored) {
            // the field default ("10") applies
        }
        return Math.max(1, Math.min(600, seconds));
    }

    private void setTargets(List<String> items, int emptyTitleRes) {
        if (binding == null) return;
        // the populate step ends the loading treatment (loading > empty > content)
        binding.targetsSkeleton.setVisibility(View.GONE);
        binding.targets.clearChoices();
        targetsAdapter.clear();
        targetsAdapter.addAll(items);
        targetsAdapter.notifyDataSetChanged();
        boolean empty = items.isEmpty();
        binding.targets.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.targetsEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            // a finished scan is not the error that preceded it: restore the
            // empty tone and take the retry button back with it
            binding.targetsEmpty.setTone(TechEmptyView.TONE_EMPTY);
            binding.targetsEmpty.setTitle(getString(emptyTitleRes));
            binding.targetsEmpty.setDetail(getString(R.string.nh_btmain_targets_empty_detail));
            binding.targetsEmpty.setRetryListener(null);
        }
    }

    private void clearOutput() {
        if (binding == null) return;
        binding.btConsole.clear();
        NhPaths.showMessage(requireContext(), getString(R.string.nh_ui_console_cleared));
    }

    // ---- target selection (other tabs read these prefs) ----

    private void onTargetClicked(AdapterView<?> parent, View itemView, int position, long id) {
        String line = targetsAdapter.getItem(position);
        if (line == null || !line.contains(",")) {
            NhPaths.showMessage(requireContext(), getString(R.string.nh_btmain_target_invalid));
            return;
        }
        // one root run splits "address,class,name" (the old three synchronous calls)
        String quoted = ShellExecuter.shellEscape(line);
        RootCommand.run(PROBE_SECONDS, null,
                        "echo " + quoted + " | cut -d , -f 1",
                        "echo " + quoted + " | cut -d , -f 2",
                        "echo " + quoted + " | cut -d , -f 3")
                .observe(getViewLifecycleOwner(), state -> {
                    if (binding == null || state.isRunning() || state.result() == null) return;
                    CommandResult result = state.result();
                    String[] parts = result.stdout.split("\n");
                    String address = parts.length > 0 ? parts[0].trim() : "";
                    String addressClass = parts.length > 1 ? parts[1].trim() : "";
                    String name = parts.length > 2 ? parts[2].trim() : "";
                    if (!result.isSuccess() || address.isEmpty()) {
                        reportToggleBlocked(getString(R.string.nh_btmain_targets_title),
                                getString(R.string.nh_btmain_target_invalid));
                        return;
                    }
                    PreferencesData.saveString(requireContext(), "selected_address", address);
                    PreferencesData.saveString(requireContext(), "selected_class", addressClass);
                    PreferencesData.saveString(requireContext(), "selected_name", name);
                    binding.targets.setItemChecked(position, true);
                    binding.btRunbar.setStatus(TechStatus.ON, getString(R.string.nh_btmain_target_selected));
                });
    }

    // ---- airplane mode ----

    private void toggleAirplaneMode() {
        if (binding == null || !airplaneBusy.compareAndSet(false, true)) return;
        if (!ReduceMotion.enabled(requireContext())) {
            View button = binding.airplaneModeButton;
            button.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90)
                    .withEndAction(() -> button.animate()
                            .scaleX(1f).scaleY(1f).setDuration(120).start())
                    .start();
        }

        RootCommand.run(PROBE_SECONDS, null, "pidof bluebinder").observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            // pidof exits 0 only when a bluebinder process exists
            if (result != null && result.isSuccess()) {
                reportAirplaneBusy();
                airplaneBusy.set(false);
                return;
            }
            playAirplaneAnimation();
            RootCommand.run(PROBE_SECONDS, null, "settings get global airplane_mode_on")
                    .observe(getViewLifecycleOwner(), state2 -> {
                        if (state2.isRunning() || state2.result() == null) {
                            airplaneBusy.set(false);
                            return;
                        }
                        CommandResult read = state2.result();
                        if (!read.isSuccess()) {
                            // a failed read must not fall through to "airplane off"
                            if (binding != null) {
                                binding.btConsole.appendLine(read.describeFailure());
                                binding.btRunbar.setStatus(TechStatus.ERROR,
                                        getString(R.string.nh_btmain_airplane_failed, read.stderrTail()));
                            }
                            airplaneBusy.set(false);
                            return;
                        }
                        boolean airOn = read.stdout.trim().equals("1");
                        applyAirplaneButtonStyle(!airOn);
                        runAirplaneToggle(airOn);
                    });
        });
    }

    private void runAirplaneToggle(boolean currentlyOn) {
        LiveData<CommandState> run;
        if (currentlyOn) {
            // turning airplane OFF: restore the radios that were on before
            run = RootCommand.run(
                    "btRaw=$(settings get global bluetooth_on); wifiRaw=$(settings get global wifi_on); dataRaw=$(settings get global mobile_data)",
                    "settings put global airplane_mode_on 0",
                    "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false",
                    "[ \"$wifiRaw\" = \"1\" ] || svc wifi enable",
                    "[ \"$dataRaw\" = \"1\" ] || svc data enable",
                    "[ \"$btRaw\" = \"1\" ] || settings put global bluetooth_on 1",
                    "[ \"$btRaw\" = \"1\" ] || am broadcast -a android.bluetooth.adapter.action.STATE_CHANGED "
                            + "--ei android.bluetooth.adapter.extra.STATE 12 "
                            + "--ei android.bluetooth.adapter.extra.PREVIOUS_STATE 10",
                    "[ \"$btRaw\" = \"1\" ] || svc bluetooth enable");
        } else {
            // turning airplane ON: kill the radios first
            run = RootCommand.run(
                    "svc bluetooth disable",
                    "svc wifi disable",
                    "svc data disable",
                    "settings put global bluetooth_on 0",
                    "am broadcast -a android.bluetooth.adapter.action.STATE_CHANGED "
                            + "--ei android.bluetooth.adapter.extra.STATE 10 "
                            + "--ei android.bluetooth.adapter.extra.PREVIOUS_STATE 12",
                    "settings put global airplane_mode_on 1",
                    "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true");
        }
        run.observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            airplaneBusy.set(false);
            CommandResult result = state.result();
            if (result == null) return;
            if (!result.isSuccess()) {
                if (binding != null) {
                    binding.btConsole.appendLine(result.describeFailure());
                    binding.btRunbar.setStatus(TechStatus.ERROR,
                            getString(R.string.nh_btmain_airplane_failed, result.stderrTail()));
                }
                syncAirplaneButton();
                return;
            }
            applyAirplaneButtonStyle(!currentlyOn);
            if (currentlyOn) {
                stopAirplaneRestoreWatch();
            } else {
                ensureAirplaneRestoreWatch();
            }
            refreshAll();
        });
    }

    private void reportAirplaneBusy() {
        if (binding == null) return;
        binding.btConsole.appendLine(getString(R.string.nh_btmain_airplane_busy));
        binding.btRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_btmain_airplane_busy));
    }

    private void playAirplaneAnimation() {
        if (binding == null) return;
        android.content.Context ctx = getContext();
        if (ctx == null || ReduceMotion.enabled(ctx)) return;
        try {
            Drawable d = binding.airplaneModeButton.getDrawable();
            if (d instanceof Animatable) ((Animatable) d).start();
        } catch (Throwable ignored) {
        }
    }

    private void syncAirplaneButton() {
        RootCommand.run(PROBE_SECONDS, null, "settings get global airplane_mode_on")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || state.result() == null) return;
                    applyAirplaneButtonStyle(state.result().stdout.trim().equals("1"));
                });
    }

    private void applyAirplaneButtonStyle(boolean on) {
        if (binding == null) return;
        binding.airplaneModeButton.setImageTintList(ColorStateList.valueOf(
                ContextCompat.getColor(requireContext(), on ? R.color.system_accent : R.color.system_tab_text)));
        binding.airplaneModeButton.setContentDescription(
                getString(on ? R.string.nh_btmain_airplane_cd_on : R.string.nh_btmain_airplane_cd_off));
        binding.airplaneModeButton.setEnabled(true);
        binding.airplaneModeButton.setAlpha(1f);
    }

    // ---- airplane-restore watcher -------------------------------------------
    // While airplane mode is ON, poll for bluebinder + a live hci interface.
    // When both hold for two consecutive reads, turn airplane OFF and restore
    // Wi-Fi/data. Runs as a main-handler chain of RootCommand runs, so it stops
    // with the view lifecycle instead of leaking a thread, and exits when
    // airplane mode goes off on its own or after 10 minutes.

    private void ensureAirplaneRestoreWatch() {
        if (binding == null || airplaneWatchActive) return;
        airplaneWatchActive = true;
        airplaneWatchHits = 0;
        airplaneWatchStartedAt = SystemClock.elapsedRealtime();
        pollAirplaneRestore();
    }

    private void stopAirplaneRestoreWatch() {
        airplaneWatchActive = false;
        main.removeCallbacksAndMessages(null);
    }

    private void pollAirplaneRestore() {
        if (binding == null || !airplaneWatchActive) {
            airplaneWatchActive = false;
            return;
        }
        if (SystemClock.elapsedRealtime() - airplaneWatchStartedAt > AIRPLANE_WATCH_MAX_MS) {
            stopAirplaneRestoreWatch();
            return;
        }
        RootCommand.run(PROBE_SECONDS, null, "settings get global airplane_mode_on", "pidof bluebinder")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || state.result() == null) return;
                    String[] lines = state.result().stdout.split("\n");
                    boolean airOn = lines.length > 0 && lines[0].trim().equals("1");
                    if (!airOn) {
                        stopAirplaneRestoreWatch();
                        return;
                    }
                    boolean binderAlive = lines.length > 1 && !lines[1].trim().isEmpty();
                    if (!binderAlive) {
                        airplaneWatchHits = 0;
                        scheduleNextAirplanePoll();
                        return;
                    }
                    confirmHciForAirplaneRestore();
                });
    }

    private void confirmHciForAirplaneRestore() {
        RootCommand.run(PROBE_SECONDS + 5, null,
                        NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep hci | cut -d: -f1")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || state.result() == null) return;
                    boolean hciUp = !state.result().stdout.trim().isEmpty();
                    if (!hciUp) {
                        airplaneWatchHits = 0;
                        scheduleNextAirplanePoll();
                        return;
                    }
                    airplaneWatchHits++;
                    if (airplaneWatchHits < AIRPLANE_CONFIRM_HITS) {
                        scheduleNextAirplanePoll();
                        return;
                    }
                    performAirplaneRestore();
                });
    }

    private void scheduleNextAirplanePoll() {
        if (!airplaneWatchActive) return;
        main.postDelayed(this::pollAirplaneRestore, AIRPLANE_POLL_MS);
    }

    private void performAirplaneRestore() {
        airplaneWatchActive = false;
        RootCommand.run(
                "settings put global airplane_mode_on 0",
                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false",
                "svc wifi enable",
                "svc data enable")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || binding == null) return;
                    CommandResult result = state.result();
                    if (result == null) return;
                    if (result.isSuccess()) {
                        binding.btConsole.appendLine(getString(R.string.nh_btmain_airplane_restored));
                        applyAirplaneButtonStyle(false);
                        refreshAll();
                    } else {
                        binding.btConsole.appendLine(result.describeFailure());
                    }
                });
    }

    // ---- helpers ----

    /** The selected interface, or null when nothing usable is selected. */
    @Nullable
    private String usableIface() {
        String iface = selectedIface;
        if (iface == null || iface.equals(noneIface)
                || !ShellExecuter.isValidInterfaceName(iface)) {
            return null;
        }
        return iface;
    }
}
