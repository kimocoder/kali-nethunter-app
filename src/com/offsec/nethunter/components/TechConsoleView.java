package com.offsec.nethunter.components;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.TypedArray;
import android.text.Layout;
import android.text.method.ScrollingMovementMethod;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;

import com.offsec.nethunter.R;
import com.offsec.nethunter.utils.WatchUi;

import java.util.ArrayDeque;
import java.util.List;
import com.offsec.nethunter.utils.TechToast;

/**
 * The output console, componentized from xev's chroot viewlogger pattern.
 * Monospace Tech.Text.Mono.Large on bg_card_tech, gravity bottom, internal
 * scrolling, fadeScrollbars, selectable text, accessibilityLiveRegion polite.
 *
 * On the round screen it switches itself to the watch_log_bg pattern
 * (10sp mono, 8dp padding, 48-120dp height when wrap_content) per docs/design-system.md.
 *
 * Output follows the buffer only while the view is already scrolled to the
 * bottom; reading backwards is never yanked around. Ring cap: 500 lines /
 * 16KB, oldest lines drop first.
 *
 * XML:
 * <pre>
 * &lt;com.offsec.nethunter.components.TechConsoleView
 *     android:id="@+id/console"
 *     android:layout_width="match_parent"
 *     android:layout_height="0dp"
 *     android:layout_weight="1" /&gt;
 * </pre>
 *
 * Attach Foundation B's buffer once wired: attachTo(techConsoleBuffer).
 */
public class TechConsoleView extends AppCompatTextView {

    /** Ring cap: oldest lines drop past these limits. */
    public static final int MAX_LINES = 500;
    public static final int MAX_CHARS = 16 * 1024;

    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private int charCount = 0;
    @Nullable
    private TechConsoleBuffer attachedBuffer;

    private final TechConsoleBuffer.Listener bufferListener = new TechConsoleBuffer.Listener() {
        @Override
        public void onConsoleLine(String line) {
            appendLine(line);
        }

        @Override
        public void onConsoleCleared() {
            clear();
        }
    };

    public TechConsoleView(Context context) {
        this(context, null);
    }

    public TechConsoleView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, android.R.attr.textViewStyle);
    }

    public TechConsoleView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        TextViewCompat.setTextAppearance(this, R.style.Tech_Text_Mono_Large);
        setTextColor(ContextCompat.getColor(context, R.color.md_theme_dark_onSurface));
        setBackgroundResource(R.drawable.bg_card_tech);
        int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
        setPadding(pad, pad, pad, pad);
        setGravity(android.view.Gravity.BOTTOM);
        setVerticalScrollBarEnabled(true);
        setScrollbarFadingEnabled(true);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        // selectable after the movement method so both survive
        setMovementMethod(ScrollingMovementMethod.getInstance());
        setTextIsSelectable(true);

        if (WatchUi.isWatch(context)) {
            // round-screen console: dark box, small mono, capped height when embedded
            setBackgroundResource(R.drawable.watch_log_bg);
            // getDimension() of an sp dimen is already scaled px; apply as px
            setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    context.getResources().getDimension(R.dimen.nh_ui_console_text_watch));
            int padSm = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
            setPadding(padSm, padSm, padSm, padSm);
            setMinHeight(context.getResources().getDimensionPixelSize(R.dimen.system_touch_target));
            if (wrapHeightFromXml(context, attrs)) {
                setMaxHeight(context.getResources().getDimensionPixelSize(R.dimen.nh_ui_console_watch_max_height));
            }
        }
    }

    /** Appends one line and trims the ring; follows only if already at bottom. */
    public void appendLine(String line) {
        String safe = line == null ? "" : line;
        lines.addLast(safe);
        charCount += safe.length() + 1;
        while (lines.size() > MAX_LINES || charCount > MAX_CHARS) {
            String dropped = lines.pollFirst();
            if (dropped == null) break;
            charCount -= dropped.length() + 1;
        }
        render();
    }

    /** Replaces the whole buffer in one shot (initial load, reset). */
    public void setLines(List<String> newLines) {
        lines.clear();
        charCount = 0;
        if (newLines != null) {
            for (String l : newLines) {
                String safe = l == null ? "" : l;
                lines.addLast(safe);
                charCount += safe.length() + 1;
            }
        }
        render();
    }

    /** Current content, oldest first. */
    public List<String> getLines() {
        return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(lines));
    }

    public void clear() {
        lines.clear();
        charCount = 0;
        render();
    }

    /**
     * Mirrors a command buffer: seeds from currentLines(), then appends live.
     * The listener is dropped while detached, so rotating away does not leak.
     */
    public void attachTo(@Nullable TechConsoleBuffer buffer) {
        if (attachedBuffer != null) attachedBuffer.removeConsoleListener(bufferListener);
        attachedBuffer = buffer;
        if (buffer != null) {
            setLines(buffer.currentLines());
            buffer.addConsoleListener(bufferListener);
        }
    }

    /** Copies the console text; toast confirms. */
    public void copyToClipboard(Context context) {
        ClipboardManager clipboard =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(
                    context.getString(R.string.nh_ui_console_clip_label), buildText().toString()));
        }
        // pre-33 the system shows nothing, so say it ourselves
        if (android.os.Build.VERSION.SDK_INT < 33) {
            TechToast.show(context, context.getString(R.string.nh_ui_console_copied));
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (attachedBuffer != null) attachedBuffer.addConsoleListener(bufferListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (attachedBuffer != null) attachedBuffer.removeConsoleListener(bufferListener);
        super.onDetachedFromWindow();
    }

    private void render() {
        boolean follow = isAtBottom();
        int keepScroll = getScrollY();
        setText(buildText());
        if (follow) {
            post(this::scrollToBottom);
        } else {
            post(() -> scrollTo(0, keepScroll));
        }
    }

    private StringBuilder buildText() {
        StringBuilder sb = new StringBuilder(charCount + 16);
        for (String l : lines) {
            sb.append(l).append('\n');
        }
        return sb;
    }

    /** Within one line of the bottom counts as "reading the tail". */
    private boolean isAtBottom() {
        int visible = getHeight() - getPaddingTop() - getPaddingBottom();
        if (visible <= 0) return true;
        Layout l = getLayout();
        int max = l == null ? 0 : Math.max(0, l.getHeight() - visible);
        return getScrollY() >= max - getLineHeight();
    }

    private void scrollToBottom() {
        Layout l = getLayout();
        if (l == null) return;
        int visible = getHeight() - getPaddingTop() - getPaddingBottom();
        scrollTo(0, Math.max(0, l.getHeight() - visible));
    }

    private static boolean wrapHeightFromXml(Context context, @Nullable AttributeSet attrs) {
        if (attrs == null) return true;
        TypedArray a = context.obtainStyledAttributes(attrs, new int[] { android.R.attr.layout_height });
        int h = a.getLayoutDimension(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        a.recycle();
        return h == ViewGroup.LayoutParams.WRAP_CONTENT;
    }
}
