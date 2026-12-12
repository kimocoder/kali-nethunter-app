package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.test.Harness;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * The crash net over every layout the merger produces: each file from
 * res/layout, res/layout-land and res/layout-watch must inflate without
 * throwing, under the configs the app ships for. Catches missing resources,
 * bad attribute refs and broken ViewBinding XML — the whole class of
 * merge-seam bugs — before any screen-level test even runs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class LayoutInflationTest {

    private static final List<String> TABLET_KEY_LAYOUTS = List.of(
            "nethunter", "kaliservices", "customcommands", "chroot_manager",
            "vnc_setup", "macchanger", "settings", "modules", "fragment_terminal");

    @Test
    public void phoneDayEveryLayoutInflates() {
        assertAllInflate(Harness.layoutNames("layout"));
    }

    @Test
    @Config(qualifiers = Harness.Q_PHONE_NIGHT)
    public void phoneNightEveryLayoutInflates() {
        Context context = ApplicationProvider.getApplicationContext();
        int nightMode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        assertEquals("night qualifier did not apply", Configuration.UI_MODE_NIGHT_YES, nightMode);
        assertAllInflate(Harness.layoutNames("layout"));
    }

    @Test
    @Config(qualifiers = Harness.Q_PHONE_LAND)
    public void landscapeLayoutsInflate() {
        Context context = ApplicationProvider.getApplicationContext();
        assertEquals("land qualifier did not apply",
                Configuration.ORIENTATION_LANDSCAPE,
                context.getResources().getConfiguration().orientation);
        assertAllInflate(Harness.layoutNames("layout-land"));
        // The default configs must also inflate in landscape.
        assertAllInflate(Harness.layoutNames("layout"));
    }

    @Test
    @Config(qualifiers = Harness.Q_WATCH)
    public void watchLayoutsInflateRound() {
        Context context = ApplicationProvider.getApplicationContext();
        Configuration configuration = context.getResources().getConfiguration();
        assertEquals("watch qualifier did not map to UI_MODE_TYPE_WATCH",
                Configuration.UI_MODE_TYPE_WATCH,
                configuration.uiMode & Configuration.UI_MODE_TYPE_MASK);
        assertTrue("round qualifier did not apply", configuration.isScreenRound());
        assertAllInflate(Harness.layoutNames("layout-watch"));
    }

    @Test
    @Config(qualifiers = Harness.Q_TABLET)
    public void tabletKeyLayoutsInflate() {
        Context context = ApplicationProvider.getApplicationContext();
        assertTrue("sw600dp qualifier did not apply",
                context.getResources().getConfiguration().smallestScreenWidthDp >= 600);
        List<String> all = Harness.layoutNames("layout");
        List<String> missing = new ArrayList<>(TABLET_KEY_LAYOUTS);
        missing.removeAll(all);
        assertTrue("key layouts absent from res/layout: " + missing, missing.isEmpty());
        assertAllInflate(TABLET_KEY_LAYOUTS);
    }

    // ---------- machinery ----------

    private static void assertAllInflate(List<String> names) {
        Context base = ApplicationProvider.getApplicationContext();
        Context themed = new ContextThemeWrapper(base, R.style.Theme_Nethunter);
        List<String> failures = new ArrayList<>();
        for (String name : names) {
            int resId = layoutResId(name);
            if (resId == 0) {
                failures.add(name + ": no R.layout field");
                continue;
            }
            // attachToRoot=true so <merge> layouts (the view_tech_* rows) inflate too.
            FrameLayout root = new FrameLayout(themed);
            try {
                LayoutInflater.from(themed).inflate(resId, root, true);
            } catch (Throwable t) {
                failures.add(name + ": " + describe(t));
            }
        }
        assertEquals(names.size() + " layouts, " + failures.size() + " failed to inflate:\n"
                + String.join("\n", failures), 0, failures.size());
    }

    private static int layoutResId(String name) {
        try {
            Field field = R.layout.class.getField(name);
            return field.getInt(null);
        } catch (NoSuchFieldException e) {
            return 0;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("R.layout." + name + " not readable", e);
        }
    }

    private static String describe(Throwable t) {
        StringBuilder builder = new StringBuilder();
        Throwable current = t;
        for (int depth = 0; depth < 4 && current != null; depth++) {
            if (depth > 0) {
                builder.append(" <- ");
            }
            builder.append(current.getClass().getSimpleName());
            String message = current.getMessage();
            if (message != null) {
                builder.append(": ").append(message.split("\n")[0]);
            }
            current = current.getCause();
        }
        return builder.toString();
    }
}
