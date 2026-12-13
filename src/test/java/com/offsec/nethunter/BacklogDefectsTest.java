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

    /**
     * Count pixels a draw paints — every non-transparent ARGB pixel. (The
     * original helper counted SATURATED pixels: back then the stepper ring and
     * glyph were both neon cyan, so "colored" ≡ "drawn". Since the Instrument
     * pass the rank law makes utility buttons neutral ink, so saturation
     * counting sees nothing — this counts drawn pixels, same intent, hue
     * blind.)
     */
    private static int drawnPixels(View v, View drawRoot) {
        Bitmap bmp = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.translate(-v.getLeft(), -v.getTop());
        drawRoot.draw(cv);
        int[] pixels = new int[bmp.getWidth() * bmp.getHeight()];
        bmp.getPixels(pixels, 0, bmp.getWidth(), 0, 0, bmp.getWidth(), bmp.getHeight());
        int drawn = 0;
        for (int p : pixels) {
            if (((p >> 24) & 0xFF) > 0) drawn++;
        }
        return drawn;
    }

    /**
     * The settings resolution stepper +/− buttons rendered as empty squares:
     * the M3 button parents carry android:paddingLeft/Right = 24dp
     * (m3_btn_padding_left), our styles only overrode paddingStart/End, and on
     * the fixed 48dp targets 24+24 left nothing for the glyph (layout width 0).
     * The Tech.Button styles now declare the left/right twins, so both buttons
     * must lay the glyph out on one line and actually DRAW it: emptying the
     * text and re-rendering must measurably shrink the drawn-pixel count (the
     * glyph adds ink over the box), and − and + must paint different counts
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

        int minusPixels = drawnPixels(row.nhSetStepperMinus, row.getRoot());
        int plusPixels = drawnPixels(row.nhSetStepperPlus, row.getRoot());
        // The defect's signature was glyph-less: strip the text and the same
        // box must draw fewer pixels (ring + fill minus the glyph ink).
        CharSequence minusText = row.nhSetStepperMinus.getText();
        CharSequence plusText = row.nhSetStepperPlus.getText();
        row.nhSetStepperMinus.setText("");
        row.nhSetStepperPlus.setText("");
        row.getRoot().layout(0, 0, row.getRoot().getWidth(), row.getRoot().getHeight());
        int minusRingOnly = drawnPixels(row.nhSetStepperMinus, row.getRoot());
        int plusRingOnly = drawnPixels(row.nhSetStepperPlus, row.getRoot());
        row.nhSetStepperMinus.setText(minusText);
        row.nhSetStepperPlus.setText(plusText);
        row.getRoot().layout(0, 0, row.getRoot().getWidth(), row.getRoot().getHeight());
        assertTrue("minus glyph must draw ink over the empty box",
                minusPixels - minusRingOnly > 50);
        assertTrue("plus glyph must draw ink over the empty box",
                plusPixels - plusRingOnly > 50);
        assertTrue("plus and minus must draw different glyphs",
                Math.abs(plusPixels - minusPixels) > 40);
    }

    /**
     * The stepper on narrow phones. Inside the settings card the row is the
     * device width minus the screen padding and the form-section padding; at
     * 320-360dp the two 48dp targets + two 72dp fields leave the label only a
     * stub. The row must survive that without clipping: the fields keep their
     * full 72dp (fixed width, no weight — a weighted field shrank to ~52dp at
     * 320dp and clipped the floating hint inside the box), the box padding is
     * 8dp so the hint word keeps slack for large system fonts (the 16dp
     * default left "Height" with ~0dp and phones clipped it), the label stays
     * one ellipsized line instead of wrapping the row, and no child crosses
     * the right edge.
     */
    @Test
    public void stepperRowSurvivesNarrowPhones() {
        Context c = ctx();
        float density = c.getResources().getDisplayMetrics().density;
        int fieldWidth = c.getResources().getDimensionPixelSize(R.dimen.nh_set_field_width);
        int maxFieldPad = c.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        for (int deviceDp : new int[]{320, 360, 411}) {
            NhSetStepperRowBinding stepper =
                    NhSetStepperRowBinding.inflate(LayoutInflater.from(c), null, false);
            stepper.nhSetStepperLabel.setText(R.string.nh_set_image_resolution);
            int rowWidth = (int) ((deviceDp - 48) * density);
            stepper.getRoot().measure(
                    View.MeasureSpec.makeMeasureSpec(rowWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST));
            stepper.getRoot().layout(0, 0, stepper.getRoot().getMeasuredWidth(),
                    stepper.getRoot().getMeasuredHeight());
            String at = " at " + deviceDp + "dp device";

            // Nothing crosses the row's right edge.
            for (int i = 0; i < stepper.getRoot().getChildCount(); i++) {
                View child = stepper.getRoot().getChildAt(i);
                assertTrue("child must fit the row" + at, child.getRight() <= rowWidth);
            }
            // Fields hold the full nh_set_field_width and the thin box padding.
            for (android.widget.TextView field
                    : new android.widget.TextView[]{stepper.nhSetStepperWidth,
                            stepper.nhSetStepperHeight}) {
                View box = (View) field.getParent();
                assertTrue("field must keep its full width" + at, box.getWidth() >= fieldWidth);
                assertTrue("box padding must stay thin for the hint" + at,
                        field.getPaddingLeft() <= maxFieldPad
                                && field.getPaddingRight() <= maxFieldPad);
                // The floating hint word, measured in its own appearance, plus
                // a third of slack for large system fonts, must fit inside the
                // box past the start padding (the clip: 16dp padding ate it).
                android.widget.TextView probe = new android.widget.TextView(c);
                probe.setTextAppearance(R.style.Tech_Text_Label);
                probe.setText(box instanceof com.google.android.material.textfield.TextInputLayout
                        ? ((com.google.android.material.textfield.TextInputLayout) box)
                                .getHint() : "");
                probe.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                int hintRoom = box.getWidth() - field.getPaddingLeft()
                        - (int) (4 * density); // collapsed-legend stroke gap
                assertTrue("hint word must fit the field with font slack" + at
                                + " (room " + hintRoom + " need " + probe.getMeasuredWidth() + ")",
                        hintRoom * 3 >= probe.getMeasuredWidth() * 4);
            }
            // The label takes the whole hit: one line, no row-height blowup.
            assertEquals("label must stay on one line" + at,
                    1, stepper.nhSetStepperLabel.getLayout().getLineCount());
        }
    }
}
