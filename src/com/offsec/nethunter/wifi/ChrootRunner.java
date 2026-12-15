package com.offsec.nethunter.wifi;

import android.content.Context;

import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.utils.NhPaths;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Bounded probes plus independently owned process groups for radio operations. */
public class ChrootRunner {
    private final String chroot;
    private final String busybox;
    private final String hostPath;

    public interface LineListener extends OwnedProcess.LineListener {
        @Override void line(String line);
    }

    public ChrootRunner(Context context) {
        NhPaths.getInstance(context);
        chroot = NhPaths.CHROOT_PATH();
        busybox = NhPaths.getBusyboxPath();
        hostPath = NhPaths.APP_SCRIPTS_BIN_PATH;
    }

    private String inside(String script) {
        String launcher = busybox == null || busybox.isEmpty() ? "chroot" : WifiCommands.quote(busybox) + " chroot";
        return "exec " + launcher + " " + WifiCommands.quote(chroot)
                + " /usr/bin/env -i HOME=/root LANG=C LC_ALL=C TERM=dumb "
                + "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin "
                + "/bin/bash -c " + WifiCommands.quote(script);
    }

    public Result run(String command, int seconds) throws IOException {
        return root(inside("exec timeout --signal=TERM --kill-after=2 " + seconds
                + " /bin/bash -c " + WifiCommands.quote(command)), seconds + 5);
    }

    public String require(String command, int seconds) throws IOException {
        Result result = run(command, seconds);
        if (result.code != 0) throw new IOException(result.output.isEmpty()
                ? "Kali command failed (" + result.code + ")" : result.output);
        return result.output;
    }

    public Result host(String command, int seconds) throws IOException {
        String timeout = busybox.isEmpty() ? "timeout" : WifiCommands.quote(busybox) + " timeout";
        return root(timeout + " -s TERM -k 2 " + seconds + " /system/bin/sh -c "
                + WifiCommands.quote(command), seconds + 4);
    }

    private Result root(String script, int seconds) throws IOException {
        Process process = launch(script);
        LogBuffer output = new LogBuffer();
        Thread reader = read(process, output, null);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        try {
            while (exitCode(process) == null && System.nanoTime() < deadline) Thread.sleep(50);
            Integer code = exitCode(process);
            if (code == null) {
                process.destroy();
                throw new IOException("Root/Kali command timed out");
            }
            reader.join(1000);
            return new Result(code, output.text());
        } catch (InterruptedException e) {
            process.destroy();
            Thread.currentThread().interrupt();
            throw new IOException("Operation interrupted", e);
        } finally {
            process.destroy();
        }
    }

    private Process launch(String script) throws IOException {
        return new ProcessBuilder("su", "-mm", "-c",
                "export PATH=" + WifiCommands.quote(hostPath) + ":$PATH; " + script)
                .redirectErrorStream(true).start();
    }

    public OwnedProcess start(String command, int seconds, LineListener listener) throws IOException {
        if (seconds < 1 || seconds > 620) throw new IllegalArgumentException("Invalid process deadline");
        return new OwnedProcess(command, seconds, listener);
    }

    /** Owns processes inside the chroot with the shared supervisor from the command package. */
    private final OwnedProcess.Environment ownedEnvironment = new OwnedProcess.Environment() {
        @Override public Process launch(String supervisorScript) throws IOException {
            return ChrootRunner.this.launch(inside(supervisorScript));
        }

        @Override public String sessionLeader() { return "exec setsid --wait /bin/bash -c"; }

        @Override public String stopTrap() {
            return "trap '' TERM HUP INT; kill -TERM -- -$$ 2>/dev/null; sleep 2; kill -KILL -- -$$";
        }

        @Override public String timeoutWrap(String quotedCommand, int seconds) {
            return "timeout --foreground --signal=TERM --kill-after=2 " + seconds
                    + " /bin/bash -c " + quotedCommand;
        }

        @Override public boolean mergedOutput() { return true; }

        @Override public void runVerified(String script, int seconds) throws IOException {
            require(script, seconds);
        }

        @Override public String stopScript(String directory, String token) {
            return stopFunction() + "stop_owned " + WifiCommands.quote(directory)
                    + " " + WifiCommands.quote(token);
        }

        @Override public String readerName() { return "wifi-command-output"; }

        @Override public String notReadyMessage() {
            return "Session supervisor did not respond; its deadline still applies";
        }

        @Override public String unconfirmedStopMessage(String cause) {
            return "Could not confirm that session processes stopped; their time limit still applies. "
                    + "Use Restore interrupted session. " + cause;
        }
    };

