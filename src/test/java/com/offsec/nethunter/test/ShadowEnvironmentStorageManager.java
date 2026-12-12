package com.offsec.nethunter.test;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowEnvironment;

/**
 * Robolectric's ShadowEnvironment has no isExternalStorageManager(), so the
 * real framework method runs on the JVM and dies (AIOOBE inside the storage
 * service stub). Tests treat all-files access as granted: SettingsFragment's
 * permission prompt is not what these tests are about. Inherits every other
 * Environment behaviour from the framework shadow.
 */
@Implements(android.os.Environment.class)
public class ShadowEnvironmentStorageManager extends ShadowEnvironment {

    @Implementation
    public static boolean isExternalStorageManager() {
        return true;
    }

    @Implementation
    public static boolean isExternalStorageLegacy() {
        return true;
    }
}
