// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.view.*;
import android.widget.*;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.*;
import java.util.*;

final class ServerSettingsSections {
    private ServerSettingsSections() {}
    private record Section(int title,int icon,int... cards) {}
    private static final Section[] SECTIONS={
            new Section(R.string.server_info,R.drawable.ic_tool_drive,R.id.card_settings_info),
            new Section(R.string.settings_game,R.drawable.ic_tool_pixels,R.id.card_settings_gameplay),
            new Section(R.string.settings_resources,R.drawable.ic_tool_activity,R.id.card_settings_ram,R.id.card_settings_ultra),
            new Section(R.string.settings_online,R.drawable.ic_tool_user_add,R.id.card_settings_network,R.id.card_settings_share),
            new Section(R.string.settings_operations,R.drawable.ic_tool_backup,
                    R.id.card_settings_extras,R.id.card_settings_automation,R.id.card_crash_recovery),
            new Section(R.string.settings_manage,R.drawable.ic_tool_changes,R.id.card_settings_controls)
    };

    static void attach(Activity host,ServerInstance server) {
        if (server.isDatabase() || !(host.findViewById(R.id.panel_settings) instanceof ScrollView scroll)
                || !(scroll.getChildAt(0) instanceof LinearLayout body) || body.findViewById(R.id.settings_sections)!=null) return;
        Map<Section,View> targets=new LinkedHashMap<>();
        int index=0;
        for (Section section:SECTIONS) {
            for (int id:section.cards) {
                View card=body.findViewById(id);
                if (card==null || card.getParent()!=body) continue;
                if (server.localTest && section.title==R.string.settings_online) {
                    card.setVisibility(View.GONE);
                    continue;
                }
                body.removeView(card);
                body.addView(card,index++);
                if (card.getVisibility()!=View.GONE) targets.putIfAbsent(section,card);
            }
        }
        TextView jump=action(host,body,0,R.id.settings_sections);
        jump.setText(R.string.settings_jump);
        jump.setOnClickListener(v -> {
            KodaSheet menu=KodaSheet.menu(host,host.getString(R.string.settings_jump),null).compactRows();
            targets.forEach((section,card) -> {
                if (card.getVisibility()==View.VISIBLE)
                    menu.row(section.icon,host.getString(section.title),null,false,click -> {
                        menu.sheet.dismiss();
                        scroll.post(() -> {
                            if (AnimHelper.isAnimationsEnabled(host)) scroll.smoothScrollTo(0,card.getTop());
                            else scroll.scrollTo(0,card.getTop());
                            card.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
                        });
                    });
            });
            menu.showStyled();
        });
        if (server.localTest) {
            TextView test=action(host,body,1,R.id.test_panel);
            Runnable refresh=() -> test.setText(host.getString(R.string.test_options)+"\n"+server.getJoinAddress()
                    +(server.testMinutes>0 ? "   ·   "+server.testMinutes+" min" : ""));
            refresh.run();
            test.setOnClickListener(v -> TestServers.options(host,server,refresh));
        }
    }

    private static TextView action(Activity host,LinearLayout body,int index,int id) {
        TextView button=new TextView(host);
        int px=Math.round(host.getResources().getDisplayMetrics().density*12);
        button.setId(id);
        button.setMinHeight(px*4);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPadding(px,px,px,px);
        button.setTextColor(host.getColor(ThemeHelper.isLightMode(host) ? R.color.card_icon_light : R.color.card_label));
        button.setTextSize(15);
        button.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(host,R.font.font_koda));
        button.setCompoundDrawablePadding(px);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                id==R.id.test_panel?R.drawable.ic_tool_test:R.drawable.ic_tool_changes,0,0,0);
        button.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(button.getCurrentTextColor()));
        button.setBackgroundResource(R.drawable.bg_row_press);
        button.setFocusable(true);
        body.addView(button,index,new LinearLayout.LayoutParams(-1,-2));
        return button;
    }
}
