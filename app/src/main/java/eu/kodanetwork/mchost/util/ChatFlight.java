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
package eu.kodanetwork.mchost.util;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;

/**
 * a sent message starts as a small blob on the send button, flies to its place and
 * settles with a short overshoot. the corner radius morphs from round to the bubble
 * shape on the way, so it does not just fade in as a finished card.
 */
public final class ChatFlight {

    private ChatFlight() {}

    public static void launch(View root, View send, View bubble) {
        if (root == null || send == null || bubble == null) return;
        if (root.getWidth() <= 0 || bubble.getWidth() <= 0 || bubble.getHeight() <= 0) return;

        int[] rootPos = new int[2];
        int[] sendPos = new int[2];
        int[] bubblePos = new int[2];
        root.getLocationOnScreen(rootPos);
        send.getLocationOnScreen(sendPos);
        bubble.getLocationOnScreen(bubblePos);

        final float bubbleCx = bubblePos[0] - rootPos[0] + bubble.getWidth() / 2f;
        final float bubbleCy = bubblePos[1] - rootPos[1] + bubble.getHeight() / 2f;
        final float sendCx = sendPos[0] - rootPos[0] + send.getWidth() / 2f;
        final float sendCy = sendPos[1] - rootPos[1] + send.getHeight() / 2f;
        final float dx = sendCx - bubbleCx;
        final float dy = sendCy - bubbleCy;
        final float density = root.getResources().getDisplayMetrics().density;

        bubble.setPivotX(bubble.getWidth() / 2f);
        bubble.setPivotY(bubble.getHeight() / 2f);
        bubble.setTranslationX(dx);
        bubble.setTranslationY(dy);
        bubble.setScaleX(0.2f);
        bubble.setScaleY(0.2f);
        bubble.setAlpha(0.35f);
        bubble.setLayerType(View.LAYER_TYPE_HARDWARE, null);

        final java.util.List<View> content = new java.util.ArrayList<>();
        if (bubble instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) bubble;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                child.setAlpha(0f);
                content.add(child);
            }
        }

        final GradientDrawable shape;
        Drawable bg = bubble.getBackground();
        if (bg instanceof GradientDrawable) {
            shape = (GradientDrawable) bg.mutate();
            bubble.setBackground(shape);
            shape.setCornerRadius(24f * density);
        } else {
            shape = null;
        }

        // a short squish: the blob overtakes its spot, flattens, then settles
        PropertyValuesHolder sx = PropertyValuesHolder.ofKeyframe(View.SCALE_X,
                android.animation.Keyframe.ofFloat(0f, 0.2f),
                android.animation.Keyframe.ofFloat(0.56f, 1.14f),
                android.animation.Keyframe.ofFloat(0.78f, 0.95f),
                android.animation.Keyframe.ofFloat(1f, 1f));
        PropertyValuesHolder sy = PropertyValuesHolder.ofKeyframe(View.SCALE_Y,
                android.animation.Keyframe.ofFloat(0f, 0.2f),
                android.animation.Keyframe.ofFloat(0.56f, 0.92f),
                android.animation.Keyframe.ofFloat(0.78f, 1.07f),
                android.animation.Keyframe.ofFloat(1f, 1f));
        // it rises first and slides into its lane afterwards, instead of a straight diagonal
        PropertyValuesHolder tx = PropertyValuesHolder.ofKeyframe(View.TRANSLATION_X,
                android.animation.Keyframe.ofFloat(0f, dx),
                android.animation.Keyframe.ofFloat(0.42f, dx * 0.55f),
                android.animation.Keyframe.ofFloat(0.74f, 0f),
                android.animation.Keyframe.ofFloat(0.86f, -2f * density),
                android.animation.Keyframe.ofFloat(1f, 0f));
        PropertyValuesHolder ty = PropertyValuesHolder.ofKeyframe(View.TRANSLATION_Y,
                android.animation.Keyframe.ofFloat(0f, dy),
                android.animation.Keyframe.ofFloat(0.30f, dy * 0.15f),
                android.animation.Keyframe.ofFloat(0.62f, 0f),
                android.animation.Keyframe.ofFloat(0.84f, -2f * density),
                android.animation.Keyframe.ofFloat(1f, 0f));

        ObjectAnimator flight = ObjectAnimator.ofPropertyValuesHolder(bubble, sx, sy, tx, ty);
        flight.setDuration(500);
        flight.setInterpolator(new PathInterpolator(0.2f, 0.8f, 0.2f, 1f));

        ObjectAnimator fade = ObjectAnimator.ofFloat(bubble, View.ALPHA, 0.35f, 1f);
        fade.setDuration(140);
        fade.setInterpolator(new DecelerateInterpolator());

        AnimatorSet set = new AnimatorSet();
        set.playTogether(flight, fade);
        if (shape != null) {
            ValueAnimator radius = ValueAnimator.ofFloat(24f * density, 18f * density);
            radius.setDuration(500);
            radius.setInterpolator(new DecelerateInterpolator(1.6f));
            radius.addUpdateListener(a -> shape.setCornerRadius((Float) a.getAnimatedValue()));
            set.playTogether(radius);
        }
        // the text stays out of the blob until it has almost reached the bubble shape
        for (View child : content) {
            child.animate().alpha(1f).setStartDelay(130).setDuration(240).start();
        }
        set.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                reset(bubble, shape, content, density);
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                reset(bubble, shape, content, density);
            }
        });
        set.start();
    }

    private static void reset(View bubble, GradientDrawable shape,
                              java.util.List<View> content, float density) {
        bubble.setTranslationX(0f);
        bubble.setTranslationY(0f);
        bubble.setScaleX(1f);
        bubble.setScaleY(1f);
        bubble.setAlpha(1f);
        bubble.setLayerType(View.LAYER_TYPE_NONE, null);
        if (shape != null) shape.setCornerRadius(18f * density);
        for (View child : content) child.setAlpha(1f);
    }
}
