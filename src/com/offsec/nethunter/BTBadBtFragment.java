package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.components.TechToggleRow;
import com.offsec.nethunter.databinding.BtBadbtBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;

// Bad Bluetooth tab: the btk_server keyboard server plus string injection.
// Server state comes from a ServiceProbe monitor (ps-grep on btk_server), the
// start/stop toggle runs RootCommands with a busy state, and the attack bar is
// gated on the probe instead of button text. Send strings and the interactive
// client keep their NetHunter terminal routing.
public class BTBadBtFragment extends BTShared {

    private static final String PREFS_NAME = "com.offsec.nethunter";
    private static final String SERVER_SCRIPT = "/root/badbt/btk_server.py";
    private static final String SERVER_LOG = "/root/badbt/btk_server.log";
    private static final String SEND_STRING_SCRIPT = "/root/badbt/send_string.py";
    private static final String CLIENT_SCRIPT = "/root/badbt/kb_client.py";

    // Command-side values keyed by spinner position, so display labels stay
    // free to change (watch variants, translations) without breaking the shell.
    private static final String[] CLASS_CODES =
            {"0x000540", "0x000408", "0x240414", "0x002580", "0x040680", "0x02010c", "0x000204", ""};
    private static final String[] PREFIX_CMDS =
            {"mobile", "mobilewww", "windows", "mac", "linux", "-"};
    private static final String[] UAC_CMDS = {"win7", "win8", "win10", "win11"};

    // Screen-scoped singletons: the console and the current start/stop run
    // outlive view recreation; the probe monitor is shared by ServiceProbe.
    private static final CommandConsoleBuffer CONSOLE = new CommandConsoleBuffer();
    private static LiveData<CommandState> serverRun;
    private static volatile boolean runReported;       // one-shot: failure line + agent launch
    private static volatile boolean lastRunWasStart;   // runbar wording during a run

    private BtBadbtBinding binding;
    private final ServiceProbe.Monitor serverMonitor = ServiceProbe.monitor("btk_server");
    private boolean serverOn;
    private boolean commandInFlight;
    private int attackMode;                 // 0 send strings, 1 interactive
    private String prefixCmd = PREFIX_CMDS[0];
    private String uacCmd = "-";
    private String pendingCustomClass;      // restored class code that matches no preset

