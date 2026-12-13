package com.offsec.nethunter;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.drawerlayout.widget.DrawerLayout;

import com.offsec.nethunter.utils.ReduceMotion;

/**
 * Watch: the section menu comes down from the top (where the ☰ button is) instead of sliding
 * in from the side. Keeps the DrawerLayout API (openDrawer / closeDrawers / isDrawerOpen),
 * so the rest of the activity works unchanged; only the "drawer" is a full-screen sheet.
 */
public class WatchTopSheetLayout extends DrawerLayout {
    public interface Listener { void onSheetChanged(boolean open); }

    private static final long OPEN_MS = 260, CLOSE_MS = 200;

    @Nullable private View sheet;
    @Nullable private Listener listener;
    private boolean open;

    public WatchTopSheetLayout(@NonNull Context c) { super(c); }
    public WatchTopSheetLayout(@NonNull Context c, @Nullable AttributeSet a) { super(c, a); }
    public WatchTopSheetLayout(@NonNull Context c, @Nullable AttributeSet a, int s) { super(c, a, s); }

    public void setTopSheet(@Nullable View v) {
        sheet = v;
        if (v != null) {
            v.setVisibility(View.GONE); // not a DrawerLayout child, so there is no side swipe either
        }
    }

    public void setSheetListener(@Nullable Listener l) { listener = l; }

    private void show() {
        if (sheet == null || open) return;
        open = true;
        sheet.animate().cancel();
        sheet.setVisibility(View.VISIBLE);
        if (ReduceMotion.enabled(getContext())) {
            // animator scale 0: the sheet appears where it belongs, no slide
            sheet.setTranslationY(0);
            sheet.setAlpha(1f);
            if (listener != null) listener.onSheetChanged(true);
            return;
        }
        int h = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        sheet.setTranslationY(-h);
        sheet.setAlpha(0.6f);
        sheet.animate().translationY(0).alpha(1f).setDuration(OPEN_MS)
                .setInterpolator(new DecelerateInterpolator(1.6f)).withEndAction(null).start();
        if (listener != null) listener.onSheetChanged(true);
    }

    private void hide() {
        if (sheet == null || !open) return;
        open = false;
        sheet.animate().cancel();
        if (ReduceMotion.enabled(getContext())) {
            sheet.setVisibility(View.GONE);
            if (listener != null) listener.onSheetChanged(false);
            return;
        }
        int h = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        final View s = sheet;
        s.animate().translationY(-h).alpha(0.6f).setDuration(CLOSE_MS)
                .setInterpolator(new AccelerateInterpolator(1.4f))
                .withEndAction(() -> { if (!open) s.setVisibility(View.GONE); }).start();
        if (listener != null) listener.onSheetChanged(false);
    }

    @Override public void openDrawer(int gravity) { if (sheet != null) show(); else super.openDrawer(gravity); }
    @Override public void openDrawer(int gravity, boolean animate) { if (sheet != null) show(); else super.openDrawer(gravity, animate); }
    @Override public void openDrawer(@NonNull View v) { if (sheet != null) show(); else super.openDrawer(v); }
    @Override public void closeDrawers() { if (sheet != null) hide(); else super.closeDrawers(); }
    @Override public void closeDrawer(int gravity) { if (sheet != null) hide(); else super.closeDrawer(gravity); }
    @Override public void closeDrawer(int gravity, boolean animate) { if (sheet != null) hide(); else super.closeDrawer(gravity, animate); }
    @Override public void closeDrawer(@NonNull View v) { if (sheet != null) hide(); else super.closeDrawer(v); }
    @Override public boolean isDrawerOpen(int gravity) { return sheet != null ? open : super.isDrawerOpen(gravity); }
    @Override public boolean isDrawerOpen(@NonNull View v) { return sheet != null ? open : super.isDrawerOpen(v); }
    @Override public boolean isDrawerVisible(int gravity) { return sheet != null ? open : super.isDrawerVisible(gravity); }
}
