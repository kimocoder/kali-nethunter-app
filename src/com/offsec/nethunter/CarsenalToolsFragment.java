package com.offsec.nethunter;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalToolsFragment extends CarsenalShared {
    final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private Activity activity;
    private boolean isInteractiveEnabled = false;
    private boolean isVerboseEnabled = false;
    private boolean isDisableLoopbackEnabled = false;
    private String selected_caniface;
    private final String[] canGenCmd = {""};
    private final String[] canSnifferCmd = {""};
    private final String[] canDumpCmd = {""};
    private final String[] canSendCmd = {""};
    private final String[] canPlayerCmd = {""};
    private final String[] sequenceFinderCmd = {""};
    private final String[] freediagCmd = {""};
    private final String[] diagTestCmd = {""};
    private final String[] cannelloniCmd = {""};
    private final String[] asc2logCmd = {""};
    private final String[] log2ascCmd = {""};

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activity = getActivity();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.carsenal_tools, container, false);
        View dialogView = inflater.inflate(R.layout.carsenal_tools_dialog, container, false);

        final EditText cansend_sequence = dialogView.findViewById(R.id.cansend_sequence);
        final EditText SelectedRHost = dialogView.findViewById(R.id.cannelloni_rhost);
        final EditText SelectedRPort = dialogView.findViewById(R.id.cannelloni_rport);
        final EditText SelectedLPort = dialogView.findViewById(R.id.cannelloni_lport);
        final EditText CustomCmd = rootView.findViewById(R.id.customcmd);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        activity = getActivity();

        // Load saved commands or empty strings
        canGenCmd[0] = prefs.getString("canGen_cmd", "");
        canSnifferCmd[0] = prefs.getString("canSniffer_cmd", "");
        canDumpCmd[0] = prefs.getString("canDump_cmd", "");
        canSendCmd[0] = prefs.getString("canSend_cmd", "");
        canPlayerCmd[0] = prefs.getString("canPlayer_cmd", "");
        sequenceFinderCmd[0] = prefs.getString("sequenceFinder_cmd", "");
        freediagCmd[0] = prefs.getString("freediag_cmd", "");
        diagTestCmd[0] = prefs.getString("diagTest_cmd", "");
        cannelloniCmd[0] = prefs.getString("cannelloni_cmd", "");
        asc2logCmd[0] = prefs.getString("asc2log_cmd", "");
        log2ascCmd[0] = prefs.getString("log2asc_cmd", "");

        // Interfaces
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
                false,
                iface -> selected_caniface = iface
        );

        // Interactive Switch
        SwitchCompat switchInteractive = dialogView.findViewById(R.id.btn_toggle_interactive);
        switchInteractive.setChecked(isInteractiveEnabled);

        switchInteractive.setOnCheckedChangeListener((buttonView, isChecked) -> {
            isInteractiveEnabled = isChecked;

            int color = isInteractiveEnabled ? android.R.color.holo_green_light : android.R.color.holo_red_light;
            switchInteractive.setTextColor(ContextCompat.getColorStateList(requireContext(), color));
        });

        // Verbose Switch
        SwitchCompat switchVerbose = dialogView.findViewById(R.id.btn_toggle_verbose);
        switchVerbose.setChecked(isVerboseEnabled);

        switchVerbose.setOnCheckedChangeListener((buttonView, isChecked) -> {
            isVerboseEnabled = isChecked;

            int color = isVerboseEnabled ? android.R.color.holo_green_light : android.R.color.holo_red_light;
            switchVerbose.setTextColor(ContextCompat.getColorStateList(requireContext(), color));
        });

        // Loopback Switch (inverted logic)
        SwitchCompat switchLoopback = dialogView.findViewById(R.id.btn_toggle_loopback);
        switchLoopback.setChecked(!isDisableLoopbackEnabled);

        switchLoopback.setOnCheckedChangeListener((buttonView, isChecked) -> {
            isDisableLoopbackEnabled = !isChecked; // invert logic here

            int color = isDisableLoopbackEnabled ? android.R.color.holo_red_light : android.R.color.holo_green_light; //invert color
            switchLoopback.setTextColor(ContextCompat.getColorStateList(requireContext(), color));
        });

        // Input File browse button
        ImageButton inputfilebrowse = dialogView.findViewById(R.id.inputfilebrowse);
        TextInputEditText inputfilepath = dialogView.findViewById(R.id.inputfilepath);

        inputfilebrowse.setOnClickListener(v -> {
            RootFileBrowserDialog dialog = new RootFileBrowserDialog(requireContext(), inputfilepath::setText);
            dialog.show();
        });

        // Output File browse button
        ImageButton outputfilebrowse = dialogView.findViewById(R.id.outputfilebrowse);
        TextInputEditText outputfilepath = dialogView.findViewById(R.id.outputfilepath);

        outputfilebrowse.setOnClickListener(v -> {
            RootFileBrowserDialog dialog = new RootFileBrowserDialog(requireContext(), outputfilepath::setText);
            dialog.show();
        });

        // Tools
        // CanGen
        Button CanGenButton = rootView.findViewById(R.id.start_cangen);
        CanGenButton.setOnClickListener(v -> {
            String verboseEnabled = prefs.getBoolean("verbose_enabled", isVerboseEnabled) ? " -v" : "";
            String disableLoopbackEnabled = !prefs.getBoolean("disable_loopback", !isDisableLoopbackEnabled) ? " -x" : "";

            if (!canGenCmd[0].isEmpty()) {
                run_cmd(canGenCmd[0]);
            } else if (!selected_caniface.isEmpty() && !selected_caniface.equals("None")) {
                run_cmd("cangen " + selected_caniface + verboseEnabled + disableLoopbackEnabled);
            } else {
                showToast("Please ensure your CAN Interface field is set!");
            }

            activity.invalidateOptionsMenu();
        });
        CanGenButton.setOnLongClickListener(v -> {
            String verboseEnabled = prefs.getBoolean("verbose_enabled", isVerboseEnabled) ? " -v" : "";
            String disableLoopbackEnabled = !prefs.getBoolean("disable_loopback", !isDisableLoopbackEnabled) ? " -x" : "";
            String defaultCmd = "cangen " + selected_caniface + verboseEnabled + disableLoopbackEnabled;

            showEditCommandDialog("Edit CanGen Command", canGenCmd, "canGen_cmd", defaultCmd);
            return true;
        });

        // CanSniffer
        Button CanSnifferButton = rootView.findViewById(R.id.start_cansniffer);
        CanSnifferButton.setOnClickListener(v -> {
            if (!canSnifferCmd[0].isEmpty()) {
                run_cmd(canSnifferCmd[0]);
            } else if (!selected_caniface.isEmpty() && !selected_caniface.equals("None")) {
                run_cmd("cansniffer " + selected_caniface);
            } else {
                showToast("Please ensure your CAN Interface field is set!");
            }
            activity.invalidateOptionsMenu();
        });
        CanSnifferButton.setOnLongClickListener(v -> {
            String defaultCmd = "cansniffer " + selected_caniface;
            showEditCommandDialog("Edit CanSniffer Command", canSnifferCmd, "canSniffer_cmd", defaultCmd);
            return true;
        });

        // CanDump
        Button CanDumpButton = rootView.findViewById(R.id.start_candump);
        CanDumpButton.setOnClickListener(v -> {
            String outputfile = prefs.getString(
                    "output_file",
                    (outputfilepath != null && outputfilepath.getText() != null) ? outputfilepath.getText().toString() : ""
            );

            if (!canDumpCmd[0].isEmpty()) {
                run_cmd(canDumpCmd[0]);
            } else if (!selected_caniface.isEmpty() && !selected_caniface.equals("Interfaces") && !outputfile.isEmpty()) {
                run_cmd("candump " + selected_caniface + " -f " + outputfile);
            } else {
                showToast("Please ensure your CAN Interface and Output File fields are set!");
            }

            activity.invalidateOptionsMenu();
        });
        CanDumpButton.setOnLongClickListener(v -> {
            String outputfile = prefs.getString(
                    "output_file",
                    (outputfilepath != null && outputfilepath.getText() != null) ? outputfilepath.getText().toString() : ""
            );
            String defaultCmd = "candump " + selected_caniface + " -f " + outputfile;

            showEditCommandDialog("Edit CanDump Command", canDumpCmd, "canDump_cmd", defaultCmd);
            return true;
        });

        // CanSend
        Button CanSendButton = rootView.findViewById(R.id.start_cansend);
        CanSendButton.setOnClickListener(v -> {
            String sequence = prefs.getString("cansend_sequence", cansend_sequence.getText().toString());

            if (!canSendCmd[0].isEmpty()) {
                run_cmd(canSendCmd[0]);
            } else if (!selected_caniface.equals("Interfaces") && !sequence.isEmpty()) {
                run_cmd("cansend " + selected_caniface + " " + sequence);
            } else {
                showToast("Please ensure your CAN Interface and Sequence fields are set!");
            }

            activity.invalidateOptionsMenu();
        });
        CanSendButton.setOnLongClickListener(v -> {
            String savedSequence = prefs.getString("cansend_sequence", "");
            String defaultCmd = "cansend " + selected_caniface + " " + savedSequence;

            showEditCommandDialog("Edit CanSend Command", canSendCmd, "canSend_cmd", defaultCmd);
            return true;
        });

        // CanPlayer
        Button CanPlayerButton = rootView.findViewById(R.id.start_canplayer);
        CanPlayerButton.setOnClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );
            String interactiveEnabled = prefs.getBoolean("interactive_enabled", isInteractiveEnabled) ? " -i" : "";
            String verboseEnabled = prefs.getBoolean("verbose_enabled", isVerboseEnabled) ? " -v" : "";
            String disableLoopbackEnabled = !prefs.getBoolean("disable_loopback", !isDisableLoopbackEnabled) ? " -x" : "";

            if (!canPlayerCmd[0].isEmpty()) {
                run_cmd(canPlayerCmd[0]);
            } else if (!inputfile.isEmpty()) {
                run_cmd("canplayer -I " + inputfile + interactiveEnabled + verboseEnabled + disableLoopbackEnabled);
            } else {
                showToast("Please ensure your Input File field is set!");
            }

            activity.invalidateOptionsMenu();
        });
        CanPlayerButton.setOnLongClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );
            String interactiveEnabled = prefs.getBoolean("interactive_enabled", isInteractiveEnabled) ? " -i" : "";
            String verboseEnabled = prefs.getBoolean("verbose_enabled", isVerboseEnabled) ? " -v" : "";
            String disableLoopbackEnabled = !prefs.getBoolean("disable_loopback", !isDisableLoopbackEnabled) ? " -x" : "";

            String defaultCmd = "canplayer -I " + inputfile + interactiveEnabled + verboseEnabled + disableLoopbackEnabled;

            showEditCommandDialog("Edit CanPlayer Command", canPlayerCmd, "canPlayer_cmd", defaultCmd);
            return true;
        });

        // SequenceFinder
        Button SequenceFinderButton = rootView.findViewById(R.id.start_sequencefinder);
        SequenceFinderButton.setOnClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );

            if (!sequenceFinderCmd[0].isEmpty()) {
                run_cmd(sequenceFinderCmd[0]);
            } else if (!inputfile.isEmpty()) {
                run_cmd("/opt/car_hacking/sequence_finder.sh " + inputfile);
            } else {
                showToast("Please ensure your Input File field is set!");
            }

            activity.invalidateOptionsMenu();
        });
        SequenceFinderButton.setOnLongClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );
            String defaultCmd = "/opt/car_hacking/sequence_finder.sh " + inputfile;

            showEditCommandDialog("Edit SequenceFinder Command", sequenceFinderCmd, "sequenceFinder_cmd", defaultCmd);
            return true;
        });

        // Freediag
        Button FreediagButton = rootView.findViewById(R.id.start_freediag);
        FreediagButton.setOnClickListener(v -> {
            if (!freediagCmd[0].isEmpty()) {
                run_cmd(freediagCmd[0]);
            } else {
                run_cmd("cd /opt/car_hacking/freediag/build/scantool && freediag");
            }
            activity.invalidateOptionsMenu();
        });
        FreediagButton.setOnLongClickListener(v -> {
            String defaultCmd = "cd /opt/car_hacking/freediag/build/scantool && freediag";
            showEditCommandDialog("Edit Freediag Command", freediagCmd, "freediag_cmd", defaultCmd);
            return true;
        });

        // diagTest
        Button diagTestButton = rootView.findViewById(R.id.start_diagtest);
        diagTestButton.setOnClickListener(v -> {
            if (!diagTestCmd[0].isEmpty()) {
                run_cmd(diagTestCmd[0]);
            } else {
                run_cmd("cd /opt/car_hacking/freediag/build/scantool && diag_test");
            }
            activity.invalidateOptionsMenu();
        });
        diagTestButton.setOnLongClickListener(v -> {
            String defaultCmd = "cd /opt/car_hacking/freediag/build/scantool && diag_test";
            showEditCommandDialog("Edit diag_test Command", diagTestCmd, "diagTest_cmd", defaultCmd);
            return true;
        });

        // Cannelloni
        Button CannelloniButton = rootView.findViewById(R.id.start_cannelloni);
        CannelloniButton.setOnClickListener(v -> {
            String rhost = prefs.getString("cannelloni_rhost", SelectedRHost.getText().toString());
            String rport = prefs.getString("cannelloni_rport", SelectedRPort.getText().toString());
            String lport = prefs.getString("cannelloni_lport", SelectedLPort.getText().toString());

            if (!cannelloniCmd[0].isEmpty()) {
                run_cmd(cannelloniCmd[0]);
            } else {
                if (selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
                    showToast("Please select a CAN Interface!");
                    return;
                }

                // Check IP address (basic validation)
                if (!rhost.matches(
                        "^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)\\.){3}" +
                                "(25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)$")) {
                    showToast("RHOST must be a valid IP address (e.g., 192.168.1.100)");
                    return;
                }

                // Check ports (valid range 1-65535)
                try {
                    int rPortInt = Integer.parseInt(rport);
                    int lPortInt = Integer.parseInt(lport);
                    if (rPortInt < 1 || rPortInt > 65535) {
                        showToast("RPORT must be between 1 and 65535");
                        return;
                    }
                    if (lPortInt < 1 || lPortInt > 65535) {
                        showToast("LPORT must be between 1 and 65535");
                        return;
                    }
                } catch (NumberFormatException e) {
                    showToast("Ports must be numeric");
                    return;
                }

                run_cmd("sudo cannelloni -I " + selected_caniface + " -R " + rhost + " -r " + rport + " -l " + lport);
            }
            activity.invalidateOptionsMenu();
        });
        CannelloniButton.setOnLongClickListener(v -> {
            String rhost = prefs.getString("cannelloni_rhost", SelectedRHost.getText().toString());
            String rport = prefs.getString("cannelloni_rport", SelectedRPort.getText().toString());
            String lport = prefs.getString("cannelloni_lport", SelectedLPort.getText().toString());

            String defaultCmd = "sudo cannelloni -I " + selected_caniface + " -R " + rhost + " -r " + rport + " -l " + lport;
            showEditCommandDialog("Edit Cannelloni Command", cannelloniCmd, "cannelloni_cmd", defaultCmd);
            return true;
        });

        // Asc2Log
        Button Asc2LogButton = rootView.findViewById(R.id.start_asc2log);
        Asc2LogButton.setOnClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );

            String outputfile = prefs.getString(
                    "output_file",
                    (outputfilepath != null && outputfilepath.getText() != null) ? outputfilepath.getText().toString() : ""
            );

            if (!asc2logCmd[0].isEmpty()) {
                run_cmd(asc2logCmd[0]);
            } else if (!inputfile.isEmpty() && !outputfile.isEmpty()) {
                run_cmd("asc2log -I " + inputfile + " -O " + outputfile);
            } else {
                showToast("Please ensure your Input and Output File fields are set!");
            }
            activity.invalidateOptionsMenu();
        });
        Asc2LogButton.setOnLongClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );

            String outputfile = prefs.getString(
                    "output_file",
                    (outputfilepath != null && outputfilepath.getText() != null) ? outputfilepath.getText().toString() : ""
            );

            String defaultCmd = "asc2log -I " + inputfile + " -O " + outputfile;
            showEditCommandDialog("Edit Asc2Log Command", asc2logCmd, "asc2log_cmd", defaultCmd);
            return true;
        });

        // Log2Asc
        Button Log2AscButton = rootView.findViewById(R.id.start_log2asc);
        Log2AscButton.setOnClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );

            String outputfile = prefs.getString(
                    "output_file",
                    (outputfilepath != null && outputfilepath.getText() != null) ? outputfilepath.getText().toString() : ""
            );

            if (!log2ascCmd[0].isEmpty()) {
                run_cmd(log2ascCmd[0]);
            } else if (!selected_caniface.isEmpty() && !selected_caniface.equals("Interfaces") && !inputfile.isEmpty() && !outputfile.isEmpty()) {
                run_cmd("log2asc -I " + inputfile + " -O " + outputfile + " " + selected_caniface);
            } else {
                showToast("Please ensure your CAN Interface, Input and Output File fields are set!");
            }
            activity.invalidateOptionsMenu();
        });
        Log2AscButton.setOnLongClickListener(v -> {
            String inputfile = prefs.getString(
                    "input_file",
                    (inputfilepath != null && inputfilepath.getText() != null) ? inputfilepath.getText().toString() : ""
            );

            String outputfile = prefs.getString(
                    "output_file",
                    (outputfilepath != null && outputfilepath.getText() != null) ? outputfilepath.getText().toString() : ""
            );

            String defaultCmd = "log2asc -I " + inputfile + " -O " + outputfile + " " + selected_caniface;
            showEditCommandDialog("Edit Log2asc Command", log2ascCmd, "log2asc_cmd", defaultCmd);
            return true;
        });

        // Start CustomCommand
        Button CustomCmdButton = rootView.findViewById(R.id.start_customcmd);

        CustomCmdButton.setOnClickListener(v -> {
            String command = CustomCmd.getText().toString();

            if (!command.isEmpty()) {
                run_cmd(command);
            } else {
                showToast("Please ensure your Custom Command field is set!");
            }

            activity.invalidateOptionsMenu();
        });

        return rootView;
    }
    public void showToolsConfig() {
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        View dialogView = inflater.inflate(R.layout.carsenal_tools_dialog, null);

        // Text fields
        TextInputEditText cansendSequence = dialogView.findViewById(R.id.cansend_sequence);
        TextInputEditText rhost = dialogView.findViewById(R.id.cannelloni_rhost);
        TextInputEditText rport = dialogView.findViewById(R.id.cannelloni_rport);
        TextInputEditText lport = dialogView.findViewById(R.id.cannelloni_lport);
        TextInputEditText inputFile = dialogView.findViewById(R.id.inputfilepath);
        TextInputEditText outputFile = dialogView.findViewById(R.id.outputfilepath);

        // Switches
        SwitchCompat switchInteractive = dialogView.findViewById(R.id.btn_toggle_interactive);
        SwitchCompat switchVerbose = dialogView.findViewById(R.id.btn_toggle_verbose);
        SwitchCompat switchLoopback = dialogView.findViewById(R.id.btn_toggle_loopback);

        // Load saved values
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        cansendSequence.setText(prefs.getString("cansend_sequence", ""));
        rhost.setText(prefs.getString("cannelloni_rhost", ""));
        rport.setText(prefs.getString("cannelloni_rport", ""));
        lport.setText(prefs.getString("cannelloni_lport", ""));
        inputFile.setText(prefs.getString("input_file", ""));
        outputFile.setText(prefs.getString("output_file", ""));
        switchInteractive.setChecked(isInteractiveEnabled);
        switchVerbose.setChecked(isVerboseEnabled);
        switchLoopback.setChecked(!isDisableLoopbackEnabled);

        // Browse buttons — use dialogView.getContext() to ensure proper context
        ImageButton inputfilebrowse = dialogView.findViewById(R.id.inputfilebrowse);
        inputfilebrowse.setOnClickListener(v -> {
            RootFileBrowserDialog browserDialog = new RootFileBrowserDialog(dialogView.getContext(), inputFile::setText);
            browserDialog.show();
        });

        ImageButton outputfilebrowse = dialogView.findViewById(R.id.outputfilebrowse);
        outputfilebrowse.setOnClickListener(v -> {
            RootFileBrowserDialog browserDialog = new RootFileBrowserDialog(dialogView.getContext(), outputFile::setText);
            browserDialog.show();
        });

        // Build the dialog
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle("Tools Settings")
                .setView(dialogView)
                .setPositiveButton("Save", (dialog, which) -> {
                    prefs.edit()
                            .putString("cansend_sequence", cansendSequence.getText() != null
                                    ? cansendSequence.getText().toString()
                                    : "")
                            .putString("cannelloni_rhost", rhost.getText() != null
                                    ? rhost.getText().toString()
                                    : "")
                            .putString("cannelloni_rport", rport.getText() != null
                                    ? rport.getText().toString()
                                    : "")
                            .putString("cannelloni_lport", lport.getText() != null
                                    ? lport.getText().toString()
                                    : "")
                            .putString("input_file", inputFile.getText() != null
                                    ? inputFile.getText().toString()
                                    : "")
                            .putString("output_file", outputFile.getText() != null
                                    ? outputFile.getText().toString()
                                    : "")
                            .putBoolean("interactive_enabled", switchInteractive.isChecked())
                            .putBoolean("verbose_enabled", switchVerbose.isChecked())
                            .putBoolean("disable_loopback", !switchLoopback.isChecked())
                            .apply();
                    showToast("Settings saved!");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showEditCommandDialog(String title, String[] cmdHolder, String prefKey, String defaultCmd) {
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext());
        builder.setTitle(title);

        final EditText input = new EditText(requireContext());
        String textToShow = cmdHolder[0].isEmpty() ? defaultCmd : cmdHolder[0];
        input.setText(textToShow);
        builder.setView(input);

        builder.setPositiveButton("Save", (dialog, which) -> {
            String newCmd = input.getText().toString();
            cmdHolder[0] = newCmd;

            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(prefKey, newCmd);
            editor.apply();

            showToast("Command updated!");
        });

        builder.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
        });
        dialog.show();
    }
}
