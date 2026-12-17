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
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.color.utilities.DynamicScheme;
import com.google.android.material.color.utilities.Hct;
import com.google.android.material.color.utilities.MaterialDynamicColors;
import com.google.android.material.color.utilities.SchemeTonalSpot;

import java.util.ArrayDeque;
import java.util.Deque;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

/**
 * material 3 theming for the "Material 3" developer option.
 *
 * sticks to the official android / material 3 advice:
 * - one complete M3 scheme (Theme.KodaNetwork.Material3) with every colour
 *   role, DayNight through values / values-night.
 * - the in-app theme mode (dark/light/auto) is honoured with the official
 *   overlays, applied via Theme.applyStyle.
 * - dynamic colour uses the official DynamicColors api, which re-themes
 *   every material component by itself.
 * - custom seed colours build a full scheme at runtime with google's
 *   material-color-utilities engine (SchemeTonalSpot), the same engine
 *   behind Material Theme Builder.
 * - screens that are not token-based yet go through a traversal pass that
 *   puts M3 roles and shapes on the legacy views, so every menu ends up
 *   looking right in M3.
 */
public class Material3ThemeHelper {
    private static final String TAG = "Material3ThemeHelper";

    /** the seed presets the developer options offer. */
    public static final int[] COLOR_PRESETS = {
            0xFF6750A4, // material purple
            0xFFB3261E, // ruby red
            0xFF006874, // ocean blue
            0xFF006C4C, // teal
            0xFF386A20, // forest green
            0xFF825500, // amber
            0xFFFF6B00, // kodahosting orange
            0xFF4A4458  // midnight slate
    };

    // ─── settings state ──────────────────────────────────────────

    public static boolean isM3Enabled(Context context) {
        if (context == null) return false;
        SharedPreferences prefs = App.getPrefs(context);
        return prefs != null && prefs.getBoolean("dev_material3_enabled", false);
    }

    /** "dynamic" takes the wallpaper colour, "custom" a preset seed. */
    public static String getColorMode(Context context) {
        if (context == null) return "dynamic";
        return App.getPrefs(context).getString("m3_color_mode", "dynamic");
    }

    public static int getCustomColor(Context context) {
        if (context == null) return 0xFFFF6B00;
        return App.getPrefs(context).getInt("m3_custom_color", 0xFFFF6B00);
    }

    // ─── theme plumbing (call before super.onCreate) ─────────────

    /**
     * puts the material 3 theme on the activity. has to run before
     * {@code super.onCreate}, otherwise {@code setContentView} gets the
     * old theme.
     */
    public static void applyTheme(Activity activity) {
        if (activity == null || !isM3Enabled(activity)) return;
        activity.setTheme(R.style.Theme_KodaNetwork_Material3);

        String mode = App.getPrefs(activity).getString("theme_mode", "dark");
        if ("light".equals(mode)) {
            activity.getTheme().applyStyle(R.style.ThemeOverlay_KodaNetwork_M3_Light, true);
        } else if ("dark".equals(mode)) {
            activity.getTheme().applyStyle(R.style.ThemeOverlay_KodaNetwork_M3_Dark, true);
        }

        if ("dynamic".equals(getColorMode(activity))) {
            com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(activity);
        }
    }

    // ─── color roles ─────────────────────────────────────────────

    /** every M3 role the styling engine touches. */
    public static final class Roles {
        public int primary, onPrimary, primaryContainer, onPrimaryContainer;
        public int secondary, onSecondary, secondaryContainer, onSecondaryContainer;
        public int tertiary, onTertiary, tertiaryContainer, onTertiaryContainer;
        public int error, onError, errorContainer, onErrorContainer;
        public int background, onBackground;
        public int surface, onSurface, surfaceVariant, onSurfaceVariant;
        public int surfaceDim, surfaceBright;
        public int surfaceContainerLowest, surfaceContainerLow, surfaceContainer;
        public int surfaceContainerHigh, surfaceContainerHighest;
        public int outline, outlineVariant;
        public int inverseSurface, inverseOnSurface, inversePrimary;
        public boolean dark;
    }

