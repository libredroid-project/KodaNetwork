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
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.extension.ExtensionThemes;
import eu.kodanetwork.mchost.util.HapticUtil;
import eu.kodanetwork.mchost.util.ThemeHelper;

/**
 * The classic home's bottom dock: a compact gradient scrim and one primary
 * "New server" action. Draws the whole surface itself so no theme pass or
 * platform ripple can flatten the custom press spring or inline plus motion.
 */
public class HomeBottomDock extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path buttonPath = new Path();
    private final RectF buttonRect = new RectF();

    private final float density;
    private final float cornerRadius;
    private final float buttonHeight;
    private final float bottomMargin;
    private final float plusHalfLength;

    private int accentColor = 0xFFFF6B00;
    private int inkColor = Color.WHITE;
    private int backgroundColor;
    private int shadowColor = 0x66000000;
    private LinearGradient scrimShader;
    private LinearGradient buttonShader;
    private CharSequence label = "";

    private float press = 0f;
    private float plusProgress = 0f;
    private boolean pressed = false;
    private ValueAnimator pressAnimator;
    private ValueAnimator plusAnimator;

    public HomeBottomDock(Context context) {
        this(context, null);
    }

    public HomeBottomDock(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public HomeBottomDock(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        cornerRadius = 18f * density;
        buttonHeight = 56f * density;
        bottomMargin = 14f * density;
        plusHalfLength = 7f * density;

        setClickable(true);
        setFocusable(true);
        setWillNotDraw(false);
        // haptics only inside the real button bounds, never on the scrim
        setTag(R.id.sleek_touch_tag, Boolean.TRUE);

        Typeface typeface = ResourcesCompat.getFont(context, R.font.font_koda);
        textPaint.setTypeface(typeface != null ? typeface : Typeface.DEFAULT_BOLD);
        textPaint.setFakeBoldText(true);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(16f * getResources().getDisplayMetrics().scaledDensity);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        label = getContext().getString(R.string.website_new_server);
        refreshPalette();
    }

    private void refreshPalette() {
        Context context = getContext();
        boolean light = ThemeHelper.isLightMode(context);
        backgroundColor = light ? 0xFFF5F5F5 : getContext().getColor(R.color.bg_void);
        shadowColor = light ? 0x3D000000 : 0x66000000;

        int accent = 0xFFFF6B00;
        try {
            SharedPreferences prefs = App.getPrefs(context);
            accent = Color.parseColor(prefs.getString("theme_color", "#FF6B00"));
        } catch (Throwable ignored) {
        }
        try {
            accent = ExtensionThemes.activeAccent(context, accent);
        } catch (Throwable ignored) {
        }
        accentColor = accent;
        float luminance = (0.299f * Color.red(accent)
                + 0.587f * Color.green(accent)
                + 0.114f * Color.blue(accent)) / 255f;
        inkColor = luminance > 0.78f ? 0xFF1A1208 : Color.WHITE;
        buildShaders();
    }

    private void buildShaders() {
        int height = getHeight();
        if (height <= 0) height = Math.round(104f * density);
        // Compact fade ending at the button top: content never peeks around the
        // sides and the scrim only covers the strip directly above the button.
        float fadeEnd = buttonRect.height() > 0f
                ? Math.min(height, buttonRect.top)
                : height;
        int c0 = Color.argb(0, Color.red(backgroundColor), Color.green(backgroundColor), Color.blue(backgroundColor));
        int c1 = Color.argb(140, Color.red(backgroundColor), Color.green(backgroundColor), Color.blue(backgroundColor));
        int c2 = Color.argb(248, Color.red(backgroundColor), Color.green(backgroundColor), Color.blue(backgroundColor));
        scrimShader = new LinearGradient(0f, 0f, 0f, Math.max(1f, fadeEnd),
                new int[]{c0, c1, c2, backgroundColor},
                new float[]{0f, 0.45f, 0.86f, 1f}, Shader.TileMode.CLAMP);

        int highlight = mixColor(accentColor, Color.WHITE, 0.10f);
        int deep = mixColor(accentColor, Color.BLACK, 0.07f);
        if (buttonRect.width() > 0f) {
            buttonShader = new LinearGradient(buttonRect.left, buttonRect.top,
                    buttonRect.left, buttonRect.bottom,
                    new int[]{highlight, accentColor, deep},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        } else {
            buttonShader = null;
        }
    }

    private static int mixColor(int from, int to, float amount) {
        float a = 1f - amount;
        int r = Math.round(Color.red(from) * a + Color.red(to) * amount);
        int g = Math.round(Color.green(from) * a + Color.green(to) * amount);
        int b = Math.round(Color.blue(from) * a + Color.blue(to) * amount);
        return Color.rgb(Math.max(0, Math.min(255, r)),
                Math.max(0, Math.min(255, g)),
                Math.max(0, Math.min(255, b)));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float margin = 16f * density;
        float maxWidth = 560f * density;
        float bw = Math.min(Math.max(0f, w - margin * 2f), maxWidth);
        float left = (w - bw) / 2f;
        float bh = Math.min(buttonHeight, Math.max(0f, h - bottomMargin));
        float top = h - bottomMargin - bh;
        buttonRect.set(left, top, left + bw, top + bh);
        buttonPath.reset();
        buttonPath.addRoundRect(buttonRect, cornerRadius, cornerRadius, Path.Direction.CW);
        buildShaders();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (buttonRect.width() <= 0f || buttonRect.height() <= 0f) return;

        paint.setShader(scrimShader);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), paint);
        paint.setShader(null);

        float scale = 1f - 0.024f * press;
        canvas.save();
        canvas.translate(0f, 1.4f * density * press);
        canvas.scale(scale, scale, buttonRect.centerX(), buttonRect.centerY());

        // soft drop shadow that belongs to the button, not the whole dock
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(shadowColor);
        canvas.drawRoundRect(buttonRect.left, buttonRect.top + 3f * density,
                buttonRect.right, buttonRect.bottom + 3f * density,
                cornerRadius, cornerRadius, paint);

        // accent gradient; no outline or inner stroke
        paint.setAlpha(255);
        paint.setShader(buttonShader);
        canvas.drawRoundRect(buttonRect, cornerRadius, cornerRadius, paint);
        paint.setShader(null);

        // inline "+" and "New server" centered as one coherent label
        paint.setAlpha(255);
        textPaint.setColor(inkColor);
        CharSequence fitted = TextUtils.ellipsize(label, textPaint,
                Math.max(0f, buttonRect.width() - 96f * density), TextUtils.TruncateAt.END);
        float textWidth = textPaint.measureText(fitted, 0, fitted.length());
        float gap = 13f * density;
        float plusWidth = plusHalfLength * 2f;
        float totalWidth = plusWidth + gap + textWidth;
        float startX = buttonRect.centerX() - totalWidth / 2f;
        float plusCenterX = startX + plusHalfLength;
        float centerY = buttonRect.centerY();

        canvas.save();
        canvas.translate(plusCenterX, centerY);
        canvas.rotate(90f * plusProgress);
        float plusScale = 1f + 0.14f * plusProgress;
        canvas.scale(plusScale, plusScale);
        strokePaint.setStrokeWidth(2.7f * density);
        strokePaint.setColor(inkColor);
        canvas.drawLine(-plusHalfLength, 0f, plusHalfLength, 0f, strokePaint);
        canvas.drawLine(0f, -plusHalfLength, 0f, plusHalfLength, strokePaint);
        canvas.restore();

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = centerY - (fm.ascent + fm.descent) / 2f;
        float textX = startX + plusWidth + gap;
        canvas.drawText(fitted, 0, fitted.length(), textX, baseline, textPaint);

        if (isFocused()) {
            strokePaint.setStrokeWidth(2f * density);
            strokePaint.setColor(inkColor == Color.WHITE ? 0xE6FFFFFF : 0xCC000000);
            float f = 2.5f * density;
            canvas.drawRoundRect(buttonRect.left + f, buttonRect.top + f,
                    buttonRect.right - f, buttonRect.bottom - f,
                    cornerRadius - f, cornerRadius - f, strokePaint);
        }
        canvas.restore();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshPalette();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimators();
        super.onDetachedFromWindow();
    }

    private void cancelAnimators() {
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        if (plusAnimator != null) {
            plusAnimator.cancel();
            plusAnimator = null;
        }
    }

    private void animatePress(float target, long duration, boolean bounce) {
        if (pressAnimator != null) pressAnimator.cancel();
        pressAnimator = ValueAnimator.ofFloat(press, target);
        pressAnimator.setDuration(duration);
        pressAnimator.setInterpolator(bounce ? new OvershootInterpolator(1.5f) : new DecelerateInterpolator(1.8f));
        pressAnimator.addUpdateListener(a -> {
            press = (float) a.getAnimatedValue();
            invalidate();
        });
        pressAnimator.start();
    }

    private void animatePlus(float target) {
        if (plusAnimator != null) plusAnimator.cancel();
        plusAnimator = ValueAnimator.ofFloat(plusProgress, target);
        plusAnimator.setDuration(target > plusProgress ? 120L : 280L);
        plusAnimator.setInterpolator(target > plusProgress
                ? new DecelerateInterpolator(2f) : new OvershootInterpolator(1.8f));
        plusAnimator.addUpdateListener(a -> {
            plusProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        plusAnimator.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!buttonRect.contains(x, y)) return false;
                pressed = true;
                HapticUtil.forceVibrate(getContext(), 40);
                animatePress(1f, 110L, false);
                animatePlus(1f);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pressed && !buttonRect.contains(x, y)) {
                    cancelPress();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (pressed) {
                    boolean inside = buttonRect.contains(x, y);
                    pressed = false;
                    animatePress(0f, 240L, true);
                    animatePlus(0f);
                    if (inside) performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pressed) cancelPress();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void cancelPress() {
        pressed = false;
        animatePress(0f, 180L, false);
        animatePlus(0f);
    }

    /** small settle bounce when a screen returns to the home icon/button it came from. */
    public void playReturnPulse() {
        animatePress(0f, 1L, false);
        press = 0.85f;
        invalidate();
        animatePress(0f, 300L, true);
        animatePlus(0f);
    }

    /** Button bounds in this view's local coordinates, for the launch reveal. */
    public void getButtonRectLocal(Rect out) {
        if (out == null) return;
        out.set(Math.round(buttonRect.left), Math.round(buttonRect.top),
                Math.round(buttonRect.right), Math.round(buttonRect.bottom));
    }
}
