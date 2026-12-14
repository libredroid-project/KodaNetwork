// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.content.Context;

import eu.kodanetwork.mchost.App;

/** Developer option that draws the custom website-style home screen. Home only. */
public final class WebsiteDesign {
    public static final String PREFERENCE = "dev_website_design";

    private WebsiteDesign() {}

    public static boolean isActive(Context context) {
        return context instanceof MainActivity
                && App.getPrefs(context).getBoolean(PREFERENCE, false);
    }
}
