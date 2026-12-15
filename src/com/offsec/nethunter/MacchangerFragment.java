package com.offsec.nethunter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.MacchangerBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * MAC changer on the Hi-Tech rails: sysfs-backed interface list, one custom-MAC
 * field with a random generator, and every action running through RootCommand so
 * the console shows real output instead of toasts. The old random/custom mode
 * spinner is gone — the field is always editable and Generate/Clear sit under it.
 *
 * The console carries a curated human transcript (audio screen's law): the
 * screen appends its own lines to the TechConsoleView directly instead of
 * attaching it to a CommandConsoleBuffer. Attaching from onCreateView double-
 * registers the view's buffer listener (attachTo() plus onAttachedToWindow(),
 * and CommandConsoleBuffer's CopyOnWriteArrayList accepts duplicates), so every
 * streamed line reached the view twice; and the raw "iface name mac" probe
 * output is internal plumbing that never belonged in the transcript anyway.
 */
public class MacchangerFragment extends Fragment {
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final Pattern MAC = Pattern.compile("^([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}$");
    private static final Pattern IFACE = Pattern.compile("^[a-z0-9._-]{1,15}$");
    private static final int RUN_SECONDS = 30;
    private static final int LIST_SECONDS = 15;

    private MacchangerBinding binding;
    private final Map<String, String> currentMacs = new LinkedHashMap<>();
    private final Map<String, String> originalMacs = new HashMap<>();
    private int lastSelectedIfacePosition;
    private boolean ifaceTouched; // a selection happened; reloads restore it
    private int liveRuns;   // run bar is busy while any command is in flight
    private boolean reloading;
    private boolean interfacesLoaded;

    public static MacchangerFragment newInstance(int sectionNumber) {
        MacchangerFragment fragment = new MacchangerFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        // A re-created view loses the observers that clear these; never inherit stale busy state.
        liveRuns = 0;
        reloading = false;
        binding = MacchangerBinding.inflate(inflater, container, false);
        RootCommand.init(requireContext().getApplicationContext()); // HID pattern: the
        // screen must not depend on some other screen having primed the static

        binding.macRunbar.setOnRunListener(this::onChangeMac);
        binding.macRunbar.setSecondaryListener(this::onResetMac);
        binding.macReload.setOnClickListener(v -> reloadInterfaces());
        binding.macGenerate.setOnClickListener(v -> generate());
        binding.macClear.setOnClickListener(v -> binding.macInput.setText(""));
        binding.macHostnameSet.setOnClickListener(v -> setHostname());
        binding.macEmpty.setRetryListener(this::reloadInterfaces);
        binding.macEmpty.setTitle(getString(R.string.interface_select));
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        reloadInterfaces();
        loadHostname();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    ////
    // Interfaces
    ////

    /**
     * Lists interfaces and MACs from sysfs in one root call; parses "iface name mac"
     * lines from the result's stdout. The raw lines never touch the console: the
     * transcript says "Scanning interfaces…" and then how many were found. Nothing
     * truncates the parse either — it reads CommandResult.stdout, not the console.
     */
    private void reloadInterfaces() {
        if (reloading) return; // one list in flight at a time
        reloading = true;
        log(getString(R.string.nh_mac_scanning));
        String script = "for n in $(ls -1 /sys/class/net 2>/dev/null); do"
                + " [ \"$n\" = lo ] && continue;"
                + " m=$(cat /sys/class/net/$n/address 2>/dev/null);"
                + " echo \"iface $n $m\"; done";
        runLogged(script, LIST_SECONDS, result -> {
            reloading = false;
            if (result == null || !result.isSuccess()) {
                interfacesLoaded = true;
                updateEmpty(true);
                return;
            }
            currentMacs.clear();
            for (String line : result.stdout.split("\n")) {
                if (!line.startsWith("iface ")) continue;
                String[] parts = line.substring("iface ".length()).trim().split("\\s+", 2);
                if (parts.length == 0 || parts[0].isEmpty()) continue;
                currentMacs.put(parts[0].toLowerCase(), parts.length > 1 ? parts[1].trim() : "");
            }
            interfacesLoaded = true;
            applyInterfaceAdapter();
            int found = currentMacs.size();
            log(getResources().getQuantityString(R.plurals.nh_mac_ifaces_found, found, found));
            updateEmpty(false);
        });
    }

    private void applyInterfaceAdapter() {
        MacchangerBinding b = binding;
        if (b == null) return;
        List<String> names = new ArrayList<>(currentMacs.keySet());
        Collections.sort(names, Collections.reverseOrder());
        b.macInterfaceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                lastSelectedIfacePosition = position;
                showMacFor(String.valueOf(parent.getItemAtPosition(position)).toLowerCase());
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        b.macInterfaceSpinner.setAdapter(adapter);
        if (!names.isEmpty()) {
            // Nothing is excluded — users may want even the odd interface — but a
            // MAC-less pseudo-device (bonding_masters and friends) must not win the
            // first pick; after any selection the remembered position is restored.
            int position = ifaceTouched
                    ? Math.min(lastSelectedIfacePosition, names.size() - 1)
                    : defaultIfacePosition(names);
            ifaceTouched = true;
            b.macInterfaceSpinner.setSelection(position);
            showMacFor(names.get(position));
        }
    }

    /** First interface with a readable MAC; 0 when none has one. */
    private int defaultIfacePosition(List<String> names) {
        for (int i = 0; i < names.size(); i++) {
            if (!currentMacs.getOrDefault(names.get(i), "").isEmpty()) return i;
        }
        return 0;
    }

    private void showMacFor(String iface) {
        MacchangerBinding b = binding;
        if (b == null) return;
        String mac = currentMacs.getOrDefault(iface, "");
        b.macCurrentMac.setText(mac.isEmpty() ? getString(R.string.macSeparator) : mac);
        originalMacs.putIfAbsent(iface, mac); // first sight this boot wins; a
        // change must never overwrite the value Reset restores to
    }

    private String selectedIface() {
        MacchangerBinding b = binding;
        if (b == null || b.macInterfaceSpinner.getSelectedItem() == null) return null;
        String iface = String.valueOf(b.macInterfaceSpinner.getSelectedItem()).toLowerCase();
        return IFACE.matcher(iface).matches() ? iface : null;
    }

    ////
    // MAC actions
    ////

    private void generate() {
        MacchangerBinding b = binding;
        if (b == null) return;
        SecureRandom random = new SecureRandom();
        byte[] macAddr = new byte[6];
        random.nextBytes(macAddr);
        // locally administered bit set, unicast bit cleared — same as before
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            if (i > 0) sb.append(':');
            int octet = macAddr[i] & 0xFF;
            if (i == 0) octet = (octet & 0xFE) | 0x02; // locally administered, unicast
            sb.append(String.format("%02x", octet));
        }
        b.macField.setError(null);
        b.macInput.setText(sb.toString());
    }

    private void onChangeMac() {
        MacchangerBinding b = binding;
        if (b == null) return;
        String iface = selectedIface();
        if (iface == null) {
            fail(getString(R.string.nh_mac_no_interface));
            return;
        }
        String mac = b.macInput.getText() == null ? ""
                : b.macInput.getText().toString().trim().toLowerCase();
        if (!MAC.matcher(mac).matches()) {
            b.macField.setError(getString(R.string.nh_mac_invalid));
            fail(getString(R.string.nh_mac_invalid));
            return;
        }
        b.macField.setError(null);
        log(getString(R.string.nh_mac_changing, iface, mac));
        runLogged("ip link set " + iface + " down && ip link set " + iface
                        + " address " + mac + " && ip link set " + iface + " up",
                RUN_SECONDS, result -> {
                    if (result != null && result.isSuccess()) {
                        log(getString(R.string.nh_mac_changed, iface, mac));
                    } else {
                        log(getString(R.string.nh_mac_change_failed, iface));
                    }
                    reloadInterfaces();
                });
    }

    private void onResetMac() {
        MacchangerBinding b = binding;
        if (b == null) return;
        String iface = selectedIface();
        if (iface == null) {
            fail(getString(R.string.nh_mac_no_interface));
            return;
        }
        String mac = originalMacs.get(iface);
        if (mac == null || mac.isEmpty()) {
            fail(getString(R.string.nh_mac_original_unknown, iface));
            return;
        }
        log(getString(R.string.nh_mac_resetting, iface, mac));
        runLogged("ip link set " + iface + " down && ip link set " + iface
                        + " address " + mac + " && ip link set " + iface + " up",
                RUN_SECONDS, result -> {
                    if (result != null && result.isSuccess()) {
                        log(getString(R.string.nh_mac_reset_done, iface, mac));
                    } else {
                        log(getString(R.string.nh_mac_reset_failed, iface));
                    }
                    reloadInterfaces();
                });
    }

    ////
    // Hostname
    ////

    private void loadHostname() {
        runLogged("cat /proc/sys/kernel/hostname", LIST_SECONDS, result -> {
            MacchangerBinding b = binding;
            if (b == null || result == null || !result.isSuccess()) return;
            b.macHostnameInput.setText(result.stdout.trim());
        });
    }

    private void setHostname() {
        MacchangerBinding b = binding;
        if (b == null) return;
        String hostname = b.macHostnameInput.getText() == null ? ""
                : b.macHostnameInput.getText().toString().trim();
        if (!ShellExecuter.isValidHostname(hostname)) {
            fail(getString(R.string.nh_mac_hostname_invalid));
            return;
        }
        runLogged("setprop net.hostname " + ShellExecuter.shellEscape(hostname),
                LIST_SECONDS, result -> {
                    if (result != null && result.isSuccess()) {
                        log(getString(R.string.nh_mac_hostname_set, hostname));
                    }
                    loadHostname();
                });
    }

    ////
    // Plumbing
    ////

    /**
     * One supervised root command; the run bar shows the state and the console the
     * curated transcript. The command's raw stdout/stderr is not streamed to the
     * console — successes speak through the caller's log lines, failures through
     * describeFailure, and the transcript line is appended exactly once.
     */
    private void runLogged(String script, int seconds, @Nullable Consumer<CommandResult> onDone) {
        MacchangerBinding b = binding;
        if (b == null) return;
        final boolean[] handled = {false}; // LiveData terminal values are sticky
        liveRuns++;
        b.macRunbar.setBusy(true);
        b.macRunbar.setStatus(TechStatus.UNKNOWN);
        RootCommand.run(seconds, null, script).observe(getViewLifecycleOwner(), state -> {
            if (binding == null || handled[0] || state.isRunning()) return;
            handled[0] = true;
            CommandResult result = state.result();
            boolean ok = result != null && result.isSuccess();
            if (--liveRuns <= 0) {
                liveRuns = 0;
                binding.macRunbar.setBusy(false);
                binding.macRunbar.setStatus(ok ? TechStatus.ON : TechStatus.ERROR);
            }
            if (!ok && result != null) log(result.describeFailure());
            if (onDone != null) onDone.accept(result);
        });
    }

    private void fail(String message) {
        log(message);
        MacchangerBinding b = binding;
        if (b != null) b.macRunbar.setStatus(TechStatus.ERROR);
    }

    /** Transcript line; the view owns the console (no buffer mirror to double it). */
    private void log(String message) {
        MacchangerBinding b = binding;
        if (b != null) b.macConsole.appendLine(message);
    }

    /** Console wins once there is anything to show; errors surface as a tone. */
    private void updateEmpty(boolean error) {
        MacchangerBinding b = binding;
        if (b == null) return;
        boolean showEmpty = !interfacesLoaded || (b.macConsole.getLines().isEmpty() && !error);
        b.macEmpty.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        b.macConsole.setVisibility(showEmpty ? View.GONE : View.VISIBLE);
        if (error) {
            b.macEmpty.setTone(TechEmptyView.TONE_ERROR);
            b.macEmpty.setTitle(getString(R.string.nh_mac_ifaces_failed));
            b.macEmpty.setRetryListener(this::reloadInterfaces);
            b.macEmpty.setVisibility(View.VISIBLE);
            b.macConsole.setVisibility(View.GONE);
        }
    }
}
