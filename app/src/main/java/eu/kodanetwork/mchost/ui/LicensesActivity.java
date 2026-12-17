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

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import java.io.BufferedReader;
import java.io.InputStreamReader;

import eu.kodanetwork.mchost.R;

public class LicensesActivity extends AppCompatActivity {
    static final String EXTRA_DOCUMENT = "legalDocument";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(this)
                ? R.layout.activity_licenses_m3 : R.layout.activity_licenses);

        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        if ("cyber".equals(prefs.getString("app_theme", "modern"))) {
            findViewById(android.R.id.content).getRootView().setBackgroundResource(R.drawable.bg_cyber_grid);
        }

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        LinearLayout topContainer = findViewById(R.id.ll_legal_top_container);
        // german devices get the german legal texts, both languages ship in the app
        boolean de = getResources().getConfiguration().getLocales().get(0).getLanguage().equals("de");
        addLicense(topContainer, "App License (GPL v3)", "gpl_v3.txt");
        addLicense(topContainer, de ? "Impressum" : "Imprint (Impressum)",
                de ? "impressum_de.txt" : "impressum.txt");
        addLicense(topContainer, de ? "Nutzungsbedingungen" : "Terms of Service",
                de ? "tos_de.txt" : "tos.txt");
        addLicense(topContainer, de ? "Datenschutzerklärung" : "Privacy Policy",
                de ? "privacy_de.txt" : "privacy.txt");
        addLicense(topContainer, "AI Crash Analysis (OpenRouter)", "gemma_ai.txt");
        addProviderCard(topContainer);


        LinearLayout container = findViewById(R.id.ll_licenses_container);
        addLicense(container, "Bundled components and notices", "bundled_components.txt");
        addLicense(container, "Android runtime dependencies", "runtime_dependencies.txt");
        addLicense(container, "Runtime notices and Google Play Core terms", "runtime_notices.txt");
        addLicense(container, "GNU Affero General Public License v3", "agpl_v3.txt");
        addLicense(container, "Apache License 2.0", "apache_2.txt");
        addLicense(container, "Creative Commons CC0 1.0", "cc0.txt");
        addLicense(container, "Creative Commons Attribution 4.0", "cc_by_4.txt");
        addLicense(container, "Creative Commons Attribution-ShareAlike 4.0", "cc_by_sa_4.txt");
        addLicense(container, "CC-CEDICT dictionary", "cedict.txt");
        addLicense(container, "Chat background photo", "chat_background.txt");
        addLicense(container, "VS Code Codicons", "codicons.txt");
        addLicense(container, "Fabric API", "fabric_api.txt");
        addLicense(container, "GNU General Public License v2", "gpl_2.txt");
        addLicense(container, "GNU Lesser General Public License v2.1", "lgpl_2_1.txt");
        addLicense(container, "GNU Lesser General Public License v3", "lgpl_3.txt");
        addLicense(container, "Mozilla Public License 2.0", "mpl_2.txt");
        addLicense(container, "jBCrypt (ISC)", "jbcrypt.txt");
        addLicense(container, "Monaco Editor (MIT)", "monaco.txt");
        addLicense(container, "Bundled Fonts (SIL OFL 1.1)", "fonts_ofl.txt");
        addLicense(container, "Pumpkin (MIT)", "pumpkin.txt");
        addLicense(container, "Kotlin Coroutines (Apache-2.0)", "coroutines.txt");
        addLicense(container, "Okio (Apache-2.0)", "okio.txt");
        addLicense(container, "Lucide Icons (ISC)", "lucide.txt");
        addLicense(container, "Simple Icons (CC0)", "simple_icons.txt");
        addLicense(container, "OpenJDK", "openjdk.txt");
        addLicense(container, "OpenJDK 25 module notices", "openjdk_notices.txt");
        addLicense(container, "MariaDB", "mariadb.txt");
        addLicense(container, "Redis", "redis.txt");
        addLicense(container, "OpenSSL", "openssl.txt");
        addLicense(container, "zlib", "zlib.txt");
        addLicense(container, "ncurses", "ncurses.txt");
        addLicense(container, "PCRE2", "pcre2.txt");
        addLicense(container, "Fast Reverse Proxy (FRP)", "frp.txt");
        addLicense(container, "Press Start 2P Font", "press_start_2p.txt");
        addLicense(container, "Golos Text Font (SIL OFL 1.1)", "golos_text.txt");
        addLicense(container, "Noto Sans Font (SIL OFL 1.1)", "noto_sans.txt");
        addLicense(container, "Changa One Font (SIL OFL 1.1)", "changa_one.txt");
        addLicense(container, "Space Grotesk Font (SIL OFL 1.1)", "space_grotesk.txt");
        addLicense(container, "JetBrains Mono Font (SIL OFL 1.1)", "jetbrains_mono.txt");
        addLicense(container, "Lottie by Airbnb", "lottie.txt");
        addLicense(container, "TAB Plugin", "tab.txt");
        addLicense(container, "LuckPerms", "luckperms.txt");
        addLicense(container, "PlaceholderAPI", "placeholderapi.txt");
        addLicense(container, "ProtocolLib", "protocollib.txt");
        addLicense(container, "Simple Voice Chat", "voicechat.txt");
        addLicense(container, "Geyser", "geyser.txt");
        addLicense(container, "libdatachannel (NetherNet)", "libdatachannel.txt");
        addLicense(container, "Floodgate", "floodgate.txt");
        addLicense(container, "Pojav JRE (PojavLauncher)", "pojav.txt");
        addLicense(container, "Paper, Folia & Velocity (PaperMC)", "papermc.txt");
        addLicense(container, "Purpur", "purpur.txt");
        addLicense(container, "Fabric Loader", "fabric_loader.txt");
        addLicense(container, "Minecraft Forge & NeoForge", "forge.txt");
        addLicense(container, "Minecraft Server (Mojang EULA)", "mojang_eula.txt");
        addLicense(container, "Termux Bootstrap & Packages", "termux.txt");
        addLicense(container, "Termux library inventory and notices", "termux_notices.txt");
        addLicense(container, "Termux libcrypt (BSD-2-Clause)", "libcrypt.txt");
        addLicense(container, "proot", "proot.txt");
        addLicense(container, "LLVM libc++_shared", "llvm_libcxx.txt");
        addLicense(container, "Glide", "glide.txt");
        addLicense(container, "AndroidX & Material Components (Apache 2.0)", "androidx.txt");
        addLicense(container, "Kotlin Standard Library", "kotlin.txt");
        addLicense(container, "Retrofit", "retrofit.txt");
        addLicense(container, "OkHttp", "okhttp.txt");
        addLicense(container, "Gson", "gson.txt");
        addLicense(container, "org.json", "orgjson.txt");
        addLicense(container, "XZ for Java", "xz_java.txt");
        addLicense(container, "Apache Commons Compress", "commons_compress.txt");
        addLicense(container, "libarchive 3.8.11 (RAR and RAR5)", "libarchive.txt");
        addLicense(container, "Google Play Services (Auth, App Update)", "play_services.txt");
        addLicense(container, "RootBeer", "rootbeer.txt");
        addLicense(container, "BlurView", "blurview.txt");
        eu.kodanetwork.mchost.util.ThemeHelper.applyIfLight(this);
    }

    
    private void addPdfLicense(LinearLayout container, String title, String filename) {
        androidx.cardview.widget.CardView card = new androidx.cardview.widget.CardView(this);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, 0, 32);
        card.setLayoutParams(cardParams);
        card.setCardBackgroundColor(getColor(R.color.card_surface));
        card.setRadius(24f);
        card.setCardElevation(0f);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(32, 32, 32, 32);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("📄 " + title);
        tvTitle.setTextColor(0xFF4CA1AF); // pdfs get their own color
        tvTitle.setTextSize(16);
        tvTitle.setClickable(true);
        tvTitle.setFocusable(true);
        android.util.TypedValue outValue = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
        tvTitle.setBackgroundResource(outValue.resourceId);
        
        tvTitle.setOnClickListener(v -> {
            try {
                // copy the asset to cache, the viewer wants a real file
                java.io.File cacheDir = new java.io.File(getCacheDir(), "licenses");
                cacheDir.mkdirs();
                java.io.File pdfFile = new java.io.File(cacheDir, filename);
                
                if (!pdfFile.exists()) {
                    java.io.InputStream in = getAssets().open("licenses/" + filename);
                    java.io.FileOutputStream out = new java.io.FileOutputStream(pdfFile);
                    byte[] buffer = new byte[1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    in.close();
                    out.flush();
                    out.close();
                }
                
                android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(this, "eu.kodanetwork.mchost.fileprovider", pdfFile);
                android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW);
                intent.setDataAndType(uri, "application/pdf");
                intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(intent);
            } catch (Exception e) {
                android.widget.Toast.makeText(this, "Failed to open PDF", android.widget.Toast.LENGTH_SHORT).show();
            }
        });

        row.addView(tvTitle);
        card.addView(row);
        container.addView(card);
    }

    /** both provider logos plus the trademark attribution, visible without expanding a licence. */
    private void addProviderCard(LinearLayout container) {
        androidx.cardview.widget.CardView card = new androidx.cardview.widget.CardView(this);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, 0, 32);
        card.setLayoutParams(cardParams);
        card.setCardBackgroundColor(getColor(R.color.card_surface));
        card.setRadius(24f);
        card.setCardElevation(0f);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(32, 32, 32, 32);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(getString(R.string.legal_providers_title));
        tvTitle.setTextColor(getColor(R.color.card_label));
        tvTitle.setTextSize(16);
        row.addView(tvTitle);

        LinearLayout icons = new LinearLayout(this);
        icons.setOrientation(LinearLayout.HORIZONTAL);
        icons.setGravity(android.view.Gravity.CENTER_VERTICAL);
        icons.setPadding(0, 24, 0, 0);
        addProviderIcon(icons, R.drawable.ic_provider_modrinth, "Modrinth");
        addProviderIcon(icons, R.drawable.ic_provider_curseforge, "CurseForge");
        row.addView(icons);

        TextView tvBody = new TextView(this);
        tvBody.setText(getString(R.string.legal_providers_body));
        tvBody.setTextColor(0xFFAAAAAA);
        tvBody.setTextSize(11);
        tvBody.setPadding(0, 16, 0, 0);
        row.addView(tvBody);

        card.addView(row);
        container.addView(card);
    }

    private void addProviderIcon(LinearLayout parent, int iconRes, String label) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(android.view.Gravity.CENTER_VERTICAL);
        item.setPadding(0, 0, Math.round(24 * d), 0);

        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(iconRes);
        item.addView(icon, new LinearLayout.LayoutParams(
                Math.round(28 * d), Math.round(28 * d)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFF2EFE9);
        tv.setTextSize(13);
        tv.setPadding(Math.round(8 * d), 0, 0, 0);
        item.addView(tv);
        parent.addView(item);
    }

    private void addLicense(LinearLayout container, String title, String filename) {
        androidx.cardview.widget.CardView card = new androidx.cardview.widget.CardView(this);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, 0, 32);
        card.setLayoutParams(cardParams);
        card.setCardBackgroundColor(getColor(R.color.card_surface));
        card.setRadius(24f);
        card.setCardElevation(0f);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(32, 32, 32, 32);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title + " ▼");
        tvTitle.setTextColor(getColor(R.color.card_label));
        tvTitle.setTextSize(16);
        tvTitle.setClickable(true);
        tvTitle.setFocusable(true);
        android.util.TypedValue outValue = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
        tvTitle.setBackgroundResource(outValue.resourceId);
        row.addView(tvTitle);

        TextView tvContent = new TextView(this);
        tvContent.setTextColor(0xFFAAAAAA);
        tvContent.setTextSize(11);
        tvContent.setPadding(0, 24, 0, 0);
        tvContent.setVisibility(android.view.View.GONE);
        row.addView(tvContent);

        tvTitle.setOnClickListener(v -> {
            if (tvContent.getVisibility() == android.view.View.GONE) {
                if (tvContent.getTag() == null) {
                    tvContent.setTag(filename);
                    new Thread(() -> {
                        String body = readAssetFile("licenses/" + filename);
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) tvContent.setText(body);
                        });
                    }, "KodaLicenseReader").start();
                }
                tvContent.setVisibility(android.view.View.VISIBLE);
                tvTitle.setText(title + " ▲");
            } else {
                tvContent.setVisibility(android.view.View.GONE);
                tvTitle.setText(title + " ▼");
            }
        });

        card.addView(row);
        container.addView(card);
        // Only expand a known bundled document. Intent data never becomes a path.
        if (container.getId() == R.id.ll_legal_top_container
                && filename.replace("_de.", ".").equals(getIntent().getStringExtra(EXTRA_DOCUMENT))) {
            tvTitle.performClick();
            tvTitle.post(() -> tvTitle.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, tvTitle.getWidth(), tvTitle.getHeight()), true));
        }
    }

    private String readAssetFile(String path) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(getAssets().open(path)))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
        } catch (Exception e) {
            return "Failed to load license.";
        }
        return sb.toString();
    }
}
