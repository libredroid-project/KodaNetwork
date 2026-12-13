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

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;


import java.util.ArrayDeque;
import java.util.WeakHashMap;

/**
 * the app's action buttons had stretched to 44-56dp on some screens. T3-style mobile
 * controls are compact, so standard buttons are capped at 40dp for every theme. the
 * cap is applied after layout and only once per view, so it does not fight the
 * layouts. switches, icon buttons and the two FABs keep their own sizes.
 */
public final class ButtonMetrics {

    private static final float MAX_BUTTON_DP = 40f;
    private static final WeakHashMap<View, Boolean> SEEN = new WeakHashMap<>();

    private ButtonMetrics() {
    }

    /** watch one activity's decor; new buttons added later are capped on the next layout. */
    public static void install(Activity activity) {
        if (activity == null || activity.getWindow() == null) return;
        final View decor = activity.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        if (decor.getWidth() <= 0) return;
                        trim(decor, activity.getResources().getDisplayMetrics().density);
                    }
                });
    }

    public static void trim(View root, float density) {
        if (root == null) return;
        int target = (int) (MAX_BUTTON_DP * density + 0.5f);
        ArrayDeque<View> stack = new ArrayDeque<>();
        stack.push(root);
        int guard = 0;
        while (!stack.isEmpty() && guard++ < 4000) {
            View v = stack.pop();
            if (v instanceof Button) trimButton((Button) v, target);
            if (v instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) v;
                for (int i = 0; i < group.getChildCount(); i++) stack.push(group.getChildAt(i));
            }
        }
    }

    private static void trimButton(Button button, int target) {
        if (SEEN.containsKey(button)) return;
        if (button instanceof CompoundButton
                || button instanceof ExtendedFloatingActionButton) {
            SEEN.put(button, Boolean.TRUE);
            return;
        }
        if (button.getHeight() <= 0) return; // not laid out yet
        // a wrapped two-line label needs its height, do not clip it
        if (button.getLineCount() > 1) {
            SEEN.put(button, Boolean.TRUE);
            return;
        }
        ViewGroup.LayoutParams lp = button.getLayoutParams();
        if (lp == null) return;
        if (lp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
            SEEN.put(button, Boolean.TRUE);
            return;
        }
        if (lp.height > 0 && lp.height <= target) {
            SEEN.put(button, Boolean.TRUE);
            return;
        }

        lp.height = target;
        button.setLayoutParams(lp);
        button.setMinimumHeight(0);
        if (button instanceof MaterialButton) {
            MaterialButton material = (MaterialButton) button;
            material.setInsetTop(0);
            material.setInsetBottom(0);
        }
        button.setPadding(button.getPaddingLeft(), 0, button.getPaddingRight(), 0);
        SEEN.put(button, Boolean.TRUE);
    }
}
