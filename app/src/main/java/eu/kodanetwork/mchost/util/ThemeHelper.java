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

import eu.kodanetwork.mchost.ui.widget.SegmentedSlider;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.cardview.widget.CardView;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.button.MaterialButton;
import java.util.ArrayDeque;
import java.util.Deque;

import eu.kodanetwork.mchost.R;

/**
 * the tactical design enforcement system, paints the app like the koda client
 * website.
 * the traversal is not recursive, that is the only reason deep view trees cannot
 * blow the stack up here. dark / light / auto.
 */
public class ThemeHelper {
    private static final String TAG = "ThemeHelper";
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** Apply colors before the first frame. Some network callbacks also request a refresh. */
    static void onUiThread(Runnable update) {
        if (Looper.myLooper() == Looper.getMainLooper()) update.run();
        else main.post(update);
    }

    // ─── light mode colors, a plain neutral light skin ───────────
    private static final int LIGHT_BG       = 0xFFF5F5F5; // neutral page background
    private static final int LIGHT_SURFACE  = 0xFFFFFFFF; // white surfaces
    private static final int LIGHT_TEXT     = 0xFF1A1A1A; // near black for titles
    private static final int LIGHT_TEXT_SEC = 0xFF6B6B6B; // neutral gray for secondary text
    private static final int LIGHT_STATUS   = 0xFFF5F5F5; // same as the page so the bar does not stick out
    private static final int LIGHT_BORDER   = 0xFFE0E0E0; // dividers and existing outlines
    private static final int LIGHT_ACCENT   = 0xFFAD4700; // deeper orange for text on white

    // ─── dark mode colors ────────────────────────────────────────
    private static final int DARK_TEXT      = 0xFFF0F0F0;
    private static final int DARK_TEXT_SEC  = 0xFF8A8A9A;

    /**
     * is the effective theme light.
     * "dark"  → false
     * "light" → true
     * "auto"  → ask Configuration.UI_MODE_NIGHT_MASK
     */
    public static boolean isLightMode(Context ctx) {
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(ctx);
        String mode = prefs.getString("theme_mode", "dark");
        if ("light".equals(mode)) return true;
        if ("dark".equals(mode)) return false;
        // auto, so the system decides
        int nightMode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMode != Configuration.UI_MODE_NIGHT_YES;
    }

    public static boolean isLiquidGlass(android.content.Context context) {
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(context);
        return prefs != null && prefs.getBoolean("dev_liquid_glass", false);
    }

    /** Screens with their own dark design opt in to the shared light palette. */
    public static void applyIfLight(Activity activity) {
        if (isLightMode(activity)) apply(activity);
    }

    /** Lists can receive new children after the initial activity pass. */
    public static void applyIfLight(View root) {
        if (isLightMode(root.getContext())) applyToView(root, true, 0xFFFF6A00, false);
    }

    public static void apply(Activity activity) {
        // material 3 does the theming itself, let it take over
        if (Material3ThemeHelper.isM3Enabled(activity)) {
            Material3ThemeHelper.apply(activity);
            return;
        }
        apply(activity, null);
    }

