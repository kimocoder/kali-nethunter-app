package com.offsec.nethunter.utils;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.google.android.material.snackbar.Snackbar;
import com.offsec.nethunter.R;

/**
 * The app's one message channel. Stock Toast boxes are gray system chrome that
 * breaks the surface system; this renders the same message as a themed snackbar
 * (card surface, hairline, token radius) anchored to the current screen, and
 * only falls back to a real Toast when there is no window to show in (no
 * activity context, task finished). Call from any thread — posting to the main
 * looper is part of the contract, so executors and probe callbacks use it bare.
 */
public final class TechToast {

    private static final int SHORT_MS = 2500;
    private static final int LONG_MS = 4500;

    private TechToast() {
    }

    public static void show(Context context, CharSequence message) {
        show(context, message, false);
    }

    /** longDuration mirrors Toast.LENGTH_LONG for multi-sentence messages. */
    public static void show(Context context, CharSequence message, boolean longDuration) {
        if (context == null || message == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        final String text = message.toString();
        Runnable present = () -> {
            View anchor = findAnchor(context);
            if (anchor != null) {
                showSnackbar(anchor, text, longDuration ? LONG_MS : SHORT_MS);
            } else {
                Toast.makeText(app, text,
                        longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            present.run();
        } else {
            new Handler(Looper.getMainLooper()).post(present);
        }
    }

    /** The resource flavor, mirroring Toast's int overload. */
    public static void show(Context context, int resId, Object... formatArgs) {
        show(context, context.getString(resId, formatArgs), false);
    }

    private static void showSnackbar(View anchor, String text, int duration) {
        Snackbar bar = Snackbar.make(anchor, text, duration);
        View card = bar.getView();
        card.setBackgroundResource(R.drawable.bg_tech_snack);
        int margin = card.getResources().getDimensionPixelSize(R.dimen.system_screen_pad);
        if (card.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
            android.view.ViewGroup.MarginLayoutParams lp =
                    (android.view.ViewGroup.MarginLayoutParams) card.getLayoutParams();
            lp.setMargins(margin, margin, margin, margin);
            card.setLayoutParams(lp);
        }
        TextView label = card.findViewById(com.google.android.material.R.id.snackbar_text);
        if (label != null) {
            label.setMaxLines(4);
            label.setTextColor(ContextCompat.getColor(anchor.getContext(),
                    R.color.md_theme_dark_onSurface));
            label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        }
        bar.show();
    }

    /**
     * A live view to hang the bar on: the content view of the Activity behind
     * the context (unwraps application contexts handed around by executors).
     * Null means no window — caller falls back to a real Toast.
     */
    private static View findAnchor(Context context) {
        Context c = context;
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) {
                Activity act = (Activity) c;
                if (act.isFinishing() || act.isDestroyed()) {
                    return null;
                }
                View content = act.findViewById(android.R.id.content);
                if (content != null) {
                    return content;
                }
            }
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }
}