    /** Recover only groups carrying our exact random marker; never kill by tool name. */
    public void recoverOwnedProcesses() throws IOException {
        require(stopFunction() + "failed=0; for d in /tmp/nethunter-wifi-*; do "
                + "[ -d \"$d\" ] && [ ! -L \"$d\" ] || continue; token=$(basename -- \"$d\"); "
                + "case \"$token\" in nethunter-wifi-????????-????-????-????-????????????) ;; *) continue;; esac; "
                + "stop_owned \"$d\" \"$token\" || failed=1; done; exit \"$failed\"", 20);
    }

    // Root-only pid records plus an exact argv token prevent PID reuse from killing another job.
    static String stopFunction() {
        return "owned_marker() { tr '\\000' '\\n' < /proc/\"$pid\"/cmdline 2>/dev/null "
                + "| grep -Fxq -- \"$token\"; }; "
                + "live_group() { local processes; processes=$(ps -e -o pgid=,stat=) || return 0; "
                + "printf '%s\\n' \"$processes\" | awk -v g=\"$pid\" "
                + "'$1 == g && $2 !~ /^Z/ {live=1} END {exit !live}'; }; "
                + "stop_owned() { local d=\"$1\" token=\"$2\" pid; "
                + "pid=$(cat \"$d/pid\" 2>/dev/null); "
                + "case \"$pid\" in ''|*[!0-9]*) return 0;; esac; [ \"$pid\" -gt 1 ] || return 1; "
                + "if owned_marker; then kill -TERM -- -\"$pid\" 2>/dev/null; "
                + "for ((i=0;i<40;i++)); do live_group || break; sleep 0.1; done; "
                + "if owned_marker; then kill -KILL -- -\"$pid\" 2>/dev/null; sleep 0.2; fi; fi; "
                + "if live_group; then printf 'Session processes still stopping: %s\\n' \"$token\"; return 1; fi; "
                + "rm -rf -- \"$d\"; }; ";
    }

    /** Delegates to the shared supervisor in the command package; chroot flavor, wifi tokens. */
    public final class OwnedProcess extends com.offsec.nethunter.command.OwnedProcess {
        OwnedProcess(String command, int seconds, LineListener listener) throws IOException {
            super(command, seconds, listener, "nethunter-wifi-", ownedEnvironment);
        }
    }

    private static Thread read(Process process, LogBuffer output, LineListener listener) {
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                char[] chars = new char[2048];
                StringBuilder line = new StringBuilder();
                int count;
                while ((count = in.read(chars)) != -1) {
                    for (int i = 0; i < count; i++) {
                        char c = chars[i];
                        if (c == '\n' || c == '\r' || line.length() >= 4096) {
                            if (line.length() > 0) {
                                String text = OwnedProcess.strip(line.toString());
                                output.append(text);
                                if (listener != null) listener.line(text);
                                line.setLength(0);
                            }
                        } else line.append(c);
                    }
                }
                if (line.length() > 0) {
                    String text = OwnedProcess.strip(line.toString());
                    output.append(text);
                    if (listener != null) listener.line(text);
                }
            } catch (IOException ignored) { }
        }, "wifi-command-output");
        reader.setDaemon(true);
        reader.start();
        return reader;
    }

    private static Integer exitCode(Process process) {
        try { return process.exitValue(); } catch (IllegalThreadStateException ignored) { return null; }
    }

    private static final class LogBuffer {
        private final StringBuilder value = new StringBuilder();
        synchronized void append(String line) {
            value.append(line).append('\n');
            if (value.length() > 32768) value.delete(0, value.length() - 32768);
        }
        synchronized String text() { return value.toString().trim(); }
    }

    public static final class Result {
        public final int code;
        public final String output;
        Result(int code, String output) { this.code = code; this.output = output; }
    }
}
