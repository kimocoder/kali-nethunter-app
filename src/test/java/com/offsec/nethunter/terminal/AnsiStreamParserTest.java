package com.offsec.nethunter.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/**
 * The escape-sequence boundary scanner behind the terminal screen. The bug it
 * pins: the chroot bash prompt (and our own launcher commands) send an OSC-0
 * window-title set — \u001B]0;root@kali ... BEL — which used to render as the
 * literal text "]0;root@kali ...". Sequences may also split across PTY read
 * chunks at any byte, including mid-terminator.
 */
public class AnsiStreamParserTest {

    private final StringBuilder text = new StringBuilder();
    private final List<String> csi = new ArrayList<>();
    private final List<String> osc = new ArrayList<>();
    private AnsiStreamParser parser;

    @Before public void setUp() {
        text.setLength(0); csi.clear(); osc.clear();
        parser = new AnsiStreamParser(new AnsiStreamParser.Sink() {
            @Override public void text(String run) { text.append(run); }
            @Override public void csi(String params, char finalByte) { csi.add(params + finalByte); }
            @Override public void osc(String payload) { osc.add(payload); }
        });
    }

    @Test public void oscTitleSetIsConsumedNotRendered() {
        parser.feed("\u001B]0;root@kali: ~\u0007root@kali:~# ");
        assertEquals("root@kali:~# ", text.toString());
        assertEquals(Arrays.asList("0;root@kali: ~"), osc);
    }

    @Test public void colorCodesBecomeSgrNotText() {
        parser.feed("\u001B[1;31merror\u001B[0m ok");
        assertEquals("error ok", text.toString());
        assertEquals(Arrays.asList("1;31m", "0m"), csi);
    }

    /** Critical: a title sequence split across two reads must not leak the remainder. */
    @Test public void oscSplitAcrossTwoChunksNeverLeaksTheRemainder() {
        parser.feed("\u001B]0;root@ka");
        assertEquals("", text.toString());
        parser.feed("li: ~\u0007$ ");
        assertEquals("$ ", text.toString());
        assertEquals(Arrays.asList("0;root@kali: ~"), osc);
    }

    @Test public void csiSplitAcrossTwoChunksNeverLeaksTheRemainder() {
        parser.feed("red? \u001B[1;3");
        assertEquals("red? ", text.toString());
        parser.feed("1mred\u001B[0m");
        assertEquals("red? red", text.toString());
        assertEquals(Arrays.asList("1;31m", "0m"), csi);
    }

    @Test public void loneTrailingEscCarriesIntoTheNextChunk() {
        parser.feed("done\u001B");
        assertEquals("done", text.toString());
        parser.feed("[32mgreen");
        assertEquals("donegreen", text.toString());
        assertEquals(Arrays.asList("32m"), csi);
    }

    /** ST (ESC backslash) arrives as two separate reads after a title opened with OSC. */
    @Test public void stTerminatorSplitBetweenChunks() {
        parser.feed("\u001B]0;title");
        assertEquals("", text.toString());
        parser.feed("\u001B");
        assertEquals("", text.toString());
        parser.feed("\\done");
        assertEquals("done", text.toString());
        assertEquals(Arrays.asList("0;title"), osc);
    }

    /** A full colored root@kali prompt dribbling in one character per read. */
    @Test public void promptWithTitleAndColorsInOneCharChunks() {
        String whole = "\u001B]0;root@kali\u0007\u001B[1;32mroot@kali\u001B[0m:\u001B[1;34m~\u001B[0m# ls\n";
        for (int i = 0; i < whole.length(); i++) parser.feed(whole.substring(i, i + 1));
        assertEquals("root@kali:~# ls\n", text.toString());
        assertEquals(1, osc.size());
        assertEquals(4, csi.size());
        assertFalse(text.toString().contains("]0;"));
        assertFalse(text.toString().contains("1;32"));
    }

    @Test public void twoByteFeEscapesAreConsumed() {
        parser.feed("\u001Bc\u001BMrisk");
        assertEquals("risk", text.toString());
    }

    @Test public void charsetDesignatorIsConsumed() {
        parser.feed("\u001B(Bplain");
        assertEquals("plain", text.toString());
    }

    /** A bare ESC inside a string sequence ends it defensively; the body never renders. */
    @Test public void bareEscInsideOscDoesNotLeakTheTitleBody() {
        parser.feed("\u001B]0;a\u001Bb ok");
        assertFalse(text.toString().contains("]0;"));
        assertTrue(text.toString().endsWith("ok"));
    }

    @Test public void resetDropsTheStalePartialSequence() {
        parser.feed("\u001B]0;stale");
        parser.reset();
        parser.feed("clean");
        assertEquals("clean", text.toString());
        assertEquals(0, osc.size());
    }
}
