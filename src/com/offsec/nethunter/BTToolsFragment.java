package com.offsec.nethunter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.BtToolsBinding;

import java.util.regex.Pattern;

/**
 * Tools tab of the Bluetooth arsenal: l2ping, rfcomm scan, redfang and
 * blueranger hand off to the terminal (run_cmd) with inline field validation;
 * the SDP browser runs as a RootCommand streaming into the console above the
 * run bar, so its state and completion are real instead of an optimistic toast.
 */
public class BTToolsFragment extends BTShared {

    private static final int SDP_TIMEOUT_SECONDS = 120;

    // Field validation: values are spliced into shell lines, so keep them boring.
    private static final Pattern IFACE = Pattern.compile("[A-Za-z0-9.\\-]+");
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-fXx:.\\-]+");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,5}");
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9._/\\-]+");

    private BtToolsBinding binding;
    private final CommandConsoleBuffer sdpBuffer = new CommandConsoleBuffer();
    @Nullable
    private LiveData<CommandState> sdpRun;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        RootCommand.init(requireContext());
        binding = BtToolsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.sdpOutput.attachTo(sdpBuffer);
        binding.sdpEmpty.setDetail(getString(R.string.nh_bttools_console_empty_detail));
        binding.runbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        // empty overlay leaves as soon as real output lands
        sdpBuffer.live().observe(getViewLifecycleOwner(), lines -> {
            if (binding != null && !lines.isEmpty()) binding.sdpEmpty.setVisibility(View.GONE);
        });

        binding.setTarget.setOnClickListener(v -> {
            binding.sdpAddress.setError(null);
            binding.sdpAddressEdit.setText(
                    PreferencesData.getString(requireContext(), "selected_address", ""));
        });

        binding.startL2ping.setOnClickListener(v -> runL2ping());
        binding.startRfcommscan.setOnClickListener(v -> runRfcommScan());
        binding.startRedfang.setOnClickListener(v -> runRedfang());
        binding.startBlueranger.setOnClickListener(v -> runBlueranger());

        binding.runbar.setOnRunListener(this::onRunTapped);
        binding.runbar.setSecondaryListener(this::clearConsole);
    }

    //////
    // Terminal-routed tools: validation fails inline on the field, not as a toast.
    //////

    private void runL2ping() {
        String iface = readIface();
        String target = readAddress();
        String size = readNumber(binding.l2pingSize);
        String count = readNumber(binding.l2pingCount);
        if (iface == null || target == null || size == null || count == null) return;
        String flood = binding.l2pingFlood.isChecked() ? " -f " : "";
        String reverse = binding.l2pingReverse.isChecked() ? " -r " : "";
        run_cmd_inapp("echo -ne \"\\033]0;Pinging BT device\\007\" && clear;l2ping -i " + iface
                + " -s " + size + " -c " + count + flood + reverse + " " + target
                + " && echo \"\nPinging done.\"");
    }

    private void runRfcommScan() {
        String target = readAddress();
        if (target == null) return;
        run_cmd_inapp("echo -ne \"\\033]0;RFComm Scan\\007\" && clear;rfcomm_scan " + target);
    }

    private void runRedfang() {
        String range = readValidated(binding.redfangRange, ADDRESS,
                R.string.nh_bttools_err_range, R.string.nh_bttools_err_addr_chars);
        String logfile = readValidated(binding.redfangLog, PATH,
                R.string.nh_bttools_err_logfile, R.string.nh_bttools_err_path_chars);
        if (range == null || logfile == null) return;
        run_cmd_inapp("echo -ne \"\\033]0;Redfang\\007\" && clear;fang -r " + range + " -o " + logfile);
    }

    private void runBlueranger() {
        String iface = readIface();
        String target = readAddress();
        if (iface == null || target == null) return;
        run_cmd_inapp("echo -ne \"\\033]0;Blueranger\\007\" && clear;blueranger " + iface + " " + target);
    }

    //////
    // SDP browser: RootCommand with the console buffer attached; the run bar's
    // label and busy state come from the command state, never from button text.
    //////

    private void onRunTapped() {
        CommandState current = sdpRun == null ? null : sdpRun.getValue();
        if (current instanceof CommandState.Running) {
            ((CommandState.Running) current).cancel();
            return;
        }
        startSdp();
    }

    private void startSdp() {
        String iface = readIface();
        String target = readAddress();
        if (iface == null || target == null) return;
        sdpBuffer.clear();    // legacy replaced the whole output on every run
        binding.sdpEmpty.setVisibility(View.GONE);
        binding.runbar.setBusy(true);
        binding.runbar.setRunLabel(R.string.nh_bttools_stop);
        binding.runbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_bttools_sdp_browsing));
        sdpRun = RootCommand.runChroot(SDP_TIMEOUT_SECONDS, sdpBuffer,
                "sdptool -i " + iface + " browse " + target
                        + " | sed '/^\\[/d' | sed '/^Linux/d'");
        sdpRun.observe(getViewLifecycleOwner(), this::onSdpState);
    }

    private void onSdpState(CommandState state) {
        if (binding == null) return;
        if (state instanceof CommandState.Running) {
            if (((CommandState.Running) state).cancelRequested()) {
                binding.runbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_bttools_sdp_stopping));
            }
            return;
        }
        binding.runbar.setBusy(false);
        binding.runbar.setRunLabel(R.string.nh_bttools_sdp_run);
        CommandResult result = state.result();
        if (state instanceof CommandState.Succeeded) {
            boolean anyOutput = !sdpBuffer.snapshot().isEmpty();
            binding.runbar.setStatus(anyOutput ? TechStatus.ON : TechStatus.OFF,
                    getString(anyOutput ? R.string.nh_bttools_sdp_done : R.string.nh_bttools_sdp_nothing));
            if (!anyOutput) {
                showSdpEmpty(R.string.nh_bttools_no_services_title,
                        getString(R.string.nh_bttools_no_services_detail), TechEmptyView.TONE_EMPTY);
            }
            return;
        }
        // failed or cancelled: the reason goes to the console, not a toast
        String failure = result == null ? getString(R.string.nh_cmd_status_error) : result.describeFailure();
        sdpBuffer.append(failure);
        binding.runbar.setStatus(state instanceof CommandState.Cancelled ? TechStatus.OFF : TechStatus.ERROR,
                failure);
        if (sdpBuffer.snapshot().isEmpty()) {
            showSdpEmpty(R.string.nh_ui_error_title, failure, TechEmptyView.TONE_ERROR);
        }
    }

    private void clearConsole() {
        sdpBuffer.clear();
        CommandState current = sdpRun == null ? null : sdpRun.getValue();
        if (!(current instanceof CommandState.Running)) {
            binding.runbar.setBusy(false);
            binding.runbar.setRunLabel(R.string.nh_bttools_sdp_run);
            binding.runbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        }
        showSdpEmpty(R.string.nh_bttools_console_empty_title,
                getString(R.string.nh_bttools_console_empty_detail), TechEmptyView.TONE_EMPTY);
    }

    private void showSdpEmpty(int titleRes, CharSequence detail, int tone) {
        binding.sdpEmpty.setTone(tone);
        binding.sdpEmpty.setTitle(getString(titleRes));
        binding.sdpEmpty.setDetail(detail);
        binding.sdpEmpty.setVisibility(View.VISIBLE);
    }

    //////
    // Validation helpers: setError on the TextInputLayout, null when unusable.
    //////

    @Nullable
    private String readIface() {
        return readValidated(binding.hciInterface, IFACE,
                R.string.nh_bttools_err_iface, R.string.nh_bttools_err_iface_invalid);
    }

    @Nullable
    private String readAddress() {
        return readValidated(binding.sdpAddress, ADDRESS,
                R.string.nh_bttools_err_target, R.string.nh_bttools_err_addr_chars);
    }

    @Nullable
    private String readNumber(TextInputLayout field) {
        return readValidated(field, NUMBER,
                R.string.nh_bttools_err_numeric, R.string.nh_bttools_err_numeric);
    }

    @Nullable
    private String readValidated(TextInputLayout field, Pattern allowed,
                                 int emptyRes, int charsetRes) {
        CharSequence raw = field.getEditText() == null ? "" : field.getEditText().getText();
        String value = raw == null ? "" : raw.toString().trim();
        field.setError(null);
        if (value.isEmpty()) {
            field.setError(getString(emptyRes));
            return null;
        }
        if (!allowed.matcher(value).matches()) {
            field.setError(getString(charsetRes));
            return null;
        }
        return value;
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
