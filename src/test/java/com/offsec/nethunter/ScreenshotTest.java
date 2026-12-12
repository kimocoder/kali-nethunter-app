package com.offsec.nethunter;

import android.app.Activity;

import androidx.fragment.app.Fragment;
import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.RecyclerViewData.KaliServicesData;
import com.offsec.nethunter.components.ComponentGalleryFragment;
import com.offsec.nethunter.test.Harness;
import com.offsec.nethunter.test.HostActivity;

import org.junit.AfterClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.Supplier;

/**
 * The vision-model input: every major screen rendered with Robolectric native
 * graphics (real pixels through SwiftShader), one PNG per screen per config.
 *
 * Configs: day + night for every screen; de + ru for six representative
 * screens; sw600dp for five; one round-watch shot of WearHunter. Settling
 * drains the main looper while background probes fail fast against the su
 * stub, so rows and status text show the real post-probe state. The TSV
 * manifest Harness appends per shot folds into manifest.json for the vision
 * pass once the last shot has landed.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class ScreenshotTest {

    // ---------- shooter ----------

    private static void shoot(String screen, String config, Supplier<? extends Fragment> supplier) {
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class);
        Harness.seedPrefs(ApplicationProvider.getApplicationContext());
        Harness.stubBoundServices();
        HostActivity activity = controller.create().get();
        activity.getSupportFragmentManager().beginTransaction()
                .replace(HostActivity.CONTAINER_ID, supplier.get())
                .commitNow();
        controller.start().resume().visible();
        settle(screen);
        Activity captured = controller.get();
        Harness.capture(captured, screen, config);
        controller.pause().stop().destroy();
        Harness.settle(150);
    }

    private static void settle(String screen) {
        if ("kaliservices".equals(screen)) {
            // The list re-probes every service on attach; wait for it to land.
            Harness.settleUntil(5000, () -> Boolean.FALSE.equals(
                    KaliServicesData.getInstance().isProbing().getValue()));
            Harness.settle(400);
        } else {
            Harness.settle(1600);
        }
    }

    private static Supplier<Fragment> duckConvert() {
        return () -> {
            try {
                File in = File.createTempFile("nh-ducky", ".txt");
                Files.write(in.toPath(), "DELAY 1000\nSTRING hello\n".getBytes(StandardCharsets.UTF_8));
                return DuckHunterConvertFragment.newInstance(in.getAbsolutePath());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    private static Supplier<Fragment> duckPreview() {
        return () -> {
            try {
                File in = File.createTempFile("nh-ducky", ".txt");
                Files.write(in.toPath(), "DELAY 1000\nSTRING hello\n".getBytes(StandardCharsets.UTF_8));
                File out = File.createTempFile("nh-ducky-out", ".txt");
                return DuckHunterPreviewFragment.newInstance(in.getAbsolutePath(), out.getAbsolutePath());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    // ---------- home / services / commands ----------

    @Test public void nethunter_day() { shoot("nethunter", "day", () -> NetHunterFragment.newInstance(R.id.nethunter_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nethunter_night() { shoot("nethunter", "night", () -> NetHunterFragment.newInstance(R.id.nethunter_item)); }

    @Test public void kaliservices_day() { shoot("kaliservices", "day", () -> KaliServicesFragment.newInstance(R.id.kaliservices_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void kaliservices_night() { shoot("kaliservices", "night", () -> KaliServicesFragment.newInstance(R.id.kaliservices_item)); }

    @Test public void customcommands_day() { shoot("customcommands", "day", () -> CustomCommandsFragment.newInstance(R.id.custom_commands_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void customcommands_night() { shoot("customcommands", "night", () -> CustomCommandsFragment.newInstance(R.id.custom_commands_item)); }

    @Test public void chrootmanager_day() { shoot("chrootmanager", "day", () -> ChrootManagerFragment.newInstance(0)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void chrootmanager_night() { shoot("chrootmanager", "night", () -> ChrootManagerFragment.newInstance(0)); }

    // ---------- KeX / VNC, macchanger, settings, kernel, modules ----------

    @Test public void vnc_day() { shoot("vnc", "day", () -> VNCFragment.newInstance(R.id.vnc_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void vnc_night() { shoot("vnc", "night", () -> VNCFragment.newInstance(R.id.vnc_item)); }

    @Test public void macchanger_day() { shoot("macchanger", "day", () -> MacchangerFragment.newInstance(R.id.macchanger_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void macchanger_night() { shoot("macchanger", "night", () -> MacchangerFragment.newInstance(R.id.macchanger_item)); }

    @Test public void settings_day() { shoot("settings", "day", () -> SettingsFragment.newInstance(R.id.settings_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void settings_night() { shoot("settings", "night", () -> SettingsFragment.newInstance(R.id.settings_item)); }

    @Test public void kernel_day() { shoot("kernel", "day", () -> KernelFragment.newInstance(R.id.kernel_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void kernel_night() { shoot("kernel", "night", () -> KernelFragment.newInstance(R.id.kernel_item)); }

    @Test public void modules_day() { shoot("modules", "day", () -> ModulesFragment.newInstance(R.id.modules_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void modules_night() { shoot("modules", "night", () -> ModulesFragment.newInstance(R.id.modules_item)); }

    @Test public void gallery_day() { shoot("gallery", "day", () -> ComponentGalleryFragment.newInstance(R.id.component_gallery_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void gallery_night() { shoot("gallery", "night", () -> ComponentGalleryFragment.newInstance(R.id.component_gallery_item)); }

    // ---------- HID host + payload tabs ----------

    @Test public void hid_day() { shoot("hid", "day", () -> HidFragment.newInstance(R.id.hid_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void hid_night() { shoot("hid", "night", () -> HidFragment.newInstance(R.id.hid_item)); }

    @Test public void hid_powersploit_day() { shoot("hid_powersploit", "day", HidPowerSploitFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void hid_powersploit_night() { shoot("hid_powersploit", "night", HidPowerSploitFragment::new); }

    @Test public void hid_windowscmd_day() { shoot("hid_windowscmd", "day", HidWindowsCmdFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void hid_windowscmd_night() { shoot("hid_windowscmd", "night", HidWindowsCmdFragment::new); }

    @Test public void hid_powershellhttp_day() { shoot("hid_powershellhttp", "day", HidPowershellHttpFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void hid_powershellhttp_night() { shoot("hid_powershellhttp", "night", HidPowershellHttpFragment::new); }

    // ---------- DuckHunter + tabs ----------

    @Test public void duckhunter_day() { shoot("duckhunter", "day", () -> DuckHunterFragment.newInstance(R.id.duckhunter_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void duckhunter_night() { shoot("duckhunter", "night", () -> DuckHunterFragment.newInstance(R.id.duckhunter_item)); }

    @Test public void duck_convert_day() { shoot("duck_convert", "day", duckConvert()); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void duck_convert_night() { shoot("duck_convert", "night", duckConvert()); }

    @Test public void duck_preview_day() { shoot("duck_preview", "day", duckPreview()); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void duck_preview_night() { shoot("duck_preview", "night", duckPreview()); }

    @Test public void bt_ducky_day() { shoot("bt_ducky", "day", BtDuckyFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_ducky_night() { shoot("bt_ducky", "night", BtDuckyFragment::new); }

    // ---------- BadUSB, BT host + tabs ----------

    @Test public void badusb_day() { shoot("badusb", "day", () -> BadusbFragment.newInstance(R.id.badusb_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void badusb_night() { shoot("badusb", "night", () -> BadusbFragment.newInstance(R.id.badusb_item)); }

    @Test public void bt_day() { shoot("bt", "day", () -> BTFragment.newInstance(R.id.bt_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_night() { shoot("bt", "night", () -> BTFragment.newInstance(R.id.bt_item)); }

    @Test public void bt_main_day() { shoot("bt_main", "day", BTMainFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_main_night() { shoot("bt_main", "night", BTMainFragment::new); }

    @Test public void bt_tools_day() { shoot("bt_tools", "day", BTToolsFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_tools_night() { shoot("bt_tools", "night", BTToolsFragment::new); }

    @Test public void bt_spoof_day() { shoot("bt_spoof", "day", BTSpoofFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_spoof_night() { shoot("bt_spoof", "night", BTSpoofFragment::new); }

    @Test public void bt_carwhisperer_day() { shoot("bt_carwhisperer", "day", BTCarwhispererFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_carwhisperer_night() { shoot("bt_carwhisperer", "night", BTCarwhispererFragment::new); }

    @Test public void bt_badbt_day() { shoot("bt_badbt", "day", BTBadBtFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void bt_badbt_night() { shoot("bt_badbt", "night", BTBadBtFragment::new); }

    // ---------- CARsenal host + tabs ----------

    @Test public void carsenal_day() { shoot("carsenal", "day", () -> CARsenalFragment.newInstance(R.id.can_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_night() { shoot("carsenal", "night", () -> CARsenalFragment.newInstance(R.id.can_item)); }

    @Test public void carsenal_main_day() { shoot("carsenal_main", "day", CarsenalMainFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_main_night() { shoot("carsenal_main", "night", CarsenalMainFragment::new); }

    @Test public void carsenal_tools_day() { shoot("carsenal_tools", "day", CarsenalToolsFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_tools_night() { shoot("carsenal_tools", "night", CarsenalToolsFragment::new); }

    @Test public void carsenal_canusb_day() { shoot("carsenal_canusb", "day", CarsenalCanusbFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_canusb_night() { shoot("carsenal_canusb", "night", CarsenalCanusbFragment::new); }

    @Test public void carsenal_caribou_day() { shoot("carsenal_caribou", "day", CarsenalCaribouFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_caribou_night() { shoot("carsenal_caribou", "night", CarsenalCaribouFragment::new); }

    @Test public void carsenal_sim_day() { shoot("carsenal_sim", "day", CarsenalSimFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_sim_night() { shoot("carsenal_sim", "night", CarsenalSimFragment::new); }

    @Test public void carsenal_msf_day() { shoot("carsenal_msf", "day", CarsenalMsfFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void carsenal_msf_night() { shoot("carsenal_msf", "night", CarsenalMsfFragment::new); }

    // ---------- NFC host + tabs ----------

    @Test public void nfc_day() { shoot("nfc", "day", () -> NFCFragment.newInstance(R.id.nfc_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nfc_night() { shoot("nfc", "night", () -> NFCFragment.newInstance(R.id.nfc_item)); }

    @Test public void nfc_main_day() { shoot("nfc_main", "day", NFCMainFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nfc_main_night() { shoot("nfc_main", "night", NFCMainFragment::new); }

    @Test public void nfc_readwrite_day() { shoot("nfc_readwrite", "day", NFCReadWriteFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nfc_readwrite_night() { shoot("nfc_readwrite", "night", NFCReadWriteFragment::new); }

    @Test public void nfc_blockeditor_day() { shoot("nfc_blockeditor", "day", NFCBlockEditorFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nfc_blockeditor_night() { shoot("nfc_blockeditor", "night", NFCBlockEditorFragment::new); }

    @Test public void nfc_dumpviewer_day() { shoot("nfc_dumpviewer", "day", NFCDumpViewerFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nfc_dumpviewer_night() { shoot("nfc_dumpviewer", "night", NFCDumpViewerFragment::new); }

    @Test public void nfc_advanced_day() { shoot("nfc_advanced", "day", NFCAdvancedFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nfc_advanced_night() { shoot("nfc_advanced", "night", NFCAdvancedFragment::new); }

    // ---------- wifi-family tools ----------

    @Test public void wps_day() { shoot("wps", "day", () -> WPSFragment.newInstance(R.id.wps_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void wps_night() { shoot("wps", "night", () -> WPSFragment.newInstance(R.id.wps_item)); }

    @Test public void nmap_day() { shoot("nmap", "day", () -> NmapFragment.newInstance(R.id.nmap_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void nmap_night() { shoot("nmap", "night", () -> NmapFragment.newInstance(R.id.nmap_item)); }

    @Test public void searchsploit_day() { shoot("searchsploit", "day", () -> SearchSploitFragment.newInstance(R.id.searchsploit_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void searchsploit_night() { shoot("searchsploit", "night", () -> SearchSploitFragment.newInstance(R.id.searchsploit_item)); }

    @Test public void mpc_day() { shoot("mpc", "day", () -> MPCFragment.newInstance(R.id.mpc_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void mpc_night() { shoot("mpc", "night", () -> MPCFragment.newInstance(R.id.mpc_item)); }

    @Test public void set_day() { shoot("set", "day", () -> SETFragment.newInstance(R.id.set_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void set_night() { shoot("set", "night", () -> SETFragment.newInstance(R.id.set_item)); }

    @Test public void wifipumpkin_day() { shoot("wifipumpkin", "day", () -> WifipumpkinFragment.newInstance(R.id.wifipumpkin_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void wifipumpkin_night() { shoot("wifipumpkin", "night", () -> WifipumpkinFragment.newInstance(R.id.wifipumpkin_item)); }

    @Test public void eviltwin_day() { shoot("eviltwin", "day", EvilTwinFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void eviltwin_night() { shoot("eviltwin", "night", EvilTwinFragment::new); }

    @Test public void pineapple_day() { shoot("pineapple", "day", () -> PineappleFragment.newInstance(R.id.pineapple_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void pineapple_night() { shoot("pineapple", "night", () -> PineappleFragment.newInstance(R.id.pineapple_item)); }

    @Test public void gps_day() { shoot("gps", "day", () -> KaliGpsServiceFragment.newInstance(R.id.gps_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void gps_night() { shoot("gps", "night", () -> KaliGpsServiceFragment.newInstance(R.id.gps_item)); }

    @Test public void wifi_day() { shoot("wifi", "day", () -> WifiFragment.newInstance(R.id.wifi_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void wifi_night() { shoot("wifi", "night", () -> WifiFragment.newInstance(R.id.wifi_item)); }

    @Test public void wifi_log_day() { shoot("wifi_log", "day", WifiLogFragment::new); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void wifi_log_night() { shoot("wifi_log", "night", WifiLogFragment::new); }

    // ---------- USB arsenal / exfil, audio, wear, terminal ----------

    @Test public void usbarsenal_day() { shoot("usbarsenal", "day", () -> USBArsenalFragment.newInstance(R.id.usbarsenal_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void usbarsenal_night() { shoot("usbarsenal", "night", () -> USBArsenalFragment.newInstance(R.id.usbarsenal_item)); }

    @Test public void usbexfil_day() { shoot("usbexfil", "day", UsbExfiltrationFragment::newInstance); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void usbexfil_night() { shoot("usbexfil", "night", UsbExfiltrationFragment::newInstance); }

    @Test public void audio_day() { shoot("audio", "day", () -> AudioFragment.newInstance(R.id.audio_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void audio_night() { shoot("audio", "night", () -> AudioFragment.newInstance(R.id.audio_item)); }

    @Test public void wearhunter_day() { shoot("wearhunter", "day", () -> WearHunterFragment.newInstance(R.id.wearhunter_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void wearhunter_night() { shoot("wearhunter", "night", () -> WearHunterFragment.newInstance(R.id.wearhunter_item)); }

    @Test public void terminal_day() { shoot("terminal", "day", () -> TerminalFragment.newInstance(R.id.terminal_item)); }
    @Test @Config(qualifiers = Harness.Q_PHONE_NIGHT) public void terminal_night() { shoot("terminal", "night", () -> TerminalFragment.newInstance(R.id.terminal_item)); }

    // ---------- locales (de + ru, six representative screens) ----------

    @Test @Config(qualifiers = "de-" + Harness.Q_PHONE) public void nethunter_de() { shoot("nethunter", "de", () -> NetHunterFragment.newInstance(R.id.nethunter_item)); }
    @Test @Config(qualifiers = "ru-" + Harness.Q_PHONE) public void nethunter_ru() { shoot("nethunter", "ru", () -> NetHunterFragment.newInstance(R.id.nethunter_item)); }

    @Test @Config(qualifiers = "de-" + Harness.Q_PHONE) public void kaliservices_de() { shoot("kaliservices", "de", () -> KaliServicesFragment.newInstance(R.id.kaliservices_item)); }
    @Test @Config(qualifiers = "ru-" + Harness.Q_PHONE) public void kaliservices_ru() { shoot("kaliservices", "ru", () -> KaliServicesFragment.newInstance(R.id.kaliservices_item)); }

    @Test @Config(qualifiers = "de-" + Harness.Q_PHONE) public void vnc_de() { shoot("vnc", "de", () -> VNCFragment.newInstance(R.id.vnc_item)); }
    @Test @Config(qualifiers = "ru-" + Harness.Q_PHONE) public void vnc_ru() { shoot("vnc", "ru", () -> VNCFragment.newInstance(R.id.vnc_item)); }

    @Test @Config(qualifiers = "de-" + Harness.Q_PHONE) public void settings_de() { shoot("settings", "de", () -> SettingsFragment.newInstance(R.id.settings_item)); }
    @Test @Config(qualifiers = "ru-" + Harness.Q_PHONE) public void settings_ru() { shoot("settings", "ru", () -> SettingsFragment.newInstance(R.id.settings_item)); }

    @Test @Config(qualifiers = "de-" + Harness.Q_PHONE) public void wps_de() { shoot("wps", "de", () -> WPSFragment.newInstance(R.id.wps_item)); }
    @Test @Config(qualifiers = "ru-" + Harness.Q_PHONE) public void wps_ru() { shoot("wps", "ru", () -> WPSFragment.newInstance(R.id.wps_item)); }

    @Test @Config(qualifiers = "de-" + Harness.Q_PHONE) public void terminal_de() { shoot("terminal", "de", () -> TerminalFragment.newInstance(R.id.terminal_item)); }
    @Test @Config(qualifiers = "ru-" + Harness.Q_PHONE) public void terminal_ru() { shoot("terminal", "ru", () -> TerminalFragment.newInstance(R.id.terminal_item)); }

    // ---------- tablet (sw600dp, five screens) ----------

    @Test @Config(qualifiers = Harness.Q_TABLET) public void nethunter_sw600dp() { shoot("nethunter", "sw600dp", () -> NetHunterFragment.newInstance(R.id.nethunter_item)); }
    @Test @Config(qualifiers = Harness.Q_TABLET) public void kaliservices_sw600dp() { shoot("kaliservices", "sw600dp", () -> KaliServicesFragment.newInstance(R.id.kaliservices_item)); }
    @Test @Config(qualifiers = Harness.Q_TABLET) public void customcommands_sw600dp() { shoot("customcommands", "sw600dp", () -> CustomCommandsFragment.newInstance(R.id.custom_commands_item)); }
    @Test @Config(qualifiers = Harness.Q_TABLET) public void chrootmanager_sw600dp() { shoot("chrootmanager", "sw600dp", () -> ChrootManagerFragment.newInstance(0)); }
    @Test @Config(qualifiers = Harness.Q_TABLET) public void vnc_sw600dp() { shoot("vnc", "sw600dp", () -> VNCFragment.newInstance(R.id.vnc_item)); }

    // ---------- round watch (WearHunter is the wear-shaped screen) ----------

    @Test @Config(qualifiers = Harness.Q_WATCH) public void wearhunter_watch() { shoot("wearhunter", "watch", () -> WearHunterFragment.newInstance(R.id.wearhunter_item)); }

    // ---------- manifest fold ----------

    /**
     * The vision pass reads JSON: once the last shot lands, fold the run's
     * append-only TSV into manifest.json (name, screen, config, path, plus
     * the render sizes). TSV stays the crash-safe write-time log.
     */
    @AfterClass
    public static void writeJsonManifest() {
        try {
            Path tsv = Paths.get(Harness.MANIFEST_PATH);
            if (Files.notExists(tsv)) {
                return;
            }
            StringBuilder json = new StringBuilder("[\n");
            int entries = 0;
            for (String row : Files.readAllLines(tsv, StandardCharsets.UTF_8)) {
                if (row.isEmpty() || row.startsWith("#")) {
                    continue;
                }
                String[] cols = row.split("\t");
                if (cols.length < 4) {
                    continue;
                }
                if (entries > 0) {
                    json.append(",\n");
                }
                json.append("  {\"name\": \"").append(escape(cols[0]))
                        .append("\", \"screen\": \"").append(escape(cols[2]))
                        .append("\", \"config\": \"").append(escape(cols[3]))
                        .append("\", \"path\": \"").append(escape(cols[1]))
                        .append("\", \"scaled_px\": \"").append(escape(col(cols, 4)))
                        .append("\", \"render_px\": \"").append(escape(col(cols, 5)))
                        .append("\"}");
                entries++;
            }
            json.append("\n]\n");
            Files.write(Paths.get(Harness.SCREENSHOT_DIR, "manifest.json"),
                    json.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("manifest.json write failed", e);
        }
    }

    private static String col(String[] cols, int index) {
        return index < cols.length ? cols[index] : "";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
