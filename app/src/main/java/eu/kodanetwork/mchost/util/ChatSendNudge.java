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
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;

import androidx.core.widget.ImageViewCompat;

import eu.kodanetwork.mchost.R;

/**
 * an empty send does not silently do nothing: the paper plane becomes a red "!",
 * wiggles left and right and turns back into the plane.
 */
public final class ChatSendNudge {

    private static final String BUSY_TAG = "koda_send_nudge";

    private ChatSendNudge() {}

    public static void play(ImageButton send) {
        if (send == null || BUSY_TAG.equals(send.getTag())) return;
        send.setTag(BUSY_TAG);

        final Drawable original = send.getDrawable();
        final ColorStateList tint = send.getImageTintList();
        send.setImageResource(R.drawable.ic_send_alert);
        ImageViewCompat.setImageTintList(send, ColorStateList.valueOf(0xFFFF4D4D));

        if (Build.VERSION.SDK_INT >= 30) {
            send.performHapticFeedback(HapticFeedbackConstants.REJECT);
        } else {
            send.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }

        float d = send.getResources().getDisplayMetrics().density;
        ObjectAnimator rotate = ObjectAnimator.ofFloat(send, View.ROTATION,
                0f, -14f, 14f, -10f, 10f, 0f);
        ObjectAnimator shift = ObjectAnimator.ofFloat(send, View.TRANSLATION_X,
                0f, -5f * d, 5f * d, -3f * d, 3f * d, 0f);
        rotate.setDuration(440);
        shift.setDuration(440);
        rotate.setInterpolator(new DecelerateInterpolator());
        shift.setInterpolator(new DecelerateInterpolator());

        AnimatorSet set = new AnimatorSet();
        set.playTogether(rotate, shift);
        set.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                restore(send, original, tint);
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                restore(send, original, tint);
            }
        });
        set.start();
    }

    private static void restore(ImageButton send, Drawable original, ColorStateList tint) {
        send.setRotation(0f);
        send.setTranslationX(0f);
        send.setImageDrawable(original);
        ImageViewCompat.setImageTintList(send, tint);
        send.setTag(null);
    }
}
