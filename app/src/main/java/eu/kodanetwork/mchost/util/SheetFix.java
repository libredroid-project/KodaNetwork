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
package eu.kodanetwork.mchost.util;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.WindowCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.shape.MaterialShapeDrawable;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.ui.ActionMotion;

/** Shared window and tablet sizing for the app's bottom sheets. */
public final class SheetFix {

    private SheetFix() {}

    public static BottomSheetDialog create(Context context) {
        BottomSheetDialog sheet = ActionMotion.track(new BottomSheetDialog(context, R.style.KodaBottomSheetDialog));
        Window window = sheet.getWindow();
        if (window != null) {
            // Material installs its shape on the first layout, after the content has been styled.
            OneShotPreDrawListener.add(window.getDecorView(), () -> syncSurface(sheet));
        }
        return sheet;
    }

    /** Paint only the sheet's content. Material owns the scrim and the inset containers. */
    static View content(Dialog dialog) {
        if (dialog instanceof BottomSheetDialog) {
            ViewGroup host = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (host != null && host.getChildCount() == 1) return host.getChildAt(0);
        }
        return dialog.findViewById(android.R.id.content);
    }

    /** Match the visible sheet, including fixed dark warning layouts and late theme changes. */
    static void syncSurface(Dialog dialog) {
        if (!(dialog instanceof BottomSheetDialog) || !dialog.isShowing()) return;
        Window window = dialog.getWindow();
        ViewGroup host = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (window == null || host == null) return;
        int color = host.getChildCount() == 0 ? Color.TRANSPARENT : fill(host.getChildAt(0));
        if (Color.alpha(color) != 255) color = fill(host);
        if (Color.alpha(color) != 255) color = host.getContext().getColor(R.color.card_surface);
        if (host.getBackground() instanceof MaterialShapeDrawable shape) {
            shape.setFillColor(ColorStateList.valueOf(color));
        }
        window.setNavigationBarColor(color);
        if (android.os.Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
        WindowCompat.getInsetsController(window, window.getDecorView())
                .setAppearanceLightNavigationBars(ColorUtils.calculateLuminance(color) > 0.5);
    }

    static int fill(View view) {
        ColorStateList colors = view.getBackgroundTintList();
        if (colors != null) return colors.getDefaultColor();
        if (view.getBackground() instanceof ColorDrawable solid) return solid.getColor();
        if (view.getBackground() instanceof GradientDrawable shape) colors = shape.getColor();
        if (view.getBackground() instanceof MaterialShapeDrawable shape) colors = shape.getFillColor();
        return colors == null ? Color.TRANSPARENT : colors.getDefaultColor();
    }

    /** Only cap the width on tablets, preserving the sheet's natural height and collapse behavior. */
    public static void apply(Dialog dialog) {
        if (!(dialog instanceof BottomSheetDialog)) return;
        Window w = dialog.getWindow();
        if (w == null) return;

        android.util.DisplayMetrics dm = w.getContext().getResources().getDisplayMetrics();
        float density = dm.density;
        if (dm.widthPixels / density < 900) return; // phones stay completely untouched

        int maxWidth = (int) (640 * density);
        w.setLayout(Math.min(maxWidth, dm.widthPixels), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(android.view.Gravity.CENTER);
    }
}
