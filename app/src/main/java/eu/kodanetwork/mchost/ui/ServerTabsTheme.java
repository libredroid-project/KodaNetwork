// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;
import androidx.cardview.widget.CardView;
import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.tabs.TabLayout;

import java.io.File;
import java.util.function.IntConsumer;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.databinding.ItemMobileServerFileBinding;
import eu.kodanetwork.mchost.model.ServerInstance;

/** Opt-in presentation for the built-in server panels. The activity owns their actions and state. */
final class ServerTabsTheme {
    static final String PREFERENCE = "dev_server_tabs";

    static boolean enabled(Context context) {
        return App.getPrefs(context).getBoolean(PREFERENCE, false);
    }

    private final Activity activity;
    private final float density;
    private final Typeface font;
    final int surface, group, ink, muted, accent, positive, danger;

    ServerTabsTheme(Activity activity) {
        this.activity = activity;
        density = activity.getResources().getDisplayMetrics().density;
        font = ResourcesCompat.getFont(activity, R.font.font_koda);
        surface = WebsiteDesign.color(activity, R.attr.websiteSurface);
        group = WebsiteDesign.color(activity, R.attr.websiteSecondary);
        ink = WebsiteDesign.color(activity, R.attr.websiteInk);
        muted = WebsiteDesign.color(activity, R.attr.websiteMuted);
        accent = WebsiteDesign.color(activity, R.attr.websiteLink);
        positive = WebsiteDesign.color(activity, R.attr.websitePositive);
        danger = WebsiteDesign.color(activity, R.attr.websiteDanger);
    }

    private int dp(int value) {
        return Math.round(value * density);
    }

    void apply(ServerInstance server) {
        console();
        files();
        plugins();
        settings(server);
        MaterialCardView restart = activity.findViewById(R.id.layout_header_restart);
        restart.setCardBackgroundColor(group);
        restart.setStrokeWidth(0);
        restart.setRadius(dp(20));
        label(activity.findViewById(R.id.tv_header_restart_msg), 14, ink);
        action(activity.findViewById(R.id.btn_header_restart), accent);
    }

    private void label(TextView text, int sp, int color) {
        text.setTypeface(font);
        text.setTextSize(sp);
        text.setLetterSpacing(0);
        text.setTextColor(color);
    }

    private void icon(int id, int image, int tint, int description) {
        ImageView view = activity.findViewById(id);
        view.setImageResource(image);
        view.setImageTintList(ColorStateList.valueOf(tint));
        view.setContentDescription(activity.getText(description));
        view.getLayoutParams().height = view.getLayoutParams().width = dp(44);
        view.setPadding(dp(11), dp(11), dp(11), dp(11));
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
    }

