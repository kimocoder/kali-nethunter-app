package com.offsec.nethunter.command;

import android.content.Context;
import android.os.SystemClock;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One-shot root commands for every legacy screen: state as LiveData, output streamed to
 * consoles, deadlines, and cancellation that verifies the process group died. Long sessions
 * that a foreground service owns should use OwnedProcess directly, like the Wi-Fi module does.
 */
public final class RootCommand {

    /** All starts, stops and probes queue here; command output is drained on dedicated readers. */
    static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "nh-cmd");
        thread.setDaemon(true);
        return thread;
    });

    /** Unsupervised daemon-launcher runs execute here so they neither kill spawned daemons nor stall EXECUTOR. */
    private static final ExecutorService DETACHED_EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "nh-cmd-detached");
        thread.setDaemon(true);
        return thread;
    });

    private static final String TOKEN_PREFIX = "nethunter-cmd-";
    private static final int DEFAULT_SECONDS = 600;
    private static final int SYNC_DEFAULT_SECONDS = 240;
    /** Longest deadline any run accepts. */
    public static final int MAX_SECONDS = 3600;

    private static volatile Context appContext;

    /**
     * Set once the setsid supervisor is caught truncating the su client's streams
     * (seen on Magisk when su is launched from an app context); every later command
     * then runs in the destroy-only mode described on Run.complete.
     */
    private static volatile boolean supervisorBroken;

    private RootCommand() { }

    /** Call once with any context (an Activity's onCreate is fine) before the first command. */
    public static synchronized void init(Context context) {
        if (context == null) throw new IllegalArgumentException("Context required");
        appContext = context.getApplicationContext();
        NhPaths.getInstance(appContext);
    }

    static Context context() {
        Context context = appContext;
        if (context == null) {
            throw new IllegalStateException("Call RootCommand.init(context) before running commands");
        }
        return context;
    }

    static String string(int resId, Object... args) { return context().getString(resId, args); }

    // ---------- Observable runs; safe to start from the main thread ----------

    public static LiveData<CommandState> run(String... command) {
        return run(DEFAULT_SECONDS, null, false, command);
    }

    public static LiveData<CommandState> run(OwnedProcess.LineListener lines, String... command) {
        return run(DEFAULT_SECONDS, lines, false, command);
    }

    public static LiveData<CommandState> run(int timeoutSeconds, OwnedProcess.LineListener lines, String... command) {
        return run(timeoutSeconds, lines, false, command);
    }

    /** Same as run(), but the command executes inside the bootkali chroot wrapper. */
    public static LiveData<CommandState> runChroot(String... command) {
        return run(DEFAULT_SECONDS, null, true, command);
    }

    public static LiveData<CommandState> runChroot(OwnedProcess.LineListener lines, String... command) {
        return run(DEFAULT_SECONDS, lines, true, command);
    }

    public static LiveData<CommandState> runChroot(int timeoutSeconds, OwnedProcess.LineListener lines, String... command) {
        return run(timeoutSeconds, lines, true, command);
    }

    /**
     * Unsupervised observable runs for scripts that start background daemons (service start,
     * dnsmasq, gpsd, adb server): skips the setsid supervisor so exiting 0 leaves spawned
     * daemons alive, while still streaming output and bounding runtime.
     */
    public static LiveData<CommandState> runDetached(String... command) {
        return run(DEFAULT_SECONDS, null, false, false, command);
    }

    public static LiveData<CommandState> runDetached(int timeoutSeconds, OwnedProcess.LineListener lines, String... command) {
        return run(timeoutSeconds, lines, false, false, command);
    }

    public static LiveData<CommandState> runDetached(OwnedProcess.LineListener lines, String... command) {
        return run(DEFAULT_SECONDS, lines, false, false, command);
    }

    public static LiveData<CommandState> runChrootDetached(String... command) {
        return run(DEFAULT_SECONDS, null, true, false, command);
    }

    public static LiveData<CommandState> runChrootDetached(int timeoutSeconds, OwnedProcess.LineListener lines, String... command) {
        return run(timeoutSeconds, lines, true, false, command);
    }

    public static LiveData<CommandState> runChrootDetached(OwnedProcess.LineListener lines, String... command) {
        return run(DEFAULT_SECONDS, lines, true, false, command);
    }

    private static LiveData<CommandState> run(int timeoutSeconds, OwnedProcess.LineListener lines,
                                               boolean chroot, String... command) {
        return run(timeoutSeconds, lines, chroot, true, command);
    }

    private static LiveData<CommandState> run(int timeoutSeconds, OwnedProcess.LineListener lines,
                                               boolean chroot, boolean supervised, String... command) {
        ensureValid(timeoutSeconds, command);
        Run run = new Run(join(command), timeoutSeconds, lines, chroot, supervised);
        // Once the su supervisor is known-broken, runs go unsupervised and poll to completion;
        // keep them off the shared single-thread EXECUTOR so probes and other screens still run.
        (supervised && !supervisorBroken ? EXECUTOR : DETACHED_EXECUTOR).execute(run::begin);
        return run.live;
    }

    // ---------- Synchronous runs for callers already on a worker thread; never the main thread ----------

    public static CommandResult runSync(String... command) {
        return runSync(SYNC_DEFAULT_SECONDS, false, command);
    }

    public static CommandResult runSync(int timeoutSeconds, String... command) {
        return runSync(timeoutSeconds, false, command);
    }

    public static CommandResult runChrootSync(String... command) {
        return runSync(SYNC_DEFAULT_SECONDS, true, command);
    }

    public static CommandResult runChrootSync(int timeoutSeconds, String... command) {
        return runSync(timeoutSeconds, true, command);
    }

    private static CommandResult runSync(int timeoutSeconds, boolean chroot, String... command) {
        ensureValid(timeoutSeconds, command);
        String text = join(command);
        String script = chroot ? chrootScript(text, timeoutSeconds) : hostScript(text, timeoutSeconds);
        return executeBounded(script, CommandResult.redact(text), timeoutSeconds + 3);
    }

    // ---------- Script building ----------

    private static void ensureValid(int timeoutSeconds, String... command) {
        context();
        if (command == null || command.length == 0 || join(command).trim().isEmpty()) {
            throw new IllegalArgumentException("No command given");
        }
        if (timeoutSeconds < 1 || timeoutSeconds > MAX_SECONDS) {
            throw new IllegalArgumentException("Invalid command deadline");
        }
    }

    private static String join(String... command) {
        StringBuilder script = new StringBuilder();
        for (String line : command) {
            if (script.length() > 0) script.append('\n');
            script.append(line == null ? "" : line);
        }
        return script.toString();
    }

    /** busybox_nh when installed; picked up per call so a later install needs no restart. */
    static String busybox() {
        String path = NhPaths.getBusyboxPath();
        return path == null ? "" : path;
    }

    private static String scriptsBin() { return NhPaths.APP_SCRIPTS_BIN_PATH; }

    private static String hostScript(String command, int seconds) {
        String busybox = busybox();
        String script = "export PATH=" + OwnedProcess.quote(scriptsBin()) + ":$PATH; ";
        if (seconds > 0 && !busybox.isEmpty()) {
            script += OwnedProcess.quote(busybox) + " timeout -s TERM -k 2 " + seconds
                    + " /system/bin/sh -c " + OwnedProcess.quote(command);
        } else {
            // No busybox for the timeout belt; the Java deadline below still bounds the run.
            script += command;
        }
        return script;
    }

    /** The bootkali chroot wrapper (busybox chroot + sudo + clean PATH), one-shot via su -c. */
    private static String chrootWrap() {
        String busybox = busybox();
        String launcher = busybox.isEmpty() ? "chroot" : OwnedProcess.quote(busybox) + " chroot";
        return launcher + " " + OwnedProcess.quote(NhPaths.CHROOT_PATH()) + " "
                + OwnedProcess.quote(NhPaths.CHROOT_SUDO)
                + " -E PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH su";
    }

    private static String chrootScript(String command, int seconds) {
        // --foreground keeps the command inside the calling group so outer group kills reach it.
        String inner = seconds > 0
                ? "exec timeout --foreground --signal=TERM --kill-after=2 " + seconds
                        + " /bin/bash -c " + OwnedProcess.quote(command)
                : command;
        return "export PATH=" + OwnedProcess.quote(scriptsBin()) + ":$PATH; exec " + chrootWrap()
                + " -c " + OwnedProcess.quote(inner);
    }

    /** Supervised root process on the Android host; null when no setsid can isolate a group. */
    private static OwnedProcess.Environment ownedEnvironment(final boolean chroot) {
        final String busybox = busybox();
        String setsid = null;
        if (!busybox.isEmpty()) setsid = OwnedProcess.quote(busybox) + " setsid";
        else if (new File("/system/bin/setsid").exists()) setsid = "setsid";
        if (setsid == null) return null;
        final String leader = setsid;
        final String shell = busybox.isEmpty() ? "/system/bin/sh" : OwnedProcess.quote(busybox) + " sh";
        return new OwnedProcess.Environment() {
            @Override public Process launch(String supervisorScript) throws IOException {
                return new ProcessBuilder("su", "-mm", "-c",
                        "export PATH=" + OwnedProcess.quote(scriptsBin()) + ":$PATH; " + supervisorScript).start();
            }

            @Override public String sessionLeader() { return "exec " + leader + " " + shell + " -c"; }

            @Override public String workBase() { return "/data/local/tmp"; }  // Android has no /tmp

            @Override public String stopTrap() {
                String kill = busybox.isEmpty() ? "kill" : OwnedProcess.quote(busybox) + " kill";
                return "trap '' TERM HUP INT; " + kill + " -TERM -$$ 2>/dev/null; sleep 2; " + kill + " -KILL -$$";
            }

            @Override public String timeoutWrap(String quotedCommand, int seconds) {
                // The chroot flavor carries its own GNU timeout inside the command.
                if (chroot || seconds < 1) return quotedCommand;
                if (busybox.isEmpty()) return "/system/bin/sh -c " + quotedCommand;
                return OwnedProcess.quote(busybox) + " timeout -s TERM -k 2 " + seconds
                        + " /system/bin/sh -c " + quotedCommand;
            }

            @Override public boolean mergedOutput() { return false; }

            @Override public void runVerified(String script, int seconds) throws IOException {
                CommandResult result = executeBounded(script, "supervisor stop", seconds + 3);
                if (!result.isSuccess()) throw new IOException(result.describeFailure());
            }

            @Override public String stopScript(String directory, String token) {
                return hostStopScript(directory, token);
            }

            @Override public String readerName() { return "nh-cmd-output"; }

            @Override public String notReadyMessage() {
                return "Command supervisor did not respond; its deadline still applies";
            }

            @Override public String unconfirmedStopMessage(String cause) {
                return "Could not confirm that command processes stopped; their time limit still applies. " + cause;
            }
        };
    }

    /**
     * Stops one token's group from a separate root shell: TERM the group, wait out a grace
     * period, KILL it, then refuse to lie if anything is still alive. POSIX shell only — it
     * must run under whatever su's shell is, with or without busybox.
     */
    private static String hostStopScript(String directory, String token) {
        String busybox = busybox();
        String tr = busybox.isEmpty() ? "tr" : OwnedProcess.quote(busybox) + " tr";
        String grep = busybox.isEmpty() ? "grep" : OwnedProcess.quote(busybox) + " grep";
        String sleep = busybox.isEmpty() ? "sleep" : OwnedProcess.quote(busybox) + " sleep";
        return "owned_pid=$(cat " + OwnedProcess.quote(directory + "/pid") + " 2>/dev/null); "
                + "case \"$owned_pid\" in ''|*[!0-9]*) rm -rf -- " + OwnedProcess.quote(directory)
                + "; exit 0;; esac; "
                + "[ \"$owned_pid\" -gt 1 ] || exit 1; "
                + "owned_marker() { " + tr + " '\\000' '\\n' < /proc/\"$owned_pid\"/cmdline 2>/dev/null "
                + "| " + grep + " -Fxq -- " + OwnedProcess.quote(token)
                + " || " + grep + " -aqF -- " + OwnedProcess.quote(token)
                + " /proc/\"$owned_pid\"/cmdline 2>/dev/null; }; "
                + "group_alive() { kill -0 -\"$owned_pid\" 2>/dev/null; }; "
                + "if owned_marker; then kill -TERM -\"$owned_pid\" 2>/dev/null; "
                + "i=0; while [ \"$i\" -lt 40 ] && group_alive; do " + sleep + " 0.1; i=$((i+1)); done; "
                + "if owned_marker; then kill -KILL -\"$owned_pid\" 2>/dev/null; " + sleep + " 0.2; fi; fi; "
                + "if group_alive; then printf 'Command processes still stopping: %s\\n' "
                + OwnedProcess.quote(token) + "; exit 1; fi; "
                + "rm -rf -- " + OwnedProcess.quote(directory);
    }

    // ---------- Bounded execution (sync engine, also used to verify supervisor stops) ----------

    private static CommandResult executeBounded(String script, String display, int seconds) {
        long started = SystemClock.elapsedRealtime();
        OwnedProcess.LogBuffer stdout = new OwnedProcess.LogBuffer();
        OwnedProcess.LogBuffer stderr = new OwnedProcess.LogBuffer();
        Process process = null;
        Thread out = null, err = null;
        Integer code = null;
        boolean timedOut = false, interrupted = false;
        try {
            process = new ProcessBuilder("su", "-mm", "-c", script).start();
            out = OwnedProcess.readLines(process.getInputStream(), stdout::append, "nh-cmd-output", null);
            err = OwnedProcess.readLines(process.getErrorStream(), stderr::append, "nh-cmd-error", null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            while (code == null) {
                code = OwnedProcess.exitCode(process);
                if (code != null) break;
                if (System.nanoTime() >= deadline) { timedOut = true; break; }
                Thread.sleep(50);
            }
            if (code == null) {
                process.destroy();
                code = awaitExit(process, 2000);
            }
        } catch (IOException e) {
            joinQuietly(out);
            joinQuietly(err);
            return new CommandResult(-1, stdout.text(), String.valueOf(e.getMessage()),
                    SystemClock.elapsedRealtime() - started, display, false, false);
        } catch (InterruptedException e) {
            interrupted = true;
            Thread.currentThread().interrupt();
        }
        if (interrupted && process != null) process.destroy();
        if (code == null && process != null) code = awaitExit(process, 2000);
        joinQuietly(out);
        joinQuietly(err);
        String failure = interrupted && stderr.text().isEmpty() ? "interrupted" : stderr.text();
        return new CommandResult(code == null ? -1 : code, stdout.text(), failure,
                SystemClock.elapsedRealtime() - started, display, false, timedOut);
    }

    private static Integer awaitExit(Process process, long millis) {
        Integer code = OwnedProcess.exitCode(process);
        long deadline = System.nanoTime() + millis * 1_000_000L;
        while (code == null && System.nanoTime() < deadline) {
            pause(20);
            code = OwnedProcess.exitCode(process);
        }
        return code;
    }

    private static void pause(long millis) {
        try { Thread.sleep(millis); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void joinQuietly(Thread thread) {
        if (thread == null) return;
        try { thread.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ---------- One observable run ----------

    private static final class Run implements CommandState.Cancellation {
        private final String command;
        private final String display;
        private final int seconds;
        private final OwnedProcess.LineListener lines;
        private final boolean chroot;
        private final boolean supervised;
        private final MutableLiveData<CommandState> live = new MutableLiveData<>();
        private final AtomicBoolean finished = new AtomicBoolean();
        private final long started = SystemClock.elapsedRealtime();
        private volatile boolean cancelled;
        private OwnedProcess owned;             // guarded by EXECUTOR
        private Process fallback;               // guarded by EXECUTOR
        private Thread fallbackOut, fallbackErr;
        private OwnedProcess.LogBuffer fallbackStdout, fallbackStderr;
        private boolean fallbackTimedOut;       // guarded by EXECUTOR
        private IOException closeFailure;       // guarded by EXECUTOR

        Run(String command, int seconds, OwnedProcess.LineListener lines, boolean chroot, boolean supervised) {
            this.command = command;
            this.display = CommandResult.redact(command);
            this.seconds = seconds;
            this.lines = lines;
            this.chroot = chroot;
            this.supervised = supervised;
        }

        void begin() {
            live.postValue(new CommandState.Running(this));
            OwnedProcess.Environment environment = (!supervised || supervisorBroken) ? null : ownedEnvironment(chroot);
            try {
                if (environment != null) {
                    owned = new OwnedProcess(executionCommand(), seconds, lines, TOKEN_PREFIX, environment);
                    owned.onExit(() -> EXECUTOR.execute(this::complete));
                } else {
                    beginUnsupervised();
                }
            } catch (IOException | RuntimeException e) {
                finish(new CommandResult(-1, "", String.valueOf(e.getMessage()),
                        SystemClock.elapsedRealtime() - started, display, false, false));
            }
        }

        private String executionCommand() {
            if (!chroot) return command;
            return chrootWrap() + " -c " + OwnedProcess.quote(
                    "exec timeout --foreground --signal=TERM --kill-after=2 " + seconds
                            + " /bin/bash -c " + OwnedProcess.quote(command));
        }

        /** No setsid on this device (or detached daemon launcher): run without group-kill on exit. */
        private void beginUnsupervised() throws IOException {
            String script = chroot ? chrootScript(command, seconds) : hostScript(command, seconds);
            fallback = new ProcessBuilder("su", "-mm", "-c", script).start();
            fallbackStdout = new OwnedProcess.LogBuffer();
            fallbackStderr = new OwnedProcess.LogBuffer();
            fallbackOut = OwnedProcess.readLines(fallback.getInputStream(), text -> {
                fallbackStdout.append(text);
                if (lines != null) lines.line(text);
            }, "nh-cmd-output", null);
            fallbackErr = OwnedProcess.readLines(fallback.getErrorStream(), text -> {
                fallbackStderr.append(text);
                if (lines != null) lines.error(text);
            }, "nh-cmd-error", null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos((long) seconds + 3);
            Integer code = null;
            while (code == null) {
                if (cancelled) { fallback.destroy(); code = awaitExit(fallback, 2000); break; }
                code = OwnedProcess.exitCode(fallback);
                if (code != null) break;
                if (System.nanoTime() >= deadline) {
                    fallbackTimedOut = true;
                    fallback.destroy();
                    code = awaitExit(fallback, 2000);
                    break;
                }
                pause(100);
            }
            joinQuietly(fallbackOut);
            joinQuietly(fallbackErr);
            finish(new CommandResult(code == null ? -1 : code, fallbackStdout.text(),
                    fallbackStderr.text(), SystemClock.elapsedRealtime() - started, display,
                    cancelled, fallbackTimedOut));
        }

        /** Runs on EXECUTOR after the process ends on its own or cancel() stopped it. */
        private void complete() {
            OwnedProcess process = owned;
            if (process == null || finished.get()) return;
            for (int i = 0; i < 20 && process.running(); i++) pause(100);
            int code = process.result();
            closeFailure = null;
            try { process.close(); }
            catch (IOException e) { closeFailure = e; }
            if (!cancelled && !process.exitedByItself() && !supervisorBroken) {
                // The stream closed before the supervisor reported its exit token.
                // Observed on Magisk (OnePlus 7T, LOS 23.2): an su client launched
                // from an app detaches from the setsid session, exits 0 immediately
                // and its output — everything the command printed — is lost. Any
                // result here, whatever the exit code says, is a truncation; redo
                // the command in destroy-only mode and route the rest of this
                // process's commands the same way.
                supervisorBroken = true;
                owned = null;
                DETACHED_EXECUTOR.execute(() -> {
                    try {
                        beginUnsupervised();
                    } catch (IOException e) {
                        finish(new CommandResult(-1, "", String.valueOf(e.getMessage()),
                                SystemClock.elapsedRealtime() - started, display, false, false));
                    }
                });
                return;
            }
            String stderr = process.errors();
            if (closeFailure != null) {
                stderr = stderr.isEmpty() ? String.valueOf(closeFailure.getMessage())
                        : stderr + "\n" + closeFailure.getMessage();
            }
            finish(new CommandResult(code, process.output(), stderr,
                    SystemClock.elapsedRealtime() - started, display, cancelled, false));
        }

        private void finish(CommandResult result) {
            if (!finished.compareAndSet(false, true)) return;
            if (lines instanceof CommandConsoleBuffer) ((CommandConsoleBuffer) lines).flush();
            CommandState state;
            if (result.wasCancelled) state = new CommandState.Cancelled(result);
            // A command that finished but could not be verified dead is a failure, not a success.
            else if (closeFailure != null || !result.isSuccess()) state = new CommandState.Failed(result);
            else state = new CommandState.Succeeded(result);
            live.postValue(state);
        }

        @Override public void cancel() {
            if (cancelled || finished.get()) return;
            cancelled = true;
            live.postValue(new CommandState.Running(this));
            EXECUTOR.execute(() -> {
                if (owned == null) return;     // unsupervised runs destroy themselves in their loop
                try { owned.close(); }
                catch (IOException ignored) { }   // complete() folds it into the result
                complete();
            });
        }

        @Override public boolean cancelRequested() { return cancelled; }
    }
}
