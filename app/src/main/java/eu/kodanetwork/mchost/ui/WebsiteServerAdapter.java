/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.signature.ObjectKey;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.databinding.ItemServerWebsiteBinding;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.service.KodaServerService;

/** Compact server rows. Expansion follows the server ID when the list is refreshed or recycled. */
public class WebsiteServerAdapter extends RecyclerView.Adapter<WebsiteServerAdapter.VH> {

    public interface OnOpen {
        void onOpen(ServerInstance server);
    }

    private final Context ctx;
    private final OnOpen listener;
    private static final String PAYLOAD_LIVE = "live";

    private final List<ServerInstance> servers = new ArrayList<>();
    private final java.util.Set<String> expanded = new java.util.HashSet<>();
    private String lastStructural = "";
    private String lastLive = "";

    public WebsiteServerAdapter(Context context, List<ServerInstance> initial, OnOpen listener) {
        this.ctx = context;
        this.listener = listener;
        if (initial != null) servers.addAll(initial);
        lastStructural = structuralSignature(servers);
        lastLive = liveSignature(servers);
    }

    public void update(List<ServerInstance> fresh) {
        List<ServerInstance> next = fresh == null ? java.util.Collections.emptyList() : fresh;
        String structural = structuralSignature(next);
        String live = liveSignature(next);
        boolean structuralChanged = !structural.equals(lastStructural);
        boolean liveChanged = !live.equals(lastLive);
        servers.clear();
        servers.addAll(next);
        if (structuralChanged) {
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (ServerInstance server : servers) ids.add(server.getId());
            expanded.retainAll(ids);
            lastStructural = structural;
            lastLive = live;
            notifyDataSetChanged();
        } else if (liveChanged) {
            lastLive = live;
            // only the numbers change: rebind the visible rows with a payload instead
            // of replacing the whole list every second
            for (int i = 0; i < servers.size(); i++) notifyItemChanged(i, PAYLOAD_LIVE);
        }
    }

    /** identity, state and layout fields. a change here needs a full bind. */
    private static String structuralSignature(List<ServerInstance> list) {
        StringBuilder sb = new StringBuilder();
        for (ServerInstance s : list) {
            sb.append(s.getId()).append('|')
                    .append(s.state).append('|')
                    .append(s.getMaxPlayers()).append('|')
                    .append(s.getRamMB()).append('|')
                    .append(s.getType()).append('|')
                    .append(s.getVersion()).append('|')
                    .append(s.isUpdating()).append('|')
                    .append(s.banned).append('|')
                    .append(s.getName()).append('|')
                    .append(s.getJoinAddress()).append('\n');
        }
        return sb.toString();
    }

