package com.offsec.nethunter.wifi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** Scan output and saved captures feed these builders as untrusted input. */
public class WifiCommandsTest {

    @Test
    public void quoteEscapesEmbeddedQuotes() {
        assertEquals("'it'\\''s'", WifiCommands.quote("it's"));
        assertEquals("''", WifiCommands.quote(""));
    }

    @Test
    public void quoteRejectsNullAndNulBytes() {
        try {
            WifiCommands.quote(null);
            fail("null must not become a shell argument");
        } catch (IllegalArgumentException expected) { }
        try {
            WifiCommands.quote("cap\0.hc26");
            fail("NUL bytes must not pass through");
        } catch (IllegalArgumentException expected) { }
    }

    @Test
    public void macNormalizesAndRejectsAnythingElse() {
        assertEquals("AA:BB:CC:DD:EE:01", WifiCommands.mac(" aa:bb:cc:dd:ee:01 "));
        for (String bad : new String[]{"(not associated) ", "AA:BB:CC:DD:EE", "'; reboot; '", null}) {
            try {
                WifiCommands.mac(bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) { }
        }
    }

    @Test
    public void ifaceRejectsShellMetacharacters() {
        assertEquals("wlan1", WifiCommands.iface("wlan1"));
        for (String bad : new String[]{"wlan1; id", "wlan $(id)", "-wlan", "", "aaaaaaaaaaaaaaaaaaaa"}) {
            try {
                WifiCommands.iface(bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) { }
        }
    }

    @Test
    public void channelAndDurationBoundaries() {
        assertEquals(1, WifiCommands.channel(1));
        assertEquals(233, WifiCommands.channel(233));   // 6 GHz extends past 165
        assertEquals(5, WifiCommands.duration(5));
        assertEquals(600, WifiCommands.duration(600));
        try { WifiCommands.channel(0); fail(); } catch (IllegalArgumentException expected) { }
        try { WifiCommands.duration(4); fail(); } catch (IllegalArgumentException expected) { }
    }

    @Test
    public void deauthQuotesArgumentsAndKeepsBroadcastWildcardOptional() {
        String cmd = WifiCommands.deauth("wlan1", "aa:bb:cc:dd:ee:01", "11:22:33:44:55:66", 4);
        assertTrue(cmd.contains("-a 'AA:BB:CC:DD:EE:01'"));
        assertTrue(cmd.contains("-c '11:22:33:44:55:66'"));
        assertTrue(cmd.endsWith("'wlan1'"));
        assertTrue(WifiCommands.deauth("wlan1", "AA:BB:CC:DD:EE:01", "", 1).contains("--deauth 1"));
        try { WifiCommands.deauth("wlan1", "AA:BB:CC:DD:EE:01", null, 0); fail(); }
        catch (IllegalArgumentException expected) { }
        try { WifiCommands.deauth("wlan1", "AA:BB:CC:DD:EE:01", null, 65); fail(); }
        catch (IllegalArgumentException expected) { }
    }

    @Test
    public void pmkidCaptureRoundsSecondsUpToWholeMinutes() {
        String cmd = WifiCommands.pmkidCapture("wlan1", "/x/cap.hc26", "/x/f.bpf",
                "AA:BB:CC:DD:EE:01", "11:22:33:44:55:66", 2437, 61);
        assertTrue(cmd.contains("-f 2437"));
        assertTrue(cmd.contains("--tot=2"));
        assertTrue(cmd.contains("--nethunter-target='AA:BB:CC:DD:EE:01'"));
        assertTrue(cmd.contains("--disable_disassociation"));
        try {
            WifiCommands.pmkidCapture("wlan1", "/x/c", "/x/f", "AA:BB:CC:DD:EE:01",
                    "11:22:33:44:55:66", 1000, 60);
            fail("frequency below 2.4 GHz accepted");
        } catch (IllegalArgumentException expected) { }
    }

    @Test
    public void reportedChannelReadsAirodumpHintOrReturnsZero() {
        assertEquals(149, WifiCommands.reportedChannel("AP uses channel 149 (5745 MHz)"));
        assertEquals(0, WifiCommands.reportedChannel("no hints here"));
        assertEquals(0, WifiCommands.reportedChannel("AP uses channel 999"));
        assertFalse(WifiCommands.scan("wlan1", "/x/p").contains("--bssid"));
        assertTrue(WifiCommands.scan("wlan1", "/x/p").contains("--band abg"));
    }
}
