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

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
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

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.HapticUtil;
import eu.kodanetwork.mchost.util.ThemeHelper;

/**
 * Bottom-bar button for the New server wizard. It draws a left-to-right fill
 * while the page waits, and turns red with a vibration, a side-to-side shake
 * and a red exclamation badge when tapped while still unavailable.
 */
public class WizardActionButton extends View {

    public static final int STYLE_PRIMARY = 0;
    public static final int STYLE_OUTLINE = 1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private final float density;
    private final SliderPalette palette;
    private int style = STYLE_PRIMARY;
    private CharSequence label = "";
    private float fillProgress = 1f;
    private float error = 0f;
    private float pressScale = 1f;
    private ValueAnimator fillAnimator;
    private ValueAnimator errorAnimator;
    private ValueAnimator shakeAnimator;
    private ValueAnimator pressAnimator;

    public WizardActionButton(Context context) {
        this(context, null);
    }

    public WizardActionButton(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public WizardActionButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        palette = eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(context)
                || eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(context)
                ? new SliderPalette(context) : null;
        setClickable(true);
        setFocusable(true);
        setWillNotDraw(false);
        setTag(R.id.sleek_touch_tag, Boolean.TRUE);
        Typeface typeface = ResourcesCompat.getFont(context, R.font.font_koda);
        textPaint.setTypeface(typeface != null ? typeface : Typeface.DEFAULT_BOLD);
        textPaint.setFakeBoldText(true);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(14f * getResources().getDisplayMetrics().scaledDensity);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setStyle(int style) {
        if (this.style != style) {
            this.style = style;
            invalidate();
        }
    }

    public void setText(CharSequence text) {
        CharSequence next = text == null ? "" : text;
        if (TextUtils.equals(label, next)) return;
        label = next;
        setContentDescription(label);
        requestLayout();
        invalidate();
    }

    public void setText(int resId) {
        setText(getContext().getString(resId));
    }

    public void setFillProgress(float progress) {
        this.fillProgress = Math.max(0f, Math.min(1f, progress));
        invalidate();
    }

    public void cancelFill() {
        if (fillAnimator != null) {
            fillAnimator.cancel();
            fillAnimator = null;
        }
    }

    /** fills from empty to full over durationMs; clickable readiness is handled by the host. */
    public void animateFill(long durationMs) {
        cancelFill();
        fillProgress = 0f;
        invalidate();
        fillAnimator = ValueAnimator.ofFloat(0f, 1f);
        fillAnimator.setDuration(Math.max(1L, durationMs));
        fillAnimator.setInterpolator(new LinearInterpolator());
        fillAnimator.addUpdateListener(a -> setFillProgress((float) a.getAnimatedValue()));
        fillAnimator.start();
    }

    public void setFillFull() {
        cancelFill();
        setFillProgress(1f);
    }

    /** red flash, horizontal shake, vibration and a red exclamation mark. */
    public void playError() {
        HapticUtil.forceVibrate(getContext(), 160);
        if (errorAnimator != null) errorAnimator.cancel();
        // keyframes for a quick in, hold, fade
        android.animation.Keyframe k0 = android.animation.Keyframe.ofFloat(0f, 0f);
        android.animation.Keyframe k1 = android.animation.Keyframe.ofFloat(0.12f, 1f);
        android.animation.Keyframe k2 = android.animation.Keyframe.ofFloat(0.78f, 1f);
        android.animation.Keyframe k3 = android.animation.Keyframe.ofFloat(1f, 0f);
        android.animation.PropertyValuesHolder pvh = android.animation.PropertyValuesHolder.ofKeyframe(
                "error", k0, k1, k2, k3);
        errorAnimator = ValueAnimator.ofPropertyValuesHolder(pvh);
        errorAnimator.setDuration(860L);
        errorAnimator.addUpdateListener(a -> {
            error = (float) a.getAnimatedValue();
            invalidate();
        });
        errorAnimator.start();

        if (shakeAnimator != null) shakeAnimator.cancel();
        float dx = 11f * density;
        shakeAnimator = ValueAnimator.ofFloat(0f, -dx, dx, -dx * 0.75f, dx * 0.75f, -dx * 0.4f, dx * 0.4f, 0f);
        shakeAnimator.setDuration(430L);
        shakeAnimator.setInterpolator(new LinearInterpolator());
        shakeAnimator.addUpdateListener(a -> setTranslationX((float) a.getAnimatedValue()));
        shakeAnimator.start();
    }

    private int accent() {
        int accent = 0xFFFF6B00;
        try {
            SharedPreferences prefs = App.getPrefs(getContext());
            accent = Color.parseColor(prefs.getString("theme_color", "#FF6B00"));
            accent = eu.kodanetwork.mchost.extension.ExtensionThemes.activeAccent(getContext(), accent);
        } catch (Throwable ignored) {
        }
        return accent;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float textWidth = textPaint.measureText(label, 0, label.length());
        int desiredWidth = Math.round(Math.max(120f * density, textWidth + 44f * density));
        int desiredHeight = Math.round(56f * density);
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rect.set(0f, 0f, w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (rect.width() <= 0f || rect.height() <= 0f) return;
        boolean light = ThemeHelper.isLightMode(getContext());
        int accent = palette == null ? accent() : palette.active;
        int bg;
        int ink;
        if (style == STYLE_OUTLINE) {
            bg = palette != null ? palette.track : light ? 0xFFEEEEEE : getContext().getColor(R.color.card_control);
            ink = palette != null ? palette.label : light ? 0xFF303035 : getContext().getColor(R.color.txt_primary);
        } else {
            bg = accent;
            ink = androidx.core.graphics.ColorUtils.calculateContrast(Color.BLACK, bg | 0xFF000000) >= 4.5
                    ? Color.BLACK : Color.WHITE;
        }
        float radius = Math.min(14f * density, rect.height() / 2f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(bg);
        paint.setAlpha(255);
        if (error > 0.001f) {
            int errorBg = blend(bg, 0xFFE53935, error);
            paint.setColor(errorBg);
        }
        canvas.drawRoundRect(rect, radius, radius, paint);

        if (style == STYLE_PRIMARY) {
            // fill sweep from left to right while the page gate is running
            float progress = Math.max(0f, Math.min(1f, fillProgress));
            if (progress < 0.999f) {
                paint.setColor(0x22000000);
                canvas.drawRoundRect(rect, radius, radius, paint);
                float right = rect.left + rect.width() * progress;
                if (right > rect.left) {
                    canvas.save();
                    android.graphics.Path clip = new android.graphics.Path();
                    clip.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW);
                    canvas.clipPath(clip);
                    int fillColor = error > 0.001f ? blend(accent, 0xFFE53935, error) : accent;
                    paint.setColor(fillColor);
                    canvas.drawRect(rect.left, rect.top, right, rect.bottom, paint);
                    canvas.restore();
                }
            }
        }

        if (error > 0.001f) {
            paint.setColor(0xFFFFFFFF);
            paint.setAlpha(Math.round(255 * Math.max(0f, Math.min(1f, error))));
            // subtle glow edge
            stroke.setStrokeWidth(2f * density);
            stroke.setColor(0xFFFF5252);
            stroke.setAlpha(Math.round(255 * Math.max(0f, Math.min(1f, error))));
            float inset = 1.5f * density;
            canvas.drawRoundRect(rect.left + inset, rect.top + inset,
                    rect.right - inset, rect.bottom - inset, radius, radius, stroke);
        }

        textPaint.setColor(ink);
        float textAlpha = style == STYLE_PRIMARY && fillProgress < 0.999f ? 0.82f : 1f;
        textPaint.setAlpha(Math.round(255 * textAlpha));
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f;
        float textCx = rect.centerX();
        if (error > 0.001f) {
            // leave room for the red exclamation badge on the right
            textCx = Math.max(rect.left + 24f * density, rect.centerX() - 12f * density);
        }
        canvas.drawText(label, 0, label.length(), textCx, baseline, textPaint);

        if (error > 0.001f) {
            drawErrorBadge(canvas);
        }
        if (isFocused()) {
            stroke.setStrokeWidth(1.5f * density);
            stroke.setColor(ink);
            stroke.setAlpha(200);
            float inset = density;
            canvas.drawRoundRect(rect.left + inset, rect.top + inset,
                    rect.right - inset, rect.bottom - inset, radius, radius, stroke);
        }
    }

    private void drawErrorBadge(Canvas canvas) {
        float a = Math.max(0f, Math.min(1f, error));
        float radius = 11f * density;
        float cx = rect.right - 22f * density;
        float cy = rect.centerY();
        // white bubble so the red exclamation stays readable on the red button
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha(Math.round(255 * a));
        canvas.drawCircle(cx, cy, radius * (0.85f + 0.15f * a), paint);

        TextPaint bang = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bang.setTypeface(textPaint.getTypeface());
        bang.setFakeBoldText(true);
        bang.setTextAlign(Paint.Align.CENTER);
        bang.setTextSize(15f * density);
        bang.setColor(0xFFD32F2F);
        bang.setAlpha(Math.round(255 * a));
        Paint.FontMetrics fm = bang.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText("!", 0, 1, cx, baseline, bang);
    }

    private static int blend(int from, int to, float amount) {
        float a = 1f - amount;
        int r = Math.round(Color.red(from) * a + Color.red(to) * amount);
        int g = Math.round(Color.green(from) * a + Color.green(to) * amount);
        int b = Math.round(Color.blue(from) * a + Color.blue(to) * amount);
        return Color.rgb(Math.max(0, Math.min(255, r)),
                Math.max(0, Math.min(255, g)),
                Math.max(0, Math.min(255, b)));
    }

    private void animatePress(float target, long duration, boolean bounce) {
        if (pressAnimator != null) pressAnimator.cancel();
        pressAnimator = ValueAnimator.ofFloat(getScaleX(), target);
        pressAnimator.setDuration(duration);
        pressAnimator.setInterpolator(bounce ? new OvershootInterpolator(1.4f) : new DecelerateInterpolator(2f));
        pressAnimator.addUpdateListener(a -> {
            pressScale = (float) a.getAnimatedValue();
            setScaleX(pressScale);
            setScaleY(pressScale);
        });
        pressAnimator.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                setPressed(true);
                animatePress(0.96f, 70L, false);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (isPressed() && (event.getX() < 0 || event.getX() > getWidth()
                        || event.getY() < 0 || event.getY() > getHeight())) {
                    setPressed(false);
                    animatePress(1f, 160L, true);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (isPressed()) {
                    setPressed(false);
                    boolean inside = event.getX() >= 0 && event.getX() <= getWidth()
                            && event.getY() >= 0 && event.getY() <= getHeight();
                    animatePress(1f, 220L, true);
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
        cancelFill();
        if (errorAnimator != null) errorAnimator.cancel();
        if (shakeAnimator != null) shakeAnimator.cancel();
        super.onDetachedFromWindow();
    }

}
