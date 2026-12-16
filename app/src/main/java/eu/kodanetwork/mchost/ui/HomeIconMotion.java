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

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.ui.widget.EllipsisDotsDrawable;
import eu.kodanetwork.mchost.util.AnimHelper;
import eu.kodanetwork.mchost.util.HapticUtil;

/**
 * Small, icon-specific gestures for the classic home top bar and the reveal
 * transitions for screens opened from an icon. The echo of each gesture is
 * intentionally different: a bell swings on its hinge, a gear turns, the
 * dots travel in a wave, the plus button rotates into its pressed state.
 */
public final class HomeIconMotion {

    private static final WeakHashMap<View, Long> BUSY = new WeakHashMap<>();

    private HomeIconMotion() {
    }

    private static boolean acquire(View view) {
        if (view == null) return false;
        long now = System.currentTimeMillis();
        Long busyAt = BUSY.get(view);
        if (busyAt != null && now - busyAt < 520L) return false;
        BUSY.put(view, now);
        return true;
    }

    private static void releaseNow(View view) {
        if (view != null) BUSY.remove(view);
    }

    private static void releaseLater(View view) {
        if (view == null) return;
        view.postDelayed(() -> BUSY.remove(view), 540L);
    }

    public static boolean animationsEnabled(Activity activity) {
        return activity != null && android.animation.ValueAnimator.areAnimatorsEnabled() && AnimHelper.isAnimationsEnabled(activity);
    }

    /** ring the bell on its top hinge and pulse the unread dot; then open the inbox. */
    public static void ringBell(Activity activity, View source, View bell, View badge, Runnable launch) {
        if (source == null || launch == null) return;
        if (!acquire(source)) return;
        if (!animationsEnabled(activity)) {
            releaseNow(source);
            launch.run();
            return;
        }
        if (bell != null) {
            float w = bell.getWidth();
            float h = bell.getHeight();
            bell.animate().cancel();
            bell.setPivotX(w * 0.5f);
            bell.setPivotY(h * 0.12f);
            bell.setRotation(0f);
            android.animation.ObjectAnimator swing = android.animation.ObjectAnimator.ofFloat(
                    bell, View.ROTATION, 0f, -22f, 18f, -14f, 10f, -6f, 3f, 0f);
            swing.setDuration(560L);
            swing.setInterpolator(new android.view.animation.LinearInterpolator());
            swing.start();
        }
        if (badge != null && badge.getVisibility() == View.VISIBLE) {
            badge.animate().cancel();
            badge.setScaleX(1f);
            badge.setScaleY(1f);
            badge.setTranslationY(0f);
            badge.animate()
                    .scaleX(1.45f).scaleY(1.45f).translationY(-3f * badge.getResources().getDisplayMetrics().density)
                    .setDuration(130L)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .withEndAction(() -> badge.animate()
                            .scaleX(1f).scaleY(1f).translationY(0f)
                            .setDuration(260L)
                            .setInterpolator(new OvershootInterpolator(1.6f))
                            .start())
                    .start();
        }
        source.postDelayed(() -> {
            launch.run();
            releaseLater(source);
        }, 65L);
    }

    /** turn the gear a quarter of a full spin while the settings screen grows out. */
    public static void turnGear(Activity activity, View gear, Runnable launch) {
        if (gear == null || launch == null) return;
        if (!acquire(gear)) return;
        if (!animationsEnabled(activity)) {
            releaseNow(gear);
            launch.run();
            return;
        }
        gear.animate().cancel();
        gear.setPivotX(gear.getWidth() * 0.5f);
        gear.setPivotY(gear.getHeight() * 0.5f);
        gear.setRotation(0f);
        gear.animate()
                .rotation(180f)
                .setDuration(320L)
                .setInterpolator(new DecelerateInterpolator(1.7f))
                .start();
        gear.postDelayed(() -> {
            launch.run();
            releaseLater(gear);
        }, 65L);
    }

    /** install the three-dot wave drawable and play it; then open the menu sheet. */
    public static void waveMore(ImageView more, Runnable show) {
        if (more == null || show == null) return;
        EllipsisDotsDrawable dots = ensureDots(more);
        if (!acquire(more)) return;
        if (!animationsEnabled(getActivity(more))) {
            releaseNow(more);
            show.run();
            return;
        }
        dots.play();
        more.postDelayed(() -> {
            show.run();
            releaseLater(more);
        }, 120L);
    }

