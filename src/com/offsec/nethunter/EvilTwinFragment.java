package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Lifecycle;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.databinding.EviltwinBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

public class EvilTwinFragment extends Fragment {

    private static final String TAG = "EvilTwin";

    // The pid-file mechanism is real: module.py is launched fire-and-forget
    // (`& echo $! > pid`) and lives outside any runner's process group
    // (inner setsid), so liveness is polled from the file.
    private static final String PID_FILE = "/sdcard/evil_twin.pid";
    private static final String DEBUG_LOG = "/sdcard/evil_twin_debug.log";
    private static final String OUTPUT_LOG = "/sdcard/evil_twin.log";
    // Stdout markers the launch script uses instead of lying exit codes.
    private static final String PID_MARKER = "ET_PID";
    private static final String REFUSAL_MARKER = "ET_ALREADY_RUNNING";
    /** Liveness check for the pid file the attack writes; prints 1 while the pid lives. */
    private static final String PID_CHECK_COMMAND =
            "pid=$(cat " + PID_FILE + " 2>/dev/null); "
                    + "[ -n \"$pid\" ] && kill -0 \"$pid\" 2>/dev/null && echo 1 || echo 0";

    // Airodump capture window; also the countdown shown on the scan button.
    private static final int SCAN_SECONDS = 10;
    /** Scan CSV → "BSSID|channel|SSID" rows, straight from the legacy awk. */
    private static final String SCAN_CSV_COMMAND =
            "awk -F, 'BEGIN {is_ap=1} /Station MAC/ {is_ap=0} is_ap && /^[0-9A-Fa-f]{2}:/ "
                    + "{gsub(/^[ \\t]+|[ \\t]+$/, \"\", $14); ssid = ($14 == \"\") ? \"HIDDEN\" : $14; "
                    + "printf \"%s|%s|%s\\n\", $1, $4, ssid}' /sdcard/scan-01.csv";
    // Stdout markers the scan prep script prints instead of raw chatter, so the
    // console lines stay localized strings and not shell echo literals.
    private static final String SCAN_ALREADY_MONITOR = "ET_ALREADY_MONITOR";
    private static final String SCAN_SETTING_MONITOR = "ET_SETTING_MONITOR";
    private static final String SCAN_MONITOR_OK = "ET_MONITOR_OK";
    private static final String SCAN_MONITOR_FAIL = "ET_MONITOR_FAIL";

    private EviltwinBinding binding;
    private CommandConsoleBuffer consoleBuffer;
    private ServiceProbe.Monitor attackMonitor;

    private String selectedTargetBSSID;
    private String selectedTargetChannel;
    private String selectedTargetSSID;

    // Launch/stop command in flight: keep the run bar busy until the real
    // state arrives from the monitor, never from the button text.
    private volatile boolean commandInFlight;
    private volatile String launchedPid;
    private volatile boolean refusedLaunch;

    // Scan pipeline (prep → capture → parse) and the interface listing run on
    // RootCommand: the work survives rotation, the fields let a rebuilt view
    // re-observe the in-flight step and continue where the old one stopped.
    private static final int SCAN_NONE = 0, SCAN_PREP = 1, SCAN_CAPTURE = 2, SCAN_PARSE = 3;
    private LiveData<CommandState> scanRun;
    private LiveData<CommandState> interfacesRun;
    private String scanInterface;
    private int scanStep = SCAN_NONE;

    // One watch loop per fragment view generation: tails the attack log and
    // refreshes the liveness monitor; rotation replaces it, the pid file's
    // disappearance (stop or a new launch's cleanup) ends it.
    private int watchGeneration;

    private Activity activity;
    private SharedPreferences sharedpreferences;

    private Boolean inappterm;
    private static final String PREFS_NAME = "com.offsec.nethunter";

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activity = getActivity();
        sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", 0);
        RootCommand.init(requireContext());
        consoleBuffer = new CommandConsoleBuffer();
        attackMonitor = ServiceProbe.monitor(PID_CHECK_COMMAND);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = EviltwinBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.eviltwinConsole.attachTo(consoleBuffer);
        binding.eviltwinEmpty.setDetail(getString(R.string.nh_et_empty_detail));

