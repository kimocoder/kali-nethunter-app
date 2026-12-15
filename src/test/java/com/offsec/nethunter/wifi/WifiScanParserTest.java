package com.offsec.nethunter.wifi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/** Fixtures mirror the airodump-ng 1.7/1.8 CSV layout byte-for-byte: unquoted commas in
 *  ESSIDs, "(not associated)" stations, and the ID-length column as the ESSID byte count. */
public class WifiScanParserTest {

    private static String fixture() throws IOException {
        try (InputStream in = WifiScanParserTest.class.getResourceAsStream("/wifi/airodump_sample.csv")) {
            if (in == null) throw new IOException("missing fixture");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void parsesApTableIncludingCommaAndHiddenEssids() throws IOException {
        List<WifiNetwork> networks = WifiScanParser.parse(fixture());
        assertEquals(3, networks.size());
        // Sorted by signal, strongest first: -33, -70, -80.
        assertEquals("AA:BB:CC:DD:EE:01", networks.get(0).bssid);
        assertEquals("MyNet", networks.get(0).ssid);
        assertEquals(1, networks.get(0).channel);
        assertEquals(-33, networks.get(0).signal);
        assertEquals("WPA2 WPA CCMP PSK", networks.get(0).security);
        assertEquals(100, networks.get(0).beacons);
        assertEquals(2, networks.get(0).clients.size());
        assertTrue(networks.get(0).clients.contains("11:22:33:44:55:66"));

        // ESSID with an unquoted comma is rejoined and trimmed by the ID-length column.
        assertEquals("Comma, Net", networks.get(1).ssid);
        assertEquals(149, networks.get(1).channel);

        // Hidden network: ID-length 0 renders as an empty name but stays selectable.
        assertEquals("AA:BB:CC:DD:EE:03", networks.get(2).bssid);
        assertEquals("", networks.get(2).ssid);
        assertTrue(networks.get(2).clients.isEmpty());
    }

    @Test
    public void unassociatedStationsNeverCountAsClients() throws IOException {
        List<WifiNetwork> networks = WifiScanParser.parse(fixture());
        int total = 0;
        for (WifiNetwork network : networks) total += network.clients.size();
        assertEquals(2, total);
    }

    @Test
    public void tornAndGarbageInputNeverThrows() {
        assertTrue(WifiScanParser.parse("").isEmpty());
        assertTrue(WifiScanParser.parse("BSSID, First time seen, Last time seen\n").isEmpty());
        // A half-written data line (fewer columns) is dropped, not fatal.
        assertTrue(WifiScanParser.parse("AA:BB:CC:DD:EE:01, 2026-12-14 12:00:00, 2026\n").isEmpty());
    }

    @Test
    public void mergeKeepsTheLatestObservationAndRegroupsClients() {
        WifiNetwork ap = new WifiNetwork("AA:BB:CC:DD:EE:01", "MyNet", 1, -50, "WPA2 CCMP", 10,
                Collections.singletonList("11:22:33:44:55:66"));
        WifiNetwork stale = new WifiNetwork("AA:BB:CC:DD:EE:09", "Old", 6, -90, "OPN", 1,
                Collections.<String>emptyList());
        WifiNetwork updated = new WifiNetwork("AA:BB:CC:DD:EE:01", "MyNet", 1, -40, "WPA2 CCMP", 20,
                Collections.singletonList("22:33:44:55:66:77"));

        List<WifiNetwork> merged = WifiScanParser.merge(java.util.Arrays.asList(ap, stale),
                Collections.singletonList(updated));
        assertEquals(2, merged.size());
        assertEquals(-40, merged.get(0).signal);          // latest wins and re-sorts first
        assertEquals(2, merged.get(0).clients.size());    // clients are retained across snapshots
        assertTrue(merged.get(0).clients.contains("11:22:33:44:55:66"));
        assertTrue(merged.get(0).clients.contains("22:33:44:55:66:77"));
    }
}
