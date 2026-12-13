package com.offsec.nethunter.command;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * TechConsoleView registers its listener in attachTo() and again in
 * onAttachedToWindow(); the buffer must hold one registration per listener,
 * or every line renders twice (the MAC changer screenshot showed every
 * "iface name mac" line duplicated back-to-back).
 */
@RunWith(RobolectricTestRunner.class)
public class CommandConsoleBufferTest {

    @Test
    public void duplicateListenerRegistrationDeliversEachLineOnce() {
        CommandConsoleBuffer buffer = new CommandConsoleBuffer();
        List<String> received = new ArrayList<>();
        com.offsec.nethunter.components.TechConsoleBuffer.Listener listener =
                new com.offsec.nethunter.components.TechConsoleBuffer.Listener() {
            @Override public void onConsoleLine(String line) { received.add(line); }
            @Override public void onConsoleCleared() { }
        };

        buffer.addConsoleListener(listener);   // attachTo()
        buffer.addConsoleListener(listener);   // onAttachedToWindow()
        buffer.line("alpha");
        buffer.line("bravo");
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS);

        assertEquals("each line must arrive exactly once",
                List.of("alpha", "bravo"), received);

        // Detach/re-attach (view recycling) still delivers: the pair of
        // register calls collapses to one, removal takes it away fully.
        buffer.removeConsoleListener(listener);
        buffer.removeConsoleListener(listener);
        buffer.line("gone");
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS);
        assertEquals("removed listener receives nothing", 2, received.size());

        buffer.addConsoleListener(listener);
        buffer.line("charlie");
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS);
        assertEquals(List.of("alpha", "bravo", "charlie"), received);
    }
}
