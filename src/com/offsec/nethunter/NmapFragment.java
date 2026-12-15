package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.components.TechToggleRow;
import com.offsec.nethunter.databinding.NmapBinding;
import com.offsec.nethunter.viewmodels.NmapScanViewModel;

import java.util.ArrayList;

public class NmapFragment extends Fragment {
    private static final String ARG_SECTION_NUMBER = "section_number";

    // Building command line; one flag slot per control, composed in getCmd().
    private static final ArrayList<String> CommandComposed = new ArrayList<>();

    // Picker options map position -> flag; position 0 is the "none" choice.
    private static final String[] INTERFACE_FLAGS =
            {"", " -e wlan0", " -e wlan1", " -e eth0", " -e rndis0"};
    private static final String[] TIMING_FLAGS =
            {"", " -T 0", " -T 1", " -T 2", " -T 3", " -T 4", " -T 5"};
    private static final String[] TECHNIQUE_FLAGS =
            {"", " -sS", " -sT", " -sA", " -sW", " -sM", " -sN", " -sF", " -sX"};

    // Current flag of each picker; [0] so the selection listener can swap it.
    private final String[] interfaceFlag = {""};
    private final String[] timingFlag = {""};
    private final String[] techniqueFlag = {""};

    private String MySearch;
    private String Ports;
    private boolean targetErrorShown;

    @Nullable
    private NmapBinding binding;
    @Nullable
    private NmapScanViewModel scanModel;

    public NmapFragment() {
        // Required empty public constructor
        cleanCmd();
        MySearch = "";
        Ports = "";
    }

