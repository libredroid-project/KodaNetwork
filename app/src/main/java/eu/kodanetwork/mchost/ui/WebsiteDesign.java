// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.BitmapDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewStub;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.AttrRes;
import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.tabs.TabLayout;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.databinding.ViewWebsiteDashboardBinding;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.MinecraftHeadLoader;

/** Presentation of the Website dashboard. The activity still owns server operations and navigation. */
public final class WebsiteDesign {
    static final String PREFERENCE = "dev_website_design";

    public static boolean isActive(Context context) {
        if (context instanceof ServerDetailActivity && ServerTabsTheme.enabled(context)) return true;
        return (context instanceof MainActivity || context instanceof ServerDetailActivity)
                && App.getPrefs(context).getBoolean(PREFERENCE, false);
    }

    static int color(Context context, @AttrRes int attr) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(attr, value, true);
        return value.data;
    }

    static View inflate(Activity activity, ViewStub stub, boolean light) {
        activity.getTheme().applyStyle(light ? R.style.WebsiteLight : R.style.WebsiteDark, true);
        stub.setLayoutResource(R.layout.view_website_dashboard);
        return stub.inflate();
    }

    private final ViewWebsiteDashboardBinding views;
    private final TextView statusLabel;

    WebsiteDesign(Activity activity, View dashboard, ServerInstance server) {
        views = ViewWebsiteDashboardBinding.bind(dashboard);
        int headerColor = color(activity, R.attr.websiteHeader);
        int ink = color(activity, R.attr.websiteInk);
        int muted = color(activity, R.attr.websiteMuted);
        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout header = activity.findViewById(R.id.app_top_bar);
        LinearLayout root = (LinearLayout) header.getParent();
        header.setBackgroundColor(headerColor);
        int inset = Math.round(7 * density);
        header.setPaddingRelative(inset, header.getPaddingTop(), inset, 0);
        header.setElevation(0f);
        ImageButton back = activity.findViewById(R.id.btn_back);
        back.setImageResource(R.drawable.ic_back_custom);
        back.setImageTintList(ColorStateList.valueOf(ink));
        back.setContentDescription(activity.getString(R.string.back));
        ImageButton assistant = activity.findViewById(R.id.btn_server_ai);
        assistant.setImageResource(R.drawable.ic_website_assistant);
        assistant.setImageTintList(ColorStateList.valueOf(ink));
        ((TextView) activity.findViewById(R.id.tv_network_usage)).setTextColor(muted);

        TextView name = activity.findViewById(R.id.tv_title);
        name.setTextColor(ink);
        name.setTextSize(20);
        name.setLetterSpacing(0);
        name.setTypeface(ResourcesCompat.getFont(activity, R.font.font_koda));
        name.setMinHeight(Math.round(44 * density));
        name.setGravity(Gravity.CENTER_VERTICAL);

        // The dashboard status belongs to the runtime row. Keep the existing ID for live updates.
        LinearLayout normal = activity.findViewById(R.id.layout_header_normal);
        statusLabel = activity.findViewById(R.id.tv_badge);
        normal.removeView(statusLabel);
        activity.findViewById(R.id.dot).setVisibility(View.GONE);
        views.websiteRuntime.addView(statusLabel);
        statusLabel.setTextSize(14);
        statusLabel.setLetterSpacing(0);
        statusLabel.setMaxWidth(activity.getResources().getDisplayMetrics().widthPixels / 3);
        statusLabel.setCompoundDrawablePadding(Math.round(6 * density));
        views.websitePlayerHeads.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL) bindPlayerHeads(server);
        });

        // Keep the tab strip above the panels, including panels contributed by extensions.
        View original = activity.findViewById(R.id.tabs);
        int slot = root.indexOfChild(original);
        root.removeViewAt(slot);
        View strip = activity.getLayoutInflater().inflate(R.layout.view_website_tabs, root, false);
        root.addView(strip, slot);
        TabLayout tabs = strip.findViewById(R.id.tabs);
        tabs.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) fitTabs(tabs, right - left);
        });
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) {
                ((TextView) tab.getCustomView()).setFontVariationSettings("'wght' 600");
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) {
                ((TextView) tab.getCustomView()).setFontVariationSettings("'wght' 400");
            }
            @Override public void onTabReselected(TabLayout.Tab tab) {}
        });
        root.setBackgroundColor(headerColor);

        if (server.isDatabase()) {
            views.websiteConnections.setVisibility(View.GONE);
            views.tvJavaInfo.setVisibility(View.GONE);
            views.websiteTpsGroup.setVisibility(View.GONE);
            views.websiteMemoryGroup.setVisibility(View.GONE);
        } else if (server.getType() == ServerInstance.Type.PUMPKIN) {
            views.websiteMemoryGroup.setVisibility(View.GONE);
        }
    }

    static void addTab(TabLayout tabs, CharSequence label) {
        TabLayout.Tab tab = tabs.newTab().setText(label).setCustomView(R.layout.view_website_tab_title);
        ((TextView) tab.getCustomView()).setText(label);
        tabs.addTab(tab);
    }

    // Give each label the same breathing room. Longer translations and extension tabs can scroll.
    private static void fitTabs(TabLayout tabs, int width) {
        int count = tabs.getTabCount();
        int remaining = width;
        int[] widths = new int[count];
        for (int i = 0; i < count; i++) {
            TextView title = (TextView) tabs.getTabAt(i).getCustomView();
            widths[i] = (int) Math.ceil(title.getPaint().measureText(title.getText().toString()))
                    + title.getPaddingStart() + title.getPaddingEnd();
            remaining -= widths[i];
        }
        for (int i = 0; i < count; i++) {
            int extra = Math.max(0, remaining) / (count - i);
            tabs.getTabAt(i).view.setMinimumWidth(widths[i] + extra);
            remaining -= extra;
        }
    }

    void bindState(WebsiteServerUi.Status status) {
        status.bind(statusLabel);
        if (status == WebsiteServerUi.Status.ONLINE) {
            statusLabel.setTextColor(color(statusLabel.getContext(), R.attr.websitePositive));
        } else if (status == WebsiteServerUi.Status.CRASHED || status == WebsiteServerUi.Status.BANNED) {
            statusLabel.setTextColor(color(statusLabel.getContext(), R.attr.websiteDanger));
        }
        statusLabel.setCompoundDrawableTintList(statusLabel.getTextColors());
        boolean running = status == WebsiteServerUi.Status.ONLINE
                || status == WebsiteServerUi.Status.STARTING || status == WebsiteServerUi.Status.RESTARTING
                || status == WebsiteServerUi.Status.STOPPING;
        views.btnStart.setVisibility(running ? View.GONE : View.VISIBLE);
        views.btnRestart.setVisibility(running ? View.VISIBLE : View.GONE);
        views.btnStop.setVisibility(running ? View.VISIBLE : View.GONE);
        views.btnStart.setAlpha(views.btnStart.isEnabled() ? 1f : 0.45f);
        views.btnRestart.setAlpha(views.btnRestart.isEnabled() ? 1f : 0.45f);
        views.btnStop.setAlpha(views.btnStop.isEnabled() ? 1f : 0.45f);
    }

    void bindAddresses(boolean bedrock, String bedrockHost) {
        boolean shared = bedrock && bedrockHost.equalsIgnoreCase(views.tvJoinAddr.getText().toString());
        views.websiteAddressLabel.setText(shared ? R.string.website_shared_address : R.string.join_address_java);
        views.websiteBedrockHost.setVisibility(shared ? View.GONE : View.VISIBLE);
    }

    void bindLive(ServerInstance server) {
        if (server.isDatabase()) return;
        views.tvPlayers.setText(WebsiteServerUi.players(server) + " / " + server.getMaxPlayers());
        bindPlayerHeads(server);
        views.websiteTpsValue.setText(WebsiteServerUi.tps(server, System.currentTimeMillis()));
        WebsiteServerUi.bindMemory(server, views.tvRamInfo, views.pbRam);
    }

    private void bindPlayerHeads(ServerInstance server) {
        LinearLayout strip = views.websitePlayerHeads;
        int size = strip.getHeight();
        if (size == 0) return;
        int gap = Math.round(4 * strip.getResources().getDisplayMetrics().density);
        int capacity = Math.min(4, (strip.getWidth() + gap) / (size + gap));
        int shown = 0;
        if (server.state == ServerInstance.State.ONLINE && server.onlinePlayerNames != null) {
            // The server thread may change the roster between dashboard ticks.
            for (String name : server.onlinePlayerNames.toArray(new String[0])) {
                if (shown == capacity) break;
                if (name == null || name.isEmpty()) continue;
                TextView head = (TextView) strip.getChildAt(shown);
                if (head == null) {
                    head = new TextView(strip.getContext());
                    head.setGravity(Gravity.CENTER);
                    head.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.55f);
                    head.setTextColor(color(strip.getContext(), R.attr.websiteMuted));
                    head.setBackgroundResource(R.drawable.bg_website_head);
                    head.setClipToOutline(true);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
                    if (shown > 0) params.setMarginStart(gap);
                    strip.addView(head, params);
                }
                if (!name.equals(head.getContentDescription())) bindHead(head, name, size);
                shown++;
            }
        }
        if (shown < strip.getChildCount()) strip.removeViews(shown, strip.getChildCount() - shown);
    }

    void refreshHeads(ServerInstance server) {
        views.websitePlayerHeads.removeAllViews();
        bindPlayerHeads(server);
    }

    private static void bindHead(TextView head, String name, int size) {
        head.setContentDescription(name);
        head.setText(name.substring(0, 1));
        head.setForeground(null);
        MinecraftHeadLoader.load(head.getContext(), name, size, bitmap -> {
            // A different player may occupy this slot by the time the skin arrives.
            if (bitmap == null || !name.equals(head.getContentDescription())) return;
            BitmapDrawable face = new BitmapDrawable(head.getResources(), bitmap);
            face.setFilterBitmap(false);
            head.setForeground(face);
        });
    }
}
