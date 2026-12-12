package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.databinding.NhSetStepperRowBinding;
import com.offsec.nethunter.test.Harness;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Regression net for the fix-backlog pass (issue #415 final minors): each test
 * pins the measurement that used to be broken, native graphics so the render
 * math runs on real font metrics.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class BacklogDefectsTest {

    private static Context ctx() {
        return new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_Nethunter);
    }

    private static void layout(View root, Context c) {
        int width = (int) (411 * c.getResources().getDisplayMetrics().density);
        root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
    }

    /** Count colored (accent) pixels inside a view's bounds — glyph + stroke. */
    private static int accentPixels(View v, View drawRoot) {
        Bitmap bmp = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.translate(-v.getLeft(), -v.getTop());
        drawRoot.draw(cv);
        int[] pixels = new int[bmp.getWidth() * bmp.getHeight()];
        bmp.getPixels(pixels, 0, bmp.getWidth(), 0, 0, bmp.getWidth(), bmp.getHeight());
        int accent = 0;
        for (int p : pixels) {
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
            int lum = (r * 30 + g * 59 + b * 11) / 100;
            if (lum > 60 && max - min > 30) accent++;
        }
        return accent;
    }

    /**
     * The settings resolution stepper +/− buttons rendered as empty squares:
     * the M3 button parents carry android:paddingLeft/Right = 24dp
     * (m3_btn_padding_left), our styles only overrode paddingStart/End, and on
     * the fixed 48dp targets 24+24 left nothing for the glyph (layout width 0).
     * The Tech.Button styles now declare the left/right twins, so both buttons
     * must lay the glyph out on one line and actually draw accent pixels —
     * more than the stroke ring alone, and different counts for − and +
     * (different glyphs, not the same empty box).
     */
    @Test
    public void stepperGlyphsRenderInsideTouchTargets() {
        Context c = ctx();
        NhSetStepperRowBinding row = NhSetStepperRowBinding.inflate(LayoutInflater.from(c));
        layout(row.getRoot(), c);

        for (View btn : new View[]{row.nhSetStepperMinus, row.nhSetStepperPlus}) {
            Layout text = ((android.widget.TextView) btn).getLayout();
            assertTrue("stepper button text layout missing", text != null);
            assertEquals("glyph must stay on one line", 1, text.getLineCount());
            assertTrue("glyph must have horizontal room in the 48dp target",
                    text.getWidth() > 0 && text.getLineWidth(0) > 0);
        }

        int minusPixels = accentPixels(row.nhSetStepperMinus, row.getRoot());
        int plusPixels = accentPixels(row.nhSetStepperPlus, row.getRoot());
        // 1dp stroke ring of the 48dp button at 420dpi ≈ 1300 px; a glyph adds
        // a few hundred more. Zero-glyph (the defect) sat exactly at ring-only.
        assertTrue("minus glyph must draw beyond the stroke ring", minusPixels > 1400);
        assertTrue("plus glyph must draw beyond the stroke ring", plusPixels > 1400);
        assertTrue("plus and minus must draw different glyphs",
                Math.abs(plusPixels - minusPixels) > 40);
    }
}
