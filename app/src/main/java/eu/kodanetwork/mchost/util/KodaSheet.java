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
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import androidx.core.widget.NestedScrollView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import eu.kodanetwork.mchost.R;

/**
 * one builder for every P.R.A.E.T.O.R. sheet, so handle, wordmark, title, rows, dividers and
 * buttons are identical everywhere. screens that need a real layout keep using their own XML,
 * everything built in code comes through here.
 *
 * rows are the same rows as the danger zones: title, optional description one size smaller,
 * chevron on the right, 14dp above and below, a 1dp line between them.
 */
public final class KodaSheet {

    public final BottomSheetDialog sheet;
    /** padded sheet surface, header and buttons live here. */
    public final LinearLayout root;
    /** rows go in here, it scrolls when the sheet gets tall. */
    public final LinearLayout body;

    private final Activity activity;
    private final float d;
    private final FrameLayout scroller;
    private final FrameLayout accessoryHolder;
    /** the scroll area grows for sheets with many rows, e.g. the account page. */
    private float maxHeightFactor = 0.52f;
    /** one horizontal row for the bottom actions, like the delete-server sheet. */
    private LinearLayout actionRow;
    private boolean compactRows;

    private KodaSheet(Activity activity, String title, String subtitle) {
        this(activity, title, subtitle, false);
    }

    private KodaSheet(Activity activity, String title, String subtitle, boolean menu) {
        this.activity = activity;
        this.d = activity.getResources().getDisplayMetrics().density;

        sheet = SheetFix.create(activity);
        sheet.setCancelable(true);

        root = new LinearLayout(activity);
        root.setId(menu ? R.id.tool_sheet : R.id.koda_sheet_content);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_koda_sheet);
        root.setPadding((int) (24 * d), (int) (12 * d), (int) (24 * d), (int) (24 * d));

        View handle = new View(activity);
        android.graphics.drawable.GradientDrawable hb = new android.graphics.drawable.GradientDrawable();
        hb.setColor(0xFF3A3A44);
        hb.setCornerRadius(2 * d);
        handle.setBackground(hb);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams((int) (32 * d), (int) (4 * d));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = (int) (18 * d);
        root.addView(handle, hlp);

