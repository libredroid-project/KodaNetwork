// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.ThemeHelper;

/** Classic list and dashboard controls share their colors, including during a server transition. */
final class ServerActionStyle {
    private ServerActionStyle() {}

    static void setLoading(TextView label, ProgressBar spinner, boolean loading) {
        if (label == null) return;
        int id = label.getId();
        boolean start = id == R.id.btn_start || id == R.id.btn_start_action;
        boolean stop = id == R.id.btn_stop || id == R.id.btn_stop_action;
        boolean light = ThemeHelper.isLightMode(label.getContext());
        int ink;
        if (light) {
            ink = stop ? 0xFFB22424 : start ? 0xFF1A1A1A : label.getContext().getColor(R.color.card_icon_light);
            if (label.getBackground() instanceof GradientDrawable shape) {
                int fill = start ? 0xFFE5E5EA : 0xFFF2F2F4;
                if (shape.getColor() == null || shape.getColor().getDefaultColor() != fill) {
                    shape.mutate();
                    shape.setColor(fill);
                }
            }
        } else {
            ink = stop ? 0xFFF87171 : start ? Color.WHITE : 0xFFA1A1AA;
        }
        label.setTextColor(loading ? Color.TRANSPARENT : ink);
        if (spinner != null) {
            if (spinner.getIndeterminateTintList() == null
                    || spinner.getIndeterminateTintList().getDefaultColor() != ink) {
                spinner.setIndeterminateTintList(ColorStateList.valueOf(ink));
            }
            spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        }
    }
}