    /**
     * picks the active color roles. dynamic color or the default koda
     * scheme reads them straight from the (already themed) activity
     * theme; a custom seed gets a whole scheme generated by google's
     * SchemeTonalSpot engine.
     */
    // The custom seed palette uses Material 1.12's bundled color utilities. Recheck when changing Material.
    @android.annotation.SuppressLint("RestrictedApi")
    public static Roles resolveRoles(Context context) {
        Roles r = new Roles();
        r.dark = !ThemeHelper.isLightMode(context);
        if ("custom".equals(getColorMode(context))) {
            int seed = getCustomColor(context);
            DynamicScheme scheme = new SchemeTonalSpot(Hct.fromInt(seed), r.dark, 0.0);
            MaterialDynamicColors mdc = new MaterialDynamicColors();
            r.primary = mdc.primary().getArgb(scheme);
            r.onPrimary = mdc.onPrimary().getArgb(scheme);
            r.primaryContainer = mdc.primaryContainer().getArgb(scheme);
            r.onPrimaryContainer = mdc.onPrimaryContainer().getArgb(scheme);
            r.secondary = mdc.secondary().getArgb(scheme);
            r.onSecondary = mdc.onSecondary().getArgb(scheme);
            r.secondaryContainer = mdc.secondaryContainer().getArgb(scheme);
            r.onSecondaryContainer = mdc.onSecondaryContainer().getArgb(scheme);
            r.tertiary = mdc.tertiary().getArgb(scheme);
            r.onTertiary = mdc.onTertiary().getArgb(scheme);
            r.tertiaryContainer = mdc.tertiaryContainer().getArgb(scheme);
            r.onTertiaryContainer = mdc.onTertiaryContainer().getArgb(scheme);
            r.error = mdc.error().getArgb(scheme);
            r.onError = mdc.onError().getArgb(scheme);
            r.errorContainer = mdc.errorContainer().getArgb(scheme);
            r.onErrorContainer = mdc.onErrorContainer().getArgb(scheme);
            r.inversePrimary = mdc.inversePrimary().getArgb(scheme);
        } else {
            // the theme attrs already carry the koda scheme, or the dynamic
            // one when DynamicColors was applied.
            r.primary = attr(context, com.google.android.material.R.attr.colorPrimary, r.dark ? 0xFFFFB693 : 0xFF8D4D2D);
            r.onPrimary = attr(context, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE);
            r.primaryContainer = attr(context, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFFFDBCC);
            r.onPrimaryContainer = attr(context, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF351000);
            r.secondary = attr(context, com.google.android.material.R.attr.colorSecondary, 0xFF765749);
            r.onSecondary = attr(context, com.google.android.material.R.attr.colorOnSecondary, Color.WHITE);
            r.secondaryContainer = attr(context, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFFFDBCC);
            r.onSecondaryContainer = attr(context, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF2C160B);
            r.tertiary = attr(context, com.google.android.material.R.attr.colorTertiary, 0xFF655F31);
            r.onTertiary = attr(context, com.google.android.material.R.attr.colorOnTertiary, Color.WHITE);
            r.tertiaryContainer = attr(context, com.google.android.material.R.attr.colorTertiaryContainer, 0xFFEDE4A9);
            r.onTertiaryContainer = attr(context, com.google.android.material.R.attr.colorOnTertiaryContainer, 0xFF201C00);
            r.error = attr(context, com.google.android.material.R.attr.colorError, 0xFFBA1A1A);
            r.onError = attr(context, com.google.android.material.R.attr.colorOnError, Color.WHITE);
            r.errorContainer = attr(context, com.google.android.material.R.attr.colorErrorContainer, 0xFFFFDAD6);
            r.onErrorContainer = attr(context, com.google.android.material.R.attr.colorOnErrorContainer, 0xFF410002);
            r.inversePrimary = attr(context, com.google.android.material.R.attr.colorPrimaryInverse, r.dark ? 0xFF8D4D2D : 0xFFFFB693);
        }
        // Keep the hierarchy of surfaces independent of the accent seed and wallpaper.
        // An explicitly installed extension palette may still supply its own card color.
        r.background = context.getColor(r.dark ? R.color.m3_dark_background : R.color.m3_light_background);
        r.onBackground = context.getColor(r.dark ? R.color.m3_dark_onBackground : R.color.m3_light_onBackground);
        r.surface = context.getColor(r.dark ? R.color.m3_dark_surface : R.color.m3_light_surface);
        r.onSurface = context.getColor(r.dark ? R.color.m3_dark_onSurface : R.color.m3_light_onSurface);
        r.surfaceVariant = context.getColor(r.dark ? R.color.m3_dark_surfaceVariant : R.color.m3_light_surfaceVariant);
        r.onSurfaceVariant = context.getColor(r.dark ? R.color.m3_dark_onSurfaceVariant : R.color.m3_light_onSurfaceVariant);
        r.outline = context.getColor(r.dark ? R.color.m3_dark_outline : R.color.m3_light_outline);
        r.outlineVariant = context.getColor(r.dark ? R.color.m3_dark_outlineVariant : R.color.m3_light_outlineVariant);
        r.inverseSurface = context.getColor(r.dark ? R.color.m3_dark_inverseSurface : R.color.m3_light_inverseSurface);
        r.inverseOnSurface = context.getColor(r.dark ? R.color.m3_dark_inverseOnSurface : R.color.m3_light_inverseOnSurface);
        r.surfaceDim = context.getColor(r.dark ? R.color.m3_dark_surfaceDim : R.color.m3_light_surfaceDim);
        r.surfaceBright = context.getColor(r.dark ? R.color.m3_dark_surfaceBright : R.color.m3_light_surfaceBright);
        r.surfaceContainerLowest = context.getColor(r.dark ? R.color.m3_dark_surfaceContainerLowest : R.color.m3_light_surfaceContainerLowest);
        r.surfaceContainerLow = context.getColor(r.dark ? R.color.m3_dark_surfaceContainerLow : R.color.m3_light_surfaceContainerLow);
        r.surfaceContainer = context.getColor(r.dark ? R.color.m3_dark_surfaceContainer : R.color.m3_light_surfaceContainer);
        r.surfaceContainerHigh = context.getColor(r.dark ? R.color.m3_dark_surfaceContainerHigh : R.color.m3_light_surfaceContainerHigh);
        r.surfaceContainerHighest = context.getColor(r.dark ? R.color.m3_dark_surfaceContainerHighest : R.color.m3_light_surfaceContainerHighest);
        applyExtensionTheme(context, r);
        return r;
    }

