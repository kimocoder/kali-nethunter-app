package com.offsec.nethunter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.NfcAdvancedBinding;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/* ========================================================= */
/* Advanced Attacks Fragment                                 */
/* ========================================================= */
public class NFCAdvancedFragment extends Fragment {

    @Nullable
    private NfcAdvancedBinding binding;
    @Nullable
    private NFCAdvancedViewModel model;

    /* The command in flight, straight from the CommandState stream */
    @Nullable
    private CommandState.Running activeRun;

    /* Storage-arrival checks are rare and tiny; one shared daemon-safe thread. */
    private static final ExecutorService storageChecks = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nfc-adv-storage-check");
        t.setDaemon(true);
        return t;
    });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = NfcAdvancedBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // scoped to the NFC host: console, capability and a running attack
        // survive tab switches and rotation
        ViewModelProvider owner = new ViewModelProvider(
                getParentFragment() != null ? getParentFragment() : requireActivity());
        model = owner.get(NFCAdvancedViewModel.class);

        binding.advConsole.attachTo(model.console());
        model.console().live().observe(getViewLifecycleOwner(), this::renderConsoleState);
        binding.advConsoleEmpty.setIcon(R.drawable.ic_action_nfc);
        binding.advConsoleEmpty.setTitle(getString(R.string.nh_nfcb_adv_empty_console_title));
        binding.advConsoleEmpty.setDetail(getString(R.string.nh_nfcb_adv_empty_console_detail));

        model.capability().observe(getViewLifecycleOwner(), this::applyCapability);

        binding.advRefreshHardware.setOnClickListener(x -> model.probeHardware());
        binding.readerDiagnostics.setOnClickListener(x -> runDiagnostics());
        binding.hfSearch.setOnClickListener(x -> runHfSearch());
        binding.mfClassicDump.setOnClickListener(x -> confirmAndRunDump());
        binding.mfKeyRecovery.setOnClickListener(x -> confirmAndRunKeyRecovery());
        binding.uidSpoof.setOnClickListener(x -> runUidSpoof());
        binding.replayAttack.setOnClickListener(x -> runReplay());
        binding.relayAttack.setOnClickListener(x -> showRelayPlan());

        binding.advRunBar.setOnRunListener(this::stopActiveRun);
        binding.advRunBar.setSecondaryListener(() -> model.console().clear());
        binding.advRunBar.setRunEnabled(false);
        binding.advRunBar.setStatus(TechStatus.OFF, getString(R.string.nh_nfcb_adv_status_idle));

        // a run started before this view exists keeps driving the run bar; the
        // sticky LiveData replays its latest state into the fresh observer
        if (model.activeRun() != null) {
            observeRun(model.activeLabel(), model.activeRun());
        }
        model.probeHardware();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    /* ================= HARDWARE CAPABILITY ================= */

    private void applyCapability(NfcCapabilityEngine.Capability cap) {
        if (binding == null || model == null) return;

        boolean proxmarkReady = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                && cap.proxmarkInstalled;
        boolean libnfcReady = cap.externalAvailable && cap.libnfcInstalled;
        boolean mfocReady = cap.externalAvailable && cap.mfocInstalled;

        binding.advAdapterStatus.setStatus(cap.externalAvailable ? TechStatus.ON : TechStatus.OFF);
        binding.advProxmarkStatus.setStatus(proxmarkReady ? TechStatus.ON : TechStatus.OFF);
        binding.advLibnfcStatus.setStatus(libnfcReady ? TechStatus.ON : TechStatus.OFF);
        binding.advMfocStatus.setStatus(mfocReady ? TechStatus.ON : TechStatus.OFF);

        binding.hwStatus.setText(cap.describeExternal(requireContext()));
        binding.hwHint.setVisibility(cap.externalAvailable ? View.GONE : View.VISIBLE);

        recomputeOperationButtons(cap);
    }

    private void recomputeOperationButtons(NfcCapabilityEngine.Capability cap) {
        if (binding == null) return;

        boolean proxmarkReady = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                && cap.proxmarkInstalled;
        boolean canSearch = proxmarkReady || (cap.externalAvailable && cap.libnfcInstalled);
        boolean canDump = proxmarkReady || (cap.externalAvailable && cap.mfocInstalled);
        boolean idle = activeRun == null;

        binding.readerDiagnostics.setEnabled(idle && canSearch);
        binding.hfSearch.setEnabled(idle && canSearch);
        binding.mfClassicDump.setEnabled(idle && canDump);
        binding.mfKeyRecovery.setEnabled(idle && canDump);
        binding.uidSpoof.setEnabled(idle && cap.canSpoofUID());
        binding.replayAttack.setEnabled(idle && cap.canReplayRF());
        binding.relayAttack.setEnabled(idle && cap.canRelay());
    }

    /* ================= OPERATIONS ================= */

    private void runDiagnostics() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null) return;
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_diagnostics),
                    "proxmark3" + cap.proxmarkDeviceArg() + " -c 'hw status'");
        } else if (cap.libnfcInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_diagnostics), "nfc-list -v");
        } else {
            consoleError(getString(R.string.nh_nfcb_adv_need_tools));
        }
    }

    private void runHfSearch() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null) return;
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_hf_search),
                    "proxmark3" + cap.proxmarkDeviceArg() + " -c 'hf search'");
        } else if (cap.libnfcInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_hf_search), "nfc-list");
        } else {
            consoleError(getString(R.string.nh_nfcb_adv_need_scan_tool));
        }
    }

    /* Attack-class operations are confirmed before they take over the reader. */
    private void confirmAndRunDump() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfcb_adv_confirm_dump_title)
                .setMessage(R.string.nh_nfcb_adv_confirm_dump)
                .setPositiveButton(R.string.nh_nfcb_adv_btn_dump, (d, w) -> runClassicDump())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void runClassicDump() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null) return;
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_dump), "mkdir -p /sdcard/nh_files/NFC; proxmark3"
                    + cap.proxmarkDeviceArg()
                    + " -c 'hf mf autopwn; hf mf dump'");
        } else if (cap.mfocInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_dump),
                    "mkdir -p /sdcard/nh_files/NFC; mfoc -O /sdcard/nh_files/NFC/mfoc_$(date +%Y%m%d_%H%M%S).mfd");
        } else {
            consoleError(getString(R.string.nh_nfcb_adv_need_dump_tool));
        }
    }

    private void confirmAndRunKeyRecovery() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfcb_adv_confirm_keys_title)
                .setMessage(R.string.nh_nfcb_adv_confirm_keys)
                .setPositiveButton(R.string.nh_nfcb_adv_btn_keys, (d, w) -> runKeyRecovery())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void runKeyRecovery() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null) return;
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_keys), "mkdir -p /sdcard/nh_files/NFC; proxmark3"
                    + cap.proxmarkDeviceArg()
                    + " -c 'hf mf autopwn'");
        } else if (cap.mfocInstalled) {
            run(getString(R.string.nh_nfcb_adv_btn_keys),
                    "mkdir -p /sdcard/nh_files/NFC; mfoc -O /sdcard/nh_files/NFC/mfoc_keys_$(date +%Y%m%d_%H%M%S).mfd");
        } else {
            consoleError(getString(R.string.nh_nfcb_adv_need_recovery_tool));
        }
    }

    private void runUidSpoof() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null || model == null) return;
        if (!cap.canSpoofUID()) {
            consoleError(getString(R.string.nh_nfcb_adv_need_proxmark_uid));
            return;
        }

        String uid = binding.uidInput.getText().toString().replaceAll("\\s+", "");
        // Current Iceman firmware rejects 'hf 14a sim' without -t; 1 = MIFARE Classic 1k.
        String sim = "hf 14a sim -t 1";
        String command;
        if (uid.isEmpty()) {
            command = "proxmark3" + cap.proxmarkDeviceArg() + " -c '" + sim + "'";
        } else {
            if (!isValidUid(uid)) {
                binding.uidLayout.setError(getString(R.string.nh_nfcb_adv_invalid_uid));
                return;
            }
            binding.uidLayout.setError(null);
            command = "proxmark3" + cap.proxmarkDeviceArg() + " -c '" + sim + " --uid " + uid + "'";
        }
        run(getString(R.string.nh_nfcb_adv_btn_spoof), command);
    }

    /* 4, 7 or 10 byte UIDs, hex only. */
    private boolean isValidUid(String uid) {
        int length = uid.length();
        if (length != 8 && length != 14 && length != 20) return false;
        for (int i = 0; i < length; i++) {
            if (Character.digit(uid.charAt(i), 16) < 0) return false;
        }
        return true;
    }

    private void runReplay() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null) return;
        if (!cap.canReplayRF()) {
            consoleError(getString(R.string.nh_nfcb_adv_need_proxmark_replay));
            return;
        }
        run(getString(R.string.nh_nfcb_adv_btn_replay),
                "proxmark3" + cap.proxmarkDeviceArg() + " -c 'hf 14a replay'");
    }

    private void showRelayPlan() {
        NfcCapabilityEngine.Capability cap = currentCapability();
        if (cap == null) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfcb_adv_relay_title)
                .setMessage(getString(R.string.nh_nfcb_adv_relay_msg, cap.adapterLabel(requireContext())))
                .setPositiveButton(R.string.nh_nfcb_dv_close, null)
                .show();
    }

    @Nullable
    private NfcCapabilityEngine.Capability currentCapability() {
        if (model == null) return null;
        NfcCapabilityEngine.Capability cap = model.capability().getValue();
        if (cap == null) {
            consoleError(getString(R.string.nh_nfcb_adv_hw_checking));
            model.probeHardware();
        }
        return cap;
    }

    /* ================= COMMAND LIFECYCLE ================= */

    /* Commands run under RootCommand inside the Kali chroot; the console
       mirrors the buffer and the run bar follows the CommandState stream. */
    private boolean activeCommandStorageBound;

    private void run(String label, String command) {
        if (model == null || activeRun != null) return;
        activeCommandStorageBound = command.contains("/sdcard/");
        observeRun(label, model.run(label, command), activeCommandStorageBound);
    }

    private void observeRun(@Nullable String label, LiveData<CommandState> state) {
        observeRun(label, state, false);
    }

    private void observeRun(@Nullable String label, LiveData<CommandState> state, boolean storageBound) {
        state.observe(getViewLifecycleOwner(), s -> renderRunState(label, s, storageBound));
    }

    private void renderRunState(@Nullable String label, CommandState state, boolean storageBound) {
        if (binding == null || model == null) return;
        String name = label == null ? "" : label;

        if (state instanceof CommandState.Running) {
            activeRun = (CommandState.Running) state;
            binding.advRunBar.setBusy(true);
            binding.advRunBar.setRunEnabled(true);
            binding.advRunBar.setStatus(TechStatus.RUNNING,
                    getString(R.string.nh_nfcb_adv_status_running, name));
            NfcCapabilityEngine.Capability cap = model.capability().getValue();
            if (cap != null) recomputeOperationButtons(cap);
            return;
        }

        activeRun = null;
        binding.advRunBar.setBusy(false);
        binding.advRunBar.setRunEnabled(false);

        if (state.result() != null && state.result().isSuccess()) {
            binding.advRunBar.setStatus(TechStatus.ON,
                    getString(R.string.nh_nfcb_adv_status_done, state.result().exitCode));
            if (storageBound && model.firstTerminalDelivery(state)) verifyDumpReachedStorage();
        } else {
            String failure = state.result() != null ? state.result().describeFailure() : name;
            binding.advRunBar.setStatus(TechStatus.ERROR, failure);
            if (model.firstTerminalDelivery(state)) {
                model.console().append(failure);
            }
        }

        NfcCapabilityEngine.Capability cap = model.capability().getValue();
        if (cap != null) recomputeOperationButtons(cap);
    }

    private void stopActiveRun() {
        CommandState.Running running = activeRun;
        if (running != null) running.cancel();
    }

    private void renderConsoleState(List<String> lines) {
        if (binding == null) return;
        binding.advConsoleEmpty.setVisibility(
                lines == null || lines.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /* No toasts for failures: the console gets the line, the status goes red. */
    private void consoleError(String message) {
        if (model == null) return;
        model.console().append(message);
        if (binding != null) {
            binding.advRunBar.setStatus(TechStatus.ERROR, message);
        }
    }

    /* RootCommand's chroot wrapper sets no mounts itself: without bootkali's bind
       mounts the dump lands inside the chroot and the success is a lie. Verify the
       folder the Dump Viewer reads and warn (never fail) when nothing arrived. */
    private void verifyDumpReachedStorage() {
        storageChecks.execute(() -> {
            File dir = new File(android.os.Environment.getExternalStorageDirectory(), "nh_files/NFC");
            String[] files = dir.list();
            if (files != null && files.length > 0) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (binding != null) consoleError(getString(R.string.nh_nfcb_adv_storage_warn));
            });
        });
    }
}
