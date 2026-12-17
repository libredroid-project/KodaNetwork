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
package eu.kodanetwork.mchost.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import eu.kodanetwork.mchost.util.ThemeHelper;

/**
 * Fullscreen transparent frame that shows the closing screen's snapshot and
 * shrinks it into the exact home icon rectangle. The activity underneath is
 * already the home screen, so the reverse transition mirrors the launch.
 */
public class OriginExitActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                // This screen has its own exit flow.
            }
        });
        Bitmap bitmap = OriginTransition.takePendingBitmap();
        Rect origin = OriginTransition.takePendingOrigin();
        String kind = OriginTransition.takePendingKind();
        if (bitmap == null || origin == null || bitmap.isRecycled()) {
            if (bitmap != null) bitmap.recycle();
            finishNoAnim();
            return;
        }

        Window window = getWindow();
        boolean light = ThemeHelper.isLightMode(this);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(light);
        bars.setAppearanceLightNavigationBars(light);

        ExitShrinkView view = new ExitShrinkView(this, bitmap, origin);
        setContentView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        view.post(() -> {
            ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(330L);
            animator.setInterpolator(new PathInterpolator(0.32f, 0f, 0.2f, 1f));
            animator.addUpdateListener(a -> view.setProgress((float) a.getAnimatedValue()));
            animator.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(Animator animation) {
                    cancelled = true;
                }
                @Override public void onAnimationEnd(Animator animation) {
                    view.cleanup();
                    finishNoAnim();
                    if (!cancelled) OriginTransition.notifyExitFinished(kind);
                }
            });
            animator.start();
        });
    }

    private void finishNoAnim() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    private static final class ExitShrinkView extends View {
        private final Bitmap bitmap;
        private final Rect targetScreen;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path clip = new Path();
        private final RectF fullRect = new RectF();
        private final RectF target = new RectF();
        private final RectF current = new RectF();
        private final float density;
        private final int[] loc = new int[2];
        private float progress = 0f;

        ExitShrinkView(android.content.Context context, Bitmap bitmap, Rect targetScreen) {
            super(context);
            this.bitmap = bitmap;
            this.targetScreen = new Rect(targetScreen);
            this.density = getResources().getDisplayMetrics().density;
            setClickable(true);
            setFocusable(true);
        }

        void setProgress(float value) {
            progress = value;
            invalidate();
        }

        void cleanup() {
            if (!bitmap.isRecycled()) bitmap.recycle();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            fullRect.set(0f, 0f, w, h);
            getLocationOnScreen(loc);
            target.set(targetScreen.left - loc[0], targetScreen.top - loc[1],
                    targetScreen.right - loc[0], targetScreen.bottom - loc[1]);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bitmap.isRecycled() || fullRect.width() <= 0f) return;
            float t = Math.max(0f, Math.min(1f, progress));
            current.left = fullRect.left + (target.left - fullRect.left) * t;
            current.top = fullRect.top + (target.top - fullRect.top) * t;
            current.right = fullRect.right + (target.right - fullRect.right) * t;
            current.bottom = fullRect.bottom + (target.bottom - fullRect.bottom) * t;
            if (current.width() <= 0f || current.height() <= 0f) return;

            float maxCorner = Math.min(16f * density, Math.min(current.width(), current.height()) * 0.45f);
            float corner = maxCorner * Math.min(1f, t * 1.25f);
            clip.reset();
            clip.addRoundRect(current, corner, corner, Path.Direction.CW);
            float alpha = 1f;
            if (t > 0.84f) {
                float f = (t - 0.84f) / 0.16f;
                alpha = 1f - (f * f * (3f - 2f * f));
            }
            paint.setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, alpha))));
            canvas.save();
            canvas.clipPath(clip);
            canvas.drawBitmap(bitmap, null, current, paint);
            canvas.restore();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return true;
        }
    }
}
