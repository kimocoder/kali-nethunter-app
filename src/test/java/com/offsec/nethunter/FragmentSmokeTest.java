package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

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

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lifecycle crash net for every Fragment in the app package: the roster is
 * discovered from the source tree, each fragment is attached to a
 * HostActivity and driven create → view-create → start → resume → pause →
 * stop → restart → destroy-view → destroy. Root commands fired on the way run
 * against the failing su stub and bound services get real binders, so what
 * surfaces here is init-time crashes, not root plumbing.
 *
 * One loop (not one JUnit method per fragment): a failure's name must be the
 * fragment that actually crashed, and each cycle drains the main looper inside
 * its own try so late-landing work attributes to the fragment that posted it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class FragmentSmokeTest {

    /**
     * Package-private bases and child-only pieces that cannot exist without
     * their production host (their parent fragments run in this same roster).
     */
    private static final List<String> EXCLUDED = List.of(
            "BTShared",            // abstract-in-spirit base of the BT tabs, never used alone
            "WifiSessionActivity", // an Activity, not a fragment
            "WifiCaptureDialog",   // child-only: ViewModelProvider(requireParentFragment())
            "WifiTargetDialog");   // child-only: same

    @Test
    public void everyFragmentSurvivesTheFullLifecycle() {
        List<String> failures = new ArrayList<>();
        int inflated = 0;
        for (String name : Harness.topLevelSourceNames()) {
            if (EXCLUDED.contains(name)) {
                continue;
            }
            Class<?> clazz = resolve(name);
            if (clazz == null || !Fragment.class.isAssignableFrom(clazz)
                    || Modifier.isAbstract(clazz.getModifiers())) {
                continue;
            }
            inflated++;
            try {
                cycle(clazz);
            } catch (Throwable t) {
                failures.add(name + ": " + describe(t));
            }
        }
        assertEquals("fragments that crashed during their lifecycle:\n"
                + String.join("\n", failures) + "\n(smoked " + inflated + " fragments)",
                0, failures.size());
    }

    // ---------- one full lifecycle ----------

    private static void cycle(Class<?> clazz) throws Exception {
        Fragment fragment = instantiate(clazz);
        assertNotNull("factory returned null for " + clazz.getSimpleName(), fragment);

        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class);
        Harness.seedPrefs(ApplicationProvider.getApplicationContext());
        Harness.stubBoundServices();
        HostActivity activity = controller.create().get();
        activity.getSupportFragmentManager().beginTransaction()
                .replace(HostActivity.CONTAINER_ID, fragment)
                .commitNow();

        controller.start().resume().visible();
        Harness.settle(1200);

        controller.pause().stop();
        Harness.settle(300);
        controller.start().resume().visible();
        Harness.settle(600);

        controller.pause().stop().destroy();
        Harness.settle(200);
    }

    // ---------- instantiation ----------

    private static Fragment instantiate(Class<?> clazz) throws Exception {
        // Screens that need a payload (ducky files) get real temp files.
        if (clazz == DuckHunterConvertFragment.class) {
            return DuckHunterConvertFragment.newInstance(tempDuckyFile().getAbsolutePath());
        }
        if (clazz == DuckHunterPreviewFragment.class) {
            File in = tempDuckyFile();
            File out = File.createTempFile("nh-preview-out", ".txt", in.getParentFile());
            return DuckHunterPreviewFragment.newInstance(in.getAbsolutePath(), out.getAbsolutePath());
        }

        // Generic screens: newInstance(int sectionNumber) with the matching
        // sidebar menu id when there is one, then newInstance(), then plain.
        try {
            Method factory = clazz.getMethod("newInstance", int.class);
            return (Fragment) factory.invoke(null, menuIdFor(clazz));
        } catch (NoSuchMethodException expectedNoIntFactory) {
            // fall through
        }
        try {
            Method factory = clazz.getMethod("newInstance");
            return (Fragment) factory.invoke(null);
        } catch (NoSuchMethodException expectedNoFactory) {
            // fall through
        }
        return (Fragment) clazz.getDeclaredConstructor().newInstance();
    }

    private static int menuIdFor(Class<?> clazz) {
        // NetHunterFragment -> R.id.nethunter_item when the sidebar has that id.
        String simple = clazz.getSimpleName();
        String base = simple.endsWith("Fragment")
                ? simple.substring(0, simple.length() - "Fragment".length()) : simple;
        try {
            return R.id.class.getField(base.toLowerCase(Locale.US) + "_item").getInt(null);
        } catch (NoSuchFieldException noSidebarItem) {
            return 0; // section number is legacy and unread
        } catch (IllegalAccessException e) {
            return 0;
        }
    }

    private static File tempDuckyFile() throws IOException {
        File file = File.createTempFile("nh-ducky", ".txt");
        Files.write(file.toPath(), "DELAY 1000\nSTRING hello\n".getBytes(StandardCharsets.UTF_8));
        return file;
    }

    // ---------- helpers ----------

    private static Class<?> resolve(String simpleName) {
        for (String prefix : new String[]{"com.offsec.nethunter.", "com.offsec.nethunter.components."}) {
            try {
                return Class.forName(prefix + simpleName);
            } catch (ClassNotFoundException notHere) {
                // try next package
            } catch (LinkageError broken) {
                return null;
            }
        }
        return null;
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
