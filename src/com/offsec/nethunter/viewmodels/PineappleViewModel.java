package com.offsec.nethunter.viewmodels;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModel;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.utils.NhPaths;

/**
 * Run state and console memory for the Pineapple connector (issue #415).
 * Commands go through RootCommand on the shared nh-cmd executor and stream
 * into a CommandConsoleBuffer, so a start or stop keeps running and keeps
 * its output while the screen rotates. The eth0 link state is probed from
 * ip link show; buttons relabel from that, never from their own text.
 */
public class PineappleViewModel extends ViewModel {

    /** pine-nano start sleeps 10 s before opening the web interface; stop is quick. */
    private static final int START_SECONDS = 90;
    private static final int STOP_SECONDS = 30;
    private static final int PROBE_SECONDS = 10;

    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private final MutableLiveData<CommandState> commandState = new MutableLiveData<>();
    private final MutableLiveData<TechStatus> linkStatus = new MutableLiveData<>(TechStatus.UNKNOWN);

    private LiveData<CommandState> activeRun;
    private Observer<CommandState> runObserver;
    private LiveData<CommandState> activeProbe;
    private Observer<CommandState> probeObserver;
    private boolean probeInFlight;
    private boolean stopInFlight;

    private boolean noUpstream;
    private boolean transparentProxy;

    public CommandConsoleBuffer getConsoleBuffer() {
        return consoleBuffer;
    }

    public LiveData<CommandState> getCommandState() {
        return commandState;
    }

    public LiveData<TechStatus> getLinkStatus() {
        return linkStatus;
    }

    public boolean isNoUpstream() {
        return noUpstream;
    }

    public void setNoUpstream(boolean checked) {
        noUpstream = checked;
    }

    public boolean isTransparentProxy() {
        return transparentProxy;
    }

    public void setTransparentProxy(boolean checked) {
        transparentProxy = checked;
    }

    /** True while a pine-nano start/stop command is executing. */
    public boolean isCommandRunning() {
        CommandState state = commandState.getValue();
        return state != null && state.isRunning();
    }

    /** True when the command in flight is the stop; status copy picks from this. */
    public boolean isStopInFlight() {
        return stopInFlight;
    }

    /** Runs the given pine-nano start line; output streams to the console. */
    public void startConnection(String script) {
        stopInFlight = false;
        runCommand(START_SECONDS, script);
    }

    public void stopConnection() {
        stopInFlight = true;
        runCommand(STOP_SECONDS, NhPaths.APP_SCRIPTS_PATH + "/pine-nano stop");
    }

    public void clearConsole() {
        consoleBuffer.clear();
    }

    /**
     * Reads the real link state. "Device eth0 does not exist" is the honest
     * "no Pineapple plugged in" answer and counts as off, not as an error.
     */
    public void probeLink() {
        if (probeInFlight) {
            return;
        }
        probeInFlight = true;
        if (activeProbe != null && probeObserver != null) {
            activeProbe.removeObserver(probeObserver);
        }
        activeProbe = RootCommand.run(PROBE_SECONDS, null, "ip link show eth0");
        probeObserver = new Observer<CommandState>() {
            @Override
            public void onChanged(CommandState state) {
                if (state.isRunning()) {
                    return;
                }
                // finished probes detach; a finished run never leaks its observer
                LiveData<CommandState> run = activeProbe;
                if (run != null) run.removeObserver(this);
                if (probeObserver == this) {
                    probeObserver = null;
                }
                probeInFlight = false;
                linkStatus.setValue(linkFrom(state));
            }
        };
        activeProbe.observeForever(probeObserver);
    }

    @Override
    protected void onCleared() {
        if (activeRun != null && runObserver != null) {
            activeRun.removeObserver(runObserver);
        }
        if (activeProbe != null && probeObserver != null) {
            activeProbe.removeObserver(probeObserver);
        }
        super.onCleared();
    }

    private void runCommand(int timeoutSeconds, String script) {
        if (activeRun != null && runObserver != null) {
            activeRun.removeObserver(runObserver);
        }
        // echo the command so the console reads like a session
        consoleBuffer.append(script.substring(script.lastIndexOf('/') + 1));
        activeRun = RootCommand.run(timeoutSeconds, consoleBuffer, script);
        runObserver = new Observer<CommandState>() {
            @Override
            public void onChanged(CommandState state) {
                commandState.setValue(state);
                if (!state.isRunning()) {
                    // finished runs detach; a finished run never leaks its observer
                    LiveData<CommandState> run = activeRun;
                    if (run != null) run.removeObserver(this);
                    if (runObserver == this) {
                        runObserver = null;
                        activeRun = null;
                    }
                    CommandResult result = state.result();
                    if (!(state instanceof CommandState.Succeeded) && result != null) {
                        consoleBuffer.append(result.describeFailure());
                    }
                    // the interface is the truth either way: re-read the link
                    probeLink();
                }
            }
        };
        activeRun.observeForever(runObserver);
    }

    private static TechStatus linkFrom(CommandState state) {
        CommandResult result = state.result();
        if (result == null) {
            return TechStatus.UNKNOWN;
        }
        if (state instanceof CommandState.Succeeded) {
            return linkReportsUp(result.stdout) ? TechStatus.ON : TechStatus.OFF;
        }
        String error = result.stderr;
        if (error.contains("does not exist") || error.contains("Cannot find device")) {
            return TechStatus.OFF;
        }
        return TechStatus.ERROR;
    }

    /** "2: eth0: <...> ... state UP" decides; very old iproute2 falls back to the flag set. */
    private static boolean linkReportsUp(String stdout) {
        for (String line : stdout.split("\n")) {
            if (!line.contains("eth0")) {
                continue;
            }
            int state = line.indexOf("state ");
            if (state >= 0) {
                return line.regionMatches(state + 6, "UP", 0, 2);
            }
            return line.contains("<UP,") || line.contains(",UP>") || line.contains(",UP,");
        }
        return false;
    }
}
