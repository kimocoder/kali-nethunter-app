package com.offsec.nethunter.components;

import java.util.List;

/**
 * Minimal buffer contract a console attaches to. Foundation B's
 * command.CommandConsoleBuffer (src/com/offsec/nethunter/command/) is expected
 * to implement this once it lands — or an adapter wraps it — so screens never
 * depend on LiveData types the components cannot verify. Kept listener-based
 * and main-thread-simple on purpose.
 */
public interface TechConsoleBuffer {

    /** Lines currently held, oldest first. */
    List<String> currentLines();

    void addConsoleListener(Listener listener);

    void removeConsoleListener(Listener listener);

    interface Listener {
        void onConsoleLine(String line);

        void onConsoleCleared();
    }
}
