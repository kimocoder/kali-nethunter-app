package com.offsec.nethunter;

import android.app.Application;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.utils.NhPaths;

/**
 * Real state for the CARsenal Main tab. Drives the CAN interface bring-up
 * sequence, the interface reset and the VIN lookups through RootCommand and
 * publishes stage words for the status card plus a console buffer, so both
 * survive rotation. The fragment only renders — the old fragment ran the
 * whole bring-up (eight RunAsChrootOutput calls) and the VIN sleep-and-read
 * on the UI thread.
 */
public class CarsenalMainViewModel extends AndroidViewModel {

    /** What the status card renders: two status rows + the busy flag. */
    public static final class State {
        public final boolean busy;
        public final TechStatus ifaceStatus;
        public final String ifaceWord;
        public final TechStatus cmdStatus;
        public final String cmdWord;

        State(boolean busy, TechStatus ifaceStatus, String ifaceWord,
              TechStatus cmdStatus, String cmdWord) {
            this.busy = busy;
            this.ifaceStatus = ifaceStatus;
            this.ifaceWord = ifaceWord;
            this.cmdStatus = cmdStatus;
            this.cmdWord = cmdWord;
        }
    }

    /** One chained step's terminal state. */
    private interface OnTerminal {
        void onTerminal(@NonNull CommandState state);
    }

    private static final int STEP_SECONDS = 30;
    private static final int VIN_SECONDS = 60;
    private static final String OUTPUT_FILE = "/sdcard/nh_files/carsenal/output.txt";

    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final CommandConsoleBuffer console = new CommandConsoleBuffer();

    @Nullable
    private LiveData<CommandState> activeRun;
    @Nullable
    private Observer<CommandState> activeObserver;

    private TechStatus ifaceStatus = TechStatus.UNKNOWN;
    private String ifaceWord;
    private TechStatus cmdStatus = TechStatus.UNKNOWN;
    private String cmdWord;
    private boolean busyFlag;

    public CarsenalMainViewModel(@NonNull Application application) {
        super(application);
        RootCommand.init(application);
        ifaceWord = str(R.string.nh_canmain_word_idle);
        cmdWord = str(R.string.nh_canmain_word_none);
        publish();
    }

    public LiveData<State> state() {
        return state;
    }

    public CommandConsoleBuffer console() {
        return console;
    }

    @MainThread
    public boolean busy() {
        return busyFlag;
    }

    // ---- interface bring-up -------------------------------------------------

    /**
     * Runs the legacy bring-up sequence as chained RootCommand steps: create a
     * vcan (or scan for CAN hardware first), apply MTU / txqueuelen, then bring
     * the link up. The old "FATAL:"/"Failed" stdout markers keep driving failure
     * because every legacy step echoes its own success marker.
     */
    @MainThread
    public void startInterface(@NonNull String iface, @NonNull String type,
                               @Nullable Integer mtu, @Nullable Integer txqueuelen) {
        if (busyFlag) return;
        note(str(R.string.nh_canmain_seq_start, iface, type));
        setCmd(TechStatus.RUNNING, str(R.string.nh_canmain_start));
        busyFlag = true;
        if ("vcan".equals(type)) {
            setIface(TechStatus.RUNNING, str(R.string.nh_canmain_stage_add, iface));
            publish();
            chain(RootCommand.runChroot(STEP_SECONDS, console,
                    "sudo ip link add " + iface + " type vcan && echo Success || echo Failed"),
                    terminal -> {
                        if (failedMarker(terminal)) {
                            fail(str(R.string.nh_canmain_err_add, iface));
                        } else {
                            applyLinkOptions(iface, type, mtu, txqueuelen);
                        }
                    });
        } else {
            setIface(TechStatus.RUNNING, str(R.string.nh_canmain_stage_scan));
            publish();
            chain(RootCommand.runChroot(STEP_SECONDS, console,
                    "ls /dev | grep -E '^(ttyUSB|rfcomm|ttyACM|ttyS)[0-9]+$'"),
                    terminal -> {
                        CommandResult result = terminal.result();
                        String out = result == null ? "" : result.stdout;
                        if (out.trim().isEmpty()) {
                            fail(str(R.string.nh_canmain_err_no_hw));
                        } else {
                            applyLinkOptions(iface, type, mtu, txqueuelen);
                        }
                    });
        }
    }

