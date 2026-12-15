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

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.core.content.res.ResourcesCompat;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.VibrationRamp;

/**
 * The custom Ultra Performance Mode panel.
 *
 * Background: the React Bits Aurora shader rendered by {@link AuroraBackgroundView}.
 * Foreground: the React Bits HoldButton behaviour (reactbits.dev/micro/hold-button)
 * implemented natively: holding fills the button from left to right with a wavy crest,
 * haptics accelerate while the fill grows, and when it is full the card asks the
 * activity to explode it into a full screen Light Tunnel + Stroke Text sequence.
 * The comet line keeps travelling around the rounded border all the time.
 */
public class UltraModeCard extends FrameLayout {

    public interface Listener {
        /** called when the hold button is completed: true wants ultra on, false off. */
        void onUltraToggleRequested(boolean enable);
    }

    private static final int[] STOPS = {0xFF7CFF67, 0xFFA8A441, 0xFF8F5CFF};

    private final AuroraBackgroundView aurora;
    private final ForegroundView foreground;
    private Listener listener;
    private boolean active;

    public UltraModeCard(Context context) {
        this(context, null);
    }

    public UltraModeCard(Context context, AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0A0E15, 0xFF0C0B17, 0xFF130F21});
        bg.setCornerRadius(d * 22f);
        setBackground(bg);
        setClipToOutline(true);

        aurora = new AuroraBackgroundView(context);
        addView(aurora, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        foreground = new ForegroundView(context);
        foreground.setHost(new Host() {
            @Override
            public void onHoldCompleted() {
                if (listener != null) listener.onUltraToggleRequested(true);
            }

            @Override
            public void onActiveTapped() {
                if (listener != null) listener.onUltraToggleRequested(false);
            }
        });
        addView(foreground, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        foreground.setActive(active);
    }

    public boolean isActive() {
        return active;
    }

    public void setRunning(boolean running) {
        foreground.setRunning(running);
    }

    /** the readable line under the title: description while off, live status while on. */
    public void setBody(String text, int color) {
        foreground.setBody(text, color);
    }

    /** subtle completion pulse (the big explosion is handled by the activity overlay). */
    public void playActivation() {
        foreground.playDonePulse();
    }

    public void playDeactivation() {
        foreground.playDimFlash();
    }

    /** screen coordinates of the hold button, used as the origin of the full-screen explosion. */
    public void getThrottleButtonScreenRect(Rect out) {
        foreground.getButtonScreenRect(out);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                aurora.setPointer(ev.getX() / w, ev.getY() / h);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                aurora.clearPointer();
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        aurora.clearPointer();
        foreground.onDetached();
    }

    private interface Host {
        void onHoldCompleted();
        void onActiveTapped();
    }

    /** foreground: header, body, hold button, travelling border line. */
    private static final class ForegroundView extends View {

        private final float d;
        private final float sp;

        private final Paint eyebrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint headGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint crestPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path clipPath = new Path();
        private final Path borderPath = new Path();
        private final Path buttonClip = new Path();
        private final Path fillPath = new Path();
        private final Path iconPath = new Path();
        private final PathMeasure borderMeasure = new PathMeasure();
        private final RectF cardRect = new RectF();
        private final RectF buttonRect = new RectF();
        private final RectF insetRect = new RectF();

        private final String eyebrowText;
        private final String titleText;
        private final String holdIdleText;
        private final String holdDoneText;

        private Host host;
        private boolean active;
        private boolean running;

        private String bodyText = "";
        private int bodyColor = 0xFFD5D8E4;
        private StaticLayout bodyLayout;

        private float radius;
        private float contentX;
        private float eyebrowY;
        private float titleY;
        private float bodyTop;
        private float bodyMaxHeight;
        private float borderLength;
        private float buttonRadius;
        private Shader buttonGradient;
        private Shader iconGradient;

        // hold button animation state
        private float progress;      // 0..1 fill
        private boolean holding;
        private boolean releasing;
        private long holdStartMs;
        private long releaseStartMs;
        private float releaseFrom;
        private long donePulseStartMs = -1;
        private long dimStartMs = -1;
        private float pressAmount;
        private boolean activePressed;
        private long activePressStartMs;
        private boolean dragMovedOut;
        private boolean windowSecured;

        private final VibrationRamp.Hold holdVibrator;

        private long firstFrameMs;
        private long lastFrameMs;
        private final int touchSlop;

        ForegroundView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            sp = context.getResources().getDisplayMetrics().scaledDensity;
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            setFocusable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);

            eyebrowText = safeString(R.string.ultra_performance, "Ultra Performance Mode");
            titleText = safeString(R.string.ultra_card_title, "Full throttle");
            holdIdleText = safeString(R.string.ultra_hold_idle, "Hold to activate");
            holdDoneText = safeString(R.string.ultra_hold_done, "Ultra active");

            holdVibrator = new VibrationRamp.Hold(context);
            setupPaints();
            updateAccessibility();
        }

        private String safeString(int res, String fallback) {
            try {
                return getContext().getString(res);
            } catch (Exception e) {
                return fallback;
            }
        }

        void setHost(Host host) {
            this.host = host;
        }

        private void setupPaints() {
            Typeface bold = ResourcesCompat.getFont(getContext(), R.font.space_grotesk_bold);
            Typeface medium = ResourcesCompat.getFont(getContext(), R.font.space_grotesk_medium);
            Typeface regular = ResourcesCompat.getFont(getContext(), R.font.font_koda);
            if (bold == null) bold = Typeface.DEFAULT_BOLD;
            if (medium == null) medium = bold;
            if (regular == null) regular = Typeface.DEFAULT;

            eyebrowPaint.setTypeface(medium);
            eyebrowPaint.setTextSize(sp * 11f);
            eyebrowPaint.setLetterSpacing(0.045f);
            eyebrowPaint.setColor(0xFFF2F4FA);

            titlePaint.setTypeface(bold);
            titlePaint.setTextSize(sp * 25f);
            titlePaint.setLetterSpacing(0.005f);
            titlePaint.setColor(0xFFF8F9FD);

            bodyPaint.setTypeface(regular);
            bodyPaint.setTextSize(sp * 12.5f);
            bodyPaint.setColor(bodyColor);
            bodyPaint.setLetterSpacing(0.005f);

            labelPaint.setTypeface(bold);
            labelPaint.setTextSize(sp * 14f);
            labelPaint.setLetterSpacing(0.015f);

            borderBasePaint.setStyle(Paint.Style.STROKE);
            borderBasePaint.setStrokeWidth(d * 1.1f);
            borderLinePaint.setStyle(Paint.Style.STROKE);
            borderLinePaint.setStrokeCap(Paint.Cap.ROUND);
            borderLinePaint.setStrokeJoin(Paint.Join.ROUND);
            borderGlowPaint.setStyle(Paint.Style.STROKE);
            borderGlowPaint.setStrokeCap(Paint.Cap.ROUND);
            borderGlowPaint.setStrokeJoin(Paint.Join.ROUND);
            headGlowPaint.setStyle(Paint.Style.FILL);

            buttonBasePaint.setStyle(Paint.Style.FILL);
            buttonStrokePaint.setStyle(Paint.Style.STROKE);
            buttonStrokePaint.setStrokeWidth(d * 1.2f);
            buttonFillPaint.setStyle(Paint.Style.FILL);
            buttonGlowPaint.setStyle(Paint.Style.FILL);
            crestPaint.setStyle(Paint.Style.STROKE);
            crestPaint.setStrokeWidth(d * 1.6f);
            crestPaint.setStrokeCap(Paint.Cap.ROUND);

            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(d * 2.2f);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setActive(boolean active) {
            if (this.active == active) return;
            this.active = active;
            if (active) {
                holding = false;
                releasing = false;
                holdVibrator.stop();
                progress = 1f;
                playDonePulse();
            } else {
                holding = false;
                startRelease();
            }
            updateAccessibility();
            invalidate();
        }

        void setRunning(boolean running) {
            this.running = running;
        }

        void setBody(String text, int color) {
            String next = text == null ? "" : text;
            if (next.equals(bodyText) && color == bodyColor) return;
            bodyText = next;
            bodyColor = color;
            bodyPaint.setColor(bodyColor);
            rebuildBodyLayout();
            updateAccessibility();
            invalidate();
        }

        void playDonePulse() {
            donePulseStartMs = SystemClock.uptimeMillis();
            invalidate();
        }

        void playDimFlash() {
            dimStartMs = SystemClock.uptimeMillis();
            invalidate();
        }

        void onDetached() {
            holdVibrator.stop();
            setWindowSecure(false);
        }

        /** blocks MIUI's long-press OCR popup while the button is held / exploding. */
        private void setWindowSecure(boolean secure) {
            if (windowSecured == secure) return;
            try {
                android.content.Context c = getContext();
                while (c instanceof ContextWrapper) {
                    if (c instanceof Activity) {
                        Window w = ((Activity) c).getWindow();
                        if (w != null) {
                            if (secure) {
                                w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                            } else {
                                w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                            }
                            windowSecured = secure;
                        }
                        return;
                    }
                    c = ((ContextWrapper) c).getBaseContext();
                }
            } catch (Exception ignored) {
            }
        }

        private void updateAccessibility() {
            String label = active ? holdDoneText : holdIdleText;
            setContentDescription(label + ". " + bodyText);
        }

        void getButtonScreenRect(Rect out) {
            int[] loc = new int[2];
            getLocationOnScreen(loc);
            out.set(loc[0] + Math.round(buttonRect.left), loc[1] + Math.round(buttonRect.top),
                    loc[0] + Math.round(buttonRect.right), loc[1] + Math.round(buttonRect.bottom));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            radius = d * 22f;
            cardRect.set(0, 0, w, h);
            clipPath.reset();
            clipPath.addRoundRect(cardRect, radius, radius, Path.Direction.CW);

            float pad = d * 20f;
            float btnH = d * 52f;
            float btnBottom = h - d * 16f;
            buttonRect.set(pad, btnBottom - btnH, w - pad, btnBottom);
            buttonRadius = d * 16f;
            buttonClip.reset();
            buttonClip.addRoundRect(buttonRect, buttonRadius, buttonRadius, Path.Direction.CW);

            contentX = d * 22f;
            eyebrowY = d * 31f;
            titleY = d * 60f;
            bodyTop = d * 76f;
            bodyMaxHeight = Math.max(d * 24f, buttonRect.top - d * 14f - bodyTop);

            borderPath.reset();
            float inset = d * 1.1f;
            insetRect.set(inset, inset, w - inset, h - inset);
            borderPath.addRoundRect(insetRect, radius - inset, radius - inset, Path.Direction.CW);
            borderMeasure.setPath(borderPath, false);
            borderLength = borderMeasure.getLength();

            scrimPaint.setShader(new LinearGradient(0, h * 0.06f, 0, h,
                    new int[]{0x000A0B12, 0x400A0B12, 0x9C0A0B12, 0xD60A0B12},
                    new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));

            buttonGradient = new LinearGradient(buttonRect.left, 0, buttonRect.right, 0,
                    new int[]{brighten(STOPS[0], 1.12f), brighten(STOPS[1], 1.25f), brighten(STOPS[2], 1.22f)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            iconGradient = null;

            rebuildBodyLayout();
        }

        private void rebuildBodyLayout() {
            int w = getWidth();
            if (w <= 0) return;
            float maxWidth = Math.max(d * 40f, w - contentX * 2f);
            StaticLayout.Builder builder = StaticLayout.Builder.obtain(
                    bodyText, 0, bodyText.length(), bodyPaint, (int) maxWidth);
            builder.setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(d * 2.5f, 1.12f)
                    .setMaxLines(4)
                    .setEllipsize(TextUtils.TruncateAt.END);
            bodyLayout = builder.build();
        }

        private static final long HOLD_MS = 1700L;
        private static final long RELEASE_MS = 220L;
        private static final long TAP_MS = 250L;

        private void beginHold(long now) {
            holding = true;
            releasing = false;
            dragMovedOut = false;
            holdStartMs = now;
            progress = 0f;
            setWindowSecure(true);
            holdVibrator.start(() -> progress);
        }

        private void cancelHold(long now) {
            if (!holding) return;
            holding = false;
            holdVibrator.stop();
            setWindowSecure(false);
            startRelease();
            invalidate();
        }

        private void startRelease() {
            if (active) {
                progress = 1f;
                releasing = false;
                return;
            }
            releasing = true;
            releaseFrom = progress;
            releaseStartMs = SystemClock.uptimeMillis();
        }

        private void completeHold() {
            holding = false;
            releasing = false;
            progress = 1f;
            holdVibrator.stop();
            playDonePulse();
            if (host != null) host.onHoldCompleted();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.uptimeMillis();
            if (firstFrameMs == 0) firstFrameMs = now;
            float dt = lastFrameMs == 0 ? 0.016f : Math.min(0.064f, (now - lastFrameMs) / 1000f);
            lastFrameMs = now;
            float t = (now - firstFrameMs) / 1000f;
            float enter = Math.min(1f, (now - firstFrameMs) / 500f);
            float appear = 1f - (1f - enter) * (1f - enter) * (1f - enter);

            if (holding) {
                progress = Math.max(0f, Math.min(1f, (now - holdStartMs) / (float) HOLD_MS));
                if (progress >= 1f) {
                    completeHold();
                }
            } else if (releasing) {
                float rp = Math.min(1f, (now - releaseStartMs) / (float) RELEASE_MS);
                float ease = 1f - (1f - rp) * (1f - rp) * (1f - rp);
                float target = active ? 1f : 0f;
                progress = releaseFrom + (target - releaseFrom) * ease;
                if (rp >= 1f) {
                    releasing = false;
                    progress = target;
                }
            } else {
                float target = active ? 1f : 0f;
                if (Math.abs(progress - target) > 0.001f) {
                    progress += (target - progress) * Math.min(1f, dt * 12f);
                } else {
                    progress = target;
                }
            }

            float pressTarget = (holding || activePressed) ? 1f : 0f;
            pressAmount += (pressTarget - pressAmount) * Math.min(1f, dt * 16f);

            float dim = 0f;
            if (dimStartMs > 0) {
                float p = (now - dimStartMs) / 420f;
                if (p >= 1f) dimStartMs = -1;
                else dim = 1f - p;
            }

            canvas.save();
            canvas.clipPath(clipPath);

            canvas.drawRect(cardRect, scrimPaint);
            if (dim > 0) {
                flashPaint.setShader(null);
                flashPaint.setColor(withAlpha(0xFFFFFFFF, Math.round(16f * dim)));
                canvas.drawRect(cardRect, flashPaint);
            }

            int contentAlpha = Math.max(0, Math.min(255, Math.round(255f * appear)));
            if (contentAlpha < 255) canvas.saveLayerAlpha(0, 0, w, h, contentAlpha);
            canvas.save();
            canvas.translate(0, (1f - appear) * d * 8f);
            drawHeader(canvas);
            drawBody(canvas, w);
            drawHoldButton(canvas, t, now);
            canvas.restore();
            if (contentAlpha < 255) canvas.restore();

            drawBorderLine(canvas, t);
            canvas.restore();

            if (isShown() && getWindowVisibility() == VISIBLE) {
                postInvalidateOnAnimation();
            }
        }

        private void drawHeader(Canvas canvas) {
            eyebrowPaint.setColor(0xFFF2F4FA);
            eyebrowPaint.setAlpha(active ? 255 : 225);
            eyebrowPaint.setShadowLayer(d * 4f, 0, 0, 0x99000000);
            canvas.drawText(eyebrowText, contentX, eyebrowY, eyebrowPaint);
            eyebrowPaint.clearShadowLayer();

            titlePaint.setShadowLayer(d * 9f, 0, 0, active ? 0x808CFF7A : 0xAA000000);
            canvas.drawText(titleText, contentX, titleY, titlePaint);
            titlePaint.clearShadowLayer();
        }

        private void drawBody(Canvas canvas, int w) {
            if (bodyLayout == null) return;
            canvas.save();
            canvas.clipRect(contentX, bodyTop, w - contentX, bodyTop + bodyMaxHeight);
            canvas.translate(contentX, bodyTop);
            bodyLayout.draw(canvas);
            canvas.restore();
        }

        private void drawHoldButton(Canvas canvas, float t, long now) {
            boolean isDone = active;
            String label = isDone ? holdDoneText : holdIdleText;
            float p = Math.max(0f, Math.min(1f, progress));

            canvas.save();
            float scale = 1f - 0.03f * pressAmount;
            canvas.scale(scale, scale, buttonRect.centerX(), buttonRect.centerY());

            // glow behind the button while filling / done
            if (p > 0.001f) {
                float glowStrength = Math.max(p, isDone ? 0.85f : 0f);
                for (int i = 3; i >= 1; i--) {
                    float inflate = d * (2.0f * i) * (0.6f + glowStrength * 0.8f);
                    insetRect.set(buttonRect.left - inflate, buttonRect.top - inflate,
                            buttonRect.right + inflate, buttonRect.bottom + inflate);
                    int glowColor = STOPS[i == 2 ? 1 : (i == 1 ? 2 : 0)];
                    float pulse = 0.85f + 0.15f * (float) Math.sin(t * 2.8f);
                    buttonGlowPaint.setShader(null);
                    buttonGlowPaint.setColor(withAlpha(glowColor, Math.round(22f / i * glowStrength * pulse)));
                    canvas.drawRoundRect(insetRect, buttonRadius + inflate, buttonRadius + inflate, buttonGlowPaint);
                }
            }

            // done pulse ring
            if (donePulseStartMs > 0) {
                float bp = (now - donePulseStartMs) / 620f;
                if (bp >= 1f) {
                    donePulseStartMs = -1;
                } else {
                    float inflate = d * (4f + bp * 22f);
                    insetRect.set(buttonRect.left - inflate, buttonRect.top - inflate,
                            buttonRect.right + inflate, buttonRect.bottom + inflate);
                    buttonStrokePaint.setShader(null);
                    buttonStrokePaint.setColor(withAlpha(STOPS[0], Math.round(160f * (1f - bp) * (1f - bp))));
                    buttonStrokePaint.setStrokeWidth(d * (2.5f * (1f - bp) + 0.8f));
                    canvas.drawRoundRect(insetRect, buttonRadius + inflate, buttonRadius + inflate, buttonStrokePaint);
                    buttonStrokePaint.setStrokeWidth(d * 1.2f);
                }
            }

            canvas.save();
            canvas.clipPath(buttonClip);

            // base surface (dark, like the React Bits hold button default)
            LinearGradient baseGrad = new LinearGradient(0, buttonRect.top, 0, buttonRect.bottom,
                    new int[]{0xFF232737, 0xFF141824}, null, Shader.TileMode.CLAMP);
            buttonBasePaint.setShader(baseGrad);
            canvas.drawRect(buttonRect, buttonBasePaint);
            buttonBasePaint.setShader(null);
            // subtle top highlight
            buttonBasePaint.setColor(0x14FFFFFF);
            insetRect.set(buttonRect.left + d * 2f, buttonRect.top + d * 1.5f,
                    buttonRect.right - d * 2f, buttonRect.top + d * 13f);
            canvas.drawRoundRect(insetRect, buttonRadius * 0.7f, buttonRadius * 0.7f, buttonBasePaint);

            // wavy fill from left to right (HoldButton crest)
            float waveAmp = d * 5.5f;
            float cycles = HOLD_MS / 1100f;
            float edgeX = buttonRect.left + p * (buttonRect.width() + waveAmp) - 0.75f * waveAmp;
            buildFillPath(edgeX, waveAmp, p, cycles);
            if (p > 0.001f) {
                buttonFillPaint.setShader(buttonGradient);
                buttonFillPaint.setAlpha(255);
                canvas.drawPath(fillPath, buttonFillPaint);
                crestPaint.setShader(buttonGradient);
                crestPaint.setColor(0xFFFFFFFF);
                crestPaint.setAlpha(120);
                // draw just the wavy crest edge
                drawCrestEdge(canvas, edgeX, waveAmp, p, cycles);
                crestPaint.setShader(null);
                crestPaint.setAlpha(255);
            }

            // idle label (light) on the base
            drawButtonLabel(canvas, label, isDone, 0xFFF4F6FF);

            // fill label (dark) clipped to the wave fill region
            if (p > 0.001f) {
                canvas.save();
                canvas.clipPath(fillPath);
                drawButtonLabel(canvas, label, isDone, 0xFF08110A);
                canvas.restore();
            }

            // border stroke
            buttonStrokePaint.setShader(null);
            buttonStrokePaint.setColor(p > 0.001f ? 0x66FFFFFF : 0x44FFFFFF);
            insetRect.set(buttonRect.left + d * 0.6f, buttonRect.top + d * 0.6f,
                    buttonRect.right - d * 0.6f, buttonRect.bottom - d * 0.6f);
            canvas.drawRoundRect(insetRect, buttonRadius - d * 0.6f, buttonRadius - d * 0.6f, buttonStrokePaint);

            canvas.restore(); // button clip
            canvas.restore(); // press scale
        }

        private void buildFillPath(float edgeX, float waveAmp, float p, float cycles) {
            fillPath.reset();
            float left = buttonRect.left - d * 2f;
            float top = buttonRect.top - d * 2f;
            float bottom = buttonRect.bottom + d * 2f;
            fillPath.moveTo(left, top);
            int steps = 24;
            for (int i = 0; i <= steps; i++) {
                float fy = top + (bottom - top) * (i / (float) steps);
                float ph = (fy - top) / buttonRect.height() * (float) (Math.PI * 2f) * 1.4f
                        + p * cycles * (float) (Math.PI * 2f);
                float x = edgeX + (float) Math.sin(ph) * waveAmp * 0.65f;
                fillPath.lineTo(x, fy);
            }
            fillPath.lineTo(left, bottom);
            fillPath.close();
        }

        private void drawCrestEdge(Canvas canvas, float edgeX, float waveAmp, float p, float cycles) {
            Path edge = new Path();
            float top = buttonRect.top;
            float bottom = buttonRect.bottom;
            int steps = 24;
            for (int i = 0; i <= steps; i++) {
                float fy = top + (bottom - top) * (i / (float) steps);
                float ph = (fy - top) / buttonRect.height() * (float) (Math.PI * 2f) * 1.4f
                        + p * cycles * (float) (Math.PI * 2f);
                float x = edgeX + (float) Math.sin(ph) * waveAmp * 0.65f;
                if (i == 0) edge.moveTo(x, fy);
                else edge.lineTo(x, fy);
            }
            canvas.drawPath(edge, crestPaint);
        }

        private void drawButtonLabel(Canvas canvas, String label, boolean done, int color) {
            float textSize = sp * 14f;
            labelPaint.setTextSize(textSize);
            float textW = labelPaint.measureText(label);
            float iconSize = d * 17f;
            float gap = d * 9f;
            float totalW = iconSize + gap + textW;
            float startX = buttonRect.centerX() - totalW / 2f;
            float centerY = buttonRect.centerY();

            // icon
            iconPaint.setColor(color);
            iconPaint.setStrokeWidth(d * 2.1f);
            float ix = startX + iconSize / 2f;
            if (done) {
                // check mark
                iconPath.reset();
                iconPath.moveTo(ix - iconSize * 0.40f, centerY + iconSize * 0.02f);
                iconPath.lineTo(ix - iconSize * 0.10f, centerY + iconSize * 0.32f);
                iconPath.lineTo(ix + iconSize * 0.42f, centerY - iconSize * 0.30f);
                canvas.drawPath(iconPath, iconPaint);
            } else {
                // lightning bolt
                iconPath.reset();
                iconPath.moveTo(ix + iconSize * 0.12f, centerY - iconSize * 0.48f);
                iconPath.lineTo(ix - iconSize * 0.32f, centerY + iconSize * 0.06f);
                iconPath.lineTo(ix - iconSize * 0.02f, centerY + iconSize * 0.06f);
                iconPath.lineTo(ix - iconSize * 0.16f, centerY + iconSize * 0.50f);
                iconPath.lineTo(ix + iconSize * 0.32f, centerY - iconSize * 0.10f);
                iconPath.lineTo(ix + iconSize * 0.02f, centerY - iconSize * 0.10f);
                iconPath.close();
                iconPaint.setStyle(Paint.Style.STROKE);
                canvas.drawPath(iconPath, iconPaint);
            }

            // label
            labelPaint.setColor(color);
            float baseline = centerY - (labelPaint.ascent() + labelPaint.descent()) / 2f;
            canvas.drawText(label, startX + iconSize + gap, baseline, labelPaint);
        }

        private void drawBorderLine(Canvas canvas, float t) {
            borderBasePaint.setColor(active ? 0x40FFFFFF : 0x26FFFFFF);
            canvas.drawPath(borderPath, borderBasePaint);
            if (borderLength <= 0f) return;

            float lapsPerSecond = active ? 0.16f : 0.10f;
            float headS = frac(t * lapsPerSecond) * borderLength;
            float tailLen = borderLength * (active ? 0.26f : 0.20f);
            int samples = 28;
            float prevX = 0f;
            float prevY = 0f;
            boolean have = false;
            float[] pt = new float[2];
            for (int i = 0; i <= samples; i++) {
                float f = i / (float) samples;
                float s = headS - f * tailLen;
                s %= borderLength;
                if (s < 0f) s += borderLength;
                borderMeasure.getPosTan(s, pt, null);
                if (have) {
                    float fade = 1f - f;
                    int c = colorCycle(frac(s / borderLength));
                    borderGlowPaint.setColor(withAlpha(c, Math.round(fade * fade * (active ? 130f : 80f))));
                    canvas.drawLine(prevX, prevY, pt[0], pt[1], borderGlowPaint);
                    int lineColor = brighten(c, 1.28f);
                    borderLinePaint.setColor(withAlpha(lineColor,
                            Math.round((0.12f + 0.88f * fade) * (active ? 255f : 200f))));
                    borderLinePaint.setStrokeWidth(d * (1.0f + 1.7f * fade));
                    canvas.drawLine(prevX, prevY, pt[0], pt[1], borderLinePaint);
                }
                prevX = pt[0];
                prevY = pt[1];
                have = true;
            }
            borderMeasure.getPosTan(headS, pt, null);
            int hc = brighten(colorCycle(frac(headS / borderLength)), 1.4f);
            headGlowPaint.setColor(withAlpha(hc, active ? 220 : 160));
            canvas.drawCircle(pt[0], pt[1], d * 2.8f, headGlowPaint);
            headGlowPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(pt[0], pt[1], d * 1.4f, headGlowPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            long now = SystemClock.uptimeMillis();
            float hitPad = d * 10f;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (event.getX() >= buttonRect.left - hitPad && event.getX() <= buttonRect.right + hitPad
                            && event.getY() >= buttonRect.top - hitPad && event.getY() <= buttonRect.bottom + hitPad) {
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        if (active) {
                            activePressed = true;
                            activePressStartMs = now;
                        } else {
                            beginHold(now);
                        }
                        invalidate();
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (holding || activePressed) {
                        boolean outside = event.getX() < buttonRect.left - hitPad
                                || event.getX() > buttonRect.right + hitPad
                                || event.getY() < buttonRect.top - hitPad
                                || event.getY() > buttonRect.bottom + hitPad;
                        if (outside) {
                            if (holding) {
                                dragMovedOut = true;
                                cancelHold(now);
                            }
                            if (activePressed) {
                                activePressed = false;
                                invalidate();
                            }
                        }
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (activePressed) {
                        activePressed = false;
                        boolean inside = event.getX() >= buttonRect.left - hitPad
                                && event.getX() <= buttonRect.right + hitPad
                                && event.getY() >= buttonRect.top - hitPad
                                && event.getY() <= buttonRect.bottom + hitPad;
                        invalidate();
                        if (inside && host != null) {
                            VibrationRamp.pulse(getContext(), 28, 190);
                            host.onActiveTapped();
                        }
                        return true;
                    }
                    if (holding) {
                        boolean wasQuick = (now - holdStartMs) < TAP_MS;
                        boolean inside = event.getX() >= buttonRect.left - hitPad
                                && event.getX() <= buttonRect.right + hitPad
                                && event.getY() >= buttonRect.top - hitPad
                                && event.getY() <= buttonRect.bottom + hitPad;
                        if (wasQuick && inside && !dragMovedOut) {
                            // a short tap does not activate the hold button; just show a tiny pulse
                            VibrationRamp.pulse(getContext(), 18, 110);
                            cancelHold(now);
                        } else {
                            cancelHold(now);
                        }
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (activePressed) {
                        activePressed = false;
                        invalidate();
                        return true;
                    }
                    if (holding) {
                        cancelHold(now);
                        return true;
                    }
                    break;
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            super.performClick();
            if (host == null) return true;
            if (active) {
                host.onActiveTapped();
            } else {
                // accessibility click: fill and complete directly
                progress = 1f;
                playDonePulse();
                host.onHoldCompleted();
            }
            return true;
        }

        private float frac(float value) {
            return value - (float) Math.floor(value);
        }

        private int colorCycle(float f) {
            float x = f * 3f;
            int i = Math.min(2, (int) Math.floor(x));
            float t = x - i;
            int a = STOPS[i];
            int b = STOPS[(i + 1) % 3];
            int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
            int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
            return Color.rgb(
                    Math.round(ar + (br - ar) * t),
                    Math.round(ag + (bg - ag) * t),
                    Math.round(ab + (bb - ab) * t));
        }

        private static int withAlpha(int color, int alpha) {
            int a = Math.max(0, Math.min(255, alpha));
            return (color & 0x00FFFFFF) | (a << 24);
        }

        private static int brighten(int color, float factor) {
            int r = Math.min(255, Math.round(Color.red(color) * factor));
            int g = Math.min(255, Math.round(Color.green(color) * factor));
            int b = Math.min(255, Math.round(Color.blue(color) * factor));
            return Color.rgb(r, g, b);
        }
    }
}