    /**
     * extensions can bring whole themes (contributes.themes[].colors): role
     * colours that override the generated scheme, so the styling engine ends
     * up painting with the extension's palette.
     */
    private static void applyExtensionTheme(Context context, Roles r) {
        try {
            java.util.Map<String, Integer> colors =
                    eu.kodanetwork.mchost.extension.ExtensionThemes.activeColors(context);
            if (colors.isEmpty()) return;

            Integer primary = colors.get("primary");
            if (primary != null) {
                r.primary = primary;
                r.onPrimary = contrast(primary);
                r.inversePrimary = primary;
                r.primaryContainer = primary;
                r.onPrimaryContainer = contrast(primary);
            }
            Integer surface = colors.get("surface");
            if (surface != null) {
                r.surface = surface;
                r.background = surface;
                r.surfaceDim = surface;
                r.surfaceContainerLowest = surface;
                r.surfaceContainerLow = surface;
            }
            Integer card = colors.get("card");
            if (card != null) {
                r.surfaceContainer = card;
                r.surfaceContainerHigh = card;
                r.surfaceContainerHighest = card;
                r.surfaceVariant = card;
                r.surfaceBright = card;
            }
            Integer text = colors.get("text");
            if (text != null) {
                r.onSurface = text;
                r.onBackground = text;
            }
            Integer textDim = colors.get("text_dim");
            if (textDim != null) {
                r.onSurfaceVariant = textDim;
                r.outline = textDim;
                r.outlineVariant = textDim;
                r.inverseOnSurface = textDim;
            }
            Integer outline = colors.get("outline");
            if (outline != null) {
                r.outline = outline;
                r.outlineVariant = outline;
            }
            Integer online = colors.get("online");
            if (online != null) {
                r.tertiary = online;
                r.onTertiary = contrast(online);
                r.tertiaryContainer = online;
                r.onTertiaryContainer = contrast(online);
            }
            Integer error = colors.get("error");
            if (error != null) {
                r.error = error;
                r.onError = contrast(error);
            }
        } catch (Throwable ignored) {
        }
    }

    /** black or white, whichever stays readable on that colour. */
    private static int contrast(int color) {
        return androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.5 ? 0xFF000000 : 0xFFFFFFFF;
    }

    private static int attr(Context context, int attr, int fallback) {
        try {
            return MaterialColors.getColor(context, attr, fallback);
        } catch (Exception e) {
            return fallback;
        }
    }