    /** MTU / txqueuelen steps: legacy fired them blind; the console keeps their output. */
    private void applyLinkOptions(String iface, String type, Integer mtu, Integer txqueuelen) {
        if (mtu != null) {
            setIface(TechStatus.RUNNING, str(R.string.nh_canmain_stage_mtu));
            publish();
            chain(RootCommand.runChroot(STEP_SECONDS, console,
                    "sudo ip link set " + iface + " mtu " + mtu + " && echo Success || echo Failed"),
                    terminal -> applyTxQueue(iface, type, txqueuelen));
        } else {
            applyTxQueue(iface, type, txqueuelen);
        }
    }

    private void applyTxQueue(String iface, String type, Integer txqueuelen) {
        if (txqueuelen != null) {
            setIface(TechStatus.RUNNING, str(R.string.nh_canmain_stage_txq));
            publish();
            chain(RootCommand.runChroot(STEP_SECONDS, console,
                    "sudo ip link set " + iface + " txqueuelen " + txqueuelen
                            + " && echo Success || echo Failed"),
                    terminal -> bringUp(iface, type));
        } else {
            bringUp(iface, type);
        }
    }

    private void bringUp(String iface, String type) {
        setIface(TechStatus.RUNNING, str(R.string.nh_canmain_stage_up));
        publish();
        chain(RootCommand.runChroot(STEP_SECONDS, console,
                "sudo ip link set " + iface + " up && echo Success || echo Failed"),
                terminal -> {
                    if (failedMarker(terminal)) {
                        fail(str(R.string.nh_canmain_err_up, iface));
                    } else {
                        setIface(TechStatus.ON, str(R.string.nh_canmain_word_up));
                        setCmd(TechStatus.ON, str(R.string.nh_canmain_word_started));
                        busyFlag = false;
                        publish();
                        note(str(R.string.nh_canmain_seq_done, iface, type));
                    }
                });
    }

    // ---- interface reset ----------------------------------------------------

    /** Honest reset: the result row says whether can_reset.sh actually succeeded. */
    @MainThread
    public void resetInterface() {
        if (busyFlag) return;
        note(str(R.string.nh_canmain_reset_start));
        setCmd(TechStatus.RUNNING, str(R.string.nh_canmain_reset));
        setIface(TechStatus.RUNNING, str(R.string.nh_canmain_stage_reset));
        busyFlag = true;
        publish();
        chain(RootCommand.runChroot(STEP_SECONDS, console, "/opt/car_hacking/can_reset.sh"),
                terminal -> {
                    CommandResult result = terminal.result();
                    if (result != null && result.isSuccess()) {
                        setIface(TechStatus.ON, str(R.string.nh_canmain_word_reset));
                        setCmd(TechStatus.ON, str(R.string.nh_canmain_word_reset));
                        busyFlag = false;
                        publish();
                        note(str(R.string.nh_canmain_reset_done));
                    } else {
                        String detail = result == null ? "" : result.describeFailure();
                        fail(str(R.string.nh_canmain_reset_failed)
                                + (detail.isEmpty() ? "" : " " + detail));
                    }
                });
    }

    // ---- VIN lookups --------------------------------------------------------

