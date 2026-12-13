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
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.NetworkMonitorManager;

/** Only remote features follow internet availability. Server power and local data stay independent. */
public final class OnlineFeatures implements Consumer<Boolean> {
    public interface Listener {
        void onInternetChanged(boolean online);
    }

    private final Activity host;
    private final ArrayList<View> controls = new ArrayList<>();
    private final Map<View, Boolean> enabled = new IdentityHashMap<>();
    private final Map<View, Float> opacity = new IdentityHashMap<>();
    private final ArrayList<View> grayed = new ArrayList<>();
    private final ViewTreeObserver.OnGlobalLayoutListener layout = this::disableControls;
    private final View content;
    private static final Paint GRAY = new Paint();

    static {
        ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(0);
        GRAY.setColorFilter(new ColorMatrixColorFilter(matrix));
    }

    public static boolean available(Context context) {
        return NetworkMonitorManager.isInternetAvailable(context);
    }

    static String address(Context context, ServerInstance server) {
        return available(context) ? server.getJoinAddress() : "localhost:" + server.getPort();
    }

    public OnlineFeatures(Activity host) {
        this.host = host;
        content = host.findViewById(android.R.id.content);
        if (host instanceof MainActivity) {
            add(R.id.fab_add, R.id.btn_new_server, R.id.btn_notifications, R.id.view_notif_badge,
                    R.id.vps_status_bar);
        } else if (host instanceof SettingsActivity) {
            add(R.id.card_account, R.id.ll_linked_accounts_container, R.id.btn_generate_code,
                    R.id.btn_my_tickets, R.id.btn_report_bug, R.id.btn_report_server, R.id.btn_ask_ai_help,
                    R.id.btn_github, R.id.btn_delete_servers, R.id.btn_revoke_tos,
                    R.id.row_lobby_remote, R.id.layout_gemini_settings,
                    R.id.btn_2fa_toggle, R.id.btn_2fa_set_password, R.id.btn_dev_nick_sync);
        } else if (host instanceof ServerDetailActivity detail) {
            add(R.id.btn_server_ai, R.id.btn_dl_jar, R.id.btn_settings_update, R.id.btn_dashboard_update,
                    R.id.btn_custom_dns_wizard, R.id.btn_verify_domain, R.id.btn_link_domain, R.id.btn_change_dns_hibernated,
                    R.id.btn_create_invite, R.id.layout_invites, R.id.row_bedrock, R.id.row_voicechat,
                    R.id.row_kodadash, R.id.row_mcp, R.id.layout_kodadash, R.id.btn_transfer_device,
                    R.id.btn_hibernate, R.id.btn_wake_up_dash, R.id.btn_del_server, R.id.btn_delete,
                    R.id.row_settings_version, R.id.btn_search_modrinth, R.id.btn_upload_resource_pack,
                    R.id.panel_plugins);
            View addons = detail.addonsTab();
            if (addons != null) controls.add(addons);
        } else if (host instanceof PraetorVersionActivity) {
            add(R.id.btn_confirm, R.id.btn_without_backup);
        } else if (host instanceof CrisisSupportActivity) {
            add(R.id.btn_crisis_support, R.id.btn_crisis_discord, R.id.btn_crisis_krisenchat, R.id.btn_crisis_findhelp);
        } else if (host instanceof WelcomeActivity) {
            add(R.id.btn_account_login, R.id.btn_account_register, R.id.ll_recovery_actions);
        } else if (host instanceof eu.kodanetwork.mchost.extension.ExtensionsActivity) {
            add(R.id.sv_ext_store);
        } else if (requiresInternet(host) && content != null) {
            // Keep any unsent form data when a connection drops on an online-only screen.
            controls.add(content);
        }
        if (!controls.isEmpty() || host instanceof Listener) NetworkMonitorManager.observe(host, this);
    }

