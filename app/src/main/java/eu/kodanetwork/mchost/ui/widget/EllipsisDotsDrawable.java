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
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

/**
 * The three-dot "more" glyph as a tintable drawable so the dots can ripple
 * one after another when the button is tapped. The vector stays the same
 * silhouette as ic_website_more, just alive while touched.
 */
public class EllipsisDotsDrawable extends Drawable implements Animatable {

    private static final long DURATION_MS = 420L;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator animator;
    private float progress = 0f;
    private boolean running = false;

    public EllipsisDotsDrawable() {
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.FILL);
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(DURATION_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidateSelf();
        });
    }

    /** one soft wave across the three dots, then back to rest. */
    public void play() {
        animator.cancel();
        progress = 0f;
        running = true;
        animator.start();
    }

    public void reset() {
        animator.cancel();
        running = false;
        progress = 0f;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        if (isRunning() && !animator.isRunning() && progress > 0f) {
            running = false;
            progress = 0f;
        }
        android.graphics.Rect b = getBounds();
        float size = Math.min(b.width(), b.height());
        if (size <= 0f) return;
        float scale = size / 24f;
        float ox = b.left + (b.width() - size) / 2f;
        float oy = b.top + (b.height() - size) / 2f;
        float baseY = oy + 12f * scale;
        float[] centers = {6f, 12f, 18f};
        for (int i = 0; i < centers.length; i++) {
            float bounce = 0f;
            float grow = 0f;
            if (running || progress > 0f) {
                float t = (progress - i * 0.12f) / 0.56f;
                if (t > 0f && t < 1f) {
                    float wave = (float) Math.sin(t * Math.PI);
                    bounce = -3.6f * wave * scale;
                    grow = 0.55f * wave * scale;
                }
            }
            float cx = ox + centers[i] * scale;
            float cy = baseY + bounce;
            canvas.drawCircle(cx, cy, 2f * scale + grow, paint);
        }
    }

    @Override
    public void start() {
        play();
    }

    @Override
    public void stop() {
        reset();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getIntrinsicWidth() {
        return -1;
    }

    @Override
    public int getIntrinsicHeight() {
        return -1;
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
