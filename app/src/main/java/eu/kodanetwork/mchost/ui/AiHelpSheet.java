// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.AiHelper;
import eu.kodanetwork.mchost.util.KodaSheet;

public final class AiHelpSheet {
    private AiHelpSheet() {}

    public static void show(Activity activity, ServerInstance server, String crashReason, String crashLog) {
        if (activity == null || activity.isFinishing()) return;
        if (AiHelper.hasConsent(activity)) {
            AiHelpActivity.open(activity, server, crashReason, crashLog);
            return;
        }
        KodaSheet sheet = KodaSheet.create(activity, activity.getString(R.string.ai_consent_title),
                activity.getString(R.string.tool_consent));
        sheet.primary(activity.getString(R.string.ai_consent_agree), v -> {
            AiHelper.setConsent(activity, true);
            sheet.sheet.dismiss();
            AiHelpActivity.open(activity, server, crashReason, crashLog);
        });
        sheet.secondary(activity.getString(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }
}
