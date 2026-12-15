package com.offsec.nethunter.command;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * A root process launched under a setsid supervisor with a verifiable lifetime: its whole group
 * is TERM-killed, given a grace period, then KILL-killed, and close() refuses to report success
 * until the group is actually gone. Extracted from the Wi-Fi module's ChrootRunner; the root
 * launcher, shell toolchain and stop script are plugged in per environment.
 */
public class OwnedProcess implements AutoCloseable {

    /** Console feed for owned output; invoked on the reader threads, never the main thread. */
    public interface LineListener {
        void line(String line);

        /** Stderr lines when the environment keeps the streams separate; merged ones never call this. */
        default void error(String line) { line(line); }
    }

    /** How owned processes become root processes in one environment (Android host or Kali chroot). */
    public interface Environment {
        /** Turn the finished supervisor script into a root process. */
        Process launch(String supervisorScript) throws IOException;

        /** The setsid invocation that starts the supervisor's shell, e.g. "exec setsid --wait /bin/bash -c". */
        String sessionLeader();

        /** The TERM-then-KILL group trap the supervisor installs; must fit this environment's shell and kill. */
        String stopTrap();

        /** Wrap the quoted command with this environment's deadline belt. */
        String timeoutWrap(String quotedCommand, int seconds);

        /** True when stderr is already folded into stdout (redirectErrorStream). */
        boolean mergedOutput();

        /** Directory the supervisor creates its pid/token dir under. Android hosts have no /tmp. */
        default String workBase() { return "/tmp"; }

        /** Run a bounded root script that must exit 0; throw IOException otherwise. */
        void runVerified(String script, int seconds) throws IOException;

        /** The bounded script that stops this token's group and verifies its death. */
        String stopScript(String directory, String token);

        String readerName();

        String notReadyMessage();

        String unconfirmedStopMessage(String cause);
    }

    /** Receives finished, ANSI/OSC-stripped lines from a stream. */
    interface LineSink { void line(String text); }

    // CSI sequences (colors, cursor moves) plus OSC strings such as the
    // window-title set \u001B]0;title BEL/ST; an OSC left unterminated is taken
    // to the end of the line, which the reader assembled from at least one read.
    static final Pattern ANSI = Pattern.compile("\\u001B\\[[0-?]*[ -/]*[@-~]"
            + "|\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\|\\u001B|$)");

    private final Environment env;
    private final LineListener listener;
    private final String token;
    private final String directory;
    private final LogBuffer stdout = new LogBuffer();
    private final LogBuffer stderr = new LogBuffer();
    private final CountDownLatch ready = new CountDownLatch(1);
    private final Process process;
    private final Thread reader;
    private final Thread errorReader;
    private final AtomicBoolean exitNotified = new AtomicBoolean();
    private volatile Integer commandResult;
    private volatile Runnable whenExited;
    private volatile boolean processExited;
    private boolean closed;

    public OwnedProcess(String command, int seconds, LineListener listener, String tokenPrefix,
                        Environment env) throws IOException {
        if (seconds < 1 || seconds > 3600) throw new IllegalArgumentException("Invalid process deadline");
        if (command == null || command.trim().isEmpty()) throw new IllegalArgumentException("No command");
        this.env = env;
        this.listener = listener;
        token = tokenPrefix + UUID.randomUUID();
        directory = env.workBase() + "/" + token;
        process = env.launch(supervisor(command, seconds, directory, token, env));
        reader = readLines(process.getInputStream(), this::accept, env.readerName(),
                () -> { processExited = true; notifyExit(); });
        errorReader = env.mergedOutput() ? null
                : readLines(process.getErrorStream(), this::acceptError, env.readerName() + "-error", null);
    }

    /** Single-quote a value for a POSIX shell; rejects values that cannot be quoted safely. */
    public static String quote(String value) {
        if (value == null || value.indexOf('\0') >= 0) throw new IllegalArgumentException("Invalid argument");
        return "'" + value.replace("'", "'\\''") + "'";
    }

