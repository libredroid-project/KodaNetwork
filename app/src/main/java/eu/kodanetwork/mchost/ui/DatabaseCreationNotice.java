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

import android.app.Activity;
import android.content.res.ColorStateList;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import androidx.core.view.WindowCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.SheetFix;
import eu.kodanetwork.mchost.util.ThemeHelper;

/** The DB action stays tappable so users can find out why creation is unavailable. */
final class DatabaseCreationNotice {
    private DatabaseCreationNotice() {}

    static void show(Activity activity) {
        boolean light = ThemeHelper.isLightMode(activity);
        BottomSheetDialog dialog = eu.kodanetwork.mchost.ui.ActionMotion.track(new BottomSheetDialog(activity, R.style.KodaBottomSheetDialog));
        dialog.setContentView(R.layout.sheet_database_disabled);
        View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        int surface = light ? 0xFFFFFFFF : 0xFF241C18;
        sheet.setBackgroundTintList(ColorStateList.valueOf(surface));
        TextView title = dialog.findViewById(R.id.database_notice_title);
        TextView message = dialog.findViewById(R.id.database_notice_message);
        title.setTextColor(light ? 0xFF1A1A1A : 0xFFF0F0F0);
        message.setTextColor(light ? 0xFF555555 : 0xFFBEB9B5);
        dialog.findViewById(R.id.database_notice_close).setOnClickListener(v -> dialog.dismiss());
        KodaSheet.applyInsets(dialog.findViewById(R.id.database_notice), 20);
        SheetFix.apply(dialog);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setNavigationBarColor(surface);
            WindowCompat.getInsetsController(window, window.getDecorView())
                    .setAppearanceLightNavigationBars(light);
        }
    }
}
