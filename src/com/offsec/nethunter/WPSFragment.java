package com.offsec.nethunter;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.util.Consumer;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;

import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.NhWpsTargetRowBinding;
import com.offsec.nethunter.databinding.WpsBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;

import java.util.ArrayList;
import java.util.List;

public class WPSFragment extends Fragment {
    public static final String TAG = "WPSFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    /** The prefs file SettingsFragment writes the terminal routing toggle into. */
    private static final String PREFS_NAME = "com.offsec.nethunter";
    private static final String PREF_INAPP_TERMINAL = "inapp_terminal_enabled";

    /** The nhterm session the attack has always run in (oneshot is interactive). */
    private static final String KALI_TERMINAL = "/data/data/com.offsec.nethterm/files/usr/bin/kali";

    /** Real "is an attack running" check, the same idiom InterfaceController
     * trusts; the bracket keeps the probe's own shell from matching itself. */
    private static final String ATTACK_CHECK =
            "pgrep -f '(^|/)oneshot[.]py([[:space:]]|$)' >/dev/null 2>&1 && echo 1 || echo 0";

    /** Give the terminal a moment to spin python up before confirming state. */
    private static final long ATTACK_CONFIRM_DELAY_MS = 2500;

    private WpsBinding binding;
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private final Handler refreshHandler = new Handler(Looper.getMainLooper());

    private final List<String> interfaces = new ArrayList<>();
    private final List<String> targets = new ArrayList<>();
    private final List<NhWpsTargetRowBinding> targetRows = new ArrayList<>();
    private int selectedTargetIndex = -1;

    private String selectedInterface = "wlan0";
    private ServiceProbe.Monitor attackMonitor;
    private boolean attackRunning;
    private boolean commandBusy;
    private boolean ifaceProbed;
    private boolean watchWifiToggled;
    private CommandState.Running activeRun;

    @Nullable
    private BroadcastReceiver wifiReceiver;

    public static WPSFragment newInstance(int sectionNumber) {
        WPSFragment fragment = new WPSFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        RootCommand.init(requireContext());
        binding = WpsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.wpsConsole.attachTo(consoleBuffer);
        binding.wpsConsoleEmpty.setDetail(getString(R.string.nh_wps_console_empty_detail));
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines ->
                binding.wpsConsoleEmpty.setVisibility(lines.isEmpty() ? View.VISIBLE : View.GONE));

        binding.wpsBtnEnableWifi.setOnClickListener(v -> enableWifi());
        binding.wpsBtnResetIface.setOnClickListener(v -> resetInterface());

        binding.wpsOptCustompin.setOnCheckedChangeListener((row, checked) ->
                binding.wpsPinLayout.setVisibility(checked ? View.VISIBLE : View.GONE));
        binding.wpsOptDelay.setOnCheckedChangeListener((row, checked) ->
                binding.wpsDelayLayout.setVisibility(checked ? View.VISIBLE : View.GONE));

        binding.wpsRunbar.setOnRunListener(this::onRunTapped);
        binding.wpsRunbar.setSecondaryListener(this::scanWifi);
        binding.wpsTargetEmpty.setDetail(getString(R.string.wps_description));
        renderTargets();
        renderRunbarState();

        // attack state comes from the process table, never from button text
        attackMonitor = ServiceProbe.monitor(ATTACK_CHECK);
        attackMonitor.live().observe(getViewLifecycleOwner(), status -> {
            attackRunning = status == ServiceStatus.ON;
            if (!commandBusy) renderRunbarState();
        });
        attackMonitor.refresh();

