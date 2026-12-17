// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.text.InputType;
import android.widget.CompoundButton;
import android.widget.EditText;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.KodaSheet;

final class VoiceChatSettings {
    private VoiceChatSettings() {}

    static void show(Activity host, ServerInstance server, CompoundButton toggle, Runnable save) {
        KodaSheet sheet = KodaSheet.create(host, host.getString(R.string.voicechat_support),
                host.getString(R.string.tool_voice_hint));
        if (server.getVoicechatPort() > 0) {
            sheet.text(host.getString(R.string.voice_udp_port, server.getVoicechatPort()),
                    host.getColor(R.color.txt_primary)).setTextIsSelectable(true);
        }
        sheet.label(host.getString(R.string.tool_voice_host)).setLetterSpacing(0);
        EditText address = sheet.field(server.getVoiceHost(), host.getString(R.string.voice_host_default), false);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        sheet.add(address, 48);

        // Route activation through the existing port allocation and restart flow.
        sheet.primary(host.getString(server.isVoicechat() ? R.string.praetor_action_save : R.string.tool_enable_voice), v -> {
            boolean enable = !server.isVoicechat();
            try {
                server.setVoiceHost(address.getText().toString());
            } catch (IllegalArgumentException invalid) {
                address.setError(host.getString(R.string.tool_voice_invalid));
                return;
            }
            save.run();
            sheet.sheet.dismiss();
            if (enable && toggle.isEnabled() && !toggle.isChecked()) toggle.performClick();
        });
        if (server.isVoicechat()) {
            sheet.secondary(host.getString(R.string.tool_disable_voice), v -> {
                sheet.sheet.dismiss();
                if (toggle.isEnabled() && toggle.isChecked()) toggle.performClick();
            });
        } else {
            sheet.secondary(host.getString(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        }
        sheet.showStyled();
    }
}