    /**
     * themes again, also for views that only showed up after the first pass
     * (adapter rows, dashboards, sheets built in code). the STYLED tags are
     * cleared first or the BFS skips everything and stays skipped, and that is
     * why light mode works outside settings where the content is static XML.
     */
    public static void reapply(Activity activity) {
        // the mono skin paints its own tree, re-running the classic pass would undo it
        if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoHost(activity)) {
            eu.kodanetwork.mchost.util.MonoSkinHelper.repaint(activity);
            return;
        }
        View root = activity.findViewById(android.R.id.content);
        if (root != null) clearStyledTags(root);
        apply(activity);
    }

    private static void clearStyledTags(View v) {
        if ("STYLED".equals(v.getTag(R.id.tag_themed))) {
            v.setTag(R.id.tag_themed, null);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) clearStyledTags(g.getChildAt(i));
        }
    }

    public static void apply(android.app.Dialog dialog) {
        if (dialog == null || !dialog.isShowing()) return;
        // material 3 does the theming itself, let it take over
        if (Material3ThemeHelper.isM3Enabled(dialog.getContext())) {
            Material3ThemeHelper.apply(dialog);
            return;
        }
        onUiThread(() -> {
            try {
                android.content.Context ctx = dialog.getContext();
                View monoRoot = SheetFix.content(dialog);
                // mono repaints dialogs with its own palette, including the nav bar strip
                if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(ctx)) {
                    if (monoRoot != null) {
                        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToDialog(ctx, monoRoot);
                        eu.kodanetwork.mchost.util.ButtonMetrics.trim(
                                monoRoot, ctx.getResources().getDisplayMetrics().density);
                    }
                    SheetFix.syncSurface(dialog);
                    return;
                }
                android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(ctx);
                boolean lightMode = isLightMode(ctx);
                int themeColor = 0xFFFF6A00;
                boolean isCyber = "cyber".equals(prefs.getString("app_theme", "modern"));
                
                boolean isLiquidGlass = prefs.getBoolean("dev_liquid_glass", false);
                if (isLiquidGlass) {
                    // let the window through so the glass has something to show
                    if (dialog.getWindow() != null) {
                        dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                    }
                }
                
                View root = SheetFix.content(dialog);
                if (root != null) {
                    applyToView(root, lightMode, themeColor, isCyber);
                    eu.kodanetwork.mchost.util.ButtonMetrics.trim(
                            root, ctx.getResources().getDisplayMetrics().density);
                }
                SheetFix.syncSurface(dialog);
            } catch (Exception ignored) {}
        });
    }

    public static void apply(Activity activity, String colorHex) {
        if (activity == null || activity.isFinishing()) return;

        // material 3 does the theming itself, let it take over
        if (Material3ThemeHelper.isM3Enabled(activity)) {
            Material3ThemeHelper.apply(activity);
            return;
        }

        // the mono skin owns the three core screens while it is enabled
        if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoHost(activity)) {
            return;
        }

        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(activity);
        if (!prefs.getBoolean("animations_enabled", true)) {
            activity.getWindow().setWindowAnimations(0);
            activity.overridePendingTransition(0, 0);
        }

        onUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoHost(activity)) {
                return;
            }
            try {
                String themeName = prefs.getString("app_theme", "modern");
                boolean lightMode = isLightMode(activity);
                
                Log.d(TAG, "Protocol Execute: " + themeName + " light=" + lightMode + " on " + activity.getClass().getSimpleName());
                
                int themeColor = 0xFFFF6A00; // the tactical orange, our default accent
                boolean isLiquidGlass = prefs.getBoolean("dev_liquid_glass", false);
                if (isLiquidGlass) {
                    themeColor = 0xFFB388FF; // dev_purple
                } else if (colorHex != null && !colorHex.isEmpty()) {
                    try { themeColor = Color.parseColor(colorHex); } catch (Exception ignored) {}
                }
                // a theme from an extension beats our built-in accent
                themeColor = eu.kodanetwork.mchost.extension.ExtensionThemes.activeAccent(activity, themeColor);
                boolean isPraetorDesign = activity instanceof eu.kodanetwork.mchost.ui.design.LoginPageActivity || 
                                          activity instanceof eu.kodanetwork.mchost.ui.design.RegisterPageActivity;

                View root = activity.findViewById(android.R.id.content);
                if (root == null) return;
                
                // 1. the background, unless praetor or glass has its own idea
                if (!isPraetorDesign && !isLiquidGlass) {
                    if (lightMode) {
                        activity.getWindow().setBackgroundDrawable(new ColorDrawable(LIGHT_BG));
                        root.setBackgroundColor(LIGHT_BG);
                    } else {
                        root.setBackgroundResource(R.drawable.bg_cyber_grid);
                    }
                } else if (isLiquidGlass) {
                    root.setBackgroundResource(R.drawable.bg_liquid_glass);
                }

                boolean preserveFonts = !"cyber".equals(themeName)
                        || activity instanceof eu.kodanetwork.mchost.ui.ImportServerActivity
                        || activity instanceof eu.kodanetwork.mchost.ui.ServerDetailActivity;
                // 2. walk it iteratively (BFS), recursion here is how you get a stack overflow
                Deque<View> stack = new ArrayDeque<>();
                stack.push(root);

                while (!stack.isEmpty()) {
                    View v = stack.pop();
                    if (v == null || v instanceof SegmentedSlider) continue;

                    // blocked means blocked, do not paint it
                    Object tag = v.getTag(R.id.tag_themed);
                    if ("BLOCKED".equals(tag)) {
                        // children can still be new, walk them anyway
                        if (v instanceof ViewGroup) {
                            ViewGroup g = (ViewGroup) v;
                            for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
                        }
                        continue;
                    }

                    // praetor screens bring their own look, do not touch root or title
                    if (isPraetorDesign && (v == root || v.getId() == R.id.tv_praetor_title)) {
                        // nothing to paint here
                    } else {
                        // only paint a view once
                        if (!"STYLED".equals(tag)) {
                            v.setTag(R.id.tag_themed, "STYLED");

                            // and hand it to the painter
                            boolean isCyberLocal = "cyber".equals(themeName);
                            styleView(v, themeColor, isCyberLocal, lightMode, isLiquidGlass, preserveFonts);
                        }
                    }

                    // then its children
                    if (v instanceof ViewGroup) {
                        ViewGroup g = (ViewGroup) v;
                        for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
                    }
                }

                // 2b. an extension palette colours the classic design too, so a
                // contributed theme is not stuck inside material 3 mode.
                java.util.Map<String, Integer> extensionPalette =
                        eu.kodanetwork.mchost.extension.ExtensionThemes.activeColors(activity);
                if (!extensionPalette.isEmpty()) {
                    Integer surface = extensionPalette.get("surface");
                    if (surface != null && !lightMode) root.setBackgroundColor(surface);
                    applyExtensionPalette(root, extensionPalette);
                }

                // 3. status and nav bar
                if (android.os.Build.VERSION.SDK_INT >= 21) {
                    boolean isSupportChat = activity instanceof eu.kodanetwork.mchost.ui.SupportChatActivity;

                    androidx.core.view.WindowInsetsControllerCompat windowInsetsController =
                            androidx.core.view.WindowCompat.getInsetsController(activity.getWindow(), activity.getWindow().getDecorView());
                    
                    if (isPraetorDesign) {
                        activity.getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
                        activity.getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
                        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
                    } else if (isLiquidGlass) {
                        activity.getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
                        activity.getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
                        activity.getWindow().getDecorView().setBackgroundResource(R.drawable.bg_liquid_glass);
                        if (!isSupportChat) {
                            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
                        }
                    } else if (lightMode) {
                        activity.getWindow().setStatusBarColor(LIGHT_STATUS);
                        activity.getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            activity.getWindow().setNavigationBarContrastEnforced(false);
                        }
                        if (windowInsetsController != null) {
                            windowInsetsController.setAppearanceLightStatusBars(true);
                            windowInsetsController.setAppearanceLightNavigationBars(true);
                        }
                        if (!isSupportChat) {
                            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
                        }
                    } else {
                        int darkBg = activity.getColor(R.color.bg_void);
                        activity.getWindow().setStatusBarColor(darkBg);
                        activity.getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            activity.getWindow().setNavigationBarContrastEnforced(false);
                        }
                        if (windowInsetsController != null) {
                            windowInsetsController.setAppearanceLightStatusBars(false);
                            windowInsetsController.setAppearanceLightNavigationBars(false);
                        }
                        if (!isSupportChat) {
                            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
                        }
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "Tactical Design Failed: " + t.getMessage());
            }
        });
    }

    // ─── extension palettes for the classic design ──────────────

    /** colours the classic design paints with, so a palette can be mapped onto them. */
    private static final java.util.Set<Integer> EXT_SURFACE_COLORS = new java.util.HashSet<>(java.util.Arrays.asList(
            0xFF0A0A0F, 0xFF080808, 0xFF050505, 0xFF0C0C0C, 0xFF12121A, 0xFF0A0807, 0xFF1B1613));
    private static final java.util.Set<Integer> EXT_CARD_COLORS = new java.util.HashSet<>(java.util.Arrays.asList(
            0xFF1C1C1F, 0xFF241C18, 0xFF1A1A24, 0xFF26221E, 0xFF16110D, 0xFF1D1714));
    private static final java.util.Set<Integer> EXT_TEXT_COLORS = new java.util.HashSet<>(java.util.Arrays.asList(
            0xFFD4D4DB, 0xFFF0F0F0, 0xFFFFFFFF, 0xFFF2EFE9, 0xFFE8E2D6, 0xFFE5E5E7, 0xFFDDDDDD, 0xFFE0E0E0));
    private static final java.util.Set<Integer> EXT_DIM_COLORS = new java.util.HashSet<>(java.util.Arrays.asList(
            0xFFBCBCC6, 0xFF8A8A9A, 0xFF888899, 0xFFB7AE9F, 0xFF555566, 0xFF9A8B80, 0xFFAAAAAA, 0xFF888888));

    /**
     * repaints the classic (material 2) design with a palette from an extension,
     * so a contributed theme is not stuck in material 3 mode. accent, surfaces,
     * cards and text follow the theme, whatever the theme does not define keeps
     * the colour it was designed with.
     */
    private static void applyExtensionPalette(View root, java.util.Map<String, Integer> colors) {
        Integer surface = colors.get("surface");
        Integer card = colors.get("card");
        Integer text = colors.get("text");
        Integer dim = colors.get("text_dim");
        Integer primary = colors.get("primary");
        Deque<View> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            View v = stack.pop();
            if (v == null || v instanceof SegmentedSlider) continue;
            try {
                Integer replacement = replacementFor(v.getBackground(), surface, card);
                if (replacement != null) {
                    android.graphics.drawable.Drawable bg = v.getBackground();
                    if (bg instanceof android.graphics.drawable.GradientDrawable) {
                        ((android.graphics.drawable.GradientDrawable) bg).setColor(replacement);
                    } else {
                        v.setBackgroundColor(replacement);
                    }
                }
                if (v instanceof TextView && !(v instanceof Button)) {
                    int current = ((TextView) v).getTextColors().getDefaultColor();
                    if (text != null && EXT_TEXT_COLORS.contains(current)) ((TextView) v).setTextColor(text);
                    else if (dim != null && EXT_DIM_COLORS.contains(current)) ((TextView) v).setTextColor(dim);
                }
                if (primary != null && v instanceof MaterialButton) {
                    MaterialButton mb = (MaterialButton) v;
                    if (mb.getBackgroundTintList() != null) {
                        int tint = mb.getBackgroundTintList().getDefaultColor();
                        if (tint == 0xFFFF6B00 || tint == 0xFFCC5500) {
                            mb.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary));
                        }
                    }
                }
            } catch (Throwable ignored) {}
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
            }
        }
    }

    /** which palette colour a background maps to, null when it keeps its own. */
    private static Integer replacementFor(android.graphics.drawable.Drawable bg, Integer surface, Integer card) {
        if (bg instanceof android.graphics.drawable.LayerDrawable) {
            android.graphics.drawable.LayerDrawable layers = (android.graphics.drawable.LayerDrawable) bg;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                Integer hit = replacementFor(layers.getDrawable(i), surface, card);
                if (hit != null) return hit;
            }
            return null;
        }
        int current;
        if (bg instanceof android.graphics.drawable.GradientDrawable) {
            android.content.res.ColorStateList list = ((android.graphics.drawable.GradientDrawable) bg).getColor();
            if (list == null) return null;
            current = list.getDefaultColor();
        } else if (bg instanceof android.graphics.drawable.ColorDrawable) {
            current = ((android.graphics.drawable.ColorDrawable) bg).getColor();
        } else {
            return null;
        }
        if (card != null && EXT_CARD_COLORS.contains(current)) return card;
        if (surface != null && EXT_SURFACE_COLORS.contains(current)) return surface;
        return null;
    }

    public static void applyToView(View root, boolean lightMode, int themeColor, boolean isCyber) {
        if (root == null) return;
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(root.getContext());
        // material 3 does the theming itself, let it take over
        if (Material3ThemeHelper.isM3Enabled(root.getContext())) {
            Material3ThemeHelper.styleTree(root, Material3ThemeHelper.resolveRoles(root.getContext()));
            return;
        }
        // adapter rows and sheets opened while mono is on follow the skin
        if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(root.getContext())) {
            eu.kodanetwork.mchost.util.MonoSkinHelper.applyToView(root.getContext(), root);
            return;
        }
        boolean isLiquidGlass = prefs.getBoolean("dev_liquid_glass", false);
        if (isLiquidGlass) {
            themeColor = 0xFFB388FF;
        }
        // Shared sheets already set their own title, label and button fonts.
        boolean preserveFonts = !isCyber || root.findViewById(R.id.tool_sheet) != null
                || root.findViewById(R.id.koda_sheet_content) != null;
        Deque<View> stack = new ArrayDeque<>();
        stack.push(root);

        while (!stack.isEmpty()) {
            View v = stack.pop();
            if (v == null || v instanceof SegmentedSlider) continue;

            Object tag = v.getTag(R.id.tag_themed);
            if ("BLOCKED".equals(tag)) {
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
                }
                continue;
            }

            if (!"STYLED".equals(tag)) {
                v.setTag(R.id.tag_themed, "STYLED");
                styleView(v, themeColor, isCyber, lightMode, isLiquidGlass, preserveFonts);
            }

            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
            }
        }

        // sheets and dialogs need the extension palette too
        try {
            java.util.Map<String, Integer> extensionPalette =
                    eu.kodanetwork.mchost.extension.ExtensionThemes.activeColors(root.getContext());
            if (!extensionPalette.isEmpty()) applyExtensionPalette(root, extensionPalette);
        } catch (Throwable ignored) {}
    }

    private static void styleView(View v, int themeColor, boolean isCyber, boolean lightMode, boolean isLiquidGlass, boolean preserveFonts) {
        try {
            boolean isButton = (v instanceof Button || v instanceof MaterialButton || v.getClass().getSimpleName().contains("Button"))
                               && !(v instanceof android.widget.CompoundButton);

            // Keep the selected tab visible against the light page.
            if (v instanceof com.google.android.material.tabs.TabLayout) {
                com.google.android.material.tabs.TabLayout tl = (com.google.android.material.tabs.TabLayout) v;
                if (lightMode) {
                    tl.setSelectedTabIndicatorColor(themeColor);
                    tl.setTabTextColors(LIGHT_TEXT_SEC, LIGHT_ACCENT);
                    tl.setBackgroundColor(LIGHT_BG);
                }
                return;
            }
            if (lightMode) applyLightSurface(v);
            boolean isSwitch = v instanceof android.widget.Switch || v instanceof androidx.appcompat.widget.SwitchCompat;

            // ═══════════════════════════════════════════════════════
            // dark / light / cyber paths
            // ═══════════════════════════════════════════════════════
            if (v instanceof TextView && !(v instanceof Button) && !v.getClass().getSimpleName().contains("Button")) {
                TextView tv = (TextView) v;
                String text = tv.getText().toString();
                
                float density = tv.getContext().getResources().getDisplayMetrics().scaledDensity;
                float sizeSp = tv.getTextSize() / (density > 0 ? density : 1f);
                
                boolean isServerName = tv.getId() == R.id.tv_title;
                boolean isHeader = (sizeSp > 26 || tv.getId() == R.id.tv_server_count);
                
                if (!preserveFonts && (isHeader || isServerName)) {
                    tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                    tv.setLetterSpacing(isServerName ? 0.02f : 0.2f);
                    // the server name is user content, so it keeps the casing the user typed
                    tv.setAllCaps(isCyber && !isServerName);
                    tv.setTextColor(lightMode ? LIGHT_TEXT : DARK_TEXT);
                    tv.setShadowLayer(0, 0, 0, 0);
                    if (!isServerName && isCyber && !lightMode && !text.isEmpty() && !text.startsWith("[") && text.length() < 25 && !text.contains("\n")) {
                        tv.setText("[ " + text.toUpperCase() + " ]");
                    }
                } else {
                    if (!preserveFonts) {
                        tv.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL);
                        tv.setLetterSpacing(0.06f);
                    }
                    
                    int current = tv.getTextColors().getDefaultColor();

                    if (lightMode) {
                        if (current == v.getContext().getColor(R.color.card_label)) {
                            tv.setTextColor(v.getContext().getColor(R.color.card_icon_light));
                        } else if (isOrange(current)) {
                            tv.setTextColor(LIGHT_ACCENT);
                        } else if (current == 0xFF888888 || current == 0xFF2A2A2A || current == 0xFF444444
                            || current == 0xFF555566 || current == 0xFF888899 || current == 0xFF8A8A9A || current == DARK_TEXT_SEC
                            || current == 0xFFAAAAAA || current == 0xFFB7AE9F || current == 0xFFBCBCC6) {
                            tv.setTextColor(LIGHT_TEXT_SEC);
                        } else if (current == Color.WHITE || current == 0xFFEEEEEE || current == 0xFFF0F0F0
                                   || current == DARK_TEXT || current == 0xFFDDDDDD || current == 0xFFBBBBCC
                                   || current == 0xFFE0E0E0 || current == 0xFFF2EFE9 || current == 0xFFE8E2D6
                                   || current == 0xFFCCCCCC || current == 0xFFF5F5F7 || current == 0xFFE0DEDB) {
                            tv.setTextColor(LIGHT_TEXT);
                        }
                    } else {
                        if (tv instanceof android.widget.EditText && tv.getCurrentHintTextColor() == 0xFF3A3A48) {
                            tv.setHintTextColor(0xFF9696A5);
                        }
                        if (current == 0xFF888888 || current == 0xFF2A2A2A || current == 0xFF444444) {
                            if (isCyber && !text.isEmpty() && !text.startsWith("//") && text.length() < 30 && !text.contains("\n")) {
                                tv.setText("// " + text.toUpperCase());
                            }
                        } else if (current == Color.WHITE || current == 0xFFEEEEEE || current == 0xFFF0F0F0) {
                            tv.setTextColor(0xFFDDDDDD);
                        }
                    }
                    tv.setShadowLayer(0, 0, 0, 0);
                }
            }

            if (isSwitch) {
                if (isLiquidGlass && v instanceof androidx.appcompat.widget.SwitchCompat) {
                    androidx.appcompat.widget.SwitchCompat sw = (androidx.appcompat.widget.SwitchCompat) v;
                    int[][] states = new int[][] {
                        new int[] { android.R.attr.state_checked },
                        new int[] { -android.R.attr.state_checked }
                    };
                    int[] thumbColors = new int[] {
                        0xFFB388FF, // dev_purple when checked
                        0xFFE0E0E0  // light gray when unchecked
                    };
                    int[] trackColors = new int[] {
                        0x88B388FF, // translucent purple when checked
                        0x44FFFFFF  // white glass when unchecked
                    };
                    sw.setThumbTintList(new android.content.res.ColorStateList(states, thumbColors));
                    sw.setTrackTintList(new android.content.res.ColorStateList(states, trackColors));
                }
            }

            if (isButton) {
                if (isLiquidGlass) {
                    v.setBackgroundResource(R.drawable.bg_glass_button);
                    v.setOnTouchListener((view, motionEvent) -> {
                        switch (motionEvent.getAction()) {
                            case android.view.MotionEvent.ACTION_DOWN:
                                view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(100).start();
                                break;
                            case android.view.MotionEvent.ACTION_UP:
                            case android.view.MotionEvent.ACTION_CANCEL:
                                view.animate().scaleX(1f).scaleY(1f).setDuration(100).start();
                                break;
                        }
                        return false;
                    });
                } else if (isCyber && !lightMode) {
                    v.setBackgroundResource(R.drawable.cyber_button_bg);
                }
                
                if (v instanceof TextView) {
                    TextView btv = (TextView) v;
                    if (!preserveFonts) btv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                    btv.setAllCaps(false);
                    btv.setShadowLayer(0, 0, 0, 0);
                    
                    int currentText = btv.getTextColors().getDefaultColor();
                    if (lightMode) {
                        if (currentText == Color.WHITE || currentText == 0xFFF0F0F0 || currentText == 0xFFEEEEEE || currentText == 0xFFDDDDDD || currentText == DARK_TEXT) {
                            btv.setTextColor(LIGHT_TEXT);
                        } else if (currentText == 0xFF8A8A9A || currentText == 0xFF888888) {
                            btv.setTextColor(LIGHT_TEXT_SEC);
                        }
                    } else if (isCyber) {
                        btv.setTextColor(Color.WHITE);
                    } else {
                        // danger and outline buttons keep their own text colour, the white
                        // wash swallowed them before
                        if (currentText != themeColor && currentText != 0xFFFF6A00
                                && !isRedishText(currentText) && !isOrange(currentText)) {
                            btv.setTextColor(Color.WHITE);
                        }
                    }
                }
            } // the button branch ends here
            if (v instanceof MaterialButton mb && v.getId() == R.id.fab_add) {
                // The floating action keeps its shadow over the scrolling list.
                mb.setTextColor(LIGHT_TEXT);
            } else if (v instanceof android.widget.ImageView image && (v.getId() == R.id.btn_back
                    || (image.getImageTintList() != null && image.getImageTintList().getDefaultColor()
                    == v.getContext().getColor(R.color.card_icon)))) {
                image.setColorFilter(v.getContext().getColor(lightMode ? R.color.card_icon_light : R.color.card_icon));
            } else if (!lightMode && (v instanceof ViewGroup || v instanceof android.widget.EditText)
                    && v.getBackground() != null
                    && v.getId() != android.R.id.content
                    && !(v instanceof android.widget.NumberPicker)
                    && !v.getClass().getSimpleName().equals("SwipeRefreshLayout")
                    && !v.getClass().getSimpleName().equals("RecyclerView")) {
                if (isLiquidGlass) {
                    try {
                        String idName = "";
                        if (v.getId() != android.view.View.NO_ID) {
                            idName = v.getResources().getResourceEntryName(v.getId());
                        }
                        boolean isFullScreen = v.getLayoutParams() != null && v.getLayoutParams().width == ViewGroup.LayoutParams.MATCH_PARENT && v.getLayoutParams().height == ViewGroup.LayoutParams.MATCH_PARENT;
                        
                        if (isFullScreen || "tabs".equals(idName) || v.getClass().getSimpleName().contains("Tab") 
                                || "app_top_bar".equals(idName) || "main_top_bar".equals(idName) || "main_bottom_bar".equals(idName)
                                || "card_players".equals(idName) || "top_bar_container".equals(idName) || "files_path_container".equals(idName) || idName.startsWith("layout_header")) {
                            // no glass panel on full screen roots and tab bars
                            if ("main_top_bar".equals(idName) || "app_top_bar".equals(idName) || "top_bar_container".equals(idName)) {
                                v.setBackgroundColor(Color.TRANSPARENT);
                            } else if (android.os.Build.VERSION.SDK_INT >= 21 && !idName.equals("card_players") && !idName.startsWith("layout_header")) {
                                v.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33000000));
                            } else {
                                v.setBackgroundColor(Color.TRANSPARENT);
                            }
                        } else {
                            if (v instanceof android.widget.EditText) {
                                ((android.widget.EditText) v).setHintTextColor(0x88FFFFFF);
                            }
                            int pL = v.getPaddingLeft(), pT = v.getPaddingTop(), pR = v.getPaddingRight(), pB = v.getPaddingBottom();
                            v.setBackgroundResource(R.drawable.bg_glass_panel);
                            v.setPadding(pL, pT, pR, pB);
                            
                            if (v instanceof androidx.cardview.widget.CardView) {
                                ((androidx.cardview.widget.CardView) v).setCardElevation(0f);
                                ((androidx.cardview.widget.CardView) v).setCardBackgroundColor(Color.TRANSPARENT);
                            }
                        }
                    } catch (Exception e) {}
                } else if (isCyber) {
                    v.setBackgroundResource(R.drawable.cell_cyber_bg);
                    v.setPadding(40, 40, 40, 40);
                }
            }
            if (lightMode && v instanceof TextView text) applyLightText(text);
        } catch (Exception ignored) {}
    }

    /** The chat composer swaps its drawable on focus and while sending. Preserve the progress layer. */
    public static void setComposerBackground(View view, int resource) {
        view.setBackgroundResource(resource);
        if (isLightMode(view.getContext())) styleComposer(view);
    }

    private static void styleComposer(View view) {
        if (view.getBackground() instanceof android.graphics.drawable.LayerDrawable layers
                && layers.getNumberOfLayers() > 0) {
            layers.mutate();
            if (layers.getDrawable(0) instanceof GradientDrawable shape)
                shape.setColor(view.getContext().getColor(R.color.card_inset_light));
        }
    }

    /** Values and warning labels also change after the user moves a slider. */
    public static int ramColor(Context context, int level, int normal) {
        int color = level >= 2 ? 0xFFFF6B6B : level == 1 ? 0xFFFFCC00 : normal;
        return isLightMode(context) ? readableColor(color, LIGHT_SURFACE) : color;
    }

    /** Match fields created from Java to the filled inputs in layouts. */
    public static void styleField(android.widget.EditText field) {
        android.content.Context context = field.getContext();
        field.setBackgroundResource(R.drawable.input_field);
        int padding = Math.round(14 * context.getResources().getDisplayMetrics().density);
        field.setPadding(padding, padding, padding, padding);
        if (isLightMode(context)) {
            applyLightSurface(field);
            field.setTextColor(LIGHT_TEXT);
            field.setHintTextColor(LIGHT_TEXT_SEC);
        }
    }

    public static void applyLightSurface(View view) {
        if (view.getId() == R.id.ll_input_pill || view.getId() == R.id.ll_ai_help_pill) {
            styleComposer(view);
            return;
        }
        if (view instanceof com.google.android.material.textfield.TextInputLayout input) {
            input.setBoxBackgroundColor(view.getContext().getColor(R.color.card_inset_light));
            return;
        }
        if (view instanceof MaterialButton button && view.getId() != R.id.fab_add) {
            button.setElevation(0f);
            button.setStateListAnimator(null);
            ColorStateList tint = button.getBackgroundTintList();
            if (tint != null && Color.alpha(tint.getDefaultColor()) == 255 && isDark(tint.getDefaultColor())) {
                button.setBackgroundTintList(ColorStateList.valueOf(0xFFEAEAEA));
                if (button.getStrokeWidth() > 0) button.setStrokeColor(ColorStateList.valueOf(LIGHT_BORDER));
                button.setTextColor(isRedishText(button.getCurrentTextColor()) ? 0xFFB22424 : LIGHT_TEXT);
                if (button.getIconTint() != null)
                    button.setIconTint(ColorStateList.valueOf(button.getCurrentTextColor()));
            }
            return;
        }
        if (view instanceof CardView card) {
            card.setCardBackgroundColor(LIGHT_SURFACE);
            return;
        }
        if (view.getId() == R.id.pb_ram && view instanceof android.widget.ProgressBar bar) {
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(LIGHT_BORDER));
            bar.setProgressTintList(ColorStateList.valueOf(view.getContext().getColor(R.color.card_icon_light)));
            return;
        }
        Drawable background = view.getBackground();
        if (background instanceof com.google.android.material.shape.MaterialShapeDrawable material
                && view instanceof ViewGroup && material.getFillColor() != null) {
            int color = material.getFillColor().getDefaultColor();
            if (Color.alpha(color) == 255 && isDark(color)) {
                material.mutate();
                material.setFillColor(ColorStateList.valueOf(lightFill(view, color, LIGHT_BG)));
            }
            return;
        }
        if (background instanceof ColorDrawable flat) {
            int color = flat.getColor();
            if (Color.alpha(color) != 255 || (!isDark(color)
                    && color != view.getContext().getColor(R.color.card_divider))) return;
            if (view.getClass() == View.class) {
                // Only hairline separators, not status dots or progress indicators.
                ViewGroup.LayoutParams lp = view.getLayoutParams();
                int line = Math.round(view.getResources().getDisplayMetrics().density);
                if (lp != null && ((lp.height > 0 && lp.height <= line)
                        || (lp.width > 0 && lp.width <= line))) {
                    view.setBackgroundColor(LIGHT_BORDER);
                }
            } else if (view instanceof ViewGroup || view instanceof TextView) {
                view.setBackgroundColor(lightFill(view, color, LIGHT_BG));
            }
            return;
        }
        if (!(background instanceof GradientDrawable shape) || shape.getColor() == null) return;
        int fill = shape.getColor().getDefaultColor();
        if (view.getId() == R.id.iv_server_icon && (fill == view.getContext().getColor(R.color.card_control)
                || fill == view.getContext().getColor(R.color.card_inset))) {
            view.setBackgroundTintList(ColorStateList.valueOf(view.getContext().getColor(R.color.card_inset_light)));
            return;
        }
        if (!(view instanceof ViewGroup || view instanceof TextView)) return;

        if (Color.alpha(fill) != 255 || !isDark(fill)) return;
        shape.mutate();
        shape.setColor(lightFill(view, fill, LIGHT_SURFACE));
        shape.setStroke(0, 0);
    }

    private static int lightFill(View v, int color, int fallback) {
        Context ctx = v.getContext();
        if (v instanceof android.widget.EditText || color == ctx.getColor(R.color.card_inset)
                || color == ctx.getColor(R.color.card_control)) return ctx.getColor(R.color.card_inset_light);
        if (color == ctx.getColor(R.color.card_surface)) return LIGHT_SURFACE;
        if (color == ctx.getColor(R.color.bg_void)) return LIGHT_BG;
        return fallback;
    }

    /** Resolve the actual surface. Buttons, badges and previews can have their own fill. */
    private static int textSurface(View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View parent ? parent : null) {
            Drawable bg = v.getBackground();
            ColorStateList colors = v.getBackgroundTintList();
            if (v instanceof CardView card) colors = card.getCardBackgroundColor();
            if (colors == null && bg instanceof GradientDrawable shape) colors = shape.getColor();
            if (colors == null && bg instanceof com.google.android.material.shape.MaterialShapeDrawable shape)
                colors = shape.getFillColor();
            int fill = colors != null ? colors.getColorForState(v.getDrawableState(), colors.getDefaultColor())
                    : bg instanceof ColorDrawable solid ? solid.getColor() : Color.TRANSPARENT;
            if (Color.alpha(fill) == 255) return fill;
            if (Color.alpha(fill) > 0) return ColorUtils.compositeColors(fill, LIGHT_BG);
        }
        return LIGHT_BG;
    }

    /** Keep status colors identifiable while raising contrast on light backgrounds. */
    private static int readableColor(int color, int background) {
        if (Color.alpha(color) == 0 || ColorUtils.calculateContrast(color, background) >= 4.5) return color;
        if (ColorUtils.calculateContrast(Color.BLACK, background) < 4.5) return Color.WHITE;
        int primary = LIGHT_TEXT;
        if (isOrange(color)) primary = LIGHT_ACCENT;
        else if (isRedishText(color) || color == 0xFFFF8A80 || color == 0xFFF87171) primary = 0xFFAE3029;
        else if (Color.red(color) > 210 && Color.green(color) > 140 && Color.blue(color) < 85) primary = 0xFF815300;
        else if (Color.green(color) - Color.red(color) > 75) primary = 0xFF166B41;
        else if (Color.blue(color) - Color.red(color) > 50) primary = 0xFF554299;
        else if (brightness(color) < 220) primary = 0xFF555561;
        if (ColorUtils.calculateContrast(primary, background) >= 4.5) return primary;
        return ColorUtils.calculateContrast(LIGHT_TEXT, background) >= 4.5 ? LIGHT_TEXT : Color.BLACK;
    }

    public static void applyLightText(TextView text) {
        int base = textSurface(text);
        int current = text.getCurrentTextColor();
        int ink = readableColor(current, base);
        if (ink != current) text.setTextColor(ink);
        if (text instanceof android.widget.EditText) {
            int hint = text.getCurrentHintTextColor();
            if (ColorUtils.calculateContrast(hint, base) < 4.5)
                text.setHintTextColor(readableColor(LIGHT_TEXT_SEC, base));
        }
        if (text instanceof MaterialButton button && button.getIconTint() != null
                && ColorUtils.calculateContrast(button.getIconTint().getDefaultColor(), base) < 3)
            button.setIconTint(ColorStateList.valueOf(ink));
        if (text.getCompoundDrawableTintList() != null
                && ColorUtils.calculateContrast(text.getCompoundDrawableTintList().getDefaultColor(), base) < 3)
            text.setCompoundDrawableTintList(ColorStateList.valueOf(text.getContext().getColor(R.color.card_icon_light)));
    }

    /** true for every orange this app actually uses. */
    private static boolean isOrange(int color) {
        return color == 0xFFFF6B00 || color == 0xFFFF6A00 || color == 0xFFCC5500
            || color == 0xFFFF8C38 || color == 0xFFE65100;
    }

    /** dark is anything under 50 brightness. */
    private static boolean isDark(int color) {
        return brightness(color) < 50;
    }

    /** red-ish button texts (danger buttons) survive the classic dark button pass. */
    private static boolean isRedishText(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return r > 150 && g < 110 && b < 110;
    }

    /** perceived brightness, 0 to 255. */
    private static int brightness(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return (int)(0.299 * r + 0.587 * g + 0.114 * b);
    }
}
