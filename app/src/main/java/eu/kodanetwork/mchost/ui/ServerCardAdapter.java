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

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.service.KodaServerService;

public class ServerCardAdapter extends RecyclerView.Adapter<ServerCardAdapter.VH> {

    public interface Click { void on(ServerInstance s, View origin); }

    private static final java.util.Map<String, android.graphics.Bitmap> iconCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static final String PAYLOAD_LIVE = "live";
    private List<ServerInstance> data = new ArrayList<>();
    private final Context ctx;
    private final Click click;
    private KodaServerService svc;
    private final java.util.Set<String> introDone = new java.util.HashSet<>();
    private String lastStructural = "";
    private String lastLive = "";

    public ServerCardAdapter(Context c, Click cl) {
        ctx = c;
        click = cl;
        lastStructural = structuralSignature(data);
        lastLive = liveSignature(data);
    }

    public void setData(List<ServerInstance> d) {
        List<ServerInstance> next = d == null ? java.util.Collections.emptyList() : new ArrayList<>(d);
        String structural = structuralSignature(next);
        String live = liveSignature(next);
        boolean structuralChanged = !structural.equals(lastStructural);
        boolean liveChanged = !live.equals(lastLive);
        data = next;
        if (structuralChanged) {
            lastStructural = structural;
            lastLive = live;
            notifyDataSetChanged();
        } else if (liveChanged) {
            lastLive = live;
            for (int i = 0; i < data.size(); i++) notifyItemChanged(i, PAYLOAD_LIVE);
        }
    }

