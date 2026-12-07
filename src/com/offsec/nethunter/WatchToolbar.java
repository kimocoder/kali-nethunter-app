package com.offsec.nethunter;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import com.google.android.material.appbar.MaterialToolbar;

/**
 * Watch: the toolbar stays hidden (a rectangular bar does not fit the round
 * screen) but keeps acting as the action bar, so the app's titles and options
 * menus work unchanged. Title changes are forwarded to the centred watch title.
 */
public class WatchToolbar extends MaterialToolbar {
    public interface TitleListener { void onTitle(@Nullable CharSequence title); }

    private TitleListener titleListener;

    public WatchToolbar(Context context) { super(context); }
    public WatchToolbar(Context context, @Nullable AttributeSet attrs) { super(context, attrs); }
    public WatchToolbar(Context context, @Nullable AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public void setTitleListener(@Nullable TitleListener listener) {
        titleListener = listener;
        if (listener != null) listener.onTitle(getTitle());
    }

    @Override
    public void setTitle(CharSequence title) {
        super.setTitle(title);
        if (titleListener != null) titleListener.onTitle(title);
    }
}
