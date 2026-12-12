package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.test.Harness;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Regression net for the visual defects the vision review caught: each test
 * pins the measurement that used to be broken, with native graphics so the
 * wrap math runs on real font metrics (legacy fake fonts cannot reproduce
 * text-collapse bugs).
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class VisualDefectsTest {

    private static Context ctx() {
        // Theme wrapper: the empty state's retry button is a MaterialButton,
        // which needs a Material theme to inflate (LayoutInflationTest pattern).
        return new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_Nethunter);
    }

    private static void measureAtPhone(View view) {
        int width = (int) (411 * ctx().getResources().getDisplayMetrics().density);
        view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    private static TextView titleOf(TechEmptyView empty) {
        return empty.findViewById(R.id.tech_empty_title);
    }

    private static TextView detailOf(TechEmptyView empty) {
        return empty.findViewById(R.id.tech_empty_detail);
    }

    /**
     * BadUSB shipped the console empty state wrap_content — the one host that
     * did. A vertical LinearLayout measured AT_MOST discards match_parent
     * children's widths when picking its wrap width, then forceUniformWidth
     * re-measures every child at that (icon-sized) width, wrapping "No output
     * yet" into ~three-glyph lines. The component's children are wrap_content
     * now, so both host widths must keep the title on one line.
     */
    @Test
    public void emptyViewTitleNeverCollapsesToGlyphColumns() {
        String title = ctx().getString(R.string.nh_badusb_console_empty_title);
        String detail = ctx().getString(R.string.nh_badusb_console_empty_detail);

        for (int hostWidth : new int[] {
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT}) {
            FrameLayout host = new FrameLayout(ctx());
            TechEmptyView empty = new TechEmptyView(ctx());
            empty.setTitle(title);
            empty.setDetail(detail);
            host.addView(empty, new FrameLayout.LayoutParams(hostWidth, ViewGroup.LayoutParams.WRAP_CONTENT));
            measureAtPhone(host);

            TextView titleView = titleOf(empty);
            assertEquals("host width " + hostWidth + ": title wrapped",
                    1, titleView.getLineCount());
            assertEquals("host width " + hostWidth + ": detail must stay readable",
                    detail, detailOf(empty).getText().toString());
        }
    }

    /**
     * The badusb host sizes the empty state like every other screen: full
     * console width, content centered. Pin the site fix too, not just the
     * component.
     */
    @Test
    public void badusbEmptyStateSpansTheConsole() {
        FrameLayout host = new FrameLayout(ctx());
        TechEmptyView empty = new TechEmptyView(ctx());
        host.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        measureAtPhone(host);
        assertTrue("empty state must span the host width",
                empty.getWidth() >= host.getWidth() - empty.getPaddingLeft() - empty.getPaddingRight());
    }
}
