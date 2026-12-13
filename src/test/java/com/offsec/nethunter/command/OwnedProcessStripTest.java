package com.offsec.nethunter.command;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * The console path (OwnedProcess reader -> CommandConsoleBuffer) assembles
 * whole lines before stripping, so split reads are already re-joined; what
 * mattered was teaching the pattern OSC strings — the window-title set
 * \u001B]0;title BEL that chroot tools echo — not just CSI colors.
 */
public class OwnedProcessStripTest {

    @Test public void csiColorsStillStripped() {
        assertEquals("red", OwnedProcess.strip("\u001B[31mred\u001B[0m"));
    }

    @Test public void oscWindowTitleWithBelTerminatorStripped() {
        assertEquals("root@kali:~# ls",
                OwnedProcess.strip("\u001B]0;root@kali: ~\u0007root@kali:~# ls"));
    }

    @Test public void oscWindowTitleWithStTerminatorStripped() {
        assertEquals("ok", OwnedProcess.strip("\u001B]0;t\u001B\\ok"));
    }

    @Test public void unterminatedOscStrippedToLineEnd() {
        assertEquals("", OwnedProcess.strip("\u001B]0;title"));
    }

    @Test public void plainLinesUntouched() {
        assertEquals("nothing [6;37m here", OwnedProcess.strip("nothing [6;37m here"));
    }
}
