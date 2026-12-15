package com.offsec.nethunter;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.BadusbBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;

/**
 * BadUSB MITM attack: RNDIS gadget + NAT + dnsmasq from the NetHunter scripts.
 * State comes from a ServiceProbe and start/stop run through RootCommand, so
 * the screen cannot claim an attack started that never did. The old
 * SDK_INT == LOLLIPOP gate populated the command array only on Android 5.0
 * and left it null everywhere else; with minSdk 21 every device runs the
 * lollipop scripts, so the gate is simply gone.
 */
public class BadusbFragment extends Fragment {

    private static final String ARG_SECTION_NUMBER = "section_number";

    private static final String START_SCRIPT = "start-badusb-lollipop";
    private static final String STOP_SCRIPT = "stop-badusb-lollipop";
    private static final String CONFIG_NAME = "startbadusb-lollipop.sh";
    private static final String LOG_NAME = "badusb.log";
    private static final String CONFIG_MARKER = "NH_CONFIG_EOF";

    private static final int START_SECONDS = 120;   // the script waits for the RNDIS interface
    private static final int STOP_SECONDS = 60;
    private static final int QUICK_SECONDS = 30;    // config read/write and log tail
    private static final int LOG_TAIL_LINES = 40;

    private static final Pattern INTERFACE_LINE = Pattern.compile("^INTERFACE=(.*)$", Pattern.MULTILINE);
    private static final Pattern INTERFACE_NAME = Pattern.compile("^[A-Za-z0-9_-]{1,15}$");

    private BadusbBinding binding;
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private ServiceProbe.Monitor attackProbe;
    private boolean flowInProgress;
    // The in-flight start/stop step outlives the view (replace()+addToBackStack
    // keeps this instance), so it is held here and re-observed in onViewCreated;
    // otherwise endFlow never runs and flowInProgress sticks forever.
    @Nullable private LiveData<CommandState> flowRun;
    @Nullable private Observer<CommandState> flowStepDone;
    private int flowStatusRes;

    public static BadusbFragment newInstance(int sectionNumber) {
        BadusbFragment fragment = new BadusbFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = BadusbBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());
        attackProbe = ServiceProbe.monitor(checkCommand());

        binding.badusbConsole.attachTo(consoleBuffer);
        consoleBuffer.live().observe(getViewLifecycleOwner(), this::renderConsole);
        attackProbe.live().observe(getViewLifecycleOwner(), this::renderProbeState);

        binding.badusbConsoleEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.badusbConsoleEmpty.setDetail(getString(R.string.nh_badusb_console_empty_detail));

        // The long description is phone copy; round screens keep the controls.
        if (WatchUi.isWatch(requireContext())) {
            binding.badusbDesc.setVisibility(View.GONE);
        }

        binding.badusbRunbar.setOnRunListener(this::onRunTapped);
        binding.badusbRunbar.setSecondaryListener(this::refreshLog);

