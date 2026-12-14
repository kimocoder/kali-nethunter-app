package com.offsec.nethunter.components;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.R;

/**
 * Label + status chip (8dp dot + monospace word) tinted by system_status_*.
 * The chip reads REAL state (probe/service result), never button text.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechStatusRow
 *     android:text="@string/service_label" /&gt;
 * </pre>
 *
 * TalkBack announces the row as one focus, "SSH: running" — dot, label and word
 * are folded into the row's contentDescription. The row is a polite live
 * region, so state changes from background probes are announced unprompted.
 */
public class TechStatusRow extends LinearLayout {

    private MaterialTextView labelView;
    private View dotView;
    private MaterialTextView wordView;
    private CharSequence label = "";

    public TechStatusRow(Context context) {
        this(context, null);
    }

    public TechStatusRow(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechStatusRow(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        LayoutInflater.from(context).inflate(R.layout.view_tech_status_row, this, true);
        labelView = findViewById(R.id.tech_status_label);
        dotView = findViewById(R.id.tech_status_dot);
        wordView = findViewById(R.id.tech_status_word);

        // Rows live inside cards: the card's md padding already places them
        // flush with the header; side padding here would double the inset.
        int padV = context.getResources().getDimensionPixelSize(R.dimen.system_space_xs);
        setPadding(0, padV, 0, padV);
        setMinimumHeight(context.getResources().getDimensionPixelSize(R.dimen.system_touch_target));
        // status rows change off the UI thread's probes; speak the change, not
        // just the focused read (same contract as TechConsoleView)
        setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, new int[] { android.R.attr.text });
            CharSequence text = a.getText(0);
            a.recycle();
            if (text != null) setLabel(text);
        }
        setStatus(TechStatus.UNKNOWN);
    }

    public void setLabel(CharSequence label) {
        this.label = label == null ? "" : label;
        labelView.setText(this.label);
        refreshA11y();
    }

    public void setLabel(@StringRes int labelRes) {
        setLabel(getContext().getString(labelRes));
    }

    public CharSequence getLabel() {
        return label;
    }

    /** Standard state word (On/Off/Running/Error/Unknown) from the enum. */
    public void setStatus(TechStatus status) {
        applyStatus(status, getContext().getString(status.labelRes));
    }

    /** Custom word with a standard color, e.g. "3 pids" as RUNNING. */
    public void setStatus(TechStatus status, String customWord) {
        applyStatus(status, customWord == null ? "" : customWord);
    }

    private void applyStatus(TechStatus status, CharSequence word) {
        int color = ContextCompat.getColor(getContext(), status.colorRes);
        ViewCompat.setBackgroundTintList(dotView, android.content.res.ColorStateList.valueOf(color));
        wordView.setText(word);
        wordView.setTextColor(color);
        refreshA11y();
    }

    /** One TalkBack focus: "SSH: running" (dot and word folded in). */
    private void refreshA11y() {
        CharSequence word = wordView.getText();
        if (label.length() == 0) {
            setContentDescription(word);
            return;
        }
        setContentDescription(getContext().getString(R.string.nh_ui_status_a11y, label, word));
    }
}
