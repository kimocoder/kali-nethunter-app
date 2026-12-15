package com.offsec.nethunter.command;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.offsec.nethunter.components.TechConsoleBuffer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Ring buffer a console binds to: capped memory, thread-safe appends from command readers,
 * and LiveData notifications rate-limited like WifiSessionState.log() so chatty tools do not
 * flood the main thread. Pass the buffer itself to RootCommand.run() as the line listener.
 *
 * Also implements the components' TechConsoleBuffer contract, so a TechConsoleView can
 * attachTo(this) directly: it snapshots on attach and then receives every line (batched
 * onto the main thread at most every 250 ms — lines are never dropped, only batched).
 */
public final class CommandConsoleBuffer implements OwnedProcess.LineListener, TechConsoleBuffer {

    public static final int MAX_LINES = 500;
    public static final int MAX_CHARS = 16 * 1024;
    private static final long PUBLISH_INTERVAL_NS = 500_000_000L;
    private static final int LINE_LIMIT = 1024;
    private static final long LISTENER_BATCH_MS = 250L;

    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final MutableLiveData<List<String>> live = new MutableLiveData<>(Collections.<String>emptyList());
    private int chars;
    private long lastPublishNs;

    private final CopyOnWriteArrayList<Listener> consoleListeners = new CopyOnWriteArrayList<>();
    private final ArrayDeque<String> pendingNotify = new ArrayDeque<>();
    private boolean notifyScheduled;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public void line(String text) { append(text); }

    @Override public void error(String text) { append(text); }

    /** Any thread; reader threads included. */
    public synchronized void append(String text) {
        if (text == null || text.isEmpty()) return;
        if (text.length() > LINE_LIMIT) text = text.substring(0, LINE_LIMIT);
        lines.addLast(text);
        pendingNotify.addLast(text);
        chars += text.length() + 1;
        while (lines.size() > MAX_LINES || chars > MAX_CHARS) {
            if (lines.isEmpty()) break;
            chars -= lines.removeFirst().length() + 1;
        }
        long now = System.nanoTime();
        if (now - lastPublishNs > PUBLISH_INTERVAL_NS) {
            lastPublishNs = now;
            publish();
        }
        scheduleNotify(false);
    }

    public synchronized void clear() {
        lines.clear();
        chars = 0;
        publish();
        pendingNotify.clear();
        main.post(() -> {
            for (Listener l : consoleListeners) l.onConsoleCleared();
        });
    }

    /** Publish pending lines now, bypassing the rate limit; call when a command finishes. */
    public synchronized void flush() {
        lastPublishNs = 0;
        publish();
        scheduleNotify(true);
    }

    public synchronized List<String> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(lines));
    }

    public LiveData<List<String>> live() { return live; }

    /** TechConsoleBuffer contract: snapshot is the same ring the LiveData publishes. */
    @Override public List<String> currentLines() {
        return snapshot();
    }

    @Override public void addConsoleListener(Listener listener) {
        // TechConsoleView registers in attachTo() and again in onAttachedToWindow();
        // a duplicate registration would render every line twice.
        if (listener != null && !consoleListeners.contains(listener)) consoleListeners.add(listener);
    }

    @Override public void removeConsoleListener(Listener listener) {
        if (listener != null) consoleListeners.remove(listener);
    }

    private void scheduleNotify(boolean immediate) {
        if (consoleListeners.isEmpty()) {
            pendingNotify.clear();
            return;
        }
        if (notifyScheduled && !immediate) return;
        notifyScheduled = true;
        Runnable drain = () -> {
            List<String> batch;
            synchronized (this) {
                batch = new ArrayList<>(pendingNotify);
                pendingNotify.clear();
                notifyScheduled = false;
            }
            for (String line : batch) {
                for (Listener l : consoleListeners) l.onConsoleLine(line);
            }
        };
        if (immediate) main.post(drain);
        else main.postDelayed(drain, LISTENER_BATCH_MS);
    }

    private void publish() { live.postValue(new ArrayList<>(lines)); }
}
