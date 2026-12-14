package com.offsec.nethunter.components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import com.offsec.nethunter.R;
import com.offsec.nethunter.utils.ReduceMotion;

/**
 * Skeleton-shimmer loading treatment: N placeholder rows (view_tech_skeleton
 * body: label bar ~40% wide + right-aligned value bar, 14dp rounded rects in
 * onSurfaceVariant at ~30% alpha) with a subtle light band sweeping
 * left-to-right across the bars (~1.2s loop, SRC_ATOP so only the bars
 * glow — the card behind them never does).
 *
 * Reach for it ONLY where a load genuinely blocks (root command, local db
 * query) — instant content must render directly, or the skeleton just
 * flashes. Precedence is loading > empty > content: show this while the
 * request is in flight (keep the screen's TechEmptyView hidden), hide it
 * when the adapter populates or the empty/error copy applies. The class
 * never decides that itself; screens own the toggle.
 *
 * With ReduceMotion (animator duration scale 0) the bars render static —
 * the sweep never starts.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechSkeletonView
 *     android:visibility="gone"
 *     app:techSkeletonRows="4" /&gt;     &lt;!-- default 3 --&gt;
 * </pre>
 */
public class TechSkeletonView extends LinearLayout {

    private static final int SWEEP_MS = 1200;
    private static final int DEFAULT_ROWS = 3;

    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float sweepT;
    @Nullable private ValueAnimator sweep;

    public TechSkeletonView(Context context) {
        this(context, null);
    }

    public TechSkeletonView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TechSkeletonView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);

        int rows = DEFAULT_ROWS;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.TechSkeletonView);
            rows = a.getInt(R.styleable.TechSkeletonView_techSkeletonRows, DEFAULT_ROWS);
            a.recycle();
        }
        LayoutInflater inflater = LayoutInflater.from(context);
        for (int i = 0; i < Math.max(1, Math.min(rows, 12)); i++) {
            inflater.inflate(R.layout.view_tech_skeleton, this, true);
        }

        int padSide = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
        int padTopBottom = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        setPadding(padSide, padTopBottom, padSide, padTopBottom);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        // The band must only brighten the bars: SRC_ATOP keeps it inside
        // already-drawn pixels, and the hardware layer gives children plus
        // band one compositing buffer to blend against.
        sweepPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (sweep == null) return; // static bars (first paint, or reduced motion)
        float w = getWidth();
        if (w <= 0f) return;
        float band = w * 0.5f;
        float left = -band + sweepT * (w + band);
        sweepPaint.setShader(new LinearGradient(left, 0f, left + band, 0f,
                new int[] {0x00FFFFFF, 0x59FFFFFF, 0x00FFFFFF},
                new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, w, getHeight(), sweepPaint);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startSweep();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSweep();
        super.onDetachedFromWindow();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible) startSweep(); else stopSweep();
    }

    private void startSweep() {
        if (sweep != null || ReduceMotion.enabled(getContext())) return;
        sweep = ValueAnimator.ofFloat(0f, 1f);
        sweep.setDuration(SWEEP_MS);
        sweep.setRepeatCount(ValueAnimator.INFINITE);
        sweep.setInterpolator(new LinearInterpolator());
        sweep.addUpdateListener(animation -> {
            sweepT = (float) animation.getAnimatedValue();
            invalidate();
        });
        sweep.start();
    }

    private void stopSweep() {
        if (sweep == null) return;
        sweep.cancel();
        sweep = null;
        invalidate();
    }
}
