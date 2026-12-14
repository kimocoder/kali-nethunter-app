package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.button.MaterialButton;
import com.offsec.nethunter.test.Harness;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Phone-width regression net for the home action row (nethunter.xml run-bar
 * contract): four weighted buttons side by side, so every label must stay on
 * ONE line at the narrowest phone width, even with the system font enlarged.
 * The wrap this pins: 'Refresh' dropping its 'h' to a second line at 393dp.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = Harness.Q_PHONE)
public class HomeActionRowTest {

    private static Context ctx(float fontScale) {
        Context base = ApplicationProvider.getApplicationContext();
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.fontScale = fontScale;
        Context c = base.createConfigurationContext(config);
        return new ContextThemeWrapper(c, R.style.Theme_Nethunter);
    }

    private static void assertOneLineRow(float fontScale, int widthDp) {
        Context c = ctx(fontScale);
        View root = android.view.LayoutInflater.from(c)
                .inflate(R.layout.nethunter, null, false);
        int width = (int) (widthDp * c.getResources().getDisplayMetrics().density);
        root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
        int[] ids = {R.id.f_nethunter_refreshButton, R.id.f_nethunter_addItemButton,
                R.id.f_nethunter_deleteItemButton, R.id.f_nethunter_moveItemButton};
        for (int id : ids) {
            MaterialButton b = root.findViewById(id);
            assertEquals("fontScale=" + fontScale + " width=" + widthDp + "dp: '"
                            + b.getText() + "' must fit one line",
                    1, b.getLineCount());
        }
    }

    @Test
    public void homeActionRowLabelsHoldOneLineAtNarrowPhoneWidth() {
        assertOneLineRow(1.0f, 393);
    }

    @Test
    public void homeActionRowLabelsHoldOneLineWithLargeSystemFont() {
        assertOneLineRow(1.3f, 393);
    }
}
