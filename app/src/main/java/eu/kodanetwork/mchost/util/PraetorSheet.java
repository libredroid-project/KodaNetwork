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

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.Window;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import eu.kodanetwork.mchost.R;

/**
 * hosts the shared PRAETOR warning layouts in the exact same standard sheet shell
 * as every KodaSheet: KodaBottomSheetDialog, bg_koda_sheet, edge-to-edge window,
 * #241C18 navigation bar, system-bar insets, SheetFix and the reveal motion.
 */
public final class PraetorSheet {

    private PraetorSheet() {
    }

    public static final class Shell {
        public final BottomSheetDialog sheet;
        public final View content;

        Shell(BottomSheetDialog sheet, View content) {
            this.sheet = sheet;
            this.content = content;
        }
    }

    /** inflates the warning layout as the sheet content and dresses the dialog window. */
    public static Shell create(Activity activity, int layoutRes) {
        BottomSheetDialog sheet = eu.kodanetwork.mchost.ui.ActionMotion.track(new BottomSheetDialog(activity, R.style.KodaBottomSheetDialog));
        View content = activity.getLayoutInflater().inflate(layoutRes, null);
        sheet.setContentView(content);
        sheet.setCancelable(true);
        if (sheet.getWindow() != null) {
            KodaSheet.styleWindow(sheet.getWindow());
        }
        KodaSheet.applyInsets(content, 24);
        SheetFix.apply(sheet);
        return new Shell(sheet, content);
    }

    /** shows the dialog with the standard sheet animation, nav bar and button haptics. */
    public static void show(Activity activity, Shell shell) {
        if (shell == null || shell.sheet == null) return;
        shell.sheet.show();
        Window w = shell.sheet.getWindow();
        if (w != null) {
            w.setNavigationBarColor(0xFF241C18);
            if (Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
            }
        }
        HapticUtil.applyHapticsToView(shell.content, activity);
        if (shell.content != null) {
            shell.content.post(() -> KodaSheetMotion.reveal(shell.content));
        }
    }
}
