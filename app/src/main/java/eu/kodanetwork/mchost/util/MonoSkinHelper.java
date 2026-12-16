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
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

/**
 * the mono skin: a plain sheet, black ink, one hairline and no colour except the
 * status dots. sits behind `dev_mono_skin_enabled`, off by default, and it is
 * mutually exclusive with the notion/apple skins and with sleek/terminal/m3.
 *
 * the painter is deliberately calm: it only changes colour, radius, weight and
 * motion, never the layout. it borrows the dna of the other dev skins, but the
 * silhouette is closer to a modern chat app than to notion or ios.
 */
public class MonoSkinHelper {

    public static final String PREF_ENABLED = "dev_mono_skin_enabled";
    private static final String PREF_INTRO = "mono_skin_intro_pending";

    /** activities that were explicitly switched to mono, so ThemeHelper can step aside. */
    private static final WeakHashMap<Context, Boolean> HOSTS = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> PRESS = new WeakHashMap<>();

    public static boolean isMonoEnabled(Context ctx) {
        if (ctx == null) return false;
        android.content.SharedPreferences prefs = App.getPrefs(ctx);
        if (prefs == null) return false;
        // the other experimental skins own the same tree, so only one may paint it
        if (prefs.getBoolean("dev_notion_skin_enabled", false)
                || prefs.getBoolean("dev_apple_skin_enabled", false)
                || prefs.getBoolean("dev_sleek_enabled", false)
                || prefs.getBoolean("dev_terminal_enabled", false)
                || prefs.getBoolean("dev_material3_enabled", false)) {
            return false;
        }
        return prefs.getBoolean(PREF_ENABLED, false);
    }

    /** true for the activities that opted into mono. ThemeHelper must not repaint those. */
    public static boolean isMonoHost(Context ctx) {
        return ctx != null && HOSTS.containsKey(unwrap(ctx));
    }

    public static void markIntroPending(Context ctx) {
        if (ctx == null) return;
        App.getPrefs(ctx).edit().putBoolean(PREF_INTRO, true).apply();
    }

    // ─── theme plumbing, has to run before super.onCreate ─────────────

    public static void applyTheme(Activity activity) {
        if (activity == null || !isMonoEnabled(activity)) return;
        HOSTS.put(activity, Boolean.TRUE);
        Palette p = palette(activity);
        activity.setTheme(R.style.Theme_KodaNetwork_Mono);
        activity.getTheme().applyStyle(
                p.dark ? R.style.ThemeOverlay_KodaNetwork_Mono_Dark
                        : R.style.ThemeOverlay_KodaNetwork_Mono_Light, true);
        if (activity.getWindow() == null) return;
        activity.getWindow().setStatusBarColor(p.canvas);
        activity.getWindow().setNavigationBarColor(p.canvas);
        if (Build.VERSION.SDK_INT >= 29) {
            activity.getWindow().setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                activity.getWindow(), activity.getWindow().getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(!p.dark);
            controller.setAppearanceLightNavigationBars(!p.dark);
        }
    }

    // ─── the view tree pass, has to run after setContentView ──────────

    public static void apply(Activity activity) {
        if (activity == null || !isMonoEnabled(activity)) return;
        HOSTS.put(activity, Boolean.TRUE);
        View root = activity.findViewById(android.R.id.content);
        if (root == null) return;
        applyToView(activity, root);
        if (!maybePlayIntro(activity, root)) {
            enterAnimation(activity, root);
        }
    }

    /** paint-only pass, for onResume and for rows that are rebuilt later. */
    public static void repaint(Activity activity) {
        if (activity == null || !isMonoEnabled(activity)) return;
        HOSTS.put(activity, Boolean.TRUE);
        View root = activity.findViewById(android.R.id.content);
        if (root != null) applyToView(activity, root);
    }

    /** also usable for dialogs and recycler rows that are inflated later. */
    public static void applyToView(Context ctx, View root) {
        if (ctx == null || root == null || !isMonoEnabled(ctx)) return;
        String rootId = idName(root);
        boolean surface = root instanceof androidx.cardview.widget.CardView
                || isCard(rootId) || rootId.contains("sheet") || rootId.contains("dialog");
        applyToView(ctx, root, surface);
    }

    public static void applyToView(Context ctx, View root, boolean surface) {
        if (ctx == null || root == null || !isMonoEnabled(ctx)) return;
        Palette p = palette(ctx);
        Typeface sans = ResourcesCompat.getFont(ctx, R.font.golos_text);
        if (sans == null) sans = Typeface.SANS_SERIF;
        paint(ctx, p, sans, root, surface);
    }

    /** a dialog/sheet is a raised surface: inner containers use the card colour, not black. */
    public static void applyToDialog(Context ctx, View root) {
        applyToView(ctx, root, true);
    }