    // ─── styling engine (delegated from ThemeHelper) ─────────────

    /**
     * styles an activity that is already laid out. comes in through
     * {@link ThemeHelper#apply(Activity)}, which delegates here whenever the
     * M3 developer option is on.
     */
    public static void apply(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        ThemeHelper.onUiThread(() -> {
            try {
                Roles roles = resolveRoles(activity);
                View root = activity.findViewById(android.R.id.content);
                if (root != null) root.setBackgroundColor(roles.surface);
                styleTree(root, roles);
                applySystemBars(activity, roles);
            } catch (Throwable t) {
                Log.e(TAG, "M3 styling failed", t);
            }
        });
    }

    /** styles dialogs and bottom sheets that open while M3 is on. */
    public static void apply(Dialog dialog) {
        if (dialog == null || !dialog.isShowing()) return;
        ThemeHelper.onUiThread(() -> {
            try {
                Roles roles = resolveRoles(dialog.getContext());
                if (dialog.getWindow() != null
                        && !(dialog instanceof com.google.android.material.bottomsheet.BottomSheetDialog)) {
                    dialog.getWindow().setBackgroundDrawable(new ColorDrawable(roles.surfaceContainerHigh));
                }
                View root = SheetFix.content(dialog);
                if (root != null) styleTree(root, roles);
                SheetFix.syncSurface(dialog);
            } catch (Throwable ignored) {}
        });
    }

