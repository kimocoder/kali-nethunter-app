package com.offsec.nethunter;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.StringRes;
import androidx.lifecycle.ViewModelProvider;
import androidx.preference.PreferenceManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.databinding.CarsenalToolsBinding;
import com.offsec.nethunter.databinding.CarsenalToolsDialogBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalToolsFragment extends CarsenalShared {

    private static final String IFACE_HINT = "Interfaces";   // SpinnerUtils sentinel row
    // Legacy @string/SequenceValue: CanSend works out of the box before settings are saved
    private static final String DEFAULT_CANSEND_SEQUENCE = "01a#11223344AABBCCDD";
    private static final String IP_PATTERN =
            "^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)$";

    /** One tool row: the command from current settings, and its field check. */
    private interface ToolCommand {
        String build();

        /** Reports the inline error itself when fields are missing. */
        boolean ready();
    }

    private final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    private CarsenalToolsBinding binding;
    private CarsenalToolsViewModel model;
    private SharedPreferences prefs;
    private String selectedCaniface = IFACE_HINT;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalToolsBinding.inflate(inflater, container, false);
        model = new ViewModelProvider(this).get(CarsenalToolsViewModel.class);
        prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());

        // Real state: probed interface + last action; console holds the notes
        model.state().observe(getViewLifecycleOwner(), this::renderState);
        binding.console.attachTo(model.console());
        binding.consoleEmpty.setDetail(getString(R.string.nh_canmain_console_empty_detail));
        model.console().live().observe(getViewLifecycleOwner(), this::renderConsoleState);

        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                binding.deviceInterface,
                binding.refreshUSB,
                sharedpreferences,
                "selected_usb",
                false,
                iface -> {
                    selectedCaniface = iface == null ? IFACE_HINT : iface;
                    model.noteInterface(selectedCaniface);
                    if (binding != null) clearInlineError();
                });

        wireToolRow(binding.startCangen, binding.cmdCangen, "canGen_cmd", R.string.CanGen, new ToolCommand() {
            @Override public String build() {
                return "cangen " + selectedCaniface + verboseFlag() + loopbackFlag();
            }

            @Override public boolean ready() {
                return requireIface();
            }
        });
        wireToolRow(binding.startCansniffer, binding.cmdCansniffer, "canSniffer_cmd", R.string.CanSniffer, new ToolCommand() {
            @Override public String build() {
                return "cansniffer " + selectedCaniface;
            }

            @Override public boolean ready() {
                return requireIface();
            }
        });
        wireToolRow(binding.startCandump, binding.cmdCandump, "canDump_cmd", R.string.CanDump, new ToolCommand() {
            @Override public String build() {
                return "candump " + selectedCaniface + " -f " + outputFile();
            }

            @Override public boolean ready() {
                return requireIface() && requireOutputFile();
            }
        });
        wireToolRow(binding.startCansend, binding.cmdCansend, "canSend_cmd", R.string.CanSend, new ToolCommand() {
            @Override public String build() {
                return "cansend " + selectedCaniface + " " + sequence();
            }

            @Override public boolean ready() {
                return requireIface() && requireSequence();
            }
        });
        wireToolRow(binding.startCanplayer, binding.cmdCanplayer, "canPlayer_cmd", R.string.CanPlayer, new ToolCommand() {
            @Override public String build() {
                return "canplayer -I " + inputFile() + interactiveFlag() + verboseFlag() + loopbackFlag();
            }

            @Override public boolean ready() {
                return requireInputFile();
            }
        });
        wireToolRow(binding.startSequencefinder, binding.cmdSequencefinder, "sequenceFinder_cmd", R.string.SequenceFinder, new ToolCommand() {
            @Override public String build() {
                return "/opt/car_hacking/sequence_finder.sh " + inputFile();
            }

            @Override public boolean ready() {
                return requireInputFile();
            }
        });
        wireToolRow(binding.startAsc2log, binding.cmdAsc2log, "asc2log_cmd", R.string.Asc2Log, new ToolCommand() {
            @Override public String build() {
                return "asc2log -I " + inputFile() + " -O " + outputFile();
            }

            @Override public boolean ready() {
                return requireInputFile() && requireOutputFile();
            }
        });
        wireToolRow(binding.startLog2asc, binding.cmdLog2asc, "log2asc_cmd", R.string.Log2Asc, new ToolCommand() {
            @Override public String build() {
                return "log2asc -I " + inputFile() + " -O " + outputFile() + " " + selectedCaniface;
            }

            @Override public boolean ready() {
                return requireIface() && requireInputFile() && requireOutputFile();
            }
        });
        wireToolRow(binding.startCannelloni, binding.cmdCannelloni, "cannelloni_cmd", R.string.Cannelloni, new ToolCommand() {
            @Override public String build() {
                return "sudo cannelloni -I " + selectedCaniface
                        + " -R " + rhost() + " -r " + rport() + " -l " + lport();
            }

            @Override public boolean ready() {
                return requireIface() && requireCannelloniEndpoint();
            }
        });
        wireToolRow(binding.startFreediag, binding.cmdFreediag, "freediag_cmd", R.string.Freediag, new ToolCommand() {
            @Override public String build() {
                return "cd /opt/car_hacking/freediag/build/scantool && freediag";
            }

            @Override public boolean ready() {
                return true;
            }
        });
        wireToolRow(binding.startDiagtest, binding.cmdDiagtest, "diagTest_cmd", R.string.DiagTest, new ToolCommand() {
            @Override public String build() {
                return "cd /opt/car_hacking/freediag/build/scantool && diag_test";
            }

            @Override public boolean ready() {
                return true;
            }
        });

        binding.startCustomcmd.setOnClickListener(v -> runCustomCommand());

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

    private void renderState(CarsenalToolsViewModel.State state) {
        binding.statusIface.setStatus(state.ifaceStatus, state.ifaceWord);
        binding.statusCmd.setStatus(state.cmdStatus, state.cmdWord);
    }

    private void renderConsoleState(List<String> lines) {
        binding.consoleEmpty.setVisibility(
                lines == null || lines.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ---- tool rows ----------------------------------------------------------

    /** Tap runs the saved command (or the settings-built default) in the terminal; hold edits. */
    private void wireToolRow(View row, TextView subtitle, String prefKey,
                             @StringRes int nameRes, ToolCommand tool) {
        String[] cmd = {prefs.getString(prefKey, "")};
        String name = getString(nameRes);
        renderCommand(subtitle, cmd[0]);

        row.setOnClickListener(v -> {
            clearInlineError();
            if (!cmd[0].trim().isEmpty()) {
                launch(name, cmd[0]);
            } else if (tool.ready()) {
                launch(name, tool.build());
            }
        });
        row.setOnLongClickListener(v -> {
            editCommand(name, prefKey, cmd, subtitle, tool.build());
            return true;
        });
    }

    private void launch(String name, String command) {
        run_cmd(command);
        model.noteLaunched(name);
    }

    private void renderCommand(TextView subtitle, String command) {
        subtitle.setText(command.trim().isEmpty()
                ? getString(R.string.nh_canmain_cmd_auto) : command);
    }

    /** Edit dialog on the shared Tech field layout; saves to prefs and the row subtitle. */
    private void editCommand(String name, String prefKey, String[] cmd,
                             TextView subtitle, String defaultCmd) {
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

    private void runCustomCommand() {
        String command = textOf(binding.customcmd).trim();
        if (command.isEmpty()) {
            binding.customcmdLayout.setError(getString(R.string.nh_canmain_err_custom));
            model.noteError(getString(R.string.nh_canmain_err_custom));
            return;
        }
        binding.customcmdLayout.setError(null);
        clearInlineError();
        run_cmd(command);
        model.noteLaunched(getString(R.string.nh_canmain_word_custom));
    }

    // ---- inline validation (was toasts) --------------------------------------

    private void failValidation(int messageRes) {
        String message = getString(messageRes);
        binding.inlineError.setText(message);
        binding.inlineError.setVisibility(View.VISIBLE);
        model.noteError(message);
    }

    private void clearInlineError() {
        binding.inlineError.setVisibility(View.GONE);
    }

    private boolean requireIface() {
        if (selectedCaniface.trim().isEmpty()
                || IFACE_HINT.equals(selectedCaniface) || "None".equals(selectedCaniface)) {
            failValidation(R.string.nh_canmain_err_iface);
            return false;
        }
        return true;
    }

    private boolean requireInputFile() {
        if (inputFile().trim().isEmpty()) {
            failValidation(R.string.nh_canmain_err_input);
            return false;
        }
        return true;
    }

    private boolean requireOutputFile() {
        if (outputFile().trim().isEmpty()) {
            failValidation(R.string.nh_canmain_err_output);
            return false;
        }
        return true;
    }

    private boolean requireSequence() {
        if (sequence().trim().isEmpty()) {
            failValidation(R.string.nh_canmain_err_sequence);
            return false;
        }
        return true;
    }

    private boolean requireCannelloniEndpoint() {
        String rhost = rhost().trim();
        if (!rhost.matches(IP_PATTERN)) {
            failValidation(R.string.nh_canmain_err_rhost);
            return false;
        }
        try {
            int rport = Integer.parseInt(rport().trim());
            int lport = Integer.parseInt(lport().trim());
            if (rport < 1 || rport > 65535 || lport < 1 || lport > 65535) {
                failValidation(R.string.nh_canmain_err_ports);
                return false;
            }
        } catch (NumberFormatException e) {
            failValidation(R.string.nh_canmain_err_ports);
            return false;
        }
        return true;
    }

    // ---- settings values (the dialog shows the same effective values) --------

    private String inputFile() {
        return prefs.getString("input_file", getString(R.string.CanLogPath));
    }

    private String outputFile() {
        return prefs.getString("output_file", getString(R.string.CanLogPath));
    }

    private String sequence() {
        return prefs.getString("cansend_sequence", DEFAULT_CANSEND_SEQUENCE);
    }

    private String rhost() {
        return prefs.getString("cannelloni_rhost", getString(R.string.RHOSTValue));
    }

    private String rport() {
        return prefs.getString("cannelloni_rport", getString(R.string.PORTValue));
    }

    private String lport() {
        return prefs.getString("cannelloni_lport", getString(R.string.PORTValue));
    }

    private String interactiveFlag() {
        return prefs.getBoolean("interactive_enabled", false) ? " -i" : "";
    }

    private String verboseFlag() {
        return prefs.getBoolean("verbose_enabled", false) ? " -v" : "";
    }

    private String loopbackFlag() {
        return prefs.getBoolean("disable_loopback", false) ? " -x" : "";
    }

    // ---- settings dialog (menu: Tools settings) -------------------------------

    public void showToolsConfig() {
        CarsenalToolsDialogBinding dialogBinding =
                CarsenalToolsDialogBinding.inflate(LayoutInflater.from(requireContext()));
        dialogBinding.cansendSequence.setText(sequence());
        dialogBinding.cannelloniRhost.setText(rhost());
        dialogBinding.cannelloniRport.setText(rport());
        dialogBinding.cannelloniLport.setText(lport());
        dialogBinding.inputfilepath.setText(inputFile());
        dialogBinding.outputfilepath.setText(outputFile());
        dialogBinding.btnToggleInteractive.setCheckedQuietly(prefs.getBoolean("interactive_enabled", false));
        dialogBinding.btnToggleVerbose.setCheckedQuietly(prefs.getBoolean("verbose_enabled", false));
        dialogBinding.btnToggleLoopback.setCheckedQuietly(!prefs.getBoolean("disable_loopback", false));

        dialogBinding.inputfilebrowse.setOnClickListener(v ->
                new RootFileBrowserDialog(v.getContext(), dialogBinding.inputfilepath::setText).show());
        dialogBinding.outputfilebrowse.setOnClickListener(v ->
                new RootFileBrowserDialog(v.getContext(), dialogBinding.outputfilepath::setText).show());

        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_canmain_tools_settings_title)
                .setView(dialogBinding.getRoot())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    prefs.edit()
                            .putString("cansend_sequence", textOf(dialogBinding.cansendSequence))
                            .putString("cannelloni_rhost", textOf(dialogBinding.cannelloniRhost))
                            .putString("cannelloni_rport", textOf(dialogBinding.cannelloniRport))
                            .putString("cannelloni_lport", textOf(dialogBinding.cannelloniLport))
                            .putString("input_file", textOf(dialogBinding.inputfilepath))
                            .putString("output_file", textOf(dialogBinding.outputfilepath))
                            .putBoolean("interactive_enabled", dialogBinding.btnToggleInteractive.isChecked())
                            .putBoolean("verbose_enabled", dialogBinding.btnToggleVerbose.isChecked())
                            .putBoolean("disable_loopback", !dialogBinding.btnToggleLoopback.isChecked())
                            .apply();
                    model.noteSettingsSaved();
                })
                .show();
    }

    private static String textOf(TextInputEditText edit) {
        CharSequence text = edit.getText();
        return text == null ? "" : text.toString();
    }
}