    /** paint a bottom sheet after show(), including its window bars. */
    public static void applyToSheet(Context ctx, android.app.Dialog sheet) {
        if (sheet == null || ctx == null || !isMonoEnabled(ctx)) return;
        View root = sheet.findViewById(android.R.id.content);
        if (root != null) {
            applyToView(ctx, root, true);
            ButtonMetrics.trim(root, ctx.getResources().getDisplayMetrics().density);
        }
        if (sheet.getWindow() != null) {
            Palette p = palette(ctx);
            sheet.getWindow().setStatusBarColor(p.canvas);
            sheet.getWindow().setNavigationBarColor(p.canvas);
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                    sheet.getWindow(), sheet.getWindow().getDecorView());
            if (controller != null) {
                controller.setAppearanceLightStatusBars(!p.dark);
                controller.setAppearanceLightNavigationBars(!p.dark);
            }
        }
    }

    private static void paint(Context ctx, Palette p, Typeface sans, View root, boolean surface) {
        int base = surface ? p.card : p.canvas;
        ArrayDeque<View> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        ArrayDeque<Boolean> monoZones = new ArrayDeque<>();
        queue.add(root);
        depths.add(0);
        monoZones.add(isMonoZone(idName(root)));
        int visited = 0;

        while (!queue.isEmpty() && visited < 1600) {
            View v = queue.poll();
            Integer depthBox = depths.poll();
            Boolean zoneBox = monoZones.poll();
            int depth = depthBox == null ? 0 : depthBox;
            boolean monoZone = zoneBox != null && zoneBox;
            visited++;

            String id = idName(v);
            boolean chrome = isChrome(id);
            boolean hairline = isHairline(ctx, v, id);

            if (isPageSurface(id)) {
                setSolidBackground(v, base);
            } else if (chrome) {
                setSolidBackground(v, surface ? base : p.chrome);
            } else if (id.contains("status_line")) {
                // the dot badge already carries the state; no second colour strip on the card
                v.setBackground(null);
                v.setBackgroundTintList(null);
            } else if (hairline) {
                setSolidBackground(v, p.line);
            } else if (v instanceof MaterialCardView) {
                MaterialCardView card = (MaterialCardView) v;
                card.setCardBackgroundColor(p.card);
                card.setRadius(dp(ctx, 14));
                card.setStrokeWidth(0);
                card.setCardElevation(0f);
                card.setRippleColor(ColorStateList.valueOf(0x00000000));
            } else if (v instanceof androidx.cardview.widget.CardView) {
                // no outline: the raised fill alone separates a card from the canvas
                androidx.cardview.widget.CardView card = (androidx.cardview.widget.CardView) v;
                card.setCardBackgroundColor(p.card);
                card.setRadius(dp(ctx, 14));
                card.setCardElevation(0f);
                card.setMaxCardElevation(0f);
            } else if (isCard(id)) {
                v.setBackgroundTintList(null);
                paintCardBackground(ctx, v, p);
            } else if (depth == 0) {
                setSolidBackground(v, base);
            } else if (id.equals("status_pill")) {
                // the badge is just a dot and a label, no second pill around it
                v.setBackground(null);
                v.setBackgroundTintList(null);
            } else if (isPillTrack(ctx, v, id)) {
                v.setBackgroundTintList(null);
                tintShape(ctx, v, p.track, 999f, 0, 0);
            } else if (id.startsWith("pill_")) {
                v.setBackgroundTintList(null);
                tintShape(ctx, v, p.pill, 999f, 0, 0);
            } else if (isChip(id)) {
                v.setBackgroundTintList(null);
                int current = backgroundColour(v);
                if (!isSemantic(current)) {
                    tintShape(ctx, v, p.fill, 999f, dp(ctx, 1), p.line);
                }
            } else if (surface && id.startsWith("container_")) {
                // inner cards of a sheet, e.g. the player-list blocks
                v.setBackgroundTintList(null);
                tintShape(ctx, v, p.fill, 14f, 0, 0);
            } else if (surface && v instanceof ViewGroup
                    && v.getBackground() instanceof GradientDrawable
                    && !isSemantic(backgroundColour(v))) {
                // every rounded panel inside a sheet (stats grid, inventory slots, rows)
                v.setBackgroundTintList(null);
                tintWrapped(v.getBackground(), p.fill, 0, 0, 0);
            } else if (v instanceof ViewGroup && isWarmPanel(backgroundColour(v))) {
                // the classic theme's brown boxes (console input, inner rows) turn neutral
                v.setBackgroundTintList(null);
                tintShape(ctx, v, p.fill, 0f, 0, 0);
            } else if (depth == 1 && root.getId() != R.id.tool_sheet) {
                setSolidBackground(v, base);
            }

            if (chrome) {
                v.setElevation(0f);
            }

            if (v instanceof EditText) {
                EditText et = (EditText) v;
                et.setTextColor(p.text);
                et.setHintTextColor(p.textFaint);
                tintShape(ctx, et, p.surface, 10f, dp(ctx, 1), p.line);
            }

            if (v instanceof TextView) {
                int bgColour = backgroundColour(v);
                boolean inverseChip = bgColour == p.accent || looksLikeBrand(bgColour);
                paintText(p, sans, (TextView) v, monoZone, id);
                // small orange badges (BETA, counts) become an inverse mono chip
                if (inverseChip) {
                    tintShape(ctx, v, p.accent, 999f, 0, 0);
                    ((TextView) v).setTextColor(p.onAccent);
                }
            }

            if (v instanceof SwitchCompat) {
                paintSwitch(ctx, (SwitchCompat) v, p);
            } else if (v instanceof android.widget.Switch) {
                paintLegacySwitch(ctx, (android.widget.Switch) v, p);
            } else if (v instanceof CompoundButton) {
                ((CompoundButton) v).setButtonTintList(new ColorStateList(
                        new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                        new int[]{p.accent, p.textFaint}));
            }

            if (v instanceof ProgressBar) {
                paintProgress((ProgressBar) v, p);
            }

            if (v instanceof TabLayout) {
                TabLayout tabs = (TabLayout) v;
                tabs.setSelectedTabIndicatorColor(p.text);
                tabs.setSelectedTabIndicatorHeight(dp(ctx, 2));
                tabs.setTabTextColors(p.textMuted, p.text);
                tabs.setTabRippleColor(ColorStateList.valueOf(0x00000000));
                tabs.setBackgroundColor(p.canvas);
            }

            if (v instanceof ImageButton) {
                paintIcon((ImageButton) v, p, id);
            } else if (v instanceof ImageView && v.getId() == R.id.tool_row_icon) {
                boolean danger = v.getParent() instanceof View
                        && ((View) v.getParent()).findViewById(R.id.tool_row_danger) != null;
                ((ImageView) v).setColorFilter(danger ? p.error : p.text);
            } else if (v instanceof ImageView && id.contains("share")) {
                ((ImageView) v).setColorFilter(linkColour(p), PorterDuff.Mode.SRC_IN);
            }

            if (v instanceof MaterialButton) {
                paintButton(ctx, p, sans, (MaterialButton) v);
            } else if (v instanceof FloatingActionButton) {
                paintFab(p, (FloatingActionButton) v);
            } else if (v instanceof Button && !(v instanceof CompoundButton)) {
                // switches/checkboxes are Buttons too, they must not get a button fill
                paintPlainButton(ctx, p, sans, (Button) v);
            }

            installMonoPress(v);

            if (v instanceof ViewGroup && !(v instanceof TabLayout)) {
                ViewGroup group = (ViewGroup) v;
                boolean childZone = monoZone || isMonoZone(id);
                for (int i = 0; i < group.getChildCount(); i++) {
                    queue.add(group.getChildAt(i));
                    depths.add(depth + 1);
                    monoZones.add(childZone);
                }
            }
        }
    }

    // ─── text ────────────────────────────────────────────────────────

    private static void paintText(Palette p, Typeface sans, TextView tv, boolean monoZone, String id) {
        int current = tv.getCurrentTextColor();
        boolean brand = looksLikeBrand(current);
        int out;
        if (current == p.text || current == p.textMuted || current == p.textFaint) {
            out = current;
        } else if (brand) {
            out = p.accent;
        } else {
            int semantic = semanticColour(current, p);
            if (semantic != 0) {
                out = semantic;
            } else if (looksLikeLink(current)) {
                out = p.accent;
            } else if (looksMuted(current)) {
                out = p.textMuted;
            } else {
                out = p.text;
            }
        }
        tv.setTextColor(out);
        tv.setShadowLayer(0, 0, 0, 0);

        float sp = tv.getTextSize() / tv.getResources().getDisplayMetrics().scaledDensity;
        Typeface base = tv.getTypeface();
        if (monoZone || base == Typeface.MONOSPACE) {
            tv.setTypeface(base != null ? base : Typeface.MONOSPACE);
            tv.setLetterSpacing(0f);
            return;
        }

        boolean heading = sp >= 19.5f;
        boolean display = base != null && isDisplayText(tv, id);
        Typeface family = display ? sans : (base != null ? base : sans);
        int style = heading ? Typeface.BOLD
                : (base != null ? base.getStyle() : Typeface.NORMAL);
        tv.setTypeface(family, style);
        if (heading) {
            tv.setLetterSpacing(-0.02f);
        } else if (looksAllCaps(tv)) {
            tv.setLetterSpacing(0.08f);
            // orange section headers become quiet grey labels, not black headlines
            if (brand) tv.setTextColor(p.textMuted);
        } else {
            tv.setLetterSpacing(0f);
        }
    }

    private static boolean looksAllCaps(TextView tv) {
        CharSequence cs = tv.getText();
        if (cs == null) return false;
        String s = cs.toString().trim();
        if (s.isEmpty() || s.length() > 28) return false;
        String upper = s.toUpperCase(Locale.ROOT);
        String lower = s.toLowerCase(Locale.ROOT);
        return s.equals(upper) && !s.equals(lower);
    }

    private static boolean isDisplayFace(String id) {
        return id.equals("app_name") || id.contains("wordmark") || id.contains("logo");
    }

    private static boolean isDisplayText(TextView tv, String id) {
        if (isDisplayFace(id)) return true;
        CharSequence text = tv.getText();
        if (text == null) return false;
        try {
            return text.toString().trim().equals(tv.getContext().getString(R.string.app_name));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isMonoZone(String id) {
        return id.contains("console") || id.contains("terminal") || id.contains("log_")
                || id.endsWith("_log") || id.contains("output") || id.contains("command")
                || id.contains("editor") || id.contains("code");
    }

    // ─── buttons, switches, bars ─────────────────────────────────────

    private static void paintIcon(ImageButton button, Palette p, String id) {
        if (button.getId() == R.id.btn_server_ai || button.getId() == R.id.btn_server_tools) return;
        if (id.contains("trash") || id.contains("delete")) {
            button.setColorFilter(p.error, PorterDuff.Mode.SRC_IN);
            return;
        }
        if (id.contains("share")) {
            button.setColorFilter(linkColour(p), PorterDuff.Mode.SRC_IN);
            return;
        }
        // destructive/share icons keep their own colour; only neutral icons go mono
        if (isColourful(button.getImageTintList())) return;
        button.setColorFilter(p.textMuted, PorterDuff.Mode.SRC_IN);
    }

    private static int linkColour(Palette p) {
        return p.dark ? 0xFF6CB6FF : 0xFF0A66C2;
    }

    private static boolean isColourful(ColorStateList tint) {
        if (tint == null) return false;
        int colour = tint.getDefaultColor();
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return max - min > 40;
    }

    private static void paintButton(Context ctx, Palette p, Typeface sans, MaterialButton button) {
        ColorStateList original = button.getBackgroundTintList();
        int originalColour = original != null ? original.getDefaultColor() : 0;
        boolean alreadyMono = originalColour == p.accent || originalColour == p.surface
                || originalColour == p.error;
        boolean danger = alreadyMono ? originalColour == p.error : isDangerTint(original);
        boolean filled = alreadyMono ? originalColour == p.accent
                : (looksFilled(button) || button instanceof ExtendedFloatingActionButton);

        int background = danger ? p.error : (filled ? p.accent : p.fill);
        int foreground = danger ? (p.dark ? 0xFF0A0A0A : 0xFFFFFFFF)
                : (filled ? p.onAccent : p.text);
        button.setBackgroundTintList(ColorStateList.valueOf(background));
        button.setTextColor(foreground);
        String buttonId = idName(button);
        if (danger) {
            button.setIconTint(ColorStateList.valueOf(foreground));
        } else if (buttonId.contains("trash") || buttonId.contains("delete")) {
            button.setIconTint(ColorStateList.valueOf(p.error));
        } else if (buttonId.contains("share")) {
            button.setIconTint(ColorStateList.valueOf(linkColour(p)));
        } else if (!isColourful(button.getIconTint())) {
            button.setIconTint(ColorStateList.valueOf(filled ? p.onAccent : p.textMuted));
        }
        button.setStrokeWidth(0);
        button.setCornerRadius(dp(ctx, 10));
        button.setElevation(0f);
        button.setStateListAnimator(null);
        button.setAllCaps(false);
        // no grey ripple anywhere: the mono press is a short scale/fade instead
        button.setRippleColor(ColorStateList.valueOf(0x00000000));
        button.setTypeface(sans, filled || danger ? Typeface.BOLD : Typeface.NORMAL);
    }

    private static void paintPlainButton(Context ctx, Palette p, Typeface sans, Button button) {
        int currentText = button.getCurrentTextColor();
        boolean alreadyMono = currentText == p.onAccent || currentText == p.text;
        boolean danger = isDangerTint(button.getBackgroundTintList());
        boolean filled = alreadyMono ? currentText == p.onAccent : looksFilled(button);
        int background = danger ? p.error : (filled ? p.accent : p.fill);
        int foreground = danger ? (p.dark ? 0xFF0A0A0A : 0xFFFFFFFF)
                : (filled ? p.onAccent : p.text);
        button.setBackgroundTintList(null);
        button.setBackground(rounded(background, dp(ctx, 10), 0, 0));
        button.setTextColor(foreground);
        button.setAllCaps(false);
        button.setTypeface(sans, filled || danger ? Typeface.BOLD : Typeface.NORMAL);
    }

    private static boolean isDangerTint(ColorStateList tint) {
        if (tint == null) return false;
        int colour = tint.getDefaultColor();
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        return r > 150 && g < 130 && b < 130 && Math.abs(g - b) < 45;
    }

    private static void paintFab(Palette p, FloatingActionButton fab) {
        fab.setBackgroundTintList(ColorStateList.valueOf(p.accent));
        fab.setImageTintList(ColorStateList.valueOf(p.onAccent));
        fab.setElevation(0f);
    }

    private static void paintSwitch(Context ctx, SwitchCompat sw, Palette p) {
        // the themed switch carries a rounded state-layer box around the track, drop it
        sw.setBackground(null);
        sw.setBackgroundTintList(null);
        ColorStateList thumb = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{p.accent, p.textFaint});
        sw.setThumbTintList(thumb);
        sw.setTrackDrawable(monoSwitchTrack(ctx, p));
    }

    private static void paintLegacySwitch(Context ctx, android.widget.Switch sw, Palette p) {
        sw.setBackground(null);
        sw.setBackgroundTintList(null);
        ColorStateList thumb = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{p.accent, p.textFaint});
        sw.setThumbTintList(thumb);
        sw.setTrackDrawable(monoSwitchTrack(ctx, p));
    }

    /** a plain pill track, so no theme state-layer can draw a box around the switch. */
    private static Drawable monoSwitchTrack(Context ctx, Palette p) {
        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setCornerRadius(dp(ctx, 16));
        track.setSize(dp(ctx, 44), dp(ctx, 28));
        track.setColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{withAlpha(p.accent, 0x66), p.line}));
        return track;
    }

    private static void paintProgress(ProgressBar bar, Palette p) {
        if (bar instanceof SeekBar) {
            SeekBar seek = (SeekBar) bar;
            seek.setProgressTintList(ColorStateList.valueOf(p.text));
            seek.setThumbTintList(ColorStateList.valueOf(p.text));
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(p.line));
            return;
        }
        bar.setProgressTintList(ColorStateList.valueOf(p.text));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(p.line));
        bar.setIndeterminateTintList(ColorStateList.valueOf(p.text));
    }

    // ─── motion, always honouring the animations_enabled pref ────────

    private static boolean maybePlayIntro(Activity activity, View root) {
        if (!App.getPrefs(activity).getBoolean(PREF_INTRO, false)) return false;
        App.getPrefs(activity).edit().putBoolean(PREF_INTRO, false).apply();
        if (!AnimHelper.isAnimationsEnabled(activity)) return true;
        root.setAlpha(0f);
        root.setScaleX(0.99f);
        root.setScaleY(0.99f);
        root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        return true;
    }

    private static void enterAnimation(Activity activity, View root) {
        if (!AnimHelper.isAnimationsEnabled(activity)) return;
        List<View> blocks = collectBlocks(root);
        for (int i = 0; i < blocks.size(); i++) {
            View block = blocks.get(i);
            block.setAlpha(0f);
            block.setTranslationY(dp(activity, 8));
            block.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220)
                    .setStartDelay(i * 24L)
                    .setInterpolator(new DecelerateInterpolator(1.8f))
                    .start();
        }
    }

    /** a quiet fade for tab switches; the mono version of KodaMotion.revealPanel. */
    public static void fadePanel(View panel) {
        if (panel == null || panel.getVisibility() != View.VISIBLE) return;
        if (!App.getPrefs(panel.getContext()).getBoolean("animations_enabled", true)) return;
        panel.animate().cancel();
        panel.setAlpha(0f);
        panel.setTranslationY(dp(panel.getContext(), 4));
        panel.animate().alpha(1f).translationY(0f).setDuration(160)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    /**
     * the mono press: no ripple, no grey state layer. buttons dip a little and dim for
     * a moment, rows and icons only dip. the stock ripple/states are dropped first.
     */
    private static void installMonoPress(View v) {
        if (v instanceof TabLayout || v instanceof CompoundButton
                || v instanceof EditText || v instanceof SeekBar
                || v instanceof android.widget.Spinner
                || v instanceof android.widget.AbsListView
                || v instanceof androidx.recyclerview.widget.RecyclerView) return;

        Drawable bg = v.getBackground();
        if (bg instanceof RippleDrawable) {
            ((RippleDrawable) bg).setColor(ColorStateList.valueOf(0x00000000));
        }
        if (!v.isClickable()) return;

        if (v instanceof FloatingActionButton) {
            installPressMotion(v, 0.94f, 0.90f);
        } else if (v instanceof MaterialButton) {
            // tinted material buttons keep their shape; ripple is disabled in paintButton
            installPressMotion(v, 0.96f, 0.92f);
        } else if (v instanceof Button) {
            installPressMotion(v, 0.96f, 0.92f);
        } else if (v instanceof ImageButton) {
            dropStockPressedLayer(v, bg);
            installPressMotion(v, 0.90f, 0.85f);
        } else if (v instanceof androidx.cardview.widget.CardView) {
            v.setForeground(null);
            installPressMotion(v, 0.99f, 1f);
        } else {
            dropStockPressedLayer(v, bg);
            installPressMotion(v, 0.99f, 1f);
        }
    }

    private static void dropStockPressedLayer(View v, Drawable bg) {
        if (bg instanceof RippleDrawable || bg instanceof StateListDrawable) {
            v.setBackground(null);
        }
    }

    private static void installPressMotion(View view, float scale, float alpha) {
        if (PRESS.containsKey(view)) return;
        if (!App.getPrefs(view.getContext()).getBoolean("animations_enabled", true)) return;
        PRESS.put(view, Boolean.TRUE);
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (!v.isEnabled()) return false;
                v.animate().cancel();
                v.animate().scaleX(scale).scaleY(scale).alpha(alpha)
                        .setDuration(90)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(170)
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .start();
            }
            return false;
        });
    }

    private static List<View> collectBlocks(View root) {
        List<View> out = new ArrayList<>();
        ViewGroup container = null;
        View cursor = root;
        int guard = 0;
        while (cursor instanceof ViewGroup && guard++ < 12) {
            ViewGroup group = (ViewGroup) cursor;
            if (group.getChildCount() >= 2) {
                container = group;
                break;
            }
            if (group.getChildCount() == 1) cursor = group.getChildAt(0);
            else break;
        }
        if (container == null) return out;
        for (int i = 0; i < container.getChildCount() && i < 14; i++) {
            View child = container.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE) out.add(child);
        }
        return out;
    }

    // ─── helpers ─────────────────────────────────────────────────────

    private static void paintCardBackground(Context ctx, View v, Palette p) {
        Drawable bg = v.getBackground();
        if (bg == null) {
            v.setBackground(rounded(p.card, dp(ctx, 14), 0, 0));
            return;
        }
        if (bg instanceof RippleDrawable) {
            ((RippleDrawable) bg).setColor(ColorStateList.valueOf(withAlpha(p.press, 0x66)));
            return;
        }
        if (bg instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) bg;
            g.setColor(p.card);
            g.setCornerRadius(dp(ctx, 14));
            g.setStroke(0, 0);
            return;
        }
        tintWrapped(bg, p.card, dp(ctx, 14), 0, 0);
    }

    private static void tintShape(Context ctx, View v, int colour, float radiusDp,
                                  int strokeWidthPx, int strokeColour) {
        float radiusPx = radiusDp >= 999f ? dp(ctx, 999) : dp(ctx, radiusDp);
        Drawable bg = v.getBackground();
        if (bg == null) {
            v.setBackground(rounded(colour, radiusPx, strokeWidthPx, strokeColour));
            return;
        }
        if (bg instanceof GradientDrawable || bg instanceof ColorDrawable
                || bg instanceof StateListDrawable || bg instanceof LayerDrawable
                || bg instanceof InsetDrawable) {
            tintWrapped(bg, colour, radiusPx, strokeWidthPx, strokeColour);
            return;
        }
        if (bg instanceof RippleDrawable) {
            ((RippleDrawable) bg).setColor(ColorStateList.valueOf(withAlpha(colour, 0x33)));
            return;
        }
        v.setBackground(rounded(colour, radiusPx, strokeWidthPx, strokeColour));
    }

    private static void setSolidBackground(View v, int colour) {
        Drawable bg = v.getBackground();
        if (bg == null) {
            v.setBackgroundColor(colour);
            return;
        }
        if (bg instanceof RippleDrawable) {
            ((RippleDrawable) bg).setColor(ColorStateList.valueOf(withAlpha(colour, 0x33)));
            return;
        }
        if (bg instanceof GradientDrawable || bg instanceof ColorDrawable
                || bg instanceof StateListDrawable || bg instanceof LayerDrawable
                || bg instanceof InsetDrawable) {
            tintWrapped(bg, colour, 0f, 0, 0);
            return;
        }
        v.setBackgroundColor(colour);
    }

    private static void tintWrapped(Drawable bg, int colour, float radiusPx,
                                    int strokeWidthPx, int strokeColour) {
        if (bg == null) return;
        if (bg instanceof StateListDrawable) {
            StateListDrawable states = (StateListDrawable) bg;
            for (int i = 0; i < states.getStateCount(); i++) {
                tintWrapped(states.getStateDrawable(i), colour, radiusPx, strokeWidthPx, strokeColour);
            }
        } else if (bg instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) bg;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                tintWrapped(layers.getDrawable(i), colour, radiusPx, strokeWidthPx, strokeColour);
            }
        } else if (bg instanceof InsetDrawable) {
            tintWrapped(((InsetDrawable) bg).getDrawable(), colour, radiusPx, strokeWidthPx, strokeColour);
        } else if (bg instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) bg;
            g.setColor(colour);
            if (radiusPx > 0) g.setCornerRadius(radiusPx);
            if (strokeWidthPx > 0) g.setStroke(strokeWidthPx, strokeColour);
            else g.setStroke(0, 0);
        } else if (bg instanceof ColorDrawable) {
            ((ColorDrawable) bg).setColor(colour);
        }
    }

    private static GradientDrawable rounded(int colour, float radiusPx,
                                            int strokeWidthPx, int strokeColour) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(colour);
        if (radiusPx > 0) g.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) g.setStroke(strokeWidthPx, strokeColour);
        return g;
    }

    private static boolean isHairline(Context ctx, View v, String id) {
        if (v instanceof TextView || v instanceof Button || v instanceof ImageView
                || v instanceof ProgressBar) return false;
        if (v instanceof ViewGroup) return false;
        // a spacer (weighted 0dp view, no background) must stay invisible, not become a line
        if (v.getBackground() == null) return false;
        if (id.contains("status") || id.contains("dot") || id.contains("badge")
                || id.contains("indicator")) return false;
        int h = v.getLayoutParams() == null ? 0 : v.getLayoutParams().height;
        if (h <= 0 || h > dp(ctx, 2)) return false;
        return !isSemantic(backgroundColour(v));
    }

    private static boolean isCard(String id) {
        // only real card containers. "tv_app_version_card" and "switch_dev_v2_cards"
        // merely mention the word and must not get a card fill of their own.
        return id.startsWith("card_") || id.startsWith("sheet_")
                || id.equals("container_main") || id.startsWith("hero_");
    }

    private static boolean isPageSurface(String id) {
        return id.contains("settings_root") || id.contains("settings_content")
                || id.contains("settings_scroll") || id.startsWith("panel_")
                || id.contains("physics") || id.equals("main_root_layout");
    }

    private static boolean isChip(String id) {
        return id.contains("chip");
    }

    private static boolean isPillTrack(Context ctx, View v, String id) {
        if (v instanceof MaterialCardView) return false;
        // only the real segmented controls, not every container that happens to be short
        boolean segmented = id.equals("container_theme") || id.equals("container_style")
                || id.equals("container_timeout") || id.equals("container_m3_color_mode");
        if (!segmented) return false;
        int h = v.getLayoutParams() == null ? 0 : v.getLayoutParams().height;
        return h > 0 && h <= dp(ctx, 56);
    }

    private static int backgroundColour(View v) {
        Drawable bg = v.getBackground();
        if (bg instanceof ColorDrawable) {
            return ((ColorDrawable) bg).getColor();
        }
        if (bg instanceof GradientDrawable) {
            ColorStateList csl = ((GradientDrawable) bg).getColor();
            if (csl != null) return csl.getDefaultColor();
        }
        return 0;
    }

    // ─── colour arithmetic ───────────────────────────────────────────

    private static boolean looksLikeBrand(int colour) {
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        return r > 170 && g > 50 && g < 190 && b < 110;
    }

    /** the warm brown surfaces of the classic theme (console input, inner cards). */
    private static boolean isWarmPanel(int colour) {
        if (colour == 0 || looksLikeBrand(colour) || isSemantic(colour)) return false;
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return lum < 0.35 && r > b + 6 && r > g + 2 && g >= b;
    }

    private static boolean looksLikeLink(int colour) {
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        return b > r + 24 && b > g + 24;
    }

    private static int semanticColour(int colour, Palette p) {
        if (colour == 0) return 0;
        int alpha = (colour >>> 24) & 0xFF;
        if (alpha < 200) return 0;
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max - min < 40) return 0;
        if (g > r + 24 && g > b + 24) return p.success;
        if (r > g + 24 && r > b + 24) {
            return g > 120 ? p.warning : p.error;
        }
        return 0;
    }

    private static boolean isSemantic(int colour) {
        if (colour == 0 || looksLikeBrand(colour)) return false;
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max - min < 40) return false;
        return (g > r + 24 && g > b + 24) || (r > g + 24 && r > b + 24);
    }

    private static boolean looksMuted(int colour) {
        int alpha = (colour >>> 24) & 0xFF;
        if (alpha < 230) return true;
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        boolean greyish = Math.abs(r - g) < 26 && Math.abs(g - b) < 26;
        double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return greyish && lum > 0.32 && lum < 0.75;
    }

    private static boolean looksFilled(android.widget.TextView button) {
        ColorStateList tint = button.getBackgroundTintList();
        if (tint == null) {
            Drawable bg = button.getBackground();
            return bg instanceof GradientDrawable && button.getCurrentTextColor() == 0xFFFFFFFF;
        }
        int colour = tint.getDefaultColor();
        int r = (colour >> 16) & 0xFF;
        int g = (colour >> 8) & 0xFF;
        int b = colour & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return (max - min) > 40;
    }

    private static int withAlpha(int colour, int alpha) {
        return (colour & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int dp(Context ctx, float value) {
        return (int) (value * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static String idName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "";
        try {
            return v.getResources().getResourceEntryName(id).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private static Context unwrap(Context ctx) {
        Context current = ctx;
        while (current instanceof android.content.ContextWrapper && !(current instanceof Activity)) {
            Context base = ((android.content.ContextWrapper) current).getBaseContext();
            if (base == null || base == current) break;
            current = base;
        }
        return current;
    }

    private static boolean isChrome(String id) {
        return id.contains("top_bar") || id.contains("bottom_bar") || id.contains("toolbar")
                || id.contains("header") || id.contains("nav_bar");
    }

    public static int sheetNavBarColor(Context ctx, int fallback) {
        if (!isMonoEnabled(ctx)) return fallback;
        return palette(ctx).canvas;
    }

    // ─── palette ─────────────────────────────────────────────────────

    private static Palette palette(Context ctx) {
        Palette p = new Palette();
        p.dark = !ThemeHelper.isLightMode(ctx);
        if (p.dark) {
            p.canvas = ContextCompat.getColor(ctx, R.color.mono_bg_dark);
            p.chrome = ContextCompat.getColor(ctx, R.color.mono_chrome_dark);
            p.surface = ContextCompat.getColor(ctx, R.color.mono_surface_dark);
            p.card = ContextCompat.getColor(ctx, R.color.mono_card_dark);
            p.text = ContextCompat.getColor(ctx, R.color.mono_text_dark);
            p.textMuted = ContextCompat.getColor(ctx, R.color.mono_text_muted_dark);
            p.textFaint = ContextCompat.getColor(ctx, R.color.mono_text_faint_dark);
            p.line = ContextCompat.getColor(ctx, R.color.mono_line_dark);
            p.fill = ContextCompat.getColor(ctx, R.color.mono_fill_dark);
            p.track = ContextCompat.getColor(ctx, R.color.mono_track_dark);
            p.pill = ContextCompat.getColor(ctx, R.color.mono_pill_dark);
            p.press = ContextCompat.getColor(ctx, R.color.mono_press_dark);
            p.accent = ContextCompat.getColor(ctx, R.color.mono_accent_dark);
            p.onAccent = ContextCompat.getColor(ctx, R.color.mono_on_accent_dark);
            p.success = ContextCompat.getColor(ctx, R.color.mono_success_dark);
            p.warning = ContextCompat.getColor(ctx, R.color.mono_warning_dark);
            p.error = ContextCompat.getColor(ctx, R.color.mono_error_dark);
        } else {
            p.canvas = ContextCompat.getColor(ctx, R.color.mono_bg_light);
            p.chrome = ContextCompat.getColor(ctx, R.color.mono_chrome_light);
            p.surface = ContextCompat.getColor(ctx, R.color.mono_surface_light);
            p.card = ContextCompat.getColor(ctx, R.color.mono_card_light);
            p.text = ContextCompat.getColor(ctx, R.color.mono_text_light);
            p.textMuted = ContextCompat.getColor(ctx, R.color.mono_text_muted_light);
            p.textFaint = ContextCompat.getColor(ctx, R.color.mono_text_faint_light);
            p.line = ContextCompat.getColor(ctx, R.color.mono_line_light);
            p.fill = ContextCompat.getColor(ctx, R.color.mono_fill_light);
            p.track = ContextCompat.getColor(ctx, R.color.mono_track_light);
            p.pill = ContextCompat.getColor(ctx, R.color.mono_pill_light);
            p.press = ContextCompat.getColor(ctx, R.color.mono_press_light);
            p.accent = ContextCompat.getColor(ctx, R.color.mono_accent_light);
            p.onAccent = ContextCompat.getColor(ctx, R.color.mono_on_accent_light);
            p.success = ContextCompat.getColor(ctx, R.color.mono_success_light);
            p.warning = ContextCompat.getColor(ctx, R.color.mono_warning_light);
            p.error = ContextCompat.getColor(ctx, R.color.mono_error_light);
        }
        return p;
    }

    private static class Palette {
        boolean dark;
        int canvas, chrome, surface, card, text, textMuted, textFaint, line, fill, track, pill, press;
        int accent, onAccent, success, warning, error;
    }
}
