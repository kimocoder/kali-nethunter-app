package com.offsec.nethunter.utils;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.core.view.ViewConfigurationCompat;

import java.util.ArrayList;
import java.util.List;

/** Round-screen helpers for the watch build: crown scrolling, haptic tick, fullscreen menu. */
public final class WatchUi {
    private WatchUi() {}

    /** True on Wear OS watches: everything in this class is only used there. */
    public static boolean isWatch(android.content.Context c) {
        return c.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_WATCH);
    }

    public static boolean isRotary(MotionEvent ev) {
        return ev.getAction() == MotionEvent.ACTION_SCROLL
                && ev.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER);
    }

    /** Scrolls [target] for a crown event, with the launcher-like tick when it moves. */
    public static boolean scroll(View target, MotionEvent ev, Context c) {
        if (target == null || !isRotary(ev)) return false;
        int px = (int) (-ev.getAxisValue(MotionEvent.AXIS_SCROLL)
                * ViewConfigurationCompat.getScaledVerticalScrollFactor(ViewConfiguration.get(c), c));
        if (px == 0) return true;
        int dir = px > 0 ? 1 : -1;
        if (target instanceof AbsListView) {
            AbsListView lv = (AbsListView) target;
            if (lv.canScrollList(dir)) { lv.scrollListBy(px); tick(c); }
        } else if (target.canScrollVertically(dir)) {
            target.scrollBy(0, px);
            tick(c);
        }
        return true;
    }

    /** Finds the largest visible vertically scrollable view inside [root] (or null). */
    public static View findScrollable(View root) {
        View[] best = new View[1];
        int[] bestArea = new int[1];
        walk(root, best, bestArea);
        return best[0];
    }

    private static void walk(View v, View[] best, int[] bestArea) {
        if (v == null || v.getVisibility() != View.VISIBLE || !v.isShown()) return;
        if (v.canScrollVertically(1) || v.canScrollVertically(-1)) {
            // only the part actually on screen counts: a ViewPager keeps its other pages laid out
            // off to the side, and those must not steal the crown from the page being shown
            android.graphics.Rect r = new android.graphics.Rect();
            int area = v.getGlobalVisibleRect(r) ? r.width() * r.height() : 0;
            if (area > bestArea[0]) { bestArea[0] = area; best[0] = v; }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), best, bestArea);
        }
    }

    public static void tick(Context c) {
        // ContextCompat lookup keeps the pre-API-23 string path without the deprecated constant
        Vibrator v = androidx.core.content.ContextCompat.getSystemService(c, Vibrator.class);
        if (v == null || !v.hasVibrator()) return;
        if (Build.VERSION.SDK_INT >= 33
                && v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
            VibrationEffect e = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK).compose();
            v.vibrate(e, new VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK).build());
        } else if (Build.VERSION.SDK_INT >= 29) {
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
        }
    }

    /**
     * Shows the activity's options menu as a fullscreen, centred, crown-scrollable
     * list (the phone popup ran past the round edges). Picks are routed exactly
     * like a normal options-menu selection, so fragments keep handling them.
     */
    public static void showMenu(Activity a, Menu menu) {
        showMenu(a, menu, null);
    }

    /** @return false when the menu has nothing to show */
    public static boolean showMenu(Activity a, Menu menu, @androidx.annotation.Nullable CharSequence title) {
        if (menu == null) return false;
        List<MenuItem> items = new ArrayList<>();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem it = menu.getItem(i);
            if (!it.isVisible()) continue;
            if (it.hasSubMenu()) {
                SubMenu s = it.getSubMenu();
                for (int j = 0; j < s.size(); j++) {
                    MenuItem si = s.getItem(j);
                    if (si.isVisible() && !TextUtils.isEmpty(si.getTitle())) items.add(si);
                }
            } else if (!TextUtils.isEmpty(it.getTitle())) {
                items.add(it);
            }
        }
        if (items.isEmpty()) return false;

        float dp = a.getResources().getDisplayMetrics().density;
        final ListView[] ref = new ListView[1];
        Dialog dialog = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Override
            public boolean dispatchGenericMotionEvent(MotionEvent ev) {
                if (scroll(ref[0], ev, getContext())) return true;
                return super.dispatchGenericMotionEvent(ev);
            }
        };
        ListView list = new ListView(a);
        list.setBackgroundColor(0xFF101418);
        list.setDivider(new ColorDrawable(0x22FFFFFF));
        list.setDividerHeight(1);
        list.setClipToPadding(false);
        list.setPadding((int) (24 * dp), (int) (56 * dp), (int) (24 * dp), (int) (56 * dp));
        list.setVerticalScrollBarEnabled(false);
        list.setFocusable(true);
        list.setFocusableInTouchMode(true);
        TypedValue tv = new TypedValue();
        a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        final int selectable = tv.resourceId;
        list.setAdapter(new ArrayAdapter<MenuItem>(a, 0, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = convertView instanceof TextView ? (TextView) convertView : new TextView(a);
                t.setMinHeight((int) (48 * dp));
                t.setGravity(Gravity.CENTER);
                t.setTextColor(0xFFFFFFFF);
                t.setTextSize(15f);
                t.setMaxLines(2);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setPadding((int) (8 * dp), 0, (int) (8 * dp), 0);
                if (selectable != 0) t.setBackgroundResource(selectable);
                t.setText(items.get(position).getTitle());
                return t;
            }
        });
        if (!TextUtils.isEmpty(title)) {
            TextView h = new TextView(a);
            h.setText(title);
            h.setGravity(Gravity.CENTER);
            h.setTextColor(0xFFFFFFFF);
            h.setTextSize(13f);
            h.setTypeface(h.getTypeface(), android.graphics.Typeface.BOLD);
            h.setPadding(0, 0, 0, (int) (8 * dp));
            list.addHeaderView(h, null, false);
        }
        list.setOnItemClickListener((p, v, position, id) -> {
            int i = position - list.getHeaderViewsCount();
            if (i < 0 || i >= items.size()) return;
            dialog.dismiss();
            a.onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, items.get(i));
        });
        ref[0] = list;
        dialog.setContentView(list);
        dialog.show();
        list.requestFocus();
        return true;
    }


    /**
     * Wear-style focus effect for a vertical list: the row at the screen centre is full size,
     * rows towards the top/bottom edge shrink and fade (like ScalingLazyColumn).
     */
    public static void scaleFromCentre(androidx.recyclerview.widget.RecyclerView rv) {
        scaleFromCentre(rv, false);
    }

    /**
     * @param highlightFocused also moves the menu's "checked" accent onto the row nearest the centre.
     *        Appcompat's MenuView.ItemView has no public counterpart; the restricted interface is
     *        the only way to reach the menu row views Wear's focus pass needs.
     */
    @android.annotation.SuppressLint("RestrictedApi")
    public static void scaleFromCentre(androidx.recyclerview.widget.RecyclerView rv, boolean highlightFocused) {
        rv.setTag(TAG_FOCUS, Boolean.TRUE);
        Runnable apply = () -> {
            int[] loc = new int[2];
            rv.getLocationOnScreen(loc);
            float screenCy = rv.getResources().getDisplayMetrics().heightPixels / 2f;
            float half = screenCy;
            for (int i = 0; i < rv.getChildCount(); i++) {
                View c = rv.getChildAt(i);
                // distance from the screen centre to the nearest edge of the row:
                // a tall block that covers the centre stays full size
                float top = loc[1] + c.getTop(), bottom = loc[1] + c.getBottom();
                float gap = screenCy < top ? top - screenCy : (screenCy > bottom ? screenCy - bottom : 0f);
                float d = Math.min(1f, gap / (half * 0.75f));
                float k = (float) Math.pow(d, 1.4);
                float scale = 1f - 0.45f * k;
                c.setPivotX(c.getWidth() / 2f);
                c.setPivotY(c.getHeight() / 2f);
                c.setScaleX(scale);
                c.setScaleY(scale);
                c.setAlpha(1f - 0.72f * k);
            }
            if (highlightFocused) {
                View best = null;
                float bestD = Float.MAX_VALUE;
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View c = rv.getChildAt(i);
                    if (!(c instanceof androidx.appcompat.view.menu.MenuView.ItemView)
                            && c.findViewWithTag(FOCUS_TITLE) == null) continue;
                    float cy = loc[1] + (c.getTop() + c.getBottom()) / 2f;
                    View title = c.findViewWithTag(FOCUS_TITLE);
                    if (title != null) {
                        // tall blocks: judge focus by the title the eye actually follows
                        int[] tl = new int[2];
                        title.getLocationOnScreen(tl);
                        cy = tl[1] + title.getHeight() / 2f;
                    }
                    float dd = Math.abs(cy - screenCy);
                    if (dd < bestD) { bestD = dd; best = c; }
                }
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View c = rv.getChildAt(i);
                    if (c instanceof androidx.appcompat.view.menu.MenuView.ItemView) {
                        ((androidx.appcompat.view.menu.MenuView.ItemView) c).setChecked(c == best);
                    } else {
                        View t = c.findViewWithTag(FOCUS_TITLE);
                        if (t instanceof TextView) {
                            TextView tv = (TextView) t;
                            Object orig = tv.getTag(TAG_ORIG_COLOR);
                            if (orig == null) { orig = tv.getTextColors(); tv.setTag(TAG_ORIG_COLOR, orig); }
                            if (c == best) tv.setTextColor(androidx.core.content.ContextCompat.getColor(tv.getContext(), com.offsec.nethunter.R.color.blue));
                            else tv.setTextColor((android.content.res.ColorStateList) orig);
                        }
                    }
                }
            }
        };
        if (highlightFocused) {
            // menu rows: icon + label as one centred group instead of hugging the left edge
            rv.addOnChildAttachStateChangeListener(new androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener() {
                @Override public void onChildViewAttachedToWindow(@androidx.annotation.NonNull View c) { centreMenuRow(c); }
                @Override public void onChildViewDetachedFromWindow(@androidx.annotation.NonNull View c) { }
            });
            for (int i = 0; i < rv.getChildCount(); i++) centreMenuRow(rv.getChildAt(i));
        }
        rv.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@androidx.annotation.NonNull androidx.recyclerview.widget.RecyclerView r, int dx, int dy) { apply.run(); }
        });
        rv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> apply.run());
        rv.getViewTreeObserver().addOnGlobalLayoutListener(apply::run);
        // also per frame: positions change without a layout pass while a parent animates
        // (e.g. the menu sheet sliding down); setScale/Alpha with the same value is a no-op
        rv.getViewTreeObserver().addOnPreDrawListener(() -> { if (rv.isShown()) apply.run(); return true; });
    }

    @android.annotation.SuppressLint("RestrictedApi") // MenuView.ItemView: no public counterpart (see scaleFromCentre)
    private static void centreMenuRow(View c) {
        if (!(c instanceof androidx.appcompat.view.menu.MenuView.ItemView)) return;
        if (c instanceof androidx.appcompat.widget.LinearLayoutCompat) {
            ((androidx.appcompat.widget.LinearLayoutCompat) c).setGravity(Gravity.CENTER);
        } else if (c instanceof android.widget.LinearLayout) {
            ((android.widget.LinearLayout) c).setGravity(Gravity.CENTER);
        } else return;
        View text = c.findViewById(com.google.android.material.R.id.design_menu_item_text);
        if (text == null || text.getLayoutParams() == null) return;
        ViewGroup.LayoutParams lp = text.getLayoutParams();
        if (lp.width == ViewGroup.LayoutParams.WRAP_CONTENT) return;
        lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        if (lp instanceof androidx.appcompat.widget.LinearLayoutCompat.LayoutParams)
            ((androidx.appcompat.widget.LinearLayoutCompat.LayoutParams) lp).weight = 0;
        else if (lp instanceof android.widget.LinearLayout.LayoutParams)
            ((android.widget.LinearLayout.LayoutParams) lp).weight = 0;
        text.setLayoutParams(lp);
    }

    // ---- per-section adaptation for the round screen ----
    private static final float MAX_TEXT_SP = 16f;    // section/card headings
    private static final float MAX_BUTTON_SP = 13f;
    private static final int LIST_TAIL_DP = 60;      // lets the last row scroll up into the circle

    /** Shrinks oversized text, hides square scrollbars and gives vertical lists a scroll tail. */
    public static void adapt(View root) {
        if (root == null) return;
        android.util.DisplayMetrics metrics = root.getResources().getDisplayMetrics();
        float dp = metrics.density;
        // scaledDensity is deprecated; one sp expressed in px is the same scale factor
        float sd = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, metrics);
        walk(root, dp, sd);
    }

    private static void walk(View v, float dp, float sd) {
        if (v instanceof com.google.android.material.tabs.TabLayout) {
            // fixed tabs squeeze 3+ labels into broken words on a 233dp screen
            com.google.android.material.tabs.TabLayout tl = (com.google.android.material.tabs.TabLayout) v;
            tl.setTabMode(com.google.android.material.tabs.TabLayout.MODE_SCROLLABLE);
            // the selected tab lights up in the accent (the theme dimmed it), others stay soft white
            int accent = androidx.core.content.ContextCompat.getColor(v.getContext(), com.offsec.nethunter.R.color.blue);
            tl.setTabTextColors(0xB3FFFFFF, accent);
            tl.setSelectedTabIndicatorColor(accent);
        }
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            float max = (v instanceof android.widget.Button) ? MAX_BUTTON_SP : MAX_TEXT_SP;
            if (t.getTextSize() / sd > max + 0.5f) t.setTextSize(TypedValue.COMPLEX_UNIT_SP, max);
        }
        // a scroller inside another one (e.g. a log box in a scrolling section) is not the list:
        // only the outer one gets the focus effect and the scroll tail
        boolean vList = ((v instanceof android.widget.ScrollView
                || v instanceof androidx.core.widget.NestedScrollView) && !hasScrollingAncestor(v))
                || v instanceof AbsListView
                || (v instanceof androidx.recyclerview.widget.RecyclerView && !(v.getParent() instanceof androidx.core.widget.NestedScrollView)
                    && !(v.getParent() instanceof androidx.viewpager2.widget.ViewPager2)   // pager pages, not a list
                    && !hasScrollingAncestor(v));
        if (vList && v.getTag(TAG_FOCUS) == null) focusEffect(v);
        if (vList && v.getTag(TAG_ADAPTED) == null) {
            v.setTag(TAG_ADAPTED, Boolean.TRUE);
            v.setVerticalScrollBarEnabled(false);
            if (v.getPaddingBottom() < LIST_TAIL_DP * dp / 2) {
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), (int) (LIST_TAIL_DP * dp));
            }
            ((ViewGroup) v).setClipToPadding(false);
        }
        if (v instanceof androidx.recyclerview.widget.RecyclerView && v.getTag(TAG_HOOKED) == null) {
            v.setTag(TAG_HOOKED, Boolean.TRUE);
            ((androidx.recyclerview.widget.RecyclerView) v).addOnChildAttachStateChangeListener(
                    new androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener() {
                        @Override public void onChildViewAttachedToWindow(View child) { walk(child, dp, sd); }
                        @Override public void onChildViewDetachedFromWindow(View child) { }
                    });
        } else if (v instanceof AbsListView && v.getTag(TAG_HOOKED) == null) {
            v.setTag(TAG_HOOKED, Boolean.TRUE);
            ((AbsListView) v).setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                @Override public void onChildViewAdded(View parent, View child) { walk(child, dp, sd); }
                @Override public void onChildViewRemoved(View parent, View child) { }
            });
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), dp, sd);
        }
    }

    private static boolean hasScrollingAncestor(View v) {
        for (android.view.ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
            if (p instanceof android.widget.ScrollView || p instanceof androidx.core.widget.NestedScrollView
                    || p instanceof androidx.recyclerview.widget.RecyclerView || p instanceof AbsListView) return true;
        }
        return false;
    }

    private static final int TAG_ADAPTED = 0x7e000001;
    private static final int TAG_HOOKED = 0x7e000002;
    private static final int TAG_ORIG_COLOR = 0x7e000003;
    /** android:tag on a row's title that should take the accent colour while the row is centred */
    public static final String FOCUS_TITLE = "watch_focus_title";

    // ---- form screens (Bluetooth Arsenal) on the round screen ------------------------------
    /**
     * Rebuilds phone-style form rows for the ~233dp round screen: "label + field/spinner" rows
     * become centred vertical stacks, full-width buttons become compact centred pills, section
     * titles and descriptions are centred, status rows use smaller type.
     */
    public static void adaptForm(View root) {
        if (root == null) return;
        float dp = root.getResources().getDisplayMetrics().density;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            // keep the scroll content off the round edges
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if ((g instanceof android.widget.ScrollView || g instanceof androidx.core.widget.NestedScrollView)
                        && c instanceof ViewGroup) {
                    c.setPadding(Math.max(c.getPaddingLeft(), (int) (10 * dp)), c.getPaddingTop(),
                            Math.max(c.getPaddingRight(), (int) (10 * dp)), c.getPaddingBottom());
                }
            }
        }
        formWalk(root, dp);
    }

    private static boolean isLabel(View v) {
        return v instanceof TextView && !(v instanceof android.widget.EditText)
                && !(v instanceof android.widget.Button) && !(v instanceof android.widget.CompoundButton);
    }
    private static boolean isInput(View v) {
        return v instanceof android.widget.EditText || v instanceof android.widget.Spinner;
    }
    private static boolean isButton(View v) {
        return (v instanceof android.widget.Button && !(v instanceof android.widget.CompoundButton))
                || v instanceof android.widget.ImageButton;
    }

    private static void formWalk(View v, float dp) {
        if (v.getTag(TAG_FORM) != null) return;
        v.setTag(TAG_FORM, Boolean.TRUE);
        if (v instanceof com.google.android.material.tabs.TabLayout) {
            // a slim tab strip: more of the round screen for the page itself
            ViewGroup.LayoutParams tl = v.getLayoutParams();
            tl.height = (int) (36 * dp); v.setLayoutParams(tl);
            v.post(() -> shrinkTabText((ViewGroup) v));
        }
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (v instanceof android.widget.LinearLayout) {
            android.widget.LinearLayout ll = (android.widget.LinearLayout) v;
            int n = ll.getChildCount();
            boolean label = false, input = false, allButtons = n > 0;
            for (int i = 0; i < n; i++) {
                View c = ll.getChildAt(i);
                if (c.getVisibility() == View.GONE) continue;
                if (isLabel(c)) label = true;
                if (isInput(c)) input = true;
                if (!isButton(c)) allButtons = false;
            }
            if (ll.getOrientation() == android.widget.LinearLayout.HORIZONTAL && label && input) {
                // "Label  [field]" -> label over a full-width centred field
                ll.setOrientation(android.widget.LinearLayout.VERTICAL);
                ll.setGravity(Gravity.CENTER_HORIZONTAL);
                for (int i = 0; i < n; i++) {
                    View c = ll.getChildAt(i);
                    android.widget.LinearLayout.LayoutParams clp = (android.widget.LinearLayout.LayoutParams) c.getLayoutParams();
                    clp.weight = 0;
                    if (isLabel(c)) {
                        clp.width = ViewGroup.LayoutParams.WRAP_CONTENT; clp.gravity = Gravity.CENTER_HORIZONTAL;
                        clp.topMargin = (int) (6 * dp);
                        TextView t = (TextView) c; t.setGravity(Gravity.CENTER);
                        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12); t.setAlpha(0.75f);
                    } else if (isInput(c)) {
                        clp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                        if (c instanceof TextView) ((TextView) c).setGravity(Gravity.CENTER);
                    } else if (isButton(c)) {
                        clp.width = ViewGroup.LayoutParams.WRAP_CONTENT; clp.gravity = Gravity.CENTER_HORIZONTAL;
                    }
                    c.setLayoutParams(clp);
                }
            } else if (ll.getOrientation() == android.widget.LinearLayout.HORIZONTAL && allButtons) {
                ll.setGravity(Gravity.CENTER);
            }
            if (ll.getOrientation() == android.widget.LinearLayout.VERTICAL) {
                // section titles / descriptions: centred
                for (int i = 0; i < n; i++) {
                    View c = ll.getChildAt(i);
                    if (!isLabel(c)) continue;
                    android.widget.LinearLayout.LayoutParams clp = (android.widget.LinearLayout.LayoutParams) c.getLayoutParams();
                    TextView t = (TextView) c;
                    t.setGravity(Gravity.CENTER);
                    if (clp.width == ViewGroup.LayoutParams.WRAP_CONTENT) {
                        clp.gravity = Gravity.CENTER_HORIZONTAL; c.setLayoutParams(clp);
                    }
                }
            }
        }
        if (isButton(v) && v instanceof android.widget.Button) {
            android.widget.Button b = (android.widget.Button) v;
            b.setAllCaps(false);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            b.setMinHeight((int) (36 * dp)); b.setMinimumHeight((int) (36 * dp));
            b.setMinWidth(0); b.setMinimumWidth(0);
            b.setPadding((int) (16 * dp), 0, (int) (16 * dp), 0);
            if (b instanceof com.google.android.material.button.MaterialButton)
                ((com.google.android.material.button.MaterialButton) b).setCornerRadius((int) (18 * dp));
            if (lp instanceof android.widget.LinearLayout.LayoutParams && v.getParent() instanceof android.widget.LinearLayout
                    && ((android.widget.LinearLayout) v.getParent()).getOrientation() == android.widget.LinearLayout.VERTICAL) {
                android.widget.LinearLayout.LayoutParams blp = (android.widget.LinearLayout.LayoutParams) lp;
                blp.width = ViewGroup.LayoutParams.WRAP_CONTENT; blp.weight = 0; blp.gravity = Gravity.CENTER_HORIZONTAL;
                b.setMinWidth((int) (140 * dp)); b.setMinimumWidth((int) (140 * dp));
                v.setLayoutParams(blp);
            }
        }
        // status rows (ConstraintLayout "Label: value") and check boxes: smaller type
        if (v.getParent() instanceof androidx.constraintlayout.widget.ConstraintLayout && isLabel(v)) {
            ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        }
        if (v instanceof android.widget.CompoundButton) ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) formWalk(g.getChildAt(i), dp);
        }
    }
    private static void shrinkTabText(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView) ((TextView) c).setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            else if (c instanceof ViewGroup) shrinkTabText((ViewGroup) c);
        }
    }
    private static final int TAG_FORM = 0x7e000004;
    private static final int TAG_FOCUS = 0x7e000005;

    /**
     * The section-menu focus effect for any vertical scroller: rows near the screen centre are
     * full size, rows towards the top/bottom edge shrink and fade. For lists the rows are the
     * list children; for a ScrollView they are the children of its content container.
     */
    public static void focusEffect(View scroller) {
        scroller.setTag(TAG_FOCUS, Boolean.TRUE);
        int[] loc = new int[2];
        Runnable apply = () -> {
            if (!scroller.isShown()) return;
            ViewGroup rows = (scroller instanceof android.widget.ScrollView || scroller instanceof androidx.core.widget.NestedScrollView)
                    ? (((ViewGroup) scroller).getChildCount() > 0 && ((ViewGroup) scroller).getChildAt(0) instanceof ViewGroup
                        ? (ViewGroup) ((ViewGroup) scroller).getChildAt(0) : null)
                    : (ViewGroup) scroller;
            if (rows == null) return;
            float screenCy = scroller.getResources().getDisplayMetrics().heightPixels / 2f;
            for (int i = 0; i < rows.getChildCount(); i++) {
                View c = rows.getChildAt(i);
                if ((c instanceof androidx.recyclerview.widget.RecyclerView || c instanceof AbsListView)
                        && rows != scroller) {
                    // a list inside the scroll content: scale its rows, not the list as one block
                    ViewGroup lg = (ViewGroup) c;
                    for (int j = 0; j < lg.getChildCount(); j++) scaleRow(lg.getChildAt(j), screenCy, loc);
                } else scaleRow(c, screenCy, loc);
            }
        };
        scroller.getViewTreeObserver().addOnPreDrawListener(() -> { apply.run(); return true; });
    }

    private static void scaleRow(View c, float screenCy, int[] loc) {
        if (c.getVisibility() != View.VISIBLE || c.getHeight() == 0) return;
        c.getLocationOnScreen(loc);
        // position without this row's own scale, so the effect does not feed back on itself
        float top = loc[1] - c.getHeight() * (1 - c.getScaleY()) / 2f, bottom = top + c.getHeight();
        float gap = screenCy < top ? top - screenCy : (screenCy > bottom ? screenCy - bottom : 0f);
        float d = Math.min(1f, gap / (screenCy * 0.75f));
        float k = (float) Math.pow(d, 1.4);
        c.setPivotX(c.getWidth() / 2f); c.setPivotY(c.getHeight() / 2f);
        c.setScaleX(1f - 0.45f * k); c.setScaleY(1f - 0.45f * k);
        c.setAlpha(1f - 0.72f * k);
    }
}
