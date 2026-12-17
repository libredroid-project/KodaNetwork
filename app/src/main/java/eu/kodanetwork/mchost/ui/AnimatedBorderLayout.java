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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.LinearLayout;

/** One-shot confirmation sweep for the domain wizard. */
public class AnimatedBorderLayout extends LinearLayout {
    private final RectF rect = new RectF();
    private final Paint shimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float shimmerProgress = -1f;

    public AnimatedBorderLayout(Context context) {
        super(context);
    }

    public AnimatedBorderLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AnimatedBorderLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void triggerShimmerSweep(Runnable onComplete) {
        boolean animsEnabled = eu.kodanetwork.mchost.App.getPrefs(getContext()).getBoolean("animations_enabled", true);
        if (!animsEnabled) {
            if (onComplete != null) {
                onComplete.run();
            }
            return;
        }

        ValueAnimator shimmerAnimator = ValueAnimator.ofFloat(-0.6f, 1.6f);
        shimmerAnimator.setDuration(600); // 600ms for the sweep
        shimmerAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        shimmerAnimator.addUpdateListener(animation -> {
            shimmerProgress = (float) animation.getAnimatedValue();
            invalidate();
        });
        shimmerAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                shimmerProgress = -1f;
                invalidate();
                if (onComplete != null) {
                    onComplete.run();
                }
            }
        });
        shimmerAnimator.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rect.set(0, 0, w, h);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        
        // shimmer sweep on top of the children
        if (shimmerProgress > -1f) {
            float cornerRadius = 12f * getResources().getDisplayMetrics().density;
            float w = getWidth();
            float h = getHeight();
            float xOffset = w * shimmerProgress;

            // diagonal light sheen
            LinearGradient sheen = new LinearGradient(
                    xOffset - w * 0.3f, 0,
                    xOffset + w * 0.3f, h,
                    new int[]{Color.TRANSPARENT, 0x44FFFFFF, 0xAAFFFFFF, 0x44FFFFFF, Color.TRANSPARENT},
                    new float[]{0f, 0.35f, 0.5f, 0.65f, 1f},
                    Shader.TileMode.CLAMP
            );
            shimmerPaint.setShader(sheen);
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, shimmerPaint);
        }
    }
}