    private void console() {
        activity.findViewById(R.id.panel_console).setBackgroundColor(surface);
        ScrollView scroll = activity.findViewById(R.id.scroll_log);
        scroll.setPadding(dp(17), dp(58), dp(17), dp(84));
        scroll.setClipToPadding(true);
        TextView log = activity.findViewById(R.id.tv_log);
        log.setTextColor(ink);
        log.setTextSize(13);
        log.setLineSpacing(dp(2), 1.2f);

        LinearLayout tools = activity.findViewById(R.id.console_tool_row);
        tools.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
        tools.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        tools.setPaddingRelative(dp(17), dp(4), dp(10), dp(6));
        TextView title = new TextView(activity);
        label(title, 14, muted);
        title.setText(R.string.chat_pick_log);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        tools.addView(title, 0, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        tool(R.id.btn_copy_log, R.drawable.ic_website_address, R.string.copy_log, ink);
        tool(R.id.btn_clear, R.drawable.ic_mobile_trash, R.string.clear, danger);
        tool(R.id.btn_console_fullscreen, R.drawable.ic_fullscreen, R.string.console_fullscreen, ink);

        EditText command = activity.findViewById(R.id.et_cmd);
        label(command, 16, ink);
        command.setHint(R.string.mobile_command_hint);
        command.setHintTextColor(muted);
        View field = (View) command.getParent();
        field.setBackgroundResource(R.drawable.bg_website_group);
        field.getLayoutParams().height = dp(52);
        field.setElevation(0);
        icon(R.id.btn_send, R.drawable.ic_mobile_send, accent, R.string.mobile_send_command);
        ImageView bottom = activity.findViewById(R.id.btn_console_scroll_bottom);
        bottom.setBackgroundResource(R.drawable.bg_website_group);
        bottom.setImageTintList(ColorStateList.valueOf(ink));
    }

    private void tool(int id, int drawable, int description, int tint) {
        MaterialButton button = activity.findViewById(id);
        button.setContentDescription(activity.getText(description));
        button.setText(null);
        button.setIconResource(drawable);
        button.setIconTint(ColorStateList.valueOf(tint));
        button.setIconSize(dp(21));
        button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        button.setIconPadding(0);
        button.setPadding(0, 0, 0, 0);
        button.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        button.setElevation(0);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(40)));
    }

    int logColor(String line) {
        if (line.contains("ERROR") || line.contains("Exception")) return danger;
        if (line.contains("WARN") || line.startsWith(">") || line.contains("KodaNet")) return accent;
        if (line.contains("Done (") || line.contains("✓")) return positive;
        return ink;
    }

    private void files() {
        LinearLayout panel = activity.findViewById(R.id.panel_files);
        panel.setBackgroundColor(surface);
        panel.setPadding(dp(17), 0, dp(17), 0);
        View path = activity.findViewById(R.id.files_path_container);
        path.setBackground(null);
        path.getLayoutParams().height = dp(50);
        path.setPaddingRelative(dp(14), 0, 0, 0);
        activity.findViewById(R.id.files_path_prefix).setVisibility(View.GONE);
        activity.findViewById(R.id.files_divider).setVisibility(View.GONE);
        TextView current = activity.findViewById(R.id.tv_files_root);
        label(current, 14, muted);
        current.setSingleLine();
        icon(R.id.btn_files_trash, R.drawable.ic_mobile_trash, ink, R.string.trash_title);
        icon(R.id.btn_import_file, R.drawable.ic_website_plus, accent, R.string.sd_dialog_import_title);

        LinearLayout list = activity.findViewById(R.id.layout_files);
        list.setBackgroundResource(R.drawable.bg_website_group);
        list.setClipToOutline(true);
        list.setPadding(0, dp(5), 0, dp(5));
        ScrollView scroll = (ScrollView) list.getParent();
        scroll.setBackgroundColor(surface);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(0, 0, 0, dp(16));
    }

    View fileRow(ViewGroup parent, File file, boolean up, String message) {
        ItemMobileServerFileBinding row = ItemMobileServerFileBinding.inflate(activity.getLayoutInflater(), parent, false);
        boolean folder = file != null && file.isDirectory();
        row.mobileFileName.setText(up ? activity.getString(R.string.mobile_parent_folder)
                : file == null ? message : file.getName());
        row.mobileFileNext.setVisibility(folder ? View.VISIBLE : View.GONE);
        row.mobileFileIcon.setImageResource(up ? R.drawable.ic_mobile_up
                : folder ? R.drawable.ic_mobile_folder : R.drawable.ic_mobile_file);
        row.mobileFileIcon.setImageTintList(ColorStateList.valueOf(folder ? accent : muted));
        if (file == null) {
            row.mobileFileName.setSingleLine(false);
            row.mobileFileName.setEllipsize(null);
            label(row.mobileFileName, 14, muted);
            row.mobileFileIcon.setVisibility(View.GONE);
            row.getRoot().setFocusable(false);
        } else if (!folder) {
            row.mobileFileSize.setText(Formatter.formatShortFileSize(activity, file.length()));
        }
        return row.getRoot();
    }

    private void plugins() {
        LinearLayout panel = activity.findViewById(R.id.panel_plugins);
        panel.setBackgroundColor(surface);
        panel.setPadding(dp(17), dp(8), dp(17), 0);
        View search = activity.findViewById(R.id.ll_plugin_search_row);
        search.setBackgroundResource(R.drawable.bg_website_group);
        search.getLayoutParams().height = dp(48);
        search.setPaddingRelative(dp(5), 0, dp(4), 0);
        EditText query = activity.findViewById(R.id.et_plugin_search);
        label(query, 15, ink);
        query.setHintTextColor(muted);
        query.setSingleLine();
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setPaddingRelative(dp(10), 0, dp(6), 0);
        query.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
        icon(R.id.btn_plugin_search, R.drawable.ic_mobile_search, ink, R.string.mobile_search);
        activity.findViewById(R.id.btn_addon_source).setContentDescription(activity.getText(R.string.addon_source_title));
        label(activity.findViewById(R.id.tv_jars_empty), 14, muted);
        label(activity.findViewById(R.id.tv_trash_title), 14, muted);
    }

    void addPluginModes(IntConsumer select) {
        LinearLayout panel = activity.findViewById(R.id.panel_plugins);
        activity.findViewById(R.id.fl_plugins_mode).setVisibility(View.GONE);
        TabLayout modes = (TabLayout) activity.getLayoutInflater().inflate(R.layout.view_mobile_addon_modes, panel, false);
        panel.addView(modes, 0);
        WebsiteDesign.addTab(modes, activity.getText(R.string.plugins_mode_install));
        WebsiteDesign.addTab(modes, activity.getText(R.string.plugins_mode_installed));
        modes.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) { select.accept(tab.getPosition()); }
            @Override public void onTabUnselected(TabLayout.Tab tab) {}
            @Override public void onTabReselected(TabLayout.Tab tab) {}
        });
    }

    void pluginRow(View row, boolean installed) {
        row.setBackground(null);
        row.setPaddingRelative(dp(3), dp(12), 0, dp(12));
        ImageView image = row.findViewById(installed ? R.id.iv_jar_icon : R.id.iv_project_icon);
        image.getLayoutParams().width = image.getLayoutParams().height = dp(40);
        image.setBackgroundResource(R.drawable.bg_website_initials);
        image.setClipToOutline(true);
        image.setImageResource(R.drawable.ic_mobile_plugin_placeholder);
        label(row.findViewById(installed ? R.id.tv_jar_name : R.id.tv_project_title), 16, ink);
        label(row.findViewById(installed ? R.id.tv_jar_desc : R.id.tv_project_desc), 13, muted);
        if (installed) {
            label(row.findViewById(R.id.tv_jar_version), 13, muted);
            toggle(row.findViewById(R.id.switch_jar_enabled));
            action(row.findViewById(R.id.btn_jar_trash), danger);
        } else {
            label(row.findViewById(R.id.tv_project_author), 13, muted);
            ImageView download = row.findViewById(R.id.btn_project_download);
            download.setImageResource(R.drawable.ic_mobile_download);
            download.setImageTintList(ColorStateList.valueOf(accent));
            download.setContentDescription(activity.getText(R.string.mobile_download));
        }
    }

    private void action(MaterialButton button, int color) {
        button.setAllCaps(false);
        label(button, 14, color);
        button.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        button.setStrokeWidth(0);
        button.setIconTint(ColorStateList.valueOf(color));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setCornerRadius(dp(14));
    }

    private void toggle(SwitchCompat sw) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{activity.getColor(R.color.koda_orange), muted}));
    }

    private void settings(ServerInstance server) {
        ScrollView panel = activity.findViewById(R.id.panel_settings);
        panel.setBackgroundColor(surface);
        LinearLayout groups = (LinearLayout) panel.getChildAt(0);
        groups.setPadding(dp(17), dp(10), dp(17), dp(10));

        // Use the existing headings outside the rounded groups. Database and native servers
        // have already hidden the sections they do not support.
        for (int i = groups.getChildCount() - 1; i >= 0; i--) {
            if (!(groups.getChildAt(i) instanceof CardView card) || card.getVisibility() == View.GONE) continue;
            card.setCardBackgroundColor(group);
            card.setRadius(dp(26));
            card.setCardElevation(0);
            if (card instanceof MaterialCardView material) material.setStrokeWidth(0);
            LinearLayout body = (LinearLayout) card.getChildAt(0);
            body.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView heading = (TextView) body.getChildAt(0);
            body.removeView(heading);
            label(heading, 14, card.getId() == R.id.card_settings_controls ? danger : muted);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(14));
            lp.bottomMargin = dp(8);
            groups.addView(heading, i, lp);
            styleSettingsRow(body);
        }

        TextView info = activity.findViewById(R.id.tv_settings_info);
        String address = server.isDatabase() ? "127.0.0.1" : OnlineFeatures.available(activity) ? server.getJoinAddress() : "localhost";
        String summary = WebsiteServerUi.version(server);
        if (!server.getModpackName().isEmpty()) summary += " · " + server.getModpackName();
        label(info, 16, ink);
        info.setText(summary);
        LinearLayout body = (LinearLayout) info.getParent();
        View details = activity.getLayoutInflater().inflate(R.layout.view_mobile_server_info, body, false);
        body.addView(details, body.indexOfChild(info) + 1);
        details.<TextView>findViewById(R.id.mobile_server_address).setText(address + ":" + server.getPort());
        TextView path = details.findViewById(R.id.mobile_server_path);
        path.setText(server.getServerDir());
        path.setContentDescription(activity.getString(R.string.sd_file_path_label) + " " + server.getServerDir());

        for (int id : new int[]{R.id.layout_java_runtime, R.id.layout_start_jar, R.id.layout_run_script}) {
            View row = activity.findViewById(id);
            row.setPadding(0, 0, 0, 0);
            row.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
            row.setMinimumHeight(dp(46));
        }
        for (int id : new int[]{R.id.tv_java_runtime, R.id.tv_start_jar, R.id.tv_run_script}) {
            TextView value = activity.findViewById(id);
            label(value, 14, muted);
            value.setMaxWidth(activity.getResources().getDisplayMetrics().widthPixels / 3);
            value.setMaxLines(1);
            value.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        }
        activity.<TextView>findViewById(R.id.btn_settings_update).setText(R.string.sd_check_updates);
        activity.<TextView>findViewById(R.id.tv_settings_ram).setTextColor(accent);
        activity.<TextView>findViewById(R.id.tv_icon_title).setText(R.string.mobile_server_icon);
        activity.<TextView>findViewById(R.id.btn_upload_icon).setText(R.string.mobile_upload_icon);
        activity.<TextView>findViewById(R.id.btn_reset_icon).setText(R.string.run_script_reset);
        ImageView icon = activity.findViewById(R.id.iv_server_icon);
        icon.setBackgroundResource(R.drawable.bg_mobile_field);
        icon.setClipToOutline(true);
        if (icon.getDrawable() == null) icon.setImageResource(R.drawable.ic_mobile_server_placeholder);
    }

    /** The settings form shares the original controls, including dynamically added jobs and switches. */
    void styleSettingsRow(View view) {
        int id = view.getId();
        if (id == R.id.ll_motd_codes || id == R.id.tv_motd_preview
                || id == R.id.ll_schedule || id == R.id.layout_invites) return;
        if (view instanceof SwitchCompat sw) {
            toggle(sw);
        } else if (view instanceof MaterialButton button) {
            boolean destructive = id == R.id.btn_schedule_delete || id == R.id.btn_trash_delete
                    || id == R.id.btn_clear_resource_pack;
            action(button, destructive ? danger : accent);
            if (button.getLayoutParams().width == ViewGroup.LayoutParams.MATCH_PARENT) {
                button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                button.setPadding(0, 0, 0, 0);
                button.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                button.setMinHeight(dp(40));
            }
        } else if (view instanceof EditText edit) {
            edit.setBackgroundResource(R.drawable.bg_mobile_field);
            label(edit, 15, ink);
            edit.setPaddingRelative(dp(10), dp(6), dp(10), dp(6));
            edit.setHintTextColor(muted);
        } else if (view instanceof Spinner spinner) {
            spinner.setBackgroundResource(R.drawable.bg_mobile_field);
            spinner.setClipToOutline(true);
            spinner.setPopupBackgroundDrawable(new ColorDrawable(surface));
        } else if (view instanceof SeekBar bar) {
            ColorStateList orange = ColorStateList.valueOf(activity.getColor(R.color.koda_orange));
            bar.setProgressTintList(orange);
            bar.setThumbTintList(orange);
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(WebsiteDesign.color(activity, R.attr.websiteTrack)));
        } else if (view instanceof TextView text) {
            float size = text.getTextSize() / text.getResources().getDisplayMetrics().scaledDensity;
            if (size > 17) {
                label(text, 20, muted);
            } else if (size < 12.5f || id == R.id.tv_verification_status) {
                label(text, 13, muted);
            } else {
                label(text, 15, ink);
            }
        } else if (view instanceof ImageView image) {
            if (id == R.id.btn_toggle_pass) image.setImageTintList(ColorStateList.valueOf(ink));
        } else if (view instanceof ViewGroup container) {
            if (container.getBackground() instanceof ColorDrawable) {
                container.setBackgroundResource(R.drawable.bg_mobile_field);
            }
            if (container instanceof LinearLayout line) stackSwitches(line);
            for (int i = 0; i < container.getChildCount(); i++) styleSettingsRow(container.getChildAt(i));
            if (id == R.id.btn_del_server || id == R.id.btn_kill) {
                LinearLayout labels = (LinearLayout) container.getChildAt(0);
                ((TextView) labels.getChildAt(0)).setTextColor(danger);
            }
        } else if (view.getClass() == View.class) {
            view.setBackgroundColor(surface);
        }
    }

    // Long gameplay labels need a full row, especially with larger accessibility fonts.
    private void stackSwitches(LinearLayout line) {
        if (line.getOrientation() != LinearLayout.HORIZONTAL || line.getChildCount() != 2) return;
        for (int i = 0; i < 2; i++) {
            if (!(line.getChildAt(i) instanceof LinearLayout half) || half.getChildCount() != 2
                    || !(half.getChildAt(1) instanceof SwitchCompat)) return;
        }
        line.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 2; i++) {
            View half = line.getChildAt(i);
            half.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            half.setMinimumHeight(dp(44));
        }
    }
}
