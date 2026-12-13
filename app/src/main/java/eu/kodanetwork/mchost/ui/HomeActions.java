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
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.ThemeHelper;

/** Secondary home actions share one labelled, scrollable menu. */
final class HomeActions {
    private HomeActions() {}

    static void bind(Activity host) {
        View more = host.findViewById(R.id.btn_more);
        if (more != null) more.setOnClickListener(v -> show(host));
    }

    private static void show(Activity host) {
        KodaSheet menu = KodaSheet.create(host, host.getString(R.string.website_more));
        online(menu, R.id.btn_support_main, R.string.support, () -> support(host));
        menu.row(host.getString(R.string.website_debug_log), null, false, v -> {
            menu.sheet.dismiss();
            host.startActivity(new Intent(host, DebugLogActivity.class));
        }).setId(R.id.btn_debug_log);

        View database = menu.row(host.getString(R.string.new_database),
                host.getString(R.string.disabled), false, v -> {
                    menu.sheet.dismiss();
                    DatabaseCreationNotice.show(host);
                });
        database.setId(R.id.fab_add_db);
        database.setAlpha(.65f);

        online(menu, R.id.btn_discord_main, R.string.home_discord,
                () -> browse(host, "https://discord.gg/e5axQpq3xp"));
        online(menu, R.id.btn_github_main, R.string.home_github,
                () -> browse(host, "https://github.com/libredroid-project/KodaNetwork"));
        online(menu, R.id.btn_donate_main, R.string.website_donate,
                () -> browse(host, "https://ko-fi.com/kodahosting"));
        menu.show();
        ThemeHelper.apply(menu.sheet);
    }

    private static void online(KodaSheet menu, int id, int label, Runnable action) {
        View row = menu.row(menu.root.getContext().getString(label), null, false, v -> {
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

    private static void support(Activity host) {
        SupportSelectionDialog dialog = new SupportSelectionDialog(host,
                new SupportSelectionDialog.SupportDialogListener() {
                    private void ticket(String type) {
                        if (OnlineFeatures.available(host)) {
                            host.startActivity(new Intent(host, CreateSupportTicketActivity.class)
                                    .putExtra("TICKET_TYPE", type));
                        }
                    }

                    @Override public void onReportBugClicked() { ticket("BUG"); }
                    @Override public void onReportServerClicked() { ticket("SERVER_REPORT"); }
                    @Override public void onQuestionClicked() { ticket("QUESTION"); }
                    @Override public void onIdeaClicked() { ticket("IDEA"); }
                    @Override public void onMyTicketsClicked() {
                        if (OnlineFeatures.available(host)) {
                            host.startActivity(new Intent(host, SupportTicketListActivity.class));
                        }
                    }
                });
        OnlineFeatures.dismissOffline(dialog);
        dialog.show();
    }
}
