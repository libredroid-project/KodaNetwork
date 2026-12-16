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
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.App;

public class SettingsActivity extends Activity implements OnlineFeatures.Listener {

    @Override
    public void finish() {
        if (OriginTransition.beginExit(this)) return;
        super.finish();
    }

    private static final int REQ_AVATAR = 9301;

    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.NotionSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.AppleSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        if (eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(this)) {
            setContentView(R.layout.activity_settings_m3);
        } else {
            setContentView(R.layout.activity_settings);
        }
        eu.kodanetwork.mchost.util.NotionSkinHelper.apply(this);
        eu.kodanetwork.mchost.util.AppleSkinHelper.apply(this);

        TextView tvVersion = findViewById(R.id.tv_settings_version);
        if (tvVersion != null) {
            tvVersion.setText(eu.kodanetwork.mchost.BuildConfig.VERSION_NAME);
        }
        // the about card had a hardcoded version that drifted from the real one
        TextView cardVersion = findViewById(R.id.tv_app_version_card);
        if (cardVersion != null) {
            cardVersion.setText(eu.kodanetwork.mchost.BuildConfig.VERSION_NAME);
        }

        prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        boolean isCyber = "cyber".equals(prefs.getString("app_theme", "modern"));
        
        // guarded: the Material 3 layout does not contain every classic card, and an
        // unguarded findViewById crash would make Settings completely unreachable.
        android.view.View cardAppLicense = findViewById(R.id.card_app_license);
        if (cardAppLicense != null) {
            cardAppLicense.setOnClickListener(v ->
                    startActivity(new android.content.Intent(this, AppLicenseActivity.class)));
        }
        android.view.View cardLegal = findViewById(R.id.card_legal);
        if (cardLegal != null) {
            cardLegal.setOnClickListener(v ->
                    startActivity(new android.content.Intent(this, LicensesActivity.class)));
        }


        if (isCyber) {
            findViewById(android.R.id.content).getRootView().setBackgroundResource(R.drawable.bg_cyber_grid);
        }

        TextView tvUuid = findViewById(R.id.tv_settings_app_uuid);
        if (tvUuid != null) {
            String appUuid = prefs.getString("app_uuid", "Unknown");
            tvUuid.setText(appUuid);
        }
        