    // Register activity result launcher for picking text files
    private final ActivityResultLauncher<Intent> textPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) return;
                Uri uri = result.getData().getData();
                String filePath = uri == null ? null : uri.getPath();
                if (filePath == null || !isAdded() || binding == null) return;
                filePath = filePath.replace("/document/primary:", NhPaths.SD_PATH);
                RootCommand.init(requireContext());
                // Read the picked file off the main thread; root cat, like before
                RootCommand.run("cat " + OwnedProcess.quote(filePath))
                        .observe(getViewLifecycleOwner(), state -> {
                            BtBadbtBinding b = binding;
                            if (b == null || state.isRunning() || state.result() == null) return;
                            if (state instanceof CommandState.Succeeded) {
                                b.badbtString.setText(stripTrailingNewline(state.result().stdout));
                            } else {
                                CONSOLE.append(state.result().describeFailure());
                            }
                        });
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = BtBadbtBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());
        SharedPreferences prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        binding.badbtConsoleEmpty.setDetail(getString(R.string.nh_btcw_console_empty_detail));
        binding.badbtConsole.attachTo(CONSOLE);
        CONSOLE.live().observe(getViewLifecycleOwner(), lines -> {
            boolean empty = lines == null || lines.isEmpty();
            binding.badbtConsole.setVisibility(empty ? View.GONE : View.VISIBLE);
            binding.badbtConsoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        });

        // Long description does not fit the round screen; hidden there as before.
        if (WatchUi.isWatch(requireContext())) binding.badbtDesc.setVisibility(View.GONE);

        bindSpinners();

        // Legacy saved identity (same pref keys as before the restyle). The
        // class code is matched to its spinner position so the preset callback
        // restores instead of clobbering it; custom codes ride the Custom slot.
        String saved = prefs.getString("badbt-name", "");
        if (!saved.isEmpty()) binding.badbtName.setText(saved);
        saved = prefs.getString("badbt-iface", "");
        if (!saved.isEmpty()) binding.badbtInterface.setText(saved);
        saved = prefs.getString("badbt-bdaddr", "");
        if (!saved.isEmpty()) binding.badbtAddress.setText(saved);
        saved = prefs.getString("badbt-class", "");
        if (!saved.isEmpty()) {
            int preset = -1;
            for (int i = 0; i < CLASS_CODES.length; i++) {
                if (CLASS_CODES[i].equals(saved)) {
                    preset = i;
                    break;
                }
            }
            if (preset >= 0) {
                binding.badbtClassSpinner.setSelection(preset, false);
                binding.badbtClass.setText(saved);
            } else {
                pendingCustomClass = saved;
                binding.badbtClassSpinner.setSelection(CLASS_CODES.length - 1, false);
            }
        }

        clearErrorOnEdit(binding.badbtInterface, binding.badbtInterfaceLayout);
        clearErrorOnEdit(binding.badbtName, binding.badbtNameLayout);
        clearErrorOnEdit(binding.badbtAddress, binding.badbtAddressLayout);

        binding.badbtRefresh.setOnClickListener(v -> serverMonitor.refresh());

        binding.badbtServerToggle.setOnCheckedChangeListener(this::onServerToggleChanged);
        serverMonitor.live().observe(getViewLifecycleOwner(), this::onServerState);

        // Re-attach to a start/stop run that survived a view recreation.
        LiveData<CommandState> run = serverRun;
        if (run != null) run.observe(getViewLifecycleOwner(), this::onServerRunState);

        binding.badbtLoadFile.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/*");
            textPickerLauncher.launch(Intent.createChooser(intent,
                    getString(R.string.nh_btcw_badbt_pick_file)));
        });

        binding.badbtRunbar.setOnRunListener(this::runAttack);
    }

    @Override
    public void onResume() {
        super.onResume();
        serverMonitor.refresh();   // debounced probe; never a main-thread root shell
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    ////
    // Server state: probe truth on the status row, toggle and attack gate
    ////

    private void onServerState(ServiceStatus status) {
        BtBadbtBinding b = binding;
        if (b == null) return;
        serverOn = status == ServiceStatus.ON;
        b.badbtServerStatus.setStatus(toTechStatus(status));
        b.badbtServerToggle.setCheckedQuietly(serverOn || status == ServiceStatus.RUNNING);
        b.badbtRunbar.setRunEnabled(serverOn);
        if (commandInFlight) return;   // the run observer owns the run bar while busy
        if (serverOn) {
            b.badbtRunbar.setStatus(TechStatus.ON, getString(R.string.nh_btcw_badbt_ready));
        } else if (status == ServiceStatus.RUNNING || status == ServiceStatus.UNKNOWN) {
            b.badbtRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_btcw_badbt_checking));
        } else {
            b.badbtRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_btcw_badbt_gated));
        }
    }

    private static TechStatus toTechStatus(ServiceStatus status) {
        switch (status) {
            case ON: return TechStatus.ON;
            case RUNNING: return TechStatus.RUNNING;
            case ERROR: return TechStatus.ERROR;
            case UNKNOWN: return TechStatus.UNKNOWN;
            case OFF:
            default: return TechStatus.OFF;
        }
    }

    private void onServerToggleChanged(TechToggleRow row, boolean checked) {
        if (commandInFlight) {
            row.setCheckedQuietly(serverOn);   // a start/stop is already running
            return;
        }
        if (checked) startServer(); else stopServer();
    }

    ////
    // Start / stop: RootCommands with preflight inside the chroot, then probe
    ////

    private void startServer() {
        String name = textOf(binding.badbtName);
        String iface = textOf(binding.badbtInterface);
        String bdaddr = textOf(binding.badbtAddress);
        String deviceClass = textOf(binding.badbtClass).trim();
        boolean valid = requireField(binding.badbtInterfaceLayout, iface, R.string.nh_btcw_err_iface);
        valid &= requireField(binding.badbtNameLayout, name, R.string.nh_btcw_badbt_err_name);
        valid &= requireField(binding.badbtAddressLayout, bdaddr, R.string.nh_btcw_badbt_err_bdaddr);
        if (!valid) {
            binding.badbtServerToggle.setCheckedQuietly(false);
            return;
        }
        SharedPreferences prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString("badbt-name", name).putString("badbt-iface", iface)
                .putString("badbt-bdaddr", bdaddr).putString("badbt-class", deviceClass).apply();

        runReported = false;
        lastRunWasStart = true;
        serverMonitor.override(ServiceStatus.RUNNING);   // transitional; the probe decides after
        serverRun = RootCommand.runChroot(CONSOLE,
                // the old click handler's three root probes, folded into the
                // command so they never block the UI thread
                "service dbus status | grep -q running || { echo " + echo(R.string.nh_btcw_badbt_dbus_down) + "; exit 1; }",
                "service bluetooth status | grep -q running || { echo " + echo(R.string.nh_btcw_badbt_bt_down) + "; exit 1; }",
                "hciconfig 2>/dev/null | grep -q hci || { echo " + echo(R.string.nh_btcw_badbt_no_hci) + "; exit 1; }",
                // setsid: the server outlives the command's process group
                "setsid python3 " + SERVER_SCRIPT + " -n " + OwnedProcess.quote(name)
                        + " -i " + OwnedProcess.quote(iface) + " -c " + OwnedProcess.quote(deviceClass)
                        + " -a " + OwnedProcess.quote(bdaddr) + " </dev/null >" + SERVER_LOG + " 2>&1 &",
                "sleep 2",
                // anchored so the wrapper's own script text can never match
                "pgrep -f '^python3 /root/badbt/btk_server' >/dev/null || { echo "
                        + echo(R.string.nh_btcw_badbt_server_died)
                        + "; tail -n 5 " + SERVER_LOG + " 2>/dev/null; exit 1; }",
                "echo " + echo(R.string.nh_btcw_badbt_server_up));
        serverRun.observe(getViewLifecycleOwner(), this::onServerRunState);
    }

    private void stopServer() {
        runReported = false;
        lastRunWasStart = false;
        serverMonitor.override(ServiceStatus.OFF);   // transitional; the probe decides after
        // exit 0: stop is best effort, the probe afterwards is the truth
        serverRun = RootCommand.run(CONSOLE,
                "pids=$(ps -ef | grep '[b]tk_server' | awk '{print $2}'); "
                        + "if [ -n \"$pids\" ]; then kill $pids && echo "
                        + echo(R.string.nh_btcw_badbt_server_stopped) + "; fi; "
                        + "pkill bluetoothctl 2>/dev/null; exit 0");
        serverRun.observe(getViewLifecycleOwner(), this::onServerRunState);
    }

    private void onServerRunState(CommandState state) {
        BtBadbtBinding b = binding;
        if (b == null) return;
        commandInFlight = state.isRunning();
        b.badbtRunbar.setBusy(commandInFlight);
        if (commandInFlight) {
            b.badbtRunbar.setStatus(TechStatus.RUNNING, getString(lastRunWasStart
                    ? R.string.nh_btcw_badbt_starting : R.string.nh_btcw_badbt_stopping));
            return;
        }
        serverMonitor.refresh();   // real state, never the exit code alone
        CommandResult result = state.result();
        if (state instanceof CommandState.Succeeded) {
            // The pairing agent is interactive: it stays in the terminal, like
            // before the restyle. One-shot so rotation cannot relaunch it, and
            // never on a successful stop.
            if (lastRunWasStart && !runReported) {
                runReported = true;
                run_cmd_inapp("echo -ne \"\\033]0;BadBT Agent\\007\" && clear;bluetoothctl --agent NoInputNoOutput");
            }
        } else if (result != null) {
            b.badbtRunbar.setStatus(TechStatus.ERROR, result.describeFailure());
            if (!runReported) {
                runReported = true;
                CONSOLE.append(result.describeFailure());
            }
        }
    }

    ////
    // Attack: gated on server state, terminal routing preserved
    ////

    private void runAttack() {
        BtBadbtBinding b = binding;
        if (b == null) return;
        if (!serverOn) {
            b.badbtRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_btcw_badbt_gated));
            return;
        }
        if (attackMode == 1) {
            confirmInteractive();
            return;
        }
        String payload = b.badbtString.getText().toString();
        run_cmd_inapp("echo -ne \"\\033]0;BadBT Send Strings\\007\" && clear;python3 " + SEND_STRING_SCRIPT
                + " " + OwnedProcess.quote(payload) + " " + prefixCmd + " " + uacCmd
                + ";sleep 2 && echo 'Exiting..' && exit");
    }

    private void confirmInteractive() {
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_btcw_badbt_dialog_title)
                .setMessage(R.string.nh_btcw_badbt_dialog_message)
                .setPositiveButton(R.string.nh_btcw_badbt_dialog_start, (dialog, which) ->
                        run_cmd_inapp("echo -ne \"\\033]0;BadBT Client\\007\" && clear;python3 " + CLIENT_SCRIPT))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    ////
    // Spinners: position-keyed logic, restyled adapters
    ////

    private void bindSpinners() {
        binding.badbtClassSpinner.setAdapter(adapter(R.array.nh_btcw_badbt_classes));
        binding.badbtClassSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pendingCustomClass != null && CLASS_CODES[pos].isEmpty()) {
                    String custom = pendingCustomClass;
                    pendingCustomClass = null;
                    binding.badbtClass.setText(custom);
                    return;
                }
                pendingCustomClass = null;
                binding.badbtClass.setText(CLASS_CODES[pos]);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        binding.badbtModeSpinner.setAdapter(adapter(R.array.nh_btcw_badbt_modes));
        binding.badbtModeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                attackMode = pos;
                binding.badbtSettingsLayout.setVisibility(pos == 0 ? View.VISIBLE : View.GONE);
                binding.badbtRunbar.setRunLabel(pos == 1
                        ? R.string.nh_btcw_badbt_start_client : R.string.nh_btcw_badbt_send);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        binding.badbtPrefixSpinner.setAdapter(adapter(R.array.nh_btcw_badbt_prefixes));
        binding.badbtPrefixSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefixCmd = PREFIX_CMDS[pos];
                boolean windows = pos == 2;
                binding.badbtUacLayout.setVisibility(windows ? View.VISIBLE : View.GONE);
                if (!windows) {
                    binding.badbtUac.setChecked(false);
                    uacCmd = "-";
                    binding.badbtUacSpinner.setVisibility(View.GONE);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        binding.badbtPresetSpinner.setAdapter(adapter(R.array.nh_btcw_badbt_presets));
        binding.badbtPresetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos == 1) binding.badbtString.setText(R.string.bt_badbt_string_rickroll);
                else if (pos == 2) binding.badbtString.setText(R.string.bt_badbt_string_fakeupdate);
                else binding.badbtString.setText("");
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        binding.badbtUacSpinner.setAdapter(adapter(R.array.nh_btcw_badbt_uac));
        binding.badbtUacSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                uacCmd = UAC_CMDS[Math.max(0, pos)];
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        binding.badbtUac.setOnCheckedChangeListener((buttonView, isChecked) -> {
            binding.badbtUacSpinner.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (isChecked) {
                binding.badbtUacSpinner.setSelection(0);
                uacCmd = UAC_CMDS[0];
            } else {
                uacCmd = "-";
            }
        });
    }

    private ArrayAdapter<CharSequence> adapter(int arrayRes) {
        ArrayAdapter<CharSequence> created = ArrayAdapter.createFromResource(
                requireContext(), arrayRes, R.layout.nh_btcw_spinner_item);
        created.setDropDownViewResource(R.layout.nh_btcw_spinner_dropdown_item);
        return created;
    }

    ////
    // Small helpers
    ////

    /** Localized text quoted for a shell echo line. */
    private String echo(int res) {
        return OwnedProcess.quote(getString(res));
    }

    private boolean requireField(TextInputLayout layout, String value, int errorRes) {
        if (value == null || value.isEmpty()) {
            layout.setError(getString(errorRes));
            return false;
        }
        return true;
    }

    private static void clearErrorOnEdit(EditText field, TextInputLayout layout) {
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                layout.setError(null);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    private static String textOf(EditText field) {
        return field.getText().toString().trim();
    }

    private static String stripTrailingNewline(String text) {
        return text != null && text.endsWith("\n")
                ? text.substring(0, text.length() - 1) : text;
    }
}
