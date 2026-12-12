package com.offsec.nethunter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.BtSpoofBinding;

import java.util.regex.Pattern;

/**
 * Spoof tab of the Bluetooth arsenal: spooftooph address/class/name spoofing.
 * "Refresh" reads the adapter through RootCommand into the status card (no su
 * on the UI thread, no hand-rolled executor); "Apply spoof" keeps the terminal
 * handoff with inline validation instead of toasts.
 */
public class BTSpoofFragment extends BTShared {

    private static final int REFRESH_TIMEOUT_SECONDS = 60;

    // Values are spliced into shell lines, so keep them boring.
    private static final Pattern IFACE = Pattern.compile("[A-Za-z0-9.\\-]+");
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-fXx:.\\-]+");

    // One hciconfig pass; the fragment parses the marker-prefixed lines.
    private static final String READ_ADAPTER_AWK =
            "/UP/{u=1} /DOWN/{d=1}"
            + " /BD Address:/{print \"ADDR \" $3}"
            + " /Device Class:/{print \"TYPE \" $3 \" \" $4 \" \" $5}"
            + " !/Device Class:/&&/Class:/{print \"CLASS \" $2}"
            + " /Name:/{print \"NAME \" $0}"
            + " END{if(u)print \"STATE up\"; else print \"STATE down\"}";

    private BtSpoofBinding binding;
    @Nullable
    private LiveData<CommandState> refreshRun;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        RootCommand.init(requireContext());
        binding = BtSpoofBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.spoofEmpty.setDetail(getString(R.string.nh_bttools_spoof_empty_detail));
        binding.adapterStatus.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_bttools_adapter_not_checked));
        binding.runbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));

        binding.setTarget.setOnClickListener(v -> {
            binding.targetAddress.setError(null);
            binding.targetClass.setError(null);
            binding.targetAddressEdit.setText(
                    PreferencesData.getString(requireContext(), "selected_address", ""));
            binding.targetClassEdit.setText(
                    PreferencesData.getString(requireContext(), "selected_class", ""));
            binding.targetNameEdit.setText(
                    PreferencesData.getString(requireContext(), "selected_name", ""));
        });

        binding.runbar.setOnRunListener(this::applySpoof);
        binding.runbar.setSecondaryListener(this::refreshSpoof);
    }

    //////
    // Apply: terminal handoff (run_cmd), validation lands inline on the fields.
    //////

    private void applySpoof() {
        String iface = readIface();
        if (iface == null) return;
        String address = readOptionalValue(binding.targetAddress);
        String deviceClass = readOptionalValue(binding.targetClass);
        if (address == null || deviceClass == null) return;
        CharSequence rawName = binding.targetNameEdit.getText();
        String name = rawName == null ? "" : rawName.toString().trim();
        if (address.isEmpty() && deviceClass.isEmpty() && name.isEmpty()) {
            binding.targetAddress.setError(getString(R.string.nh_bttools_err_spoof_param));
            return;
        }
        String classArgs = (deviceClass.isEmpty() ? "" : " -c " + deviceClass)
                + (name.isEmpty() ? "" : " -n " + shellQuote(name));
        if (!address.isEmpty()) {
            // spooftooph wants the interface down for an address change, then
            // up again before class/name stick
            run_cmd("echo -ne \"\\033]0;Spoofing Bluetooth\\007\" && clear;echo 'Spooftooph started..';spooftooph -i "
                    + iface + " -a " + address + "; sleep 2 && hciconfig " + iface + " up && spooftooph -i "
                    + iface + classArgs
                    + " && echo '\nBringing interface up with hciconfig..\n\nClass/Name changed.");
        } else {
            run_cmd("echo -ne \"\\033]0;Spoofing Bluetooth\\007\" && clear;echo 'Spooftooph started..';spooftooph -i "
                    + iface + classArgs + " && echo '\nClass/Name changed.");
        }
    }

    /** Single-quote for the shell so device names with spaces or quotes stay one argument. */
    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    //////
    // Refresh: one observable chroot run; the status card mirrors its state.
    //////

    private void refreshSpoof() {
        CommandState current = refreshRun == null ? null : refreshRun.getValue();
        if (current instanceof CommandState.Running) return;
        String iface = readIface();
        if (iface == null) return;
        binding.runbar.setBusy(true);
        binding.adapterStatus.setStatus(TechStatus.RUNNING, getString(R.string.nh_bttools_adapter_checking));
        binding.runbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_bttools_adapter_checking));
        refreshRun = RootCommand.runChroot(REFRESH_TIMEOUT_SECONDS, null,
                "hciconfig 2>/dev/null | grep -q '^" + iface + ":' || echo MISSING",
                "hciconfig " + iface + " -a 2>/dev/null | awk '" + READ_ADAPTER_AWK + "'");
        refreshRun.observe(getViewLifecycleOwner(), this::onRefreshState);
    }

    private void onRefreshState(CommandState state) {
        if (binding == null || state instanceof CommandState.Running) return;
        binding.runbar.setBusy(false);
        CommandResult result = state.result();
        if (state instanceof CommandState.Succeeded && result != null) {
            renderAdapter(result.stdout);
            return;
        }
        String failure = result == null ? getString(R.string.nh_cmd_status_error) : result.describeFailure();
        binding.adapterStatus.setStatus(TechStatus.ERROR, getString(R.string.nh_cmd_status_error));
        binding.runbar.setStatus(TechStatus.ERROR, failure);
        binding.currentValues.setVisibility(View.GONE);
        binding.spoofEmpty.setTone(TechEmptyView.TONE_ERROR);
        binding.spoofEmpty.setTitle(getString(R.string.nh_ui_error_title));
        binding.spoofEmpty.setDetail(failure);
        binding.spoofEmpty.setVisibility(View.VISIBLE);
    }

    /** Parses the marker lines of the refresh command into the status card. */
    private void renderAdapter(String stdout) {
        boolean missing = false;
        String state = null, address = null, deviceClass = null, classType = null, name = null;
        for (String line : stdout.split("\n")) {
            if ("MISSING".equals(line)) missing = true;
            else if (line.startsWith("STATE ")) state = line.substring(6).trim();
            else if (line.startsWith("ADDR ")) address = line.substring(5).trim();
            else if (line.startsWith("CLASS ")) deviceClass = line.substring(6).trim();
            else if (line.startsWith("TYPE ")) classType = line.substring(5).trim();
            else if (line.startsWith("NAME ")) name = nameValue(line.substring(5));
        }
        if (missing) {
            binding.adapterStatus.setStatus(TechStatus.ERROR, getString(R.string.nh_bttools_adapter_missing));
            binding.runbar.setStatus(TechStatus.ERROR, getString(R.string.nh_bttools_adapter_missing));
            binding.currentValues.setVisibility(View.GONE);
            binding.spoofEmpty.setTone(TechEmptyView.TONE_ERROR);
            binding.spoofEmpty.setTitle(getString(R.string.nh_bttools_adapter_missing));
            binding.spoofEmpty.setDetail(null);
            binding.spoofEmpty.setVisibility(View.VISIBLE);
            return;
        }
        boolean up = "up".equals(state);
        String word = getString(up ? R.string.nh_bttools_adapter_up : R.string.nh_bttools_adapter_down);
        binding.adapterStatus.setStatus(up ? TechStatus.ON : TechStatus.OFF, word);
        binding.runbar.setStatus(up ? TechStatus.ON : TechStatus.OFF, word);
        binding.spoofEmpty.setVisibility(View.GONE);
        binding.currentValues.setVisibility(View.VISIBLE);
        String none = getString(R.string.nh_bttools_value_none);
        binding.currentAddress.setText(valueOr(address, none));
        binding.currentClass.setText(valueOr(deviceClass, none));
        binding.currentClassType.setText(valueOr(classType, none));
        binding.currentName.setText(valueOr(name, none));
    }

    /** hciconfig prints the name quoted (Name: 'Device'); keep what is between the quotes. */
    private static String nameValue(String raw) {
        String text = raw.trim();
        int first = text.indexOf('\'');
        int last = text.lastIndexOf('\'');
        if (first >= 0 && last > first) return text.substring(first + 1, last);
        return text.startsWith("Name:") ? text.substring(5).trim() : text;
    }

    private static String valueOr(String value, String none) {
        return value == null || value.isEmpty() ? none : value;
    }

    //////
    // Validation helpers: setError on the TextInputLayout, null when unusable.
    //////

    @Nullable
    private String readIface() {
        CharSequence raw = binding.spoofInterfaceEdit.getText();
        String value = raw == null ? "" : raw.toString().trim();
        binding.spoofInterface.setError(null);
        if (value.isEmpty()) {
            binding.spoofInterface.setError(getString(R.string.nh_bttools_err_iface));
            return null;
        }
        if (!IFACE.matcher(value).matches()) {
            binding.spoofInterface.setError(getString(R.string.nh_bttools_err_iface_invalid));
            return null;
        }
        return value;
    }

    /** Optional value: empty passes, but characters that would break the shell fail. */
    @Nullable
    private String readOptionalValue(TextInputLayout field) {
        CharSequence raw = field.getEditText() == null ? "" : field.getEditText().getText();
        String value = raw == null ? "" : raw.toString().trim();
        field.setError(null);
        if (!value.isEmpty() && !ADDRESS.matcher(value).matches()) {
            field.setError(getString(R.string.nh_bttools_err_addr_chars));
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
