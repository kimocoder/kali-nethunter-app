package com.offsec.nethunter.command;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Reads REAL service state from the system so status rows never guess from a toggle's
 * position. Accepts the kaliservices check contract: a bare process name (the
 * CommandforCheckServiceStatus column, e.g. "sshd") runs the pgrep-style idiom, anything
 * with shell shape runs as a root command whose stdout lines "1"/"0" decide (the check-*
 * scripts' contract). Monitor wraps a check in debounced LiveData so a toggle can never
 * race a probe into publishing stale state.
 */
public final class ServiceProbe {

    private static final ConcurrentMap<String, Monitor> MONITORS = new ConcurrentHashMap<>();
    private static final int DEFAULT_TIMEOUT = 8;

    private ServiceProbe() { }

    /**
     * One reading; call from a worker thread only (it spawns root shells). Timeouts and
     * cancelled probes read as UNKNOWN, failed ones as ERROR.
     */
    public static ServiceStatus probe(String checkCommand) {
        return probe(checkCommand, DEFAULT_TIMEOUT);
    }

    public static ServiceStatus probe(String checkCommand, int timeoutSeconds) {
        RootCommand.context();
        String check = checkCommand == null ? "" : checkCommand.trim();
        if (check.isEmpty()) return ServiceStatus.UNKNOWN;
        boolean bare = check.matches("[A-Za-z0-9._+-]+");
        CommandResult result;
        if (bare) {
            String busybox = RootCommand.busybox();
            String ps = busybox.isEmpty() ? "ps" : OwnedProcess.quote(busybox) + " ps";
            result = RootCommand.runSync(timeoutSeconds,
                    ps + " | grep -v grep | grep -w -- " + OwnedProcess.quote(check));
        } else {
            result = RootCommand.runSync(timeoutSeconds, check);
        }
        if (result.timedOut || result.wasCancelled) return ServiceStatus.UNKNOWN;
        if (bare) {
            if (result.exitCode == 0) return ServiceStatus.ON;
            if (result.exitCode == 1) return ServiceStatus.OFF;
            return ServiceStatus.ERROR;
        }
        for (String line : result.stdout.split("\n")) {
            String text = line.trim();
            if (text.equals("1")) return ServiceStatus.ON;
            if (text.equals("0")) return ServiceStatus.OFF;
        }
        return ServiceStatus.ERROR;
    }

    /**
     * The kaliservices check contract, verbatim from the legacy executor: the user's
     * check string is grepped (-w) against the process list whatever its shape, so
     * "/usr/sbin/sshd" or "nginx: master" match a process line and are never executed.
     */
    public static ServiceStatus probeProcess(String processPattern) {
        RootCommand.context();
        String check = processPattern == null ? "" : processPattern.trim();
        if (check.isEmpty()) return ServiceStatus.UNKNOWN;
        String busybox = RootCommand.busybox();
        String ps = busybox.isEmpty() ? "ps -A" : OwnedProcess.quote(busybox) + " ps";
        CommandResult result = RootCommand.runSync(DEFAULT_TIMEOUT,
                ps + " | grep -v grep | grep -w -- " + OwnedProcess.quote(check));
        if (result.timedOut || result.wasCancelled) return ServiceStatus.UNKNOWN;
        if (result.exitCode == 0) return ServiceStatus.ON;
        if (result.exitCode == 1) return ServiceStatus.OFF;
        return ServiceStatus.ERROR;
    }

    /**
     * Whether anything is listening on the port; works with or without busybox because it
     * reads the kernel's own socket table. Optional — process checks are the default.
     */
    public static boolean portOpen(int port) {
        if (port < 1 || port > 65535) return false;
        CommandResult result = RootCommand.runSync(DEFAULT_TIMEOUT, "cat /proc/net/tcp /proc/net/tcp6 2>/dev/null");
        if (!result.isSuccess()) return false;
        String hex = String.format(Locale.ROOT, "%04X", port);   // /proc/net/tcp pads ports to 4 hex digits
        for (String line : result.stdout.split("\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 4 || !fields[1].endsWith(":" + hex)) continue;
            if (fields[3].equals("0A")) return true;    // TCP_LISTEN
        }
        return false;
    }

    /** Per-check-command monitor; the same check always shares one LiveData. */
    public static Monitor monitor(String checkCommand) {
        String key = checkCommand == null ? "" : checkCommand;
        Monitor existing = MONITORS.get(key);
        if (existing != null) return existing;
        Monitor created = new Monitor(key);
        existing = MONITORS.putIfAbsent(key, created);
        return existing != null ? existing : created;
    }

    /** Debounced LiveData for one check: bursts collapse, the newest request always wins. */
    public static final class Monitor {
        private final String check;
        private final MutableLiveData<ServiceStatus> live = new MutableLiveData<>(ServiceStatus.UNKNOWN);
        private int generation;            // guarded by this
        private int publishedGeneration;   // guarded by this
        private boolean pending;           // guarded by this

        private Monitor(String check) { this.check = check; }

        public LiveData<ServiceStatus> live() { return live; }

        /** Request a re-probe; repeated calls inside a burst run as one probe. */
        public void refresh() {
            synchronized (this) {
                generation++;
                if (pending) return;
                pending = true;
            }
            RootCommand.EXECUTOR.execute(() -> {
                // A newer refresh that arrived mid-probe gets one retry, then its own reading.
                for (int attempt = 0; attempt < 3; attempt++) {
                    int expected;
                    synchronized (this) {
                        expected = generation;
                        pending = false;
                        if (expected == publishedGeneration) return;
                    }
                    ServiceStatus status = probe(check);
                    synchronized (this) {
                        if (generation == expected) {
                            publishedGeneration = expected;
                            live.postValue(status);
                            return;
                        }
                    }
                }
            });
        }

        /**
         * Show a transition state (e.g. RUNNING while a start/stop command executes);
         * in-flight probe results are discarded so they cannot clobber it.
         */
        public void override(ServiceStatus status) {
            synchronized (this) { generation++; }
            live.postValue(status);
        }
    }
}
