package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;

import android.content.res.Configuration;

import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.test.Harness;
import com.offsec.nethunter.test.HostActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/**
 * Kali Services — the busiest list screen — run through its full lifecycle
 * under every shipped locale, so locale-dependent format crashes (plural
 * strings, position params) surface before the screenshot pass.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class FragmentLocaleSmokeTest {

    private void lifecycleUnderLocale(String language) {
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class);
        Harness.seedPrefs(ApplicationProvider.getApplicationContext());
        HostActivity activity = controller.create().get();
        assertEquals(language, ApplicationProvider.getApplicationContext()
                .getResources().getConfiguration().getLocales().get(0).getLanguage());
        activity.getSupportFragmentManager().beginTransaction()
                .replace(HostActivity.CONTAINER_ID, KaliServicesFragment.newInstance(R.id.kaliservices_item))
                .commitNow();
        controller.start().resume().visible();
        Harness.settle(1500);
        controller.pause().stop().destroy();
    }

    @Test
    @Config(qualifiers = "de-" + Harness.Q_PHONE)
    public void germanLifecycle() {
        lifecycleUnderLocale("de");
    }

    @Test
    @Config(qualifiers = "fr-" + Harness.Q_PHONE)
    public void frenchLifecycle() {
        lifecycleUnderLocale("fr");
    }

    @Test
    @Config(qualifiers = "es-" + Harness.Q_PHONE)
    public void spanishLifecycle() {
        lifecycleUnderLocale("es");
    }

    @Test
    @Config(qualifiers = "ru-" + Harness.Q_PHONE)
    public void russianLifecycle() {
        lifecycleUnderLocale("ru");
    }

    @Test
    public void configurationReportsLocaleChange() {
        Configuration configuration = ApplicationProvider.getApplicationContext()
                .getResources().getConfiguration();
        assertEquals("en", configuration.getLocales().get(0).getLanguage());
    }
}