        registerWifiReceiver();
        refreshRadioStatus();
        loadInterfaces();
    }

    @Override
    public void onResume() {
        super.onResume();
        // coming back from the terminal is exactly when oneshot may have started or ended
        if (attackMonitor != null) attackMonitor.refresh();
        refreshRadioStatus();
    }

    @Override
    public void onDestroyView() {
        if (wifiReceiver != null) {
            try { requireContext().unregisterReceiver(wifiReceiver); }
            catch (IllegalArgumentException ignored) { }
            wifiReceiver = null;
        }
        refreshHandler.removeCallbacksAndMessages(null);
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // the wear enable sequence leaves clockwork_wifi_setting off; put it back on the way out
        if (watchWifiToggled) {
            RootCommand.run("settings put system clockwork_wifi_setting on");
        }
    }

    ////
    // Status card
    ////

    private void refreshRadioStatus() {
        if (binding == null) return;
        try {
            WifiManager wifi = (WifiManager) requireContext().getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi == null) {
                binding.wpsStatusRadio.setStatus(TechStatus.UNKNOWN);
                return;
            }
            binding.wpsStatusRadio.setStatus(wifi.isWifiEnabled() ? TechStatus.ON : TechStatus.OFF);
        } catch (RuntimeException e) {
            Log.d(TAG, "cannot read the wifi state: " + e.getMessage());
            binding.wpsStatusRadio.setStatus(TechStatus.UNKNOWN);
        }
    }

    private void registerWifiReceiver() {
        wifiReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                refreshRadioStatus();
            }
        };
        IntentFilter filter = new IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requireContext().registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            ContextCompat.registerReceiver(requireContext(), wifiReceiver, filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED);
        }
    }

    /** Lists interfaces with the iw binary CopyBootFiles installs; the picker
     * and the status row read from the same result. */
    private void loadInterfaces() {
        String cmd = NhPaths.APP_SCRIPTS_BIN_PATH
                + "/iw dev | awk '/Interface/ {print $2}' | grep '^wlan' | sort";
        RootCommand.run(15, null, cmd).observe(getViewLifecycleOwner(), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            ifaceProbed = result != null && result.isSuccess();
            interfaces.clear();
            if (ifaceProbed) {
                for (String line : result.stdout.split("\n")) {
                    String name = line.trim();
                    if (!name.isEmpty()) interfaces.add(name);
                }
            } else if (result != null) {
                consoleBuffer.append(result.describeFailure());
            }
            List<String> pickerEntries = new ArrayList<>(interfaces);
            if (pickerEntries.isEmpty()) pickerEntries.add("wlan0");   // legacy default
            if (!pickerEntries.contains(selectedInterface)) selectedInterface = pickerEntries.get(0);
            refreshIfacePicker(pickerEntries);
            refreshIfaceStatus();
        });
    }

    private void refreshIfacePicker(final List<String> pickerEntries) {
        if (binding == null) return;
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                R.layout.nh_wps_dropdown_item, pickerEntries);
        binding.wpsIfaceInput.setAdapter(adapter);
        binding.wpsIfaceInput.setText(selectedInterface, false);
        binding.wpsIfaceInput.setOnItemClickListener((parent, view, position, id) -> {
            String picked = adapter.getItem(position);
            if (picked != null && !picked.equals(selectedInterface)) {
                selectedInterface = picked;
                refreshIfaceStatus();
            }
        });
    }

    private void refreshIfaceStatus() {
        if (binding == null) return;
        if (!ifaceProbed) {
            binding.wpsStatusIface.setStatus(TechStatus.ERROR);
        } else if (interfaces.contains(selectedInterface)) {
            binding.wpsStatusIface.setStatus(TechStatus.ON, selectedInterface);
        } else {
            binding.wpsStatusIface.setStatus(TechStatus.OFF, getString(R.string.nh_wps_iface_missing));
        }
    }

    private void enableWifi() {
        String cmd;
        if (WatchUi.isWatch(requireContext())) {
            // wear firmware may need the setting cycled to load, then the interface raised twice
            watchWifiToggled = true;
            cmd = "settings put system clockwork_wifi_setting on; ifconfig " + selectedInterface
                    + " up; settings put system clockwork_wifi_setting off; sleep 2; ifconfig "
                    + selectedInterface + " up";
        } else {
            cmd = "svc wifi enable";
        }
        runControlCommand(cmd, getString(R.string.nh_wps_enabling), () -> {
            refreshRadioStatus();
            loadInterfaces();
        });
    }

    private void resetInterface() {
        String cmd = WatchUi.isWatch(requireContext())
                ? "ifconfig " + selectedInterface + " down; sleep 1 && ifconfig " + selectedInterface + " up"
                : "svc wifi disable; sleep 1 && svc wifi enable";
        runControlCommand(cmd, getString(R.string.nh_wps_resetting), () -> {
            refreshRadioStatus();
            loadInterfaces();
        });
    }

    /** Radio control commands: output streamed to the console, state re-probed
     * after completion, failures shown as a stderr tail instead of a toast. */
    private void runControlCommand(String command, String busyText, Runnable onDone) {
        if (binding == null || commandBusy) return;
        commandBusy = true;
        binding.wpsRunbar.setBusy(true);
        binding.wpsRunbar.setStatusText(busyText);
        binding.wpsRunbar.setRunLabel(R.string.nh_wps_stop);
        binding.wpsRunbar.setRunEnabled(true);
        consoleBuffer.append(getString(R.string.nh_wps_cmd_line, command));
        observeRun(RootCommand.run(30, consoleBuffer, command), state -> {
            if (finishedOk(state)) {
                if (onDone != null) onDone.run();
                renderRunbarState();
            } else {
                showFailure(state);
            }
        });
    }

    ////
    // Scanning
    ////

    private void scanWifi() {
        if (binding == null || commandBusy) return;
        final String iface = selectedInterface;
        String iwPath = NhPaths.APP_SCRIPTS_BIN_PATH + "/iw";
        // keep only WPS-enabled networks as "BSSID SSID"; fall back to oneshot's
        // own scanner when the host has no awk
        String awkScan = iwPath + " dev " + iface
                + " scan | awk 'BEGIN{bssid=\"\";ssid=\"\";wps=0} /^BSS /{ if (bssid!=\"\" && ssid!=\"\" && wps==1) {print bssid, ssid} bssid=$2; sub(/\\(.*/, \"\", bssid); ssid=\"\"; wps=0 } /SSID:/{ $1=\"\"; sub(/^ /,\"\"); ssid=$0 } /WPS:/{ wps=1 } END{ if (bssid!=\"\" && ssid!=\"\" && wps==1) {print bssid, ssid} }'";
        String pythonScan = NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd python3 "
                + "/sdcard/nh_files/modules/oneshot.py -i " + iface
                + " -s | grep -E '[0-9])' | tr -s ' ' | cut -d ' ' -f 2-3";
        String cmd = "if [ -f /system/bin/awk ]; then " + awkScan + "; else " + pythonScan + "; fi";

        commandBusy = true;
        binding.wpsRunbar.setBusy(true);
        binding.wpsRunbar.setStatusText(getString(R.string.nh_wps_scanning));
        binding.wpsRunbar.setRunLabel(R.string.nh_wps_stop);
        binding.wpsRunbar.setRunEnabled(true);
        showTargetsScanning(iface);
        targets.clear();
        selectedTargetIndex = -1;
        renderTargets();
        consoleBuffer.append(getString(R.string.nh_wps_cmd_line, cmd));
        observeRun(RootCommand.run(90, consoleBuffer, cmd), state -> {
            CommandResult result = state.result();
            String output = result != null ? result.stdout : "";
            if (finishedOk(state)) {
                targets.addAll(parseTargets(output));
                renderTargets();
                if (!targets.isEmpty()) {
                    selectTarget(0);   // the legacy list pre-selected the first network
                    showTargetsFound(targets.size());
                } else if (output.contains("command failed")) {
                    showTargetsError();
                } else {
                    showTargetsEmpty();
                }
                renderRunbarState();
            } else {
                showFailure(state);
                showTargetsError();
            }
        });
    }

    private static List<String> parseTargets(String output) {
        List<String> found = new ArrayList<>();
        for (String line : output.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) found.add(trimmed);
        }
        return found;
    }

    ////
    // Target list
    ////

    private void renderTargets() {
        if (binding == null) return;
        if (selectedTargetIndex >= targets.size()) {
            selectedTargetIndex = targets.size() - 1;
        }
        binding.wpsTargetContainer.removeAllViews();
        targetRows.clear();
        LayoutInflater inflater = getLayoutInflater();
        for (int i = 0; i < targets.size(); i++) {
            final int index = i;
            NhWpsTargetRowBinding row = NhWpsTargetRowBinding.inflate(inflater,
                    binding.wpsTargetContainer, false);
            String[] parts = targets.get(i).split(" ", 2);
            row.wpsRowBssid.setText(parts[0]);
            row.wpsRowSsid.setText(parts.length > 1 ? parts[1] : "");
            row.getRoot().setOnClickListener(v -> selectTarget(index));
            binding.wpsTargetContainer.addView(row.getRoot());
            targetRows.add(row);
        }
        paintTargetRows();
        binding.wpsTargetEmpty.setVisibility(targets.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void selectTarget(int index) {
        selectedTargetIndex = index;
        paintTargetRows();
        renderRunbarState();
    }

    private void paintTargetRows() {
        if (binding == null) return;
        int accent = ContextCompat.getColor(requireContext(), R.color.system_accent);
        int plain = ContextCompat.getColor(requireContext(), R.color.md_theme_dark_onSurface);
        for (int i = 0; i < targetRows.size(); i++) {
            NhWpsTargetRowBinding row = targetRows.get(i);
            boolean selected = i == selectedTargetIndex;
            row.wpsRowSelected.setVisibility(selected ? View.VISIBLE : View.GONE);
            row.wpsRowBssid.setTextColor(selected ? accent : plain);
            row.getRoot().setSelected(selected);   // TalkBack reads the selection
        }
    }

    private String selectedBssid() {
        if (selectedTargetIndex < 0 || selectedTargetIndex >= targets.size()) return "";
        return targets.get(selectedTargetIndex).split(" ", 2)[0];
    }

    private void showTargetsScanning(String iface) {
        binding.wpsTargetEmpty.setTone(TechEmptyView.TONE_EMPTY);
        binding.wpsTargetEmpty.setTitle(getString(R.string.nh_wps_scanning_title));
        binding.wpsTargetEmpty.setDetail(getString(R.string.nh_wps_scanning_detail, iface));
        binding.wpsTargetEmpty.setRetryListener(null);
        binding.wpsTargetEmpty.setVisibility(View.VISIBLE);
    }

    private void showTargetsEmpty() {
        binding.wpsTargetEmpty.setTone(TechEmptyView.TONE_EMPTY);
        binding.wpsTargetEmpty.setTitle(getString(R.string.nh_wps_targets_empty_title));
        binding.wpsTargetEmpty.setDetail(getString(R.string.wps_description));
        binding.wpsTargetEmpty.setRetryListener(null);
        binding.wpsTargetEmpty.setVisibility(View.VISIBLE);
    }

    private void showTargetsError() {
        binding.wpsTargetEmpty.setTone(TechEmptyView.TONE_ERROR);
        binding.wpsTargetEmpty.setTitle(getString(R.string.nh_wps_targets_error_title));
        binding.wpsTargetEmpty.setDetail(getString(R.string.nh_wps_targets_error_detail));
        binding.wpsTargetEmpty.setRetryListener(this::scanWifi);
        binding.wpsTargetEmpty.setVisibility(View.VISIBLE);
    }

    private void showTargetsFound(int count) {
        binding.wpsTargetEmpty.setVisibility(View.GONE);
        consoleBuffer.append(getResources().getQuantityString(
                R.plurals.nh_wps_targets_found, count, count));
    }

    ////
    // Attack launch
    ////

    private void onRunTapped() {
        if (commandBusy) {
            if (activeRun != null) activeRun.cancel();
            return;
        }
        launchAttack();
    }

    private void launchAttack() {
        if (binding == null) return;
        String bssid = selectedBssid();
        if (bssid.isEmpty()) {
            consoleBuffer.append(getString(R.string.nh_wps_no_target));
            binding.wpsRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_wps_no_target));
            return;
        }
        String flags = "";
        if (binding.wpsOptPixiedust.isChecked()) flags += " -K";
        if (binding.wpsOptPixieforce.isChecked()) flags += " -F";
        if (binding.wpsOptBruteforce.isChecked()) flags += " -B";
        if (binding.wpsOptPbc.isChecked()) flags += " --pbc";
        if (binding.wpsOptCustompin.isChecked()) {
            String pin = fieldText(binding.wpsPinInput);
            if (pin.isEmpty()) {
                consoleBuffer.append(getString(R.string.nh_wps_pin_required));
                binding.wpsRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_wps_pin_required));
                return;
            }
            flags += " -p " + pin;
        }
        if (binding.wpsOptDelay.isChecked()) {
            String delay = fieldText(binding.wpsDelayInput);
            if (delay.isEmpty()) {
                consoleBuffer.append(getString(R.string.nh_wps_delay_required));
                binding.wpsRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_wps_delay_required));
                return;
            }
            flags += " -d " + delay;
        }
        String cmd = "python3 /sdcard/nh_files/modules/oneshot.py -b " + bssid
                + " -i " + selectedInterface + flags;
        consoleBuffer.append(getString(R.string.nh_wps_cmd_line, cmd));

        // oneshot prompts on stdin, so it needs a terminal; honor the user's routing
        SharedPreferences prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean preferInApp = prefs.getBoolean(PREF_INAPP_TERMINAL, false);
        boolean inApp = preferInApp && openInAppTerminal(cmd);
        boolean launched = inApp || openExternalTerminal(cmd);
        if (!launched) {
            consoleBuffer.append(getString(R.string.nh_wps_terminal_failed));
            binding.wpsRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_wps_terminal_failed));
            return;
        }
        consoleBuffer.append(getString(inApp
                ? R.string.nh_wps_launched_inapp : R.string.nh_wps_launched_ext));
        // the terminal owns the session; confirm it from the process table shortly after
        refreshHandler.postDelayed(this::refreshAttackState, ATTACK_CONFIRM_DELAY_MS);
        renderRunbarState();
    }

    private void refreshAttackState() {
        if (attackMonitor != null) attackMonitor.refresh();
    }

    private boolean openInAppTerminal(String cmd) {
        try {
            Activity activity = getActivity();
            if (activity instanceof AppCompatActivity) {
                TerminalFragment term = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
                ((AppCompatActivity) activity).getSupportFragmentManager()
                        .beginTransaction()
                        .replace(R.id.container, term)
                        .addToBackStack(null)
                        .commitAllowingStateLoss();
                return true;
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "in-app terminal failed", e);
        }
        return false;
    }

    private boolean openExternalTerminal(String cmd) {
        try {
            Activity activity = getActivity();
            if (activity == null) return false;
            Intent intent = Bridge.createExecuteIntent(KALI_TERMINAL, cmd);
            activity.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            Log.e(TAG, "external terminal failed", e);
        }
        return false;
    }

    ////
    // Run bar state
    ////

    /** One place computing the run bar from real state: the oneshot process
     * table entry, the selected target, and whatever command is in flight. */
    private void renderRunbarState() {
        if (binding == null) return;
        String bssid = selectedBssid();
        if (attackRunning) {
            binding.wpsRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_wps_attack_running));
        } else if (!bssid.isEmpty()) {
            binding.wpsRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_wps_selected_target, bssid));
        } else {
            binding.wpsRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_wps_no_target));
        }
        refreshRunButton();
    }

    private void refreshRunButton() {
        if (binding == null) return;
        binding.wpsRunbar.setRunEnabled(!commandBusy && !selectedBssid().isEmpty());
    }

    /** Shared terminal-state handling: clears the busy marks, then hands the
     * state to the caller. */
    private void observeRun(LiveData<CommandState> live, Consumer<CommandState> onTerminal) {
        live.observe(getViewLifecycleOwner(), state -> {
            if (binding == null) return;
            if (state.isRunning()) {
                activeRun = (CommandState.Running) state;
                return;
            }
            activeRun = null;
            commandBusy = false;
            binding.wpsRunbar.setBusy(false);
            binding.wpsRunbar.setRunLabel(R.string.wps_launch_attack);
            onTerminal.accept(state);
        });
    }

    private static boolean finishedOk(CommandState state) {
        return state instanceof CommandState.Succeeded || state instanceof CommandState.Cancelled;
    }

    private void showFailure(CommandState state) {
        CommandResult result = state.result();
        if (result != null) consoleBuffer.append(result.describeFailure());
        binding.wpsRunbar.setStatus(TechStatus.ERROR);
        refreshRunButton();
    }

    private static String fieldText(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString().trim();
    }
}
