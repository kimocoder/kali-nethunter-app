package com.offsec.nethunter.command;

import com.offsec.nethunter.R;

import java.util.regex.Pattern;

/** Immutable outcome of one command; safe to hand to screens and to log. */
public final class CommandResult {

    public final int exitCode;
    public final String stdout;
    public final String stderr;
    public final long durationMs;
    /** The command as it may appear in logs and consoles: secrets masked, length capped. */
    public final String command;
    public final boolean wasCancelled;
    public final boolean timedOut;

    private static final Pattern SECRET = Pattern.compile("(?i)(password|passwd|pass|psk|secret|token|key)=\"?([^\\s'\"]+)\"?");
    private static final int COMMAND_LOG_LIMIT = 80;
    private static final int STDERR_TAIL_LIMIT = 160;

    CommandResult(int exitCode, String stdout, String stderr, long durationMs, String command,
                  boolean wasCancelled, boolean timedOut) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? "" : stdout;
        this.stderr = stderr == null ? "" : stderr;
        this.durationMs = durationMs;
        this.command = command == null ? "" : command;
        this.wasCancelled = wasCancelled;
        this.timedOut = timedOut;
    }

    public boolean isSuccess() { return exitCode == 0 && !wasCancelled && !timedOut; }

    /** One line for a status row or a console: what failed, plus the stderr tail when there is one. */
    public String describeFailure() {
        if (wasCancelled) return RootCommand.string(R.string.nh_cmd_cancelled, durationMs);
        if (timedOut) return RootCommand.string(R.string.nh_cmd_timed_out, durationMs);
        String tail = stderrTail();
        if (tail.isEmpty()) return RootCommand.string(R.string.nh_cmd_failed, exitCode);
        return RootCommand.string(R.string.nh_cmd_failed_with_output, exitCode, tail);
    }

    /** Last stderr content as one squeezed line; empty when stderr has nothing usable. */
    public String stderrTail() {
        String text = stderr.trim();
        if (text.isEmpty()) return "";
        text = text.substring(text.lastIndexOf('\n') + 1).trim();
        if (text.isEmpty()) return "";
        if (text.length() > STDERR_TAIL_LIMIT) text = "..." + text.substring(text.length() - STDERR_TAIL_LIMIT);
        return text;
    }

    /** Mask secret-looking assignments and cap the length so logs stay safe and readable. */
    public static String redact(String command) {
        if (command == null || command.isEmpty()) return "";
        String text = SECRET.matcher(command).replaceAll("$1=...");
        if (text.length() > COMMAND_LOG_LIMIT) text = text.substring(0, COMMAND_LOG_LIMIT - 3) + "...";
        return text.replace('\n', ' ');
    }
}
