/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui.widget;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;

import eu.kodanetwork.mchost.R;

/**
 * Compact Start / Restart / Stop pill for the classic server cards. Custom drawn
 * so the press bounce, enabled fade and busy spinner are the app's own motion,
 * not a platform ripple.
 */
public class ServerPillButton extends View {

    public static final int KIND_START = 0;
    public static final int KIND_RESTART = 1;
    public static final int KIND_STOP = 2;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spinnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF spinnerRect = new RectF();
    private final float density;
    private final float cornerRadius;
    private final float spinnerStroke;
    private final float horizontalPadding;

    private int kind = KIND_START;
    private boolean light = false;
    private int accent = 0xFFFF6B00;
    private CharSequence label = "";
    private boolean busy = false;
    private float enabledAlpha = 1f;
    private float labelAlpha = 1f;
    private float spinnerAlpha = 0f;
    private float spinnerAngle = 0f;

    private ValueAnimator pressAnimator;
    private ValueAnimator enabledAnimator;
    private ValueAnimator labelAnimator;
    private ValueAnimator spinnerAlphaAnimator;
    private ValueAnimator spinAnimator;

    public ServerPillButton(Context context) {
        this(context, null);
    }

    public ServerPillButton(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ServerPillButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        cornerRadius = 17f * density;
        spinnerStroke = 2f * density;
        horizontalPadding = 14f * density;
        setClickable(true);
        setFocusable(true);
        setWillNotDraw(false);
        Typeface typeface = ResourcesCompat.getFont(context, R.font.font_koda);
        textPaint.setTypeface(typeface != null ? typeface : Typeface.DEFAULT_BOLD);
        textPaint.setFakeBoldText(true);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(12f * getResources().getDisplayMetrics().scaledDensity);
        spinnerPaint.setStyle(Paint.Style.STROKE);
        spinnerPaint.setStrokeCap(Paint.Cap.ROUND);
        spinnerPaint.setStrokeWidth(spinnerStroke);
    }

    public void setKind(int kind) {
        if (this.kind != kind) {
            this.kind = kind;
            invalidate();
        }
    }

    public void setStyle(boolean light, int accent) {
        if (this.light != light || this.accent != accent) {
            this.light = light;
            this.accent = accent;
            invalidate();
        }
    }

    public void setLabel(CharSequence text) {
        CharSequence next = text == null ? "" : text;
        if (TextUtils.equals(label, next)) return;
        label = next;
        setContentDescription(label);
        requestLayout();
        invalidate();
    }

    public void setBusy(boolean busy) {
        if (this.busy == busy) return;
        this.busy = busy;
        if (busy) {
            startSpin();
            animateLabel(0f);
            animateSpinner(1f);
        } else {
            animateLabel(1f);
            animateSpinner(0f);
        }
    }

