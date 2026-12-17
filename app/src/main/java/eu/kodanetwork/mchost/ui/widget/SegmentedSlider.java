// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.ui.ActionMotion;

/** A single selection shared by settings, the creation wizard and sheet options. */
public final class SegmentedSlider extends LinearLayout {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SliderPalette palette;
    private final float radius;
    private int selected;
    private float left, right;
    private ValueAnimator motion;

    public SegmentedSlider(Context context) {
        this(context, null);
    }

    public SegmentedSlider(Context context, AttributeSet attrs) {
        super(context, attrs);
        palette = new SliderPalette(context);
        radius = getResources().getDimension(R.dimen.koda_control_radius);
        int inset = getResources().getDimensionPixelSize(R.dimen.koda_slider_inset);
        setBackground(palette.background(context));
        setPadding(inset, inset, inset, inset);
        setOrientation(HORIZONTAL);
        setBaselineAligned(false);
        setWillNotDraw(false);
        fill.setColor(palette.active);
    }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        select(0, false);
    }

    public void select(int index, boolean animate) {
        if (index < 0 || index >= getChildCount()) return;
        selected = index;
        for (int i = 0; i < getChildCount(); i++) {
            View item = getChildAt(i);
            item.setSelected(i == selected);
            // The domain selectors wrap the text so a disabled domain can intercept taps.
            View label = item instanceof ViewGroup wrapper ? wrapper.getChildAt(0) : item;
            if (label instanceof TextView text) {
                text.setSelected(i == selected);
                text.setTextColor(i == selected || (isCumulative() && i < selected)
                        ? palette.selectedLabel : palette.label);
            }
        }
        if (isLaidOut()) position(animate && ActionMotion.enabled(this));
    }

    private boolean isCumulative() {
        return getId() == R.id.backup_slider;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // Initial layout, rotation and previously hidden wizard steps all use actual child bounds.
        if (changed || motion == null || !motion.isRunning()) position(false);
    }

    private void position(boolean animate) {
        View target = getChildAt(selected);
        if (target == null) return;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float endLeft = isCumulative() && !rtl ? getPaddingLeft() : target.getLeft();
        float endRight = isCumulative() && rtl ? getWidth() - getPaddingRight() : target.getRight();
        if (motion != null) motion.cancel();
        if (!animate || (left == endLeft && right == endRight)) {
            left = endLeft;
            right = endRight;
            invalidate();
            return;
        }
        float startLeft = left, startRight = right;
        motion = ValueAnimator.ofFloat(0f, 1f);
        motion.setDuration(200);
        motion.setInterpolator(new DecelerateInterpolator());
        motion.addUpdateListener(a -> {
            float f = a.getAnimatedFraction();
            left = startLeft + f * (endLeft - startLeft);
            right = startRight + f * (endRight - startRight);
            invalidate();
        });
        motion.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float inner = radius - getPaddingTop();
        canvas.drawRoundRect(left, getPaddingTop(), right, getHeight() - getPaddingBottom(), inner, inner, fill);
    }

    @Override protected void onDetachedFromWindow() {
        if (motion != null) motion.end();
        super.onDetachedFromWindow();
    }
}
