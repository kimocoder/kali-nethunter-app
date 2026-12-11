package com.offsec.nethunter;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.databinding.CarsenalMainBinding;
import com.offsec.nethunter.databinding.CarsenalMainDialogBinding;

import java.util.List;

public class CarsenalMainFragment extends CarsenalShared {
    private static final String IFACE_PATTERN = "^(can|vcan|slcan)[0-9]$";
    private static final String PREFS_FILE = "carsenal_prefs";

    private CarsenalMainBinding binding;
    private CarsenalMainViewModel model;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalMainBinding.inflate(inflater, container, false);
        model = new ViewModelProvider(this).get(CarsenalMainViewModel.class);

        // First run: offer the CAN tools setup (unchanged behavior)
        if (!sharedpreferences.getBoolean("carsenal_setup_done", false)
                && getParentFragment() instanceof CARsenalFragment) {
            ((CARsenalFragment) getParentFragment()).SetupDialog();
        }

        // Real state: status card + run bar from the command sequence, console from the buffer
        model.state().observe(getViewLifecycleOwner(), this::renderState);
        binding.console.attachTo(model.console());
        binding.consoleEmpty.setDetail(getString(R.string.nh_canmain_console_empty_detail));
        model.console().live().observe(getViewLifecycleOwner(), this::renderConsoleState);

        setupTypeSpinner();

        binding.runbar.setOnRunListener(this::startInterfaceFromForm);
        binding.runbar.setSecondaryListener(() -> model.resetInterface());

        binding.vinShow.setOnClickListener(v -> runVinLookup(false));
        binding.vinCheck.setOnClickListener(v -> runVinLookup(true));

        wireCommandRow(binding.startLdattach, binding.cmdLdattach,
                "ldAttach_prefs", "ldAttach_cmd", R.string.ldattach,
                "ldattach --debug --speed 38400 --eightbits --noparity --onestopbit --iflag -ICRNL,INLCR,-IXOFF 29 /dev/rfcomm0");
        wireCommandRow(binding.startSlcand, binding.cmdSlcand,
                "slcand_prefs", "slcand_cmd", R.string.slcand,
                "slcand -s6 -t sw -S 200000 /dev/ttyUSB0");
        wireCommandRow(binding.startSlcanattach, binding.cmdSlcanattach,
                "slcanAttach_prefs", "slcanAttach_cmd", R.string.slcan_attach,
                "slcan_attach -s6 -o /dev/ttyUSB0");
        wireCommandRow(binding.startHlcand, binding.cmdHlcand,
                "hlcand_prefs", "hlcand_cmd", R.string.hlcand,
                "hlcand -F -s 500000 /dev/ttyUSB0");
        wireCommandRow(binding.startRfcommbinder, binding.cmdRfcommbinder,
                "rfcommBinder_prefs", "rfcommBinder_cmd", R.string.RfcommBind,
                "rfcomm bind vcan0 00:AA:BB:CC:DD:EE:FF");
        wireCommandRow(binding.startRfcommconnect, binding.cmdRfcommconnect,
                "rfcommConnect_prefs", "rfcommConnect_cmd", R.string.RfcommConnect,
                "rfcomm connect /dev/ttyS0 00:AA:BB:CC:DD:EE:FF");
        wireCommandRow(binding.startSocketcand, binding.cmdSocketcand,
                "socketcand_prefs", "socketcand_cmd", R.string.socketcand,
                "socketcand -v -l wlan0 -i vcan0");

        return binding.getRoot();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    private void renderState(CarsenalMainViewModel.State state) {
        binding.statusIface.setStatus(state.ifaceStatus, state.ifaceWord);
        binding.statusCmd.setStatus(state.cmdStatus, state.cmdWord);
        binding.runbar.setBusy(state.busy);
        binding.runbar.setRunEnabled(!state.busy);
        binding.runbar.setStatus(state.ifaceStatus, state.ifaceWord);
    }

    private void renderConsoleState(List<String> lines) {
        binding.consoleEmpty.setVisibility(
                lines == null || lines.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ---- interface form -----------------------------------------------------

    private void setupTypeSpinner() {
        final String[] options = {getString(R.string.nh_canmain_iface_type), "can", "vcan", "slcan"};

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(),
                android.R.layout.simple_spinner_item, options) {
            @Override
            public boolean isEnabled(int position) {
                return position != 0;   // hint row
            }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                ((TextView) view).setTextColor(ContextCompat.getColor(requireContext(),
                        position == 0 ? R.color.system_tab_text : R.color.md_theme_dark_onSurface));
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.cantypeSpinner.setAdapter(adapter);
        binding.cantypeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos != 0) {
                    sharedpreferences.edit()
                            .putString("cantype_selected", parent.getItemAtPosition(pos).toString())
                            .apply();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // nothing to do
            }
        });

