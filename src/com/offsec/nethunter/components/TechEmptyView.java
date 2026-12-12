package com.offsec.nethunter.components;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.R;

/**
 * Empty AND error state: icon + title + detail + optional retry button,
 * centered (centered content is what survives the round screen). Use it
 * wherever a list or console has no content, and for failures.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechEmptyView
 *     android:text="@string/my_title"          &lt;!-- optional title --&gt;
 *     app:techTone="error" /&gt;                   &lt;!-- error tints the title --&gt;
 * </pre>
 *
 * Default copy comes from nh_ui_empty_* (or nh_ui_error_* for error tone);
 * setTitle/setDetail override it. Setting a retry listener shows the button.
 */
public class TechEmptyView extends LinearLayout {

    public static final int TONE_EMPTY = 0;
    public static final int TONE_ERROR = 1;

    private final androidx.appcompat.widget.AppCompatImageView iconView;
    private final MaterialTextView titleView;
    private final MaterialTextView detailView;
    private final MaterialButton retryButton;

    public TechEmptyView(Context context) {
        this(context, null);
    }

    public TechEmptyView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechEmptyView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        LayoutInflater.from(context).inflate(R.layout.view_tech_empty, this, true);
        iconView = findViewById(R.id.tech_empty_icon);
        titleView = findViewById(R.id.tech_empty_title);
        detailView = findViewById(R.id.tech_empty_detail);
        retryButton = findViewById(R.id.tech_empty_retry);

        int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_lg);
        setPadding(pad, pad, pad, pad);

        int tone = TONE_EMPTY;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.TechEmptyView);
            tone = a.getInt(R.styleable.TechEmptyView_techTone, TONE_EMPTY);
            a.recycle();
            TypedArray t = context.obtainStyledAttributes(attrs, new int[] { android.R.attr.text });
            CharSequence title = t.getText(0);
            t.recycle();
            if (title != null) titleView.setText(title);
        }
        applyToneDefaults(tone);
    }

    /** error = red title (system_status_error); empty = default onSurface. */
    public void setTone(int tone) {
        boolean error = tone == TONE_ERROR;
        titleView.setTextColor(ContextCompat.getColor(getContext(),
                error ? R.color.system_status_error : R.color.md_theme_dark_onSurface));
    }

    /** Defaults for anything the tag did not set: nh_ui_empty_* or nh_ui_error_*. */
    private void applyToneDefaults(int tone) {
        setTone(tone);
        boolean error = tone == TONE_ERROR;
        if (titleView.getText().length() == 0) {
            titleView.setText(getContext().getText(
                    error ? R.string.nh_ui_error_title : R.string.nh_ui_empty_title));
        }
        if (detailView.getText().length() == 0) {
            detailView.setText(getContext().getText(
                    error ? R.string.nh_ui_error_detail : R.string.nh_ui_empty_detail));
        }
    }

    /** Decorative icon shown beside the copy; null hides it. The icon is tinted with
     *  a theme-flipping token so baked-in white/black glyph fills stay visible on the
     *  light canvas too (the icon is decorative; a11y ignores it). */
    public void setIcon(int iconRes) {
        iconView.setImageResource(iconRes);
        iconView.setImageTintList(android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(getContext(), R.color.system_tab_text)));
        iconView.setVisibility(VISIBLE);
    }

    public void setTitle(CharSequence title) {
        titleView.setText(title);
    }

    public void setTitle(@StringRes int titleRes) {
        titleView.setText(titleRes);
    }

    public void setDetail(@Nullable CharSequence detail) {
        detailView.setText(detail);
        detailView.setVisibility(detail == null ? GONE : VISIBLE);
    }

    public void setDetail(@StringRes int detailRes) {
        setDetail(getContext().getText(detailRes));
    }

    /** Retry action; wiring one also shows the button. */
    public void setRetryListener(@Nullable Runnable listener) {
        retryButton.setOnClickListener(listener == null ? null : v -> listener.run());
        retryButton.setVisibility(listener == null ? GONE : VISIBLE);
    }

    /** Show/hide the retry button without rewiring it. */
    public void showRetry(boolean show) {
        retryButton.setVisibility(show ? VISIBLE : GONE);
    }
}