        // Console empty state: the empty view shares space with the console.
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines ->
                binding.eviltwinEmpty.setVisibility(
                        lines == null || lines.isEmpty() ? View.VISIBLE : View.GONE));

        // Attack state is the pid's liveness, probed for real — never the button text.
        attackMonitor.live().observe(getViewLifecycleOwner(), this::renderAttackState);
        attackMonitor.refresh();
        // An attack started before this view (rotation, app restart) keeps its
        // pid file; resume tailing its log and watching the pid.
        if (new File(PID_FILE).exists()) startWatchThread();

        // Target spinner listener
        binding.eviltwinTarget.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                Object selected = parent == null ? null : parent.getSelectedItem();
                if (selected == null) return;
                String[] parts = selected.toString().split(" \\| ");
                if (parts.length < 2) return;
                String bssid = parts[0];
                String[] channelParts = parts[1].split(" \\[Ch ");
                if (channelParts.length < 2) return;
                String ssid = channelParts[0];
                String channel = channelParts[1].replace("]", "");
                selectedTargetBSSID = bssid;
                selectedTargetChannel = channel;
                selectedTargetSSID = ssid;
                if (binding != null) {
                    binding.eviltwinTargetSummary.setText(
                            getString(R.string.nh_et_target_summary_fmt, ssid, channel, bssid));
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        // Scan button click listener
        binding.eviltwinScan.setOnClickListener(v -> scanNetworks());

        // Run bar: branch on the monitor's real state, not the button label
        binding.eviltwinRunbar.setOnRunListener(() -> {
            if (binding == null || commandInFlight) return;
            if (attackMonitor.live().getValue() == ServiceStatus.ON) stopAttack();
            else startAttack();
        });
        binding.eviltwinRunbar.setSecondaryListener(consoleBuffer::clear);

        // Interface listing / scan steps in flight before this view (rotation):
        // RootCommand kept the work running; re-observe to pick the chain up.
        if (interfacesRun != null) observeInterfaces();
        else loadInterfaces();
        if (scanRun != null) {
            observeScan();
            // The fresh view inflates the button enabled; reflect the scan.
            binding.eviltwinScan.setEnabled(false);
            binding.eviltwinScan.setText(getString(R.string.nh_et_scanning_fmt, SCAN_SECONDS));
        }

        // Menu Provider
        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.eviltwin_menu, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                int id = menuItem.getItemId();
                if (id == R.id.action_setup) {
                    RunSetup();
                    return true;
                } else if (id == R.id.action_update) {
                    RunUpdate();
                    return true;
                } else if (id == R.id.action_documentation) {
                    RunDocumentation();
                    return true;
                } else if (id == R.id.action_description) {
                    showEvilTwinDescription();
                    return true;
                }
                return false;
            }

            @Override
            public void onMenuClosed(@NonNull Menu menu) {}
            @Override
            public void onPrepareMenu(@NonNull Menu menu) {}
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        // First run dialog

        if (!sharedpreferences.getBoolean("eviltwin_setup_done", false)) {
            SetupDialog();
        }
        if (sharedpreferences.getBoolean("eviltwin_first_run", true)) {
            showEvilTwinDescription();
            sharedpreferences.edit().putBoolean("eviltwin_first_run", false).apply();
        }
    }

    @Override
    public void onDestroyView() {
        watchGeneration++;    // the watch loop never outlives its view generation
        binding = null;
        super.onDestroyView();
    }

    private void loadInterfaces() {
        String command = "for dev in $(iw dev 2>/dev/null | grep Interface | awk '{print $2}' | grep '^wlan' | sort); do phy=$(iw dev $dev info 2>/dev/null | grep wiphy | awk '{print $2}'); if iw phy$phy info 2>/dev/null | grep -q 'Band 2:'; then echo \"$dev (Dual Band)\"; else echo \"$dev (2.4GHz Only)\"; fi; done";
        interfacesRun = RootCommand.run(command);
        observeInterfaces();
    }

    private void observeInterfaces() {
        final LiveData<CommandState> run = interfacesRun;
        if (run == null) return;
        run.observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (run != interfacesRun) return;    // stale view of an older listing
            if (state instanceof CommandState.Succeeded) {
                CommandResult result = state.result();
                String output = result == null ? "" : result.stdout;
                List<String> interfaces = new ArrayList<>();
                if (output != null) {
                    for (String line : output.split("\n")) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty()) interfaces.add(trimmed);
                    }
                }
                if (interfaces.isEmpty()) {
                    appendLog(getString(R.string.nh_et_msg_no_iface_adapter));
                    return;
                }
                ArrayAdapter<String> adapter = new ArrayAdapter<>(requireActivity(),
                        android.R.layout.simple_spinner_item, interfaces);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                if (binding != null) binding.eviltwinInterface.setAdapter(adapter);
            } else {
                CommandResult result = state.result();
                appendLog(getString(R.string.nh_et_msg_interfaces_failed_fmt,
                        result == null ? "" : result.describeFailure()));
            }
        });
    }

    private void scanNetworks() {
        if (scanStep != SCAN_NONE) return;    // a scan is already in flight
        Object selectedObj = binding.eviltwinInterface.getSelectedItem();
        if (selectedObj == null) {
            appendLog(getString(R.string.nh_et_msg_no_iface_adapter));
            return;
        }
        final String selectedInterface = selectedObj.toString().split(" ")[0];
        if (!ShellExecuter.isValidInterfaceName(selectedInterface)) {
            appendLog(getString(R.string.nh_et_msg_bad_interface));
            return;
        }
        binding.eviltwinScan.setEnabled(false);
        binding.eviltwinScan.setText(getString(R.string.nh_et_scanning_fmt, SCAN_SECONDS));
        appendLog(getString(R.string.nh_et_msg_scanning_fmt, selectedInterface));

        scanInterface = selectedInterface;
        scanStep = SCAN_PREP;
        // Host-side prep: clear old scans and put the interface in monitor mode
        // (NH_PATCH_ET_CONMODE: con_mode only for internal adapters). The
        // script's stdout is markers only; the listener maps them to strings.
        String script = "rm -f /sdcard/scan* 2>/dev/null\n"
                + "if iw dev " + selectedInterface + " info 2>/dev/null | grep -q 'type monitor'; then\n"
                + "  echo " + SCAN_ALREADY_MONITOR + "\n"
                + "else\n"
                + "  echo " + SCAN_SETTING_MONITOR + "\n"
                + "  dev=$(readlink -f /sys/class/net/" + selectedInterface + "/device 2>/dev/null)\n"
                + "  con=''\n"
                + "  case \"$dev\" in\n"
                + "    ''|*'/usb'*) ;;\n"
                + "    *) con=$(find /sys/module -name con_mode 2>/dev/null | head -n 1) ;;\n"
                + "  esac\n"
                + "  if [ -n \"$con\" ]; then\n"
                + "    ip link set " + selectedInterface + " down\n"
                + "    echo 4 > \"$con\"\n"
                + "    ip link set " + selectedInterface + " up\n"
                + "  else\n"
                + "    ip link set " + selectedInterface + " down\n"
                + "    iw dev " + selectedInterface + " set type monitor\n"
                + "    ip link set " + selectedInterface + " up\n"
                + "  fi\n"
                + "  if iw dev " + selectedInterface + " info 2>/dev/null | grep -q 'type monitor'; then\n"
                + "    echo " + SCAN_MONITOR_OK + "\n"
                + "  else\n"
                + "    echo " + SCAN_MONITOR_FAIL + "\n"
                + "  fi\n"
                + "fi";
        scanRun = RootCommand.run(scanProgressLines(selectedInterface), script);
        observeScan();
    }

    /** Marker → localized console line; strings resolved on the main thread. */
    private OwnedProcess.LineListener scanProgressLines(String selectedInterface) {
        final String already = getString(R.string.nh_et_msg_already_monitor_fmt, selectedInterface);
        final String setting = getString(R.string.nh_et_msg_setting_monitor_fmt, selectedInterface);
        final String on = getString(R.string.nh_et_msg_monitor_on_fmt, selectedInterface);
        final String fail = getString(R.string.nh_et_msg_monitor_fail_fmt, selectedInterface);
        return new OwnedProcess.LineListener() {
            @Override
            public void line(String text) {
                String marker = text.trim();
                if (marker.equals(SCAN_ALREADY_MONITOR)) appendLog(already);
                else if (marker.equals(SCAN_SETTING_MONITOR)) appendLog(setting);
                else if (marker.equals(SCAN_MONITOR_OK)) appendLog(on);
                else if (marker.equals(SCAN_MONITOR_FAIL)) appendLog(fail);
            }

            @Override
            public void error(String text) {
                appendLog(text);
            }
        };
    }

    private void startScanCapture() {
        scanStep = SCAN_CAPTURE;
        // airodump-ng never exits by itself; the timeout kill (exit 124) is the expected
        // completion, like the BT scan. Treat it as success so the parse step runs.
        scanRun = RootCommand.runChroot("timeout --signal=TERM --kill-after=2 " + SCAN_SECONDS
                + " airodump-ng --band abg --output-format csv -w /sdcard/scan "
                + ShellExecuter.shellEscape(scanInterface) + " > /dev/null 2>&1;"
                + " err=$?; [ \"$err\" -eq 0 ] || [ \"$err\" -eq 124 ]");
        observeScan();
    }

    private void startScanParse() {
        scanStep = SCAN_PARSE;
        scanRun = RootCommand.run(SCAN_CSV_COMMAND);
        observeScan();
    }

    /** One observer per step; each terminal state advances or ends the scan. */
    private void observeScan() {
        final LiveData<CommandState> run = scanRun;
        if (run == null) return;
        run.observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (run != scanRun) return;    // a newer scan superseded this step
            if (state instanceof CommandState.Succeeded) advanceScan(state);
            else failScan(state);
        });
    }

    private void advanceScan(CommandState state) {
        if (scanStep == SCAN_PREP) {
            startScanCapture();
        } else if (scanStep == SCAN_CAPTURE) {
            startScanParse();
        } else if (scanStep == SCAN_PARSE) {
            appendLog(getString(R.string.nh_et_msg_scan_done));
            CommandResult result = state.result();
            List<String> networks = parseNetworks(result == null ? null : result.stdout);
            if (networks.isEmpty()) appendLog(getString(R.string.nh_et_msg_scan_empty));
            ArrayAdapter<String> adapter = new ArrayAdapter<>(requireActivity(),
                    android.R.layout.simple_spinner_item, networks);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            if (binding != null) binding.eviltwinTarget.setAdapter(adapter);
            endScan();
        }
    }

    private void failScan(CommandState state) {
        CommandResult result = state.result();
        if (result != null) appendLog(result.describeFailure());
        endScan();
    }

    private void endScan() {
        scanStep = SCAN_NONE;
        scanInterface = null;
        scanRun = null;
        if (binding != null) {
            binding.eviltwinScan.setEnabled(true);
            binding.eviltwinScan.setText(R.string.nh_et_scan);
        }
    }

    /** CSV rows "BSSID|channel|SSID" → spinner entries "BSSID | SSID [Ch N]". */
    private static List<String> parseNetworks(String csvData) {
        List<String> networks = new ArrayList<>();
        if (csvData == null) return networks;
        for (String line : csvData.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String[] parts = trimmed.split("\\|");
            if (parts.length >= 3) {
                networks.add(parts[0] + " | " + parts[2] + " [Ch " + parts[1] + "]");
            }
        }
        return networks;
    }

    private String getApSource() {
        return binding.eviltwinApSource.getCheckedRadioButtonId() == R.id.eviltwin_ap_virtual
                ? "virtual" : "existing";
    }

    private String getInternetSource() {
        int checkedId = binding.eviltwinInternetSource.getCheckedRadioButtonId();
        if (checkedId == R.id.eviltwin_internet_wifi) return "wlan0";
        return "auto";
    }

    private void startAttack() {
        if (binding == null) return;

        // NULL CHECK - Get selected interface safely
        Object selectedObj = binding.eviltwinInterface.getSelectedItem();
        if (selectedObj == null) {
            appendLog(getString(R.string.nh_et_msg_need_interface));
            return;
        }
        String selectedInterface = selectedObj.toString();
        // Parse interface name (remove band info)
        if (selectedInterface.contains(" ")) {
            selectedInterface = selectedInterface.split(" ")[0];
        }
        if (selectedInterface.isEmpty()) {
            appendLog(getString(R.string.nh_et_msg_bad_interface));
            return;
        }
        if (selectedTargetBSSID == null) {
            appendLog(getString(R.string.nh_et_msg_need_target));
            return;
        }
        String apName = binding.eviltwinApName.getText().toString().trim();
        if (apName.isEmpty()) {
            appendLog(getString(R.string.nh_et_msg_need_ap_name));
            return;
        }

        String apSource = getApSource();
        String internetSource = getInternetSource();

        appendLog(getString(R.string.nh_et_msg_starting_fmt, selectedTargetSSID));

        commandInFlight = true;
        launchedPid = null;
        refusedLaunch = false;
        binding.eviltwinRunbar.setRunEnabled(false);
        binding.eviltwinRunbar.setBusy(true);
        binding.eviltwinRunbar.setStatusText(R.string.nh_et_launching);

        // One chroot shell: refuse a double start while the pid lives, clear
        // the old pid + debug log, then fire the attack in the background and
        // record its pid. `cd` failing is an honest failure, unlike the old
        // always-zero `& echo $!` exit.
        String preCheck = "if [ -f " + PID_FILE + " ] && kill -0 $(cat " + PID_FILE + ") 2>/dev/null; "
                + "then echo " + REFUSAL_MARKER + "; exit 1; fi; "
                + "rm -f " + PID_FILE + " " + DEBUG_LOG;
        String launch = "setsid python3 module.py"
                + " --interface " + selectedInterface
                + " --bssid " + selectedTargetBSSID
                + " --channel " + selectedTargetChannel
                + " --ssid " + OwnedProcess.quote(selectedTargetSSID)
                + " --ap-source " + apSource
                + " --ap-name " + OwnedProcess.quote(apName)
                + " --internet " + internetSource
                + " > " + OUTPUT_LOG + " 2>&1 & echo $! > " + PID_FILE
                + "; echo " + PID_MARKER + " $!";

        RootCommand.runChroot(launchLines, preCheck, "cd /eviltwin || exit 1", launch)
                .observe(getViewLifecycleOwner(), this::onLaunchState);
    }

    /** Streams launch output to the console, stashing the pid/refusal markers. */
    private final OwnedProcess.LineListener launchLines = new OwnedProcess.LineListener() {
        @Override
        public void line(String text) {
            String trimmed = text.trim();
            if (trimmed.startsWith(PID_MARKER + " ")) {
                launchedPid = trimmed.substring(PID_MARKER.length() + 1).trim();
                return;
            }
            if (trimmed.startsWith(REFUSAL_MARKER)) {
                refusedLaunch = true;
                return;
            }
            consoleBuffer.append(text);
        }

        @Override
        public void error(String text) {
            consoleBuffer.append(text);
        }
    };

    private void onLaunchState(CommandState state) {
        if (state.isRunning()) return;
        commandInFlight = false;
        // Console messages and the watch thread first — they carry no view and
        // must happen even if the view was rebuilt mid-launch.
        if (state instanceof CommandState.Succeeded) {
            appendLog(launchedPid != null
                    ? getString(R.string.nh_et_msg_started_fmt, launchedPid)
                    : getString(R.string.nh_et_msg_started));
            startWatchThread();
        } else {
            CommandResult result = state.result();
            if (result != null) appendLog(result.describeFailure());
            if (refusedLaunch) appendLog(getString(R.string.nh_et_msg_already_running));
            renderAttackState(ServiceStatus.ERROR);
        }
        attackMonitor.refresh();
        if (binding == null) return;    // rotated away; the pid file carries the state
        binding.eviltwinRunbar.setBusy(false);
        binding.eviltwinRunbar.setRunEnabled(true);
    }

    private void stopAttack() {
        if (binding == null) return;
        final boolean wasRunning = new File(PID_FILE).exists();
        appendLog(getString(R.string.nh_et_msg_stopping));

        commandInFlight = true;
        binding.eviltwinRunbar.setRunEnabled(false);
        binding.eviltwinRunbar.setBusy(true);
        binding.eviltwinRunbar.setStatusText(R.string.nh_et_stopping);

        // NH_PATCH_ET_STOP: revert monitor mode when attack stops
        RootCommand.runChroot(consoleBuffer,
                        "kill -TERM $(cat " + PID_FILE + " 2>/dev/null) 2>/dev/null; "
                                + "pkill -f \"python3 module.py\" 2>/dev/null; "
                                + "rm -f " + PID_FILE)
                .observe(getViewLifecycleOwner(), state -> onStopState(state, wasRunning));
    }

    private void onStopState(CommandState state, boolean wasRunning) {
        if (state.isRunning()) return;
        commandInFlight = false;
        if (state instanceof CommandState.Succeeded) {
            appendLog(getString(R.string.nh_et_msg_stopped));
        } else {
            CommandResult result = state.result();
            if (result != null) appendLog(result.describeFailure());
        }
        // The revert must run even if the view was rebuilt mid-stop.
        if (wasRunning) _revertMonitorMode();
        attackMonitor.refresh();
        if (binding == null) return;    // rotated away; the probe carries the state
        binding.eviltwinRunbar.setBusy(false);
        binding.eviltwinRunbar.setRunEnabled(true);
    }

    /** Status card + run bar from the monitor's real reading. */
    private void renderAttackState(ServiceStatus status) {
        if (binding == null || commandInFlight) return;
        binding.eviltwinRunbar.setBusy(false);
        binding.eviltwinRunbar.setRunEnabled(true);
        if (status == ServiceStatus.ON) {
            binding.eviltwinRunbar.setRunLabel(R.string.nh_et_stop);
            binding.eviltwinRunbar.setStatus(TechStatus.RUNNING);
            binding.eviltwinStatusAttack.setStatus(TechStatus.RUNNING);
        } else if (status == ServiceStatus.ERROR) {
            binding.eviltwinRunbar.setRunLabel(R.string.nh_et_start);
            binding.eviltwinRunbar.setStatus(TechStatus.ERROR);
            binding.eviltwinStatusAttack.setStatus(TechStatus.ERROR);
        } else if (status == ServiceStatus.UNKNOWN) {
            binding.eviltwinRunbar.setRunLabel(R.string.nh_et_start);
            binding.eviltwinRunbar.setStatus(TechStatus.UNKNOWN);
            binding.eviltwinStatusAttack.setStatus(TechStatus.UNKNOWN);
        } else {
            binding.eviltwinRunbar.setRunLabel(R.string.nh_et_start);
            binding.eviltwinRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_et_stopped));
            binding.eviltwinStatusAttack.setStatus(TechStatus.OFF, getString(R.string.nh_et_stopped));
        }
    }

    /**
     * Tails the attack's debug log and refreshes the pid liveness monitor
     * every loop; ends when the pid file disappears or the view generation
     * is replaced. Touches no views — the buffer and monitor are view-free.
     */
    private void startWatchThread() {
        watchGeneration++;
        final int generation = watchGeneration;
        Thread watcher = new Thread(() -> {
            long lastPosition = 0;
            while (watchGeneration == generation && new File(PID_FILE).exists()) {
                attackMonitor.refresh();
                lastPosition = tailLog(lastPosition);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "eviltwin-watch");
        watcher.setDaemon(true);
        watcher.start();
    }

    private long tailLog(long lastPosition) {
        try {
            File logFile = new File(DEBUG_LOG);
            if (!logFile.exists()) return lastPosition;
            long fileSize = logFile.length();
            if (fileSize < lastPosition) lastPosition = 0;    // log rotated: new attack
            if (fileSize <= lastPosition) return lastPosition;
            RandomAccessFile raf = new RandomAccessFile(logFile, "r");
            raf.seek(lastPosition);
            String line;
            while ((line = raf.readLine()) != null) {
                if (line.contains("[DEBUG]")) continue;
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) consoleBuffer.append(trimmed);
            }
            lastPosition = raf.getFilePointer();
            raf.close();
        } catch (Exception e) {
            Log.e(TAG, "log tail: " + e.getMessage());
        }
        return lastPosition;
    }

    /** Any thread; the buffer batches onto the main thread itself. */
    private void appendLog(String message) {
        consoleBuffer.append(message);
    }

    private void SetupDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.eviltwin_setup_title);
        builder.setMessage(R.string.eviltwin_setup_message);
        builder.setPositiveButton(R.string.eviltwin_setup_button, (dialog, which) -> {
            RunSetup();
            sharedpreferences.edit().putBoolean("eviltwin_setup_done", true).apply();
        });
        builder.setNegativeButton(R.string.eviltwin_dismiss_button, (dialog, which) -> {
            dialog.dismiss();
            sharedpreferences.edit().putBoolean("eviltwin_setup_done", true).apply();
        });
        builder.show();
    }

    private void RunSetup() {
        String command = "echo -ne \"\\033]0;Evil Twin Setup\\007\" && clear;apt update --fix-missing && apt install -y aircrack-ng hostapd dnsmasq php python3 python3-pip ethtool dnschef iw tshark xtables-addons-common python3-flask python3-requests && if [ ! -d /eviltwin ]; then git clone https://github.com/dr1408/eviltwin /eviltwin; else cd /eviltwin && git pull; fi";
        check_which_cmd(command);
        sharedpreferences.edit().putBoolean("eviltwin_setup_done", true).apply();
    }

    private void RunUpdate() {
        String command = "echo -ne \"\\033]0;Evil Twin Update\\007\" && clear;cd /eviltwin && git pull && apt update --fix-missing && apt install -y aircrack-ng hostapd dnsmasq php python3 python3-pip ethtool dnschef iw tshark xtables-addons-common python3-flask python3-requests";
        check_which_cmd(command);
    }

    private void RunDocumentation() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.kali.org/docs/nethunter/nethunter-eviltwin/"));
        startActivity(intent);
    }

    private void showEvilTwinDescription() {
        MaterialAlertDialogBuilder builder2 = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder2.setTitle(R.string.drawertitleeviltwin);
        builder2.setMessage(getString(R.string.eviltwin_description)
                + "\n\n" + getString(R.string.nh_et_credit));
        builder2.setPositiveButton(android.R.string.ok, null);
        builder2.show();
    }

    public void check_which_cmd(String cmd) {
        SharedPreferences sp = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        inappterm = sp.getBoolean("inapp_terminal_enabled", false);
        if (inappterm) run_cmd_inapp(cmd);
        else run_cmd(cmd);
    }
    private void run_cmd(String command) {
        Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", command);
        activity.startActivity(intent);
    }

    private void run_cmd_inapp(String command) {
        try {
            if (getActivity() instanceof AppCompatActivity) {
                AppCompatActivity appCompatActivity = (AppCompatActivity) getActivity();
                TerminalFragment terminalFragment = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, command);
                appCompatActivity.getSupportFragmentManager().beginTransaction()
                        .replace(R.id.container, terminalFragment)
                        .addToBackStack(null)
                        .commitAllowingStateLoss();
                return;
            }
        } catch (Exception e) {
            // Fall through to external terminal
        }
        run_cmd(command);
    }

    // NH_PATCH_ET_STOP: revert monitor mode + reset interfaces on stop
    private void _revertMonitorMode() {
        /* Revert Qualcomm con_mode to managed.  Enumerate every interface:
         * delete any *mon, and reset every non-mon wlan interface to managed
         * via a down/up cycle.  Handles VIF adapters (separate wlanXmon) and
         * non-VIF adapters (original interface flipped in place, no *mon ever
         * appears). Runs on the command executor, never the UI thread; any
         * stderr it cannot suppress lands in the console. */
        String script = "cm=$(find /sys/module -name con_mode 2>/dev/null | head -n 1); "
                + "[ -z \"$cm\" ] || echo 0 > \"$cm\"; "
                + "for i in $(iw dev 2>/dev/null | awk '/Interface/ {print $2}'); do "
                + "case \"$i\" in "
                + "*mon) iw dev \"$i\" del 2>/dev/null ;; "
                + "*) ifconfig \"$i\" down 2>/dev/null; "
                + "iw dev \"$i\" set type managed 2>/dev/null; "
                + "ifconfig \"$i\" up 2>/dev/null ;; "
                + "esac; done";
        RootCommand.run(consoleBuffer, script);
    }

}
