package com.offsec.nethunter.components;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Build;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.offsec.nethunter.R;

/**
 * The card surface every screen sits on: bg_card_tech (12dp radius, 1dp
 * outlineVariant hairline, hightech_card fill, zero elevation) with an optional
 * neutral small-caps section label (Tech.Text.SectionLabel).
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechCardView
 *     android:layout_width="match_parent"
 *     android:layout_height="wrap_content"
 *     app:techTitle="@string/section_title"   &lt;!-- optional header --&gt;
 *     app:techAccent="true"&gt;                   &lt;!-- optional, ONE per screen --&gt;
 *     ...children...
 * &lt;/com.offsec.nethunter.components.TechCardView&gt;
 * </pre>
 *
 * Padding defaults to system_space_md (16dp) on the sides and bottom with
 * system_space_sm (8dp) on top; android:padding on the tag
 * overrides it. Children
 * stack vertically. See components/README.md for when to reach for which variant.
 */
public class TechCardView extends LinearLayout {

    @Nullable
    private TextView titleView;

    public TechCardView(Context context) {
        this(context, null);
    }

    public TechCardView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechCardView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
        boolean accent = false;
        CharSequence title = null;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.TechCardView);
            title = a.getText(R.styleable.TechCardView_techTitle);
            accent = a.getBoolean(R.styleable.TechCardView_techAccent, false);
            a.recycle();
        }
        // The card law: system_space_md on the sides and bottom (so every card
        // title lines up at the same inset, whatever the row indent inside),
        // system_space_sm on top (the header hugs the card edge; md above it
        // read as a gap, not as air). android:padding on the tag still wins.
        if (!paddingFromXml(context, attrs)) {
            int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
            int top = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
            setPadding(pad, top, pad, pad);
        }
        setAccent(accent);
        if (title != null) setTitle(title);
    }

    /** The optional section header, or null when built without app:techTitle. */
    @Nullable
    public TextView getTitleView() {
        return titleView;
    }

    /** Adds/replaces the header; null removes it. */
    public void setTitle(@Nullable CharSequence title) {
        if (title == null) {
            if (titleView != null) {
                removeView(titleView);
                titleView = null;
            }
            return;
        }
        if (titleView == null) {
            titleView = (TextView) LayoutInflater.from(getContext())
                    .inflate(R.layout.view_tech_section_header, this, false);
            // setAccessibilityHeading is API 28, not 26
            if (Build.VERSION.SDK_INT >= 28) titleView.setAccessibilityHeading(true);
            addView(titleView, 0);
        }
        titleView.setText(title);
    }

    /** 2dp system_accent stroke variant (bg_card_tech_accent). One per screen. */
    public void setAccent(boolean accent) {
        setBackgroundResource(accent ? R.drawable.bg_card_tech_accent : R.drawable.bg_card_tech);
    }

    /** True when the XML tag carries any android:padding* attribute. */
    static boolean paddingFromXml(Context context, @Nullable AttributeSet attrs) {
        if (attrs == null) return false;
        TypedArray a = context.obtainStyledAttributes(attrs, new int[] {
                android.R.attr.padding, android.R.attr.paddingStart, android.R.attr.paddingEnd,
                android.R.attr.paddingLeft, android.R.attr.paddingTop,
                android.R.attr.paddingRight, android.R.attr.paddingBottom});
        boolean set = false;
        for (int i = 0; i < a.length(); i++) {
            if (a.hasValue(i)) {
                set = true;
                break;
            }
        }
        a.recycle();
        return set;
    }
}