    private static boolean requiresInternet(Activity host) {
        return host instanceof CreateServerActivity || host instanceof UpdateServerActivity
                || host instanceof DeleteServerActivity || host instanceof DownloadJreActivity
                || host instanceof CustomDnsWizardActivity || host instanceof CreateSupportTicketActivity
                || host instanceof SupportChatActivity || host instanceof SupportTicketListActivity
                || host instanceof NotificationsActivity || host instanceof PersonalChatActivity
                || host instanceof DevicesActivity || host instanceof DataRequestActivity
                || host instanceof AiHelpActivity || host instanceof AttachmentViewerActivity
                || host instanceof eu.kodanetwork.mchost.ui.design.LoginPageActivity
                || host instanceof eu.kodanetwork.mchost.ui.design.RegisterPageActivity
                || host instanceof eu.kodanetwork.mchost.ui.design.CompleteSetupPageActivity
                || host instanceof eu.kodanetwork.mchost.ui.design.CheckoutPageActivity;
    }

    private void add(int... ids) {
        for (int id : ids) {
            View view = host.findViewById(id);
            if (view == null) continue;
            // Do not dim a button twice when its containing row is also disabled.
            android.view.ViewParent parent = view.getParent();
            while (parent != null && !controls.contains(parent)) parent = parent.getParent();
            if (parent == null) controls.add(view);
        }
    }

    @Override public void accept(Boolean online) {
        if (host.isFinishing() || host.isDestroyed()) return;
        if (online) {
            restore();
        } else {
            disableControls();
            if (content != null) content.getViewTreeObserver().addOnGlobalLayoutListener(layout);
        }
        if (host instanceof Listener listener) listener.onInternetChanged(online);
    }

    private void disableControls() {
        for (View view : controls) {
            if (!opacity.containsKey(view)) {
                opacity.put(view, view.getAlpha());
                if (view.getLayerType() == View.LAYER_TYPE_NONE) {
                    view.setLayerType(View.LAYER_TYPE_HARDWARE, GRAY);
                    grayed.add(view);
                }
            }
            float alpha = Math.min(.38f, opacity.get(view));
            if (view.getAlpha() != alpha) view.setAlpha(alpha);
            disableTree(view);
        }
    }

    private void disableTree(View view) {
        if (view.getId() == R.id.btn_back || view.getId() == R.id.btn_personal_back) return;
        if (!enabled.containsKey(view)) enabled.put(view, view.isEnabled());
        if (view.isEnabled()) view.setEnabled(false);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) disableTree(group.getChildAt(i));
        }
    }

    private void restore() {
        if (content != null) content.getViewTreeObserver().removeOnGlobalLayoutListener(layout);
        enabled.forEach(View::setEnabled);
        enabled.clear();
        opacity.forEach(View::setAlpha);
        opacity.clear();
        for (View v : grayed) v.setLayerType(View.LAYER_TYPE_NONE, null);
        grayed.clear();
    }

    public void stop() {
        NetworkMonitorManager.removeObserver(this);
        restore();
    }

    /** For dynamically created controls and sheets outside the activity's main view tree. */
    public static void onlyOnline(View view) {
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            boolean disabled;
            boolean enabled;
            float alpha;
            int layer;
            final Consumer<Boolean> changed = online -> {
                if (!online && !disabled) {
                    enabled = view.isEnabled();
                    alpha = view.getAlpha();
                    layer = view.getLayerType();
                    view.setEnabled(false);
                    view.setAlpha(Math.min(alpha, .38f));
                    if (layer == View.LAYER_TYPE_NONE) view.setLayerType(View.LAYER_TYPE_HARDWARE, GRAY);
                    disabled = true;
                } else if (online && disabled) {
                    view.setEnabled(enabled);
                    view.setAlpha(alpha);
                    if (layer == View.LAYER_TYPE_NONE) view.setLayerType(layer, null);
                    disabled = false;
                }
            };
            @Override public void onViewAttachedToWindow(View v) { NetworkMonitorManager.observe(v.getContext(), changed); }
            @Override public void onViewDetachedFromWindow(View v) {
                NetworkMonitorManager.removeObserver(changed);
                changed.accept(true);
            }
        });
    }

    public static void dismissOffline(Dialog dialog) {
        if (dialog.getWindow() == null) return;
        View decor = dialog.getWindow().getDecorView();
        decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            final Consumer<Boolean> changed = online -> {
                if (!online) decor.post(dialog::dismiss);
            };
            @Override public void onViewAttachedToWindow(View v) { NetworkMonitorManager.observe(v.getContext(), changed); }
            @Override public void onViewDetachedFromWindow(View v) { NetworkMonitorManager.removeObserver(changed); }
        });
    }
}
