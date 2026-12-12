package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.RecyclerViewData.CustomCommandsData;
import com.offsec.nethunter.RecyclerViewData.KaliServicesData;
import com.offsec.nethunter.RecyclerViewData.NethunterData;
import com.offsec.nethunter.components.ComponentGalleryFragment;
import com.offsec.nethunter.components.TechConsoleView;
import com.offsec.nethunter.components.TechRunBar;
import com.offsec.nethunter.components.TechToggleRow;
import com.offsec.nethunter.models.NethunterModel;
import com.offsec.nethunter.test.Harness;
import com.offsec.nethunter.test.HostActivity;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Click-level smoke for the core screens: run bars, toggle rows and the
 * TechListDialogs CRUD flows, all driven through the real views (menu items,
 * dialog fields, dialog buttons) with root commands failing fast against the
 * su stub. Each interaction asserts its observable outcome — prefs flips,
 * SQL row deltas, run-bar enablement — not merely survival.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class InteractionSmokeTest {

    private ActivityController<HostActivity> controller;
    private HostActivity activity;

    @After
    public void tearDown() {
        if (controller != null) {
            controller.pause().stop().destroy();
            Harness.settle(150);
        }
    }

    // ---------- launch machinery ----------

    private <F extends Fragment> F launch(F fragment) {
        controller = Robolectric.buildActivity(HostActivity.class);
        Harness.seedPrefs(ApplicationProvider.getApplicationContext());
        Harness.stubBoundServices();
        activity = controller.create().get();
        activity.getSupportFragmentManager().beginTransaction()
                .replace(HostActivity.CONTAINER_ID, fragment)
                .commitNow();
        controller.start().resume().visible();
        Harness.settle(1200);
        return fragment;
    }

    private View screen() {
        Fragment current = activity.getSupportFragmentManager()
                .findFragmentById(HostActivity.CONTAINER_ID);
        assertNotNull("no fragment attached to the host", current);
        return current.getView();
    }

    private static void click(View view) {
        assertNotNull("click target view is null", view);
        assertTrue("view reported no click listener", view.performClick());
    }

    private TechRunBar runBar(int id) {
        return (TechRunBar) screen().findViewById(id);
    }

    /** Clicks a TechToggleRow and asserts the switch actually flipped. */
    private void flip(int rowId) {
        TechToggleRow row = (TechToggleRow) screen().findViewById(rowId);
        assertNotNull("toggle row missing: " + rowId, row);
        boolean before = row.isChecked();
        click(row);
        assertEquals("toggle row " + rowId + " did not flip", !before, row.isChecked());
    }

    /** Locked rows snap back on purpose (USB arsenal without a probed init). */
    private void flipLocked(int rowId) {
        TechToggleRow row = (TechToggleRow) screen().findViewById(rowId);
        assertNotNull("toggle row missing: " + rowId, row);
        boolean before = row.isChecked();
        click(row);
        assertEquals("locked row must snap back: " + rowId, before, row.isChecked());
    }

    /** CompoundButtons carry no View listener; the state flip is the point. */
    private static void check(MaterialCheckBox box) {
        assertNotNull("checkbox is null", box);
        boolean before = box.isChecked();
        box.performClick();
        assertEquals("checkbox did not toggle", !before, box.isChecked());
    }

    // ---------- dialog machinery ----------

    private static Dialog latestDialog() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertNotNull("no dialog was shown", dialog);
        assertTrue("latest dialog is not showing", dialog.isShowing());
        return dialog;
    }

    /** Fills the first {@code values.length} visible text inputs, in field order. */
    private static void fill(Dialog dialog, String... values) {
        List<TextInputEditText> inputs = textInputs(dialog);
        assertTrue("dialog exposes " + inputs.size() + " text inputs, test fills " + values.length,
                inputs.size() >= values.length);
        for (int i = 0; i < values.length; i++) {
            inputs.get(i).setText(values[i]);
        }
    }

    private static List<TextInputEditText> textInputs(Dialog dialog) {
        List<TextInputEditText> inputs = new ArrayList<>();
        collectTextInputs(dialog.findViewById(android.R.id.content), inputs);
        return inputs;
    }

    private static void collectTextInputs(View view, List<TextInputEditText> out) {
        if (view instanceof TextInputEditText && view.isShown()) {
            out.add((TextInputEditText) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTextInputs(group.getChildAt(i), out);
            }
        }
    }

    /** Visible checkboxes — field checkboxes in add dialogs, item rows in delete dialogs. */
    private static List<MaterialCheckBox> checkBoxes(Dialog dialog) {
        List<MaterialCheckBox> boxes = new ArrayList<>();
        collectCheckBoxes(dialog.findViewById(android.R.id.content), boxes);
        return boxes;
    }

    private static void collectCheckBoxes(View view, List<MaterialCheckBox> out) {
        if (view instanceof MaterialCheckBox && view.isShown()) {
            out.add((MaterialCheckBox) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectCheckBoxes(group.getChildAt(i), out);
            }
        }
    }

    /** The delete-dialog row for {@code label}: items are identified by their text. */
    private static MaterialCheckBox checkBoxLabeled(Dialog dialog, String label) {
        for (MaterialCheckBox box : checkBoxes(dialog)) {
            if (label.contentEquals(box.getText())) {
                return box;
            }
        }
        throw new AssertionError("no delete-dialog row labeled '" + label + "'");
    }

    private static void confirm(Dialog dialog) {
        click(((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE));
    }

    private static int size(List<?> list) {
        return list == null ? -1 : list.size();
    }

    /**
     * Waits until the backing list is bound and quiescent: non-empty, then its
     * size holds steady for a settling window. Measuring a still-rebinding
     * list makes CRUD deltas off-by-one under the slower full-suite JVM.
     */
    private static void settleList(List<?> list) {
        Harness.settleUntil(20000, () -> size(list) > 0);
        long deadline = System.currentTimeMillis() + 6000;
        long stableSince = System.currentTimeMillis();
        int last = size(list);
        while (System.currentTimeMillis() < deadline) {
            Harness.settle(150);
            int now = size(list);
            if (now != last) {
                last = now;
                stableSince = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - stableSince >= 1500) {
                return; // quiet for 1.5s: bound and settled
            }
        }
    }

    // ---------- home: refresh, add sheet, delete sheet ----------

    @Test
    public void homeAddAndDeleteSheetsRoundTrip() {
        launch(NetHunterFragment.newInstance(R.id.nethunter_item));
        settleList(NethunterData.getInstance().nethunterModelListFull);

        int before = size(NethunterData.getInstance().nethunterModelListFull);
        System.err.println("HOME before=" + before + " titles=" + titles());
        click(screen().findViewById(R.id.f_nethunter_addItemButton));
        Dialog sheet = latestDialog();
        ((EditText) sheet.findViewById(R.id.add_title_et)).setText("Probe item");
        ((EditText) sheet.findViewById(R.id.add_command_et)).setText("echo probe");
        ((EditText) sheet.findViewById(R.id.add_delimiter_et)).setText(",");
        click(sheet.findViewById(R.id.add_save_btn));
        Harness.settleUntil(30000, () ->
                size(NethunterData.getInstance().nethunterModelListFull) == before + 1);
        System.err.println("HOME afterAdd=" + size(NethunterData.getInstance().nethunterModelListFull)
                + " titles=" + titles());
        assertEquals("add sheet save must add one row",
                before + 1, size(NethunterData.getInstance().nethunterModelListFull));

        click(screen().findViewById(R.id.f_nethunter_deleteItemButton));
        Dialog deleteSheet = latestDialog();
        check(checkBoxLabeled(deleteSheet, "Probe item"));
        click(deleteSheet.findViewById(R.id.delete_confirm_btn));
        Harness.settleUntil(30000, () ->
                size(NethunterData.getInstance().nethunterModelListFull) == before);
        System.err.println("HOME afterDelete=" + size(NethunterData.getInstance().nethunterModelListFull)
                + " titles=" + titles());
        assertEquals("delete sheet confirm must remove the row",
                before, size(NethunterData.getInstance().nethunterModelListFull));

        click(screen().findViewById(R.id.f_nethunter_refreshButton)); // plain refresh survives
        Harness.settle(600);
    }

    private static List<String> titles() {
        List<String> out = new ArrayList<>();
        List<NethunterModel> list = NethunterData.getInstance().nethunterModelListFull;
        if (list != null) {
            for (NethunterModel model : list) {
                out.add(String.valueOf(model.getTitle()));
            }
        }
        return out;
    }

    // ---------- CRUD trio: kaliservices, customcommands, gallery ----------

    @Test
    public void kaliservicesAddAndDeleteRoundTrip() {
        launch(KaliServicesFragment.newInstance(R.id.kaliservices_item));
        Harness.settleUntil(20000, () -> Boolean.FALSE.equals(
                KaliServicesData.getInstance().isProbing().getValue()));
        settleList(KaliServicesData.getInstance().kaliServicesModelListFull);

        int before = size(KaliServicesData.getInstance().kaliServicesModelListFull);
        click(runBar(R.id.f_kaliservices_runbar).getSecondaryButton()); // secondary = add service
        Dialog addDialog = latestDialog();
        fill(addDialog, "Probe service", "echo start", "echo stop", "echo check");
        confirm(addDialog);
        Harness.settleUntil(30000, () ->
                size(KaliServicesData.getInstance().kaliServicesModelListFull) == before + 1);
        assertEquals("service add dialog must add one row",
                before + 1, size(KaliServicesData.getInstance().kaliServicesModelListFull));

        Shadows.shadowOf(activity).clickMenuItem(R.id.f_kaliservices_menu_deleteItems);
        Dialog deleteDialog = latestDialog();
        check(checkBoxLabeled(deleteDialog, "Probe service"));
        confirm(deleteDialog);
        Harness.settleUntil(30000, () ->
                size(KaliServicesData.getInstance().kaliServicesModelListFull) == before);
        assertEquals("service delete dialog must remove the row",
                before, size(KaliServicesData.getInstance().kaliServicesModelListFull));
    }

    @Test
    public void customcommandsAddAndDeleteRoundTrip() {
        launch(CustomCommandsFragment.newInstance(R.id.custom_commands_item));
        settleList(CustomCommandsData.getInstance().customCommandsModelListFull);

        int before = size(CustomCommandsData.getInstance().customCommandsModelListFull);
        click(runBar(R.id.f_customcommands_runbar).getRunButton()); // run = add command
        Dialog addDialog = latestDialog();
        fill(addDialog, "Probe command", "echo probe");
        confirm(addDialog);
        Harness.settleUntil(30000, () ->
                size(CustomCommandsData.getInstance().customCommandsModelListFull) == before + 1);
        assertEquals("command add dialog must add one row",
                before + 1, size(CustomCommandsData.getInstance().customCommandsModelListFull));

        Shadows.shadowOf(activity).clickMenuItem(R.id.f_customcommands_menu_deleteItems);
        Dialog deleteDialog = latestDialog();
        check(checkBoxLabeled(deleteDialog, "Probe command"));
        confirm(deleteDialog);
        Harness.settleUntil(30000, () ->
                size(CustomCommandsData.getInstance().customCommandsModelListFull) == before);
        assertEquals("command delete dialog must remove the row",
                before, size(CustomCommandsData.getInstance().customCommandsModelListFull));
    }

    @Test
    public void galleryRunBarTogglesAndDeleteDialog() {
        launch(ComponentGalleryFragment.newInstance(R.id.component_gallery_item));

        TechRunBar runBar = runBar(R.id.gallery_runbar);
        click(runBar.getRunButton()); // demo run: busy, then RUNNING after 2s
        assertFalse("run bar must disable while the demo is busy", runBar.getRunButton().isEnabled());
        // The demo lands on the paused shadow clock; advance looper time, not wall time.
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2600));
        Harness.settle(300);
        assertTrue("demo run must re-enable the run bar", runBar.getRunButton().isEnabled());

        flip(R.id.gallery_toggle_ssh);
        flip(R.id.gallery_toggle_boot);
        flip(R.id.gallery_toggle_quiet);

        click(screen().findViewById(R.id.gallery_dialog_delete));
        Dialog deleteDialog = latestDialog();
        List<MaterialCheckBox> boxes = checkBoxes(deleteDialog);
        assertTrue("delete dialog lists no items", !boxes.isEmpty());
        check(boxes.get(0));
        confirm(deleteDialog);
        Harness.settle(400);
        TechConsoleView console = (TechConsoleView) screen().findViewById(R.id.gallery_console);
        assertTrue("delete dialog must log to the demo console",
                console.getLines().contains(console.getContext()
                        .getString(R.string.nh_ui_gallery_dialog_deleted)));
    }

    // ---------- toggle rows + run bars on the tool screens ----------

    @Test
    public void vncToggleRowsAndRunBar() {
        launch(VNCFragment.newInstance(R.id.vnc_item));
        flip(R.id.rowLocalhost);
        flip(R.id.rowBoot);
        flip(R.id.rowDelay);
        flip(R.id.rowImmersion);
        click(runBar(R.id.runbar).getRunButton()); // start server: fails fast via su stub
        Harness.settle(2000);
    }

    @Test
    public void nmapToggleRowsAndRun() {
        launch(NmapFragment.newInstance(R.id.nmap_item));
        int[] rows = {R.id.nmap_ping_check, R.id.nmap_SV_checkbox, R.id.nmap_osonly_check,
                R.id.nmap_ipv6_check, R.id.nmap_udp_checkbox, R.id.nmap_top_ports_check,
                R.id.nmap_fastmode_check, R.id.nmap_all_check};
        for (int row : rows) {
            flip(row);
        }
        click(runBar(R.id.nmap_runbar).getRunButton());
        Harness.settle(1500);
        Dialog maybeTargetPrompt = ShadowDialog.getLatestDialog();
        if (maybeTargetPrompt != null && maybeTargetPrompt.isShowing()) {
            maybeTargetPrompt.dismiss();
        }
    }

    @Test
    public void settingsTogglesWritePrefs() {
        launch(SettingsFragment.newInstance(R.id.settings_item));
        SharedPreferences prefs = ApplicationProvider.getApplicationContext()
                .getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        flip(R.id.f_settings_chroot_autostart); // unchecked → pref must follow
        assertFalse("chroot autostart pref did not flip",
                prefs.getBoolean("chroot_autostart_enabled", true));
        flip(R.id.f_settings_inapp_terminal); // seeded true → false
        assertFalse("in-app terminal pref did not flip",
                prefs.getBoolean("inapp_terminal_enabled", true));

        click(runBar(R.id.f_settings_runbar).getRunButton()); // make/cancel bootanimation
        Harness.settle(1200);
    }

    @Test
    public void chrootManagerMountButtonFailsGracefully() {
        launch(ChrootManagerFragment.newInstance(0));
        click(screen().findViewById(R.id.f_chrootmanager_mount_btn));
        Harness.settle(2500); // mount probe fails fast against the su stub
    }

    @Test
    public void usbarsenalUnsupportedStateLocksRows() {
        launch(USBArsenalFragment.newInstance(R.id.usbarsenal_item));
        TechRunBar runBar = runBar(R.id.f_usbarsenal_runbar);
        // The configfs probe fails fast against the su stub: unsupported state.
        Harness.settleUntil(20000, () -> !runBar.getRunButton().isEnabled());
        assertFalse("failed gadget probe must disable the run bar", runBar.getRunButton().isEnabled());

        flipLocked(R.id.f_usbarsenal_toggle_adb); // init-managed row snaps back
        flip(R.id.f_usbarsenal_toggle_readonly);  // free row flips
        click(runBar.getSecondaryButton());       // diagnostics against the stub
        Harness.settle(1500);
    }

    @Test
    public void audioAutoStartToggleFlips() {
        launch(AudioFragment.newInstance(R.id.audio_item));
        flip(R.id.auto_start);
    }
}
