// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.ThemeHelper;

/** Developer options. Only inflate views, never start the activities that enforce a restriction. */
final class BlockPreviews {
    private BlockPreviews() {}

    static void bind(Activity host) {
        View button = host.findViewById(R.id.btn_dev_preview_blocks);
        if (button != null) button.setOnClickListener(v -> show(host));
    }

    private static void show(Activity host) {
        KodaSheet menu = KodaSheet.create(host, host.getString(R.string.preview_blocks),
                host.getString(R.string.preview_safe)).tall();
        for (BootState.Check check : BootState.Check.values()) {
            menu.row(host.getString(StartupGate.label(check)), null, false,
                    v -> failure(host, check, false));
        }
        menu.row(host.getString(R.string.preview_timeout), null, false,
                v -> failure(host, BootState.Check.SERVICE, true));
        menu.row(host.getString(R.string.new_database), null, false,
                v -> DatabaseCreationNotice.show(host));
        screen(menu, R.string.ban_title, R.layout.activity_banned);
        screen(menu, R.string.region_blocked_title, R.layout.activity_banned);
        screen(menu, R.string.preview_device_block, R.layout.activity_scary_banned);
        screen(menu, R.string.preview_debugging, R.layout.activity_debug_warning);
        screen(menu, R.string.preview_security, R.layout.activity_praetor_warning);
        screen(menu, R.string.preview_maintenance, R.layout.activity_maintenance);
        screen(menu, R.string.preview_overload, R.layout.activity_infra_overload);
        screen(menu, R.string.tutorial_tos_title, R.layout.dialog_tos);
        screen(menu, R.string.praetor_update_title, R.layout.dialog_praetor_update);
        screen(menu, R.string.preview_version, R.layout.activity_praetor_version);
        menu.show();
        ThemeHelper.apply(menu.sheet);
    }

    // Use a fresh state with no connection to the live gate, workers or preferences.
    static void failure(Activity host, BootState.Check failed, boolean timeout) {
        BootState sample = new BootState();
        for (BootState.Check check : BootState.Check.values()) {
            if (timeout && check == failed) continue;
            sample.record(check, check != failed);
        }
        if (timeout) sample.timeout();
        int title = timeout ? R.string.preview_timeout : sample.offline()
                ? R.string.sd_toast_no_internet : R.string.startup_unavailable;
        KodaSheet notice = KodaSheet.create(host, host.getString(title),
                host.getString(R.string.preview_only));
        notice.text(host.getString(StartupGate.problem(failed)), 0xFFE0DEDB);
        if (sample.status() == BootState.Status.WARNING) {
            notice.secondary(host.getString(R.string.startup_continue), v -> notice.sheet.dismiss());
        }
        int action = sample.offline() ? R.string.continue_offline : R.string.devices_retry;
        notice.primary(host.getString(action), v -> notice.sheet.dismiss());
        notice.show();
        ThemeHelper.apply(notice.sheet);
    }

    private static void screen(KodaSheet menu, int title, int layout) {
        Activity host = (Activity) menu.root.getContext();
        menu.row(host.getString(title), null, false, v -> {
            Dialog preview = eu.kodanetwork.mchost.ui.ActionMotion.track(new Dialog(host, R.style.Theme_KodaNetwork));
            preview.setContentView(R.layout.dialog_block_preview);
            ViewGroup content = preview.findViewById(R.id.preview_content);
            host.getLayoutInflater().inflate(layout, content);
            if (title == R.string.region_blocked_title) {
                ((TextView) content.findViewById(R.id.bannedSubtitleText)).setText(title);
                ((TextView) content.findViewById(R.id.bannedReasonText)).setText(R.string.region_blocked_body);
                content.findViewById(R.id.bannedHwidText).setVisibility(View.GONE);
            }
            preview.findViewById(R.id.preview_close).setOnClickListener(close -> preview.dismiss());
            preview.show();
        });
    }
}