    public static NmapFragment newInstance(int sectionNumber) {
        NmapFragment fragment = new NmapFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = NmapBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        scanModel = new ViewModelProvider(this).get(NmapScanViewModel.class);
        // Idempotent; the shared runner only needs an app context once.
        RootCommand.init(requireContext());

        resyncers.clear();
        wireInsets();
        wireForm();
        wireOptions();
        wireRunBar();
        wireConsole();
        updateTargetStatus();
        updatePreview();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    ////
    // Builder wiring
    ////

    private void wireInsets() {
        // Edge-to-edge: keep the builder below the status bar; the run bar
        // applies its own bottom inset.
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(0, bars.top, 0, 0);
            return insets;
        });
    }

    private void wireForm() {
        binding.nmapSearchbar.addTextChangedListener(afterTextChanged(() -> {
            if (binding == null) return;
            removeFromCmd(" " + MySearch);
            MySearch = binding.nmapSearchbar.getText().toString();
            if (!MySearch.isEmpty()) addToCmd(" " + MySearch);
            if (targetErrorShown && !MySearch.trim().isEmpty()) {
                // the missing-target error is resolved; back to honest idle
                targetErrorShown = false;
                CommandState current = currentRunState();
                if (current == null || !current.isRunning()) {
                    setScanStatus(TechStatus.OFF, getString(R.string.nh_nmap_status_idle));
                }
            }
            updateTargetStatus();
            updatePreview();
        }));

        binding.nmapPorts.addTextChangedListener(afterTextChanged(() -> {
            if (binding == null) return;
            removeFromCmd(" -p" + Ports);
            Ports = binding.nmapPorts.getText().toString();
            if (!Ports.isEmpty()) addToCmd(" -p" + Ports);
            updatePreview();
        }));

        bindPicker(binding.nmapIntSpinner, R.array.nmap_interface_array, INTERFACE_FLAGS, interfaceFlag);
        bindPicker(binding.nmapTimingSpinner, R.array.nmap_timing_array, TIMING_FLAGS, timingFlag);
        bindPicker(binding.nmapScanTechSpinner, R.array.nmap_scantechnique_array, TECHNIQUE_FLAGS, techniqueFlag);
    }

    /** Dropdown over a string-array; each position contributes its flag to the command. */
    private void bindPicker(MaterialAutoCompleteTextView dropdown, int optionsRes,
                            final String[] flags, final String[] current) {
        final String[] options = getResources().getStringArray(optionsRes);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, options);
        dropdown.setAdapter(adapter);
        dropdown.setText(options[0], false);
        dropdown.setOnItemClickListener((parent, view, pos, id) -> {
            removeFromCmd(current[0]);
            current[0] = pos >= 0 && pos < flags.length ? flags[pos] : "";
            if (!current[0].isEmpty()) addToCmd(current[0]);
            updatePreview();
        });
        resyncers.add(() -> {
            removeFromCmd(current[0]);
            int pos = java.util.Arrays.asList(options).indexOf(dropdown.getText().toString());
            current[0] = pos >= 0 && pos < flags.length ? flags[pos] : "";
            if (!current[0].isEmpty()) addToCmd(current[0]);
        });
    }

    /** Every flag-bearing control, so a restored view can re-derive the command from what it shows. */
    private final java.util.List<Runnable> resyncers = new ArrayList<>();

    /**
     * Restored rows/dropdowns are set quietly (no listener), and a recreated
     * instance starts from an empty command; rebuild each control's flag from
     * the state actually on screen so Run always matches the UI.
     */
    @Override
    public void onViewStateRestored(@Nullable Bundle savedInstanceState) {
        super.onViewStateRestored(savedInstanceState);
        if (binding == null) return;
        for (Runnable r : resyncers) r.run();
        updatePreview();
    }

    private void wireOptions() {
        wireToggle(binding.nmapPingCheck, " -sn");
        wireToggle(binding.nmapSVCheckbox, " -sV");
        wireToggle(binding.nmapOsonlyCheck, " -O");
        wireToggle(binding.nmapIpv6Check, " -6");
        wireToggle(binding.nmapUdpCheckbox, " -sU");
        wireToggle(binding.nmapTopPortsCheck, " --top-ports 20");
        wireToggle(binding.nmapFastmodeCheck, " -F");
        wireToggle(binding.nmapAllCheck, " -A");
    }

    /** A switch adds or removes its flag; the composed command follows the row. */
    private void wireToggle(TechToggleRow row, final String flag) {
        row.setOnCheckedChangeListener((row1, isChecked) -> {
            if (isChecked) addToCmd(flag);
            else removeFromCmd(flag);
            updatePreview();
        });
        resyncers.add(() -> {
            removeFromCmd(flag);
            if (row.isChecked()) addToCmd(flag);
        });
    }

    private void wireRunBar() {
        binding.nmapRunbar.setOnRunListener(this::onRunTapped);
        binding.nmapRunbar.setSecondaryListener(this::onClearTapped);
        setScanStatus(TechStatus.OFF, getString(R.string.nh_nmap_status_idle));
    }

    private void wireConsole() {
        binding.nmapConsoleEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.nmapConsoleEmpty.setTitle(getString(R.string.nh_nmap_console_empty_title));
        binding.nmapConsoleEmpty.setDetail(getString(R.string.nh_nmap_console_empty_detail));
        binding.nmapConsole.attachTo(scanModel.getConsole());
        scanModel.getConsole().live().observe(getViewLifecycleOwner(), lines -> {
            if (binding == null) return;
            boolean empty = lines == null || lines.isEmpty();
            binding.nmapConsole.setVisibility(empty ? View.GONE : View.VISIBLE);
            binding.nmapConsoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        });

        // Rotation mid-scan: pick the run back up instead of reporting idle.
        LiveData<CommandState> active = scanModel.getActiveRun();
        if (active != null) observeRun(active);
        else if (scanModel.wasHandedOff()) {
            setScanStatus(TechStatus.RUNNING, getString(R.string.nh_nmap_status_external));
        }
    }

    ////
    // Command composition (kept from the legacy builder)
    ////

    private String getCmd() {
        StringBuilder genCmd = new StringBuilder();
        for (int j = CommandComposed.size() - 1; j >= 0; j--) {
            genCmd.append(CommandComposed.get(j));
        }
        return genCmd.toString();
    }

    private static void cleanCmd() {
        if (!CommandComposed.isEmpty()) {
            CommandComposed.subList(0, CommandComposed.size()).clear();
        }
    }

    private static void addToCmd(String opt) {
        CommandComposed.add(opt);
    }

    private static void removeFromCmd(String opt) {
        for (int j = CommandComposed.size() - 1; j >= 0; j--) {
            if (CommandComposed.get(j).equals(opt))
                CommandComposed.remove(j);
        }
    }

    // The preview shows exactly what Run scan will execute.
    private void updatePreview() {
        if (binding == null) return;
        binding.nmapCmdPreview.setText("nmap" + getCmd());
    }

    private void updateTargetStatus() {
        if (binding == null) return;
        String target = MySearch.trim();
        if (target.isEmpty()) {
            binding.nmapStatusTarget.setStatus(TechStatus.OFF, getString(R.string.nh_nmap_target_not_set));
        } else {
            binding.nmapStatusTarget.setStatus(TechStatus.ON, target);
        }
    }

    ////
    // Scan execution
    ////

    private void onRunTapped() {
        if (binding == null || scanModel == null) return;

        LiveData<CommandState> active = scanModel.getActiveRun();
        CommandState current = active == null ? null : active.getValue();
        if (current != null && current.isRunning()) {
            ((CommandState.Running) current).cancel();
            return;
        }
        if (active != null && current == null) {
            // queued on the runner but not RUNNING yet; its state is imminent
            return;
        }

        String target = MySearch.trim();
        if (target.isEmpty()) {
            scanModel.getConsole().append(getString(R.string.nh_nmap_target_required));
            targetErrorShown = true;
            setScanStatus(TechStatus.ERROR, getString(R.string.nh_nmap_status_error));
            return;
        }

        String cmd = "nmap" + getCmd();
        scanModel.getConsole().append(getString(R.string.nh_nmap_line_command, cmd));
        if (inAppTerminalEnabled()) {
            observeRun(scanModel.startScan(cmd));
        } else {
            // No in-app terminal: hand the scan to NHTerm and say so honestly.
            scanModel.getConsole().append(getString(R.string.nh_nmap_line_handed_off));
            scanModel.markHandedOff();
            setScanStatus(TechStatus.RUNNING, getString(R.string.nh_nmap_status_external));
            run_cmd(cmd);
        }
    }

    private void onClearTapped() {
        if (scanModel == null) return;
        scanModel.getConsole().clear();
    }

    /** Busy/finished state comes from the runner's LiveData, never from button text. */
    private void observeRun(LiveData<CommandState> run) {
        run.observe(getViewLifecycleOwner(), state -> {
            if (binding == null || scanModel == null) return;
            boolean running = state.isRunning();
            binding.nmapRunbar.setBusy(running);
            binding.nmapRunbar.setRunLabel(running ? R.string.nh_nmap_stop : R.string.nh_nmap_run);
            binding.nmapRunbar.setRunEnabled(!running || !((CommandState.Running) state).cancelRequested());

            if (running) {
                String word = ((CommandState.Running) state).cancelRequested()
                        ? getString(R.string.nh_nmap_status_stopping)
                        : getString(R.string.nh_nmap_status_running);
                setScanStatus(TechStatus.RUNNING, word);
                return;
            }

            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded) {
                setScanStatus(TechStatus.ON, getString(R.string.nh_nmap_status_finished));
                if (scanModel.markTerminal(state)) {
                    scanModel.getConsole().append(getString(R.string.nh_nmap_line_finished));
                }
            } else if (state instanceof CommandState.Cancelled) {
                setScanStatus(TechStatus.ERROR, getString(R.string.nh_nmap_status_cancelled));
                if (scanModel.markTerminal(state) && result != null) {
                    scanModel.getConsole().append(result.describeFailure());
                }
            } else {
                setScanStatus(TechStatus.ERROR, getString(R.string.nh_nmap_status_error));
                if (scanModel.markTerminal(state) && result != null) {
                    scanModel.getConsole().append(result.describeFailure());
                }
            }
        });
    }

    @Nullable
    private CommandState currentRunState() {
        LiveData<CommandState> active = scanModel == null ? null : scanModel.getActiveRun();
        return active == null ? null : active.getValue();
    }

    private void setScanStatus(TechStatus status, String word) {
        if (binding == null) return;
        binding.nmapStatusScan.setStatus(status, word);
        binding.nmapRunbar.setStatus(status, word);
    }

    private boolean inAppTerminalEnabled() {
        SharedPreferences sp = requireContext()
                .getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        return sp.getBoolean("inapp_terminal_enabled", false);
    }

    ////
    // Bridge side functions
    ////

    public void run_cmd(String cmd) {
        @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
        requireContext().startActivity(intent);
    }

    ////
    // Helpers
    ////

    private static TextWatcher afterTextChanged(final Runnable action) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                action.run();
            }
        };
    }
}