    private static Activity getActivity(View view) {
        android.content.Context ctx = view.getContext();
        while (ctx instanceof android.content.ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((android.content.ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }

    public static EllipsisDotsDrawable ensureDots(ImageView more) {
        if (more == null) return null;
        Drawable current = more.getDrawable();
        if (current instanceof EllipsisDotsDrawable) return (EllipsisDotsDrawable) current;
        EllipsisDotsDrawable dots = new EllipsisDotsDrawable();
        android.content.res.ColorStateList tint = more.getImageTintList();
        more.setImageDrawable(dots);
        if (tint != null) more.setImageTintList(tint);
        return dots;
    }

    public static void reset(Activity activity) {
        if (activity == null) return;
        View bell = activity.findViewById(R.id.iv_notif_bell);
        if (bell != null) {
            bell.animate().cancel();
            bell.setRotation(0f);
        }
        View gear = activity.findViewById(R.id.btn_settings);
        if (gear != null) {
            // keep the half turn: the return bounce turns the gear back to zero
            gear.animate().cancel();
        }
        View badge = activity.findViewById(R.id.view_notif_badge);
        if (badge != null) {
            badge.animate().cancel();
            badge.setScaleX(1f);
            badge.setScaleY(1f);
            badge.setTranslationY(0f);
        }
        View more = activity.findViewById(R.id.btn_more);
        if (more instanceof ImageView) {
            Drawable d = ((ImageView) more).getDrawable();
            if (d instanceof EllipsisDotsDrawable) ((EllipsisDotsDrawable) d).reset();
        }
        BUSY.clear();
    }

    /** open a screen as if it grew out of the tapped icon's bounds. */
    public static void launchFromView(Activity activity, Intent intent, View source) {
        if (source == null) {
            activity.startActivity(intent);
            return;
        }
        launchFromRect(activity, intent, source, 0, 0, source.getWidth(), source.getHeight());
    }

    /** open a screen emerging from a rectangle inside the source view. */
    public static void launchFromRect(Activity activity, Intent intent, View source,
                                      int startX, int startY, int width, int height) {
        if (activity == null || intent == null) return;
        if (!animationsEnabled(activity) || source == null || width <= 0 || height <= 0
                || !source.isAttachedToWindow() || source.getWindowToken() == null) {
            activity.startActivity(intent);
            return;
        }
        OriginTransition.putOrigin(intent, source, startX, startY, width, height);
        try {
            ActivityOptions options = ActivityOptions.makeScaleUpAnimation(
                    source, startX, startY, width, height);
            activity.startActivity(intent, options.toBundle());
        } catch (Throwable ignored) {
            activity.startActivity(intent);
        }
    }

    /** reverse gesture when a screen collapses back into the icon that opened it. */
    public static void playReturn(Activity activity, View origin, String kind) {
        if (activity == null || !animationsEnabled(activity)) return;
        String k = kind == null ? "generic" : kind;
        if ("bell".equals(k)) {
            View bell = activity.findViewById(R.id.iv_notif_bell);
            if (bell != null) {
                bell.animate().cancel();
                bell.setPivotX(bell.getWidth() * 0.5f);
                bell.setPivotY(bell.getHeight() * 0.12f);
                bell.setRotation(0f);
                android.animation.ObjectAnimator.ofFloat(
                        bell, View.ROTATION, 0f, 15f, -11f, 8f, -4f, 0f)
                        .setDuration(400L).start();
            }
            View badge = activity.findViewById(R.id.view_notif_badge);
            if (badge != null && badge.getVisibility() == View.VISIBLE) {
                badge.animate().cancel();
                badge.setScaleX(1f);
                badge.setScaleY(1f);
                badge.animate().scaleX(1.25f).scaleY(1.25f).setDuration(110L)
                        .withEndAction(() -> badge.animate().scaleX(1f).scaleY(1f)
                                .setDuration(180L).start())
                        .start();
            }
            return;
        }
        if ("gear".equals(k)) {
            View gear = activity.findViewById(R.id.btn_settings);
            if (gear != null) {
                gear.animate().cancel();
                gear.setPivotX(gear.getWidth() * 0.5f);
                gear.setPivotY(gear.getHeight() * 0.5f);
                if (Math.abs(gear.getRotation()) < 5f) gear.setRotation(180f);
                gear.animate().rotation(0f).setDuration(300L)
                        .setInterpolator(new DecelerateInterpolator(1.7f)).start();
            }
            return;
        }
        if ("more".equals(k)) {
            View more = activity.findViewById(R.id.btn_more);
            if (more instanceof ImageView) {
                EllipsisDotsDrawable dots = ensureDots((ImageView) more);
                if (dots != null) dots.play();
            }
            return;
        }
        if ("dock".equals(k)) {
            View dock = activity.findViewById(R.id.fab_add);
            if (dock instanceof eu.kodanetwork.mchost.ui.widget.HomeBottomDock) {
                ((eu.kodanetwork.mchost.ui.widget.HomeBottomDock) dock).playReturnPulse();
            } else if (origin != null) {
                bounceView(origin, 1.04f);
            }
            return;
        }
        if (origin != null && origin.isAttachedToWindow()) {
            bounceView(origin, 1.10f);
        }
    }

    private static void bounceView(View view, float peak) {
        view.animate().cancel();
        view.animate().scaleX(peak).scaleY(peak).setDuration(120L)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(new OvershootInterpolator(1.6f)).start())
                .start();
    }

    public static void launchFromDock(Activity activity, Intent intent, View dock) {
        if (dock == null) {
            activity.startActivity(intent);
            return;
        }
        Rect rect = new Rect();
        if (dock instanceof eu.kodanetwork.mchost.ui.widget.HomeBottomDock) {
            ((eu.kodanetwork.mchost.ui.widget.HomeBottomDock) dock).getButtonRectLocal(rect);
        } else {
            rect.set(0, 0, dock.getWidth(), dock.getHeight());
        }
        launchFromRect(activity, intent, dock, rect.left, rect.top, rect.width(), rect.height());
    }
}
