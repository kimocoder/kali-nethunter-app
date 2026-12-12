package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Infrastructure probe: Robolectric resolves merged resources, the su stub
 * keeps root commands hermetic, and native graphics can rasterize a bitmap.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34)
public class InfraProbeTest {

    @Test
    public void mergedResourcesResolve() {
        Context base = ApplicationProvider.getApplicationContext();
        Context themed = new ContextThemeWrapper(base, R.style.Theme_Nethunter);
        assertNotNull(themed.getString(R.string.app_name));
        FrameLayout root = new FrameLayout(themed);
        LayoutInflater.from(themed).inflate(R.layout.nethunter, root, true);
        assertNotNull(root.getChildAt(0));
    }

    @Test
    public void suStubFailsFastAndHermetic() throws Exception {
        long started = System.nanoTime();
        Process process = new ProcessBuilder("su", "-mm", "-c", "id").start();
        int code = process.waitFor();
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        assertTrue("stub su must fail, got exit " + code, code != 0);
        assertTrue("stub su must fail fast, took " + elapsedMs + "ms", elapsedMs < 5000);
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    public void nativeGraphicsDrawsPixels() {
        Context context = ApplicationProvider.getApplicationContext();
        Configuration config = context.getResources().getConfiguration();
        System.out.println("InfraProbe config: sw=" + config.screenWidthDp
                + " sh=" + config.screenHeightDp + " dpi=" + config.densityDpi
                + " px=" + context.getResources().getDisplayMetrics().widthPixels
                + "x" + context.getResources().getDisplayMetrics().heightPixels
                + " density=" + context.getResources().getDisplayMetrics().density
                + " user.dir=" + System.getProperty("user.dir"));
        Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(0xFF00FF42);
        int pixel = bitmap.getPixel(32, 32);
        assertEquals(0xFF00FF42, pixel);
        assertTrue("screenWidthDp=" + config.screenWidthDp, config.screenWidthDp >= 411);
    }
}
