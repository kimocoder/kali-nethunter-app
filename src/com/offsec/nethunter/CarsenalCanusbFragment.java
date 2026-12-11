package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalCanusbFragment extends CarsenalShared {
    private final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private Activity activity;
    private EditText selectedBaudrateUSB;
    private EditText selectedCanSpeedUSB;
    private String selected_usb;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activity = getActivity();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.carsenal_canusb, container, false);

        selectedBaudrateUSB = rootView.findViewById(R.id.baudrate_usb);
        selectedCanSpeedUSB = rootView.findViewById(R.id.canspeed_usb);

        // Devices Interfaces Spinner
        Spinner spinner = rootView.findViewById(R.id.device_interface);
        ImageButton refreshBtn = rootView.findViewById(R.id.refreshUSB);
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                spinner,
                refreshBtn,
                sharedpreferences,
                "selected_usb",
                true,
                iface -> selected_usb = iface
        );

        // Start USB-CAN button
        rootView.findViewById(R.id.start_canusb_send).setOnClickListener(v -> runCanUsb());
        return rootView;
    }

    public void showCanUsbConfig() {
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        View dialogView = inflater.inflate(R.layout.carsenal_canusb_dialog, null);

        // Inputs
        final EditText idInput = dialogView.findViewById(R.id.usb_id_value);
        final EditText counterInput = dialogView.findViewById(R.id.usb_counter_value);
        final EditText sleepInput = dialogView.findViewById(R.id.usb_sleep_value);
        final EditText dataInput = dialogView.findViewById(R.id.usb_data_value);
        final Spinner modeSpinner = dialogView.findViewById(R.id.usb_mode_spinner);
        final SwitchCompat debugSwitch = dialogView.findViewById(R.id.btn_toggle_usb_ttyOutput);

        // Setup mode spinner
        ArrayAdapter<String> adapter = getStringArrayAdapter();
        modeSpinner.setAdapter(adapter);
        modeSpinner.setSelection(0);

        // Load saved preferences
        SharedPreferences prefs = requireContext().getSharedPreferences("carsenal_prefs", Context.MODE_PRIVATE);

        debugSwitch.setChecked(prefs.getBoolean("usb_debug_enabled", false));
        idInput.setText(prefs.getString("usb_id_value", ""));
        counterInput.setText(prefs.getString("usb_counter_value", ""));
        sleepInput.setText(prefs.getString("usb_sleep_value", ""));
        dataInput.setText(prefs.getString("usb_data_value", ""));
        String savedMode = prefs.getString("usb_mode_value", "");
        if (!savedMode.isEmpty()) {
            int pos = adapter.getPosition(savedMode);
            if (pos >= 0) modeSpinner.setSelection(pos);
        }

        // Build dialog
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle("CAN-USB Configuration")
                .setView(dialogView)
                .setPositiveButton("Apply", (dialog, which) -> {
                    SharedPreferences.Editor editor = prefs.edit();

                    editor.putBoolean("usb_debug_enabled", debugSwitch.isChecked());
                    editor.putString("usb_id_value", idInput.getText().toString().trim());
                    editor.putString("usb_counter_value", counterInput.getText().toString().trim());
                    editor.putString("usb_sleep_value", sleepInput.getText().toString().trim());
                    editor.putString("usb_data_value", dataInput.getText().toString().trim());
                    editor.putString("usb_mode_value", modeSpinner.getSelectedItem().toString().trim());

                    editor.apply();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @NonNull
    private ArrayAdapter<String> getStringArrayAdapter() {
        final String[] modeOptions = {"Mode", "0", "1", "2"};
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item, modeOptions) {
            @Override
            public boolean isEnabled(int position) {
                return position != 0; // Disable "Mode" hint
            }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(position == 0 ? Color.GRAY : Color.WHITE);
                return tv;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private void runCanUsb() {
        String USBCANSpeed = selectedCanSpeedUSB.getText().toString().trim();
        String USBBaudrate = selectedBaudrateUSB.getText().toString().trim();
        SharedPreferences prefs = requireContext().getSharedPreferences("carsenal_prefs", Context.MODE_PRIVATE);

        if (selected_usb == null || selected_usb.isEmpty() || selected_usb.equals("USB Devices") || USBCANSpeed.isEmpty() || USBBaudrate.isEmpty()) {
            showToast("Please ensure your USB Device, CAN Speed, Baudrate, and Data fields are set!");
            return;
        }

        String debugEnabled = prefs.getBoolean("usb_debug_enabled", false) ? " -t" : "";
        String idValue = prefs.getString("usb_id_value", "").trim();
        String countValue = prefs.getString("usb_counter_value", "").trim();
        String dataValue = prefs.getString("usb_data_value", "").trim();
        String sleepValue = prefs.getString("usb_sleep_value", "").trim();
        String modeValue = prefs.getString("usb_mode_value", "").trim();

        StringBuilder cmdBuilder = new StringBuilder();
        cmdBuilder.append("canusb -d ").append(selected_usb)
                .append(" -s ").append(USBCANSpeed)
                .append(" -b ").append(USBBaudrate)
                .append(debugEnabled);

        if (!idValue.isEmpty()) cmdBuilder.append(" -i ").append(idValue);
        if (!dataValue.isEmpty()) cmdBuilder.append(" -j ").append(dataValue);
        if (!sleepValue.isEmpty()) cmdBuilder.append(" -g ").append(sleepValue);
        if (!countValue.isEmpty()) cmdBuilder.append(" -n ").append(countValue);
        if (!modeValue.isEmpty()) cmdBuilder.append(" -m ").append(modeValue);

        run_cmd(cmdBuilder.toString());
        activity.invalidateOptionsMenu();
    }
}