    /** The supervisor outlives its command only long enough to TERM and then KILL its whole group. */
    public static String supervisor(String command, int seconds, String directory, String token,
                                    Environment env) {
        String stop = env.stopTrap();
        String body = "umask 077; mkdir -p " + quote(directory)
                + " || exit 1; echo $$ > " + quote(directory + "/pid")
                + "; trap " + quote(stop) + " TERM HUP INT; "
                + "printf '%s\\n' " + quote(token + ":ready") + "; "
                + env.timeoutWrap(quote(command), seconds) + "; code=$?; "
                + "printf '\\n%s%s\\n' " + quote(token + ":exit:") + " \"$code\"; " + stop;
        return env.sessionLeader() + " " + quote(body) + " " + quote(token);
    }

    public boolean running() { return exitCode(process) == null; }

    public String output() {
        return stdout.text().replaceAll("(?m)^" + Pattern.quote(token) + ":(?:ready|exit:[0-9]+)\\s*$", "").trim();
    }

    /** Stderr text when the environment separates the streams; always empty for merged ones. */
    public String errors() { return stderr.text(); }

    /** True when the supervisor reported the command's own exit code (rather than dying first). */
    public boolean exitedByItself() { return commandResult != null; }

    /**
     * Invoked at most once, on the stdout reader thread, when the supervisor's output ends — the
     * signal that a run finished without anyone stopping it. Callbacks run off the main thread.
     */
    public void onExit(Runnable callback) {
        whenExited = callback;
        if (processExited) notifyExit();
    }

    private void notifyExit() {
        Runnable callback = whenExited;
        if (callback != null && exitNotified.compareAndSet(false, true)) callback.run();
    }

    public int result() {
        Integer code = exitCode(process);
        if (code != null) {
            try { reader.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        return commandResult != null ? commandResult : (code == null ? -1 : code);
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        try {
            if (!ready.await(3, TimeUnit.SECONDS) && running()) {
                throw new IOException(env.notReadyMessage());
            }
            env.runVerified(env.stopScript(directory, token), 8);
            closed = true;
        } catch (IOException e) {
            throw new IOException(env.unconfirmedStopMessage(String.valueOf(e.getMessage())), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while stopping session processes", e);
        } finally {
            if (closed) process.destroy();
            try { reader.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (errorReader != null) {
                try { errorReader.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }

    private void accept(String text) {
        if (text.equals(token + ":ready")) {
            stdout.append(text);
            ready.countDown();
            return;
        }
        String exitMarker = token + ":exit:";
        int exitIdx = text.indexOf(exitMarker);
        if (exitIdx >= 0) {
            if (exitIdx > 0) {
                String prefix = text.substring(0, exitIdx);
                stdout.append(prefix);
                if (listener != null) listener.line(prefix);
            }
            stdout.append(text.substring(exitIdx));
            try { commandResult = Integer.parseInt(text.substring(exitIdx + exitMarker.length())); }
            catch (NumberFormatException ignored) { }
            return;
        }
        stdout.append(text);
        if (listener != null) listener.line(text);
    }

    private void acceptError(String text) {
        stderr.append(text);
        if (listener != null) listener.error(text);
    }

    /** Reads a process stream into finished lines, dropping ANSI/OSC sequences and absurd line lengths. */
    static Thread readLines(InputStream stream, LineSink sink, String name, Runnable atEnd) {
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                char[] chars = new char[2048];
                StringBuilder line = new StringBuilder();
                int count;
                while ((count = in.read(chars)) != -1) {
                    for (int i = 0; i < count; i++) {
                        char c = chars[i];
                        if (c == '\n' || c == '\r' || line.length() >= 4096) {
                            if (line.length() > 0) {
                                sink.line(strip(line.toString()));
                                line.setLength(0);
                            }
                        } else line.append(c);
                    }
                }
                if (line.length() > 0) sink.line(strip(line.toString()));
            } catch (IOException ignored) { }
            finally {
                if (atEnd != null) atEnd.run();
            }
        }, name);
        reader.setDaemon(true);
        reader.start();
        return reader;
    }

    public static String strip(String line) { return ANSI.matcher(line).replaceAll(""); }

    static Integer exitCode(Process process) {
        try { return process.exitValue(); } catch (IllegalThreadStateException ignored) { return null; }
    }

    /** Bounded process-output memory; the tail is what survives. */
    static final class LogBuffer {
        private final StringBuilder value = new StringBuilder();

        synchronized void append(String line) {
            value.append(line).append('\n');
            if (value.length() > 32768) value.delete(0, value.length() - 32768);
        }

        synchronized String text() { return value.toString().trim(); }
    }
}
