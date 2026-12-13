package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.test.Harness;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Regression net for the drawer-header screenshot review: the white block, the
 * floating info circle, and the doubled settings gear.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class DrawerHeaderDefectsTest {

    private static String resFile(String... parts) throws IOException {
        File f = Harness.moduleRoot();
        for (String part : parts) f = new File(f, part);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * The brand block must be the same dark canvas in both modes: in day the
     * header used to take system_bg (#F4F6F8) and the white-only wordmark asset
     * turned the whole header into a white block. The token is mode-blind by law
     * (like system_status_*), so both configs must resolve the identical color.
     */
    @Test
    public void headerBackgroundIsTheSameDarkCanvasInDay() {
        Context c = ApplicationProvider.getApplicationContext();
        assertEquals(0xFF10131A, c.getResources().getColor(R.color.system_drawer_header_bg, c.getTheme()));
        assertEquals(0xFFE0E0E0, c.getResources().getColor(R.color.system_drawer_header_fg, c.getTheme()));
    }

    @Test
    @Config(qualifiers = Harness.Q_PHONE_NIGHT)
    public void headerBackgroundIsTheSameDarkCanvasInNight() {
        Context c = ApplicationProvider.getApplicationContext();
        assertEquals(0xFF10131A, c.getResources().getColor(R.color.system_drawer_header_bg, c.getTheme()));
        assertEquals(0xFFE0E0E0, c.getResources().getColor(R.color.system_drawer_header_fg, c.getTheme()));
    }

    /** Both twins paint the pinned canvas and keep the version-stamp ids. */
    @Test
    public void headerTwinsPinTheCanvasAndKeepTheVersionStamps() throws IOException {
        for (String dir : new String[] {"layout", "layout-watch"}) {
            String xml = resFile("res", dir, "sidenav_header.xml");
            assertTrue(dir + ": root must paint the mode-blind brand canvas",
                    xml.contains("@color/system_drawer_header_bg"));
            assertTrue(dir + ": version stamp ids are code-bound",
                    xml.contains("@+id/buildinfo1") && xml.contains("@+id/buildinfo2"));
        }
    }

    /**
     * The floating teal FAB was drawer chrome (and hidden on watch, where its
     * license dialog was therefore unreachable); the license trigger rides the
     * version stamp in AppNavHomeActivity now. No info_fab may come back.
     */
    @Test
    public void noFloatingButtonFloatsInTheDrawerChrome() throws IOException {
        for (String dir : new String[] {"layout", "layout-watch"}) {
            String xml = resFile("res", dir, "sidenav_header.xml");
            assertFalse(dir + ": FloatingActionButton removed from the header",
                    xml.contains("floatingactionbutton"));
            assertFalse(dir + ": info_fab id removed with it",
                    xml.contains("info_fab"));
        }
    }

    /**
     * The drawer listed the settings gear twice (Settings + Kali Services). The
     * gear belongs to Settings; Kali Services got its own server-rack glyph.
     */
    @Test
    public void settingsGearIsTheOnlyGearInTheDrawer() throws IOException {
        String menu = resFile("res", "menu", "sidebar.xml");
        assertEquals("gear drawable may back exactly one drawer item",
                1, menu.split("ic_action_settings_applications", -1).length - 1);
        assertTrue("kaliservices keeps its own icon",
                menu.contains("ic_action_services"));
    }
}
