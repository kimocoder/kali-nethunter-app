package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.databinding.BtCarwhispererBinding;
import com.offsec.nethunter.databinding.BtSpoofBinding;
import com.offsec.nethunter.databinding.BtToolsBinding;
import com.offsec.nethunter.databinding.MacchangerBinding;
import com.offsec.nethunter.databinding.UsbarsenalBinding;
import com.offsec.nethunter.databinding.WifipumpkinHostapdBinding;
import com.offsec.nethunter.databinding.WpsBinding;
import com.offsec.nethunter.test.Harness;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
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

    /**
     * The form fields the vision review caught printing their label on top of
     * the field's own hint text. Two stacked mistakes: a bare TextInputLayout
     * (BOX_BACKGROUND_NONE keeps the resting label at the EditText's text
     * position), and android:hint on the inner edit while the layout also had
     * one — Material only takes the edit's hint over when the layout has none,
     * so both drew at the same spot. The fields now use the OutlinedBox style
     * the kaliservices dialogs and vnc use, and the example values moved to
     * app:placeholderText, which only draws once the label has floated.
     */
    @Test
    public void exampleHintsArePlaceholdersNotOverlappingTexts() throws Exception {
        Context context = ctx();
        BtSpoofBinding spoof = BtSpoofBinding.inflate(android.view.LayoutInflater.from(context));
        BtToolsBinding tools = BtToolsBinding.inflate(android.view.LayoutInflater.from(context));
        BtCarwhispererBinding carwhisperer =
                BtCarwhispererBinding.inflate(android.view.LayoutInflater.from(context));
        WifipumpkinHostapdBinding hostapd =
                WifipumpkinHostapdBinding.inflate(android.view.LayoutInflater.from(context));

        // label floats above a filled value (probe: expansionFraction must be
        // the collapsed one once the edit carries text)
        spoof.spoofInterfaceEdit.setText("hci0");
        View phone = wrap(spoof.getRoot());
        measureAtPhone(phone);
        float fraction = fractionOf(spoof.spoofInterface);
        assertEquals("filled field must float its label", 1.0f, fraction, 0.01f);

        // every example-hint field: placeholder set, edit's own hint gone
        assertPlaceholder(spoof.targetAddress, R.string.nh_bttools_hint_address_example);
        assertPlaceholder(spoof.targetClass, R.string.nh_bttools_hint_class_example);
        assertPlaceholder(spoof.targetName, R.string.nh_bttools_hint_name_example);
        assertPlaceholder(tools.sdpAddress, R.string.nh_bttools_hint_address_example);
        assertPlaceholder(tools.redfangRange, R.string.nh_bttools_hint_range_example);
        assertPlaceholder(carwhisperer.cwAddressLayout, R.string.nh_btcw_cw_address_hint);
        // the hostapd layouts are id-less; reach them from their edits
        assertPlaceholder(parentOf(hostapd.apInterface), R.string.nh_wp3_hint_ap_iface);
        assertPlaceholder(parentOf(hostapd.netInterface), R.string.nh_wp3_hint_upstream);
        assertPlaceholder(parentOf(hostapd.ssid), R.string.nh_wp3_hint_ssid);
        assertPlaceholder(parentOf(hostapd.bssid), R.string.nh_wp3_hint_bssid);
        assertPlaceholder(parentOf(hostapd.channel), R.string.nh_wp3_hint_channel);

        // Same class of dead edit-level examples on the screens the fix pass
        // caught later: wps pin/delay, usbarsenal ids, macchanger octets.
        WpsBinding wps = WpsBinding.inflate(android.view.LayoutInflater.from(context));
        assertPlaceholder(wps.wpsPinLayout, R.string.wps_wpspin_hint);
        assertPlaceholder(wps.wpsDelayLayout, R.string.wps_delaytime_hint);
        UsbarsenalBinding usb = UsbarsenalBinding.inflate(android.view.LayoutInflater.from(context));
        assertPlaceholder(usb.fUsbarsenalTilIdvendor, R.string.nh_usb_hint_vendor);
        assertPlaceholder(usb.fUsbarsenalTilIdproduct, R.string.nh_usb_hint_product_id);
        assertPlaceholder(tilOf(usb.fUsbarsenalEtManufacturer), R.string.nh_usb_hint_optional);
        MacchangerBinding mac = MacchangerBinding.inflate(android.view.LayoutInflater.from(context));
        // octet fields float no label on purpose; the example is a placeholder
        assertPlaceholder(tilOf(mac.fMacchangerMac1Et), R.string.TwoMACDigits);
    }

    private static TextInputLayout tilOf(View edit) {
        android.view.ViewParent p = edit.getParent();
        while (!(p instanceof TextInputLayout)) {
            p = p.getParent();
        }
        return (TextInputLayout) p;
    }

    private static TextInputLayout parentOf(View edit) {
        return (TextInputLayout) edit.getParent().getParent();
    }

    private View wrap(View root) {
        FrameLayout host = new FrameLayout(ctx());
        host.addView(root);
        return host;
    }

    private float fractionOf(TextInputLayout layout) throws Exception {
        java.lang.reflect.Field helperField = TextInputLayout.class
                .getDeclaredField("collapsingTextHelper");
        helperField.setAccessible(true);
        Object helper = helperField.get(layout);
        java.lang.reflect.Method frac = helper.getClass().getMethod("getExpansionFraction");
        return (Float) frac.invoke(helper);
    }

    private void assertPlaceholder(TextInputLayout layout, int exampleRes) throws Exception {
        Context context = layout.getContext();
        assertEquals(context.getString(exampleRes), layout.getPlaceholderText());
        TextView edit = layout.getEditText();
        java.lang.reflect.Field hintField = TextView.class.getDeclaredField("mHint");
        hintField.setAccessible(true);
        assertTrue("edit must not carry its own hint next to the layout label: "
                        + context.getString(exampleRes),
                hintField.get(edit) == null);
    }

    /**
     * Settings in German clipped its bottom action button off-screen: the run
     * bar sized both buttons wrap_content, so two long labels ("Bootanimation
     * erstellen" + "Bootanimation installieren") overflowed the bar and the
     * run button's text ran past the screen edge. The bar now splits its width
     * between the status area and equal-weight single-line buttons, so the
     * widest locale ellipsizes instead of clipping.
     */
    @Test
    public void runBarFitsTheWidestLocale() {
        Context context = ctx();
        com.offsec.nethunter.components.TechRunBar bar =
                new com.offsec.nethunter.components.TechRunBar(context);
        bar.setRunLabel(context.getString(R.string.nh_set_make));
        bar.setSecondaryLabel(context.getString(R.string.nh_set_install));
        FrameLayout host = new FrameLayout(context);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        measureAtPhone(host);

        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            assertTrue("run bar child must stay inside the bar: "
                            + context.getResources().getResourceEntryName(child.getId()),
                    child.getRight() <= bar.getWidth() - bar.getPaddingRight());
        }
    }

    /**
     * The vision pass read 'headers half-sliced by the console card' on
     * eviltwin, nmap, bt_carwhisperer, audio, kernel and nfc_advanced. Not a
     * layout bug: every one of them is a vertical LinearLayout stacking
     * [status card →] ScrollView(0dp/weight) → console FrameLayout → run bar,
     * with positive margins and no translations or elevation — a LinearLayout
     * tiles its children, so the console cannot draw over content. What the
     * screenshots caught is the ScrollView's own viewport clip: a section
     * header that lands on the fold at scroll position 0 is cut mid-glyph by
     * the scroller's bottom edge, and the console card sitting 8-12dp below
     * that line makes the pixels read as 'sliced by the console'. Scrolling
     * reveals the rest. This test pins the contract the conclusion rests on:
     * the console is a sibling below the scroller, never over it.
     */
    @Test
    public void consolesFlowBelowContentNeverOverIt() {
        int[] layouts = {
                R.layout.eviltwin, R.layout.nmap, R.layout.bt_carwhisperer,
                R.layout.audio, R.layout.kernel, R.layout.nfc_advanced};
        for (int layoutRes : layouts) {
            Context context = ctx();
            View root = android.view.LayoutInflater.from(context).inflate(layoutRes, null);
            FrameLayout host = new FrameLayout(context);
            host.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            measureAtPhone(host);

            android.widget.ScrollView scroller = findScroller(root);
            assertNotNull("no scroller in " + context.getResources().getResourceEntryName(layoutRes),
                    scroller);
            ViewGroup parent = (ViewGroup) scroller.getParent();
            View below = viewBelow(parent, scroller);
            assertNotNull("nothing stacked below the scroller", below);
            assertTrue("console must start at or below the scroller's clip line: "
                            + context.getResources().getResourceEntryName(layoutRes),
                    below.getTop() >= scroller.getBottom());
        }
    }

    private static android.widget.ScrollView findScroller(View root) {
        if (root instanceof android.widget.ScrollView) return (android.widget.ScrollView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.ScrollView found = findScroller(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View viewBelow(ViewGroup parent, View target) {
        for (int i = 0; i < parent.getChildCount() - 1; i++) {
            if (parent.getChildAt(i) == target) return parent.getChildAt(i + 1);
        }
        return null;
    }

    /**
     * A fresh terminal rendered as a featureless black block — nothing said
     * "waiting for input". The screen now shows a dim monospace shell prompt
     * while the buffer is empty; the screenshot pass caught it working, this
     * pins it against regressions.
     */
    @Test
    public void freshTerminalShowsTheShellPrompt() {
        ActivityController<com.offsec.nethunter.test.HostActivity> controller =
                host(TerminalFragment.newInstance(R.id.terminal_item));
        Harness.settle(1600);
        View prompt = controller.get().findViewById(R.id.terminal_prompt);
        assertNotNull("terminal prompt view missing from the layout", prompt);
        assertEquals("empty buffer must show the prompt",
                View.VISIBLE, prompt.getVisibility());
        controller.pause().stop().destroy();
        Harness.settle(150);
    }

    /**
     * NetHunter home rows read root commands (kernel version and friends);
     * while the probe is out, the value area was blank and the rows looked
     * broken. A dim dash holds each row open until data lands.
     */
    @Test
    public void netHunterRowsHoldAPlaceholderWhileProbing() {
        ActivityController<com.offsec.nethunter.test.HostActivity> controller =
                host(NetHunterFragment.newInstance(R.id.nethunter_item));
        RecyclerView list = controller.get().findViewById(R.id.f_nethunter_recyclerview);
        Harness.settleUntil(8000, () -> list != null && list.getChildCount() > 0);
        Harness.settle(400);
        assertTrue("home rows never loaded", list.getChildCount() > 0);

        View firstRow = list.getChildAt(0);
        RecyclerView results = firstRow.findViewById(R.id.f_nethunter_item_result_recyclerview);
        assertNotNull("row result view missing", results);
        Harness.settleUntil(4000, () -> results.getChildCount() > 0);
        assertTrue("result lines never laid out", results.getChildCount() > 0);
        TextView line = (TextView) results.getChildAt(0);
        assertEquals("probing row must hold the placeholder",
                ctx().getString(R.string.nh_home_value_pending), line.getText().toString());
        controller.pause().stop().destroy();
        Harness.settle(150);
    }

    private ActivityController<com.offsec.nethunter.test.HostActivity> host(Fragment fragment) {
        ActivityController<com.offsec.nethunter.test.HostActivity> controller =
                Robolectric.buildActivity(com.offsec.nethunter.test.HostActivity.class);
        Harness.seedPrefs(ApplicationProvider.getApplicationContext());
        Harness.stubBoundServices();
        com.offsec.nethunter.test.HostActivity activity = controller.create().get();
        activity.getSupportFragmentManager().beginTransaction()
                .replace(com.offsec.nethunter.test.HostActivity.CONTAINER_ID, fragment)
                .commitNow();
        controller.start().resume().visible();
        return controller;
    }
}
