// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.Toast;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.network.supabase.SupabaseAuth;
import eu.kodanetwork.mchost.ui.design.LoginPageActivity;
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.PersonalSupport;

/** The home support menu has two entries, even when a personal chat is open. */
final class SupportSheets {
    private SupportSheets() {}

    static void show(Activity host) {
        KodaSheet menu = KodaSheet.menu(host, host.getString(R.string.support), null).compactRows();
        menu.row(R.drawable.ic_lucide_ticket, host.getString(R.string.my_tickets), null, false,
                v -> myTickets(host, menu, v)).setId(R.id.btn_my_tickets);
        menu.row(R.drawable.ic_tool_new_chat, host.getString(R.string.home_new_ticket), null, false, v -> {
            if (!OnlineFeatures.available(host)) return;
            menu.sheet.dismiss();
            chooseType(host);
        }).setId(R.id.btn_new_ticket);
        OnlineFeatures.dismissOffline(menu.sheet);
        menu.showStyled();
    }

    private static void myTickets(Activity host, KodaSheet menu, View row) {
        if (!OnlineFeatures.available(host)) return;
        if (SupabaseAuth.isLoggedIn(host)) {
            menu.sheet.dismiss();
            host.startActivity(new Intent(host, SupportTicketListActivity.class));
            return;
        }
        // Signed-out users can still resume an existing chat from the crisis screen.
        row.setEnabled(false);
        android.widget.TextView label = row.findViewById(R.id.tool_row_title);
        label.setText(R.string.personal_chat_opening);
        PersonalSupport.findExisting(host, id -> {
            if (!active(host, menu)) return;
            menu.sheet.dismiss();
            if (id == null) login(host);
            else host.startActivity(new Intent(host, PersonalChatActivity.class).putExtra("TICKET_ID", id));
        }, () -> {
            if (!active(host, menu)) return;
            row.setEnabled(true);
            label.setText(R.string.my_tickets);
            Toast.makeText(host, R.string.personal_chat_open_failed, Toast.LENGTH_SHORT).show();
        });
    }

    private static boolean active(Activity host, KodaSheet menu) {
        return !host.isFinishing() && !host.isDestroyed() && menu.sheet.isShowing()
                && OnlineFeatures.available(host);
    }

    private static void login(Activity host) {
        Toast.makeText(host, R.string.chat_login_needed, Toast.LENGTH_LONG).show();
        host.startActivity(new Intent(host, LoginPageActivity.class));
    }

    private static void chooseType(Activity host) {
        KodaSheet menu = KodaSheet.menu(host, host.getString(R.string.home_ticket_type), null).compactRows();
        type(host, menu, R.id.btn_report_bug, R.drawable.ic_tool_bug, R.string.report_bug, "BUG");
        type(host, menu, R.id.btn_report_server, R.drawable.ic_tool_flag, R.string.report_server, "SERVER_REPORT");
        type(host, menu, R.id.btn_question, R.drawable.ic_tool_help, R.string.question, "QUESTION");
        type(host, menu, R.id.btn_idea, R.drawable.ic_tool_idea, R.string.idea, "IDEA");
        OnlineFeatures.dismissOffline(menu.sheet);
        menu.showStyled();
    }

    private static void type(Activity host, KodaSheet menu, int id, int icon, int title, String type) {
        menu.row(icon, host.getString(title), null, false, v -> {
            if (!OnlineFeatures.available(host)) return;
            menu.sheet.dismiss();
            if (!SupabaseAuth.isLoggedIn(host)) {
                login(host);
                return;
            }
            host.startActivity(new Intent(host, CreateSupportTicketActivity.class).putExtra("TICKET_TYPE", type));
        }).setId(id);
    }
}