    /**
     * vininfo runs chroot-side into the shared output file; the file is read
     * from the Android side only once the command has actually completed —
     * the old code slept a fixed second on the UI thread and hoped.
     */
    @MainThread
    public void vinLookup(@NonNull String vin, boolean check) {
        if (busyFlag) return;
        String action = str(check ? R.string.nh_canmain_vin_word_check : R.string.nh_canmain_vin_word_show);
        console.clear();
        note(str(R.string.nh_canmain_vin_start, check ? "check" : "show", vin));
        setCmd(TechStatus.RUNNING, action);
        busyFlag = true;
        publish();
        String chrootCmd = "sudo mkdir -p /sdcard/nh_files/carsenal;"
                + "/opt/car_hacking/car_venv/bin/vininfo " + (check ? "check " : "show ") + vin
                + " | tr -s [:space:] > " + OUTPUT_FILE;
        chain(RootCommand.runChroot(VIN_SECONDS, console, chrootCmd), terminal -> {
            if (!(terminal instanceof CommandState.Succeeded)) {
                vinFailed(action, terminal.result());
                return;
            }
            chain(RootCommand.run(STEP_SECONDS, console,
                    "cat " + NhPaths.APP_SD_FILES_PATH + "/carsenal/output.txt"), read -> {
                CommandResult result = read.result();
                if (!(read instanceof CommandState.Succeeded)) {
                    vinFailed(action, result);
                    return;
                }
                if (result != null && result.stdout.trim().isEmpty()) {
                    note(str(R.string.nh_canmain_vin_empty));
                    setCmd(TechStatus.ERROR, action);
                } else {
                    setCmd(TechStatus.ON, action);
                    note(str(R.string.nh_canmain_vin_done));
                }
                busyFlag = false;
                publish();
            });
        });
    }

    private void vinFailed(String action, @Nullable CommandResult result) {
        String detail = result == null ? "" : result.describeFailure();
        note(str(R.string.nh_canmain_vin_failed) + (detail.isEmpty() ? "" : " " + detail));
        setCmd(TechStatus.ERROR, action);
        busyFlag = false;
        publish();
    }

    // ---- terminal-launched commands (daemons) + notes -----------------------

    /** A daemon row ran in the external terminal: remember it, no fake run state. */
    @MainThread
    public void noteLaunched(@NonNull String toolName) {
        setCmd(TechStatus.ON, toolName);
        publish();
        note(str(R.string.nh_canmain_launched_note, toolName));
    }

    @MainThread
    public void noteSaved(@NonNull String toolName) {
        setCmd(TechStatus.ON, toolName);
        publish();
        note(str(R.string.nh_canmain_cmd_saved, toolName));
    }

    /** Validation and unexpected errors: status row + console detail, never a toast. */
    @MainThread
    public void noteError(@NonNull String message) {
        setCmd(TechStatus.ERROR, str(TechStatus.ERROR.labelRes));
        publish();
        note(message);
    }

    // ---- plumbing -----------------------------------------------------------

    private void setIface(TechStatus status, String word) {
        ifaceStatus = status;
        ifaceWord = word;
    }

    private void setCmd(TechStatus status, String word) {
        cmdStatus = status;
        cmdWord = word;
    }

    private void fail(String message) {
        setIface(TechStatus.ERROR, str(TechStatus.ERROR.labelRes));
        setCmd(TechStatus.ERROR, str(TechStatus.ERROR.labelRes));
        busyFlag = false;
        publish();
        note(message);
    }

    private void publish() {
        state.setValue(new State(busyFlag, ifaceStatus, ifaceWord, cmdStatus, cmdWord));
    }

    private void note(String line) {
        console.append(line);
    }

    private String str(int res, Object... args) {
        return args.length == 0 ? getApplication().getString(res) : getApplication().getString(res, args);
    }

    /** The legacy steps echo their own success marker, so exit codes lie; stdout does not. */
    private static boolean failedMarker(CommandState terminal) {
        CommandResult result = terminal.result();
        String out = result == null ? "" : result.stdout;
        return out.contains("FATAL:") || out.contains("Failed");
    }

    /**
     * Runs one step and hands its terminal state back; the observer removes
     * itself so a finished step never leaks, and onCleared() drops an in-flight
     * one when the screen goes away for good.
     */
    private void chain(LiveData<CommandState> run, OnTerminal onTerminal) {
        final Observer<CommandState> observer = new Observer<CommandState>() {
            @Override
            public void onChanged(CommandState commandState) {
                if (commandState == null || commandState.isRunning()) return;
                run.removeObserver(this);
                if (activeObserver == this) {
                    activeObserver = null;
                    activeRun = null;
                }
                onTerminal.onTerminal(commandState);
            }
        };
        activeRun = run;
        activeObserver = observer;
        run.observeForever(observer);
    }

    @Override
    protected void onCleared() {
        if (activeRun != null && activeObserver != null) {
            activeRun.removeObserver(activeObserver);
        }
        activeRun = null;
        activeObserver = null;
        super.onCleared();
    }
}
