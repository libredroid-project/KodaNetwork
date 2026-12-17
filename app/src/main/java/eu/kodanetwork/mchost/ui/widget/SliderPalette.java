// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

import androidx.core.graphics.ColorUtils;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.Material3ThemeHelper;
import eu.kodanetwork.mchost.util.MonoSkinHelper;
import eu.kodanetwork.mchost.util.ThemeHelper;
import eu.kodanetwork.mchost.util.SleekThemeHelper;

/** Neutral recessed controls, with the current theme's color only on the selection. */
final class SliderPalette {
    final int track, rail, active, label, selectedLabel;

    SliderPalette(Context context) {
        boolean light = ThemeHelper.isLightMode(context) && !SleekThemeHelper.isSleekEnabled(context);
        rail = context.getColor(light ? R.color.slider_rail_light : R.color.slider_rail);
        if (Material3ThemeHelper.isM3Enabled(context)) {
            Material3ThemeHelper.Roles roles = Material3ThemeHelper.resolveRoles(context);
            track = roles.surfaceContainerHighest;
            active = roles.primary;
            label = roles.onSurface;
        } else if (MonoSkinHelper.isMonoEnabled(context)) {
            track = context.getColor(light ? R.color.mono_track_light : R.color.mono_track_dark);
            active = context.getColor(light ? R.color.mono_accent_light : R.color.mono_accent_dark);
            label = context.getColor(light ? R.color.mono_text_light : R.color.mono_text_dark);
        } else {
            track = context.getColor(light ? R.color.card_inset_light : R.color.card_inset);
            active = context.getColor(light ? R.color.slider_active_light : R.color.koda_orange);
            label = context.getColor(light ? R.color.card_icon_light : R.color.card_label);
        }
        selectedLabel = ColorUtils.calculateContrast(Color.BLACK, active | 0xFF000000) >= 4.5
                ? Color.BLACK : Color.WHITE;
    }

    GradientDrawable background(Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(track);
        shape.setCornerRadius(context.getResources().getDimension(R.dimen.koda_control_radius));
        return shape;
    }
}
