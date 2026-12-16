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
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.core.content.res.ResourcesCompat;

import java.util.ArrayList;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.VibrationRamp;

/**
 * Full-screen explosion when the React Bits hold button in the Ultra card fills up.
 *
 * A circular portal (white/black Light Tunnel, centred on the hold button) plops open
 * out of the button and grows until it owns the screen. The text runs the React Bits
 * Shuffle animation, then a small diagonal slash-shaped rainbow sheen sweeps from left
 * to right over the letters (no scaling, part by part) and the text stays normal.
 * Haptics run with extremely fast heavy pulses during the whole sequence.
 */
public final class UltraExplosionOverlay {

    public interface Callback {
        void onFinished();
    }

    private UltraExplosionOverlay() {
    }

    public static void show(Activity activity, Rect buttonScreenRect, String text, Callback callback) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            if (callback != null) callback.onFinished();
            return;
        }
        final Dialog dialog = eu.kodanetwork.mchost.ui.ActionMotion.track(new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen));
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ExplosionView view = new ExplosionView(activity, buttonScreenRect, text, () -> {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
            }
            try {
                if (activity.getWindow() != null) {
                    activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                }
            } catch (Exception ignored) {
            }
            if (callback != null) callback.onFinished();
        });
        dialog.setContentView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_SECURE);
            window.setDimAmount(0f);
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(lp);
            }
        }
        dialog.show();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    /** solid black disc behind the tunnel, clipped to the growing portal circle. */
    private static final class BackdropView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float cx, cy, r = -1f;

        BackdropView(Context context) {
            super(context);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF000000);
        }

        void setCircle(float cx, float cy, float r) {
            if (this.cx == cx && this.cy == cy && this.r == r) return;
            this.cx = cx;
            this.cy = cy;
            this.r = r;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (r > 0f) canvas.drawCircle(cx, cy, r + 1f, paint);
        }
    }

    private static final class ExplosionView extends FrameLayout implements Choreographer.FrameCallback {
        private final BackdropView backdrop;
        private final LightTunnelView tunnel;
        private final ExplosionForeground foreground;
        private final Rect buttonRect;
        private final VibrationRamp.Explosion vibrator;
        private final Runnable onFinished;
        private final float density;

        private long startMs;
        private boolean started;
        private boolean finished;
        private boolean surgeWaveDone;
        private float originX;
        private float originY;
        private float maxRadius;
        private int lastW, lastH;

        ExplosionView(Context context, Rect buttonRect, String text, Runnable onFinished) {
            super(context);
            this.buttonRect = new Rect(buttonRect);
            this.onFinished = onFinished;
            density = context.getResources().getDisplayMetrics().density;
            setBackgroundColor(Color.TRANSPARENT);
            vibrator = new VibrationRamp.Explosion(context);

            backdrop = new BackdropView(context);
            addView(backdrop, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            tunnel = new LightTunnelView(context);
            tunnel.setEnergy(1f);
            addView(tunnel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            foreground = new ExplosionForeground(context, text);
            addView(foreground, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            lastW = w;
            lastH = h;
            int[] loc = new int[2];
            getLocationOnScreen(loc);
            float ox = buttonRect.exactCenterX() - loc[0];
            float oy = buttonRect.exactCenterY() - loc[1];
            if (ox < 0 || ox > w) ox = w * 0.5f;
            if (oy < 0 || oy > h) oy = h * 0.5f;
            originX = ox;
            originY = oy;
            maxRadius = (float) Math.hypot(Math.max(ox, w - ox), Math.max(oy, h - oy)) + density * 34f;

            // tunnel vanishing point sits right on the hold button
            tunnel.setCenterOffset(originX - w * 0.5f, h * 0.5f - originY);
            tunnel.setRevealMask(originX, h - originY, 0.5f);
            foreground.setOrigin(originX, originY);
            backdrop.setCircle(originX, originY, 0f);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (started) return;
            started = true;
            startMs = SystemClock.uptimeMillis();
            vibrator.start(foreground.getFadeStartMs() - 140L);
            tunnel.triggerSurge();
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            Choreographer.getInstance().removeFrameCallback(this);
            vibrator.stop();
            finished = true;
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            if (finished) return;
            long now = SystemClock.uptimeMillis();
            long elapsed = now - startMs;

            // the whole background plops out of the hold button as a growing circular portal
            float rp = Math.max(0f, Math.min(1f, elapsed / (float) ExplosionForeground.REVEAL_MS));
            float re = (float) (1.0 - Math.cos(rp * Math.PI * 0.5));
            float radius = Math.max(0f, maxRadius * re);
            backdrop.setCircle(originX, originY, radius);
            tunnel.setRevealMask(originX, lastH - originY, Math.max(0.5f, radius));
            foreground.setReveal(radius, rp);

            if (!surgeWaveDone && elapsed >= foreground.getWaveStartMs()) {
                surgeWaveDone = true;
                tunnel.triggerSurge();
            }

            long fadeStart = foreground.getFadeStartMs();
            if (elapsed >= fadeStart) {
                float fp = Math.max(0f, Math.min(1f,
                        (elapsed - fadeStart) / (float) ExplosionForeground.FADE_MS));
                float eased = fp * fp * (3f - 2f * fp);
                setAlpha(1f - eased);
            } else {
                setAlpha(1f);
            }

            foreground.setElapsed(elapsed);
            foreground.invalidate();
            if (elapsed >= foreground.getTotalMs()) {
                finish();
                return;
            }
            Choreographer.getInstance().postFrameCallback(this);
        }

        private static float easeOutBack(float t, float c1) {
            float c3 = c1 + 1f;
            float u = t - 1f;
            return 1f + c3 * u * u * u + c1 * u * u;
        }

        private void finish() {
            if (finished) return;
            finished = true;
            Choreographer.getInstance().removeFrameCallback(this);
            vibrator.stop();
            setAlpha(0f);
            if (onFinished != null) onFinished.run();
        }
    }

    private static final class ExplosionForeground extends View {

        static final long REVEAL_MS = 900L;
        static final long SHUFFLE_START_MS = 220L;
        static final long SHUFFLE_GLYPH_MS = 255L;
        static final long SHUFFLE_STAGGER_MS = 17L;
        static final long SLASH_DURATION_MS = 760L;
        static final long FADE_MS = 360L;
        private static final int REEL_RANDOM_COUNT = 3;
        private static final float SLASH_SLOPE = 0.45f;
        private static final String SHUFFLE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789#%&";

        private final float d;
        private final float sp;
        private final String text;
        private final String subText;

        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint vignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rainbowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint reelOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint reelFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textMeasurePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint portalRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path circleClip = new Path();
        private final Path slashPath = new Path();
        private final RectF textRect = new RectF();

        private final ArrayList<Glyph> glyphs = new ArrayList<>();
        private float textLeft;
        private float baseline;
        private float textWidth;
        private float textHeight;
        private float textCenterY;
        private float slashBandHalf;
        private float slashUStart;
        private float slashUEnd;
        private Shader rainbowShader;

        private float originX;
        private float originY;
        private float maxRadius;
        private boolean hasOrigin;
        private float revealRadius;
        private float revealProgress;

        private long shuffleEndMs;
        private long waveStartMs;
        private long waveEndMs;
        private long fadeStartMs;
        private long totalMs;

        private long elapsedMs;

        private static final class Glyph {
            Path path;
            RectF bounds = new RectF();
            String text;
            float slotLeft;
            float slotWidth;
            boolean space;
            String[] reel;
        }

        ExplosionForeground(Context context, String text) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            sp = context.getResources().getDisplayMetrics().scaledDensity;
            this.text = text == null || text.isEmpty() ? "Full throttle" : text;
            String sub = "Ultra Performance Mode";
            try {
                sub = context.getString(R.string.ultra_performance);
            } catch (Exception ignored) {
            }
            this.subText = sub;

            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);
            portalRingPaint.setStyle(Paint.Style.STROKE);
            portalRingPaint.setColor(0xFFFFFFFF);

            flashPaint.setStyle(Paint.Style.FILL);

            haloPaint.setStyle(Paint.Style.STROKE);
            haloPaint.setStrokeJoin(Paint.Join.ROUND);
            haloPaint.setStrokeCap(Paint.Cap.ROUND);

            outlinePaint.setStyle(Paint.Style.STROKE);
            outlinePaint.setStrokeJoin(Paint.Join.ROUND);
            outlinePaint.setStrokeCap(Paint.Cap.ROUND);
            outlinePaint.setColor(0xFF000000);

            fillPaint.setStyle(Paint.Style.FILL);
            rainbowPaint.setStyle(Paint.Style.FILL);

            reelOutlinePaint.setStyle(Paint.Style.STROKE);
            reelOutlinePaint.setStrokeJoin(Paint.Join.ROUND);
            reelOutlinePaint.setStrokeCap(Paint.Cap.ROUND);
            reelOutlinePaint.setColor(0xFF000000);
            reelOutlinePaint.setTextAlign(Paint.Align.CENTER);

            reelFillPaint.setStyle(Paint.Style.FILL);
            reelFillPaint.setColor(0xFFFFFFFF);
            reelFillPaint.setTextAlign(Paint.Align.CENTER);

            subPaint.setStyle(Paint.Style.FILL);
            subPaint.setTextAlign(Paint.Align.CENTER);
            subOutlinePaint.setStyle(Paint.Style.STROKE);
            subOutlinePaint.setStrokeJoin(Paint.Join.ROUND);
            subOutlinePaint.setColor(0xFF000000);
            subOutlinePaint.setTextAlign(Paint.Align.CENTER);
            Typeface medium = ResourcesCompat.getFont(context, R.font.space_grotesk_medium);
            if (medium == null) medium = Typeface.DEFAULT_BOLD;
            subPaint.setTypeface(medium);
            subOutlinePaint.setTypeface(medium);
            subPaint.setTextSize(sp * 12.5f);
            subOutlinePaint.setTextSize(sp * 12.5f);
            subPaint.setLetterSpacing(0.18f);
            subOutlinePaint.setLetterSpacing(0.18f);
            subPaint.setColor(0xFFFFFFFF);
            subOutlinePaint.setStrokeWidth(d * 3.0f);
        }

        void setOrigin(float x, float y) {
            originX = x;
            originY = y;
            hasOrigin = true;
            updateMaxRadius();
            invalidate();
        }

        void setReveal(float radius, float progress) {
            revealRadius = radius;
            revealProgress = progress;
        }

        void setElapsed(long ms) {
            elapsedMs = ms;
        }

        long getWaveStartMs() {
            return waveStartMs;
        }

        long getFadeStartMs() {
            return fadeStartMs;
        }

        long getTotalMs() {
            return totalMs;
        }

        private void updateMaxRadius() {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float maxX = Math.max(originX, w - originX);
            float maxY = Math.max(originY, h - originY);
            maxRadius = (float) Math.hypot(maxX, maxY) + d * 34f;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            if (!hasOrigin) {
                originX = w * 0.5f;
                originY = h * 0.5f;
                hasOrigin = true;
            }
            updateMaxRadius();

            // black scrim inside the portal keeps the white type readable
            vignettePaint.setShader(new RadialGradient(w * 0.5f, h * 0.455f, Math.max(w, h) * 0.78f,
                    new int[]{0x9E000000, 0x73000000, 0xCC000000},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));

            buildTextLayout(w, h);
            invalidate();
        }

        private void buildTextLayout(int w, int h) {
            glyphs.clear();

            Typeface bold = ResourcesCompat.getFont(getContext(), R.font.space_grotesk_bold);
            if (bold == null) bold = Typeface.DEFAULT_BOLD;
            textMeasurePaint.setTypeface(bold);
            textMeasurePaint.setTextSize(sp * 44f);
            textMeasurePaint.setLetterSpacing(0f);

            int[] codePoints = text.codePoints().toArray();
            float maxWidth = w * 0.84f;
            float tracking = -0.012f;
            float size = Math.min(h * 0.17f, w * 0.19f);
            size = Math.max(sp * 24f, size);
            float total = 0f;
            for (int guard = 0; guard < 60; guard++) {
                textMeasurePaint.setTextSize(size);
                total = 0f;
                for (int i = 0; i < codePoints.length; i++) {
                    String s = new String(Character.toChars(codePoints[i]));
                    total += textMeasurePaint.measureText(s);
                    if (i < codePoints.length - 1) total += tracking * size;
                }
                if (total <= maxWidth || size <= sp * 22f) break;
                size -= Math.max(1f, sp * 1.5f);
            }
            textMeasurePaint.setTextSize(size);
            textMeasurePaint.setLetterSpacing(0f);

            Paint.FontMetrics fm = textMeasurePaint.getFontMetrics();
            textHeight = fm.descent - fm.ascent;
            textCenterY = h * 0.455f;
            baseline = textCenterY - (fm.ascent + fm.descent) / 2f;
            textLeft = (w - total) / 2f;
            textWidth = total;

            float x = textLeft;
            for (int i = 0; i < codePoints.length; i++) {
                String s = new String(Character.toChars(codePoints[i]));
                float cw = textMeasurePaint.measureText(s);
                float advance = cw + (i < codePoints.length - 1 ? tracking * size : 0f);
                Glyph g = new Glyph();
                g.text = s;
                g.slotLeft = x;
                g.slotWidth = Math.max(sp * 4f, advance);
                g.space = s.trim().isEmpty() || s.equals("\u00A0");
                if (!g.space) {
                    Path p = new Path();
                    textMeasurePaint.getTextPath(s, 0, s.length(), x, baseline, p);
                    g.path = p;
                    p.computeBounds(g.bounds, true);
                    if (g.bounds.isEmpty()) {
                        g.bounds.set(x, baseline + fm.ascent, x + cw, baseline + fm.descent);
                    }
                    g.reel = new String[REEL_RANDOM_COUNT];
                    for (int k = 0; k < REEL_RANDOM_COUNT; k++) {
                        int mix = (i * 131 + k * 71 + 23) ^ (i * 17 + k * 29);
                        int idx = Math.floorMod(mix, SHUFFLE_CHARS.length());
                        g.reel[k] = String.valueOf(SHUFFLE_CHARS.charAt(idx));
                    }
                } else {
                    g.path = new Path();
                }
                glyphs.add(g);
                x += advance;
            }

            textRect.set(textLeft - d * 10f, baseline + fm.ascent - d * 14f,
                    textLeft + textWidth + d * 10f, baseline + fm.descent + d * 14f);

            rainbowShader = new LinearGradient(textLeft, 0, textLeft + textWidth, 0,
                    new int[]{0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759,
                            0xFF00C7BE, 0xFF0A84FF, 0xFFAF52DE},
                    new float[]{0f, 0.16f, 0.32f, 0.48f, 0.64f, 0.80f, 1f},
                    Shader.TileMode.CLAMP);

            int n = Math.max(1, glyphs.size());
            shuffleEndMs = SHUFFLE_START_MS + SHUFFLE_GLYPH_MS + Math.max(0, n - 1) * SHUFFLE_STAGGER_MS;
            waveStartMs = shuffleEndMs + 50L;
            waveEndMs = waveStartMs + SLASH_DURATION_MS;
            fadeStartMs = Math.max(2250L, waveEndMs + 700L);
            totalMs = fadeStartMs + FADE_MS;

            slashBandHalf = Math.max(d * 18f, textWidth * 0.05f);
            float yTop = textRect.top - d * 18f;
            float yBottom = textRect.bottom + d * 18f;
            slashUStart = textLeft + (yTop - textCenterY) * SLASH_SLOPE - slashBandHalf;
            slashUEnd = textLeft + textWidth + (yBottom - textCenterY) * SLASH_SLOPE + slashBandHalf;

            outlinePaint.setStrokeWidth(d * 5.0f);
            haloPaint.setColor(0xFFFFFFFF);
            reelOutlinePaint.setTextSize(size);
            reelOutlinePaint.setStrokeWidth(d * 4.5f);
            reelFillPaint.setTextSize(size);
            fillPaint.setShader(new LinearGradient(0, textRect.top, 0, textRect.bottom,
                    new int[]{0xFFFFFFFF, 0xFFFFFFFF, 0xFFF2F2F2},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            long t = elapsedMs;

            boolean clipped = revealRadius < maxRadius;
            if (clipped) {
                canvas.save();
                circleClip.reset();
                circleClip.addCircle(originX, originY, Math.max(0.5f, revealRadius), Path.Direction.CW);
                canvas.clipPath(circleClip);
            }

            // dark vignette over the white tunnel so the white type stays crisp
            canvas.drawRect(0, 0, w, h, vignettePaint);

            if (t < ExplosionForeground.REVEAL_MS + 220L) {
                float flash = 1f - clamp01(t / 240f);
                if (flash > 0f) {
                    float a = flash * flash * 0.6f;
                    flashPaint.setShader(new RadialGradient(originX, originY,
                            Math.max(d * 40f, maxRadius * 0.8f),
                            new int[]{withAlpha(0xFFFFFFFF, Math.round(255 * a)),
                                    withAlpha(0xFFBFBFBF, Math.round(150 * a)),
                                    withAlpha(0xFF000000, 0)},
                            new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
                    canvas.drawRect(0, 0, w, h, flashPaint);
                    flashPaint.setShader(null);
                }
                for (int i = 0; i < 3; i++) {
                    float rp = clamp01((t - i * 80f) / 760f);
                    if (rp <= 0f || rp >= 1f) continue;
                    float ringR = d * 14f + rp * maxRadius * 1.02f;
                    int alpha = Math.round((float) Math.pow(1f - rp, 2.0) * 190f);
                    int grey = i == 0 ? 0xFFFFFFFF : (i == 1 ? 0xFFC8C8C8 : 0xFF8F8F8F);
                    ringPaint.setShader(null);
                    ringPaint.setColor(withAlpha(grey, alpha));
                    ringPaint.setStrokeWidth(d * (5f * (1f - rp) + 1f));
                    canvas.drawCircle(originX, originY, ringR, ringPaint);
                }
            }

            drawText(canvas, t);
            drawSubline(canvas, w, t);

            if (clipped) canvas.restore();

            // bright edge around the portal while it plops out of the button
            if (revealProgress < 0.999f && revealRadius > 0.5f) {
                float a = (1f - revealProgress);
                portalRingPaint.setStrokeWidth(d * (3.5f * a + 1.2f));
                portalRingPaint.setColor(withAlpha(0xFFFFFFFF, Math.round(220f * a * a)));
                canvas.drawCircle(originX, originY, revealRadius, portalRingPaint);
                portalRingPaint.setStrokeWidth(d * (9f * a + 2f));
                portalRingPaint.setColor(withAlpha(0xFFFFFFFF, Math.round(45f * a * a)));
                canvas.drawCircle(originX, originY, revealRadius, portalRingPaint);
            }
        }

        private void drawText(Canvas canvas, long t) {
            if (t < SHUFFLE_START_MS) return;
            int n = glyphs.size();
            for (int i = 0; i < n; i++) {
                Glyph g = glyphs.get(i);
                if (g.space) continue;
                long charStart = SHUFFLE_START_MS + i * SHUFFLE_STAGGER_MS;
                if (t < charStart) continue;
                if (t < charStart + SHUFFLE_GLYPH_MS) {
                    drawShuffleReel(canvas, g, t, charStart);
                } else {
                    drawFinalGlyph(canvas, g);
                }
            }
            if (t >= waveStartMs && t <= waveEndMs) {
                drawRainbowSlash(canvas, t);
            }
        }

        private void drawShuffleReel(Canvas canvas, Glyph g, long t, long charStart) {
            float local = clamp01((t - charStart) / (float) SHUFFLE_GLYPH_MS);
            float eased = 1f - (float) Math.pow(1f - local, 3.0);
            float slotW = g.slotWidth;
            int items = REEL_RANDOM_COUNT + 2;
            float span = (items - 1) * slotW;
            float tx = -span * (1f - eased);
            float padding = d * 2f;
            canvas.save();
            canvas.clipRect(g.slotLeft - padding, textRect.top,
                    g.slotLeft + slotW + padding, textRect.bottom);
            for (int j = 0; j < items; j++) {
                boolean finalGlyph = (j == 0 || j == items - 1);
                String ch = finalGlyph ? g.text : g.reel[Math.min(REEL_RANDOM_COUNT - 1, Math.max(0, j - 1))];
                float cx = g.slotLeft + slotW / 2f + tx + j * slotW;
                canvas.drawText(ch, cx, baseline, reelOutlinePaint);
                reelFillPaint.setColor(finalGlyph ? 0xFFFFFFFF : 0xFFBDBDBD);
                canvas.drawText(ch, cx, baseline, reelFillPaint);
            }
            canvas.restore();
        }

        private void drawFinalGlyph(Canvas canvas, Glyph g) {
            canvas.drawPath(g.path, outlinePaint);
            fillPaint.setShader(null);
            fillPaint.setColor(0xFFFFFFFF);
            fillPaint.setAlpha(255);
            canvas.drawPath(g.path, fillPaint);
        }

        /** small diagonal "/" rainbow sheen sweeping across the letters, no scaling. */
        private void drawRainbowSlash(Canvas canvas, long t) {
            float p = clamp01((t - waveStartMs) / (float) SLASH_DURATION_MS);
            float sweepU = slashUStart + (slashUEnd - slashUStart) * p;
            float yTop = textRect.top - d * 18f;
            float yBottom = textRect.bottom + d * 18f;
            float uL = sweepU - slashBandHalf;
            float uR = sweepU + slashBandHalf;
            float xLTop = uL - (yTop - textCenterY) * SLASH_SLOPE;
            float xRTop = uR - (yTop - textCenterY) * SLASH_SLOPE;
            float xLBottom = uL - (yBottom - textCenterY) * SLASH_SLOPE;
            float xRBottom = uR - (yBottom - textCenterY) * SLASH_SLOPE;

            slashPath.reset();
            slashPath.moveTo(xLTop, yTop);
            slashPath.lineTo(xRTop, yTop);
            slashPath.lineTo(xRBottom, yBottom);
            slashPath.lineTo(xLBottom, yBottom);
            slashPath.close();

            canvas.save();
            canvas.clipPath(slashPath);

            // rainbow glow halo behind the lit letters
            haloPaint.setShader(rainbowShader);
            haloPaint.setColor(0xFFFFFFFF);
            for (Glyph g : glyphs) {
                if (g.space) continue;
                haloPaint.setStrokeWidth(d * 24f);
                haloPaint.setAlpha(55);
                canvas.drawPath(g.path, haloPaint);
                haloPaint.setStrokeWidth(d * 13f);
                haloPaint.setAlpha(95);
                canvas.drawPath(g.path, haloPaint);
                haloPaint.setStrokeWidth(d * 6.5f);
                haloPaint.setAlpha(140);
                canvas.drawPath(g.path, haloPaint);
            }
            haloPaint.setShader(null);

            // rainbow fill, clipped to the slash so only a small diagonal part lights up
            rainbowPaint.setShader(rainbowShader);
            rainbowPaint.setAlpha(255);
            for (Glyph g : glyphs) {
                if (g.space) continue;
                canvas.drawPath(g.path, rainbowPaint);
            }
            rainbowPaint.setShader(null);
            canvas.restore();
        }

        private void drawSubline(Canvas canvas, int w, long t) {
            long appearStart = waveEndMs - 120L;
            float a = clamp01((t - appearStart) / 420f);
            if (a <= 0f) return;
            int alpha = Math.round(200f * a);
            float y = textCenterY + textHeight * 0.62f + d * 30f;
            subOutlinePaint.setAlpha(Math.round(alpha * 0.85f));
            canvas.drawText(subText, w * 0.5f, y, subOutlinePaint);
            subPaint.setAlpha(alpha);
            canvas.drawText(subText, w * 0.5f, y, subPaint);
        }

        private static float clamp01(float v) {
            return v < 0f ? 0f : (v > 1f ? 1f : v);
        }

        private static int withAlpha(int color, int alpha) {
            int a = Math.max(0, Math.min(255, alpha));
            return (color & 0x00FFFFFF) | (a << 24);
        }
    }
}
