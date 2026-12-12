package com.offsec.nethunter.components;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.R;
import com.offsec.nethunter.utils.WatchUi;

/**
 * Sticky bottom bar for tool screens: status area (dot + spinner + monospace
 * text) + primary Run button + optional outlined secondary, on system_card_bg
 * with a 1dp top hairline. Actions never scroll away.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechRunBar
 *     android:id="@+id/runbar"
 *     android:layout_width="match_parent"
 *     android:layout_height="wrap_content"
 *     app:techRunLabel="@string/start"
 *     app:techSecondaryLabel="@string/clear" /&gt;   &lt;!-- optional, hidden if absent --&gt;
 * </pre>
 *
 * Phone: full-width bottom bar (add bottom inset automatically, edge-to-edge).
 * Watch: restacks vertically with centered buttons — never rely on horizontal
 * rows or the bottom corners of the round screen.
 *
 * Relabel Start⇄Stop from the runner's REAL state (setRunLabel), never read
 * the button text back.
 */
public class TechRunBar extends LinearLayout {

    private View dotView;
    private CircularProgressIndicator spinner;
    private MaterialTextView statusText;
    private MaterialButton runButton;
    private MaterialButton secondaryButton;
    @Nullable
    private Runnable onRunListener;
    @Nullable
    private Runnable onSecondaryListener;

    public TechRunBar(Context context) {
        this(context, null);
    }

    public TechRunBar(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechRunBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        LayoutInflater.from(context).inflate(R.layout.view_tech_run_bar, this, true);
        dotView = findViewById(R.id.tech_runbar_dot);
        spinner = findViewById(R.id.tech_runbar_spinner);
        statusText = findViewById(R.id.tech_runbar_text);
        runButton = findViewById(R.id.tech_runbar_run);
        secondaryButton = findViewById(R.id.tech_runbar_secondary);

        setBackgroundResource(R.drawable.bg_tech_run_bar);
        int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
        setPadding(pad, pad, pad, pad);
        setMinimumHeight(context.getResources().getDimensionPixelSize(R.dimen.nh_ui_runbar_min_height));

        CharSequence runLabel = null;
        CharSequence secondaryLabel = null;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.TechRunBar);
            runLabel = a.getText(R.styleable.TechRunBar_techRunLabel);
            secondaryLabel = a.getText(R.styleable.TechRunBar_techSecondaryLabel);
            a.recycle();
        }
        setRunLabel(runLabel != null ? runLabel : context.getText(R.string.run));
        if (secondaryLabel != null) setSecondaryLabel(secondaryLabel);

        runButton.setOnClickListener(v -> {
            if (onRunListener != null) onRunListener.run();
        });
        secondaryButton.setOnClickListener(v -> {
            if (onSecondaryListener != null) onSecondaryListener.run();
        });

        if (WatchUi.isWatch(context)) {
            // round screen: stack and center — adaptForm only sizes the buttons
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout statusArea = findViewById(R.id.tech_runbar_status_area);
            statusArea.setGravity(Gravity.CENTER_HORIZONTAL);
            // the merge sizes it 0dp/weight for the horizontal phone bar; a
            // vertical parent would read that as zero width
            LayoutParams statusLp = (LayoutParams) statusArea.getLayoutParams();
            statusLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            statusLp.weight = 0;
            statusArea.setLayoutParams(statusLp);
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                if (c instanceof MaterialButton) {
                    LayoutParams lp = (LayoutParams) c.getLayoutParams();
                    lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    lp.weight = 0;
                    lp.gravity = Gravity.CENTER_HORIZONTAL;
                    c.setLayoutParams(lp);
                }
            }
        } else {
            // edge-to-edge: keep the bar above the gesture/nav area
            ViewCompat.setOnApplyWindowInsetsListener(this, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(),
                        v.getPaddingRight(), pad + bars.bottom);
                return insets;
            });
        }
    }

    /** Busy probe/command in flight: spinner replaces the status dot. */
    public void setBusy(boolean busy) {
        spinner.setVisibility(busy ? VISIBLE : GONE);
        dotView.setVisibility(busy ? GONE : VISIBLE);
    }

    /** Free-form status line (monospace, e.g. "eth0: monitoring"). */
    public void setStatusText(CharSequence text) {
        statusText.setText(text);
    }

    public void setStatusText(@StringRes int textRes) {
        statusText.setText(textRes);
    }

    /** Dot color + standard status word in one call. */
    public void setStatus(TechStatus status) {
        ViewCompat.setBackgroundTintList(dotView,
                android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(getContext(), status.colorRes)));
        setStatusText(status.labelRes);
    }

    /** Dot color only; text stays free-form (e.g. RUNNING + "3 pids"). */
    public void setStatus(TechStatus status, CharSequence text) {
        ViewCompat.setBackgroundTintList(dotView,
                android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(getContext(), status.colorRes)));
        setStatusText(text);
    }

    public void setOnRunListener(@Nullable Runnable listener) {
        onRunListener = listener;
    }

    public void setRunEnabled(boolean enabled) {
        runButton.setEnabled(enabled);
    }

    /** Start⇄Stop relabeling, driven by the runner's real state. */
    public void setRunLabel(CharSequence label) {
        runButton.setText(label);
    }

    public void setRunLabel(@StringRes int labelRes) {
        runButton.setText(labelRes);
    }

    public void setSecondaryListener(@Nullable Runnable listener) {
        onSecondaryListener = listener;
    }

    /** Shows/labels the outlined secondary action; null hides it. */
    public void setSecondaryLabel(@Nullable CharSequence label) {
        secondaryButton.setText(label);
        secondaryButton.setVisibility(label == null ? GONE : VISIBLE);
    }

    public MaterialButton getRunButton() {
        return runButton;
    }

    public MaterialButton getSecondaryButton() {
        return secondaryButton;
    }
}