    public void setService(KodaServerService s)  { svc = s; }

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
                    .append(s.getJoinAddress()).append('|')
                    .append(s.isDatabase()).append('\n');
        }
        return sb.toString();
    }

    private static String liveSignature(List<ServerInstance> list) {
        StringBuilder sb = new StringBuilder();
        for (ServerInstance s : list) {
            sb.append(s.onlinePlayers).append('|')
                    .append(s.onlinePlayerNames == null ? 0 : s.onlinePlayerNames.size()).append('|')
                    .append(s.ramMeasured).append('|')
                    .append(s.ramUsageMB).append('|')
                    .append(s.currentTps).append('|')
                    .append(s.getFormattedUptime()).append('\n');
        }
        return sb.toString();
    }

    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
        boolean terminalEnabled = eu.kodanetwork.mchost.App.getPrefs(ctx).getBoolean("dev_terminal_enabled", false);
        boolean m3Enabled = eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(ctx);
        // the release card is the same in light and dark mode. the redesigned v2 card
        // stays behind the "Neue Server-Karten" developer toggle until it is ready.
        boolean v2CardsDark = eu.kodanetwork.mchost.App.getPrefs(ctx).getBoolean("dev_v2_cards_dark", false);
        int layoutId;
        if (terminalEnabled) {
            layoutId = R.layout.item_server_terminal;
        } else if (m3Enabled) {
            layoutId = R.layout.item_server_m3;
        } else if (v2CardsDark) {
            layoutId = R.layout.item_server;
        } else {
            layoutId = R.layout.item_server_legacy;
        }
        View v = LayoutInflater.from(ctx).inflate(layoutId, p, false);
        // cap the card width on tablets/landscape and center it instead of
        // stretching it across the whole screen
        int screenDp = Math.round(p.getResources().getDisplayMetrics().widthPixels
                / p.getResources().getDisplayMetrics().density);
        if (screenDp >= 900) {
            int maxPx = Math.round(600 * p.getResources().getDisplayMetrics().density);
            android.view.ViewGroup.MarginLayoutParams lp =
                    (android.view.ViewGroup.MarginLayoutParams) v.getLayoutParams();
            lp.width = maxPx;
            lp.leftMargin = lp.rightMargin =
                    Math.max(0, (p.getWidth() == 0 ? p.getResources().getDisplayMetrics().widthPixels : p.getWidth()) / 2 - maxPx / 2);
            v.setLayoutParams(lp);
        }
        return new VH(v);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int i) {
        ServerInstance item = data.get(i);
        // a status refresh rebinds the same card again; only the first appearance animates
        if (introDone.size() < 8 && !introDone.contains(item.getId())) {
            introDone.add(item.getId());
            eu.kodanetwork.mchost.util.KodaMotion.revealItem(h.itemView, introDone.size() - 1);
        }
        h.bind(item);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int i, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_LIVE)) {
            h.bindLive(data.get(i));
        } else {
            super.onBindViewHolder(h, i, payloads);
        }
    }
    @Override public int  getItemCount() { return data.size(); }

    class VH extends RecyclerView.ViewHolder {
        TextView name, badge, type, ver, ram, addr, players;
        View dot, statusLine;
        android.widget.ProgressBar pbRam;
        com.google.android.material.button.MaterialButton btnAction;
        TextView startAction, restartAction, stopAction;
        android.widget.ProgressBar startSpin, restartSpin, stopSpin;
        StatusRingFrame statusFrame;
        android.widget.ImageView ivServerIcon;
        TextView tvBattery, tvUptime;
        // v2 card elements (item_server.xml, null in the terminal/m3 variants)
        TextView chipVersion;
        eu.kodanetwork.mchost.util.MiniChartView chartTps, chartRam;
        android.widget.LinearLayout layoutAvatars;
        View statusPill, cardFace;

        VH(View v) {
            super(v);
            name    = v.findViewById(R.id.tv_name);
            badge   = v.findViewById(R.id.tv_badge);
            type    = v.findViewById(R.id.tv_type);
            ver     = v.findViewById(R.id.tv_ver);
            ram     = v.findViewById(R.id.tv_ram);
            addr    = v.findViewById(R.id.tv_addr);
            players = v.findViewById(R.id.tv_players);
            dot     = v.findViewById(R.id.dot);
            pbRam   = v.findViewById(R.id.pb_ram);
            btnAction = v.findViewById(R.id.btn_action);
            startAction = v.findViewById(R.id.btn_start_action);
            restartAction = v.findViewById(R.id.btn_restart_action);
            stopAction = v.findViewById(R.id.btn_stop_action);
            startSpin = v.findViewById(R.id.pb_start_spin);
            restartSpin = v.findViewById(R.id.pb_restart_spin);
            stopSpin = v.findViewById(R.id.pb_stop_spin);
            if (startAction != null) startAction.setTag(R.id.tag_themed, "BLOCKED");
            if (restartAction != null) restartAction.setTag(R.id.tag_themed, "BLOCKED");
            if (stopAction != null) stopAction.setTag(R.id.tag_themed, "BLOCKED");
            if (startSpin != null) startSpin.setTag(R.id.tag_themed, "BLOCKED");
            if (restartSpin != null) restartSpin.setTag(R.id.tag_themed, "BLOCKED");
            if (stopSpin != null) stopSpin.setTag(R.id.tag_themed, "BLOCKED");
            statusFrame = v.findViewById(R.id.icon_status_frame);
            ivServerIcon = v.findViewById(R.id.iv_server_icon);
            tvBattery = v.findViewById(R.id.tv_battery);
            statusLine = v.findViewById(R.id.status_line);
            tvUptime = v.findViewById(R.id.tv_uptime);
            chipVersion = v.findViewById(R.id.chip_version);
            chartTps = v.findViewById(R.id.chart_tps);
            chartRam = v.findViewById(R.id.chart_ram);
            layoutAvatars = v.findViewById(R.id.layout_avatars);
            statusPill = dot != null ? (View) dot.getParent() : null;
            cardFace = v.findViewById(R.id.container_main);
        }

        /** colored avatar circle with a letter (v2 card footer). */
        private android.view.View makeAvatar(String label, int bgColor, boolean wide, boolean isLight) {
            float d = ctx.getResources().getDisplayMetrics().density;
            android.widget.TextView av = new android.widget.TextView(ctx);
            av.setText(label);
            av.setTextColor(isLight ? 0xFFFFFFFF : 0xFFF7F3EB);
            av.setTextSize(10);
            av.setTypeface(null, android.graphics.Typeface.BOLD);
            av.setGravity(android.view.Gravity.CENTER);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            bg.setColor(bgColor);
            bg.setStroke((int) d, isLight ? 0xFFFFFFFF : 0xFFF7F3EB); // ring in the card colour, so overlapping circles separate
            av.setBackground(bg);
            int size = (int) (28 * d);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(size, size);
            lp.rightMargin = (int) (-6 * d); // overlap like the design reference
            av.setLayoutParams(lp);
            if (wide) av.setMinWidth(size);
            return av;
        }

        /** Start / Restart / Stop pills copied from the website design: press bounce + spinner. */
        private void bindPillActions(ServerInstance s, ServerInstance.State st,
                                     boolean isLight, int themeColor) {
            boolean online = st == ServerInstance.State.ONLINE;
            boolean starting = st == ServerInstance.State.STARTING
                    || st == ServerInstance.State.INSTALLING
                    || st == ServerInstance.State.SETTING_UP;
            boolean restarting = st == ServerInstance.State.RESTARTING;
            boolean stopping = st == ServerInstance.State.STOPPING;
            boolean hibernated = st == ServerInstance.State.HIBERNATED;

            startAction.setText(ctx.getString(hibernated ? R.string.wake_up : R.string.start));
            restartAction.setText(ctx.getString(R.string.restart));
            stopAction.setText(ctx.getString(R.string.stop));

            boolean startEnabled = !online && !starting && !restarting && !stopping;
            boolean restartEnabled = !hibernated && !starting && !restarting && !stopping;
            boolean stopEnabled = online || starting || restarting;
            setPillEnabled(startAction, startEnabled);
            setPillEnabled(restartAction, restartEnabled);
            setPillEnabled(stopAction, stopEnabled);

            setPillLoading(startAction, startSpin, starting, 0xFFFFFFFF);
            setPillLoading(restartAction, restartSpin, restarting, 0xFFA1A1AA);
            setPillLoading(stopAction, stopSpin, stopping, 0xFFF87171);

            startAction.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 40);
                if (st == ServerInstance.State.HIBERNATED) {
                    click.on(s, openOrigin(itemView));
                    return;
                }
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkRamForStart(ctx, s)) return;
                pulse(v);
                showPendingPill(s, "Starting", 0xFFFBBF24, startAction, startSpin);
                s.state = ServerInstance.State.STARTING;
                eu.kodanetwork.mchost.model.ServerRepo.get(ctx).update(s);
                Intent intent = new Intent(ctx, KodaServerService.class);
                intent.setAction(KodaServerService.ACTION_START);
                intent.putExtra(KodaServerService.EXTRA_ID, s.getId());
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
                else ctx.startService(intent);
            });
            restartAction.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 40);
                pulse(v);
                showPendingPill(s, "Restarting", 0xFFFBBF24, restartAction, restartSpin);
                Intent intent = new Intent(ctx, KodaServerService.class);
                intent.setAction(KodaServerService.ACTION_RESTART);
                intent.putExtra(KodaServerService.EXTRA_ID, s.getId());
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
                else ctx.startService(intent);
            });
            stopAction.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 40);
                pulse(v);
                showPendingPill(s, "Stopping", 0xFFF87171, stopAction, stopSpin);
                Intent intent = new Intent(ctx, KodaServerService.class);
                intent.setAction(KodaServerService.ACTION_STOP);
                intent.putExtra(KodaServerService.EXTRA_ID, s.getId());
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
                else ctx.startService(intent);
            });
        }

        private void setPillEnabled(TextView label, boolean enabled) {
            if (label == null) return;
            label.setEnabled(enabled);
            label.setAlpha(enabled ? 1f : 0.45f);
        }

        private void setPillLoading(TextView label, android.widget.ProgressBar spinner,
                                    boolean loading, int normalColor) {
            if (label == null) return;
            label.setTextColor(loading ? 0x00000000 : normalColor);
            if (spinner != null) spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        }

        private void showPendingPill(ServerInstance s, String statusLabel, int color,
                                     TextView activeLabel, android.widget.ProgressBar activeSpinner) {
            if (statusFrame != null) {
                statusFrame.setContentDescription(statusLabel);
                statusFrame.setState(color, true);
            }
            if (statusLine != null) statusLine.setBackgroundColor(color);
            setPillLoading(startAction, startSpin, false, 0xFFFFFFFF);
            setPillLoading(restartAction, restartSpin, false, 0xFFA1A1AA);
            setPillLoading(stopAction, stopSpin, false, 0xFFF87171);
            setPillLoading(activeLabel, activeSpinner, true, 0xFFFFFFFF);
            setPillEnabled(startAction, false);
            setPillEnabled(restartAction, false);
            setPillEnabled(stopAction, false);
        }

        private void pulse(View view) {
            view.animate().cancel();
            view.animate().scaleX(0.9f).scaleY(0.9f).setDuration(70)
                    .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(200)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f))
                            .start())
                    .start();
        }

        /** the avatar is the launch origin; databases hide it, so fall back to the card. */
        private View openOrigin(View fallback) {
            if (ivServerIcon != null && ivServerIcon.getVisibility() == View.VISIBLE
                    && ivServerIcon.getWidth() > 0 && ivServerIcon.getHeight() > 0) {
                return ivServerIcon;
            }
            return fallback;
        }

        private void tintCardStroke(int statusColor) {
            if (statusLine == null) return;
            statusLine.setBackgroundColor(statusColor);
        }

        /** round legacy icon: real server-icon.png or the orange server glyph like the website cards. */
        private void bindServerIcon(ServerInstance s) {
            if (ivServerIcon == null) return;
            if (statusFrame != null) {
                ivServerIcon.setVisibility(View.VISIBLE);
                java.io.File iconFile = s.getServerDir() == null ? null : new java.io.File(s.getServerDir(), "server-icon.png");
                float d = ctx.getResources().getDisplayMetrics().density;
                if (iconFile != null && iconFile.exists()) {
                    ivServerIcon.setPadding(0, 0, 0, 0);
                    ivServerIcon.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    ivServerIcon.clearColorFilter();
                    String path = iconFile.getAbsolutePath();
                    if (iconCache.containsKey(path)) {
                        ivServerIcon.setImageBitmap(iconCache.get(path));
                        ivServerIcon.setTag(null);
                    } else {
                        ivServerIcon.setTag(path);
                        new Thread(() -> {
                            android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(path);
                            if (bitmap != null) iconCache.put(path, bitmap);
                            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                                if (path.equals(ivServerIcon.getTag())) {
                                    ivServerIcon.setImageBitmap(bitmap);
                                }
                            });
                        }).start();
                    }
                } else {
                    ivServerIcon.setTag(null);
                    ivServerIcon.setImageResource(R.drawable.ic_server_simple);
                    ivServerIcon.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
                    int pad = Math.round(10f * d);
                    ivServerIcon.setPadding(pad, pad, pad, pad);
                    ivServerIcon.setColorFilter(0xFFFF8C38);
                }
                return;
            }
            java.io.File iconFile = s.getServerDir() == null ? null : new java.io.File(s.getServerDir(), "server-icon.png");
            if (iconFile != null && iconFile.exists()) {
                String path = iconFile.getAbsolutePath();
                if (iconCache.containsKey(path)) {
                    ivServerIcon.setImageBitmap(iconCache.get(path));
                    ivServerIcon.setTag(null);
                } else {
                    ivServerIcon.setTag(path);
                    new Thread(() -> {
                        android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(path);
                        if (bitmap != null) iconCache.put(path, bitmap);
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                            if (path.equals(ivServerIcon.getTag())) {
                                ivServerIcon.setImageBitmap(bitmap);
                            }
                        });
                    }).start();
                }
            } else {
                ivServerIcon.setImageResource(R.mipmap.ic_launcher);
                ivServerIcon.clearColorFilter();
            }
        }

        /** state ring around the round legacy icon; busy states spin the arc like the website design. */
        private void bindStatusRing(ServerInstance s, ServerInstance.State st, boolean banned) {
            if (statusFrame == null) return;
            String label;
            int color;
            boolean busy;
            if (banned) {
                label = ctx.getString(R.string.status_banned);
                color = 0xFFEF4444;
                busy = false;
            } else {
                switch (st) {
                    case ONLINE:
                        label = ctx.getString(R.string.status_online);
                        color = 0xFF4ADE80;
                        busy = false;
                        break;
                    case STARTING:
                        label = ctx.getString(R.string.status_starting);
                        color = 0xFFFBBF24;
                        busy = true;
                        break;
                    case RESTARTING:
                        label = ctx.getString(R.string.status_restarting);
                        color = 0xFFFBBF24;
                        busy = true;
                        break;
                    case STOPPING:
                        label = ctx.getString(R.string.status_stopping);
                        color = 0xFFF87171;
                        busy = true;
                        break;
                    case INSTALLING:
                        label = ctx.getString(R.string.status_installing);
                        color = 0xFFFBBF24;
                        busy = true;
                        break;
                    case SETTING_UP:
                        label = ctx.getString(R.string.status_setting_up);
                        color = 0xFFFBBF24;
                        busy = true;
                        break;
                    case CRASHED:
                        label = ctx.getString(R.string.status_crashed);
                        color = 0xFFEF4444;
                        busy = false;
                        break;
                    case HIBERNATED:
                        label = ctx.getString(R.string.status_hibernated);
                        color = 0xFF60A5FA;
                        busy = false;
                        break;
                    default:
                        label = ctx.getString(R.string.status_offline);
                        color = 0xFFA1A1AA;
                        busy = false;
                        break;
                }
                if (s.isUpdating()) busy = true;
            }
            statusFrame.setContentDescription(label);
            statusFrame.setState(color, busy);
            if (statusLine != null) statusLine.setBackgroundColor(color);
        }

        /** cheap live-number refresh used by the one-second payload bind. */
        void bindLive(ServerInstance s) {
            boolean isLight = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(ctx);
            if (tvUptime != null) {
                bindUptime(s, isLight);
                tvUptime.setText(s.getFormattedUptime());
                if (s.state == ServerInstance.State.ONLINE && s.startTime > 0) {
                    tvUptime.setTextColor(isLight ? 0xFF24663A : 0xFFAAFFAA);
                } else {
                    tvUptime.setTextColor(isLight ? 0xFF666666 : 0xFFF0F0F0);
                }
            }
            if (!s.isDatabase()) {
                TextView tvTps = itemView.findViewById(R.id.tv_tps);
                if (tvTps != null) {
                    if (s.state == ServerInstance.State.ONLINE) {
                        float tps = s.currentTps;
                        tvTps.setText(String.format(java.util.Locale.US, "%.1f", tps));
                        if (tps >= 18.0f) tvTps.setTextColor(isLight ? 0xFF16703A : 0xFF00E676);
                        else if (tps >= 15.0f) tvTps.setTextColor(isLight ? 0xFF806000 : 0xFFFFCC00);
                        else tvTps.setTextColor(isLight ? 0xFFBA2323 : 0xFFFF3333);
                    } else {
                        tvTps.setText("---");
                        tvTps.setTextColor(isLight ? 0xFF666666 : 0xFF8A8A9A);
                    }
                }
                if (ver != null && s.state == ServerInstance.State.ONLINE) {
                    ver.setText(s.getTypeDisplayName() + " • "
                            + (s.onlinePlayerNames == null ? 0 : s.onlinePlayerNames.size())
                            + " " + ctx.getString(R.string.players));
                }
            }
            int ramTotal = s.getRamMB();
            int ramUsed = s.ramUsageMB;
            if (ram != null) {
                if (s.isDatabase()) {
                    ram.setText(String.format(java.util.Locale.US, "%.1fGB / %.1fGB", 0f, ramTotal / 1024f));
                } else {
                    String ramText = String.format(java.util.Locale.US, "%.1fGB / %.1fGB", 0f, ramTotal / 1024f);
                    if (s.state == ServerInstance.State.ONLINE && ramUsed > 0) {
                        ramText = String.format(java.util.Locale.US, "%.1fGB / %.1fGB",
                                ramUsed / 1024f, ramTotal / 1024f);
                    }
                    ram.setText(ramText);
                }
            }
            if (pbRam != null) {
                pbRam.setMax(ramTotal);
                pbRam.setProgress((ramUsed > 0 && s.state == ServerInstance.State.ONLINE) ? ramUsed : 0);
            }
        }

        private int badgeTextColor(int color, boolean light) {
            // The status line keeps its original color. Text sits on a separate pill.
            if (light) {
                switch (color) {
                    case 0xFF69781D: return 0xFF566413;
                    case 0xFFFFCC00: return 0xFF765500;
                    case 0xFFFF8800: return 0xFF934300;
                    case 0xFFFF3333: return 0xFFB22424;
                    case 0xFFB388FF: return 0xFF68349E;
                    case 0xFF2277FF:
                    case 0xFF44AAFF: return 0xFF125D9C;
                }
            } else {
                if (color == 0xFF555555) return 0xFFAAAAAA;
                if (color == 0xFF69781D) return 0xFFA8BD54;
            }
            return color;
        }

        private void bindUptime(ServerInstance s, boolean isLight) {
            if (tvUptime == null) return;
            tvUptime.setText(s.getFormattedUptime());
            if (s.state == ServerInstance.State.ONLINE && s.startTime > 0) {
                tvUptime.setTextColor(isLight ? 0xFF24663A : 0xFFAAFFAA);
            } else {
                tvUptime.setTextColor(isLight ? 0xFF666666 : 0xFFF0F0F0);
            }
        }

        void bind(ServerInstance s) {
            android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(ctx);
            boolean isLight = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(ctx);
            boolean isCyber = "cyber".equals(prefs.getString("app_theme", "modern"));

            if (isLight && statusPill != null) {
                statusPill.setTag(R.id.tag_themed, "BLOCKED");
                statusPill.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFEEEEEE));
            }

            int themeColor = android.graphics.Color.parseColor(prefs.getString("theme_color", "#FF6B00"));

            name.setText(s.getName());
            if (type != null) type.setText(s.getTypeDisplayName());

            // === database-specific card ===
            if (s.isDatabase()) {
                // MC-specific bits get hidden; the legacy round status frame stays as the status carrier
                if (statusFrame != null) {
                    bindServerIcon(s);
                } else if (ivServerIcon != null) {
                    ivServerIcon.setVisibility(View.GONE);
                }
                if (addr != null) addr.setText("Port: " + s.getPort());
                // the address pill (LinearLayout with pill_address_bg) is the port now
                View addrPill = addr != null ? (View) addr.getParent() : null;
                if (addrPill != null) {
                    // the pill shows the port instead of a join address
                    addr.setText(":" + s.getPort());
                }

                // no TPS for a database
                TextView tvTps = itemView.findViewById(R.id.tv_tps);
                if (tvTps != null) {
                    View tpsParent = (View) tvTps.getParent();
                    if (tpsParent != null) tpsParent.setVisibility(View.GONE);
                }

                // the RAM label becomes "DB MEMORY"
                // the label sits as the first TextView in the stats container
                // the version line shows the user and a masked password instead
                String masked = "••••••••";
                String dbInfo = s.getTypeDisplayName() + " • " + s.getDbUsername() + " / " + masked;
                if (ver != null) ver.setText(dbInfo);

                // RAM still says something for a database
                int ramTotal = s.getRamMB();
                int ramUsed = s.ramUsageMB;
                String ramText = String.format(java.util.Locale.US, "%.1fGB / %.1fGB", 0f, ramTotal / 1024f);
                if (s.state == ServerInstance.State.ONLINE && ramUsed > 0) {
                    ramText = String.format(java.util.Locale.US, "%.1fGB / %.1fGB", ramUsed / 1024f, ramTotal / 1024f);
                }
                ram.setText(ramText);

                if (pbRam != null) {
                    pbRam.setMax(ramTotal);
                    pbRam.setProgress((ramUsed > 0 && s.state == ServerInstance.State.ONLINE) ? ramUsed : 0);
                }

                // and so does the battery/CPU meter
                android.widget.ProgressBar pbBattery = itemView.findViewById(R.id.pb_battery);
                if (tvBattery != null) {
                    if (s.state == ServerInstance.State.ONLINE && ramTotal > 0) {
                        int fakeCpu = Math.min(100, Math.max(5, (ramUsed * 100) / ramTotal));
                        tvBattery.setText(fakeCpu + "%");
                        if (pbBattery != null) pbBattery.setProgress(fakeCpu);
                    } else {
                        tvBattery.setText("0%");
                        if (pbBattery != null) pbBattery.setProgress(0);
                    }
                }

                // status badge
                ServerInstance.State st = s.state;
                String label; int dotDrw; int textCol;
                if (s.banned) {
                    // server-level ban from the admin side, must stand out from every runtime state
                    label = ctx.getString(R.string.status_banned); dotDrw = R.drawable.dot_err; textCol = 0xFFFF3333;
                } else {
                    switch (st) {
                        case ONLINE: label=ctx.getString(R.string.status_online); dotDrw=R.drawable.dot_online; textCol=0xFF69781D; break;
                        case STARTING: label=ctx.getString(R.string.status_starting); dotDrw=R.drawable.dot_warn; textCol=0xFFFFCC00; break;
                        case STOPPING: label=ctx.getString(R.string.status_stopping); dotDrw=R.drawable.dot_warn; textCol=0xFFFF8800; break;
                        case CRASHED: label=ctx.getString(R.string.status_crashed); dotDrw=R.drawable.dot_err; textCol=0xFFFF3333; break;
                        default: label=ctx.getString(R.string.status_offline); dotDrw=R.drawable.dot_offline; textCol=0xFF555555; break; // gray for offline
                    }
                }
                badge.setText(label);
                badge.setTextColor(badgeTextColor(textCol, isLight));
                dot.setBackground(ctx.getDrawable(dotDrw));
                tintCardStroke(isLight && st == ServerInstance.State.OFFLINE ? 0xFFE0E0E0 : textCol);
                bindStatusRing(s, st, s.banned);

                // start/stop button
                if (btnAction != null) {
                    btnAction.setTag(R.id.tag_themed, "BLOCKED");
                    if (st == ServerInstance.State.ONLINE || st == ServerInstance.State.STARTING) {
                        btnAction.setText(ctx.getString(R.string.stop));
                        if (eu.kodanetwork.mchost.App.getPrefs(ctx).getBoolean("dev_terminal_enabled", false)) {
                            btnAction.setBackgroundResource(R.drawable.bg_mc_button_red);
                            btnAction.setBackgroundTintList(null);
                            btnAction.setTextColor(0xFF000000);
                        } else {
                            btnAction.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF5252));
                            btnAction.setTextColor(0xFF111111);
                        }
                    } else {
                        btnAction.setText(ctx.getString(R.string.start));
                        if (eu.kodanetwork.mchost.App.getPrefs(ctx).getBoolean("dev_terminal_enabled", false)) {
                            btnAction.setBackgroundResource(R.drawable.bg_mc_button_orange);
                            btnAction.setBackgroundTintList(null);
                            btnAction.setTextColor(0xFF000000);
                        } else {
                            btnAction.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF6B00));
                            btnAction.setTextColor(0xFF111111);
                        }
                    }
                    btnAction.setOnClickListener(v -> {
                        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 50);
                        if (st == ServerInstance.State.ONLINE || st == ServerInstance.State.STARTING) {
                            android.content.Intent intent = new android.content.Intent(ctx, KodaServerService.class);
                            intent.setAction(KodaServerService.ACTION_STOP);
                            intent.putExtra(KodaServerService.EXTRA_ID, s.getId());
                            if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
                            else ctx.startService(intent);
                        } else {
                            s.state = ServerInstance.State.STARTING;
                            eu.kodanetwork.mchost.model.ServerRepo.get(ctx).update(s);
                            android.content.Intent intent = new android.content.Intent(ctx, KodaServerService.class);
                            intent.setAction(KodaServerService.ACTION_START);
                            intent.putExtra(KodaServerService.EXTRA_ID, s.getId());
                            if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
                            else ctx.startService(intent);
                        }
                    });
                }

                if (startAction != null) bindPillActions(s, st, isLight, themeColor);

                View.OnClickListener cardClick = v -> {
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 40);
                    click.on(s, openOrigin(v));
                };
                itemView.setOnClickListener(cardClick);
                if (eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(ctx)) {
                    eu.kodanetwork.mchost.util.M3AnimationHelper.applySpringTouch(itemView);
                    if (btnAction != null) {
                        eu.kodanetwork.mchost.util.M3AnimationHelper.applySpringTouch(btnAction);
                    }
                }
                eu.kodanetwork.mchost.util.ThemeHelper.applyToView(itemView, isLight, themeColor, isCyber);
                bindUptime(s, isLight);
                return; // Done for databases
            }

            // === normal server card ===
            // undo whatever the database card hid, the view gets recycled
            if (ivServerIcon != null) ivServerIcon.setVisibility(View.VISIBLE);
            TextView tvTpsReset = itemView.findViewById(R.id.tv_tps);
            if (tvTpsReset != null) {
                View tpsParent = (View) tvTpsReset.getParent();
                if (tpsParent != null) tpsParent.setVisibility(View.VISIBLE);
            }

            // real RAM numbers
            int ramTotal = s.getRamMB();
            int ramUsed = s.ramUsageMB;
            String ramText = String.format(java.util.Locale.US, "%.1fGB / %.1fGB", 0f, ramTotal / 1024f);
            if (s.state == ServerInstance.State.ONLINE && ramUsed > 0) {
                ramText = String.format(java.util.Locale.US, "%.1fGB / %.1fGB", ramUsed / 1024f, ramTotal / 1024f);
            }
            ram.setText(ramText);
            
            if (pbRam != null) {
                pbRam.setMax(ramTotal);
                pbRam.setProgress((ramUsed > 0 && s.state == ServerInstance.State.ONLINE) ? ramUsed : 0);
            }

            // battery/resource meter
            android.widget.ProgressBar pbBattery = itemView.findViewById(R.id.pb_battery);
            if (tvBattery != null) {
                if (s.state == ServerInstance.State.ONLINE && ramTotal > 0) {
                    // fake CPU, RAM load plus a bit of noise
                    int fakeCpu = Math.min(100, Math.max(5, (ramUsed * 100) / ramTotal));
                    tvBattery.setText(fakeCpu + "%");
                    if (pbBattery != null) pbBattery.setProgress(fakeCpu);
                } else {
                    tvBattery.setText("0%");
                    if (pbBattery != null) pbBattery.setProgress(0);
                }
            }

            TextView tvTps = itemView.findViewById(R.id.tv_tps);
            if (tvTps != null) {
                if (s.state == ServerInstance.State.ONLINE) {
                    float tps = s.currentTps;
                    tvTps.setText(String.format(java.util.Locale.US, "%.1f", tps));
                    if (tps >= 18.0f) tvTps.setTextColor(isLight ? 0xFF16703A : 0xFF00E676);
                    else if (tps >= 15.0f) tvTps.setTextColor(isLight ? 0xFF806000 : 0xFFFFCC00);
                    else tvTps.setTextColor(isLight ? 0xFFBA2323 : 0xFFFF3333);
                } else {
                    tvTps.setText("---");
                    tvTps.setTextColor(isLight ? 0xFF666666 : 0xFF8A8A9A);
                }
            }

            // server icon
            bindServerIcon(s);

            addr.setText(OnlineFeatures.address(ctx, s));

            // ── v2 card elements: chip_version only exists in the redesigned item_server.xml ──
            if (chipVersion != null) {
                    String shortVer = s.getVersion() == null ? "" : s.getVersion();
                    chipVersion.setText((s.getTypeDisplayName() + " " + shortVer).trim());
                    chipVersion.setTag(R.id.tag_themed, "BLOCKED");
                    chipVersion.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                            isLight ? 0xFFEEEEEE : 0xFF26221E));
                    chipVersion.setTextColor(isLight ? 0xFF444444 : 0xFFB7AE9F);
                if (cardFace != null) {
                    // keep the espresso elements out of ThemeHelper's BFS recoloring and
                    // tint the card face per mode ourselves
                    cardFace.setTag(R.id.tag_themed, "BLOCKED");
                    android.graphics.drawable.GradientDrawable face = new android.graphics.drawable.GradientDrawable();
                    face.setCornerRadius(ctx.getResources().getDimension(R.dimen.koda_corner_radius));
                    face.setColor(isLight ? 0xFFFFFFFF : 0xFF1D1714);
                    face.setStroke((int)(ctx.getResources().getDisplayMetrics().density + 0.5f),
                            isLight ? 0xFFE0E0E0 : 0xFF2A2A30);
                    cardFace.setBackground(face);
                }
                if (statusPill != null) {
                    statusPill.setTag(R.id.tag_themed, "BLOCKED");
                    statusPill.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                            isLight ? 0xFFEEEEEE : 0xFF26221E));
                }
                View tileTps = itemView.findViewById(R.id.tile_tps);
                View tileRam = itemView.findViewById(R.id.tile_ram);
                if (tileTps != null) tileTps.setTag(R.id.tag_themed, "BLOCKED");
                if (tileRam != null) tileRam.setTag(R.id.tag_themed, "BLOCKED");
                if (chartTps != null) {
                    chartTps.setTag(R.id.tag_themed, "BLOCKED");
                    chartTps.configure(eu.kodanetwork.mchost.util.MiniChartView.MODE_BARS, 20f,
                            0xFFF2EFE9, isLight ? 0xFF69781D : 0xFFFF6B00);
                    float tps = s.state == ServerInstance.State.ONLINE ? s.currentTps : 0f;
                    chartTps.push(s.getId(), Math.max(0f, Math.min(1f, tps / 20f)));
                }
                if (chartRam != null) {
                    chartRam.setTag(R.id.tag_themed, "BLOCKED");
                    chartRam.configure(eu.kodanetwork.mchost.util.MiniChartView.MODE_LINE, 1f,
                            0xFFF2EFE9, isLight ? 0xFF69781D : 0xFFFF6B00);
                    float used = s.getRamMB() > 0
                            ? (s.state == ServerInstance.State.ONLINE ? s.ramUsageMB : 0) / (float) s.getRamMB()
                            : 0f;
                    chartRam.push(s.getId(), Math.max(0f, Math.min(1f, used)));
                }
                if (layoutAvatars != null) {
                    layoutAvatars.setTag(R.id.tag_themed, "BLOCKED");
                    layoutAvatars.removeAllViews();
                    java.util.List<String> names = s.state == ServerInstance.State.ONLINE && s.onlinePlayerNames != null
                            ? s.onlinePlayerNames : java.util.Collections.emptyList();
                    int[] palette = {0xFFE8913A, 0xFF69781D, 0xFFC96F1E, 0xFF8A9BCE};
                    int shown = Math.min(3, names.size());
                    for (int ai = 0; ai < shown; ai++) {
                        String letter = names.get(ai).isEmpty() ? "?" : names.get(ai).substring(0, 1).toUpperCase();
                        layoutAvatars.addView(makeAvatar(letter, palette[ai % palette.length], false, isLight));
                    }
                    if (names.size() > 3) {
                        layoutAvatars.addView(makeAvatar("+" + (names.size() - 3), 0xFF241207, true, isLight));
                    }
                    if (names.isEmpty()) {
                        TextView none = new TextView(ctx);
                        none.setText(s.getMaxPlayers() + " " + ctx.getString(R.string.players));
                        none.setTextColor(isLight ? 0xFF6B6B6B : 0xFF8A8A9A);
                        none.setTextSize(12);
                        none.setFontFeatureSettings("");
                        none.setTypeface(name.getTypeface());
                        layoutAvatars.addView(none);
                    }
                }


            }

            ServerInstance.State st = s.state;
            String label; int dotDrw; int textCol;
            switch (st) {
                case ONLINE: label=ctx.getString(R.string.status_online); dotDrw=R.drawable.dot_online; textCol=0xFF69781D; break;
                case STARTING: label=ctx.getString(R.string.status_starting); dotDrw=R.drawable.dot_warn; textCol=0xFFFFCC00; break;
                case STOPPING: label=ctx.getString(R.string.status_stopping); dotDrw=R.drawable.dot_warn; textCol=0xFFFF8800; break;
                case RESTARTING: label=ctx.getString(R.string.status_restarting); dotDrw=R.drawable.dot_warn; textCol=0xFFFF8800; break;
                case SETTING_UP: label=ctx.getString(R.string.status_setting_up); dotDrw=R.drawable.dot_warn; textCol=0xFFB388FF; break;
                case CRASHED: label=ctx.getString(R.string.status_crashed); dotDrw=R.drawable.dot_err; textCol=0xFFFF3333; break;
                case INSTALLING: label=ctx.getString(R.string.status_installing); dotDrw=R.drawable.dot_warn; textCol=0xFF2277FF; break;
                case HIBERNATED: label=ctx.getString(R.string.hibernate); dotDrw=R.drawable.dot_offline; textCol=0xFF44AAFF; break;
                default: label=ctx.getString(R.string.status_offline); dotDrw=R.drawable.dot_offline; textCol=0xFF555555; break; // gray for offline
            }
            badge.setText(label);
            badge.setTextColor(badgeTextColor(textCol, isLight));
            tintCardStroke(isLight && st == ServerInstance.State.OFFLINE ? 0xFFE0E0E0 : textCol);
            bindStatusRing(s, st, s.banned);
            
            String verText = s.getTypeDisplayName();
            if (!s.isDatabase()) {
                verText += " • ";
                if (s.state == ServerInstance.State.ONLINE) {
                    verText += s.onlinePlayerNames.size() + " " + ctx.getString(R.string.players);
                } else {
                    verText += s.getVersion();
                }
            }
            if (ver != null) ver.setText(verText);

            if (btnAction != null) {
                btnAction.setTag(R.id.tag_themed, "BLOCKED");
                boolean canAct = st != ServerInstance.State.HIBERNATED || OnlineFeatures.available(ctx);
                btnAction.setEnabled(canAct);
                btnAction.setAlpha(canAct ? 1f : .38f);
                boolean running = st == ServerInstance.State.ONLINE || st == ServerInstance.State.STARTING;
                btnAction.setText(st == ServerInstance.State.HIBERNATED ? R.string.wake_up
                        : running ? R.string.stop : R.string.start);
                int fill = running ? (isLight ? 0xFFFFE6E0 : 0xFF40211D) : 0xFFFF6B00;
                int ink = running ? (isLight ? 0xFF982D21 : 0xFFFFACA0) : 0xFF1A0F00;
                btnAction.setBackgroundTintList(android.content.res.ColorStateList.valueOf(fill));
                btnAction.setTextColor(ink);
                btnAction.setOnClickListener(v -> {
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 50);
                    if (st == ServerInstance.State.HIBERNATED) {
                        click.on(s, openOrigin(itemView));
                    } else if (st == ServerInstance.State.ONLINE || st == ServerInstance.State.STARTING) {
                        android.content.Intent i = new android.content.Intent(ctx, KodaServerService.class);
                        i.setAction(KodaServerService.ACTION_STOP);
                        i.putExtra(KodaServerService.EXTRA_ID, s.getId());
                        if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
                        else ctx.startService(i);
                    } else {
                        if (eu.kodanetwork.mchost.security.PraetorSystem.checkRamForStart(ctx, s)) {
                            s.state = ServerInstance.State.STARTING;
                            eu.kodanetwork.mchost.model.ServerRepo.get(ctx).update(s);
                            
                            android.content.Intent i = new android.content.Intent(ctx, KodaServerService.class);
                            i.setAction(KodaServerService.ACTION_START);
                            i.putExtra(KodaServerService.EXTRA_ID, s.getId());
                            if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
                            else ctx.startService(i);
                        }
                    }
                });
            }
            if (startAction != null) bindPillActions(s, st, isLight, themeColor);

            dot.setBackground(ctx.getDrawable(dotDrw));
            
            View.OnClickListener cardClick = v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(v.getContext(), 40);
                click.on(s, openOrigin(v));
            };
            
            itemView.setOnClickListener(cardClick);
            if (eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(ctx)) {
                if (btnAction != null) {
                    eu.kodanetwork.mchost.util.M3AnimationHelper.applySpringTouch(btnAction);
                }
            }

            bindUptime(s, isLight);

            // theme last, otherwise the dynamic colors on btnAction miss the light styling
            eu.kodanetwork.mchost.util.ThemeHelper.applyToView(itemView, isLight, themeColor, isCyber);

            // LiquidGlass tilt effect
            if (prefs.getBoolean("dev_liquid_glass", false)) {
                TiltEffectHelper tiltHelper = (TiltEffectHelper) itemView.getTag(R.id.container_main);
                if (tiltHelper == null) {
                    tiltHelper = new TiltEffectHelper(ctx, itemView, true);
                    tiltHelper.register();
                    itemView.setTag(R.id.container_main, tiltHelper);
                }
            } else {
                TiltEffectHelper tiltHelper = (TiltEffectHelper) itemView.getTag(R.id.container_main);
                if (tiltHelper != null) {
                    tiltHelper.unregister();
                    itemView.setTag(R.id.container_main, null);
                    itemView.setRotationX(0f);
                    itemView.setRotationY(0f);
                }
            }
        }
    }
}