        // restore the persisted pick instead of snapping back to the hint
        String saved = sharedpreferences.getString("cantype_selected", null);
        if (saved != null) {
            for (int i = 1; i < options.length; i++) {
                if (options[i].equals(saved)) {
                    binding.cantypeSpinner.setSelection(i);
                    break;
                }
            }
        }
    }

    private void startInterfaceFromForm() {
        if (model.busy()) return;
        String iface = textOf(binding.canIface).trim();
        String type = sharedpreferences.getString("cantype_selected", "").trim();
        binding.ifaceInputLayout.setError(null);

        if (iface.isEmpty()) {
            binding.ifaceInputLayout.setError(getString(R.string.nh_canmain_err_iface_empty));
            return;
        }
        if (!iface.matches(IFACE_PATTERN)) {
            binding.ifaceInputLayout.setError(getString(R.string.nh_canmain_err_iface_pattern));
            return;
        }
        if (type.isEmpty()) {
            model.noteError(getString(R.string.nh_canmain_err_type));
            return;
        }

        SharedPreferences prefs = requireContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
        Integer mtu = null;
        Integer txqueuelen = null;
        try {
            String mtuRaw = prefs.getString("mtu_value", "").trim();
            String txqRaw = prefs.getString("txq_value", "").trim();
            if (!mtuRaw.isEmpty()) mtu = Integer.parseInt(mtuRaw);
            if (!txqRaw.isEmpty()) txqueuelen = Integer.parseInt(txqRaw);
        } catch (NumberFormatException e) {
            model.noteError(getString(R.string.nh_canmain_err_number));
            return;
        }

        try {
            model.startInterface(iface, type, mtu, txqueuelen);
        } catch (Exception e) {
            model.noteError(getString(R.string.nh_canmain_err_start, String.valueOf(e.getMessage())));
        }
    }

    // ---- VIN ----------------------------------------------------------------

    private void runVinLookup(boolean check) {
        if (model.busy()) return;
        String vin = textOf(binding.vinNumber).trim();
        if (vin.length() != 17) {
            binding.vinInputLayout.setError(getString(R.string.nh_canmain_err_vin));
            return;
        }
        binding.vinInputLayout.setError(null);
        model.vinLookup(vin, check);
    }

    // ---- daemon command rows ------------------------------------------------

    /** Tap runs the saved command in the terminal; hold opens the Tech edit dialog. */
    private void wireCommandRow(View row, TextView subtitle, String prefFile, String prefKey,
                               @StringRes int nameRes, String defaultCmd) {
        SharedPreferences prefs = requireActivity().getSharedPreferences(prefFile, Context.MODE_PRIVATE);
        String[] cmd = {prefs.getString(prefKey, defaultCmd)};
        String name = getString(nameRes);
        renderCommand(subtitle, cmd[0]);

        row.setOnClickListener(v -> {
            if (cmd[0].trim().isEmpty()) {
                model.noteError(getString(R.string.nh_canmain_err_empty_cmd, name));
                return;
            }
            run_cmd(cmd[0]);
            model.noteLaunched(name);
        });
        row.setOnLongClickListener(v -> {
            editCommand(name, prefs, prefKey, cmd, subtitle, defaultCmd);
            return true;
        });
    }

    private void renderCommand(TextView subtitle, String command) {
        subtitle.setText(command.trim().isEmpty()
                ? getString(R.string.nh_canmain_cmd_not_set) : command);
    }

    /** Edit dialog on the shared Tech field layout; saves to prefs and the row subtitle. */
    private void editCommand(String name, SharedPreferences prefs, String prefKey,
                             String[] cmd, TextView subtitle, String defaultCmd) {
        LinearLayout field = (LinearLayout) LayoutInflater.from(requireContext())
                .inflate(R.layout.view_tech_dialog_field, null);
        TextInputLayout layout = field.findViewById(R.id.tech_dialog_text_layout);
        TextInputEditText edit = field.findViewById(R.id.tech_dialog_text);
        layout.setHint(getString(R.string.nh_canmain_cmd_label));
        edit.setText(cmd[0].isEmpty() ? defaultCmd : cmd[0]);

        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(getString(R.string.nh_canmain_edit_title, name))
                .setView(field)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String newCmd = textOf(edit);
                    cmd[0] = newCmd;
                    prefs.edit().putString(prefKey, newCmd).apply();
                    renderCommand(subtitle, newCmd);
                    model.noteSaved(name);
                })
                .show();
    }

    // ---- settings dialog (menu: Interface settings) --------------------------

    public void showMainConfig() {
        CarsenalMainDialogBinding dialogBinding =
                CarsenalMainDialogBinding.inflate(LayoutInflater.from(requireContext()));
        SharedPreferences prefs = requireContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
        dialogBinding.mtuValue.setText(prefs.getString("mtu_value", ""));
        dialogBinding.txqValue.setText(prefs.getString("txq_value", ""));

        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_canmain_settings_title)
                .setView(dialogBinding.getRoot())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.nh_canmain_apply, null)
                .create();
        // validate inline before saving: a bad MTU used to surface only at start time
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String mtu = textOf(dialogBinding.mtuValue).trim();
            String txq = textOf(dialogBinding.txqValue).trim();
            boolean valid = true;
            valid &= checkNumber(mtu, dialogBinding.mtuInputLayout);
            valid &= checkNumber(txq, dialogBinding.txqInputLayout);
            if (!valid) return;
            prefs.edit()
                    .putString("mtu_value", mtu)
                    .putString("txq_value", txq)
                    .apply();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private boolean checkNumber(String value, TextInputLayout layout) {
        if (value.isEmpty()) {
            layout.setError(null);
            return true;
        }
        try {
            Integer.parseInt(value);
            layout.setError(null);
            return true;
        } catch (NumberFormatException e) {
            layout.setError(getString(R.string.nh_canmain_err_number_field));
            return false;
        }
    }

    private static String textOf(TextInputEditText edit) {
        CharSequence text = edit.getText();
        return text == null ? "" : text.toString();
    }
}
