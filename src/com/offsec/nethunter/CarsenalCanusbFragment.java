package com.offsec.nethunter;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.CarsenalCanusbBinding;
import com.offsec.nethunter.databinding.CarsenalCanusbDialogBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalCanusbFragment extends CarsenalShared {
    private final ShellExecuter exe = new ShellExecuter();   // SpinnerUtils legacy parameter
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    private CarsenalCanusbBinding binding;
    private CarsenalCanusbViewModel model;
    private String selectedUsb = SpinnerUtils.USB_HINT;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalCanusbBinding.inflate(inflater, container, false);
        model = new ViewModelProvider(this).get(CarsenalCanusbViewModel.class);
        RootCommand.init(requireContext().getApplicationContext());

        // Real state: probed device + last action; console holds launch notes
        model.state().observe(getViewLifecycleOwner(), this::renderState);
        binding.console.attachTo(model.console());
        binding.consoleEmpty.setDetail(getString(R.string.nh_cancar_console_empty_detail));
        model.console().live().observe(getViewLifecycleOwner(), this::renderConsoleState);

        // Devices Interfaces Spinner
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                binding.deviceInterface,
                binding.refreshUSB,
                sharedpreferences,
                "selected_usb",
                true,
                iface -> {
                    selectedUsb = iface == null ? SpinnerUtils.USB_HINT : iface;
                    model.noteInterface(selectedUsb);
                    if (binding != null) {
                        clearInlineError();
                        renderRunBar();
                    }
                });

        // Start USB-CAN (sticky run bar)
        binding.runbar.setOnRunListener(this::runCanUsb);
        // Readiness depends on these fields; without a watcher Start stays
        // disabled after the user fixes a field that failed validation.
        TextWatcher readinessWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { renderRunBar(); }
        };
        binding.baudrateUsb.addTextChangedListener(readinessWatcher);
        binding.canspeedUsb.addTextChangedListener(readinessWatcher);
        renderRunBar();

        return binding.getRoot();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onDestroy() {
        executorService.shutdown();
        super.onDestroy();
    }

    private void renderState(CarsenalCanusbViewModel.State state) {
        if (binding == null) return;
        binding.statusIface.setStatus(state.ifaceStatus, state.ifaceWord);
        binding.statusAction.setStatus(state.actionStatus, state.actionWord);
        renderRunBar();
    }

    private void renderConsoleState(List<String> lines) {
        if (binding == null) return;
        binding.consoleEmpty.setVisibility(
                lines == null || lines.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ---- run bar: enabled from real readiness, status hints say what's missing --

    private void renderRunBar() {
        if (binding == null) return;
        CarsenalCanusbViewModel.State state = model.state().getValue();
        if (state == null) return;

        boolean ready = deviceReal() && speedSet() && baudrateSet();
        binding.runbar.setRunEnabled(ready);
        if (state.actionStatus == TechStatus.ERROR) {
            binding.runbar.setStatus(TechStatus.ERROR, state.actionWord);
        } else if (state.actionStatus == TechStatus.ON) {
            binding.runbar.setStatus(TechStatus.ON, state.actionWord);
        } else if (!deviceReal()) {
            binding.runbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_cancar_err_device));
        } else if (!baudrateSet()) {
            binding.runbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_cancar_err_baudrate));
        } else if (!speedSet()) {
            binding.runbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_cancar_err_canspeed));
        } else {
            binding.runbar.setStatus(TechStatus.UNKNOWN, selectedUsb);
        }
    }

    private boolean deviceReal() {
        return !selectedUsb.trim().isEmpty() && !SpinnerUtils.USB_HINT.equals(selectedUsb);
    }

    private String baudrate() {
        return binding.baudrateUsb.getText().toString().trim();
    }

    private String canSpeed() {
        return binding.canspeedUsb.getText().toString().trim();
    }

    private boolean baudrateSet() {
        return !baudrate().isEmpty();
    }

    private boolean speedSet() {
        return !canSpeed().isEmpty();
    }

    // ---- inline validation (was one lumped toast) ------------------------------

    private void failValidation(@Nullable com.google.android.material.textfield.TextInputLayout layout, int messageRes) {
        if (binding == null) return;
        if (layout != null) layout.setError(getString(messageRes));
        String message = getString(messageRes);
        binding.inlineError.setText(message);
        binding.inlineError.setVisibility(View.VISIBLE);
        model.noteError(message);
    }

    private void clearInlineError() {
        if (binding == null) return;
        binding.inlineError.setVisibility(View.GONE);
        binding.baudrateLayout.setError(null);
        binding.canspeedLayout.setError(null);
    }

    private void runCanUsb() {
        clearInlineError();
        String USBCANSpeed = canSpeed();
        String USBBaudrate = baudrate();
        SharedPreferences prefs = requireContext().getSharedPreferences("carsenal_prefs", Context.MODE_PRIVATE);

        if (!deviceReal()) {
            failValidation(null, R.string.nh_cancar_err_device);
            return;
        }
        if (!isNumber(USBBaudrate)) {
            failValidation(binding.baudrateLayout, R.string.nh_cancar_err_baudrate);
            return;
        }
        if (!isNumber(USBCANSpeed)) {
            failValidation(binding.canspeedLayout, R.string.nh_cancar_err_canspeed);
            return;
        }

        String debugEnabled = prefs.getBoolean("usb_debug_enabled", false) ? " -t" : "";
        String idValue = prefs.getString("usb_id_value", "").trim();
        String countValue = prefs.getString("usb_counter_value", "").trim();
        String dataValue = prefs.getString("usb_data_value", "").trim();
        String sleepValue = prefs.getString("usb_sleep_value", "").trim();
        String modeValue = prefs.getString("usb_mode_value", "").trim();

        StringBuilder cmdBuilder = new StringBuilder();
        cmdBuilder.append("canusb -d ").append(ShellExecuter.shellEscape(selectedUsb))
                .append(" -s ").append(USBCANSpeed)
                .append(" -b ").append(USBBaudrate)
                .append(debugEnabled);

        if (!idValue.isEmpty()) cmdBuilder.append(" -i ").append(idValue);
        if (!dataValue.isEmpty()) cmdBuilder.append(" -j ").append(dataValue);
        if (!sleepValue.isEmpty()) cmdBuilder.append(" -g ").append(sleepValue);
        if (!countValue.isEmpty()) cmdBuilder.append(" -n ").append(countValue);
        if (!modeValue.isEmpty()) cmdBuilder.append(" -m ").append(modeValue);

        String command = cmdBuilder.toString();
        run_cmd_inapp(command);
        model.noteLaunched("canusb", selectedUsb, command);
        activity.invalidateOptionsMenu();
    }

    private static boolean isNumber(String text) {
        try {
            //noinspection ResultOfMethodCallIgnored
            Long.parseLong(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public void showCanUsbConfig() {
        CarsenalCanusbDialogBinding dialogBinding =
                CarsenalCanusbDialogBinding.inflate(LayoutInflater.from(requireContext()));

        // Setup mode spinner ("Mode" hint row + token values)
        ArrayAdapter<String> adapter = getStringArrayAdapter();
        dialogBinding.usbModeSpinner.setAdapter(adapter);
        dialogBinding.usbModeSpinner.setSelection(0);

        // Load saved preferences
        SharedPreferences prefs = requireContext().getSharedPreferences("carsenal_prefs", Context.MODE_PRIVATE);

        dialogBinding.btnToggleUsbTtyOutput.setCheckedQuietly(prefs.getBoolean("usb_debug_enabled", false));
        dialogBinding.usbIdValue.setText(prefs.getString("usb_id_value", ""));
        dialogBinding.usbCounterValue.setText(prefs.getString("usb_counter_value", ""));
        dialogBinding.usbSleepValue.setText(prefs.getString("usb_sleep_value", ""));
        dialogBinding.usbDataValue.setText(prefs.getString("usb_data_value", ""));
        String savedMode = prefs.getString("usb_mode_value", "");
        if (!savedMode.isEmpty()) {
            int pos = adapter.getPosition(savedMode);
            if (pos >= 0) dialogBinding.usbModeSpinner.setSelection(pos);
        }

        // Build dialog
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_cancar_config_title)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(R.string.nh_cancar_apply, (dialog, which) -> {
                    SharedPreferences.Editor editor = prefs.edit();

                    editor.putBoolean("usb_debug_enabled", dialogBinding.btnToggleUsbTtyOutput.isChecked());
                    editor.putString("usb_id_value", dialogBinding.usbIdValue.getText().toString().trim());
                    editor.putString("usb_counter_value", dialogBinding.usbCounterValue.getText().toString().trim());
                    editor.putString("usb_sleep_value", dialogBinding.usbSleepValue.getText().toString().trim());
                    editor.putString("usb_data_value", dialogBinding.usbDataValue.getText().toString().trim());
                    editor.putString("usb_mode_value", ((String) dialogBinding.usbModeSpinner.getSelectedItem()).trim());

                    editor.apply();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    @NonNull
    private ArrayAdapter<String> getStringArrayAdapter() {
        final String[] modeOptions = {getString(R.string.Mode), "0", "1", "2"};
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item, modeOptions) {
            @Override
            public boolean isEnabled(int position) {
                return position != 0; // Disable "Mode" hint
            }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(ContextCompat.getColor(requireContext(), position == 0
                        ? R.color.system_tab_text : R.color.md_theme_dark_onSurface));
                return tv;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }
}