        TextView wm = new TextView(activity);
        wm.setText(wordmark(activity));
        wm.setTextSize(11f);
        wm.setLetterSpacing(0.18f);
        android.graphics.Typeface sg = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.space_grotesk_regular);
        wm.setTypeface(sg != null ? sg : android.graphics.Typeface.DEFAULT);
        root.addView(wm);

        TextView t = new TextView(activity);
        t.setText(title);
        t.setTextColor(0xFFF5F5F7);
        t.setTextSize(21f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) t.setTypeface(koda, android.graphics.Typeface.BOLD);
        t.setPadding(0, (int) (10 * d), 0, 0);

        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(t, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        accessoryHolder = new FrameLayout(activity);
        titleRow.addView(accessoryHolder, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(titleRow);

        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, (int) (menu ? 4 * d : 14 * d), 0, 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(activity);
            s.setText(subtitle);
            s.setTextColor(0xFFBCBCC6);
            s.setTextSize(14f);
            s.setLineSpacing((int) (2 * d), 1f);
            s.setPadding(0, (int) (8 * d), 0, 0);
            if (koda != null) s.setTypeface(koda);
            if (menu) body.addView(s);
            else root.addView(s);
        }

        if (menu) {
            // Material coordinates vertical gestures with its nested scrolling child. Let
            // the header, navigation insets and footer take their space before the list.
            scroller = new NestedScrollView(activity);
            scroller.setId(R.id.tool_scroll);
            scroller.setVerticalScrollBarEnabled(true);
            scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            BottomSheetBehavior<?> behavior = sheet.getBehavior();
            behavior.setMaxHeight(Math.round(activity.getResources().getDisplayMetrics().heightPixels * .87f));
            behavior.setSkipCollapsed(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        } else {
            scroller = new ScrollView(activity) {
                @Override
                protected void onMeasure(int widthSpec, int heightSpec) {
                    int max = (int) (activity.getResources().getDisplayMetrics().heightPixels * maxHeightFactor);
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
                }
            };
            scroller.setVerticalScrollBarEnabled(false);
        }
        scroller.setClipToPadding(false);
        scroller.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, menu ? 1f : 0f));
    }

    static CharSequence wordmark(Activity activity) {
        return android.text.Html.fromHtml(
                ThemeHelper.isLightMode(activity)
                        ? "<font color=\"#767676\">P.R.</font><font color=\"#505050\">A.E.T.</font><font color=\"#202020\">O.R.</font>"
                        : "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                android.text.Html.FROM_HTML_MODE_LEGACY);
    }

    public static KodaSheet create(Activity activity, String title) {
        return create(activity, title, null);
    }

    public static KodaSheet create(Activity activity, String title, String subtitle) {
        return new KodaSheet(activity, title, subtitle);
    }

    /** Expand long menus on open. Short lists still wrap their content. */
    public static KodaSheet menu(Activity activity, String title, String subtitle) {
        return new KodaSheet(activity, title, subtitle, true);
    }

    /** taller scroll area and a visible scrollbar for sheets with many rows. */
    public KodaSheet tall() {
        maxHeightFactor = 0.75f;
        scroller.setVerticalScrollBarEnabled(true);
        scroller.setScrollbarFadingEnabled(false);
        return this;
    }

    /** short content, so the action button stays above the keyboard. */
    public KodaSheet compact() {
        maxHeightFactor = 0.30f;
        return this;
    }

    /**
     * keeps the sheet at its expanded height and stops the sheet drag, so a long
     * text can scroll without pulling the whole bottom sheet up or down.
     */
    public KodaSheet lockSheet() {
        sheet.setOnShowListener(dialog -> {
            android.view.View bottom = sheet.findViewById(
                    com.google.android.material.R.id.design_bottom_sheet);
            if (bottom == null) return;
            com.google.android.material.bottomsheet.BottomSheetBehavior<android.view.View> behavior =
                    com.google.android.material.bottomsheet.BottomSheetBehavior.from(bottom);
            behavior.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
            behavior.setSkipCollapsed(true);
            behavior.setDraggable(false);
        });
        return this;
    }

    /** a view on the right of the title, e.g. the account avatar and its change action. */
    public void accessory(View view) {
        accessoryHolder.removeAllViews();
        if (view == null) return;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart((int) (12 * d));
        accessoryHolder.addView(view, lp);
    }

    /** Short menu labels need less space, with a 48dp touch target even on small screens. */
    public KodaSheet compactRows() {
        compactRows = true;
        return this;
    }

    /** a full width row with title and description, the danger variant turns the text red. */
    public View row(String title, String description, boolean danger, View.OnClickListener click) {
        return row(0, title, description, danger, click);
    }

    public View row(@androidx.annotation.DrawableRes int icon, String title, String description,
                    boolean danger, View.OnClickListener click) {
        return row(icon, title, description, null, danger, click);
    }

    public View row(@androidx.annotation.DrawableRes int icon, String title, String description,
                    String hint, boolean danger, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int vertical = (int) ((compactRows ? 10 : 14) * d);
        row.setPadding(0, vertical, 0, vertical);
        row.setBackgroundResource(R.drawable.bg_row_press);
        row.setClickable(true);
        row.setFocusable(true);

        if (icon != 0) {
            row.setMinimumHeight(Math.round((compactRows ? 48 : 52) * d));
            ImageView image = new ImageView(activity);
            image.setId(R.id.tool_row_icon);
            image.setImageResource(icon);
            boolean light = ThemeHelper.isLightMode(activity);
            image.setColorFilter(danger ? (light ? 0xFFAE3029 : 0xFFFF8A80)
                    : activity.getColor(light ? R.color.card_icon_light : R.color.card_icon));
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            int size = Math.round(22 * d);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(size, size);
            iconParams.setMarginEnd(Math.round((compactRows ? 12 : 16) * d));
            row.addView(image, iconParams);
        }
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(activity);
        if (icon != 0) {
            tvTitle.setId(danger ? R.id.tool_row_danger : R.id.tool_row_title);
            tvTitle.setLetterSpacing(0f);
        }
        tvTitle.setText(title);
        tvTitle.setTextColor(danger ? (ThemeHelper.isLightMode(activity) ? 0xFFAE3029 : 0xFFFF8A80) : 0xFFF0F0F0);
        tvTitle.setTextSize(14f);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) tvTitle.setTypeface(koda);
        texts.addView(tvTitle);

        if (description != null && !description.isEmpty()) {
            TextView tvDesc = new TextView(activity);
            tvDesc.setText(description);
            tvDesc.setTextColor(0xFF8A8A9A);
            tvDesc.setTextSize(12f);
            if (koda != null) tvDesc.setTypeface(koda);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = (int) (2 * d);
            texts.addView(tvDesc, dlp);
        }
        if (hint != null) {
            TextView detail = new TextView(activity);
            detail.setId(R.id.tool_usage);
            detail.setVisibility(View.GONE);
            detail.setText(hint);
            detail.setTextColor(0xFFBCBCC6);
            detail.setTextSize(13f);
            detail.setLineSpacing(2 * d, 1f);
            detail.setPadding(0, Math.round(6 * d), 0, 0);
            texts.addView(detail);
        }
        row.addView(texts);

        TextView chevron = new TextView(activity);
        chevron.setText("\u203A");
        chevron.setTextColor(danger ? 0xFFFF8A80 : 0xFF6B6B78);
        chevron.setTextSize(18f);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (icon != 0) chevron.setPaddingRelative(Math.round(12 * d), 0, 0, 0);
        row.addView(chevron);

        if (click != null) {
            row.setOnClickListener(click);
            HapticUtil.applyHapticsToView(row, activity);
        }
        body.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** the 1dp line between two rows. */
    public void divider() {
        View line = new View(activity);
        line.setBackgroundColor(activity.getColor(R.color.card_divider));
        body.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, (int) d)));
    }

    /** small grey caption above a group, like "WHEN" or "COPIES". */
    public TextView label(String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(0xFF8A8A9A);
        tv.setTextSize(11f);
        tv.setLetterSpacing(0.06f);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) tv.setTypeface(koda);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (16 * d);
        lp.bottomMargin = (int) (6 * d);
        body.addView(tv, lp);
        return tv;
    }

    /** plain body text inside the scroll area. */
    public TextView text(String text, int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(13.5f);
        tv.setLineSpacing((int) (2 * d), 1f);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) tv.setTypeface(koda);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (8 * d);
        body.addView(tv, lp);
        return tv;
    }

    /** adds any view to the scrolling body. */
    public void add(View view) {
        body.addView(view, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    public SegmentedSlider addSlider(String[] options, int selected, java.util.function.IntConsumer onPick) {
        SegmentedSlider slider = new SegmentedSlider(activity);
        for (int i = 0; i < options.length; i++) {
            final int index = i;
            TextView label = new TextView(activity);
            label.setText(options[i]);
            label.setTextSize(11);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(1);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setIncludeFontPadding(false);
            label.setAutoSizeTextTypeUniformWithConfiguration(9, 11, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            label.setOnClickListener(v -> {
                HapticUtil.forceVibrate(activity, 30);
                slider.select(index, true);
                onPick.accept(index);
            });
            slider.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        }
        slider.select(Math.max(0, Math.min(selected, options.length - 1)), false);
        addFixed(slider, activity.getResources().getDimensionPixelSize(R.dimen.koda_slider_height));
        return slider;
    }

    /** Adds a view with a fixed height in dp. */
    public void add(View view, int heightDp) {
        addFixed(view, (int) (heightDp * d));
    }

    private void addFixed(View view, int heightPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, heightPx);
        lp.topMargin = (int) (8 * d);
        body.addView(view, lp);
    }

    /** one line input on the sheet surface, 44dp high with rounded corners. */
    public android.widget.EditText field(String text, String hint, boolean numeric) {
        android.widget.EditText et = new android.widget.EditText(activity);
        et.setText(text);
        et.setHint(hint);
        et.setTextColor(0xFFFFFFFF);
        et.setHintTextColor(0xFF666677);
        et.setTextSize(14f);
        et.setSingleLine(true);
        et.setPadding((int) (14 * d), 0, (int) (14 * d), 0);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(activity.getColor(R.color.card_inset));
        bg.setCornerRadius(activity.getResources().getDimension(R.dimen.koda_control_radius));
        et.setBackground(bg);
        if (numeric) et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) et.setTypeface(koda);
        return et;
    }

    /** a taller field for a real message, e.g. a ban appeal. */
    public android.widget.EditText multiLineField(String text, String hint, int lines) {
        android.widget.EditText et = field(text, hint, false);
        et.setSingleLine(false);
        et.setMinLines(lines);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        et.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (12 * d));
        return et;
    }

    /** a label with a switch on the right, the switch is handed back for reading later. */
    public com.google.android.material.switchmaterial.SwitchMaterial toggle(String label,
                                                                            boolean checked) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (8 * d), 0, 0);

        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextColor(0xFFF0F0F0);
        tv.setTextSize(14f);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) tv.setTypeface(koda);
        row.addView(tv);

        com.google.android.material.switchmaterial.SwitchMaterial sw =
                new com.google.android.material.switchmaterial.SwitchMaterial(activity);
        sw.setChecked(checked);
        sw.setContentDescription(label);
        sw.setUseMaterialThemeColors(false);
        sw.setThumbTintList(activity.getColorStateList(R.color.switch_thumb));
        sw.setTrackTintList(activity.getColorStateList(R.color.switch_track));
        row.addView(sw);
        if (root.getId()==R.id.tool_sheet) {
            row.setOnClickListener(v -> { if (sw.isEnabled()) sw.performClick(); });
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        body.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return sw;
    }

    /** the orange action at the bottom, 48dp like the rest of the app. */
    public MaterialButton primary(String text, View.OnClickListener click) {
        MaterialButton b = addPrimary(text);
        b.setOnClickListener(click);
        return b;
    }

    /**
     * a dangerous primary: locked for a few seconds with the countdown in the label, the
     * double vibration marks the moment the sheet appears. no warning triangle, the red
     * button and the wait carry the risk.
     */
    public MaterialButton primaryWithCountdown(final String text, final int seconds,
                                               View.OnClickListener click) {
        final MaterialButton b = addPrimary(activity.getString(R.string.sheet_countdown, text, seconds));
        b.setEnabled(false);
        final android.os.CountDownTimer timer = new android.os.CountDownTimer(seconds * 1000L, 1000) {
            @Override
            public void onTick(long left) {
                b.setText(activity.getString(R.string.sheet_countdown, text, (int) (left / 1000)));
            }

            @Override
            public void onFinish() {
                b.setText(text);
                b.setEnabled(true);
                KodaSheetMotion.pop(b);
            }
        };
        timer.start();
        sheet.setOnDismissListener(d -> timer.cancel());
        b.setOnClickListener(click);
        HapticUtil.forceVibrate(activity, 200);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> HapticUtil.forceVibrate(activity, 300), 300);
        return b;
    }

    /** actions share one right aligned row instead of stacking two full width bars. */
    private LinearLayout actions() {
        if (actionRow == null) {
            actionRow = new LinearLayout(activity);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = (int) (20 * d);
            root.addView(actionRow, lp);
        }
        return actionRow;
    }

    private MaterialButton addPrimary(String text) {
        MaterialButton b = KodaButtons.primary(activity, text);
        if (root.getId() == R.id.tool_sheet) b.setLetterSpacing(0f);
        b.setTextColor(activity.getColor(R.color.bg_void));
        b.setMinWidth(0);
        b.setPadding((int) (20 * d), 0, (int) (20 * d), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, (int) (44 * d));
        lp.setMarginStart((int) (8 * d));
        actions().addView(b, lp);
        return b;
    }

    /** the quiet action left of the primary one, same height, no fill. */
    public MaterialButton secondary(String text, View.OnClickListener click) {
        MaterialButton b = KodaButtons.dark(activity, text);
        b.setBackground(androidx.core.content.res.ResourcesCompat.getDrawable(
                activity.getResources(), R.drawable.bg_koda_sheet_button, activity.getTheme()));
        // MaterialButton tints its background with the theme accent, that turned the
        // grey outline orange, so the tint list has to go
        b.setBackgroundTintList(null);
        b.setTextColor(0xFFF0F0F0);
        if (root.getId() == R.id.tool_sheet) b.setLetterSpacing(0f);
        if (ThemeHelper.isLightMode(activity)) {
            b.setBackgroundTintList(activity.getColorStateList(R.color.card_inset_light));
            b.setTextColor(0xFF202020);
        }
        b.setMinWidth(0);
        b.setPadding((int) (14 * d), 0, (int) (14 * d), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, (int) (44 * d));
        b.setOnClickListener(click);
        // cancel sits left of the primary action even when it is added after it
        actions().addView(b, 0, lp);
        return b;
    }

    /**
     * the same edge-to-edge window the PRAETOR sheets use. without it the dialog stops above
     * the nav bar and the activity shows through, which reads as a transparent nav bar.
     */
    public static void styleWindow(android.view.Window w) {
        if (w == null) return;
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
        w.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        w.getDecorView().setSystemUiVisibility(flags);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }
    }

    /**
     * moves the sheet content out of the nav bar area. the padding stays because the window
     * now draws behind the nav bar, and the nav bar itself shows the sheet colour.
     */
    public static void applyInsets(View view, int baseBottomDp) {
        if (view == null) return;
        final float density = view.getResources().getDisplayMetrics().density;
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                    (int) (baseBottomDp * density) + bottom);
            return insets;
        });
    }

    /** Kept for menu callers. All shared sheets now follow the parent screen. */
    public void showStyled() {
        show();
    }

    /** Reapply the current design after adding rows asynchronously. */
    public void applyStyle() {
        if (NotionSkinHelper.isNotionEnabled(activity)) NotionSkinHelper.applyToView(activity,root);
        else if (AppleSkinHelper.isAppleEnabled(activity)) AppleSkinHelper.applyToView(activity,root);
        else if (SleekThemeHelper.isSleekEnabled(activity)) SleekThemeHelper.styleTree(root);
        else if (Material3ThemeHelper.isM3Enabled(activity) || MonoSkinHelper.isMonoEnabled(activity)
                || ThemeHelper.isLightMode(activity)) ThemeHelper.apply(sheet);
    }

    private void fitMenuActions() {
        if (actionRow == null || root.getId() != R.id.tool_sheet || actionRow.getChildCount() != 2) return;
        // Measure the translated labels at the user's font scale before choosing a layout.
        int wrap = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        actionRow.measure(wrap, wrap);
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        if (actionRow.getMeasuredWidth() <= width - root.getPaddingLeft() - root.getPaddingRight()) return;
        actionRow.setOrientation(LinearLayout.VERTICAL);
        View primary = actionRow.getChildAt(1);
        actionRow.removeView(primary);
        actionRow.addView(primary, 0);
        for (int i = 0; i < actionRow.getChildCount(); i++) {
            View button = actionRow.getChildAt(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = Math.round(8 * d);
            button.setMinimumHeight(Math.round(44 * d));
            button.setLayoutParams(lp);
        }
    }

    public void show() {
        fitMenuActions();
        sheet.setContentView(root);
        styleWindow(sheet.getWindow());
        applyInsets(root, 24);
        SheetFix.apply(sheet);
        sheet.show();
        applyStyle();
        HapticUtil.applyHapticsToView(root, activity);
        // the reveal has to wait for the first layout, otherwise it runs while the window
        // is still invisible and the sheet just pops in without the animation
        root.post(() -> KodaSheetMotion.reveal(root));
    }
}
