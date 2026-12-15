package com.offsec.nethunter.wifi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;

public class PmkidCapturePlanTest {

    private static WifiSessionRequest request(String bssid) {
        return new WifiSessionRequest(WifiSessionRequest.Mode.PMKID_CAPTURE, "wlan1", bssid,
                "", "", 1, 60, false);
    }

    @Test
    public void frequencyComesFromTheVerifiedChannelLine() throws IOException {
        assertEquals(2437, PmkidCapturePlan.frequencyFromInfo("ch 1: channel 6 (2437 MHz)", 6));
        // The regex matches first, so a mismatching channel must still be rejected:
        try {
            PmkidCapturePlan.frequencyFromInfo("channel 11 (2462 MHz)", 6);
            fail("mismatched channel accepted");
        } catch (IOException expected) { }
        try {
            PmkidCapturePlan.frequencyFromInfo("no channel info", 6);
            fail("missing channel info accepted");
        } catch (IOException expected) { }
    }

    @Test
    public void synthesizedClientIsLocalUnicastAndNeverTheAp() {
        String bssid = "AA:BB:CC:DD:EE:01";
        PmkidCapturePlan plan = new PmkidCapturePlan(request(bssid), "wlan1",
                "/x/cap.hc26", "/x/f.bpf", 2437);
        int first = Integer.parseInt(plan.client.substring(0, 2), 16);
        assertEquals("locally administered unicast", 2, first & 3);
        assertNotEquals(plan.bssid, plan.client);
    }

    @Test
    public void distinctCaptureAndFilterFilesAreRequired() {
        try {
            new PmkidCapturePlan(request("AA:BB:CC:DD:EE:01"), "wlan1",
                    "/x/same", "/x/same", 2437);
            fail("identical capture/filter accepted");
        } catch (IllegalArgumentException expected) { }
        try {
            new PmkidCapturePlan(request("AA:BB:CC:DD:EE:01"), "wlan1", "/x/cap", "", 2437);
            fail("empty filter accepted");
        } catch (IllegalArgumentException expected) { }
    }

    @Test
    public void filterCompileIsFailClosedAndCaptureCarriesTheGuardFlags() {
        PmkidCapturePlan plan = new PmkidCapturePlan(request("AA:BB:CC:DD:EE:01"), "wlan1",
                "/x/cap.hc26", "/x/f.bpf", 2437);
        String filter = plan.compileFilterCommand();
        assertTrue(filter.contains("--bpfc="));
        assertTrue(filter.contains("wlan addr2 AA:BB:CC:DD:EE:01"));
        assertTrue(filter.endsWith("&& test -s '/x/f.bpf'"));   // refuses to continue with an empty filter
        String capture = plan.captureCommand();
        assertTrue(capture.contains("--nethunter-target='AA:BB:CC:DD:EE:01'"));
        assertTrue(capture.contains("--disable_disassociation"));
    }

    @Test
    public void multicastBssidIsRejectedAtRequestConstruction() {
        try {
            request("01:00:5E:00:00:FB");   // IPv6 multicast: never a real AP
            fail("multicast BSSID accepted");
        } catch (IllegalArgumentException expected) { }
        // The same gate lives on the network model the dialog reads (fix for the crash
        // when a torn CSV row produced a broadcast-looking BSSID).
        WifiNetwork multicast = new WifiNetwork("FF:FF:FF:FF:FF:FF", "x", 1, -40, "WPA2 CCMP PSK", 1,
                java.util.Collections.<String>emptyList());
        assertFalse(multicast.supportsPmkidCapture());
        WifiNetwork unicast = new WifiNetwork("AA:BB:CC:DD:EE:01", "x", 1, -40, "WPA2 CCMP PSK", 1,
                java.util.Collections.<String>emptyList());
        assertTrue(unicast.supportsPmkidCapture());
        WifiNetwork wpa3Only = new WifiNetwork("AA:BB:CC:DD:EE:02", "x", 1, -40, "WPA3 CCMP SAE", 1,
                java.util.Collections.<String>emptyList());
        assertFalse(wpa3Only.supportsPmkidCapture());   // SAE-only: no PMKID material to grab
    }
}
