// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatSeekBar;

import eu.kodanetwork.mchost.R;

/** Native dragging, keyboard controls and accessibility with a consistent rail and thumb. */
public final class KodaSeekBar extends AppCompatSeekBar {
    public KodaSeekBar(Context context) {
        this(context, null);
    }

    public KodaSeekBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        SliderPalette palette = new SliderPalette(context);
        setBackground(palette.background(context));
        setProgressDrawable(context.getDrawable(R.drawable.koda_slider_rail));
        setProgressBackgroundTintList(ColorStateList.valueOf(palette.rail));
        setProgressTintList(ColorStateList.valueOf(palette.active));
        setThumbTintList(ColorStateList.valueOf(palette.active));
    }
}