    /** styles a subtree, adapter items and bottom sheet content mostly. */
    public static void styleTree(View root, Roles roles) {
        if (root == null) return;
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
            if (!"M3".equals(tag)) {
                v.setTag(R.id.tag_themed, "M3");
                try {
                    styleView(v, roles);
                    if (!roles.dark && v instanceof TextView text) ThemeHelper.applyLightText(text);
                } catch (Exception ignored) {}
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
            }
        }
    }

    private static void applySystemBars(Activity activity, Roles roles) {
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            activity.getWindow().setStatusBarColor(roles.surface);
            activity.getWindow().setNavigationBarColor(Color.TRANSPARENT);
            androidx.core.view.WindowInsetsControllerCompat controller =
                    androidx.core.view.WindowCompat.getInsetsController(activity.getWindow(), activity.getWindow().getDecorView());
            if (controller != null) {
                controller.setAppearanceLightStatusBars(!roles.dark);
                controller.setAppearanceLightNavigationBars(!roles.dark);
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                activity.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
    }

    private static float dp(View v, float dp) {
        return dp * v.getResources().getDisplayMetrics().density;
    }

    private static boolean isOrange(int c) {
        return c == 0xFFFF6B00 || c == 0xFFFF6A00 || c == 0xFFFF8C38
                || c == 0xFFCC5500 || c == 0xFFE65100;
    }

    private static boolean isRedish(int c) {
        if (isOrange(c)) return false;
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return r > 150 && g < 110 && b < 110;
    }

    /** Dynamic and extension palettes may provide light foregrounds on light containers. */
    private static int toolColor(Roles roles, int requested, int alternate, double minimum) {
        int surface = roles.surfaceContainer | 0xFF000000;
        if (androidx.core.graphics.ColorUtils.calculateContrast(requested, surface) >= minimum) return requested;
        if (androidx.core.graphics.ColorUtils.calculateContrast(alternate, surface) >= minimum) return alternate;
        return androidx.core.graphics.ColorUtils.calculateContrast(Color.BLACK, surface) >= 4.5
                ? Color.BLACK : Color.WHITE;
    }

    private static void styleView(View v, Roles roles) {
        if (v instanceof com.google.android.material.textfield.TextInputLayout input) {
            input.setBoxBackgroundColor(roles.surfaceContainerHighest);
            return;
        }
        boolean isButton = (v instanceof Button || v instanceof MaterialButton)
                && !(v instanceof CompoundButton);

        // ── text ──────────────────────────────────────────────
        if (v instanceof TextView && !isButton) {
            if (v.getBackground() instanceof GradientDrawable shape && shape.getColor() != null
                    && shape.getColor().getDefaultColor() == v.getContext().getColor(R.color.card_surface)) {
                shape.mutate();
                shape.setColor(roles.surfaceContainerHigh);
            }
            TextView tv = (TextView) v;
            if (v instanceof EditText) {
                // M3 filled text field, the bowl is surfaceContainerHighest.
                ((EditText) v).setTextColor(roles.onSurface);
                ((EditText) v).setHintTextColor(roles.onSurfaceVariant);
                if (v instanceof com.google.android.material.textfield.TextInputEditText) return;
                if (v.getId() == R.id.et_editor) return;
                GradientDrawable field = new GradientDrawable();
                field.setColor(roles.surfaceContainerHighest);
                field.setCornerRadii(new float[]{dp(v,4), dp(v,4), dp(v,4), dp(v,4), 0, 0, 0, 0});
                v.setBackground(field);
            } else {
                // first undo the legacy type treatment, then the M3 colours go on.
                tv.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                tv.setAllCaps(false);
                tv.setLetterSpacing(0f);
                tv.setShadowLayer(0, 0, 0, 0);

                float sp = tv.getTextSize() / (tv.getResources().getDisplayMetrics().scaledDensity > 0
                        ? tv.getResources().getDisplayMetrics().scaledDensity : 1f);
                boolean header = sp > 22;
                int cur = tv.getTextColors().getDefaultColor();
                if (v.getId() == R.id.tool_row_title || v.getId() == R.id.tool_usage) {
                    tv.setTextColor(toolColor(roles, roles.onSurface, roles.onSurfaceVariant, 4.5));
                } else if (v.getId() == R.id.tool_row_danger) {
                    tv.setTextColor(toolColor(roles, roles.error, 0xFFAA231E, 4.5));
                } else if (cur == roles.primary || cur == roles.onSurface
                        || cur == roles.onSurfaceVariant || cur == roles.error
                        || cur == roles.primaryContainer || cur == roles.onPrimary
                        || cur == roles.onPrimaryContainer || cur == roles.tertiary) {
                    // already a resolved M3 token (token-based layout or an
                    // earlier engine pass), leave it alone
                } else if (isOrange(cur)) {
                    tv.setTextColor(roles.primary);
                } else if (isRedish(cur)) {
                    tv.setTextColor(roles.error);
                } else if (header) {
                    tv.setTextColor(roles.onSurface);
                } else if (cur == Color.WHITE || cur == 0xFFF0F0F0 || cur == 0xFFEEEEEE
                        || cur == 0xFFDDDDDD || cur == 0xFFBBBBCC || cur == 0xFFE6E6FA) {
                    tv.setTextColor(roles.onSurface);
                } else {
                    // greyish secondary colours from the old designs
                    tv.setTextColor(roles.onSurfaceVariant);
                }
            }
        }

        // ── buttons: M3 filled / text / error variants ────────
        if (isButton) {
            if (v instanceof MaterialButton) {
                MaterialButton mb = (MaterialButton) v;
                int tint = mb.getBackgroundTintList() != null
                        ? mb.getBackgroundTintList().getDefaultColor() : 0;
                mb.setStateListAnimator(null);
                mb.setElevation(0f);
                mb.setStrokeWidth(0);
                mb.setCornerRadius((int) dp(v, 20)); // M3 wants it fully rounded
                mb.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                mb.setAllCaps(false);
                if (isRedish(tint)) {
                    mb.setBackgroundTintList(ColorStateList.valueOf(roles.error));
                    mb.setTextColor(roles.onError);
                    if (mb.getIconTint() != null) mb.setIconTint(ColorStateList.valueOf(roles.onError));
                } else if (tint == v.getContext().getColor(R.color.card_control)
                        || tint == roles.surfaceContainerHigh || tint == roles.surfaceContainerHighest) {
                    mb.setBackgroundTintList(ColorStateList.valueOf(roles.surfaceContainerHighest));
                    mb.setTextColor(roles.onSurface);
                    if (mb.getIconTint() != null) mb.setIconTint(ColorStateList.valueOf(roles.onSurface));
                } else if (tint == Color.TRANSPARENT) {
                    // a transparent legacy button is an M3 text button.
                    mb.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
                    mb.setTextColor(roles.primary);
                    if (mb.getIconTint() != null) mb.setIconTint(ColorStateList.valueOf(roles.primary));
                } else {
                    mb.setBackgroundTintList(ColorStateList.valueOf(roles.primary));
                    mb.setTextColor(roles.onPrimary);
                    if (mb.getIconTint() != null) mb.setIconTint(ColorStateList.valueOf(roles.onPrimary));
                }
            } else {
                Button b = (Button) v;
                int cur = b.getTextColors().getDefaultColor();
                boolean destructive = isRedish(b.getBackgroundTintList() != null
                        ? b.getBackgroundTintList().getDefaultColor() : 0) || isRedish(cur);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(destructive ? roles.error : roles.primary);
                bg.setCornerRadius(dp(v, 20));
                b.setBackground(bg);
                b.setTextColor(destructive ? roles.onError : roles.onPrimary);
                b.setAllCaps(false);
                b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                b.setPadding(b.getPaddingLeft(), b.getPaddingTop(), b.getPaddingRight(), b.getPaddingBottom());
            }
        }

        // ── switches: M3 switch colors ────────────────────────
        if (v instanceof SwitchCompat) {
            SwitchCompat sw = (SwitchCompat) v;
            int[][] states = {{android.R.attr.state_checked}, {-android.R.attr.state_checked}};
            sw.setThumbTintList(new ColorStateList(states,
                    new int[]{roles.onPrimary, roles.outline}));
            sw.setTrackTintList(new ColorStateList(states,
                    new int[]{roles.primary, roles.surfaceContainerHighest}));
        } else if (v instanceof com.google.android.material.materialswitch.MaterialSwitch) {
            com.google.android.material.materialswitch.MaterialSwitch ms =
                    (com.google.android.material.materialswitch.MaterialSwitch) v;
            int[][] states = {{android.R.attr.state_checked}, {-android.R.attr.state_checked}};
            ms.setThumbTintList(new ColorStateList(states,
                    new int[]{roles.onPrimary, roles.outline}));
            ms.setTrackTintList(new ColorStateList(states,
                    new int[]{roles.primary, roles.surfaceContainerHighest}));
            ms.setTrackDecorationTintList(new ColorStateList(states,
                    new int[]{roles.onPrimaryContainer, roles.surfaceContainerHighest}));
        }

        // ── cards: M3 filled card ─────────────────────────────
        if (v instanceof androidx.cardview.widget.CardView) {
            androidx.cardview.widget.CardView card = (androidx.cardview.widget.CardView) v;
            card.setCardBackgroundColor(roles.surfaceContainer);
            card.setRadius(dp(v, 12));
            card.setCardElevation(0f);
        }

        // ── legacy colored surfaces ───────────────────────────
        if (v instanceof ViewGroup
                && !(v instanceof androidx.cardview.widget.CardView)
                && v.getBackground() != null
                && v.getId() != android.R.id.content) {
            String cls = v.getClass().getSimpleName();
            if (cls.contains("RecyclerView") || cls.contains("Scroll")
                    || cls.contains("Pager") || cls.contains("Coordinator")) return;
            android.graphics.drawable.Drawable bg = v.getBackground();
            if (bg instanceof RippleDrawable) return; // M3 ripples stay as they are
            if (bg instanceof ColorDrawable) {
                int c = ((ColorDrawable) bg).getColor();
                if (c == Color.TRANSPARENT) return;
                v.setBackgroundColor(roles.surfaceContainer);
            } else if (bg instanceof GradientDrawable) {
                GradientDrawable gd = (GradientDrawable) bg.mutate();
                gd.setColor(roles.surfaceContainer);
                gd.setStroke(0, Color.TRANSPARENT);
            }
        }

        // ── back arrows and friends ──────────────────────────────────
        if (v instanceof android.widget.ImageView
                && (v.getId() == R.id.tool_help || v.getId() == R.id.tool_row_icon)) {
            boolean danger = v.getParent() instanceof View
                    && ((View) v.getParent()).findViewById(R.id.tool_row_danger) != null;
            ((android.widget.ImageView) v).setColorFilter(danger
                    ? toolColor(roles, roles.error, 0xFFAA231E, 3.0)
                    : toolColor(roles, roles.onSurfaceVariant, roles.onSurface, 3.0));
        }
        if (v instanceof ImageButton image && (v.getId() == R.id.btn_back || v.getId() == R.id.btn_import_screen_back
                || (image.getImageTintList() != null
                && image.getImageTintList().getDefaultColor() == v.getContext().getColor(R.color.card_icon)))) {
            ((ImageButton) v).setColorFilter(roles.onSurfaceVariant);
        }
    }
}
