/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

import eu.kodanetwork.mchost.R;

/** The launcher face stays fixed. Its four rows of pins slide out from underneath it. */
final class BootView extends View {
    private static final int TOTAL = BootState.Check.values().length;
    private static final float ART_SIZE = 1024f;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path opening = new Path();
    private final Bitmap face, pins;
    private final int backgroundColor;
    private final boolean motion;
    private final ValueAnimator pulse = ValueAnimator.ofFloat(0f, 1f);
    private ValueAnimator exit;
    private float scale, extension, radius;
    private boolean shouldAnimate;

    BootView(Context context, boolean animate) {
        super(context);
        motion = animate && ValueAnimator.areAnimatorsEnabled();
        face = BitmapFactory.decodeResource(getResources(), R.drawable.koda_startup);
        pins = BitmapFactory.decodeResource(getResources(), R.drawable.koda_startup_pins);
        backgroundColor = context.getColor(R.color.koda_startup_background);
        setTag(R.id.tag_themed, "BLOCKED");
        setClickable(true);
        setFocusable(true);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setProgress(R.string.startup_internet, 0);
        pulse.setDuration(650);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.setInterpolator(new AccelerateDecelerateInterpolator());
        pulse.addUpdateListener(a -> {
            extension = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    void setProgress(int text, int done) {
        setProgress(text, done, TOTAL);
    }

    void setProgress(int text, int done, int total) {
        // Keep startup progress available to screen readers without a visible label or counter.
        setContentDescription(getResources().getString(text) + ", " +
                getResources().getString(R.string.startup_count, done, total));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        float size = Math.min(192f * getResources().getDisplayMetrics().density, Math.min(w, h));
        scale = size / ART_SIZE;
    }

    @Override protected void onDraw(Canvas canvas) {
        int save = canvas.save();
        float cx = getWidth() * .5f, cy = getHeight() * .5f;
        if (radius > 0) {
            opening.rewind();
            opening.addCircle(cx, cy, radius, Path.Direction.CW);
            canvas.clipOutPath(opening);
        }
        canvas.drawColor(backgroundColor);
        canvas.translate(cx, cy);
        canvas.scale(scale, scale);
        canvas.translate(-512f, -512f);
        if (extension > 0f) {
            // In branding/kodahosting.svg the row starts at (287, 62). At y=140
            // it is fully behind the silver face on every edge.
            float y = 140f - 78f * extension;
            for (int side = 0; side < 4; side++) {
                canvas.drawBitmap(pins, 287f, y, paint);
                canvas.rotate(90f, 512f, 512f);
            }
        }
        canvas.drawBitmap(face, 0f, 0f, paint);
        canvas.restoreToCount(save);
    }

    void running(boolean visible) {
        shouldAnimate = visible;
        if (visible && motion && exit == null && !pulse.isStarted() && isAttachedToWindow()) pulse.start();
        if (!visible) pulse.cancel();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running(shouldAnimate);
    }

    void reveal(Runnable finished) {
        running(false);
        if (!motion) {
            finished.run();
            return;
        }
        if (getWidth() == 0 || getHeight() == 0) {
            addOnLayoutChangeListener(new OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                                                     int oldL, int oldT, int oldR, int oldB) {
                    removeOnLayoutChangeListener(this);
                    reveal(finished);
                }
            });
            return;
        }
        exit = ValueAnimator.ofFloat(0, (float) Math.hypot(getWidth(), getHeight()) / 2f + 1);
        exit.setDuration(420);
        exit.setInterpolator(new AccelerateDecelerateInterpolator());
        exit.addUpdateListener(a -> {
            radius = (float) a.getAnimatedValue();
            invalidate();
        });
        exit.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { finished.run(); }
        });
        exit.start();
    }

    @Override protected void onDetachedFromWindow() {
        pulse.cancel();
        if (exit != null) {
            exit.removeAllListeners();
            exit.cancel();
        }
        super.onDetachedFromWindow();
    }
}
