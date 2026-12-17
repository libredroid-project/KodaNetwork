// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import androidx.appcompat.widget.AppCompatEditText;

import java.util.Arrays;

import eu.kodanetwork.mchost.util.ThemeHelper;

/** A single scroll surface. Wrapped rows keep their source line number. */
public final class EditorField extends AppCompatEditText {
    private final Paint gutter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint();
    private final Path selection = new Path();
    private final float dp;
    private final boolean light;
    private int[] lines = {0};
    private int[] matches = {};
    private int current = -1, matchLength;
    private Runnable cursorMoved;
    private final OverScroller fling;
    private final ViewConfiguration gestures;
    private VelocityTracker velocity;
    private boolean dragged;
    private int downY;

    public EditorField(Context context, AttributeSet attrs) {
        super(context, attrs);
        fling = new OverScroller(context);
        gestures = ViewConfiguration.get(context);
        dp = getResources().getDisplayMetrics().density;
        light = ThemeHelper.isLightMode(context);
        setTextDirection(TEXT_DIRECTION_LTR);
        setGravity(android.view.Gravity.LEFT | android.view.Gravity.TOP);
        setHorizontallyScrolling(false);
        gutter.setTextAlign(Paint.Align.RIGHT);
        gutter.setTypeface(android.graphics.Typeface.MONOSPACE);
        updateLines("");
    }

    void onCursorMoved(Runnable action) { cursorMoved = action; }

    @Override protected void onSelectionChanged(int start, int end) {
        super.onSelectionChanged(start, end);
        if (cursorMoved != null) cursorMoved.run();
    }

    void updateLines(String text) {
        int count = 1;
        for (int i = text.indexOf('\n'); i != -1; i = text.indexOf('\n', i + 1)) count++;
        lines = new int[count];
        int start = 0;
        for (int i = 1; i < count; i++) {
            start = text.indexOf('\n', start) + 1;
            lines[i] = start;
        }
        gutter.setTextSize(getTextSize() * .84f);
        int width = Math.round(gutter.measureText("8") * Math.max(2, Integer.toString(count).length()) + 26 * dp);
        if (getPaddingLeft() != width) setPadding(width, (int) (12*dp), (int) (12*dp), (int) (28*dp));
        invalidate();
    }

    int lineAt(int offset) {
        int pos = Arrays.binarySearch(lines, Math.max(offset, 0));
        return pos < 0 ? -pos - 2 : pos;
    }

    int lineCount() { return lines.length; }
    int startOf(int line) { return lines[line]; }

    void mark(int[] offsets, int length, int active) {
        matches = offsets;
        matchLength = length;
        current = active;
        invalidate();
    }

    private int scrollLimit() {
        Layout layout = getLayout();
        return layout == null ? 0 : Math.max(0, layout.getHeight() - getHeight()
                + getCompoundPaddingTop() + getCompoundPaddingBottom());
    }

    // EditText handles taps, selection handles and dragging. Give a released drag its momentum.
    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            fling.forceFinished(true);
            if (velocity != null) velocity.recycle();
            velocity = VelocityTracker.obtain();
            downY = getScrollY();
            dragged = false;
        }
        if (velocity != null) velocity.addMovement(event);
        boolean handled = super.onTouchEvent(event);
        if (action == MotionEvent.ACTION_MOVE && Math.abs(getScrollY() - downY) > gestures.getScaledTouchSlop())
            dragged = true;
        if (velocity != null && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            if (action == MotionEvent.ACTION_UP && dragged && !hasSelection() && scrollLimit() > 0) {
                velocity.computeCurrentVelocity(1000, gestures.getScaledMaximumFlingVelocity());
                int speed = Math.round(-velocity.getYVelocity());
                if (Math.abs(speed) >= gestures.getScaledMinimumFlingVelocity()) {
                    fling.fling(0, getScrollY(), 0, speed, 0, 0, 0, scrollLimit());
                    postInvalidateOnAnimation();
                }
            }
            velocity.recycle();
            velocity = null;
        }
        return handled;
    }

    @Override public void computeScroll() {
        if (fling != null && fling.computeScrollOffset()) {
            scrollTo(0, Math.min(scrollLimit(), fling.getCurrY()));
            postInvalidateOnAnimation();
        } else super.computeScroll();
    }

    @Override protected void onDetachedFromWindow() {
        if (velocity != null) velocity.recycle();
        velocity = null;
        fling.forceFinished(true);
        super.onDetachedFromWindow();
    }

    void reveal(int offset) {
        fling.forceFinished(true);
        Layout layout = getLayout();
        if (layout == null) return;
        int line = layout.getLineForOffset(offset);
        int height = getHeight() - getCompoundPaddingTop() - getCompoundPaddingBottom();
        int y = layout.getLineTop(line) - height / 3;
        scrollTo(0, Math.max(0, Math.min(y, layout.getHeight() - height)));
    }

    @Override protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout != null && layout.getLineCount() != 0) {
            int from = layout.getLineForVertical(getScrollY());
            int to = layout.getLineForVertical(getScrollY() + getHeight());
            int row = lineAt(getSelectionEnd());
            canvas.save();
            canvas.translate(getCompoundPaddingLeft(), getExtendedPaddingTop());
            int cursor = layout.getLineForOffset(Math.max(0, getSelectionEnd()));
            if (isFocused() && getSelectionStart() == getSelectionEnd()) {
                mark.setColor(light ? 0x09000000 : 0x0EFFFFFF);
                canvas.drawRect(-getPaddingLeft(), layout.getLineTop(cursor), getWidth(),
                        layout.getLineBottom(cursor), mark);
            }
            int first = Arrays.binarySearch(matches, layout.getLineStart(from));
            if (first < 0) first = Math.max(0, -first - 2);
            for (int i = first; i < matches.length && matches[i] < layout.getLineEnd(to); i++) {
                int end = matches[i] + matchLength;
                if (end > length()) continue;
                mark.setColor(i == current ? 0x88FF902A : 0x44FFBE45);
                selection.reset();
                layout.getSelectionPath(matches[i], end, selection);
                canvas.drawPath(selection, mark);
            }
            for (int i = from; i <= to; i++) {
                int n = Arrays.binarySearch(lines, layout.getLineStart(i));
                if (n < 0) continue;
                gutter.setColor(n == row ? (light ? 0xFF1A1A1A : 0xFFF0F0F0)
                        : (light ? 0xFF666671 : 0xFF94949F));
                canvas.drawText(Integer.toString(n + 1), -14 * dp, layout.getLineBaseline(i), gutter);
            }
            canvas.restore();
        }
        super.onDraw(canvas);
    }
}
