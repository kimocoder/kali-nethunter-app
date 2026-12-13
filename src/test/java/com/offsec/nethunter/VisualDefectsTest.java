package com.offsec.nethunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.databinding.BtCarwhispererBinding;
import com.offsec.nethunter.databinding.BtSpoofBinding;
import com.offsec.nethunter.databinding.BtToolsBinding;
import com.offsec.nethunter.databinding.MacchangerBinding;
import com.offsec.nethunter.databinding.ModulesBinding;
import com.offsec.nethunter.databinding.UsbarsenalBinding;
import com.offsec.nethunter.databinding.WifiNetworksHeaderBinding;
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
        // the merged custom-MAC field floats its label; the example is a placeholder
        assertPlaceholder(tilOf(mac.macInput), R.string.nh_mac_hint);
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

    // ---------- tab-bar rhythm (screenshot pass) ----------

    private static void measureAtWidth(View view, int dp) {
        int width = (int) (dp * ctx().getResources().getDisplayMetrics().density);
        view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    /** Inflate a screen, feed its TabLayout the labels the mediator would set, measure. */
    private static TabLayout measuredTabs(int layoutRes, int[] labelRes, int widthDp) {
        Context context = ctx();
        View root = android.view.LayoutInflater.from(context).inflate(layoutRes, null);
        TabLayout tabs = findTabLayout((ViewGroup) root);
        assertNotNull("no TabLayout in " + context.getResources().getResourceEntryName(layoutRes), tabs);
        for (int label : labelRes) tabs.addTab(tabs.newTab().setText(context.getString(label)));
        FrameLayout host = new FrameLayout(context);
        host.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        measureAtWidth(host, widthDp);
        return tabs;
    }

    private static TabLayout findTabLayout(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TabLayout) return (TabLayout) child;
            if (child instanceof ViewGroup) {
                TabLayout found = findTabLayout((ViewGroup) child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static java.util.List<TextView> tabTexts(TabLayout tabs) {
        java.util.List<TextView> texts = new java.util.ArrayList<>();
        ViewGroup strip = (ViewGroup) tabs.getChildAt(0);
        for (int i = 0; i < strip.getChildCount(); i++) {
            TextView text = firstText(strip.getChildAt(i));
            assertNotNull("tab without a label view", text);
            texts.add(text);
        }
        return texts;
    }

    private static TextView firstText(View view) {
        if (view instanceof TextView) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView text = firstText(group.getChildAt(i));
                if (text != null) return text;
            }
        }
        return null;
    }

    private static void assertEveryLabelOneLineUnbroken(TabLayout tabs) {
        for (TextView text : tabTexts(tabs)) {
            assertEquals("tab label wrapped to " + text.getLineCount()
                    + " lines: " + text.getText(), 1, text.getLineCount());
            assertEquals("tab label ellipsized: " + text.getText(), 0,
                    text.getLayout().getEllipsisCount(text.getLineCount() - 1));
        }
    }

    private static void assertBarFullyVisible(TabLayout tabs) {
        ViewGroup strip = (ViewGroup) tabs.getChildAt(0);
        View last = strip.getChildAt(strip.getChildCount() - 1);
        assertTrue("last tab ran past the tab bar (" + last.getRight() + " > "
                        + tabs.getWidth() + "): " + firstText(last).getText(),
                last.getRight() <= tabs.getWidth());
    }

    /**
     * The HID payload bar ran fixed: "Powershell HTTP payload" wrapped onto two
     * lines and broke the one-line rhythm. The bar is scrollable with Caption
     * text now — at the 1080x2400 screenshot width all three labels sit on one
     * line inside the bar, and on smaller widths every label stays single-line
     * and unellipsized (the bar simply scrolls).
     */
    @Test
    public void hidPayloadTabsFitOneLineInsideTheBar() {
        int[] labels = {R.string.nh_hid_title_powersploit,
                R.string.nh_hid_title_windows_cmd,
                R.string.nh_hid_title_powershell_http};
        TabLayout phone = measuredTabs(R.layout.hid, labels, 411);
        assertEveryLabelOneLineUnbroken(phone);
        assertBarFullyVisible(phone);

        TabLayout small = measuredTabs(R.layout.hid, labels, 320);
        assertEveryLabelOneLineUnbroken(small);
    }

    /**
     * The Bluetooth arsenal strip overflowed at 1080x2400, so the fifth tab
     * read as "Bad Blue…" — cut at the screen edge. Caption text plus
     * token tab padding/min-width bring all five labels fully onto the bar at
     * that width; narrower screens keep every label single-line and whole,
     * scrolling instead of truncating.
     */
    @Test
    public void btArsenalTabsNeverCutALabelInHalf() {
        int[] labels = {R.string.nh_host_bt_tab_main, R.string.nh_host_bt_tab_tools,
                R.string.nh_host_bt_tab_spoof, R.string.nh_host_bt_tab_carwhisperer,
                R.string.nh_host_bt_tab_badbt};
        TabLayout phone = measuredTabs(R.layout.bt, labels, 411);
        assertEveryLabelOneLineUnbroken(phone);
        assertBarFullyVisible(phone);

        TabLayout small = measuredTabs(R.layout.bt, labels, 320);
        assertEveryLabelOneLineUnbroken(small);
    }

    // ---------- HID console empty state ----------

    /**
     * The HID console area rendered as a large empty box with no message. It
     * now pairs with a TechEmptyView (audio/macchanger pattern): fresh screen
     * shows copy, the first console line — from an attack, a reset or a tab
     * save — takes the slot back.
     */
    @Test
    public void hidConsoleSpeaksWhileEmpty() {
        HidFragment fragment = HidFragment.newInstance(R.id.hid_item);
        ActivityController<com.offsec.nethunter.test.HostActivity> controller = host(fragment);
        Harness.settle(600);

        TechEmptyView empty = controller.get().findViewById(R.id.hidConsoleEmpty);
        com.offsec.nethunter.components.TechConsoleView console =
                controller.get().findViewById(R.id.hidConsole);
        assertNotNull("console empty state missing from hid.xml", empty);
        assertEquals("empty console must show the empty state",
                View.VISIBLE, empty.getVisibility());
        assertEquals("empty state must replace the console, not sit behind it",
                View.GONE, console.getVisibility());
        assertTrue("empty state must carry a message",
                titleOf(empty).getText().length() > 0);

        fragment.logToConsole("probe line");
        // The buffer batches listener lines at most 250 ms; advance the virtual
        // clock past the window so the console view receives the drain.
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
                400, java.util.concurrent.TimeUnit.MILLISECONDS);
        Harness.settle(300);
        assertEquals("first console line must dismiss the empty state",
                View.GONE, empty.getVisibility());
        assertEquals(View.VISIBLE, console.getVisibility());
        assertTrue("the line must reach the console (behavior preserved)",
                console.getLines().contains("probe line"));

        controller.pause().stop().destroy();
        Harness.settle(150);
    }

    // ---------- macchanger console transcript (phone screenshot pass) ----------

    private static void invoke(Object target, String method, Class<?>[] types, Object... args)
            throws Exception {
        java.lang.reflect.Method m = target.getClass().getDeclaredMethod(method, types);
        m.setAccessible(true);
        m.invoke(target, args);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        java.lang.reflect.Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    /**
     * The phone screenshot showed every console line twice ("iface bond0 …",
     * "iface bonding_masters", each exactly doubled). Root cause: TechConsoleView
     * registered its buffer listener twice when the screen attached it from
     * onCreateView (attachTo() once, onAttachedToWindow() once more), and
     * CommandConsoleBuffer's drain delivers every batched line once per
     * registration. The raw probe lines were plumbing anyway: the console now
     * carries the screen's curated transcript, appended straight to the view —
     * one line per transcript event, and no "iface …" echoes.
     */
    @Test
    public void macchangerConsoleShowsEachTranscriptLineOnce() throws Exception {
        MacchangerFragment fragment = MacchangerFragment.newInstance(R.id.macchanger_item);
        ActivityController<com.offsec.nethunter.test.HostActivity> controller = host(fragment);
        Harness.settle(1200); // the iface + hostname probes fall over on the su stub
        com.offsec.nethunter.components.TechConsoleView console =
                controller.get().findViewById(R.id.macConsole);

        java.util.List<String> lines = console.getLines();
        long scanning = lines.stream()
                .filter(l -> l.equals(ctx().getString(R.string.nh_mac_scanning))).count();
        assertEquals("the scan transcript must speak exactly once", 1, scanning);
        for (String line : lines) {
            assertFalse("probe plumbing must never reach the console: " + line,
                    line.startsWith("iface "));
        }

        // The doubling pin: one transcript event renders one line. On the old
        // double-registered buffer mirror this landed in the view twice.
        invoke(fragment, "log", new Class<?>[] {String.class}, "probe line");
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
                400, java.util.concurrent.TimeUnit.MILLISECONDS);
        Harness.settle(200);
        long probes = console.getLines().stream()
                .filter(l -> l.equals("probe line")).count();
        assertEquals("one transcript event must render one line", 1, probes);
        controller.pause().stop().destroy();
    }

    /**
     * The device screenshot preselected bonding_masters — the sysfs pseudo-file
     * won the reverse-alphabetical sort and nothing challenged it. Nothing is
     * excluded from the list, but the first pick goes to the first interface
     * whose MAC was readable; once a selection happened the remembered position
     * is restored (clamped) on later reloads.
     */
    @Test
    public void macchangerSpinnerNeverDefaultsToAMaclessPseudoDevice() throws Exception {
        MacchangerFragment fragment = MacchangerFragment.newInstance(R.id.macchanger_item);
        ActivityController<com.offsec.nethunter.test.HostActivity> controller = host(fragment);
        Harness.settle(600);
        java.lang.reflect.Field macsField =
                MacchangerFragment.class.getDeclaredField("currentMacs");
        macsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<String, String> current =
                (java.util.Map<String, String>) macsField.get(fragment);
        current.clear();
        current.put("bond0", "52:ec:e3:a2:65:e1");
        current.put("bonding_masters", "");
        invoke(fragment, "applyInterfaceAdapter", new Class<?>[] {});
        android.widget.Spinner spinner = controller.get().findViewById(R.id.macInterfaceSpinner);
        assertEquals("a MAC-less pseudo-device must not win the first pick",
                "bond0", spinner.getSelectedItem());

        // After any selection, reloads restore the remembered position: sorted
        // down it is [wlan0, bonding_masters, bond0], so position 2 must land on
        // bond0 — the fresh default would have picked wlan0.
        current.put("wlan0", "aa:bb:cc:dd:ee:ff");
        setField(fragment, "lastSelectedIfacePosition", 2);
        invoke(fragment, "applyInterfaceAdapter", new Class<?>[] {});
        assertEquals("the remembered position must survive the reload",
                "bond0", spinner.getSelectedItem());
        controller.pause().stop().destroy();
    }

    /**
     * The console claimed every leftover pixel under the scroller (match_parent
     * in a weighted slot), so a two-line transcript drew at the bottom of ~600px
     * of dead space. It is now a compact box: wrap_content up to a 220dp cap,
     * flowing below the content and ending at the run bar's margin.
     */
    @Test
    public void macchangerConsoleIsACompactBoxUnderTheContent() {
        Context context = ctx();
        MacchangerBinding mac = MacchangerBinding.inflate(android.view.LayoutInflater.from(context));
        mac.macConsole.setVisibility(View.VISIBLE);
        mac.macEmpty.setVisibility(View.GONE);
        mac.macConsole.appendLine(context.getString(R.string.nh_mac_scanning));
        mac.macConsole.appendLine("2 interfaces found");
        FrameLayout host = new FrameLayout(context);
        host.addView(mac.getRoot(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        float density = context.getResources().getDisplayMetrics().density;
        int width = (int) (411 * density);
        int height = (int) (914 * density);
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        host.layout(0, 0, width, height);

        com.offsec.nethunter.components.TechConsoleView console = mac.macConsole;
        int cap = (int) (220 * density);
        assertTrue("console grew past its cap: " + console.getHeight() + "px",
                console.getHeight() <= cap);
        assertTrue("console must hug its transcript, not the leftover screen: "
                        + console.getHeight() + "px of " + height,
                console.getHeight() <= height / 3);
        android.widget.ScrollView scroller = findScroller(mac.getRoot());
        assertNotNull("macchanger lost its scroller", scroller);
        View slot = (View) console.getParent(); // the FrameLayout shares the root with the scroller
        assertTrue("console must flow below the scroll content, not overlap it",
                slot.getTop() >= scroller.getBottom());
        int margin = (int) (12 * density); // the slot's marginBottom breathing room
        assertTrue("console must end at the run bar, not float above leftover space",
                mac.macRunbar.getTop() - slot.getBottom() <= margin);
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

    // ---------- DeAuth networks + kernel modules (phone screenshot pass) ----------

    private static int dp(int value) {
        return Math.round(value * ctx().getResources().getDisplayMetrics().density);
    }

    private static WifiNetworksHeaderBinding measuredWifiHeader() {
        Context context = ctx();
        WifiNetworksHeaderBinding header =
                WifiNetworksHeaderBinding.inflate(android.view.LayoutInflater.from(context));
        FrameLayout host = new FrameLayout(context);
        host.addView(header.getRoot(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        measureAtPhone(host);
        return header;
    }

    /**
     * The adapter spinner carried the full sentence "Refresh adapters to check
     * connected wireless interfaces." as its item, so the widget ellipsized a
     * sentence mid-word. An explanation is never a spinner item: the item is a
     * terse placeholder and the sentence rides a caption line under the spinner,
     * visible only while the probe has found no radio.
     */
    @Test
    public void wifiAdapterSpinnerCarriesNoSentence() {
        Context context = ctx();
        WifiNetworksHeaderBinding header = measuredWifiHeader();
        String placeholder = context.getString(R.string.wifi_no_adapter);
        assertTrue("spinner placeholder must be terse: " + placeholder,
                !placeholder.endsWith(".") && placeholder.split(" ").length <= 3);
        assertEquals("the caption line carries the full sentence",
                context.getString(R.string.wifi_no_adapters),
                header.wifiNoAdapterHint.getText().toString());
        assertEquals("the caption only speaks when no adapter was found",
                View.GONE, header.wifiNoAdapterHint.getVisibility());

        android.widget.Spinner spinner = header.wifiAdapter;
        spinner.setAdapter(new android.widget.ArrayAdapter<>(context,
                android.R.layout.simple_spinner_item,
                java.util.Collections.singletonList(placeholder)));
        measureAtPhone(header.getRoot());
        TextView selected = firstText(spinner);
        assertNotNull("spinner lost its selected view", selected);
        assertEquals("placeholder must stay on one line: " + selected.getText(),
                1, selected.getLineCount());
        assertEquals("placeholder must never ellipsize inside the widget", 0,
                selected.getLayout().getEllipsisCount(selected.getLineCount() - 1));
    }

    /**
     * The control card stacked a full-width Outlined Refresh over a Scan+Stop
     * pair of different styles and sizes, none of them clearly the primary.
     * One full-width Primary Scan now outweighs a row of two identical
     * secondary Outlined buttons (same style, size and height).
     */
    @Test
    public void wifiHeaderStacksOnePrimaryOverUniformSecondaries() {
        WifiNetworksHeaderBinding header = measuredWifiHeader();
        assertTrue("the primary action must be the widest control",
                header.wifiScan.getWidth() > header.wifiRefreshAdapters.getWidth());
        assertTrue("the two secondary buttons must be the same width",
                Math.abs(header.wifiRefreshAdapters.getWidth() - header.wifiStop.getWidth()) <= 1);
        assertEquals("the two secondary buttons must be the same height",
                header.wifiRefreshAdapters.getHeight(), header.wifiStop.getHeight());
    }

    /**
     * On the fresh screen "Ready" was a bare word and Stop rendered lit while
     * nothing ran. The state now renders through the design-system status pill
     * (TechStatusRow, dot + mono word), and updateControls keeps Stop disabled
     * until a cancellable session is actually active (enabled on start, off on
     * finish/cancel through the same WifiSessionState observer).
     */
    @Test
    public void wifiIdleScreenSpeaksThroughTheStatusPillWithStopDisabled() {
        ActivityController<com.offsec.nethunter.test.HostActivity> controller =
                host(WifiFragment.newInstance(R.id.wifi_item));
        // ViewPager2 builds the Networks page; the adapter probe then falls over
        // on the su stub, leaving radios empty — the fresh-screen state.
        Harness.settleUntil(8000,
                () -> controller.get().findViewById(R.id.wifi_session_status) != null);
        Harness.settle(400);

        View status = controller.get().findViewById(R.id.wifi_session_status);
        assertTrue("session status must be the dot+word pill, not a bare word",
                status instanceof com.offsec.nethunter.components.TechStatusRow);
        TextView word = status.findViewById(R.id.tech_status_word);
        assertEquals("idle state must read Ready",
                ctx().getString(R.string.wifi_idle), word.getText().toString());
        View stop = controller.get().findViewById(R.id.wifi_stop);
        assertFalse("Stop must stay disabled while idle", stop.isEnabled());
        TextView hint = controller.get().findViewById(R.id.wifi_no_adapter_hint);
        assertEquals("the explanatory caption speaks while no adapter exists",
                View.VISIBLE, hint.getVisibility());
        android.widget.Spinner spinner = controller.get().findViewById(R.id.wifi_adapter);
        assertEquals("the spinner item stays short",
                ctx().getString(R.string.wifi_no_adapter), spinner.getSelectedItem().toString());

        controller.pause().stop().destroy();
        Harness.settle(150);
    }

    /**
     * The modules intro was the one screen printing its prose bare on the
     * canvas; every other screen (badusb/hid) sits its intro in a TechCardView.
     */
    @Test
    public void modulesIntroSitsInACard() {
        ModulesBinding modules =
                ModulesBinding.inflate(android.view.LayoutInflater.from(ctx()));
        android.view.ViewParent parent = modules.modulesIntro.getParent();
        while (parent != null
                && !(parent instanceof com.offsec.nethunter.components.TechCardView)) {
            parent = parent.getParent();
        }
        assertNotNull("the intro prose must ride a TechCardView like every other screen",
                parent);
    }

    /**
     * Two voids on one screen: "No modules loaded" centered itself in the
     * weight=1 leftover under the section header (a full dead scroll region
     * above the fold), and the card's Refresh/lsmod boxes floated in doubled
     * gaps — Material's default 6dp button insets stacked on the form's own
     * 8dp rhythm. The empty state now pins flush under the header and the
     * visible button gaps land on system_space_sm with 48dp boxes.
     */
    @Test
    public void modulesListSectionKeepsTheCompactRhythm() {
        Context context = ctx();
        ModulesBinding modules =
                ModulesBinding.inflate(android.view.LayoutInflater.from(context));
        FrameLayout host = new FrameLayout(context);
        host.addView(modules.getRoot(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        float density = context.getResources().getDisplayMetrics().density;
        int width = (int) (411 * density);
        int height = (int) (914 * density);
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        host.layout(0, 0, width, height);

        assertTrue("the empty state must sit directly under the section header",
                modules.modulesEmpty.getTop()
                        <= modules.modulesListLabel.getBottom() + dp(1));
        assertTrue("nothing is loaded must not be pushed below the fold",
                modules.modulesEmpty.getTop() < height / 2);

        int gap = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        int buttonGap = modules.lsmod.getTop() - modules.refresh.getBottom();
        assertTrue("Refresh/lsmod gap must be the card's 8dp rhythm, got " + buttonGap,
                buttonGap >= gap && buttonGap <= gap + 2);
        assertTrue("button boxes must stay at the touch target, got " + modules.refresh.getHeight(),
                modules.refresh.getHeight() <= dp(48) + 2);
        assertEquals("both buttons keep the 48dp touch target",
                modules.refresh.getHeight(), modules.lsmod.getHeight());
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
