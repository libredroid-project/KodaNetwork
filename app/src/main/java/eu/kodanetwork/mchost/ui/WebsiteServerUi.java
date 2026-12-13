// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Locale;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;

/** Shared presentation for the server list and the open server. */
final class WebsiteServerUi {
    private WebsiteServerUi() {}

    enum Status {
        ONLINE(R.string.status_online),
        STARTING(R.string.status_starting),
        RESTARTING(R.string.status_restarting),
        STOPPING(R.string.status_stopping),
        INSTALLING(R.string.status_installing),
        SETTING_UP(R.string.status_setting_up),
        UPDATING(R.string.website_updating),
        CRASHED(R.string.status_crashed),
        BANNED(R.string.status_banned),
        HIBERNATED(R.string.status_hibernated),
        OFFLINE(R.string.status_offline);

        final int label;

        Status(int label) {
            this.label = label;
        }

        void bind(TextView text) {
            text.setText(label);
            text.setTextColor(WebsiteDesign.color(text.getContext(),
                    this == OFFLINE ? R.attr.websiteMuted : R.attr.websiteLink));
            text.setFontVariationSettings(this == OFFLINE ? "'wght' 400" : "'wght' 600");
            text.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    this == ONLINE ? R.drawable.website_online : 0, 0, 0, 0);
        }
    }

    static Status status(ServerInstance server, boolean banned) {
        if (banned) return Status.BANNED;
        if (server.isUpdating()) return Status.UPDATING;
        return switch (server.state) {
            case ONLINE -> Status.ONLINE;
            case STARTING -> Status.STARTING;
            case RESTARTING -> Status.RESTARTING;
            case STOPPING -> Status.STOPPING;
            case INSTALLING -> Status.INSTALLING;
            case SETTING_UP -> Status.SETTING_UP;
            case CRASHED -> Status.CRASHED;
            case HIBERNATED -> Status.HIBERNATED;
            case OFFLINE -> Status.OFFLINE;
        };
    }

    static String version(ServerInstance server) {
        String version = server.getVersion() == null ? "" : server.getVersion().trim();
        return (server.getTypeDisplayName() + " " + version).trim();
    }

    static int players(ServerInstance server) {
        if (server.state != ServerInstance.State.ONLINE) return 0;
        int named = server.onlinePlayerNames == null ? 0 : server.onlinePlayerNames.size();
        return named > 0 ? named : Math.max(0, server.onlinePlayers);
    }

    static String tps(ServerInstance server, long now) {
        // The console fallback runs once a minute. Don't present its initial 20 as a sample.
        if (server.state != ServerInstance.State.ONLINE || server.lastTpsSampleAt <= 0
                || now - server.lastTpsSampleAt > 90_000L) return "—";
        return String.format(Locale.US, "%.1f", server.currentTps);
    }

    static String memory(int used, int total, boolean measured) {
        if (total <= 0) return "—";
        // Keep fractional allocations exact, including 1.5 GB and 2.25 GB.
        if (total >= 1024 && total % 256 == 0) {
            String limit = (total % 1024 == 0 ? Integer.toString(total / 1024)
                    : Float.toString(total / 1024f)) + " GB";
            return measured ? String.format(Locale.US, "%.1f / %s", Math.max(0, used) / 1024.0, limit) : limit;
        }
        return (measured ? Math.max(0, used) + " / " : "") + total + " MB";
    }

    static void bindMemory(ServerInstance server, TextView label, ProgressBar bar) {
        int total = server.getRamMB();
        int used = Math.max(0, server.ramUsageMB);
        boolean measured = server.state == ServerInstance.State.ONLINE && server.ramMeasured && total > 0;
        label.setText(memory(used, total, measured));
        bar.setVisibility(measured ? View.VISIBLE : View.GONE);
        if (measured) {
            bar.setMax(total);
            bar.setProgress(Math.min(total, used));
        }
    }
}
