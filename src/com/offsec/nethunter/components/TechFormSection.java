package com.offsec.nethunter.components;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Build;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.offsec.nethunter.R;

/**
 * Titled grouping for form screens: a TechCardView-style surface whose children
 * are separated by 8dp automatically, so screens list inputs in XML without
 * hand-writing margins.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechFormSection
 *     app:techTitle="@string/section"&gt;
 *     &lt;com.google.android.material.textfield.TextInputLayout .../&gt;
 *     &lt;com.google.android.material.textfield.TextInputLayout .../&gt;
 * &lt;/com.offsec.nethunter.components.TechFormSection&gt;
 * </pre>
 *
 * Children declared in XML and children added programmatically after inflation
 * both get the spacing. Style inputs per STYLE.md: TextInputLayout on
 * system_card_button_bg, 1dp outlineVariant stroke, sharp corners, hint
 * Tech.Text.Label (view_tech_dialog_field.xml is a ready-made example).
 */
public class TechFormSection extends LinearLayout {

    @Nullable
    private TextView titleView;
    private boolean inflated;

    public TechFormSection(Context context) {
        this(context, null);
    }

    public TechFormSection(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechFormSection(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
        CharSequence title = null;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.TechFormSection);
            title = a.getText(R.styleable.TechFormSection_techTitle);
            a.recycle();
        }
        setBackgroundResource(R.drawable.bg_card_tech);
        if (!TechCardView.paddingFromXml(context, attrs)) {
            // Same card law as TechCardView: md sides/bottom, sm top.
            int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
            int top = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
            setPadding(pad, top, pad, pad);
        }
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

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        inflated = true;
        // XML children arrived without margins; gap everything past the first.
        int first = firstContentIndex();
        for (int i = getChildCount() - 1; i > first; i--) {
            spaceChild(getChildAt(i));
        }
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        super.addView(child, index, params);
        // programmatic additions after inflation get the same 8dp gap
        if (inflated && child != titleView && indexOfChild(child) > firstContentIndex()) {
            spaceChild(child);
        }
    }

    private int firstContentIndex() {
        return titleView != null ? indexOfChild(titleView) + 1 : 0;
    }

    private void spaceChild(View child) {
        ViewGroup.LayoutParams lp = child.getLayoutParams();
        if (!(lp instanceof LayoutParams)) return;
        LayoutParams mlp = (LayoutParams) lp;
        int gap = getContext().getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        if (mlp.topMargin < gap) {
            mlp.topMargin = gap;
            child.setLayoutParams(mlp);
        }
    }
}
