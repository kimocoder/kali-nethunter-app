package com.offsec.nethunter.command;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Ring buffer a console binds to: capped memory, thread-safe appends from command readers,
 * and LiveData notifications rate-limited like WifiSessionState.log() so chatty tools do not
 * flood the main thread. Pass the buffer itself to RootCommand.run() as the line listener.
 */
public final class CommandConsoleBuffer implements OwnedProcess.LineListener {

    public static final int MAX_LINES = 500;
    public static final int MAX_CHARS = 16 * 1024;
    private static final long PUBLISH_INTERVAL_NS = 500_000_000L;
    private static final int LINE_LIMIT = 1024;

    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final MutableLiveData<List<String>> live = new MutableLiveData<>(Collections.<String>emptyList());
    private int chars;
    private long lastPublishNs;

    @Override public void line(String text) { append(text); }

    @Override public void error(String text) { append(text); }

    /** Any thread; reader threads included. */
    public synchronized void append(String text) {
        if (text == null || text.isEmpty()) return;
        if (text.length() > LINE_LIMIT) text = text.substring(0, LINE_LIMIT);
        lines.addLast(text);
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
    }

    public synchronized void clear() {
        lines.clear();
        chars = 0;
        publish();
    }

    /** Publish pending lines now, bypassing the rate limit; call when a command finishes. */
    public synchronized void flush() {
        lastPublishNs = 0;
        publish();
    }

    public synchronized List<String> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(lines));
    }

    public LiveData<List<String>> live() { return live; }

    private void publish() { live.postValue(new ArrayList<>(lines)); }
}