        // Came back mid-flow: show it busy and pick the running step back up
        // (LiveData replays its final state if it finished while we were away).
        if (flowInProgress) {
            renderBusy();
            if (flowRun != null && flowStepDone != null) observeFlowStep(flowRun, flowStepDone);
        }

        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.badusb, menu);
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                // Menu items follow the probe like the run bar does.
                ServiceStatus status = attackProbe.live().getValue();
                boolean running = status == ServiceStatus.ON;
                boolean busy = flowInProgress || status == ServiceStatus.RUNNING;
                MenuItem startItem = menu.findItem(R.id.start_service);
                if (startItem != null) startItem.setVisible(!running && !busy);
                MenuItem stopItem = menu.findItem(R.id.stop_service);
                if (stopItem != null) stopItem.setVisible(running && !busy);
                MenuItem sourceItem = menu.findItem(R.id.source_button);
                if (sourceItem != null) {
                    sourceItem.setVisible(!WatchUi.isWatch(requireContext()));
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                int id = menuItem.getItemId();
                if (id == R.id.start_service) {
                    runStartFlow();
                    return true;
                } else if (id == R.id.stop_service) {
                    runStopFlow();
                    return true;
                } else if (id == R.id.source_button) {
                    Intent i = new Intent(requireContext(), EditSourceActivity.class);
                    i.putExtra("path", configPath());
                    startActivity(i);
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null) {
            // Edit Source may have rewritten the config while we were paused.
            loadInterfaceOption();
            attackProbe.refresh();
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private void renderConsole(List<String> lines) {
        if (binding == null) return;
        boolean empty = lines == null || lines.isEmpty();
        binding.badusbConsoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void renderProbeState(ServiceStatus status) {
        if (binding == null || flowInProgress) return;
        TechStatus tech = techStatusOf(status);
        binding.badusbStatus.setStatus(tech);
        binding.badusbRunbar.setStatus(tech);
        binding.badusbRunbar.setRunLabel(
                status == ServiceStatus.ON ? R.string.nh_badusb_stop : R.string.nh_badusb_start);
        binding.badusbRunbar.setRunEnabled(true);
        binding.badusbRunbar.setBusy(false);
        requireActivity().invalidateOptionsMenu();
    }

    private void onRunTapped() {
        if (binding == null || flowInProgress) return;
        if (attackProbe.live().getValue() == ServiceStatus.ON) runStopFlow();
        else runStartFlow();
    }

    private void runStartFlow() {
        if (binding == null || flowInProgress) return;
        String iface = binding.ifc.getText().toString().trim();
        if (!INTERFACE_NAME.matcher(iface).matches()) {
            binding.badusbIfaceLayout.setError(getString(R.string.nh_badusb_iface_error));
            return;
        }
        binding.badusbIfaceLayout.setError(null);
        beginFlow(R.string.nh_badusb_starting);
        persistInterfaceOption(iface, this::startAttack);
    }

    private void runStopFlow() {
        if (binding == null || flowInProgress) return;
        beginFlow(R.string.nh_badusb_stopping);
        observeFlowStep(RootCommand.run(STOP_SECONDS, consoleBuffer, stopCommand()), state -> {
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                consoleBuffer.append(getString(R.string.nh_badusb_stopped));
            } else {
                appendFailure(R.string.nh_badusb_stop_failed, result);
            }
            endFlow();
        });
    }

    private void startAttack() {
        consoleBuffer.append(getString(R.string.nh_badusb_starting));
        // Output keeps landing in the classic badusb.log; the console shows
        // its tail once the script is done, success or failure.
        observeFlowStep(RootCommand.runDetached(START_SECONDS, consoleBuffer, startCommand()), state -> {
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                consoleBuffer.append(getString(R.string.nh_badusb_started));
            } else {
                appendFailure(R.string.nh_badusb_start_failed, result);
            }
            endFlow();
            refreshLog();
        });
    }

    private void beginFlow(int statusRes) {
        flowInProgress = true;
        flowStatusRes = statusRes;
        attackProbe.override(ServiceStatus.RUNNING);
        renderBusy();
    }

    private void renderBusy() {
        if (binding == null) return;
        binding.badusbStatus.setStatus(TechStatus.RUNNING);
        binding.badusbRunbar.setBusy(true);
        binding.badusbRunbar.setRunEnabled(false);
        binding.badusbRunbar.setStatusText(flowStatusRes);
        requireActivity().invalidateOptionsMenu();
    }

    /**
     * Observes one step of the start/stop flow and remembers it, so a view
     * recreated mid-flow re-attaches instead of leaving the flow stuck.
     * onDone runs once, with the finished state.
     */
    private void observeFlowStep(LiveData<CommandState> run, Observer<CommandState> onDone) {
        flowRun = run;
        flowStepDone = onDone;
        run.observe(getViewLifecycleOwner(), state -> {
            if (state == null || state.isRunning() || flowRun != run) return;
            flowRun = null;
            flowStepDone = null;
            onDone.onChanged(state);
        });
    }

    private void endFlow() {
        flowInProgress = false;
        if (binding != null) {
            binding.badusbRunbar.setBusy(false);
            binding.badusbRunbar.setRunEnabled(true);
        }
        attackProbe.refresh();
        if (binding != null) requireActivity().invalidateOptionsMenu();
    }

    private void appendFailure(int prefixRes, @Nullable CommandResult result) {
        String line = getString(prefixRes);
        if (result != null) line += " " + result.describeFailure();
        consoleBuffer.append(line);
    }

    /** Reads the config, swaps the INTERFACE line, writes it back — all off the main thread. */
    private void persistInterfaceOption(String iface, Runnable andThen) {
        observeFlowStep(RootCommand.run(QUICK_SECONDS, null, "cat " + OwnedProcess.quote(configPath())), state -> {
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                writeInterfaceOption(replaceInterface(result.stdout, iface), andThen);
            } else {
                appendFailure(R.string.nh_badusb_config_read_failed, result);
                endFlow();
            }
        });
    }

    private void writeInterfaceOption(String content, Runnable andThen) {
        // Quoted heredoc, like ShellExecuter.SaveFileContents always did.
        String command = "cat > " + OwnedProcess.quote(configPath())
                + " <<'" + CONFIG_MARKER + "'\n" + content + "\n" + CONFIG_MARKER;
        observeFlowStep(RootCommand.run(QUICK_SECONDS, null, command), state -> {
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                andThen.run();
            } else {
                appendFailure(R.string.nh_badusb_config_write_failed, result);
                endFlow();
            }
        });
    }

    private static String replaceInterface(String content, String iface) {
        Matcher matcher = INTERFACE_LINE.matcher(content);
        String line = "INTERFACE=" + Matcher.quoteReplacement(iface);
        if (matcher.find()) return matcher.replaceAll(line);
        return content + (content.endsWith("\n") ? "" : "\n") + line + "\n";
    }

    private void refreshLog() {
        if (binding == null || flowInProgress) return;
        // Append-only session log: refresh drops a new tail block, ring cap keeps it bounded.
        consoleBuffer.append(getString(R.string.nh_badusb_log_header, logPath()));
        RootCommand.run(QUICK_SECONDS, consoleBuffer,
                "tail -n " + LOG_TAIL_LINES + " " + OwnedProcess.quote(logPath()))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    // A missing log is honest console output, not a screen error.
                    if (result != null && !result.isSuccess()) {
                        consoleBuffer.append(result.describeFailure());
                    }
                });
    }

    private void loadInterfaceOption() {
        RootCommand.run(QUICK_SECONDS, null, "cat " + OwnedProcess.quote(configPath()))
                .observe(getViewLifecycleOwner(), state -> {
                    if (binding == null || state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result == null || !result.isSuccess()) return;
                    Matcher matcher = INTERFACE_LINE.matcher(result.stdout);
                    if (matcher.find() && matcher.group(1) != null) {
                        String value = matcher.group(1).trim();
                        if (!value.isEmpty()) binding.ifc.setText(value);
                    }
                });
    }

    private static TechStatus techStatusOf(ServiceStatus status) {
        switch (status) {
            case ON: return TechStatus.ON;
            case OFF: return TechStatus.OFF;
            case RUNNING: return TechStatus.RUNNING;
            case ERROR: return TechStatus.ERROR;
            default: return TechStatus.UNKNOWN;
        }
    }

    /**
     * "On" = the attack's dnsmasq is serving AND the session log exists. The
     * start command below always writes that log, so an unrelated dnsmasq
     * never reads as this attack; killall dnsmasq is what tearing it down
     * hinges on, so the process check is the live half of the pair.
     */
    private static String checkCommand() {
        // toybox ps lists only the caller's own processes without -A, which hides
        // the dnsmasq daemon (and with it the Stop action); busybox ps lists all
        // and may reject -A, hence the fallback.
        return "{ ps -A 2>/dev/null || ps; } | grep -v grep | grep -q dnsmasq && [ -f "
                + OwnedProcess.quote(logPath()) + " ] && echo 1 || echo 0";
    }

    /**
     * HidFragment's reset() runs the modern "stop-badusb" by name — full
     * NetHunter installs put it on the root shell's PATH. This app ships the
     * start/stop-badusb-lollipop pair into its own scripts dir, so try the
     * modern name first and fall back to what this app installed. Either way
     * the command is real, never null, and RootCommand reports the outcome.
     */
    private static String startCommand() {
        return "if command -v start-badusb >/dev/null 2>&1; then start-badusb; else "
                + OwnedProcess.quote(scriptPath(START_SCRIPT)) + "; fi > "
                + OwnedProcess.quote(logPath()) + " 2>&1";
    }

    private static String stopCommand() {
        return "if command -v stop-badusb >/dev/null 2>&1; then stop-badusb; else "
                + OwnedProcess.quote(scriptPath(STOP_SCRIPT)) + "; fi";
    }

    private static String scriptPath(String name) {
        return NhPaths.APP_SCRIPTS_PATH + "/" + name;
    }

    private static String configPath() {
        return NhPaths.APP_SD_FILES_PATH + "/configs/" + CONFIG_NAME;
    }

    private static String logPath() {
        return NhPaths.APP_SD_FILES_PATH + "/" + LOG_NAME;
    }
}