        View cardUuid = findViewById(R.id.card_app_uuid);
        if (cardUuid != null) {
            String appUuid = prefs.getString("app_uuid", "Unknown");
            cardUuid.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                android.content.ClipData clip = android.content.ClipData.newPlainText("Koda App UUID", appUuid);
                clipboard.setPrimaryClip(clip);
                Toast.makeText(this, "UUID copied to clipboard", Toast.LENGTH_SHORT).show();
            });
        }

        // light mode for the settings page itself
        applyThemeModeToActivity();

        android.view.View btnBackSettings = findViewById(R.id.btn_back);
        if (btnBackSettings != null) {
            btnBackSettings.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                finish();
            });
        }

        setupAccountManagement();
        setupThemeMode();
        setupStyleOptions();
        setupTimeoutOptions();
        setupLanguageOptions();
        setupHapticsOptions();
        setupAnimationOptions();
        setupStorageOptions();
        setupDeviceInfo();
        setupLobbyRemote();
        setupBetaJni();
        setup2FA();
        setupBiometrics();
        setupGeminiApi();
        setupNetworkAlarmOptions();
        setupDeveloperOptions();
        setupExtensions();
        setupExtensionEntries();
        setupExtensionThemesEntry();
        styleDevSwitches();

        styleTrack(findViewById(R.id.container_theme));
        styleTrack(findViewById(R.id.container_style));
        styleTrack(findViewById(R.id.container_timeout));
        
        eu.kodanetwork.mchost.util.ThemeHelper.apply(this);

        // then the premium button styling
        stylePremiumButtons();

        // the mono skin paints last, after every classic styling pass above
        eu.kodanetwork.mchost.util.MonoSkinHelper.apply(this);

        // the cards come in one after another instead of appearing all at once.
        // mono brings its own, quieter entrance, so only one of them may run.
        android.view.View settingsContent = findViewById(android.R.id.content);
        if (!eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this)
                && settingsContent instanceof android.view.ViewGroup
                && ((android.view.ViewGroup) settingsContent).getChildCount() > 0) {
            android.view.View revealRoot = ((android.view.ViewGroup) settingsContent).getChildAt(0);
            while (revealRoot instanceof android.view.ViewGroup
                    && ((android.view.ViewGroup) revealRoot).getChildCount() == 1) {
                revealRoot = ((android.view.ViewGroup) revealRoot).getChildAt(0);
            }
            eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(revealRoot);
        }

        if (android.os.Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                
                android.view.View topBar = findViewById(R.id.settings_top_bar);
                if (topBar != null) {
                    topBar.setPadding(topBar.getPaddingLeft(), top, topBar.getPaddingRight(), topBar.getPaddingBottom());
                    topBar.getLayoutParams().height = (int)(56 * getResources().getDisplayMetrics().density) + top;
                    topBar.requestLayout();
                }

                android.view.View scrollView = findViewById(R.id.settings_scroll);
                if (scrollView != null) {
                    scrollView.setPadding(scrollView.getPaddingLeft(), scrollView.getPaddingTop(), scrollView.getPaddingRight(), bottom);
                }
                
                return insets.replaceSystemWindowInsets(insets.getSystemWindowInsetLeft(), 0, insets.getSystemWindowInsetRight(), 0);
            });
        }
    }

    private boolean isLight() {
        return eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
    }

    private int devClicks = 0;
    private long lastDevClickTime = 0;

    /**
     * themes entry inside the appearance card: opens the themes screen, which
     * lists the app's standard colours plus every contributed theme with its
     * own switch. inserted below the theme pills at runtime, so both settings
     * layouts get it without touching their XML.
     */
    private void setupExtensionThemesEntry() {
        android.view.View themeContainer = findViewById(R.id.container_theme);
        if (themeContainer == null || !(themeContainer.getParent() instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup parent = (android.view.ViewGroup) themeContainer.getParent();
        final float d = getResources().getDisplayMetrics().density;

        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (14 * d), 0, (int) (6 * d));
        row.setBackgroundResource(themeAttrResource(android.R.attr.selectableItemBackground));
        row.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            startActivity(new android.content.Intent(this,
                    eu.kodanetwork.mchost.extension.ExtensionThemesActivity.class));
        });

        android.widget.TextView label = new android.widget.TextView(this);
        label.setText(R.string.ext_themes_row);
        label.setTextColor(0xFFE8E2D6);
        label.setTextSize(14);
        label.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(label);

        android.widget.TextView chevron = new android.widget.TextView(this);
        chevron.setText("›");
        chevron.setTextSize(20);
        chevron.setTextColor(0xFF8A8A99);
        row.addView(chevron);

        parent.addView(row, parent.indexOfChild(themeContainer) + 1);
    }

    /** the app extensions hub (own screens, actions and automations by third parties). */
    private void setupExtensions() {
        android.view.View card = findViewById(R.id.card_extensions);
        if (card == null) return;
        card.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
            startActivity(new android.content.Intent(this, eu.kodanetwork.mchost.extension.ExtensionsActivity.class));
        });
    }

    /**
     * rows contributed by extensions (contributes.settings), inserted right below
     * the extension hub card. each row carries a small info button that tells the
     * user the entry comes from an extension.
     */
    private void setupExtensionEntries() {
        final android.view.View hubCard = findViewById(R.id.card_extensions);
        if (hubCard == null || !(hubCard.getParent() instanceof android.view.ViewGroup)) return;

        java.util.List<eu.kodanetwork.mchost.extension.ExtensionRepository.SettingsEntryRef> entries =
                eu.kodanetwork.mchost.extension.ExtensionRepository.get(this).settingsEntries();
        if (entries.isEmpty()) return;

        final float d = getResources().getDisplayMetrics().density;
        final boolean m3 = eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(this);
        final int titleColor = m3 ? materialColor(hubCard, com.google.android.material.R.attr.colorOnSurface) : 0xFFFFFFFF;
        final int subColor = m3 ? materialColor(hubCard, com.google.android.material.R.attr.colorOnSurfaceVariant) : 0xFF888899;

        android.widget.LinearLayout inner = new android.widget.LinearLayout(this);
        inner.setOrientation(android.widget.LinearLayout.VERTICAL);
        inner.setPadding((int) (16 * d), (int) (4 * d), (int) (16 * d), (int) (4 * d));
        for (final eu.kodanetwork.mchost.extension.ExtensionRepository.SettingsEntryRef ref : entries) {
            inner.addView(extensionEntryRow(ref, d, titleColor, subColor));
        }

        android.view.View card;
        if (m3) {
            com.google.android.material.card.MaterialCardView mcard =
                    new com.google.android.material.card.MaterialCardView(this);
            mcard.setCardBackgroundColor(materialColor(hubCard, com.google.android.material.R.attr.colorSurfaceContainerHigh));
            mcard.setRadius((int) (16 * d));
            mcard.setCardElevation(0f);
            mcard.setStrokeWidth(0);
            mcard.addView(inner);
            card = mcard;
        } else {
            androidx.cardview.widget.CardView ccard = new androidx.cardview.widget.CardView(this);
            ccard.setCardBackgroundColor(0xFF241C18);
            ccard.setRadius(getResources().getDimension(R.dimen.koda_corner_radius));
            ccard.setCardElevation(0f);
            ccard.addView(inner);
            card = ccard;
        }
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (16 * d);
        card.setLayoutParams(lp);

        android.view.ViewGroup parent = (android.view.ViewGroup) hubCard.getParent();
        parent.addView(card, parent.indexOfChild(hubCard) + 1);
    }

    private android.view.View extensionEntryRow(final eu.kodanetwork.mchost.extension.ExtensionRepository.SettingsEntryRef ref,
                                                float d, int titleColor, int subColor) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (10 * d), 0, (int) (10 * d));
        row.setBackgroundResource(themeAttrResource(android.R.attr.selectableItemBackground));

        android.widget.LinearLayout texts = new android.widget.LinearLayout(this);
        texts.setOrientation(android.widget.LinearLayout.VERTICAL);
        texts.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        android.widget.TextView title = new android.widget.TextView(this);
        title.setText(ref.entry.title);
        title.setTextSize(14);
        title.setTextColor(titleColor);
        title.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda));
        texts.addView(title);

        if (ref.entry.subtitle != null && !ref.entry.subtitle.isEmpty()) {
            android.widget.TextView subtitle = new android.widget.TextView(this);
            subtitle.setText(ref.entry.subtitle);
            subtitle.setTextSize(12);
            subtitle.setTextColor(subColor);
            texts.addView(subtitle);
        }
        row.addView(texts);

        // the info button marks the row as extension-provided and explains which one.
        android.widget.TextView info = new android.widget.TextView(this);
        info.setText("ⓘ");
        info.setTextSize(18);
        info.setGravity(android.view.Gravity.CENTER);
        info.setTextColor(subColor);
        info.setBackgroundResource(themeAttrResource(android.R.attr.selectableItemBackgroundBorderless));
        info.setLayoutParams(new android.widget.LinearLayout.LayoutParams((int) (40 * d), (int) (40 * d)));
        info.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
            showExtensionEntryInfo(ref);
        });
        row.addView(info);

        row.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
            openExtensionFromSettings(ref);
        });
        return row;
    }

    private int materialColor(android.view.View anchor, int attr) {
        try {
            return com.google.android.material.color.MaterialColors.getColor(anchor, attr);
        } catch (Throwable ignored) {
            return 0xFF888899;
        }
    }

    private int themeAttrResource(int attr) {
        android.util.TypedValue value = new android.util.TypedValue();
        getTheme().resolveAttribute(attr, value, true);
        return value.resourceId;
    }

    private void openExtensionFromSettings(eu.kodanetwork.mchost.extension.ExtensionRepository.SettingsEntryRef ref) {
        if (ref.extension.hasUi()) {
            android.content.Intent intent = new android.content.Intent(this,
                    eu.kodanetwork.mchost.extension.ExtensionHostActivity.class);
            intent.putExtra("id", ref.extension.id);
            if (ref.entry.target != null && !ref.entry.target.isEmpty()) {
                intent.putExtra("target", ref.entry.target);
            }
            startActivity(intent);
        } else {
            eu.kodanetwork.mchost.extension.ExtensionActionsSheet.show(this, ref.extension);
        }
    }

    private void showExtensionEntryInfo(final eu.kodanetwork.mchost.extension.ExtensionRepository.SettingsEntryRef ref) {
        StringBuilder message = new StringBuilder();
        message.append(getString(R.string.ext_settings_from, ref.extension.name, ref.extension.version));
        if (ref.extension.author != null && !ref.extension.author.isEmpty()) {
            message.append("\n").append(getString(R.string.ext_settings_author, ref.extension.author));
        }
        if (ref.extension.license != null && !ref.extension.license.isEmpty()) {
            message.append("\n").append(getString(R.string.ext_settings_license, ref.extension.license));
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(ref.entry.title)
                .setMessage(message.toString())
                .setPositiveButton(R.string.ext_settings_open, (dialog, which) -> openExtensionFromSettings(ref))
                .setNegativeButton(android.R.string.ok, null)
                .show();
    }

    private void setupDeveloperOptions() {
        View cardAppInfo = findViewById(R.id.card_app_info);
        View cardDevOptions = findViewById(R.id.card_developer_options);
        com.google.android.material.switchmaterial.SwitchMaterial switchLiquidGlass = findViewById(R.id.switch_dev_liquid_glass);

        if (cardAppInfo == null || cardDevOptions == null || switchLiquidGlass == null) return;

        BlockPreviews.bind(this);

        // KodaCluster: the USB accessory attach dialog lands here and opens the slave link.
        // the activity is exported so the system can deliver that intent, which means any app could
        // send the action too, so the slave link only opens when an accessory is really attached.
        if (android.hardware.usb.UsbManager.ACTION_USB_ACCESSORY_ATTACHED.equals(getIntent() != null ? getIntent().getAction() : null)
                && hasAttachedUsbAccessory()) {
            eu.kodanetwork.mchost.cluster.ClusterSlave.get(this).start();
        }

        // the open source button in the app info card
        android.view.View githubButton = findViewById(R.id.btn_github);
        if (githubButton != null) {
            githubButton.setOnClickListener(v -> {
                try {
                    startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://github.com/libredroid-project/KodaNetwork")));
                } catch (Exception e) {
                    android.widget.Toast.makeText(this, "https://github.com/libredroid-project/KodaNetwork",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        boolean isDevModeUnlocked = prefs.getBoolean("dev_mode_unlocked", false);
        if (isDevModeUnlocked) {
            cardDevOptions.setVisibility(View.VISIBLE);
        }

 
        // playful motion (dev option): staggered cards, panels and sheets
        com.google.android.material.switchmaterial.SwitchMaterial swPlayful = findViewById(R.id.switch_dev_playful);
        if (swPlayful != null) {
            swPlayful.setChecked(prefs.getBoolean("dev_playful_motion", false));
            swPlayful.setOnCheckedChangeListener((btn, checked) ->
                    prefs.edit().putBoolean("dev_playful_motion", checked).apply());
        }

        // sleek redesign toggle (dev option)
        com.google.android.material.switchmaterial.SwitchMaterial swSleek = findViewById(R.id.switch_dev_sleek);
        if (swSleek != null) {
            swSleek.setChecked(prefs.getBoolean("dev_sleek_enabled", false));
            swSleek.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_sleek_enabled", checked).apply();
                Toast.makeText(this, checked ? "Sleek design enabled. Restart app." : "Sleek design disabled. Restart app.", Toast.LENGTH_LONG).show();
            });
        }

        // old icon toggle (dev option)
        com.google.android.material.switchmaterial.SwitchMaterial swOldIcon = findViewById(R.id.switch_dev_old_icon);
        if (swOldIcon != null) {
            swOldIcon.setChecked(prefs.getBoolean("dev_old_icon_enabled", false));
            swOldIcon.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_old_icon_enabled", checked).apply();
                
                android.content.pm.PackageManager pm = getPackageManager();
                android.content.ComponentName defaultAlias = new android.content.ComponentName(this, "eu.kodanetwork.mchost.ui.MainActivityDefault");
                android.content.ComponentName oldAlias = new android.content.ComponentName(this, "eu.kodanetwork.mchost.ui.MainActivityOldIcon");
                
                if (checked) {
                    pm.setComponentEnabledSetting(oldAlias, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP);
                    pm.setComponentEnabledSetting(defaultAlias, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP);
                    Toast.makeText(this, "Old Icon enabled. It may take a moment to update on launcher.", Toast.LENGTH_LONG).show();
                } else {
                    pm.setComponentEnabledSetting(defaultAlias, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP);
                    pm.setComponentEnabledSetting(oldAlias, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP);
                    Toast.makeText(this, "Standard Icon enabled. It may take a moment to update on launcher.", Toast.LENGTH_LONG).show();
                }
            });
        }

        // server type dial style (dev option, the second look for the type chooser)
        android.widget.Button btnDevDial = findViewById(R.id.btn_dev_dial_style);
        if (btnDevDial != null) {
            updateDialStyleButton(btnDevDial, prefs);
            btnDevDial.setOnClickListener(v -> {
                final String[] items = {"Top view (metal knob)", "Side view (drum with 3D names)"};
                int checked = "side".equals(prefs.getString("dev_type_dial_style", "side")) ? 1 : 0;
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Server type dial")
                        .setSingleChoiceItems(items, checked, (dialog, which) -> {
                            prefs.edit().putString("dev_type_dial_style", which == 1 ? "side" : "top").apply();
                            updateDialStyleButton(btnDevDial, prefs);
                            dialog.dismiss();
                            Toast.makeText(this, "Open New Server to see the dial", Toast.LENGTH_SHORT).show();
                        })
                        .show();
            });
        }

        // one minute as a mainland China device, for checking the legal notice
        android.widget.Button btnChinaSim = findViewById(R.id.btn_dev_china_sim);
        if (btnChinaSim != null) {
            btnChinaSim.setOnClickListener(v -> {
                prefs.edit().putLong("dev_region_simulate_until", System.currentTimeMillis() + 60000L).apply();
                startActivity(new android.content.Intent(this, RegionBlockActivity.class));
                Toast.makeText(this, "China notice for 60 seconds", Toast.LENGTH_SHORT).show();
            });
        }

        // KodaCluster roles (USB device cluster)
        com.google.android.material.switchmaterial.SwitchMaterial swClusterMaster = findViewById(R.id.switch_dev_cluster_master);
        if (swClusterMaster != null) {
            swClusterMaster.setChecked(prefs.getBoolean("dev_cluster_master", false));
            swClusterMaster.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_cluster_master", checked).apply();
                if (checked) eu.kodanetwork.mchost.cluster.ClusterMaster.get(this).start();
                else eu.kodanetwork.mchost.cluster.ClusterMaster.get(this).stop();
                Toast.makeText(this, checked ? "Cluster master aktiv" : "Cluster master aus", Toast.LENGTH_SHORT).show();
            });
            if (swClusterMaster.isChecked()) eu.kodanetwork.mchost.cluster.ClusterMaster.get(this).start();
        }
        android.widget.Button btnClusterDash = findViewById(R.id.btn_cluster_dashboard);
        if (btnClusterDash != null) {
            btnClusterDash.setOnClickListener(v ->
                    startActivity(new android.content.Intent(this, eu.kodanetwork.mchost.cluster.ClusterActivity.class)));
        }
        com.google.android.material.switchmaterial.SwitchMaterial swClusterSlave = findViewById(R.id.switch_dev_cluster_slave);
        if (swClusterSlave != null) {
            swClusterSlave.setChecked(prefs.getBoolean("dev_cluster_slave", false));
            swClusterSlave.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_cluster_slave", checked).apply();
                if (checked) eu.kodanetwork.mchost.cluster.ClusterSlave.get(this).start();
                else eu.kodanetwork.mchost.cluster.ClusterSlave.get(this).stop();
                Toast.makeText(this, checked ? "Cluster slave aktiv — Kabel verbinden" : "Cluster slave aus", Toast.LENGTH_SHORT).show();
            });
            if (swClusterSlave.isChecked()) eu.kodanetwork.mchost.cluster.ClusterSlave.get(this).start();
        }

        // Redesigned server cards in DARK mode too (light mode uses them by default)
        com.google.android.material.switchmaterial.SwitchMaterial swV2Cards = findViewById(R.id.switch_dev_v2_cards);
        if (swV2Cards != null) {
            swV2Cards.setChecked(prefs.getBoolean("dev_v2_cards_dark", false));
            swV2Cards.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_v2_cards_dark", checked).apply();
                Toast.makeText(this, checked ? "Neue Karten im Dark Mode. Restart app." : "Alte Karten im Dark Mode. Restart app.", Toast.LENGTH_LONG).show();
            });
        }

        // Home screen in the new website design (home only)
        com.google.android.material.switchmaterial.SwitchMaterial swWebsite = findViewById(R.id.switch_dev_website);
        if (swWebsite != null) {
            swWebsite.setChecked(prefs.getBoolean("dev_website_design", false));
            swWebsite.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_website_design", checked).apply();
                Toast.makeText(this, checked
                        ? "Website design on. Go back to the home screen."
                        : "Website design off. Go back to the home screen.", Toast.LENGTH_LONG).show();
            });
        }
        switchLiquidGlass.setChecked(prefs.getBoolean("dev_liquid_glass", false));
        switchLiquidGlass.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("dev_liquid_glass", isChecked).apply();
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            Toast.makeText(this, "LiquidGlass Mode requires app restart.", Toast.LENGTH_SHORT).show();
        });

        // dev: force a nickname sync (only useful when it is local and the DB is empty)
        android.widget.Button btnNickSync = findViewById(R.id.btn_dev_nick_sync);
        if (btnNickSync != null) {
            btnNickSync.setOnClickListener(v -> {
                if (!OnlineFeatures.available(this)) return;
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                eu.kodanetwork.mchost.util.NicknameSync.sync(this, true);
            });
        }

        // the practical developer tools
        Button btnExportLogs = findViewById(R.id.btn_dev_export_logs);
        Button btnClearCache = findViewById(R.id.btn_dev_clear_cache);
        Button btnForceCrash = findViewById(R.id.btn_dev_force_crash);
        Button btnResetOnboarding = findViewById(R.id.btn_dev_reset_onboarding);
        Button btnNukeServers = findViewById(R.id.btn_dev_nuke_servers);
        Button btnWipeJvms = findViewById(R.id.btn_dev_wipe_jvms);
        Button btnHwStats = findViewById(R.id.btn_dev_hw_stats);
        Button btnStrictMode = findViewById(R.id.btn_dev_strict_mode);

        if (btnExportLogs != null) {
            btnExportLogs.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                try {
                    java.io.File downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
                    java.io.File logFile = new java.io.File(downloadsDir, "kodahosting_logcat_" + System.currentTimeMillis() + ".txt");
                    Process process = Runtime.getRuntime().exec("logcat -d");
                    java.io.InputStream is = process.getInputStream();
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(logFile);
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = is.read(buffer)) > 0) {
                        fos.write(buffer, 0, len);
                    }
                    fos.close();
                    is.close();
                    Toast.makeText(this, "Logs exported to:\n" + logFile.getAbsolutePath(), Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(this, "Log export failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (btnClearCache != null) {
            btnClearCache.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
                try {
                    java.io.File cacheDir = getCacheDir();
                    if (cacheDir != null && cacheDir.isDirectory()) {
                        for (java.io.File file : cacheDir.listFiles()) {
                            file.delete();
                        }
                    }
                    Toast.makeText(this, "App Cache cleared successfully.", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(this, "Failed to clear cache", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (btnResetOnboarding != null) {
            btnResetOnboarding.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
                prefs.edit()
                        .putBoolean("onboarding_complete", false)
                        .putBoolean("eula_accepted", false)
                        .putBoolean("tutorial_completed_v2", false)
                        .putInt("tutorial_phase", 0)
                        // MainActivity checks tos_accepted_v3, not eula_accepted, so without
                        // resetting these the first-open dialog never comes back
                        .putBoolean("tos_accepted_v3", false)
                        .putLong("accepted_tos_version_ts", 0L)
                        .putBoolean("first_server_sheet_seen", false)
                        .putBoolean("first_server_force_show", false)
                        .putInt("first_server_sheet_revision", 0)
                        .apply();
                eu.kodanetwork.mchost.service.ServerWidgets.update(this,null);
                Toast.makeText(this, getString(eu.kodanetwork.mchost.R.string.tutorial_replay_hint), Toast.LENGTH_LONG).show();
            });
        }

        Button btnResetFirstServer = findViewById(R.id.btn_dev_reset_first_server);
        if (btnResetFirstServer != null) {
            btnResetFirstServer.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
                prefs.edit()
                        .putBoolean("first_server_sheet_seen", false)
                        .putBoolean("first_server_force_show", true)
                        .putInt("first_server_sheet_revision", 0)
                        .apply();
                Toast.makeText(this, getString(eu.kodanetwork.mchost.R.string.dev_reset_first_server_done),
                        Toast.LENGTH_LONG).show();
            });
        }

        if (btnNukeServers != null) {
            btnNukeServers.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                Toast.makeText(this, "Deleting all servers (network entries included)...", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    java.util.List<eu.kodanetwork.mchost.model.ServerInstance> servers =
                            eu.kodanetwork.mchost.model.ServerRepo.get(this).all();
                    eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient fn =
                            new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this);
                    String appUuid = prefs.getString("app_uuid", "unknown");
                    String deviceToken = prefs.getString("device_token", "");
                    int cleaned = 0;
                    for (eu.kodanetwork.mchost.model.ServerInstance srv : servers) {
                        // 1. the DNS records go, otherwise the subdomain stays occupied
                        if (srv.getSubdomain() != null && !srv.getSubdomain().isEmpty()) {
                            try {
                                fn.deleteDnsLink("", srv.getSubdomain(), srv.getBaseDomain());
                            } catch (Exception ignored) { }
                        }
                        // 2. the tombstone through the RPC, exactly like the normal delete flow
                        try {
                            java.net.HttpURLConnection patchConn = (java.net.HttpURLConnection) new java.net.URL(
                                    eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                                            + "/rest/v1/rpc/rpc_patch_server").openConnection();
                            patchConn.setRequestMethod("POST");
                            patchConn.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                            patchConn.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                            patchConn.setRequestProperty("Content-Type", "application/json");
                            patchConn.setDoOutput(true);
                            String jsonPatch = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + deviceToken
                                    + "\", \"p_host\":\"" + srv.getSubdomain() + "\", \"p_payload\": {\"host\": \"deleted_"
                                    + srv.getSubdomain() + "\", \"server_version\": \"DELETED\"}}";
                            patchConn.getOutputStream().write(jsonPatch.getBytes("UTF-8"));
                            patchConn.getResponseCode();
                            patchConn.disconnect();
                        } catch (Exception ignored) { }
                        cleaned++;
                    }
                    // 3. local entries + files
                    for (eu.kodanetwork.mchost.model.ServerInstance srv : servers) {
                        eu.kodanetwork.mchost.model.ServerRepo.get(this).delete(srv.getId());
                    }
                    java.io.File serversDir = new java.io.File(getFilesDir(), "servers");
                    if (serversDir.exists()) {
                        deleteRecursive(serversDir, true);
                    }
                    final int count = cleaned;
                    runOnUiThread(() -> Toast.makeText(this,
                            "All servers deleted from the network and this device (" + count + " removed).",
                            Toast.LENGTH_LONG).show());
                }, "KodaNukeServers").start();
            });
        }

        if (btnWipeJvms != null) {
            btnWipeJvms.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                try {
                    java.io.File jvmDir = new java.io.File(getFilesDir(), "runtimes");
                    if (jvmDir.exists() && jvmDir.isDirectory()) {
                        Runtime.getRuntime().exec("rm -rf " + jvmDir.getAbsolutePath());
                        Toast.makeText(this, "JVM Runtimes wiped! Will redownload on next start.", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "No JVM directory found.", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(this, "Failed to wipe JVMs: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (btnHwStats != null) {
            btnHwStats.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                eu.kodanetwork.mchost.util.DevOverlayManager.getInstance().toggle(this);
            });
        }

        if (btnStrictMode != null) {
            btnStrictMode.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                android.os.StrictMode.setThreadPolicy(new android.os.StrictMode.ThreadPolicy.Builder()
                        .detectAll()
                        .penaltyLog()
                        .penaltyFlashScreen()
                        .build());
                android.os.StrictMode.setVmPolicy(new android.os.StrictMode.VmPolicy.Builder()
                        .detectAll()
                        .penaltyLog()
                        .build());
                Toast.makeText(this, "StrictMode Enabled! (Check Logcat & Screen flashes on I/O)", Toast.LENGTH_LONG).show();
            });
        }

        if (btnForceCrash != null) {
            btnForceCrash.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 100);
                throw new RuntimeException("Force crash via Developer Options (Testing CrashFixer)");
            });
        }

        cardAppInfo.setOnClickListener(v -> {
            long now = System.currentTimeMillis();
            if (now - lastDevClickTime > 500) {
                devClicks = 0;
            }
            lastDevClickTime = now;
            devClicks++;

            if (devClicks >= 10 && !prefs.getBoolean("dev_mode_unlocked", false)) {
                prefs.edit().putBoolean("dev_mode_unlocked", true).apply();
                cardDevOptions.setVisibility(View.VISIBLE);
                Toast.makeText(this, R.string.dev_unlocked, Toast.LENGTH_LONG).show();
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 100);
            }
        });

        setupMaterial3Developer();
    }

    private void setupMaterial3Developer() {
        com.google.android.material.switchmaterial.SwitchMaterial switchM3 = findViewById(R.id.switch_dev_material3);
        android.widget.LinearLayout m3Options = findViewById(R.id.ll_m3_options);
        
        if (switchM3 == null || m3Options == null) return;
        
        boolean m3Enabled = prefs.getBoolean("dev_material3_enabled", false);
        switchM3.setChecked(m3Enabled);
        m3Options.setVisibility(m3Enabled ? View.VISIBLE : View.GONE);
        
        switchM3.setOnCheckedChangeListener((btn, checked) -> {
            prefs.edit().putBoolean("dev_material3_enabled", checked).apply();
            m3Options.setVisibility(checked ? View.VISIBLE : View.GONE);
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            Toast.makeText(this, checked ? "Material 3 aktiviert" : "Material 3 deaktiviert", Toast.LENGTH_SHORT).show();
            btn.postDelayed(this::recreate, 300);
        });
        
        com.google.android.material.switchmaterial.SwitchMaterial switchTerminal = findViewById(R.id.switch_dev_terminal);
        if (switchTerminal != null) {
            switchTerminal.setChecked(prefs.getBoolean("dev_terminal_enabled", false));
            switchTerminal.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean("dev_terminal_enabled", checked).apply();
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            });
        }

        // notion skin, dev option. the skins paint the same tree, so only one may be on.
        com.google.android.material.switchmaterial.SwitchMaterial switchNotion = findViewById(R.id.switch_dev_notion);
        if (switchNotion != null) {
            switchNotion.setChecked(prefs.getBoolean("dev_notion_skin_enabled", false));
            switchNotion.setOnCheckedChangeListener((btn, checked) -> {
                if (checked) {
                    exclusiveSkin("notion");
                    eu.kodanetwork.mchost.util.NotionSkinHelper.markIntroPending(this);
                } else {
                    prefs.edit().putBoolean("dev_notion_skin_enabled", false).apply();
                }
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                Toast.makeText(this, checked ? getString(R.string.dev_notion_skin_on) : getString(R.string.dev_notion_skin_off), Toast.LENGTH_SHORT).show();
                btn.postDelayed(this::recreate, 320);
            });
        }

        // apple skin, dev option, same exclusivity
        com.google.android.material.switchmaterial.SwitchMaterial switchApple = findViewById(R.id.switch_dev_apple);
        if (switchApple != null) {
            switchApple.setChecked(prefs.getBoolean("dev_apple_skin_enabled", false));
            switchApple.setOnCheckedChangeListener((btn, checked) -> {
                if (checked) {
                    exclusiveSkin("apple");
                    eu.kodanetwork.mchost.util.AppleSkinHelper.markIntroPending(this);
                } else {
                    prefs.edit().putBoolean("dev_apple_skin_enabled", false).apply();
                }
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                Toast.makeText(this, checked ? getString(R.string.dev_apple_skin_on) : getString(R.string.dev_apple_skin_off), Toast.LENGTH_SHORT).show();
                btn.postDelayed(this::recreate, 320);
            });
        }
        
        // mono skin, dev option. black and white, follows dark/light/auto.
        com.google.android.material.switchmaterial.SwitchMaterial switchMono = findViewById(R.id.switch_dev_mono);
        if (switchMono != null) {
            switchMono.setChecked(eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this));
            switchMono.setOnCheckedChangeListener((btn, checked) -> {
                if (checked) {
                    exclusiveSkin("mono");
                    eu.kodanetwork.mchost.util.MonoSkinHelper.markIntroPending(this);
                } else {
                    prefs.edit().putBoolean("dev_mono_skin_enabled", false).apply();
                }
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                Toast.makeText(this, checked
                        ? getString(R.string.dev_mono_skin_on)
                        : getString(R.string.dev_mono_skin_off), Toast.LENGTH_SHORT).show();
                btn.postDelayed(this::recreate, 320);
            });
        }

        setupM3ColorModeSegmented();
        setupM3ColorPresets();
    }

    /**
     * every skin paints the same activity tree, so enabling one has to switch the others off.
     * keep is "notion", "apple", "mono" or null, and cyber steps aside too because its cards
     * would fight the skin palette.
     */
    private void exclusiveSkin(String keep) {
        prefs.edit()
                .putBoolean("dev_notion_skin_enabled", "notion".equals(keep))
                .putBoolean("dev_apple_skin_enabled", "apple".equals(keep))
                .putBoolean("dev_mono_skin_enabled", "mono".equals(keep))
                .putBoolean("dev_sleek_enabled", "sleek".equals(keep))
                .putBoolean("dev_terminal_enabled", "terminal".equals(keep))
                .putBoolean("dev_material3_enabled", "m3".equals(keep))
                .putString("app_theme", "modern")
                .apply();
    }

    private void setupM3ColorModeSegmented() {
        TextView btnDynamic = findViewById(R.id.btn_m3_dynamic);
        TextView btnCustom = findViewById(R.id.btn_m3_custom);
        View pill = findViewById(R.id.pill_m3_color_mode);
        View customColorSection = findViewById(R.id.ll_m3_custom_color);
        android.widget.FrameLayout container = findViewById(R.id.container_m3_color_mode);
        
        if (btnDynamic == null || btnCustom == null || pill == null || customColorSection == null) return;
        
        String mode = prefs.getString("m3_color_mode", "dynamic");
        boolean isDynamic = "dynamic".equals(mode);
        
        customColorSection.setVisibility(isDynamic ? View.GONE : View.VISIBLE);
        
        btnDynamic.setTextColor(isDynamic ? 0xFFFFFFFF : 0xFF888899);
        btnCustom.setTextColor(isDynamic ? 0xFF888899 : 0xFFFFFFFF);
        
        container.post(() -> {
            int width = container.getWidth() / 2;
            pill.getLayoutParams().width = width;
            pill.requestLayout();
            pill.setTranslationX(isDynamic ? 0 : width);
        });
        
        View.OnClickListener clickListener = v -> {
            boolean newIsDynamic = v.getId() == R.id.btn_m3_dynamic;
            if (newIsDynamic == "dynamic".equals(prefs.getString("m3_color_mode", "dynamic"))) return;
            
            prefs.edit().putString("m3_color_mode", newIsDynamic ? "dynamic" : "custom").apply();
            customColorSection.setVisibility(newIsDynamic ? View.GONE : View.VISIBLE);
            
            btnDynamic.setTextColor(newIsDynamic ? 0xFFFFFFFF : 0xFF888899);
            btnCustom.setTextColor(newIsDynamic ? 0xFF888899 : 0xFFFFFFFF);
            
            int width = container.getWidth() / 2;
            pill.animate().translationX(newIsDynamic ? 0 : width).setDuration(250)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f)).start();
                
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
            v.postDelayed(this::recreate, 300);
        };
        
        btnDynamic.setOnClickListener(clickListener);
        btnCustom.setOnClickListener(clickListener);
    }
    
    private void setupM3ColorPresets() {
        android.widget.LinearLayout llPresets = findViewById(R.id.ll_m3_color_presets);
        View preview = findViewById(R.id.view_m3_color_preview);
        
        if (llPresets == null || preview == null) return;
        
        int currentColor = eu.kodanetwork.mchost.util.Material3ThemeHelper.getCustomColor(this);
        
        if (preview.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
            ((android.graphics.drawable.GradientDrawable)preview.getBackground()).setColor(currentColor);
        } else {
            preview.setBackgroundColor(currentColor);
        }
        
        llPresets.removeAllViews();
        
        int margin = (int)(4 * getResources().getDisplayMetrics().density);
        int size = (int)(36 * getResources().getDisplayMetrics().density);
        
        for (int i = 0; i < eu.kodanetwork.mchost.util.Material3ThemeHelper.COLOR_PRESETS.length; i++) {
            final int color = eu.kodanetwork.mchost.util.Material3ThemeHelper.COLOR_PRESETS[i];
            
            View circle = new View(this);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(size, size);
            lp.setMargins(margin, 0, margin, 0);
            circle.setLayoutParams(lp);
            
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            gd.setColor(color);
            if (color == currentColor) {
                gd.setStroke((int)(3 * getResources().getDisplayMetrics().density), 0xFFFFFFFF);
            }
            circle.setBackground(gd);
            
            circle.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
                prefs.edit().putInt("m3_custom_color", color).apply();
                v.postDelayed(this::recreate, 300);
            });
            
            llPresets.addView(circle);
        }
    }

    // colors for light/dark
    private int btnBgNormal()   { return isLight() ? 0xFFE5E7EB : 0xFF2E2A26; } // dark fill, reads as a button
    private int btnBgActive()   { return 0xFFFF6B00; } // the active button is Tactical Orange
    private int btnTextNormal() { return isLight() ? 0xFF6B7280 : 0xFFE6E2DE; } // light enough to read on the fill
    private int btnTextActive() { return 0xFFFFFFFF; } // active text is white
    private int cardBg()        { return isLight() ? 0xFFFFFFFF : 0xFF16110D; }
    private int pageBg()        { return isLight() ? 0xFFF5F5F5 : 0xFF0A0807; }
    private int headerBg()      { return pageBg(); }
    private int textPrimary()   { return isLight() ? 0xFF111827 : 0xFFE6E6FA; } // lavender vs slate
    private int textSecondary() { return isLight() ? 0xFF6B7280 : 0xFF7E7E8F; }

    private void styleTrack(View track) {
        if (track == null) return;
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        gd.setCornerRadius(getResources().getDimension(R.dimen.koda_control_radius));
        gd.setColor(isLight() ? 0xFFE5E7EB : 0xFF161622); // the track behind the pill
        track.setBackground(gd);
        track.setPadding(
            (int)(2 * getResources().getDisplayMetrics().density),
            (int)(2 * getResources().getDisplayMetrics().density),
            (int)(2 * getResources().getDisplayMetrics().density),
            (int)(2 * getResources().getDisplayMetrics().density)
        );
    }

    /**
     * paints a toggle button. the fill is a plain rounded drawable instead of MaterialButton's
     * own shape, because that shape keeps an inset and left a lighter strip above the fill
     * that read as a torn background.
     */
    private void tintBtn(Button btn, int bgColor, int textColor) {
        if (btn == null) return;
        if (bgColor == 0) {
            btn.setBackground(null);
        } else {
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(getResources().getDimension(R.dimen.koda_control_radius));
            bg.setColor(bgColor);
            btn.setBackground(bg);
        }
        if (btn instanceof com.google.android.material.button.MaterialButton) {
            com.google.android.material.button.MaterialButton mb = (com.google.android.material.button.MaterialButton) btn;
            // same colour as the drawable, so MaterialButton cannot tint it into something else
            mb.setBackgroundTintList(bgColor == 0 ? null
                    : android.content.res.ColorStateList.valueOf(bgColor));
            mb.setStrokeWidth(0);
            mb.setInsetTop(0);
            mb.setInsetBottom(0);
            mb.setStateListAnimator(null);
            mb.setElevation(0f);
            mb.setRippleColor(android.content.res.ColorStateList.valueOf(0x22FF6B00));
        }
        btn.setTextColor(textColor);
        btn.setAllCaps(false);
    }

    private void stylePremiumButtons() {
        eu.kodanetwork.mchost.util.HapticUtil.applyHaptics(this);
    }

    private void setupGeminiApi() {
        View layoutGemini = findViewById(R.id.layout_gemini_settings);
        String email = prefs.getString("account_email", "");
        if (!eu.kodanetwork.mchost.util.OwnerCheck.isOwnerEmail(email)) {
            if (layoutGemini != null) layoutGemini.setVisibility(View.GONE);
            return;
        } else {
            if (layoutGemini != null) layoutGemini.setVisibility(View.VISIBLE);
        }

        android.widget.EditText etApiKey = findViewById(R.id.et_gemini_api_key);
        View btnSave = findViewById(R.id.btn_save_gemini_key);
        if (etApiKey != null) {
            String savedKey = prefs.getString("gemini_api_key", "");
            etApiKey.setText(savedKey);
            
            etApiKey.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    prefs.edit().putString("gemini_api_key", s.toString()).apply();
                }
            });
            
            if (btnSave != null) {
                btnSave.setOnClickListener(v -> {
                if (!OnlineFeatures.available(this)) return;
                    String key = etApiKey.getText().toString().trim();
                    if (key.isEmpty()) return;
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                    prefs.edit().putString("gemini_api_key", key).apply();
                    Toast.makeText(this, "Pinging Gemini API...", Toast.LENGTH_SHORT).show();
                    
                    new Thread(() -> {
                        try {
                            String urlStr = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent?key=" + key;
                            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
                            conn.setRequestMethod("POST");
                            conn.setRequestProperty("Content-Type", "application/json");
                            conn.setDoOutput(true);
                            String payload = "{\"contents\":[{\"parts\":[{\"text\":\"Ping! Reply with 'Pong!'\"}]}]}";
                            conn.getOutputStream().write(payload.getBytes());
                            
                            int code = conn.getResponseCode();
                            if (code == 200) {
                                runOnUiThread(() -> {
                                    Toast.makeText(SettingsActivity.this, "✅ Gemini API is working!", Toast.LENGTH_LONG).show();
                                    try {
                                        android.os.Vibrator vib = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                                        if (vib != null && vib.hasVibrator()) vib.vibrate(android.os.VibrationEffect.createOneShot(100, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                                    } catch (Exception ignored) {}
                                });
                            } else {
                                runOnUiThread(() -> {
                                    Toast.makeText(SettingsActivity.this, "❌ API Error (" + code + "). Invalid Key?", Toast.LENGTH_LONG).show();
                                    try {
                                        android.os.Vibrator vib = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                                        if (vib != null && vib.hasVibrator()) {
                                            long[] pattern = {0, 50, 100, 50};
                                            vib.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1));
                                        }
                                    } catch (Exception ignored) {}
                                });
                            }
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(SettingsActivity.this, "❌ Error: " + e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    }).start();
                });
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAccountLink();
    }

    private boolean wasOffline;

    @Override public void onInternetChanged(boolean online) {
        if (online && wasOffline) {
            setupAccountManagement();
            refreshAccountLink();
        }
        wasOffline = !online;
    }

    private void refreshAccountLink() {
        if (!OnlineFeatures.available(this)) return;
        setupAccountLink();
        if (prefs.getBoolean("auto_generate_code", false) && eu.kodanetwork.mchost.network.supabase.SupabaseAuth.isLoggedIn(this)) {
            prefs.edit().putBoolean("auto_generate_code", false).apply();
            Button btnGen = findViewById(R.id.btn_generate_code);
            if (btnGen != null) {
                // drop the cooldown, this tap is on purpose
                prefs.edit().putLong("last_code_gen", 0).apply();
                btnGen.performClick();
            }
        }
    }

    private void setupAccountLink() {
        if (!OnlineFeatures.available(this)) return;
        LinearLayout container = findViewById(R.id.ll_linked_accounts_container);
        if (container == null) return;
        
        // keep the instructions and the generate button where they are
        TextView tvInstructions = findViewById(R.id.tv_link_instructions);
        Button btnGen = findViewById(R.id.btn_generate_code);
        
        // old account rows are removed when the answer arrives, not before
        
        TextView tvStatus = findViewById(R.id.tv_link_status);
        String currentCode = prefs.getString("link_code", null);
        String appUuid = prefs.getString("app_uuid", null);

        if (appUuid == null) {
            appUuid = java.util.UUID.randomUUID().toString();
            prefs.edit().putString("app_uuid", appUuid).apply();
        }

        final String finalAppUuid = appUuid;
        
        // generate code button (only generates, unlinking lives elsewhere now)
        btnGen.setText("Link New Account");
        btnGen.setOnClickListener(v -> {
            if (!OnlineFeatures.available(this)) return;
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            if (!eu.kodanetwork.mchost.network.supabase.SupabaseAuth.isLoggedIn(this)) {
                Toast.makeText(this, R.string.acc_link_login_first, Toast.LENGTH_LONG).show();
                Intent intent = new Intent(this, eu.kodanetwork.mchost.ui.design.LoginPageActivity.class);
                intent.putExtra("from_link_button", true);
                startActivity(intent);
                return;
            }
            long lastGen = prefs.getLong("last_code_gen", 0);
            if (System.currentTimeMillis() - lastGen < 60000) {
                long left = 60 - ((System.currentTimeMillis() - lastGen) / 1000);
                Toast.makeText(this, "Please wait " + left + "s before generating a new code.", Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.edit().putLong("last_code_gen", System.currentTimeMillis()).apply();

            // the new code comes from rpc_regenerate_link_code: the row exists
            // exactly once per device (unique index on app_uuid), the raw INSERT
            // that used to be here created a DUPLICATE row with its own
            // device_token on every tap
            new Thread(() -> {
                try {
                    org.json.JSONObject body = new org.json.JSONObject()
                            .put("p_app_uuid", finalAppUuid)
                            .put("p_device_token", prefs.getString("device_token", ""));
                    java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                            + "/rest/v1/rpc/rpc_regenerate_link_code");
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                    conn.setRequestProperty("apikey", anonKey);
                    // anon key as bearer: the session JWT expires after 1h,
                    // the device_token in the payload is what authorizes
                    conn.setRequestProperty("Authorization", "Bearer " + anonKey);
                    conn.setDoOutput(true);
                    java.io.OutputStream os = conn.getOutputStream();
                    os.write(body.toString().getBytes());
                    os.flush(); os.close();

                    int responseCode = conn.getResponseCode();
                    java.io.InputStreamReader r = new java.io.InputStreamReader(responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream());
                    StringBuilder sb = new StringBuilder();
                    int c; while ((c = r.read()) != -1) sb.append((char) c);
                    r.close();
                    final String newCode = sb.toString().replace("\"", "").trim();
                    if (responseCode >= 400 || newCode.length() < 8) {
                        runOnUiThread(() -> android.widget.Toast.makeText(SettingsActivity.this,
                                "Link Error: " + sb.toString(), android.widget.Toast.LENGTH_LONG).show());
                        return;
                    }
                    runOnUiThread(() -> {
                        prefs.edit().putString("link_code", newCode).apply();
                        setupAccountLink();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> android.widget.Toast.makeText(SettingsActivity.this,
                            "Exception: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show());
                }
            }).start();
        });

        if (currentCode != null) {
            tvStatus.setText("Code generated: " + currentCode);
            tvStatus.setTextColor(0xFFFFCC00);
            tvStatus.setVisibility(View.VISIBLE);
            tvInstructions.setText(getString(R.string.link_steps).replace("<code\\>", currentCode).replace("<code>", currentCode).replace("<代码>", currentCode));
            tvInstructions.setVisibility(View.VISIBLE);
        } else {
            tvStatus.setVisibility(View.GONE);
            tvInstructions.setVisibility(View.GONE);
        }

        // fetch all linked accounts for this appUuid/authId
        new Thread(() -> {
            try {
                // also update last_active, one rpc call patches all rows of this app_uuid
                java.net.URL patchUrl = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_user");
                java.net.HttpURLConnection patchConn = (java.net.HttpURLConnection) patchUrl.openConnection();
                patchConn.setRequestMethod("POST");
                patchConn.setRequestProperty("Content-Type", "application/json");
                String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                patchConn.setRequestProperty("apikey", anonKey);
                
                patchConn.setRequestProperty("Authorization", "Bearer " + anonKey);
                
                patchConn.setDoOutput(true);
                // the telemetry patch needs the device_token since the security fix
                String deviceToken = prefs.getString("device_token", "");
                java.io.OutputStream pos = patchConn.getOutputStream();
                pos.write(("{\"p_app_uuid\":\"" + finalAppUuid + "\", \"p_device_token\":\"" + deviceToken + "\", \"p_payload\": {\"app_state\":\"FOREGROUND\"}}").getBytes());
                pos.flush(); pos.close();
                patchConn.getResponseCode();

                // linked accounts go through the token RPC since the security fix
                java.net.URL accUrl = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_get_linked_accounts");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) accUrl.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("apikey", anonKey);
                conn.setRequestProperty("Authorization", "Bearer " + anonKey);
                java.io.OutputStream aos = conn.getOutputStream();
                aos.write(("{\"p_app_uuid\":\"" + finalAppUuid + "\", \"p_device_token\":\"" + deviceToken + "\"}").getBytes());
                aos.flush(); aos.close();

                if (conn.getResponseCode() == 200) {
                    java.io.InputStreamReader r = new java.io.InputStreamReader(conn.getInputStream());
                    StringBuilder sb = new StringBuilder();
                    int c; while ((c = r.read()) != -1) sb.append((char) c);
                    r.close();

                    String json = sb.toString();
                    if (json.length() > 5) {
                        org.json.JSONArray arr = new org.json.JSONArray(json);
                        runOnUiThread(() -> {
                            // clear the old rows right before the new ones go in
                            for (int i = container.getChildCount() - 1; i >= 0; i--) {
                                View child = container.getChildAt(i);
                                if (child.getTag() != null && child.getTag().equals("dynamic_account")) {
                                    container.removeViewAt(i);
                                }
                            }
                            renderAccounts(arr, container);
                            // do NOT clear link_code just because accounts exist:
                            // the user may have just generated a NEW code for a SECOND
                            // account. the code is only thrown away in
                            // fetchLinkStatus (consumption seen) and resolvePendingLink
                            // (Allow clicked). here: show a pending request if there is one.
                            checkPendingLinkRequest(finalAppUuid);
                        });
                    } else {
                        runOnUiThread(() -> {
                            for (int i = container.getChildCount() - 1; i >= 0; i--) {
                                View child = container.getChildAt(i);
                                if (child.getTag() != null && child.getTag().equals("dynamic_account")) {
                                    container.removeViewAt(i);
                                }
                            }
                        });
                    }
                    if (currentCode != null) {
                        fetchLinkStatus(finalAppUuid, currentCode); // keep polling
                    }
                }
            } catch (Exception ignored) {}
        }).start();
    }
    
    private void renderAccounts(org.json.JSONArray arr, LinearLayout container) {
        for (int i = 0; i < arr.length(); i++) {
            try {
                org.json.JSONObject obj = arr.getJSONObject(i);
                String mcName = obj.getString("mc_username");
                String rowId = obj.getString("id");
                boolean isMain = obj.optBoolean("is_main", false);
                
                // one row per account
                final float accD = getResources().getDisplayMetrics().density;
                LinearLayout accLayout = new LinearLayout(this);
                accLayout.setOrientation(LinearLayout.HORIZONTAL);
                accLayout.setTag("dynamic_account");
                accLayout.setGravity(android.view.Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.setMargins(0, 0, 0, (int) (12 * accD));
                accLayout.setLayoutParams(lp);
                
                // the mc head, now straight from mojang: the old services served the
                // default steve for real accounts like SDI_0
                android.widget.ImageView ivHead = new android.widget.ImageView(this);
                int headSize = (int) (44 * accD);
                ivHead.setLayoutParams(new LinearLayout.LayoutParams(headSize, headSize));
                eu.kodanetwork.mchost.util.MinecraftHeadLoader.load(this, mcName, headSize, bmp -> {
                    if (bmp != null) ivHead.setImageBitmap(bmp);
                });
                accLayout.addView(ivHead);
                
                // name and role, tapping them opens the same permissions sheet as Manage
                LinearLayout textLayout = new LinearLayout(this);
                textLayout.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, -2, 1.0f);
                tLp.setMargins((int) (12 * accD), 0, 0, 0);
                textLayout.setLayoutParams(tLp);
                textLayout.setClickable(true);
                textLayout.setOnClickListener(v -> {
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 60);
                    showAccountPermissionsSheet(rowId, mcName);
                });
                
                TextView tvName = new TextView(this);
                tvName.setText(mcName);
                tvName.setTextColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this)
                        ? 0xFF1A1A1A : 0xFFF5F5F7);
                tvName.setTextSize(15);
                textLayout.addView(tvName);
                
                TextView tvRole = new TextView(this);
                tvRole.setText(isMain ? "Main Account" : "Secondary Account");
                tvRole.setTextColor(0xFF8A8A9A);
                tvRole.setTextSize(12);
                tvRole.setSingleLine(true);
                textLayout.addView(tvRole);
                
                accLayout.addView(textLayout);
                
                Button btnManage = new Button(this);
                btnManage.setText("Manage");
                btnManage.setTextSize(12);
                btnManage.setTextColor(0xFFFF8C38);
                btnManage.setMinWidth(0);
                btnManage.setMinimumWidth(0);
                btnManage.setPadding(0, 0, (int) (10 * accD), 0);
                btnManage.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                btnManage.setOnClickListener(v -> {
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                    showAccountPermissionsSheet(rowId, mcName);
                });
                accLayout.addView(btnManage);
                
                // unlink button
                Button btnUnlink = new Button(this);
                btnUnlink.setText("Unlink");
                btnUnlink.setTextSize(12);
                btnUnlink.setTextColor(0xFFFF8A80);
                btnUnlink.setMinWidth(0);
                btnUnlink.setMinimumWidth(0);
                btnUnlink.setPadding(0, 0, 0, 0);
                btnUnlink.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                btnUnlink.setOnClickListener(v -> {
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                    new Thread(() -> {
                        try {
                            String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();

                            // unlinking goes through its own token RPC since the security
                            // fix (direct DELETEs and app_uuid/auth_id patches are locked)
                            int patchCode = -1;
                            try {
                                String myAppUuid = eu.kodanetwork.mchost.App.getPrefs(SettingsActivity.this).getString("app_uuid", "");
                                String deviceToken = eu.kodanetwork.mchost.App.getPrefs(SettingsActivity.this).getString("device_token", "");
                                java.net.HttpURLConnection patchConn = (java.net.HttpURLConnection) new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_unlink_account").openConnection();
                                patchConn.setRequestMethod("POST");
                                patchConn.setRequestProperty("apikey", anonKey);
                                patchConn.setRequestProperty("Authorization", "Bearer " + anonKey);
                                patchConn.setRequestProperty("Content-Type", "application/json");
                                patchConn.setDoOutput(true);
                                patchConn.getOutputStream().write(("{\"p_app_uuid\":\"" + myAppUuid + "\", \"p_device_token\":\"" + deviceToken + "\", \"p_target_id\":\"" + rowId + "\"}").getBytes());
                                patchCode = patchConn.getResponseCode();
                            } catch (Exception ignored) {}

                            final int finalPatchCode = patchCode;
                            if (finalPatchCode >= 200 && finalPatchCode < 300) {
                                runOnUiThread(() -> {
                                    android.content.SharedPreferences p = eu.kodanetwork.mchost.App.getPrefs(this);
                                    if (mcName.equals(p.getString("mc_username", ""))) {
                                        p.edit().remove("mc_username").apply();
                                    }
                                    Toast.makeText(this, "Account unlinked", Toast.LENGTH_SHORT).show();
                                    container.removeView(accLayout);
                                });
                            } else {
                                runOnUiThread(() -> Toast.makeText(this, "Unlink failed: HTTP " + finalPatchCode, Toast.LENGTH_LONG).show());
                            }
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    }).start();
                });
                accLayout.addView(btnUnlink);
                
                if (!isMain) {
                    org.json.JSONObject permsObj = obj.optJSONObject("permissions");
                    if (permsObj == null) {
                        try {
                            permsObj = new org.json.JSONObject();
                            // null permissions just stay empty, they are optional
                        } catch (Exception e) {}
                    }
                    final org.json.JSONObject currentPerms = permsObj;
                    accLayout.setClickable(true);
                    
                    android.util.TypedValue outValue = new android.util.TypedValue();
                    getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
                    accLayout.setBackgroundResource(outValue.resourceId);
                    
                    accLayout.setOnClickListener(v -> {
                        openPermissionsDialog(rowId, mcName, currentPerms);
                    });
                }

                // sits right above the Generate Code button
                container.addView(accLayout, container.getChildCount() - 1);
                
            } catch (Exception ignored) {}
        }
    }

    private void setupAccountManagement() {
        TextView tvEmail = findViewById(R.id.tv_account_email);
        androidx.cardview.widget.CardView cardAccount = findViewById(R.id.card_account);
        if (OnlineFeatures.available(this)) loadAccountAvatar();
        
        if (!eu.kodanetwork.mchost.network.supabase.SupabaseAuth.isLoggedIn(this)) {
            tvEmail.setText("Not logged in (Local Mode)");
            cardAccount.setOnClickListener(v -> {
                if (!OnlineFeatures.available(this)) return;
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                startActivity(new Intent(this, eu.kodanetwork.mchost.ui.design.LoginPageActivity.class));
            });
            return;
        }

        String email = prefs.getString("account_email", "Unknown Email");
        tvEmail.setText(email);
        // keep the verified badge in the account sheet current
        if (OnlineFeatures.available(this)) eu.kodanetwork.mchost.util.EmailVerification.check(this,
                verified -> prefs.edit().putBoolean("email_verified", verified).apply());

        cardAccount.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) {
                Toast.makeText(this, "Keine Internetverbindung. Aktion abgebrochen.", Toast.LENGTH_SHORT).show();
                return;
            }

            showAccountSheet(email);
        });


        setupSupport();
      }

    /** the short main account sheet; each category opens its own sheet. */
    private void showAccountSheet(final String email) {
        if (!OnlineFeatures.available(this)) return;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_sheet_title), email);
        sheet.accessory(avatarAccessory(sheet));

        sheet.row(getString(R.string.account_section_profile),
                getString(R.string.account_section_profile_desc), false, x -> {
                    sheet.sheet.dismiss();
                    showProfileSheet(email);
                });
        sheet.divider();
        sheet.row(getString(R.string.account_notifications),
                getString(R.string.account_notifications_desc), false, x -> {
                    sheet.sheet.dismiss();
                    startActivity(new Intent(this, eu.kodanetwork.mchost.ui.NotificationsActivity.class));
                });
        sheet.divider();
            sheet.row(getString(R.string.account_devices),
                    getString(R.string.account_devices_desc), false, x -> {
                        sheet.sheet.dismiss();
                        eu.kodanetwork.mchost.ui.DevicesSheet.show(this,
                                () -> showAccountSheet(email));
                    });
        sheet.divider();
        sheet.row(getString(R.string.account_section_transfer),
                getString(R.string.account_section_transfer_desc), false, x -> {
                    sheet.sheet.dismiss();
                    showTransferSheet(email);
                });
        sheet.divider();
        sheet.row(getString(R.string.account_section_privacy),
                getString(R.string.account_section_privacy_desc), false, x -> {
                    sheet.sheet.dismiss();
                    showPrivacySheet(email);
                });
        sheet.divider();
        sheet.row(getString(R.string.account_section_account),
                getString(R.string.account_section_account_desc), true, x -> {
                    sheet.sheet.dismiss();
                    showAccountActionsSheet(email);
                });
        sheet.secondary(getString(R.string.praetor_action_cancel), x -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** big avatar on the right of the sheet title, with a change action below it. */
    private android.view.View avatarAccessory(final eu.kodanetwork.mchost.util.KodaSheet sheet) {
        final float d = getResources().getDisplayMetrics().density;
        int size = (int) (60 * d);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        android.widget.FrameLayout photo = new android.widget.FrameLayout(this);
        photo.setLayoutParams(new android.widget.LinearLayout.LayoutParams(size, size));

        android.widget.TextView initial = new android.widget.TextView(this);
        initial.setText(initialForAvatar());
        initial.setTextColor(0xFFFFFFFF);
        initial.setTextSize(22);
        initial.setGravity(android.view.Gravity.CENTER);
        initial.setBackgroundResource(R.drawable.bg_avatar_circle);
        initial.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda),
                android.graphics.Typeface.BOLD);
        photo.addView(initial, new android.widget.FrameLayout.LayoutParams(size, size));

        android.widget.ImageView image = new android.widget.ImageView(this);
        image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        image.setVisibility(android.view.View.GONE);
        android.widget.ImageView cardAvatar = findViewById(R.id.iv_account_avatar);
        if (cardAvatar != null && cardAvatar.getVisibility() == android.view.View.VISIBLE
                && cardAvatar.getDrawable() != null) {
            image.setImageDrawable(cardAvatar.getDrawable());
            image.setVisibility(android.view.View.VISIBLE);
            initial.setVisibility(android.view.View.GONE);
        }
        photo.addView(image, new android.widget.FrameLayout.LayoutParams(size, size));
        box.addView(photo);

        // the card may still be on the fallback initial while the profile request
        // is in flight, so the cached url keeps the real picture in the sheet.
        if (image.getVisibility() != android.view.View.VISIBLE) {
            String cached = eu.kodanetwork.mchost.App.getPrefs(this)
                    .getString("account_avatar_url", "");
            if (!cached.isEmpty()) {
                com.bumptech.glide.Glide.with(this).load(cached).circleCrop().into(image);
                image.setVisibility(android.view.View.VISIBLE);
                initial.setVisibility(android.view.View.GONE);
            }
        }

        android.widget.TextView change = new android.widget.TextView(this);
        change.setText(R.string.account_change_avatar);
        change.setTextColor(0xFFFF8C38);
        change.setTextSize(10);
        change.setGravity(android.view.Gravity.CENTER);
        change.setPadding(0, (int) (6 * d), 0, 0);
        change.setClickable(true);
        change.setFocusable(true);
        change.setOnClickListener(v -> {
            sheet.sheet.dismiss();
            pickAvatar();
        });
        box.addView(change);
        return box;
    }

    private String initialForAvatar() {
        String name = prefs.getString("nickname", "");
        if (name.isEmpty()) name = prefs.getString("account_email", "?");
        return name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
    }

    /** the same profile picture as the website; the initial is the fallback. */
    private void loadAccountAvatar() {
        final android.widget.ImageView avatar = findViewById(R.id.iv_account_avatar);
        final TextView initial = findViewById(R.id.tv_account_avatar_initial);
        if (avatar == null || initial == null) return;
        String fallback = prefs.getString("nickname", "");
        if (fallback.isEmpty()) fallback = prefs.getString("account_email", "?");
        initial.setText(fallback.isEmpty() ? "?" : fallback.substring(0, 1).toUpperCase());

        // show the cached picture immediately, then refresh it from the profile
        String cachedAvatar = prefs.getString("account_avatar_url", "");
        if (!cachedAvatar.isEmpty()) loadAvatarFromUrl(cachedAvatar);

        final String appUuid = prefs.getString("app_uuid", "");
        final String token = prefs.getString("device_token", "");
        if (appUuid.isEmpty() || token.isEmpty()) return;

        new Thread(() -> {
            try {
                java.net.URL url = new java.net.URL(
                        eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                                + "/rest/v1/rpc/rpc_get_user_profile");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                org.json.JSONObject body = new org.json.JSONObject()
                        .put("p_app_uuid", appUuid).put("p_device_token", token);
                c.getOutputStream().write(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                java.util.Scanner sc = new java.util.Scanner(c.getInputStream()).useDelimiter("\\A");
                org.json.JSONObject obj = new org.json.JSONObject(sc.hasNext() ? sc.next() : "{}");
                c.disconnect();

                final String avatarUrl = obj.optString("avatar_url", "");
                final String nick = obj.optString("nickname", "");
                if (isFinishing() || isDestroyed()) return;
                runOnUiThread(() -> {
                    if (!nick.isEmpty()) {
                        prefs.edit().putString("nickname", nick).apply();
                        initial.setText(nick.substring(0, 1).toUpperCase());
                    }
                    if (!avatarUrl.isEmpty()) {
                        prefs.edit().putString("account_avatar_url", avatarUrl).apply();
                        com.bumptech.glide.Glide.with(SettingsActivity.this)
                                .load(avatarUrl).circleCrop().into(avatar);
                        avatar.setVisibility(android.view.View.VISIBLE);
                        initial.setVisibility(android.view.View.GONE);
                    } else {
                        prefs.edit().remove("account_avatar_url").apply();
                        avatar.setVisibility(android.view.View.GONE);
                        avatar.setImageDrawable(null);
                        initial.setVisibility(android.view.View.VISIBLE);
                    }
                });
            } catch (Exception ignored) {
            }
        }, "KodaAvatar").start();
    }

    /** change the display name that is shown on the website and in the app. */
    private void showDisplayNameSheet() {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.welcome_nickname_title),
                getString(R.string.welcome_nickname_text));
        final android.widget.EditText input = sheet.field(prefs.getString("nickname", ""),
                getString(R.string.welcome_nickname_hint), false);
        input.setSingleLine(true);
        sheet.add(input, 48);
        sheet.primary(getString(R.string.praetor_action_save), v -> {
            String name = input.getText().toString().trim();
            if (!eu.kodanetwork.mchost.util.NicknameSync.isValid(name)) {
                Toast.makeText(this, R.string.nickname_invalid, Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.edit().putString("nickname", name).apply();
            eu.kodanetwork.mchost.util.NicknameSync.sync(this, false);
            sheet.sheet.dismiss();
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** opens the system picker for a new profile picture. */
    private void pickAvatar() {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("image/*");
            startActivityForResult(Intent.createChooser(intent,
                    getString(R.string.account_profile_picture)), REQ_AVATAR);
        } catch (Exception e) {
            Toast.makeText(this, R.string.account_avatar_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void uploadAvatar(android.net.Uri uri) {
        if (!OnlineFeatures.available(this)) return;
        Toast.makeText(this, R.string.account_avatar_uploading, Toast.LENGTH_SHORT).show();
        eu.kodanetwork.mchost.util.AvatarUploader.upload(this, uri,
                new eu.kodanetwork.mchost.util.AvatarUploader.Callback() {
                    @Override
                    public void onSuccess(String publicUrl) {
                        Toast.makeText(SettingsActivity.this, R.string.account_avatar_done,
                                Toast.LENGTH_SHORT).show();
                        loadAvatarFromUrl(publicUrl);
                    }

                    @Override
                    public void onError(String message) {
                        Toast.makeText(SettingsActivity.this,
                                getString(R.string.account_avatar_failed) + " " + message,
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void loadAvatarFromUrl(String url) {
        android.widget.ImageView avatar = findViewById(R.id.iv_account_avatar);
        TextView initial = findViewById(R.id.tv_account_avatar_initial);
        if (avatar == null) return;
        prefs.edit().putString("account_avatar_url", url).apply();
        com.bumptech.glide.Glide.with(this).load(url).circleCrop().into(avatar);
        avatar.setVisibility(android.view.View.VISIBLE);
        if (initial != null) initial.setVisibility(android.view.View.GONE);
    }

    /** enable or disable 2FA from the account sheet, reusing the existing password flow. */
    private void showTwoFactorSheet() {
        final boolean enabled = prefs.getBoolean("2fa_enabled", false);
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.two_factor),
                getString(enabled ? R.string.enabled : R.string.disabled));
        sheet.primary(getString(enabled ? R.string.disable_2fa : R.string.enable_2fa), v -> {
            sheet.sheet.dismiss();
            if (enabled) {
                prefs.edit().putBoolean("2fa_enabled", false).apply();
                sync2FAToSupabase(false, prefs.getString("2fa_password", null));
                setup2FA();
                Toast.makeText(this, R.string.disabled, Toast.LENGTH_SHORT).show();
            } else {
                promptFor2FAPassword(true);
            }
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** profile rows: avatar, username, mail, password and 2FA. */
    private void showProfileSheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_section_profile), email);
        sheet.accessory(avatarAccessory(sheet));
        final boolean verified = prefs.getBoolean("email_verified", false);
        sheet.row(getString(verified ? R.string.email_verified : R.string.email_not_verified),
                verified ? null : getString(R.string.verify_email_body), false, x -> {
                    if (verified) return;
                    sheet.sheet.dismiss();
                    showVerifyEmailSheet(email);
                });
        sheet.divider();
        sheet.row(getString(R.string.account_profile_picture),
                getString(R.string.account_profile_picture_desc), false, x -> {
                    sheet.sheet.dismiss();
                    pickAvatar();
                });
        sheet.divider();
        sheet.row(getString(R.string.welcome_nickname_title),
                prefs.getString("nickname", ""), false, x -> {
                    sheet.sheet.dismiss();
                    showDisplayNameSheet();
                });
        sheet.divider();
        sheet.row(getString(R.string.praetor_action_change_password), null, false, x -> {
            sheet.sheet.dismiss();
            showChangePasswordSheet(email);
        });
        sheet.divider();
        final boolean twoFaOn = prefs.getBoolean("2fa_enabled", false);
        sheet.row(getString(R.string.two_factor),
                getString(twoFaOn ? R.string.enabled : R.string.disabled), false, x -> {
                    sheet.sheet.dismiss();
                    showTwoFactorSheet();
                });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            showAccountSheet(email);
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** the two device transfer directions. */
    private void showTransferSheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_section_transfer));
        sheet.row(getString(R.string.transfer_settings_send), null, false, x -> {
            sheet.sheet.dismiss();
            openTransferPicker();
        });
        sheet.divider();
        sheet.row(getString(R.string.transfer_settings_receive), null, false, x -> {
            sheet.sheet.dismiss();
            startActivity(new Intent(this,
                    eu.kodanetwork.mchost.transfer.TransferReceiverActivity.class));
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            showAccountSheet(email);
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** export, deletion and the request history. */
    private void showPrivacySheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_section_privacy));
        sheet.row(getString(R.string.data_request_export),
                getString(R.string.data_request_export_desc), false, x -> {
                    sheet.sheet.dismiss();
                    createDataRequest(eu.kodanetwork.mchost.util.DataRequests.EXPORT);
                });
        sheet.divider();
        sheet.row(getString(R.string.data_request_delete),
                getString(R.string.data_request_delete_desc), true, x -> {
                    sheet.sheet.dismiss();
                    confirmDataDeleteRequest();
                });
        sheet.divider();
        sheet.row(getString(R.string.data_requests_title), null, false, x -> {
            sheet.sheet.dismiss();
            startActivity(new Intent(this, eu.kodanetwork.mchost.ui.DataRequestActivity.class));
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            showAccountSheet(email);
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** the destructive account actions. */
    private void showAccountActionsSheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_section_account));
        sheet.row(getString(R.string.praetor_action_delete_account), null, true, x -> {
            sheet.sheet.dismiss();
            Intent intent = new Intent(this, eu.kodanetwork.mchost.ui.PraetorConfirmActivity.class);
            intent.putExtra("action", "delete_account");
            startActivity(intent);
        });
        sheet.divider();
        sheet.row(getString(R.string.praetor_action_logout), null, true, x -> {
            sheet.sheet.dismiss();
            confirmLogout();
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            showAccountSheet(email);
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void createDataRequest(final String kind) {
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
        new Thread(() -> {
            eu.kodanetwork.mchost.util.DataRequests.CreateResult result =
                    eu.kodanetwork.mchost.util.DataRequests.create(this, kind, "");
            runOnUiThread(() -> Toast.makeText(this,
                    result.ok ? R.string.data_request_created
                            : eu.kodanetwork.mchost.util.DataRequests.errorMessage(result.error),
                    Toast.LENGTH_LONG).show());
        }, "KodaDataRequest").start();
    }

    /** the full delete needs an admin decision, so it asks once more with the wait. */
    private void confirmDataDeleteRequest() {
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.data_request_delete_confirm_title),
                getString(R.string.data_request_delete_confirm_body));
        sheet.primaryWithCountdown(getString(R.string.data_request_delete), 5, v -> {
            sheet.sheet.dismiss();
            createDataRequest(eu.kodanetwork.mchost.util.DataRequests.DELETE);
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** first step: explain, then send the code. */
    private void showVerifyEmailSheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.verify_email_title), getString(R.string.verify_email_body));
        sheet.primary(getString(R.string.verify_email_send), v -> {
            sheet.sheet.dismiss();
            eu.kodanetwork.mchost.network.ResendHelper.sendOTP(email,
                    new eu.kodanetwork.mchost.network.ResendHelper.Callback() {
                        @Override
                        public void onSuccess() {
                            runOnUiThread(() -> showVerifyEmailCodeSheet(email));
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> Toast.makeText(SettingsActivity.this, message,
                                    Toast.LENGTH_LONG).show());
                        }
                    });
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** second step: the code. a correct code marks the account as verified. */
    private void showVerifyEmailCodeSheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.verify_email_title), email);
        final android.widget.EditText input = sheet.field("",
                getString(R.string.verify_email_code_hint), true);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        sheet.add(input, 48);

        sheet.primary(getString(R.string.verify_email_confirm), v -> {
            final String code = input.getText().toString().trim();
            if (code.isEmpty()) return;
            eu.kodanetwork.mchost.network.ResendHelper.verifyOtp(email, code, (valid, error) -> runOnUiThread(() -> {
                if (!valid) {
                    Toast.makeText(this, R.string.verify_email_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                eu.kodanetwork.mchost.util.EmailVerification.markVerified(this, email, ok -> {
                    prefs.edit().putBoolean("email_verified", ok).apply();
                    Toast.makeText(this, ok ? R.string.verify_email_done : R.string.verify_email_failed,
                            Toast.LENGTH_LONG).show();
                    sheet.sheet.dismiss();
                });
            }));
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** change password of the app account, three fields in the shared sheet chrome. */
    private void showChangePasswordSheet(final String email) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_change_password_title));

        final int pwType = android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;

        final android.widget.EditText oldPass = sheet.field("",
                getString(R.string.account_old_password), false);
        oldPass.setInputType(pwType);
        sheet.add(oldPass, 44);

        final android.widget.EditText newPass = sheet.field("",
                getString(R.string.account_new_password), false);
        newPass.setInputType(pwType);
        sheet.add(newPass, 44);

        final android.widget.EditText confirmPass = sheet.field("",
                getString(R.string.account_confirm_password), false);
        confirmPass.setInputType(pwType);
        sheet.add(confirmPass, 44);

        final com.google.android.material.button.MaterialButton save = sheet.primary(
                getString(R.string.praetor_action_save), null);
        save.setOnClickListener(x -> {
            String oldP = oldPass.getText().toString().trim();
            String newP = newPass.getText().toString().trim();
            String confirmP = confirmPass.getText().toString().trim();
            if (oldP.isEmpty()) {
                Toast.makeText(this, getString(R.string.account_password_wrong), Toast.LENGTH_SHORT).show();
                return;
            }
            if (newP.length() < 6) {
                Toast.makeText(this, getString(R.string.account_password_short), Toast.LENGTH_SHORT).show();
                return;
            }
            if (!newP.equals(confirmP)) {
                Toast.makeText(this, getString(R.string.account_password_mismatch), Toast.LENGTH_SHORT).show();
                return;
            }

            save.setEnabled(false);
            // the old password is checked by signing in with it
            eu.kodanetwork.mchost.network.supabase.SupabaseAuth.signInWithEmail(this, email, oldP,
                    new eu.kodanetwork.mchost.network.supabase.SupabaseAuth.AuthCallback() {
                        @Override
                        public void onSuccess() {
                            eu.kodanetwork.mchost.network.supabase.SupabaseAuth.updatePassword(
                                    SettingsActivity.this, newP,
                                    new eu.kodanetwork.mchost.network.supabase.SupabaseAuth.AuthCallback() {
                                        @Override
                                        public void onSuccess() {
                                            runOnUiThread(() -> {
                                                Toast.makeText(SettingsActivity.this,
                                                        getString(R.string.account_password_updated),
                                                        Toast.LENGTH_LONG).show();
                                                sheet.sheet.dismiss();
                                            });
                                        }

                                        @Override
                                        public void onError(String msg) {
                                            runOnUiThread(() -> {
                                                save.setEnabled(true);
                                                Toast.makeText(SettingsActivity.this, msg,
                                                        Toast.LENGTH_LONG).show();
                                            });
                                        }
                                    });
                        }

                        @Override
                        public void onError(String msg) {
                            runOnUiThread(() -> {
                                save.setEnabled(true);
                                Toast.makeText(SettingsActivity.this,
                                        getString(R.string.account_password_wrong),
                                        Toast.LENGTH_LONG).show();
                            });
                        }
                    });
        });

        sheet.secondary(getString(R.string.praetor_action_cancel), x -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** logging out asks once, the servers on this phone are not touched. */
    private void confirmLogout() {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.account_logout_title), getString(R.string.account_logout_body));
        sheet.primary(getString(R.string.praetor_action_logout), x -> {
            sheet.sheet.dismiss();
            eu.kodanetwork.mchost.network.supabase.SupabaseAuth.logout(this);
            Toast.makeText(this, getString(R.string.account_logged_out), Toast.LENGTH_SHORT).show();
            recreate();
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), x -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /**
     * server picker for the outgoing device transfer: one server goes straight
     * to the sender, several get a checkbox sheet first.
     */
    private void openTransferPicker() {
        openTransferPicker(null);
    }

    /** @param targetAppUuid preselected family device, null for the normal target picker */
    public void openTransferPicker(final String targetAppUuid) {
        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;
        java.util.List<eu.kodanetwork.mchost.model.ServerInstance> servers =
                eu.kodanetwork.mchost.model.ServerRepo.get(this).all();
        if (servers.isEmpty()) {
            Toast.makeText(this, getString(R.string.transfer_error_no_servers), Toast.LENGTH_SHORT).show();
            return;
        }
        if (servers.size() == 1) {
            startTransferSender(java.util.Collections.singletonList(servers.get(0).getId()), targetAppUuid);
            return;
        }

        com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                eu.kodanetwork.mchost.ui.ActionMotion.track(new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(getString(R.string.transfer_picker_title));
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(16);
        title.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, eu.kodanetwork.mchost.R.font.font_koda));
        box.addView(title);

        java.util.List<android.widget.CheckBox> boxes = new java.util.ArrayList<>();
        for (eu.kodanetwork.mchost.model.ServerInstance s : servers) {
            android.widget.CheckBox cb = new android.widget.CheckBox(this);
            cb.setText(s.getName());
            cb.setTextColor(0xFFF0F0F0);
            cb.setChecked(true);
            boxes.add(cb);
            box.addView(cb);
        }

        com.google.android.material.button.MaterialButton go =
                eu.kodanetwork.mchost.util.KodaButtons.primary(this, getString(R.string.transfer_picker_start));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad;
        go.setOnClickListener(v -> {
            java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).isChecked()) ids.add(servers.get(i).getId());
            }
            sheet.dismiss();
            if (!ids.isEmpty()) startTransferSender(ids, targetAppUuid);
        });
        box.addView(go, lp);

        sheet.setCancelable(true);
        showChromeSheet(sheet, box);
    }

    private void startTransferSender(java.util.List<String> ids) {
        startTransferSender(ids, null);
    }

    private void startTransferSender(java.util.List<String> ids, String targetAppUuid) {
        android.content.Intent intent = new android.content.Intent(this,
                eu.kodanetwork.mchost.transfer.TransferSenderActivity.class);
        intent.putStringArrayListExtra(eu.kodanetwork.mchost.transfer.TransferSenderActivity.EXTRA_SERVER_IDS,
                new java.util.ArrayList<>(ids));
        if (targetAppUuid != null && !targetAppUuid.isEmpty()) {
            intent.putExtra(eu.kodanetwork.mchost.transfer.TransferSenderActivity.EXTRA_TARGET_APP_UUID,
                    targetAppUuid);
        }
        startActivity(intent);
    }

    private void setupSupport() {
        Button btnReportBug = findViewById(R.id.btn_report_bug);
        Button btnReportServer = findViewById(R.id.btn_report_server);
        Button btnMyTickets = findViewById(R.id.btn_my_tickets);
        Button btnAskAi = findViewById(R.id.btn_ask_ai_help);
        View tvLoginWarning = findViewById(R.id.tv_support_login_warning);
        View llButtons = findViewById(R.id.ll_support_buttons);

        if (btnAskAi != null) {
            btnAskAi.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                AiHelpSheet.show(this, null, null, null);
            });
        }

        if (!eu.kodanetwork.mchost.network.supabase.SupabaseAuth.isLoggedIn(this)) {
            if (tvLoginWarning != null) tvLoginWarning.setVisibility(View.VISIBLE);
            if (llButtons != null) llButtons.setVisibility(View.GONE);
            return;
        } else {
            if (tvLoginWarning != null) tvLoginWarning.setVisibility(View.GONE);
            if (llButtons != null) llButtons.setVisibility(View.VISIBLE);
        }

        if (btnReportBug != null) {
            btnReportBug.setOnClickListener(v -> {
                if (!OnlineFeatures.available(this)) return;
                Intent intent = new Intent(SettingsActivity.this, CreateSupportTicketActivity.class);
                intent.putExtra("TICKET_TYPE", "BUG");
                startActivity(intent);
            });
        }
        
        if (btnReportServer != null) {
            btnReportServer.setOnClickListener(v -> {
                if (!OnlineFeatures.available(this)) return;
                Intent intent = new Intent(SettingsActivity.this, CreateSupportTicketActivity.class);
                intent.putExtra("TICKET_TYPE", "SERVER_REPORT");
                startActivity(intent);
            });
        }
        
        if (btnMyTickets != null) {
            btnMyTickets.setOnClickListener(v -> {
                if (!OnlineFeatures.available(this)) return;
                startActivity(new Intent(SettingsActivity.this, SupportTicketListActivity.class));
            });
        }
    }


    private void fetchLinkStatus(String appUuid, String expectedCode) {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            try {
                String deviceToken = prefs.getString("device_token", "");
                if (deviceToken.isEmpty()) return;
                for (int i = 0; i < 30; i++) {
                    Thread.sleep(2000);
                    if (!OnlineFeatures.available(this)) return;
                    try {
                        java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_get_pending_link");
                        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                        conn.setRequestMethod("POST");
                        conn.setDoOutput(true);
                        conn.setRequestProperty("Content-Type", "application/json");
                        conn.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                        conn.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                        String body = "{\"p_app_uuid\":\"" + appUuid + "\",\"p_device_token\":\"" + deviceToken + "\"}";
                        conn.getOutputStream().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        if (conn.getResponseCode() == 200) {
                            java.util.Scanner sc = new java.util.Scanner(conn.getInputStream()).useDelimiter("\\A");
                            String resp = sc.hasNext() ? sc.next() : "";
                            conn.disconnect();
                            resp = resp.replace("\"", "").trim();
                            if (!resp.isEmpty()) {
                                final String mc = resp;
                                runOnUiThread(() -> showLinkApprovalDialog(appUuid, mc));
                                break;
                            }
                        } else {
                            conn.disconnect();
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {}
        }).start();
    }

    private void syncServersToSupabase() {
        new Thread(() -> {
            try {
                String appUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "unknown");
                String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                String deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
                for (eu.kodanetwork.mchost.model.ServerInstance s : eu.kodanetwork.mchost.model.ServerRepo.get(this).all()) {
                    if (s.getSubdomain() == null || s.getSubdomain().isEmpty()) continue;
                    if (deviceToken.isEmpty()) break;
                    try {
                        // creating and syncing servers goes through rpc_create_server
                        // since the security fix (owner_app_uuid patches and direct
                        // INSERTs are locked, the server belongs to the token holder)
                        java.net.URL createUrl = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_create_server");
                        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) createUrl.openConnection();
                        conn.setRequestMethod("POST");
                        conn.setRequestProperty("Content-Type", "application/json");
                        conn.setRequestProperty("apikey", anonKey);
                        conn.setRequestProperty("Authorization", "Bearer " + anonKey);
                        conn.setDoOutput(true);
                        String json = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + deviceToken + "\", \"p_host\":\"" + s.getSubdomain() + "\"}";
                        conn.getOutputStream().write(json.getBytes());
                        conn.getOutputStream().flush();
                        conn.getOutputStream().close();
                        conn.getResponseCode();
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }).start();
    }

    private void setupStorageOptions() {
        View btnDeleteServers = findViewById(R.id.btn_delete_servers);
        View btnRevokeTos = findViewById(R.id.btn_revoke_tos);

        if (btnDeleteServers != null) {
            btnDeleteServers.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                Intent i = new Intent(this, PraetorConfirmActivity.class);
                i.putExtra("action", "delete_servers");
                startActivity(i);
            });
        }

        if (btnRevokeTos != null) {
            btnRevokeTos.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
                Intent i = new Intent(this, PraetorConfirmActivity.class);
                i.putExtra("action", "revoke_tos");
                startActivity(i);
            });
        }
    }

    private void setupLobbyRemote() {
        bindSwitchRow(R.id.row_lobby_remote, R.id.switch_lobby_remote,
                "lobby_remote_control", true,
                () -> eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80));
    }

    private void setupBetaJni() {
        final android.view.View row = findViewById(R.id.row_legacy_mode);
        final com.google.android.material.switchmaterial.SwitchMaterial sw =
                findViewById(R.id.switch_legacy_mode);
        if (row == null || sw == null) return;

        boolean legacyOn = !prefs.getBoolean("beta_jni_embedded", true); // Default is true (Standard JNI)
        sw.setChecked(legacyOn);

        row.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            boolean currentLegacy = !prefs.getBoolean("beta_jni_embedded", true);
            if (!currentLegacy) {
                showLegacyModeSheet(sw);
            } else {
                prefs.edit().putBoolean("beta_jni_embedded", true).apply();
                sw.setChecked(false);
            }
        });
    }

    /** legacy mode warning as a praetor sheet instead of the old full screen stages. */
    private void showLegacyModeSheet(final com.google.android.material.switchmaterial.SwitchMaterial trigger) {
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                eu.kodanetwork.mchost.ui.ActionMotion.track(new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog));
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout content = kodaSheet(getString(R.string.legacy_sheet_title),
                getString(R.string.legacy_sheet_body));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        al.topMargin = (int) (18 * d);

        TextView cancel = new TextView(this);
        cancel.setText(getString(R.string.praetor_action_cancel));
        cancel.setTextColor(0xFFBCBCC6);
        cancel.setTextSize(13f);
        cancel.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (12 * d));
        cancel.setClickable(true);
        cancel.setFocusable(true);
        cancel.setOnClickListener(v -> sheet.dismiss());
        actions.addView(cancel);

        final com.google.android.material.button.MaterialButton enable =
                new com.google.android.material.button.MaterialButton(this);
        enable.setText(getString(R.string.legacy_sheet_waiting, 5));
        enable.setTextColor(0xFFFFFFFF);
        enable.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF5449));
        enable.setCornerRadius(getResources().getDimensionPixelSize(R.dimen.koda_control_radius));
        enable.setTextSize(13f);
        enable.setAllCaps(false);
        enable.setInsetTop(0);
        enable.setInsetBottom(0);
        enable.setEnabled(false);
        actions.addView(enable);
        content.addView(actions, al);

        final android.os.CountDownTimer timer = new android.os.CountDownTimer(5000, 1000) {
            @Override public void onTick(long ms) {
                enable.setText(getString(R.string.legacy_sheet_waiting, (int) (ms / 1000)));
            }
            @Override public void onFinish() {
                enable.setText(getString(R.string.legacy_sheet_enable));
                enable.setEnabled(true);
            }
        };
        timer.start();

        enable.setOnClickListener(v -> {
            timer.cancel();
            prefs.edit().putBoolean("beta_jni_embedded", false).apply();
            if (trigger != null) trigger.setChecked(true);
            Toast.makeText(this, getString(R.string.legacy_sheet_enabled), Toast.LENGTH_SHORT).show();
            sheet.dismiss();
        });
        sheet.setOnDismissListener(x -> timer.cancel());

        sheet.setCancelable(true);
        showChromeSheet(sheet, content);
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 300), 300);
    }

    /**
     * the sheet chrome every settings sheet shares: warm surface, small wordmark with the
     * red triangle, left aligned title and body. callers append controls and actions.
     */
    private LinearLayout kodaSheet(String title, String body) {
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundResource(R.drawable.bg_koda_sheet);
        content.setPadding((int) (24 * d), (int) (12 * d), (int) (24 * d), (int) (24 * d));

        View handle = new View(this);
        android.graphics.drawable.GradientDrawable hb = new android.graphics.drawable.GradientDrawable();
        hb.setColor(0xFF3A3A44);
        hb.setCornerRadius(2 * d);
        handle.setBackground(hb);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams((int) (32 * d), (int) (4 * d));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = (int) (18 * d);
        content.addView(handle, hlp);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView wm = new TextView(this);
        wm.setText(android.text.Html.fromHtml(
                "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                android.text.Html.FROM_HTML_MODE_LEGACY));
        wm.setTextSize(11f);
        android.graphics.Typeface sg = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.space_grotesk_regular);
        wm.setTypeface(sg != null ? sg : android.graphics.Typeface.DEFAULT);
        wm.setLetterSpacing(0.18f);
        header.addView(wm);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        content.addView(header);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(0xFFF5F5F7);
        t.setTextSize(21f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(0, (int) (10 * d), 0, 0);
        content.addView(t);

        if (body != null && !body.isEmpty()) {
            TextView b = new TextView(this);
            b.setText(body);
            b.setTextColor(0xFFBCBCC6);
            b.setTextSize(14f);
            b.setLineSpacing(2 * d, 1f);
            b.setPadding(0, (int) (10 * d), 0, 0);
            content.addView(b);
        }
        return content;
    }

    /**
     * the chrome every hand-built settings sheet needs: draw behind the system bars, move the
     * content out of the nav bar, keep the nav bar in the sheet colour and reveal after layout.
     */
    private void showChromeSheet(
            final com.google.android.material.bottomsheet.BottomSheetDialog sheet,
            final android.view.View content) {
        sheet.setContentView(content);
        eu.kodanetwork.mchost.util.KodaSheet.styleWindow(sheet.getWindow());
        eu.kodanetwork.mchost.util.KodaSheet.applyInsets(content, 24);
        eu.kodanetwork.mchost.util.SheetFix.apply(sheet);
        sheet.show();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(0xFF241C18);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        content.post(() -> eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(content));
    }

    /** one permission row: label on the left, the switch on the right. */
    private LinearLayout permissionRow(String label, android.widget.Switch sw) {
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (4 * d), 0, (int) (4 * d));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFF0F0F0);
        tv.setTextSize(14f);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        row.addView(sw);

        sw.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFB388FF));
        sw.setTrackTintList(android.content.res.ColorStateList.valueOf(0x668E6BD9));
        return row;
    }

    /** the 8 permissions of one linked account, editable in a sheet. */
    private void showAccountPermissionsSheet(final String rowId, final String mcName) {
        if (!OnlineFeatures.available(this)) return;
        final float d = getResources().getDisplayMetrics().density;
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                eu.kodanetwork.mchost.ui.ActionMotion.track(new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog));
        final LinearLayout content = kodaSheet(getString(R.string.acc_sheet_title, mcName),
                getString(R.string.acc_sheet_body));

        final String[] keys = {"perm_start", "perm_stop", "perm_restart", "perm_settings",
                "perm_players", "perm_plugins", "perm_console", "perm_delete"};
        final String[] labels = {getString(R.string.acc_perm_start), getString(R.string.acc_perm_stop),
                getString(R.string.acc_perm_restart), getString(R.string.acc_perm_settings),
                getString(R.string.acc_perm_players), getString(R.string.acc_perm_plugins),
                getString(R.string.acc_perm_console), getString(R.string.acc_perm_delete)};
        final java.util.Map<String, android.widget.Switch> switches = new java.util.HashMap<>();

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, (int) (8 * d), 0, 0);

        for (int i = 0; i < keys.length; i++) {
            android.widget.Switch sw = new android.widget.Switch(this);
            switches.put(keys[i], sw);
            list.addView(permissionRow(labels[i], sw));
            View sep = new View(this);
            sep.setBackgroundColor(0x1AFFFFFF);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 1);
            slp.topMargin = (int) (8 * d);
            slp.bottomMargin = (int) (8 * d);
            list.addView(sep, slp);
        }
        sv.addView(list);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svlp.topMargin = (int) (14 * d);
        content.addView(sv, svlp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        al.topMargin = (int) (16 * d);

        TextView cancel = new TextView(this);
        cancel.setText(getString(R.string.praetor_action_cancel));
        cancel.setTextColor(0xFFBCBCC6);
        cancel.setTextSize(13f);
        cancel.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (12 * d));
        cancel.setClickable(true);
        cancel.setFocusable(true);
        cancel.setOnClickListener(v -> sheet.dismiss());
        actions.addView(cancel);

        final com.google.android.material.button.MaterialButton save =
                new com.google.android.material.button.MaterialButton(this);
        save.setText(getString(R.string.acc_sheet_save));
        save.setTextColor(0xFF1A0F00);
        save.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF6B00));
        save.setCornerRadius(getResources().getDimensionPixelSize(R.dimen.koda_control_radius));
        save.setTextSize(13f);
        save.setAllCaps(false);
        save.setInsetTop(0);
        save.setInsetBottom(0);
        actions.addView(save);
        content.addView(actions, al);

        save.setOnClickListener(v -> {
            save.setEnabled(false);
            save.setText(getString(R.string.pra_saving));
            new Thread(() -> {
                int code = -1;
                try {
                    org.json.JSONObject permsObj = new org.json.JSONObject();
                    for (String key : keys) {
                        permsObj.put(key, switches.get(key).isChecked());
                    }
                    org.json.JSONObject payload = new org.json.JSONObject();
                    payload.put("permissions", permsObj);

                    String appUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "");
                    String deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
                    String body = "{\"p_admin_app_uuid\": \"" + appUuid + "\", \"p_admin_device_token\": \"" + deviceToken
                            + "\", \"p_target_id\": \"" + rowId + "\", \"p_payload\": " + payload + "}";
                    java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                            + "/rest/v1/rpc/rpc_admin_patch_user");
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                    conn.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setDoOutput(true);
                    conn.getOutputStream().write(body.getBytes());
                    code = conn.getResponseCode();
                } catch (Exception ignored) {}
                final int resultCode = code;
                runOnUiThread(() -> {
                    if (resultCode == 200 || resultCode == 204) {
                        Toast.makeText(this, getString(R.string.pra_saved), Toast.LENGTH_SHORT).show();
                        sheet.dismiss();
                    } else {
                        Toast.makeText(this, getString(R.string.pra_save_failed) + " (" + resultCode + ")",
                                Toast.LENGTH_LONG).show();
                        save.setEnabled(true);
                        save.setText(getString(R.string.acc_sheet_save));
                    }
                });
            }).start();
        });

        sheet.setCancelable(true);
        showChromeSheet(sheet, content);

        // load the current flags
        if (rowId == null) return;
        new Thread(() -> {
            try {
                String appUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "");
                String deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
                java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                        + "/rest/v1/rpc/rpc_admin_list_users");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                conn.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                conn.getOutputStream().write(("{\"p_admin_app_uuid\":\"" + appUuid
                        + "\", \"p_admin_device_token\":\"" + deviceToken + "\"}").getBytes());
                if (conn.getResponseCode() == 200) {
                    java.util.Scanner s = new java.util.Scanner(conn.getInputStream()).useDelimiter("\\A");
                    String resp = s.hasNext() ? s.next() : "";
                    org.json.JSONArray arr = new org.json.JSONArray(resp);
                    org.json.JSONObject perms = null;
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject row = arr.getJSONObject(i);
                        if (rowId.equals(row.optString("id"))) {
                            perms = row.optJSONObject("permissions");
                            break;
                        }
                    }
                    final org.json.JSONObject found = perms;
                    if (found != null) {
                        runOnUiThread(() -> {
                            for (String key : keys) {
                                switches.get(key).setChecked(found.optBoolean(key, false));
                            }
                        });
                    }
                }
            } catch (Exception ignored) {}
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_AVATAR && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            uploadAvatar(data.getData());
            return;
        }
        if (requestCode == 9002 && resultCode == RESULT_OK) {
            prefs.edit().putBoolean("beta_jni_embedded", false).apply();
            com.google.android.material.switchmaterial.SwitchMaterial sw =
                    findViewById(R.id.switch_legacy_mode);
            if (sw != null) sw.setChecked(true);
        }
    }

    private void openPermissionsDialog(String rowId, String mcName, org.json.JSONObject currentPerms) {
        String[] permKeys = {"perm_start", "perm_stop", "perm_hibernate", "perm_delete", "perm_players", "perm_plugins", "perm_console", "perm_settings"};
        String[] permNames = {"Start Server", "Stop Server", "Hibernate Server", "Delete Server", "Manage Players", "Manage Plugins", "Send Console Commands", "Server Settings"};
        boolean[] checkedItems = new boolean[permKeys.length];
        
        for (int i = 0; i < permKeys.length; i++) {
            checkedItems[i] = currentPerms.optBoolean(permKeys[i], false);
        }
        
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Permissions: " + mcName)
            .setMultiChoiceItems(permNames, checkedItems, (dialog, which, isChecked) -> {
                checkedItems[which] = isChecked;
            })
            .setPositiveButton("Save", (dialog, which) -> {
                org.json.JSONObject newPerms = new org.json.JSONObject();
                try {
                    for (int i = 0; i < permKeys.length; i++) {
                        newPerms.put(permKeys[i], checkedItems[i]);
                    }
                } catch (Exception ignored) {}
                
                String jsonStr = newPerms.toString();
                // send the permission change up
                new Thread(() -> {
                    try {
                        String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                        java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_user_by_id");
                        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                        conn.setRequestMethod("POST");
                        conn.setRequestProperty("apikey", anonKey);
                        conn.setRequestProperty("Authorization", "Bearer " + anonKey);
                        conn.setRequestProperty("Content-Type", "application/json");
                        conn.setDoOutput(true);
                        String myAppUuid = eu.kodanetwork.mchost.App.getPrefs(SettingsActivity.this).getString("app_uuid", "");
                        String deviceToken = eu.kodanetwork.mchost.App.getPrefs(SettingsActivity.this).getString("device_token", "");
                        conn.getOutputStream().write(("{\"p_app_uuid\":\"" + myAppUuid + "\", \"p_device_token\":\"" + deviceToken + "\", \"p_id\":\"" + rowId + "\", \"p_payload\": {\"permissions\": " + jsonStr + "}}").getBytes());
                        int code = conn.getResponseCode();
                        if (code >= 200 && code < 300) {
                            runOnUiThread(() -> {
                                Toast.makeText(this, "Permissions saved", Toast.LENGTH_SHORT).show();
                                setupAccountLink(); // reload UI to show changes
                            });
                        } else {
                            runOnUiThread(() -> Toast.makeText(this, "Failed to save: HTTP " + code, Toast.LENGTH_SHORT).show());
                        }
                    } catch (Exception e) {
                        runOnUiThread(() -> Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                    }
                }).start();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }
    

    private void setup2FA() {
        TextView tvStatus = findViewById(R.id.tv_2fa_status);
        Button btnToggle = findViewById(R.id.btn_2fa_toggle);
        Button btnSetPassword = findViewById(R.id.btn_2fa_set_password);

        boolean is2FAEnabled = prefs.getBoolean("2fa_enabled", false);
        String password = prefs.getString("2fa_password", null);

        if (is2FAEnabled && password != null) {
            tvStatus.setText("2FA Status: Enabled");
            tvStatus.setTextColor(0xFF00E676);
            btnToggle.setText("Disable 2FA");
            btnSetPassword.setVisibility(View.VISIBLE);
            btnSetPassword.setText("Change 2FA Password");
        } else {
            tvStatus.setText("2FA Status: Disabled");
            tvStatus.setTextColor(0xFFFF4444);
            btnToggle.setText("Enable 2FA");
            btnSetPassword.setVisibility(View.GONE);
        }

        btnToggle.setOnClickListener(v -> {
            if (is2FAEnabled) {
                prefs.edit().putBoolean("2fa_enabled", false).apply();
                sync2FAToSupabase(false, prefs.getString("2fa_password", null));
                setup2FA();
            } else {
                if (password == null) {
                    promptFor2FAPassword(true);
                } else {
                    prefs.edit().putBoolean("2fa_enabled", true).apply();
                    sync2FAToSupabase(true, password);
                    setup2FA();
                }
            }
        });

        btnSetPassword.setOnClickListener(v -> {
            promptFor2FAPassword(false);
        });
    }

    private void promptFor2FAPassword(boolean enableAfter) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Enter a secure password");

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Set 2FA Password")
            .setMessage("This password will be required in Minecraft when using /myservers.")
            .setView(input)
            .setPositiveButton("Save", (d, w) -> {
                String newPass = input.getText().toString().trim();
                if (newPass.isEmpty()) {
                    Toast.makeText(this, "Password cannot be empty", Toast.LENGTH_SHORT).show();
                    return;
                }
                prefs.edit().putString("2fa_password", newPass).apply();
                if (enableAfter) {
                    prefs.edit().putBoolean("2fa_enabled", true).apply();
                }
                sync2FAToSupabase(prefs.getBoolean("2fa_enabled", false), newPass);
                setup2FA();
                Toast.makeText(this, "2FA Password saved!", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void setupBiometrics() {
        com.google.android.material.switchmaterial.SwitchMaterial swMain = findViewById(R.id.switch_bio_main);
        LinearLayout llOptions = findViewById(R.id.ll_bio_options);
        com.google.android.material.checkbox.MaterialCheckBox cbResume = findViewById(R.id.cb_bio_resume);
        com.google.android.material.checkbox.MaterialCheckBox cbCold = findViewById(R.id.cb_bio_cold_start);
        com.google.android.material.checkbox.MaterialCheckBox cbServer = findViewById(R.id.cb_bio_server_click);
        com.google.android.material.checkbox.MaterialCheckBox cbCreate = findViewById(R.id.cb_bio_create_server);
        com.google.android.material.checkbox.MaterialCheckBox cbDelete = findViewById(R.id.cb_bio_delete_server);

        boolean enabled = prefs.getBoolean("bio_enabled", false);
        swMain.setChecked(enabled);
        llOptions.setVisibility(enabled ? View.VISIBLE : View.GONE);

        cbResume.setChecked(prefs.getBoolean("bio_on_resume", false));
        cbCold.setChecked(prefs.getBoolean("bio_on_cold_start", false));
        cbServer.setChecked(prefs.getBoolean("bio_on_server_click", false));
        cbCreate.setChecked(prefs.getBoolean("bio_on_create_server", false));
        if (cbDelete != null) cbDelete.setChecked(prefs.getBoolean("bio_on_delete_server", false));

        swMain.setOnCheckedChangeListener((btn, isChecked) -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80);
            if (isChecked) {
                eu.kodanetwork.mchost.util.BiometricHelper.startAuth(this, false);
                prefs.edit().putBoolean("bio_enabled", true).apply();
                llOptions.setVisibility(View.VISIBLE);
            } else {
                prefs.edit().putBoolean("bio_enabled", false).apply();
                llOptions.setVisibility(View.GONE);
            }
        });

        cbResume.setOnCheckedChangeListener((btn, isChecked) -> prefs.edit().putBoolean("bio_on_resume", isChecked).apply());
        cbCold.setOnCheckedChangeListener((btn, isChecked) -> prefs.edit().putBoolean("bio_on_cold_start", isChecked).apply());
        cbServer.setOnCheckedChangeListener((btn, isChecked) -> prefs.edit().putBoolean("bio_on_server_click", isChecked).apply());
        cbCreate.setOnCheckedChangeListener((btn, isChecked) -> prefs.edit().putBoolean("bio_on_create_server", isChecked).apply());
        if (cbDelete != null) {
            cbDelete.setOnCheckedChangeListener((btn, isChecked) ->
                    prefs.edit().putBoolean("bio_on_delete_server", isChecked).apply());
        }
    }

    private void sync2FAToSupabase(boolean enabled, String password) {
        if (!OnlineFeatures.available(this)) return;
        String appUuid = prefs.getString("app_uuid", null);
        if (appUuid == null) return;
        new Thread(() -> {
            try {
                java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_user");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                conn.setRequestProperty("apikey", anonKey);
                conn.setRequestProperty("Authorization", "Bearer " + anonKey);
                conn.setDoOutput(true);

                String deviceToken = prefs.getString("device_token", "");
                String json = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + deviceToken + "\", \"p_payload\": {\"two_fa_enabled\": " + enabled + ", \"two_fa_password\": " + (password == null ? "null" : "\"" + password + "\"") + "}}";
                java.io.OutputStream os = conn.getOutputStream();
                os.write(json.getBytes());
                os.flush(); os.close();
                conn.getResponseCode();
            } catch (Exception e) {}
        }).start();
    }

    private void setupDeviceInfo() {
        View llHeader = findViewById(R.id.ll_info_header);
        View llContent = findViewById(R.id.ll_info_content);
        TextView tvIcon = findViewById(R.id.tv_info_icon);
        TextView tvText = findViewById(R.id.tv_info_text);

        llHeader.setOnClickListener(v -> {
            boolean isVisible = llContent.getVisibility() == View.VISIBLE;
            llContent.setVisibility(isVisible ? View.GONE : View.VISIBLE);
            tvIcon.setText(isVisible ? "▼" : "▲");
            if (!isVisible) updateDeviceInfoText(tvText);
        });
    }

    private void updateDeviceInfoText(TextView tv) {
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
        long totalRam = mi.totalMem / 1048576L;
        long freeRam = mi.availMem / 1048576L;
        int cores = Runtime.getRuntime().availableProcessors();
        
        long baseServerRam = 1536; // 1.5GB
        long playerRam = 100; // 100MB per player
        long usableRam = totalRam - 2048; // 2GB stay for the OS
        if (usableRam < 0) usableRam = 0;
        
        int estimatedServers = (int) (usableRam / baseServerRam);
        int maxPlayers = estimatedServers > 0 ? (int) ((usableRam - baseServerRam) / playerRam) : 0;
        if (maxPlayers < 0) maxPlayers = 0;
        int maxPlugins = estimatedServers > 0 ? (int) (usableRam / 50) : 0; // ~50MB per plugin

        String appVersion = "Unknown";
        try {
            android.content.pm.PackageInfo pInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
            appVersion = pInfo.versionName;
        } catch (Exception ignored) {}

        String info = "App Version: " + appVersion + "\n" +
            "Android OS: " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")\n\n" +
            "Hardware Specs:\n" +
            "- CPU Cores: " + cores + "\n" +
            "- Total RAM: " + totalRam + " MB\n" +
            "- Free RAM: " + freeRam + " MB\n\n" +
            "Capacity Estimates:\n" +
            "- Max Servers: " + Math.max(1, estimatedServers) + "\n" +
            "- Max Players (approx): " + (maxPlayers == 0 ? 10 : maxPlayers) + "\n" +
            "- Max Plugins (approx): " + (maxPlugins == 0 ? 20 : maxPlugins);
            
        tv.setText(info);
    }

    private void deleteRecursive(java.io.File fileOrDirectory, boolean deleteRoot) {
        if (fileOrDirectory.isDirectory()) {
            java.io.File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (java.io.File child : children) {
                    deleteRecursive(child, true);
                }
            }
        }
        if (deleteRoot) fileOrDirectory.delete();
    }


    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        App.resetAfkTimer();
        return super.dispatchTouchEvent(ev);
    }

    /** true only when the system really has a USB accessory attached, a forged intent cannot fake that. */
    private boolean hasAttachedUsbAccessory() {
        try {
            android.hardware.usb.UsbManager usb = (android.hardware.usb.UsbManager) getSystemService(USB_SERVICE);
            android.hardware.usb.UsbAccessory[] accessories = usb != null ? usb.getAccessoryList() : null;
            return accessories != null && accessories.length > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private void applyThemeModeToActivity() {
        boolean light = isLight();

        // tag the root and activity content so ThemeHelper leaves them alone
        View root = getWindow().getDecorView().getRootView();
        root.setTag(eu.kodanetwork.mchost.R.id.tag_themed, "BLOCKED");

        View settingsRoot = findViewById(R.id.settings_root);
        if (settingsRoot != null) {
            settingsRoot.setTag(eu.kodanetwork.mchost.R.id.tag_themed, "BLOCKED");
            settingsRoot.setBackgroundColor(pageBg());
        }

        View scrollView = findViewById(R.id.settings_scroll);
        if (scrollView != null) {
            scrollView.setTag(eu.kodanetwork.mchost.R.id.tag_themed, "BLOCKED");
            scrollView.setBackgroundColor(pageBg());
        }

        View contentView = findViewById(R.id.settings_content);
        if (contentView != null) {
            contentView.setTag(eu.kodanetwork.mchost.R.id.tag_themed, "BLOCKED");
            contentView.setBackgroundColor(pageBg());
        }

        // the top bar gets its own styling
        if (settingsRoot != null) {
            View btnBack = settingsRoot.findViewById(R.id.btn_back);
            if (btnBack != null && btnBack.getParent() instanceof View) {
                View topBar = (View) btnBack.getParent();
                topBar.setBackgroundColor(headerBg());
                topBar.setTag(eu.kodanetwork.mchost.R.id.tag_themed, "BLOCKED");
            }
        }

        // status bar and nav bar
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
            getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
            
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (light) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }

        // mono owns the palette. the window/insets above still matter, the classic
        // repaint below would undo every hairline the skin just painted.
        if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this)) return;

        // then the card backgrounds and text colors, all of them
        applyThemeToAllViews(getWindow().getDecorView());

        // some buttons have hardcoded dark colors, fix them in light mode
        if (light) {
            int btnBg = 0xFFE5E7EB;
            int textCol = textPrimary();
            tintBtn((Button)findViewById(R.id.btn_2fa_toggle), btnBg, textCol);
            tintBtn((Button)findViewById(R.id.btn_2fa_set_password), btnBg, textCol);
            com.google.android.material.switchmaterial.SwitchMaterial legacySw =
                    findViewById(R.id.switch_legacy_mode);
            if (legacySw != null) legacySw.setTrackTintList(
                    android.content.res.ColorStateList.valueOf(0x448A8A9A));

            // the danger zone rows bring their own colors now

            View geminiInput = findViewById(R.id.ll_gemini_input_container);
            if (geminiInput != null) geminiInput.setBackgroundTintList(android.content.res.ColorStateList.valueOf(btnBg));
            TextView tvGeminiInput = findViewById(R.id.et_gemini_api_key);
            if (tvGeminiInput != null) {
                tvGeminiInput.setTextColor(textCol);
                tvGeminiInput.setHintTextColor(textSecondary());
            }
        }
    }

    private void applyThemeToAllViews(View v) {
        if (v == null) return;
        boolean light = isLight();
        
        // tag it so ThemeHelper keeps its hands off
        v.setTag(eu.kodanetwork.mchost.R.id.tag_themed, "BLOCKED");

        if (v instanceof androidx.cardview.widget.CardView) {
            androidx.cardview.widget.CardView cv = (androidx.cardview.widget.CardView) v;
            cv.setCardBackgroundColor(cardBg());
            cv.setCardElevation(0f);
        } else if (light && (v.getClass() == View.class || v instanceof android.view.ViewGroup)) {
            eu.kodanetwork.mchost.util.ThemeHelper.applyLightSurface(v);
        }

        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                applyThemeToAllViews(vg.getChildAt(i));
            }
        }

        if (v instanceof TextView && !(v instanceof Button)) {
            TextView tv = (TextView) v;
            int color = tv.getTextColors().getDefaultColor();
            
            // section headers (orange or red) stay
            if (color == 0xFFFF6B00 || color == 0xFFFF4444) {
                // keep the orange/red as it is
                return;
            }
            // status colors (green) stay
            if (color == 0xFF00E676) return;

            // white/light text becomes primary
            if (color == 0xFFFFFFFF || color == 0xFFF0F0F0 || color == 0xFFCCCCDD || color == textPrimary()) {
                tv.setTextColor(textPrimary());
            } else if (color == 0xFF888899 || color == 0xFFAAAAAA || color == 0xFF555566 || color == textSecondary()) {
                tv.setTextColor(textSecondary());
            }
            // grey/secondary text becomes secondary
            if (color == 0xFF555566 || color == 0xFF888899 || color == 0xFF8A8A9A || color == 0xFFAAAABC) {
                tv.setTextColor(textSecondary());
            }
            
            // clean sans-serif instead of monospace, the mono look is for the console
            android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda);
            tv.setTypeface(koda != null ? koda : android.graphics.Typeface.SANS_SERIF, tv.getTypeface() != null ? tv.getTypeface().getStyle() : android.graphics.Typeface.NORMAL);
        }
    }

    private void animatePill(View pill, View target) {
        if (pill == null || target == null) return;
        pill.post(() -> {
            int targetWidth = target.getWidth();
            if (targetWidth == 0) {
                target.post(() -> animatePill(pill, target));
                return;
            }
            if (pill.getWidth() != targetWidth) {
                android.view.ViewGroup.LayoutParams params = pill.getLayoutParams();
                params.width = targetWidth;
                pill.setLayoutParams(params);
            }
            pill.animate()
                .translationX(target.getX())
                .setDuration(250)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                .start();
        });
    }

    private void setupThemeMode() {
        TextView btnDark = findViewById(R.id.btn_theme_dark);
        TextView btnLight = findViewById(R.id.btn_theme_light);
        TextView btnAuto = findViewById(R.id.btn_theme_auto);

        View.OnClickListener listener = v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            String mode = "dark";
            if (v.getId() == R.id.btn_theme_light) mode = "light";
            else if (v.getId() == R.id.btn_theme_auto) mode = "auto";

            prefs.edit().putString("theme_mode", mode).apply();
            updateThemeModeUI();
            // delay the recreate so the pill animation gets seen
            v.postDelayed(this::recreate, 250);
        };

        btnDark.setOnClickListener(listener);
        btnLight.setOnClickListener(listener);
        btnAuto.setOnClickListener(listener);
        updateThemeModeUI();
    }

    private void updateThemeModeUI() {
        String mode = prefs.getString("theme_mode", "dark");
        TextView btnDark = findViewById(R.id.btn_theme_dark);
        TextView btnLight = findViewById(R.id.btn_theme_light);
        TextView btnAuto = findViewById(R.id.btn_theme_auto);
        View pill = findViewById(R.id.pill_theme);

        TextView active = "dark".equals(mode) ? btnDark : ("light".equals(mode) ? btnLight : btnAuto);
        
        btnDark.setTextColor(btnTextNormal());
        btnLight.setTextColor(btnTextNormal());
        btnAuto.setTextColor(btnTextNormal());
        active.setTextColor(btnTextActive());

        animatePill(pill, active);
    }

    private void setupStyleOptions() {
        TextView btnSquares = findViewById(R.id.btn_style_squares);
        TextView btnBlack = findViewById(R.id.btn_style_black);
        TextView btnOff = findViewById(R.id.btn_style_off);

        View.OnClickListener listener = v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            String style = "squares";
            if (v.getId() == R.id.btn_style_black) style = "black";
            else if (v.getId() == R.id.btn_style_off) style = "off";

            prefs.edit().putString("afk_style", style).apply();
            App.resetAfkTimer();
            updateStyleUI();
        };

        btnSquares.setOnClickListener(listener);
        btnBlack.setOnClickListener(listener);
        btnOff.setOnClickListener(listener);
        updateStyleUI();
    }

    private void updateStyleUI() {
        String style = prefs.getString("afk_style", "squares");
        TextView btnSquares = findViewById(R.id.btn_style_squares);
        TextView btnBlack = findViewById(R.id.btn_style_black);
        TextView btnOff = findViewById(R.id.btn_style_off);
        View pill = findViewById(R.id.pill_style);

        TextView active = "squares".equals(style) ? btnSquares : ("black".equals(style) ? btnBlack : btnOff);

        btnSquares.setTextColor(btnTextNormal());
        btnBlack.setTextColor(btnTextNormal());
        btnOff.setTextColor(btnTextNormal());
        active.setTextColor(btnTextActive());

        animatePill(pill, active);
    }

    private void setupTimeoutOptions() {
        TextView btn1m = findViewById(R.id.btn_timeout_1m);
        TextView btn2m = findViewById(R.id.btn_timeout_2m);
        TextView btn5m = findViewById(R.id.btn_timeout_5m);

        View.OnClickListener listener = v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            int mins = 1;
            if (v.getId() == R.id.btn_timeout_2m) mins = 2;
            else if (v.getId() == R.id.btn_timeout_5m) mins = 5;

            prefs.edit().putInt("afk_timeout", mins).apply();
            App.resetAfkTimer();
            updateTimeoutUI();
        };

        btn1m.setOnClickListener(listener);
        btn2m.setOnClickListener(listener);
        btn5m.setOnClickListener(listener);
        updateTimeoutUI();
    }

    private void updateTimeoutUI() {
        int mins = prefs.getInt("afk_timeout", 1);
        TextView btn1m = findViewById(R.id.btn_timeout_1m);
        TextView btn2m = findViewById(R.id.btn_timeout_2m);
        TextView btn5m = findViewById(R.id.btn_timeout_5m);
        View pill = findViewById(R.id.pill_timeout);

        TextView active = mins == 1 ? btn1m : (mins == 2 ? btn2m : btn5m);

        btn1m.setTextColor(btnTextNormal());
        btn2m.setTextColor(btnTextNormal());
        btn5m.setTextColor(btnTextNormal());
        active.setTextColor(btnTextActive());

        animatePill(pill, active);
    }

    private void setupLanguageOptions() {
        TextView btnSelector = findViewById(R.id.btn_lang_selector);
        if (btnSelector == null) return;

        // the XML tint is dark, the shared light theme pass does not reach this button
        if (eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this)
                && btnSelector instanceof com.google.android.material.button.MaterialButton) {
            com.google.android.material.button.MaterialButton mb =
                    (com.google.android.material.button.MaterialButton) btnSelector;
            mb.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFEDEDED));
            mb.setStrokeWidth(0);
            mb.setTextColor(0xFF111111);
        }
        
        String[] displayLangs = {getString(R.string.system_default), "English", "English (Slang)", "Deutsch", "Polski", "简体中文"};
        final String[] codes = {"system", "en", "en-IE", "de", "pl", "zh"};
        
        String currentLang = prefs.getString("language", "system");
        for (int i=0; i<codes.length; i++) {
            if (codes[i].equals(currentLang)) {
                btnSelector.setText(displayLangs[i]);
                break;
            }
        }
        
        btnSelector.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            showLanguageSheet(btnSelector, displayLangs, codes);
        });
    }

    /** language picker as a praetor sheet, one row per language with a check mark. */
    private void showLanguageSheet(final TextView selector, final String[] displayLangs, final String[] codes) {
        final float d = getResources().getDisplayMetrics().density;
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                eu.kodanetwork.mchost.ui.ActionMotion.track(new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog));
        LinearLayout content = kodaSheet(getString(R.string.select_language), null);

        for (int i = 0; i < codes.length; i++) {
            final int pos = i;
            boolean selected = codes[i].equals(prefs.getString("language", "system"));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, (int) (12 * d), 0, (int) (12 * d));
            row.setClickable(true);
            row.setFocusable(true);
            android.util.TypedValue outValue = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
            row.setBackgroundResource(outValue.resourceId);

            TextView label = new TextView(this);
            label.setText(displayLangs[i]);
            label.setTextSize(15f);
            label.setTextColor(selected ? 0xFFFF8C38 : 0xFFF0F0F0);
            if (selected) label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(label);

            TextView check = new TextView(this);
            check.setText(selected ? "\u2713" : "");
            check.setTextColor(0xFFFF8C38);
            check.setTextSize(15f);
            row.addView(check);

            row.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                prefs.edit().putString("language", codes[pos]).apply();
                eu.kodanetwork.mchost.App.applyLanguage(SettingsActivity.this, codes[pos]);
                selector.setText(displayLangs[pos]);
                sheet.dismiss();
                recreate();
            });
            content.addView(row);

            if (i < codes.length - 1) {
                View sep = new View(this);
                sep.setBackgroundColor(0xFF2A2226);
                content.addView(sep, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
        }

        sheet.setCancelable(true);
        showChromeSheet(sheet, content);
    }

    private void updateLanguageUI() {
        // the btn_lang_selector handles this
    }

    /**
     * Boolean settings share one row+switch pattern. Text buttons with "ON"/"OFF"
     * next to the real switches made the settings page look inconsistent.
     */
    private void bindSwitchRow(int rowId, int switchId, String prefKey, boolean defaultValue,
                               Runnable onChanged) {
        View row = findViewById(rowId);
        com.google.android.material.switchmaterial.SwitchMaterial sw = findViewById(switchId);
        if (row == null || sw == null) return;
        sw.setChecked(prefs.getBoolean(prefKey, defaultValue));
        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next);
            prefs.edit().putBoolean(prefKey, next).apply();
            if (onChanged != null) onChanged.run();
        });
    }

    private void setupHapticsOptions() {
        bindSwitchRow(R.id.row_haptics, R.id.switch_haptics,
                "haptics_enabled", true, () -> {
                    if (prefs.getBoolean("haptics_enabled", true)) {
                        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                    }
                });
    }

    private void setupAnimationOptions() {
        bindSwitchRow(R.id.row_animations, R.id.switch_animations,
                "animations_enabled", true, null);
    }

    private void setupNetworkAlarmOptions() {
        bindSwitchRow(R.id.row_network_alarm, R.id.switch_network_alarm,
                "network_alarm_enabled", false,
                () -> eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 80));
    }

    /**
     * P.R.A.E.T.O.R. confirmation: the player ran /link in the lobby and
     * waits for approval. the app shows the MC name and asks allow/deny.
     */
    private void checkPendingLinkRequest(String appUuid) {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            String mcName = null;
            try {
                String deviceToken = prefs.getString("device_token", "");
                if (deviceToken.isEmpty()) return;
                java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_get_pending_link");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setDoOutput(true);
                String body = "{\"p_app_uuid\":\"" + appUuid + "\",\"p_device_token\":\"" + deviceToken + "\"}";
                c.getOutputStream().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (c.getResponseCode() == 200) {
                    java.util.Scanner sc = new java.util.Scanner(c.getInputStream()).useDelimiter("\\A");
                    String resp = sc.hasNext() ? sc.next() : "";
                    resp = resp.replace("\"", "").trim();
                    if (!resp.isEmpty()) mcName = resp;
                }
                c.disconnect();
            } catch (Exception ignored) {}
            if (mcName != null) {
                final String mc = mcName;
                runOnUiThread(() -> showLinkApprovalDialog(appUuid, mc));
            }
        }).start();
    }

    private void showLinkApprovalDialog(String appUuid, String mcName) {
        if (!OnlineFeatures.available(this)) return;
        eu.kodanetwork.mchost.util.PraetorSheet.Shell sheetShell =
                eu.kodanetwork.mchost.util.PraetorSheet.create(this, R.layout.activity_praetor_warning);
        android.app.Dialog dialog = sheetShell.sheet;
        dialog.setCancelable(false);

        TextView tvTitle = dialog.findViewById(R.id.tv_praetor_title);
        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A</font><font color=\"#555555\">.</font><font color=\"#AAAAAA\">E</font><font color=\"#555555\">.</font><font color=\"#FFFFFF\">T</font><font color=\"#555555\">.</font><font color=\"#FFFFFF\">O</font><font color=\"#555555\">.</font><font color=\"#FFFFFF\">R.</font>";
        tvTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));

        TextView tvIcon = dialog.findViewById(R.id.tv_warning_icon);
        tvIcon.setText("\uD83C\uDFAE");
        TextView tvReason = dialog.findViewById(R.id.tv_praetor_reason);
        tvReason.setText(getString(R.string.link_approval_msg, mcName));

        dialog.findViewById(R.id.et_math_answer).setVisibility(View.GONE);
        dialog.findViewById(R.id.tv_praetor_countdown).setVisibility(View.GONE);
        dialog.findViewById(R.id.btn_praetor_action).setVisibility(View.GONE);
        dialog.findViewById(R.id.layout_ram_buttons).setVisibility(View.VISIBLE);

        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);

        android.widget.Button btnAllow = dialog.findViewById(R.id.btn_praetor_fix_ram);
        btnAllow.setText(getString(R.string.link_approval_allow));
        android.widget.Button btnDeny = dialog.findViewById(R.id.btn_praetor_proceed);
        btnDeny.setText(getString(R.string.link_approval_deny));

        btnAllow.setOnClickListener(v -> {
            dialog.dismiss();
            resolvePendingLink(appUuid, true);
        });
        btnDeny.setOnClickListener(v -> {
            dialog.dismiss();
            resolvePendingLink(appUuid, false);
        });
        OnlineFeatures.dismissOffline(dialog);
        eu.kodanetwork.mchost.util.PraetorSheet.show(this, sheetShell);
    }

    private void resolvePendingLink(String appUuid, boolean accept) {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            try {
                String deviceToken = prefs.getString("device_token", "");
                java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_resolve_pending_link");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setDoOutput(true);
                String body = "{\"p_app_uuid\":\"" + appUuid + "\",\"p_device_token\":\"" + deviceToken + "\",\"p_accept\":" + accept + "}";
                c.getOutputStream().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                c.getResponseCode();
                c.disconnect();
            } catch (Exception ignored) {}
            runOnUiThread(() -> {
                android.widget.Toast.makeText(SettingsActivity.this,
                        accept ? R.string.link_approval_done : R.string.link_approval_denied,
                        android.widget.Toast.LENGTH_SHORT).show();
                prefs.edit().remove("link_code").apply();
                setupAccountLink();
            });
        }).start();
    }

    /** grey when off, purple when on, no matter which theme skin is active. */
    private void styleDevSwitches() {
        int[] ids = {R.id.switch_bio_main, R.id.switch_dev_liquid_glass, R.id.switch_dev_playful, R.id.switch_dev_material3,
                R.id.switch_dev_sleek, R.id.switch_dev_website, R.id.switch_dev_old_icon, R.id.switch_dev_v2_cards,
                R.id.switch_dev_cluster_master, R.id.switch_dev_cluster_slave,
                R.id.switch_dev_terminal, R.id.switch_dev_notion, R.id.switch_dev_apple, R.id.switch_dev_mono};
        android.content.res.ColorStateList thumb = new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{0xFFB388FF, 0xFF6B6B75});
        android.content.res.ColorStateList track = new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{0xFF8E6BD9, 0xFF3A3A44});
        for (int id : ids) {
            android.view.View v = findViewById(id);
            if (v instanceof androidx.appcompat.widget.SwitchCompat) {
                androidx.appcompat.widget.SwitchCompat sw = (androidx.appcompat.widget.SwitchCompat) v;
                sw.setThumbTintList(thumb);
                sw.setTrackTintList(track);
            }
        }
    }

    private void updateDialStyleButton(android.widget.Button button, android.content.SharedPreferences prefs) {
        String style = prefs.getString("dev_type_dial_style", "side");
        button.setText("Server type dial: " + ("side".equals(style) ? "Side view" : "Top view"));
    }


}
