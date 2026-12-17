// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.Toast;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.HapticUtil;
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.ThemeHelper;

/** Secondary home actions share one labelled, scrollable menu. */
final class HomeActions {
    private static final String DISCORD = "https://discord.gg/e5axQpq3xp";
    private static final String GITHUB = "https://github.com/libredroid-project/KodaNetwork";

    private HomeActions() {}

    static void bind(Activity host) {
        View more = host.findViewById(R.id.btn_more);
        if (more instanceof android.widget.ImageView icon) more.setOnClickListener(v -> HomeIconMotion.waveMore(icon, () -> show(host)));
        else if (more != null) more.setOnClickListener(v -> show(host));
    }

    static void bindWebsite(Activity host, Runnable closePanel) {
        bindPanelAction(host, R.id.btn_import, closePanel,
                () -> host.startActivity(new Intent(host, ImportServerActivity.class)));
        bindPanelAction(host, R.id.test_menu, closePanel, () -> TestServers.show(host));
        bindPanelAction(host, R.id.btn_support_main, closePanel, () -> SupportSheets.show(host));
        bindPanelAction(host, R.id.btn_donate_main, closePanel, () -> donate(host));
        bindPanelAction(host, R.id.btn_discord_main, closePanel, () -> browse(host, DISCORD));
        bindPanelAction(host, R.id.btn_github_main, closePanel, () -> browse(host, GITHUB));
        bindPanelAction(host, R.id.btn_debug_log, closePanel,
                () -> host.startActivity(new Intent(host, DebugLogActivity.class)));
    }

    private static void bindPanelAction(Activity host, int id, Runnable closePanel, Runnable action) {
        View button = host.findViewById(id);
        if (button == null) return;
        boolean online = id != R.id.btn_debug_log && id != R.id.test_menu;
        if (online) OnlineFeatures.onlyOnline(button);
        button.setOnClickListener(v -> {
            closePanel.run();
            if (online && !OnlineFeatures.available(host)) return;
            HapticUtil.forceVibrate(host, id == R.id.btn_discord_main || id == R.id.btn_github_main ? 20 : 80);
            action.run();
        });
    }

    static void show(Activity host) {
        KodaSheet menu = KodaSheet.menu(host, host.getString(R.string.website_more), null).compactRows();
        online(menu, R.id.btn_import, R.drawable.sleek_ic_folder, R.string.iw_title,
                () -> host.startActivity(new Intent(host, ImportServerActivity.class)));
        menu.row(R.drawable.ic_tool_test,host.getString(R.string.test_servers),null,false,v -> {
            menu.sheet.dismiss();
            TestServers.show(host);
        }).setId(R.id.test_menu);
        online(menu, R.id.btn_support_main, R.drawable.ic_tool_support, R.string.support,
                () -> SupportSheets.show(host));
        menu.row(R.drawable.ic_lucide_log, host.getString(R.string.website_debug_log), null, false, v -> {
            menu.sheet.dismiss();
            host.startActivity(new Intent(host, DebugLogActivity.class));
        }).setId(R.id.btn_debug_log);

        View database = menu.row(R.drawable.ic_tool_database, host.getString(R.string.new_database),
                host.getString(R.string.disabled), false, v -> {
                    menu.sheet.dismiss();
                    DatabaseCreationNotice.show(host);
                });
        database.setId(R.id.fab_add_db);
        database.setAlpha(.65f);

        online(menu, R.id.btn_discord_main, R.drawable.ic_si_discord, R.string.home_discord,
                () -> browse(host, DISCORD));
        online(menu, R.id.btn_github_main, R.drawable.ic_si_github, R.string.home_github,
                () -> browse(host, GITHUB));
        online(menu, R.id.btn_donate_main, R.drawable.ic_lucide_coffee, R.string.website_donate,
                () -> donate(host));
        menu.showStyled();
    }

    private static void donate(Activity host) {
        KodaSheet sheet = KodaSheet.menu(host, host.getString(R.string.website_donate),
                host.getString(R.string.home_donate_message));
        android.widget.ImageView coffee = new android.widget.ImageView(host);
        coffee.setId(R.id.tool_row_icon);
        coffee.setImageResource(R.drawable.ic_lucide_coffee);
        coffee.setColorFilter(host.getColor(ThemeHelper.isLightMode(host) ? R.color.card_icon_light : R.color.card_icon));
        coffee.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sheet.accessory(coffee);
        sheet.primary(host.getString(R.string.home_open_kofi), v -> {
            if (!OnlineFeatures.available(host)) return;
            sheet.sheet.dismiss();
            browse(host, "https://ko-fi.com/kodahosting");
        }).setId(R.id.btn_open_kofi);
        sheet.secondary(host.getString(R.string.sd_action_cancel), v -> sheet.sheet.dismiss())
                .setId(R.id.btn_dialog_cancel);
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.showStyled();
    }

    private static void online(KodaSheet menu, int id, int icon, int label, Runnable action) {
        View row = menu.row(icon, menu.root.getContext().getString(label), null, false, v -> {
            if (!OnlineFeatures.available(v.getContext())) return;
            menu.sheet.dismiss();
            action.run();
        });
        row.setId(id);
        OnlineFeatures.onlyOnline(row);
    }

    private static void browse(Activity host, String url) {
        try {
            host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(host, url, Toast.LENGTH_LONG).show();
        }
    }
}
