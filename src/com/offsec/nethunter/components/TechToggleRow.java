package com.offsec.nethunter.components;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.Gravity;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.R;

/**
 * Settings/service row: label (Tech.Text.Body) + optional description
 * (Tech.Text.Label) + Material3 switch with a cyan track. The whole row is a
 * 48dp touch target, so label taps toggle too.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechToggleRow
 *     android:text="@string/label"                      &lt;!-- row label --&gt;
 *     app:techDescription="@string/label_detail" /&gt;     &lt;!-- optional --&gt;
 * </pre>
 *
 * Use {@link #setCheckedQuietly(boolean)} when a service probe reports real
 * state, so refreshing the UI does not fire the change listener (and restart
 * the service). The listener only fires on user taps.
 */
public class TechToggleRow extends LinearLayout {

    /** Screens re-read state from their probe/service, not from the row. */
    public interface OnCheckedChangeListener {
        void onCheckedChanged(TechToggleRow row, boolean isChecked);
    }

    private MaterialTextView labelView;
    private MaterialTextView descriptionView;
    private MaterialSwitch switchView;
    @Nullable
    private OnCheckedChangeListener listener;

    public TechToggleRow(Context context) {
        this(context, null);
    }

    public TechToggleRow(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechToggleRow(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        LayoutInflater.from(context).inflate(R.layout.view_tech_toggle_row, this, true);
        labelView = findViewById(R.id.tech_toggle_label);
        descriptionView = findViewById(R.id.tech_toggle_description);
        switchView = findViewById(R.id.tech_toggle_switch);

        // whole-row touch target with hairline ripple feedback
        setBackgroundResource(R.drawable.ripple_tech);
        setClickable(true);
        setFocusable(true);
        // Rows live inside cards: the card's md padding already places them
        // flush with the header; side padding here would double the inset.
        int padV = context.getResources().getDimensionPixelSize(R.dimen.system_space_xs);
        setPadding(0, padV, 0, padV);
        setMinimumHeight(context.getResources().getDimensionPixelSize(R.dimen.system_touch_target));

        if (attrs != null) {
            TypedArray label = context.obtainStyledAttributes(attrs, new int[] { android.R.attr.text });
            CharSequence text = label.getText(0);
            label.recycle();
            if (text != null) setLabel(text);
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.TechToggleRow);
            CharSequence description = a.getText(R.styleable.TechToggleRow_techDescription);
            a.recycle();
            if (description != null) setDescription(description);
        }

        // one forwarder: user taps the switch, or taps the row and we toggle it
        switchView.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (listener != null) listener.onCheckedChanged(TechToggleRow.this, isChecked);
        });
        setOnClickListener(v -> switchView.setChecked(!switchView.isChecked()));
    }

    public boolean isChecked() {
        return switchView.isChecked();
    }

    /** User-driven change: updates the switch and fires the listener. */
    public void setChecked(boolean checked) {
        switchView.setChecked(checked);
    }

    /** Probe-driven sync: moves the switch without firing the listener. */
    public void setCheckedQuietly(boolean checked) {
        OnCheckedChangeListener keep = listener;
        listener = null;
        switchView.setChecked(checked);
        listener = keep;
    }

    public void setLabel(CharSequence label) {
        labelView.setText(label);
    }

    public void setLabel(@StringRes int labelRes) {
        labelView.setText(labelRes);
    }

    public CharSequence getLabel() {
        return labelView.getText();
    }

    /** Optional second line under the label; null hides it. */
    public void setDescription(@Nullable CharSequence description) {
        descriptionView.setText(description);
        descriptionView.setVisibility(description == null ? GONE : VISIBLE);
    }

    public void setOnCheckedChangeListener(@Nullable OnCheckedChangeListener l) {
        listener = l;
    }

    // ---- state: every row inflates the same child id (tech_toggle_switch), so
    // letting children save would collapse all rows on a screen into one saved
    // value. The row saves its own checked state under its own id instead, and
    // restores it quietly (a restore is not a user tap).

    @Override
    protected void dispatchSaveInstanceState(SparseArray<Parcelable> container) {
        dispatchFreezeSelfOnly(container);
    }

    @Override
    protected void dispatchRestoreInstanceState(SparseArray<Parcelable> container) {
        dispatchThawSelfOnly(container);
    }

    @Override
    protected Parcelable onSaveInstanceState() {
        SavedState state = new SavedState(super.onSaveInstanceState());
        state.checked = switchView.isChecked();
        return state;
    }

    @Override
    protected void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState)) {
            super.onRestoreInstanceState(state);
            return;
        }
        SavedState saved = (SavedState) state;
        super.onRestoreInstanceState(saved.getSuperState());
        setCheckedQuietly(saved.checked);
    }

    static class SavedState extends BaseSavedState {
        boolean checked;

        SavedState(Parcelable superState) {
            super(superState);
        }

        private SavedState(Parcel in) {
            super(in);
            checked = in.readInt() != 0;
        }

        @Override
        public void writeToParcel(Parcel out, int flags) {
            super.writeToParcel(out, flags);
            out.writeInt(checked ? 1 : 0);
        }

        public static final Parcelable.Creator<SavedState> CREATOR = new Parcelable.Creator<SavedState>() {
            @Override public SavedState createFromParcel(Parcel in) { return new SavedState(in); }
            @Override public SavedState[] newArray(int size) { return new SavedState[size]; }
        };
    }
}
