package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.test.Harness;
import com.offsec.nethunter.test.HostActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;

/**
 * Empty/error-state coverage pins (screen-pattern law: every list needs an
 * empty AND an error state). The committed su stub makes every root probe
 * fail fast, so mounting these fragments drives exactly the failure branches
 * a rootless or broken device hits: a failed probe must flip the pane from
 * the cheerful "nothing here yet" card to the error tone with a retry, and a
 * later good reading must restore the empty tone.
 *
 * Tone is read where the component writes it: setTone colors the title with
 * system_status_error (error) or md_theme_dark_onSurface (empty), and
 * setRetryListener is the only thing that shows the retry button.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class ErrorStateCoverageTest {

    private ActivityController<HostActivity> mount(Fragment fragment) {
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class);
        Harness.seedPrefs(ApplicationProvider.getApplicationContext());
        Harness.stubBoundServices();
        HostActivity activity = controller.create().get();
        activity.getSupportFragmentManager().beginTransaction()
                .replace(HostActivity.CONTAINER_ID, fragment)
                .commitNow();
        controller.start().resume().visible();
        Harness.settle(1800); // probes fall over on the su stub and land on the main thread
        return controller;
    }

    private static View view(ActivityController<HostActivity> c, int id) {
        View found = c.get().findViewById(id);
        assertNotNull("view " + c.get().getResources().getResourceEntryName(id) + " not in layout",
                found);
        return found;
    }

    private static String title(ActivityController<HostActivity> c, int emptyId) {
        return ((TextView) view(c, emptyId).findViewById(R.id.tech_empty_title)).getText().toString();
    }

    private static boolean errorTone(ActivityController<HostActivity> c, int emptyId) {
        Context ctx = c.get();
        int actual = ((TextView) view(c, emptyId).findViewById(R.id.tech_empty_title))
                .getCurrentTextColor();
        int error = ContextCompat.getColor(ctx, R.color.system_status_error);
        int plain = ContextCompat.getColor(ctx, R.color.md_theme_dark_onSurface);
        assertEquals("title must carry one of the two component tones", true,
                actual == error || actual == plain);
        return actual == error;
    }

    private static boolean retryShown(ActivityController<HostActivity> c, int emptyId) {
        return view(c, emptyId).findViewById(R.id.tech_empty_retry).getVisibility() == View.VISIBLE;
    }

    private static void invoke(Object target, String method, Class<?>[] types, Object... args)
            throws Exception {
        Method m = target.getClass().getDeclaredMethod(method, types);
        m.setAccessible(true);
        m.invoke(target, args);
    }

    /**
     * Reference screen: the interface list is a root read, and its failure
     * already drives macEmpty's error tone + retry (the pattern every fix
     * below copies). Pinned so a refactor cannot quietly drop it.
     */
    @Test
    public void macchangerFailedIfaceListShowsErrorToneWithRetry() {
        ActivityController<HostActivity> c = mount(MacchangerFragment.newInstance(R.id.macchanger_item));
        assertEquals(View.VISIBLE, view(c, R.id.macEmpty).getVisibility());
        assertTrue("failed iface list must show the error tone", errorTone(c, R.id.macEmpty));
        assertEquals(c.get().getString(R.string.nh_mac_ifaces_failed), title(c, R.id.macEmpty));
        assertTrue("retry must offer a reload", retryShown(c, R.id.macEmpty));
        c.pause().stop().destroy();
    }

    /**
     * The bluetooth targets pane on a failed scan chain: no "No devices yet"
     * card and no stuck "Scanning…" row — an error tone, the reason, and a
     * rescan button. Covers all three branches that used to lie: the blocked
     * scan, the unreadable results file, and the restore on a good reading.
     */
    @Test
    public void btmainScanFailureFlipsTargetsPaneAndRestoresOnSuccess() throws Exception {
        BTMainFragment fragment = new BTMainFragment();
        ActivityController<HostActivity> c = mount(fragment);
        Context ctx = c.get();

        // The iface precheck fails (su stub): the pane must say so, not keep
        // the scanning placeholder (finishScanWithError).
        Field iface = BTMainFragment.class.getDeclaredField("selectedIface");
        iface.setAccessible(true);
        iface.set(fragment, "hci0");
        invoke(fragment, "startScan", new Class<?>[] {});
        Harness.settle(1500);
        assertEquals(View.VISIBLE, view(c, R.id.targets_empty).getVisibility());
        assertEquals(View.GONE, view(c, R.id.targets).getVisibility());
        assertTrue("blocked scan must show the error tone", errorTone(c, R.id.targets_empty));
        assertEquals(ctx.getString(R.string.nh_btmain_iface_missing), title(c, R.id.targets_empty));
        assertTrue("rescan must be one tap away", retryShown(c, R.id.targets_empty));

        // The scan ran but its log cannot be read (cat fails on the stub):
        // that used to land as "No devices found." — a result never read.
        invoke(fragment, "readScanResults", new Class<?>[] {});
        Harness.settle(1500);
        assertTrue("unreadable results must show the error tone", errorTone(c, R.id.targets_empty));
        assertEquals(ctx.getString(R.string.nh_btmain_results_unavailable), title(c, R.id.targets_empty));
        assertNotEquals("a failed read must never claim none-found",
                ctx.getString(R.string.nh_btmain_targets_none_found), title(c, R.id.targets_empty));

        // A later good scan restores the plain empty card and hides the retry.
        invoke(fragment, "finishScan", new Class<?>[] {java.util.List.class},
                Collections.emptyList());
        Harness.settle(400);
        assertEquals(View.VISIBLE, view(c, R.id.targets_empty).getVisibility());
        assertEquals("a finished scan is not an error", false, errorTone(c, R.id.targets_empty));
        assertEquals(ctx.getString(R.string.nh_btmain_targets_none_found), title(c, R.id.targets_empty));
        assertEquals("the retry belongs to the error, not the empty card",
                View.GONE, view(c, R.id.targets_empty).findViewById(R.id.tech_empty_retry).getVisibility());
        c.pause().stop().destroy();
    }

    /**
     * The CAN simulators' WebView panes: a failed pgrep probe is not proof
     * that nothing runs, so both panes must stop claiming "Not running" and
     * take the error tone with a re-probe button instead.
     */
    @Test
    public void cansimProbeFailureFlipsBothPanesToErrorTone() {
        ActivityController<HostActivity> c = mount(new CarsenalSimFragment());
        Context ctx = c.get();
        String failed = ctx.getString(R.string.nh_cansim_probe_failed);
        for (int pane : new int[] {R.id.icsim_empty, R.id.udsim_empty}) {
            assertEquals(View.VISIBLE, view(c, pane).getVisibility());
            assertTrue(c.get().getResources().getResourceEntryName(pane)
                    + " must not claim 'not running' on a failed probe", errorTone(c, pane));
            assertEquals(failed, title(c, pane));
            assertTrue(c.get().getResources().getResourceEntryName(pane) + " must re-probe on tap",
                    retryShown(c, pane));
            assertNotEquals(ctx.getString(R.string.nh_cansim_pane_empty_title), title(c, pane));
        }
        c.pause().stop().destroy();
    }
}