    private void animateLabel(float target) {
        if (labelAnimator != null) labelAnimator.cancel();
        labelAnimator = ValueAnimator.ofFloat(labelAlpha, target);
        labelAnimator.setDuration(target > labelAlpha ? 180L : 120L);
        labelAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        labelAnimator.addUpdateListener(a -> {
            labelAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        labelAnimator.start();
    }

    private void animateSpinner(float target) {
        if (spinnerAlphaAnimator != null) spinnerAlphaAnimator.cancel();
        spinnerAlphaAnimator = ValueAnimator.ofFloat(spinnerAlpha, target);
        spinnerAlphaAnimator.setDuration(target > spinnerAlpha ? 180L : 140L);
        spinnerAlphaAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        spinnerAlphaAnimator.addUpdateListener(a -> {
            spinnerAlpha = (float) a.getAnimatedValue();
            if (!busy && spinnerAlpha <= 0.001f) stopSpin();
            invalidate();
        });
        spinnerAlphaAnimator.start();
    }

    private void startSpin() {
        if (spinAnimator != null && spinAnimator.isRunning()) return;
        spinAnimator = ValueAnimator.ofFloat(0f, 360f);
        spinAnimator.setDuration(850L);
        spinAnimator.setRepeatCount(ValueAnimator.INFINITE);
        spinAnimator.setInterpolator(new LinearInterpolator());
        spinAnimator.addUpdateListener(a -> {
            spinnerAngle = (float) a.getAnimatedValue();
            invalidate();
        });
        spinAnimator.start();
    }

    private void stopSpin() {
        if (spinAnimator != null) {
            spinAnimator.cancel();
            spinAnimator = null;
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        boolean changed = isEnabled() != enabled;
        super.setEnabled(enabled);
        if (changed) animateEnabled(enabled ? 1f : 0.42f);
    }

    private void animateEnabled(float target) {
        if (enabledAnimator != null) enabledAnimator.cancel();
        enabledAnimator = ValueAnimator.ofFloat(enabledAlpha, target);
        enabledAnimator.setDuration(180L);
        enabledAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        enabledAnimator.addUpdateListener(a -> {
            enabledAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        enabledAnimator.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float textWidth = textPaint.measureText(label, 0, label.length());
        int desiredWidth = Math.round(Math.max(58f * density, textWidth + horizontalPadding * 2f));
        int desiredHeight = Math.round(34f * density);
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rect.set(0f, 0f, w, h);
        float size = 16f * density;
        spinnerRect.set((w - size) / 2f, (h - size) / 2f, (w + size) / 2f, (h + size) / 2f);
    }

    private int backgroundColor() {
        switch (kind) {
            case KIND_START:
                return accent;
            case KIND_STOP:
                return light ? 0xFFFFE6E0 : 0xFF40211D;
            case KIND_RESTART:
            default:
                return light ? 0xFFEEEEEE : getContext().getColor(R.color.card_control);
        }
    }

    private int inkColor() {
        switch (kind) {
            case KIND_START: {
                float lum = (0.299f * Color.red(accent)
                        + 0.587f * Color.green(accent)
                        + 0.114f * Color.blue(accent)) / 255f;
                return lum > 0.78f ? 0xFF1A1208 : 0xFFFFFFFF;
            }
            case KIND_STOP:
                return light ? 0xFF982D21 : 0xFFFFACA0;
            case KIND_RESTART:
            default:
                return light ? 0xFF2A2A2A : getContext().getColor(R.color.txt_primary);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (rect.width() <= 0f || rect.height() <= 0f) return;
        int alpha = Math.round(255 * enabledAlpha);
        if (busy) alpha = Math.round(255 * Math.max(enabledAlpha, 0.9f));

        int bg = backgroundColor();
        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(bg);
        bgPaint.setAlpha(alpha);
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bgPaint);

        int ink = inkColor();
        if (labelAlpha > 0.001f) {
            textPaint.setColor(ink);
            textPaint.setAlpha(Math.round(alpha * labelAlpha));
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, 0, label.length(), rect.centerX(), baseline, textPaint);
        }
        if (spinnerAlpha > 0.001f) {
            spinnerPaint.setColor(ink);
            spinnerPaint.setAlpha(Math.round(alpha * spinnerAlpha));
            canvas.drawArc(spinnerRect, spinnerAngle, 250f, false, spinnerPaint);
        }
        if (isFocused()) {
            Paint focus = new Paint(Paint.ANTI_ALIAS_FLAG);
            focus.setStyle(Paint.Style.STROKE);
            focus.setStrokeWidth(1.5f * density);
            focus.setColor(ink);
            canvas.drawRoundRect(rect.left + density, rect.top + density,
                    rect.right - density, rect.bottom - density,
                    cornerRadius - density, cornerRadius - density, focus);
        }
    }

    private void animatePress(float target, long duration, boolean bounce) {
        float from = getScaleX();
        if (pressAnimator != null) pressAnimator.cancel();
        pressAnimator = ValueAnimator.ofFloat(from, target);
        pressAnimator.setDuration(duration);
        pressAnimator.setInterpolator(bounce ? new OvershootInterpolator(1.6f) : new DecelerateInterpolator(2f));
        pressAnimator.addUpdateListener(a -> {
            float s = (float) a.getAnimatedValue();
            setScaleX(s);
            setScaleY(s);
        });
        pressAnimator.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                setPressed(true);
                animatePress(0.90f, 70L, false);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (isPressed()) {
                    boolean inside = event.getX() >= 0f && event.getX() <= getWidth()
                            && event.getY() >= 0f && event.getY() <= getHeight();
                    if (!inside) {
                        setPressed(false);
                        animatePress(1f, 160L, true);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (isPressed()) {
                    setPressed(false);
                    boolean inside = event.getX() >= 0f && event.getX() <= getWidth()
                            && event.getY() >= 0f && event.getY() <= getHeight();
                    animatePress(1f, 230L, true);
                    if (inside) performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                setPressed(false);
                animatePress(1f, 180L, true);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pressAnimator != null) pressAnimator.cancel();
        if (spinAnimator != null) spinAnimator.cancel();
        super.onDetachedFromWindow();
    }
}