    /** live numbers. these refresh with a cheap payload bind. */
    private static String liveSignature(List<ServerInstance> list) {
        StringBuilder sb = new StringBuilder();
        for (ServerInstance s : list) {
            sb.append(WebsiteServerUi.players(s)).append('|')
                    .append(s.ramMeasured).append('|')
                    .append(s.ramUsageMB).append('|')
                    .append(WebsiteServerUi.tps(s, System.currentTimeMillis())).append('|')
                    .append(s.getFormattedUptime()).append('\n');
        }
        return sb.toString();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_server_website, parent, false);
        return new VH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        holder.bind(servers.get(position));
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_LIVE)) {
            holder.bindLive(servers.get(position));
        } else {
            super.onBindViewHolder(holder, position, payloads);
        }
    }

    @Override
    public int getItemCount() {
        return servers.size();
    }

    private void send(ServerInstance server, String action) {
        Intent intent = new Intent(ctx, KodaServerService.class);
        intent.setAction(action);
        intent.putExtra(KodaServerService.EXTRA_ID, server.getId());
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
        else ctx.startService(intent);
    }

    private void copyAddress(String address) {
        ClipboardManager clipboard = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("KodaHosting address", address));
        }
    }

    class VH extends RecyclerView.ViewHolder {
        final ItemServerWebsiteBinding row;
        private final Runnable resetCopy;

        VH(View view) {
            super(view);
            row = ItemServerWebsiteBinding.bind(view);
            resetCopy = () -> row.websiteCopyIcon.setImageResource(R.drawable.ic_website_address);
        }

        void bind(ServerInstance server) {
            String name = server.getName() == null || server.getName().trim().isEmpty()
                    ? server.getSubdomain() : server.getName().trim();
            row.tvName.setText(name);
            row.tvAddress.setText(OnlineFeatures.address(ctx, server));
            row.tvVersion.setText(WebsiteServerUi.version(server));
            row.websiteOpenServer.setOnClickListener(v -> listener.onOpen(server));
            row.websiteToggleControls.setOnClickListener(v -> {
                if (!expanded.add(server.getId())) expanded.remove(server.getId());
                bindExpansion(server);
            });
            row.websiteListMemory.setVisibility(server.isDatabase() || server.getType() == ServerInstance.Type.PUMPKIN
                    ? View.GONE : View.VISIBLE);
            row.tvMeta.setVisibility(server.isDatabase() ? View.GONE : View.VISIBLE);
            bindExpansion(server);

            WebsiteServerUi.Status state = WebsiteServerUi.status(server, server.banned);
            bindState(state);
            bindIcon(server, name, state);
            bindLive(server);
            row.btnStart.setOnClickListener(v -> request(server, WebsiteServerUi.Status.STARTING, KodaServerService.ACTION_START));
            row.btnRestart.setOnClickListener(v -> request(server, WebsiteServerUi.Status.RESTARTING, KodaServerService.ACTION_RESTART));
            row.btnStop.setOnClickListener(v -> request(server, WebsiteServerUi.Status.STOPPING, KodaServerService.ACTION_STOP));
            row.websiteCopyRow.removeCallbacks(resetCopy);
            resetCopy.run();
            row.websiteCopyRow.setOnClickListener(v -> {
                copyAddress(OnlineFeatures.address(ctx, server));
                row.websiteCopyIcon.setImageResource(R.drawable.ic_website_check);
                v.removeCallbacks(resetCopy);
                v.postDelayed(resetCopy, 1200);
            });
        }

        private void bindExpansion(ServerInstance server) {
            boolean open = expanded.contains(server.getId());
            row.websiteQuickControls.setVisibility(open ? View.VISIBLE : View.GONE);
            row.websiteExpand.setRotation(open ? 180 : 0);
            androidx.core.view.ViewCompat.setStateDescription(row.websiteToggleControls,
                    ctx.getText(open ? R.string.website_expanded : R.string.website_collapsed));
        }

        private void bindIcon(ServerInstance server, String name, WebsiteServerUi.Status state) {
            String[] words = name == null ? new String[0] : name.split("\\s+");
            StringBuilder initials = new StringBuilder();
            for (int i = 0; i < Math.min(2, words.length); i++) {
                if (!words[i].isEmpty()) initials.appendCodePoint(words[i].codePointAt(0));
            }
            row.websiteInitials.setText(initials.toString().toUpperCase(Locale.ROOT));
            row.websiteInitials.setTextColor(WebsiteDesign.color(ctx, state == WebsiteServerUi.Status.ONLINE
                    ? R.attr.websiteLink : R.attr.websiteMuted));
            File file = server.getServerDir() == null ? null : new File(server.getServerDir(), "server-icon.png");
            if (file != null && file.isFile()) {
                Glide.with(row.ivServerIcon).load(file).signature(new ObjectKey(file.lastModified()))
                        .centerCrop().into(row.ivServerIcon);
            } else {
                Glide.with(row.ivServerIcon).clear(row.ivServerIcon);
            }
        }

        void bindLive(ServerInstance server) {
            boolean showPlayers = !server.isDatabase() && server.state == ServerInstance.State.ONLINE;
            row.tvPlayers.setVisibility(showPlayers ? View.VISIBLE : View.GONE);
            if (showPlayers) row.tvPlayers.setText(WebsiteServerUi.players(server) + " / " + server.getMaxPlayers());
            WebsiteServerUi.bindMemory(server, row.tvRam, row.pbRam);
            row.tvMeta.setText(ctx.getString(R.string.website_meta, server.getFormattedUptime(),
                    WebsiteServerUi.tps(server, System.currentTimeMillis())));
        }

        private void bindState(WebsiteServerUi.Status state) {
            state.bind(row.websiteState);
            row.websiteToggleControls.setContentDescription(row.tvName.getText() + ", "
                    + row.websiteState.getText() + ", " + ctx.getString(R.string.controls));
            boolean start = state == WebsiteServerUi.Status.OFFLINE || state == WebsiteServerUi.Status.CRASHED;
            boolean online = state == WebsiteServerUi.Status.ONLINE;
            row.btnStart.setVisibility(start ? View.VISIBLE : View.GONE);
            row.btnRestart.setVisibility(online ? View.VISIBLE : View.GONE);
            row.btnStop.setVisibility(online || state == WebsiteServerUi.Status.STARTING ? View.VISIBLE : View.GONE);
        }

        private void request(ServerInstance server, WebsiteServerUi.Status pending, String action) {
            bindState(pending);
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(ctx, 40);
            send(server, action);
        }
    }
}
