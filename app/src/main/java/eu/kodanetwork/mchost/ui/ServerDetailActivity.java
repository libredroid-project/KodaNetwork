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

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.tabs.TabLayout;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.integration.TermuxBridge;
import eu.kodanetwork.mchost.integration.TermuxScriptInstaller;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.network.JarDownloader;
import eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient;
import eu.kodanetwork.mchost.orchestration.StartOrchestrator;
import eu.kodanetwork.mchost.service.KodaServerService;
import eu.kodanetwork.mchost.util.JavaFinder;

public class ServerDetailActivity extends AppCompatActivity implements OnlineFeatures.Listener {

    @Override
    public void finish() {
        if (OriginTransition.beginExit(this)) return;
        super.finish();
    }

    private ServerInstance server;
    private ServerRepo repo;
    private KodaServerService svc;
    private boolean bound = false;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Runnable ticker;
    private static final int REQ_IMPORT_FILE = 9912;
    private static final int REQ_IMPORT_FOLDER = 9913;
    private static final int REQ_EXPORT_FILE = 9914;

    // tabs
    private TabLayout tabs;
    private View pDash, pConsole, pFiles, pSettings, pPlugins;
    private android.app.Dialog propsDriftDialog;

    // console fullscreen: only the console stays on screen, all the rest comes back on exit
    private boolean consoleFullscreen = false;
    private final java.util.IdentityHashMap<View, Integer> consoleFullscreenHidden = new java.util.IdentityHashMap<>();
    private int consoleFullscreenPanelPad = 0;
    private int consoleFullscreenInputPad = -1;
    private int[] consoleCopyPaddings = null;
    private int[] consoleClearPaddings = null;

    // dashboard
    private TextView tvBadge, tvUptime, tvPlayers, tvJoinAddr, tvRamInfo, tvVerInfo, tvJavaInfo, tvBedrockPortDash;
    private TextView btnStart, btnStop, btnRestart;
    private android.widget.ProgressBar startSpin, stopSpin, restartSpin;
    private android.view.View btnKill;
    private View dlProgress;
    private View dot;
    private TextView tvDlMsg;

    // console
    private TextView tvLog;
    /** while true the console follows the newest line, scrolling up turns that off. */
    private boolean consoleAutoScroll = true;
    /** if the crisis support screen was already shown here (memory only, not persisted). */
    private boolean crisisShown = false;
    /** true while we scroll the console ourselves, so it is not counted as "the user scrolled". */
    private boolean consoleScrollByApp = false;
    private ScrollView scrollLog;
    private EditText etCmd;
    private LinearLayout layoutChips;
    private eu.kodanetwork.mchost.util.ConsoleCompleter consoleCompleter;
    private ListPopupWindow consoleCompletionPopup;
    private ConsoleSuggestionAdapter consoleCompletionAdapter;
    private android.view.View consoleCompletionAnchor;
    private Runnable consoleCompletionPending;
    private boolean consoleCompletionApplying = false;
    private int consoleCompletionFrom = 0;
    private int consoleCompletionTo = 0;

    // files
    private LinearLayout layoutFileList;
    private TextView tvFilesRoot;
    private File currentDir;

    // settings
    private TextView tvSettingsInfo;
    private TextView tvTermuxStatus, tvDomainStatus;
    private android.view.View btnDlJar, btnDelServer;
    private MaterialButton btnTermuxSetup, btnLinkDomain;
    private MaterialButton btnCreateInvite;
    private android.widget.LinearLayout layoutInvites;

    // addon browser (plugins and mods)
    private java.util.Set<String> addonSources = new java.util.LinkedHashSet<>();
    private Runnable addonSearchAction;
    private android.widget.ImageView ivAddonSource;
    private android.widget.ImageView ivAddonSource2;
    private long addonSourceChangedAt = 0L;
    private int addonMode = 0;
    private String installedFilter = "";
    private int addonSearchGeneration = 0;
    private java.util.List<TiltEffectHelper> tiltHelpers = new java.util.ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private android.view.View layoutFullLoading;
    private eu.kodanetwork.mchost.util.KodaBootSteps bootSteps;
    private TextView tvFullLoadingMsg;

    private final androidx.activity.result.ActivityResultLauncher<Intent> iconPickerLauncher =
        registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                android.net.Uri uri = result.getData().getData();
                try {
                    java.io.InputStream is = getContentResolver().openInputStream(uri);
                    android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(is);
                    is.close();
                    if (bitmap != null) {
                        android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(bitmap, 64, 64, true);
                        File iconFile = new File(server.getServerDir(), "server-icon.png");
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(iconFile)) {
                            scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                        }
                        android.widget.ImageView iv = findViewById(R.id.iv_server_icon);
                        if (iv != null) iv.setImageBitmap(scaled);
                        Toast.makeText(this, getString(R.string.sd_toast_icon_updated), Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(this, getString(R.string.sd_toast_error_loading_image) + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });

    private KodaServerService.StateCallback stateCb;
    private KodaServerService.LogCallback logCb;

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            svc = ((KodaServerService.LocalBinder) b).get();
            for (eu.kodanetwork.mchost.extension.ExtensionWebHost extensionHost : extensionTabHosts) {
                try { extensionHost.setService(svc); } catch (Throwable ignored) {}
            }
            bound = true;
            stateCb = (id, s) -> {
                if (id.equals(server.getId())) runOnUiThread(() -> {
                    if (layoutFullLoading != null) {
                        if (s == ServerInstance.State.ONLINE && layoutFullLoading.getVisibility() == View.VISIBLE) {
                            // server is up: blocks fly into the name while the overlay fades
                            playSuccessFlyAndDismiss();
                        } else if (s == ServerInstance.State.CRASHED || s == ServerInstance.State.OFFLINE) {
                            layoutFullLoading.setVisibility(View.GONE);
                        } else if (s == ServerInstance.State.STARTING && layoutFullLoading.getVisibility() == View.VISIBLE) {
                            if (tvFullLoadingMsg != null) tvFullLoadingMsg.setText(getString(R.string.sd_starting_server));
                        }
                    }
                    updateDash();
                });
            };
            logCb = (id, line) -> {
                if (id.equals(server.getId())) runOnUiThread(() -> {
                    appendLog(line);
                    if (line.contains("SETUP_COMPLETE_SUCCESS") || line.contains("DESIGN_APPLIED")) {
                        playSuccessFlyAndDismiss();
                        if (server.state == ServerInstance.State.SETTING_UP) {
                            server.state = ServerInstance.State.ONLINE;
                            updateDash();
                        }
                    } else if (line.contains("KodaNetwork Error")) {
                        if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
                    }
                });
            };
            svc.addStateCb(stateCb);
            svc.addLogCb(logCb);
            boolean pastSetupFinished = false;
            for (String l : svc.getLog(server.getId())) {
                appendLog(l);
                if (l.contains("SETUP_COMPLETE_SUCCESS") || l.contains("DESIGN_APPLIED") || l.contains("KodaNetwork Error")) {
                    pastSetupFinished = true;
                }
            }
            if (pastSetupFinished) {
                if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
                if (server.state == ServerInstance.State.SETTING_UP) server.state = ServerInstance.State.ONLINE;
            }
            updateDash();
        }
        @Override
        public void onServiceDisconnected(ComponentName n) {
            bound = false;
            if (svc != null && stateCb != null) svc.removeStateCb(stateCb);
            if (svc != null && logCb != null) svc.removeLogCb(logCb);
            svc = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.NotionSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.AppleSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.SleekThemeHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        
        // blocks screenshots and screen recording
        // screen protection removed

        if (eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("dev_terminal_enabled", false)) {
            setContentView(eu.kodanetwork.mchost.util.SleekThemeHelper.isSleekEnabled(this)
                    ? R.layout.activity_server_detail_sleek : R.layout.activity_server_detail_terminal);
            setupSleekDetail();
        } else if (eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(this)) {
            setContentView(R.layout.activity_server_detail_m3);
        } else {
            setContentView(R.layout.activity_server_detail);
            android.view.ViewStub stub = findViewById(R.id.dashboard_stub);
            if (stub != null) stub.inflate();
        }
        eu.kodanetwork.mchost.util.NotionSkinHelper.apply(this);
        eu.kodanetwork.mchost.util.AppleSkinHelper.apply(this);
        eu.kodanetwork.mchost.util.ThemeHelper.apply(this);
        // the theme turns every label into monospace; the settings style danger zone
        // keeps the normal Koda font, like the app settings screen
        android.view.View controlsCard = findViewById(R.id.card_settings_controls);
        if (controlsCard instanceof android.view.ViewGroup) {
            android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda);
            applyKodaFont((android.view.ViewGroup) controlsCard, koda);
        }

        // set the light mode background early, before anything renders
        if (eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this)) {
            findViewById(android.R.id.content).setBackgroundColor(0xFFF5F5F5);
        }
        
        setupWindowDecor(getWindow());
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                
                android.view.View topBar = findViewById(R.id.app_top_bar);
                if (topBar != null) {
                    topBar.setPadding(topBar.getPaddingLeft(), top, topBar.getPaddingRight(), topBar.getPaddingBottom());
                    topBar.getLayoutParams().height = (int)(56 * getResources().getDisplayMetrics().density) + top;
                    topBar.requestLayout();
                }

                int[] panels = {R.id.panel_dash, R.id.panel_console, R.id.panel_plugins, R.id.panel_settings, R.id.panel_files};
                for (int id : panels) {
                    android.view.View panel = findViewById(id);
                    if (panel != null) {
                        panel.setPadding(panel.getPaddingLeft(), panel.getPaddingTop(), panel.getPaddingRight(), bottom);
                    }
                }
                
                return insets.replaceSystemWindowInsets(insets.getSystemWindowInsetLeft(), 0, insets.getSystemWindowInsetRight(), 0);
            });
        }
        
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        lastTheme = prefs.getString("app_theme", "modern");
        lastThemeMode = prefs.getString("theme_mode", "dark");
        lastMonoEnabled = eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this);

        String id = getIntent().getStringExtra("id");
        repo = ServerRepo.get(this);
        server = repo.byId(id);
        if (server == null) { finish(); return; }
        currentDir = new File(server.getServerDir());

        bindViews();
        if (server.isDatabase()) {
            setupDatabaseOverrides();
        }
        if (server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.PUMPKIN) {
            setupPumpkinOverrides();
        }

        // network budget rules: the entry button in the settings panel is built here,
        // as its own element right BELOW the CHANGE SERVER NAME card
        View cardNet = findViewById(R.id.btn_change_name) != null
                ? (View) findViewById(R.id.btn_change_name).getParent() : findViewById(R.id.card_settings_network);
        if (cardNet != null && cardNet.getParent() instanceof android.view.ViewGroup && server != null) {
            android.view.ViewGroup parent = (android.view.ViewGroup) cardNet.getParent();
            // inflate the change-name twin from XML so text, font and size match 1:1
            android.view.View btnNet = getLayoutInflater().inflate(R.layout.view_net_rules_btn, parent, false);
            com.google.android.material.button.MaterialButton btnNetM = btnNet.findViewById(R.id.btn_net_rules_entry);
            btnNetM.setText(getResources().getConfiguration().getLocales().get(0).getLanguage().equals("de")
                    ? "Netzwerk-Regeln" : "Network Rules");
            btnNetM.setOnClickListener(v -> showNetworkRulesSheet());
            int idx = parent.indexOfChild(cardNet) + 1;
            parent.addView(btnNet, idx);
        }

        TextView tvTitle = findViewById(R.id.tv_title);
        tvTitle.setText(server.getName());
        if (isServerBannedCached()) {
            // banned: the name stays readable but is no button anymore
            tvTitle.setClickable(false);
            tvTitle.setFocusable(false);
        } else {
            tvTitle.setClickable(true);
            tvTitle.setFocusable(true);
            android.util.TypedValue outValue = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
            tvTitle.setBackgroundResource(outValue.resourceId);
            tvTitle.setOnClickListener(v -> showNameEditDialog());
        }
        
        android.widget.ImageButton btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> finish());

        android.view.View btnServerAi = findViewById(R.id.btn_server_ai);
        if (btnServerAi != null) {
            btnServerAi.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                AiHelpSheet.show(this, server, null, null);
            });
        }
        
        android.view.View btnChangeName = findViewById(R.id.btn_change_name);
        if (btnChangeName != null && !isServerBannedCached()) {
            btnChangeName.setOnClickListener(v -> showNameEditDialog());
        }

        setupTabs();
        setupDashButtons();
        setupConsole();
        setupPlugins();
        setupSettings();

        // a server whose folder holds no server file downloads its software on its own:
        // the owner picked software and version in the wizard, hunting for a download
        // button afterwards is not their job. the koda design setups handle this themselves.
        if (savedInstanceState == null && !server.isDatabase() && !server.isAutoSetup()
                && server.getType() != eu.kodanetwork.mchost.model.ServerInstance.Type.PUMPKIN
                && server.state != ServerInstance.State.ONLINE
                && server.state != ServerInstance.State.STARTING
                && !hasLocalServerJar()) {
            h.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || server == null) return;
                if (!hasLocalServerJar()) downloadJar();
            }, 900);
        }
        
        Intent si = new Intent(this, KodaServerService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(si);
        else startService(si);
        bindService(si, conn, Context.BIND_AUTO_CREATE);
        startTicker();
        
        checkServerBanStatus();

        if (getIntent().getBooleanExtra("auto_setup", false) && OnlineFeatures.available(this)) {
            getIntent().removeExtra("auto_setup");
            if (layoutFullLoading != null) {
                showFullLoading();
                layoutFullLoading.setAlpha(1f);
                if (bootSteps != null) bootSteps.reset();
                com.airbnb.lottie.LottieAnimationView boot = findViewById(R.id.lottie_full_loading);
                if (boot != null) {
                    boot.setVisibility(View.VISIBLE);
                    boot.setProgress(0f);
                    boot.playAnimation();
                }
                if (tvFullLoadingMsg != null) tvFullLoadingMsg.setText(getString(R.string.sd_auto_setup_running));
            }
            server.state = ServerInstance.State.SETTING_UP;
            repo.update(server);
            new Handler(Looper.getMainLooper()).postDelayed(this::downloadJar, 500);
        }

        String autoStartId = getIntent().getStringExtra("auto_start_server");
        if (autoStartId != null && !autoStartId.isEmpty() && svc != null) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (svc != null) svc.startServer(server);
            }, 1000);
        } else if (autoStartId != null && !autoStartId.isEmpty()) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                Intent startSvc = new Intent(this, KodaServerService.class);
                startSvc.setAction(KodaServerService.ACTION_START);
                startSvc.putExtra("id", autoStartId);
                startService(startSvc);
            }, 500);
        }

        // mono paints last, after the panels and the dynamic rows are in place
        eu.kodanetwork.mchost.util.MonoSkinHelper.apply(this);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        eu.kodanetwork.mchost.App.resetAfkTimer();
    }

    private void bindViews() {
        tabs      = findViewById(R.id.tabs);
        pDash     = findViewById(R.id.panel_dash);
        pConsole  = findViewById(R.id.panel_console);
        pFiles    = findViewById(R.id.panel_files);
        pSettings = findViewById(R.id.panel_settings);
        pPlugins  = findViewById(R.id.panel_plugins);

        tvBadge   = findViewById(R.id.tv_badge);
        tvUptime  = findViewById(R.id.tv_uptime);
        tvPlayers = findViewById(R.id.tv_players);
        tvJoinAddr = findViewById(R.id.tv_join_addr);
        tvRamInfo  = findViewById(R.id.tv_ram_info);
        tvVerInfo = findViewById(R.id.tv_ver_info);
        tvJavaInfo = findViewById(R.id.tv_java_info);
        tvBedrockPortDash = findViewById(R.id.tv_bedrock_port_dash);

        // bedrock players need the full address, a bare port number confused people

        // the sleek layout uses different IDs, so alias them onto the same fields and all
        // the existing dashboard/console logic (updateDash, appendLog, sendCmd…) keeps working
        if (tvJoinAddr == null) tvJoinAddr = findViewById(R.id.tv_join_address);

        if (tvJoinAddr != null) tvJoinAddr.setOnClickListener(v -> copyToClipboard("Join Address", OnlineFeatures.address(this, server)));
        if (tvBedrockPortDash != null) tvBedrockPortDash.setOnClickListener(v -> {
            if (server.isBedrockSupport() && server.getBedrockPort() > 0) {
                copyToClipboard("Bedrock Port", String.valueOf(server.getBedrockPort()));
            }
        });
        android.widget.TextView tvBedrockAddr = findViewById(R.id.tv_bedrock_address);
        if (tvBedrockAddr != null) tvBedrockAddr.setOnClickListener(v -> {
            if (server.isBedrockSupport() && server.getBedrockPort() > 0) {
                copyToClipboard("Bedrock Address", bedrockDomain());
            }
        });
        btnStart   = findViewById(R.id.btn_start);
        btnStop    = findViewById(R.id.btn_stop);
        btnRestart = findViewById(R.id.btn_restart);
        startSpin  = findViewById(R.id.pb_start_spin);
        stopSpin   = findViewById(R.id.pb_stop_spin);
        restartSpin = findViewById(R.id.pb_restart_spin);
        if (btnStart != null) btnStart.setTag(R.id.tag_themed, "BLOCKED");
        if (btnStop != null) btnStop.setTag(R.id.tag_themed, "BLOCKED");
        if (btnRestart != null) btnRestart.setTag(R.id.tag_themed, "BLOCKED");
        if (startSpin != null) startSpin.setTag(R.id.tag_themed, "BLOCKED");
        if (stopSpin != null) stopSpin.setTag(R.id.tag_themed, "BLOCKED");
        if (restartSpin != null) restartSpin.setTag(R.id.tag_themed, "BLOCKED");
        btnKill    = findViewById(R.id.btn_kill);
        dlProgress = findViewById(R.id.dl_progress);
        dot = findViewById(R.id.dot);
        tvDlMsg    = findViewById(R.id.tv_dl_msg);
        
        View cardPlayers = findViewById(R.id.card_players);
        View tvPlayers = findViewById(R.id.tv_players);
        if (cardPlayers != null) {
            cardPlayers.setOnClickListener(v -> showPlayerActions());
        }
        if (tvPlayers != null) {
            tvPlayers.setOnClickListener(v -> showPlayerActions());
        }

        tvLog       = findViewById(R.id.tv_log);
        scrollLog   = findViewById(R.id.scroll_log);
        etCmd       = findViewById(R.id.et_cmd);
        // sleek console aliases, the types match: TextView / ScrollView / EditText
        if (tvLog == null) tvLog = findViewById(R.id.tv_console);
        if (scrollLog == null) scrollLog = findViewById(R.id.sv_console);
        if (etCmd == null) etCmd = findViewById(R.id.et_console_input);
        layoutChips = null;
        setupConsoleScroll();

        layoutFileList = findViewById(R.id.layout_files);
        tvFilesRoot    = findViewById(R.id.tv_files_root);
        View btnImportFile = findViewById(R.id.btn_import_file);
        if (btnImportFile != null) {
            btnImportFile.setOnClickListener(v -> showFilesActionDialog());
        }
        View btnFilesTrash = findViewById(R.id.btn_files_trash);
        if (btnFilesTrash != null) {
            btnFilesTrash.setOnClickListener(v -> showTrashSheet());
        }

        layoutFullLoading = findViewById(R.id.layout_full_loading);
        android.view.View bootStepsView = findViewById(R.id.layout_boot_steps);
        if (bootStepsView instanceof android.widget.LinearLayout) {
            bootSteps = new eu.kodanetwork.mchost.util.KodaBootSteps((android.widget.LinearLayout) bootStepsView);
        }
        tvFullLoadingMsg = findViewById(R.id.tv_full_loading_msg);
        android.view.View btnCloseLoading = findViewById(R.id.btn_close_loading);
        if (btnCloseLoading != null) {
            btnCloseLoading.setOnClickListener(v -> {
                if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
            });
        }

        tvSettingsInfo = findViewById(R.id.tv_settings_info);
        tvTermuxStatus = findViewById(R.id.tv_termux_status);
        tvDomainStatus = findViewById(R.id.tv_domain_status);
        btnDlJar       = findViewById(R.id.btn_dl_jar);
        btnDelServer   = findViewById(R.id.btn_del_server);
        btnTermuxSetup = findViewById(R.id.btn_termux_setup);
        btnLinkDomain = findViewById(R.id.btn_link_domain);
        
        android.view.View btnCustomDnsWizard = findViewById(R.id.btn_custom_dns_wizard);
        if (btnCustomDnsWizard != null) {
            btnCustomDnsWizard.setOnClickListener(v -> {
                android.content.Intent intent = new android.content.Intent(this, CustomDnsWizardActivity.class);
                intent.putExtra("SERVER_ID", server.getId());
                startActivity(intent);
            });
        }
        
        android.view.View btnSettingsUpdate = findViewById(R.id.btn_settings_update);
        if (btnSettingsUpdate != null) {
            btnSettingsUpdate.setOnClickListener(v -> {
                android.content.Intent intent = new android.content.Intent(this, UpdateServerActivity.class);
                intent.putExtra("SERVER_ID", server.getId());
                startActivity(intent);
            });
        }
        
        View layoutBanned = findViewById(R.id.layout_server_banned);
        TextView tvBannedReason = findViewById(R.id.tv_banned_reason);
        View btnBannedDownload = findViewById(R.id.btn_banned_download);
        if (btnBannedDownload != null) {
            btnBannedDownload.setOnClickListener(v -> exportZip());
        }

        // tv_custom_domain_target and btn_copy_domain are gone, nothing to wire up.

        // static info
        updateJoinAddressDisplay();
        
        updateBedrockDisplay();

        tvRamInfo.setText(server.getRamMB() + " MB RAM");
        tvVerInfo.setText(typeDisplayName() + " " + server.getVersion());

        // java check: shows the runtime this server will really use, runs in the background
        updateJavaInfoDash();
    }

    private void updateJavaInfoDash() {
        if (tvJavaInfo == null) return;
        // pumpkin runs a native Rust binary, no JDK involved, so keep the pumpkin label
        if (server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.PUMPKIN) {
            tvJavaInfo.setText("🎃 Rust native — kein Java-Runtime nötig");
            tvJavaInfo.setTextColor(0xFFF0762B);
            return;
        }
        tvJavaInfo.setText("checking java…");
        tvJavaInfo.setTextColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFF555566 : android.graphics.Color.parseColor("#888888"));
        new Thread(() -> {
            int jv = server.getJavaRuntime() != 0
                    ? server.getJavaRuntime()
                    : eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server);
            String text;
            int color;
            if (jv == 25) {
                String javaPath = eu.kodanetwork.mchost.util.JavaFinder.find(this, 25);
                if (javaPath != null) {
                    text = "✓ " + eu.kodanetwork.mchost.util.JavaFinder.version(this);
                    color = android.graphics.Color.parseColor("#00E676");
                } else {
                    text = getString(R.string.sd_java_auto_install);
                    color = android.graphics.Color.parseColor("#FFCC00");
                }
            } else if (eu.kodanetwork.mchost.util.RuntimeManager.isRuntimeInstalled(this, jv)) {
                text = "✓ OpenJDK " + jv;
                color = android.graphics.Color.parseColor("#00E676");
            } else {
                text = getString(R.string.sd_runtime_download, jv);
                color = android.graphics.Color.parseColor("#FFCC00");
            }
            final String fText = text;
            final int fColor = color;
            runOnUiThread(() -> {
                tvJavaInfo.setText(fText);
                tvJavaInfo.setTextColor(fColor);
            });
        }).start();
    }

    /**
     * pumpkin servers are native Rust binaries, so hide everything from the Java world
     * that does nothing for them (jar download, JDK picker, -Xmx RAM, the server.properties
     * gameplay card). config lives in pumpkin.toml, reachable through the Files tab.
     */
    private void setupPumpkinOverrides() {
        View layoutJavaRuntime = findViewById(R.id.layout_java_runtime);
        if (layoutJavaRuntime != null) layoutJavaRuntime.setVisibility(View.GONE);
        View layoutStartJar = findViewById(R.id.layout_start_jar);
        if (layoutStartJar != null) layoutStartJar.setVisibility(View.GONE);

        View cardGameplay = findViewById(R.id.card_settings_gameplay);
        if (cardGameplay != null) cardGameplay.setVisibility(View.GONE);

        View cardRam = findViewById(R.id.card_settings_ram);
        if (cardRam != null) cardRam.setVisibility(View.GONE);

        View btnJar = findViewById(R.id.btn_dl_jar);
        if (btnJar != null) btnJar.setVisibility(View.GONE);

        // bedrock crossplay is built into pumpkin, so the old Geyser row means nothing
        View rowBedrock = findViewById(R.id.row_bedrock);
        if (rowBedrock != null) rowBedrock.setVisibility(View.GONE);

        if (tvJavaInfo != null) {
            tvJavaInfo.setText("🎃 Rust native — kein Java-Runtime nötig");
            tvJavaInfo.setTextColor(0xFFF0762B);
        }
        if (tvVerInfo != null) tvVerInfo.setText(R.string.pumpkin_version_info);
    }

    private void setupDatabaseOverrides() {
        // hide the standard dashboard elements
        View cardPlayers = findViewById(R.id.card_players);
        if (cardPlayers != null) cardPlayers.setVisibility(View.GONE);
        if (tvJoinAddr != null) ((View)tvJoinAddr.getParent()).setVisibility(View.GONE);
        View layoutBedrockPort = findViewById(R.id.layout_bedrock_port);
        if (layoutBedrockPort != null) layoutBedrockPort.setVisibility(View.GONE);

        // hide the standard settings cards
        View cardRam = findViewById(R.id.card_settings_ram);
        if (cardRam != null) cardRam.setVisibility(View.GONE);
        View cardNetwork = findViewById(R.id.card_settings_network);
        if (cardNetwork != null) cardNetwork.setVisibility(View.GONE);
        View cardGameplay = findViewById(R.id.card_settings_gameplay);
        if (cardGameplay != null) cardGameplay.setVisibility(View.GONE);
        View layoutNetwork = findViewById(R.id.layout_network);
        if (layoutNetwork != null) ((View)layoutNetwork.getParent()).setVisibility(View.GONE);
        View cardDatabaseSettings = findViewById(R.id.card_database_settings);
        if (cardDatabaseSettings != null) cardDatabaseSettings.setVisibility(View.VISIBLE);

        View btnDlJar = findViewById(R.id.btn_dl_jar);
        if (btnDlJar != null) btnDlJar.setVisibility(View.GONE);
        View tvIconTitle = findViewById(R.id.tv_icon_title);
        if (tvIconTitle != null) tvIconTitle.setVisibility(View.GONE);
        View layoutServerIcon = findViewById(R.id.layout_server_icon);
        if (layoutServerIcon != null) layoutServerIcon.setVisibility(View.GONE);
        
        // hiding the plugins tab happens below in setupTabs
        // wire up the database settings
        EditText etDbName = findViewById(R.id.et_db_name);
        EditText etDbUser = findViewById(R.id.et_db_user);
        EditText etDbPass = findViewById(R.id.et_db_pass);
        ImageButton btnTogglePass = findViewById(R.id.btn_toggle_pass);
        if (btnTogglePass != null && etDbPass != null) {
            btnTogglePass.setOnClickListener(v -> {
                if (etDbPass.getInputType() == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) {
                    etDbPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    btnTogglePass.setImageResource(android.R.drawable.ic_menu_view);
                } else {
                    etDbPass.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                    btnTogglePass.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
                }
                etDbPass.setSelection(etDbPass.getText().length());
            });
        }
        if (etDbName != null) {
            etDbName.setText(server.getName());
            etDbName.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    server.setName(s.toString().trim());
                    repo.update(server);
                }
            });
        }
        if (etDbUser != null) {
            etDbUser.setText(server.getDbUsername());
            etDbUser.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    server.setDbUsername(s.toString().trim());
                    repo.update(server);
                }
            });
        }
        if (etDbPass != null) {
            etDbPass.setText(server.getDbPassword());
            etDbPass.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    server.setDbPassword(s.toString().trim());
                    repo.update(server);
                }
            });
        }
    }

    // ── Tabs ─────────────────────────────────────────────────────────────────

    /** vanilla has no plugin loader, so the plugins tab and everything behind it is pointless. */
    View addonsTab() {
        if (!hasPluginsTab() || tabs == null || !(tabs.getChildAt(0) instanceof ViewGroup strip)) return null;
        return strip.getChildAt(3);
    }

    private boolean wasOffline;

    @Override public void onInternetChanged(boolean online) {
        if (server == null || tabs == null) return;
        if (!online) {
            addonSearchGeneration++;
            if (hasPluginsTab() && tabs.getSelectedTabPosition() == 3) tabs.selectTab(tabs.getTabAt(0));
            if (isWaitingInQueue) {
                isWaitingInQueue = false;
                autoStartAll();
            }
        } else if (wasOffline) {
            checkServerBanStatus();
            checkForUpdatesAsync();
            if (layoutInvites != null) loadInvites();
            if (addonSearchAction != null && hasPluginsTab()) addonSearchAction.run();
        }
        wasOffline = !online;
        updateJoinAddressDisplay();
        updateBedrockDisplay();
        if (tvSettingsInfo != null) updateSettingsSummary();
        TextView warning = findViewById(R.id.tv_net_warning);
        if (warning != null) {
            if (!online) {
                warning.setText(R.string.net_offline_warning);
                warning.setVisibility(View.VISIBLE);
            } else if (getString(R.string.net_offline_warning).contentEquals(warning.getText())) {
                warning.setVisibility(View.GONE);
            }
        }
    }

    private boolean hasPluginsTab() {
        return server != null && !server.isDatabase()
                && server.getType() != eu.kodanetwork.mchost.model.ServerInstance.Type.VANILLA;
    }

    private void setupTabs() {
        tabs.addTab(tabs.newTab().setText(R.string.tab_dashboard));
        tabs.addTab(tabs.newTab().setText(R.string.tab_console));
        tabs.addTab(tabs.newTab().setText(R.string.tab_files));
        if (hasPluginsTab()) {
            String pluginTabName = "Plugins";
            if (server != null && (server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.FABRIC || 
                                   server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.FORGE || 
                                   server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.NEOFORGE)) {
                pluginTabName = "Mods";
            }
            tabs.addTab(tabs.newTab().setText(pluginTabName));
        }
        tabs.addTab(tabs.newTab().setText(R.string.tab_settings));
        // in-app coach phase 2: walk through the tabs once the freshly created
        // server finished setup (it waits through INSTALLING/SETTING_UP)
        eu.kodanetwork.mchost.util.TutorialCoach.maybeStartTabTour(this, tabs, repo, server.getId());
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab t) {
                if (t.getPosition() == 3 && hasPluginsTab() && !OnlineFeatures.available(ServerDetailActivity.this)) {
                    tabs.selectTab(tabs.getTabAt(0));
                    return;
                }
                // tabs that come from extensions (contributes.server_tabs)
                if (builtinTabCount > 0 && t.getPosition() >= builtinTabCount) {
                    showExtensionTab(t.getPosition() - builtinTabCount);
                    return;
                }
                if (t.getPosition() == 1 && server != null && server.state == ServerInstance.State.OFFLINE) {
                    // no console while the server is offline
                    android.content.Intent w = new android.content.Intent(ServerDetailActivity.this, PraetorWarningActivity.class);
                    w.putExtra(PraetorWarningActivity.EXTRA_REASON, getString(R.string.praetor_reason_console_offline));
                    w.putExtra(PraetorWarningActivity.EXTRA_ACTION, getString(R.string.praetor_action_back));
                    startActivity(w);
                    
                    // switch back to the Dashboard tab (index 0)
                    tabs.selectTab(tabs.getTabAt(0));
                    return;
                }
                showTab(t.getPosition());
                // re-check server.properties for manual edits whenever the
                // dashboard is (re)entered, not only when the screen first opens
                if (t.getPosition() == 0) checkPropsDriftAndWarn();
            }
            @Override public void onTabUnselected(TabLayout.Tab t) {}
            @Override public void onTabReselected(TabLayout.Tab t) {
                if (t.getPosition() == 1 && server != null && server.state == ServerInstance.State.OFFLINE) {
                    tabs.selectTab(tabs.getTabAt(0));
                } else if (t.getPosition() == 0) {
                    checkPropsDriftAndWarn();
                }
            }
        });
        setupExtensionTabs();
        showTab(0);
    }

    // ─── Tabs contributed by extensions (contributes.server_tabs) ─────

    private final java.util.List<View> extensionTabPanels = new java.util.ArrayList<>();
    private final java.util.List<eu.kodanetwork.mchost.extension.ExtensionRepository.ServerTabRef> extensionTabs =
            new java.util.ArrayList<>();
    private final java.util.List<eu.kodanetwork.mchost.extension.ExtensionWebHost> extensionTabHosts =
            new java.util.ArrayList<>();
    private int builtinTabCount = 0;

    /**
     * appends one tab per contributed server tab and hosts its page in a
     * sandboxed WebView, loaded with "#server=&lt;id&gt;" so the extension knows
     * which server it belongs to. the sleek layout has no panel container, so
     * extension tabs are skipped there.
     */
    private void setupExtensionTabs() {
        extensionTabPanels.clear();
        extensionTabs.clear();
        extensionTabHosts.clear();
        builtinTabCount = tabs.getTabCount();
        try {
            java.util.List<eu.kodanetwork.mchost.extension.ExtensionRepository.ServerTabRef> refs =
                    eu.kodanetwork.mchost.extension.ExtensionRepository.get(this).serverTabs();
            if (refs.isEmpty()) return;
            View dash = pDash;
            if (dash == null || !(dash.getParent() instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup parent = (android.view.ViewGroup) dash.getParent();

            for (eu.kodanetwork.mchost.extension.ExtensionRepository.ServerTabRef ref : refs) {
                extensionTabs.add(ref);
                tabs.addTab(tabs.newTab().setText(ref.tab.title));
                android.widget.FrameLayout panel = new android.widget.FrameLayout(this);
                panel.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                panel.setVisibility(View.GONE);
                parent.addView(panel);
                extensionTabPanels.add(panel);
            }
        } catch (Throwable ignored) {
        }
    }

    private void showExtensionTab(int index) {
        if (index < 0 || index >= extensionTabPanels.size()) return;
        consoleAutoScroll = server == null || server.isConsoleAutoScroll();
        setHeadersCollapsed(false, getResources().getDisplayMetrics().density);
        animatePanel(pDash, false);
        animatePanel(pConsole, false);
        animatePanel(pFiles, false);
        if (pPlugins != null) animatePanel(pPlugins, false);
        animatePanel(pSettings, false);
        for (int i = 0; i < extensionTabPanels.size(); i++) {
            animatePanel(extensionTabPanels.get(i), i == index);
        }

        View panel = extensionTabPanels.get(index);
        if (panel instanceof android.view.ViewGroup && ((android.view.ViewGroup) panel).getChildCount() == 0) {
            final eu.kodanetwork.mchost.extension.ExtensionRepository.ServerTabRef ref = extensionTabs.get(index);
            android.webkit.WebView web = new android.webkit.WebView(this);
            web.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            web.setBackgroundColor(0xFF080808);
            eu.kodanetwork.mchost.extension.ExtensionWebHost host =
                    new eu.kodanetwork.mchost.extension.ExtensionWebHost(this, web, ref.extension);
            if (svc != null) host.setService(svc);
            ((android.view.ViewGroup) panel).addView(web);
            extensionTabHosts.add(host);
            host.load(ref.entry(), ref.tab.target, server != null ? server.getId() : null);
        }
    }

    /**
     * loads a player head through MinecraftHeadLoader (mojang first, the public
     * services as fallback) and takes the XML tint OFF the view: that tint is only
     * for the placeholder icon, applied to the real skin it would turn every head
     * into a gray silhouette.
     */
    private void loadPlayerHeadImage(String name, android.widget.ImageView target, boolean grayOut) {
        if (name == null || name.isEmpty() || target == null) return;
        eu.kodanetwork.mchost.util.MinecraftHeadLoader.load(this, name, 64, bmp -> {
            if (bmp != null) applyPlayerHead(target, bmp, grayOut);
        });
    }

    private void applyPlayerHead(android.widget.ImageView target, android.graphics.Bitmap bmp, boolean grayOut) {
        if (target == null || bmp == null) return;
        target.setImageTintList(null);
        if (grayOut) {
            android.graphics.ColorMatrix matrix = new android.graphics.ColorMatrix();
            matrix.setSaturation(0);
            target.setColorFilter(new android.graphics.ColorMatrixColorFilter(matrix));
        } else {
            target.setColorFilter(null);
        }
        target.setImageBitmap(bmp);
    }

        private void showPlayerActions() {
        com.google.android.material.bottomsheet.BottomSheetDialog sheet = 
            new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        sheet.setContentView(R.layout.bottom_sheet_player_list);
        setupWindowDecor(sheet.getWindow());
        android.widget.TextView pmWordmark = sheet.findViewById(R.id.tv_pm_wordmark);
        if (pmWordmark != null) {
            pmWordmark.setText(android.text.Html.fromHtml(
                    "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                    android.text.Html.FROM_HTML_MODE_LEGACY));
        }

        android.widget.LinearLayout containerOnline = sheet.findViewById(R.id.container_pm_online);
        android.widget.LinearLayout containerOffline = sheet.findViewById(R.id.container_pm_offline);
        android.widget.TextView headerOnline = sheet.findViewById(R.id.tv_pm_online_header);
        android.widget.TextView headerOffline = sheet.findViewById(R.id.tv_pm_offline_header);
        final android.view.View emptyState = sheet.findViewById(R.id.container_pm_empty);

        if (containerOnline != null && containerOffline != null && headerOnline != null && headerOffline != null) {
            containerOnline.removeAllViews();
            containerOffline.removeAllViews();
            
                        
            if (server != null && server.onlinePlayerNames != null && !server.onlinePlayerNames.isEmpty()) {
                for (String playerName : server.onlinePlayerNames) {
                    android.view.View playerRow = getLayoutInflater().inflate(R.layout.item_player_row, containerOnline, false);;
        eu.kodanetwork.mchost.util.TerminalThemeHelper.applyThemeToView(playerRow.getContext(), playerRow);
                    android.widget.TextView tvName = playerRow.findViewById(R.id.tv_row_player_name);
                    tvName.setText(playerName);
                    
                    android.widget.ImageView ivHead = playerRow.findViewById(R.id.iv_row_player_head);
                    loadPlayerHeadImage(playerName, ivHead, false);
                    
                    playerRow.setOnClickListener(v -> {
                        sheet.dismiss();
                        showPlayerActionSheet(playerName, true);
                    });
                    
                    containerOnline.addView(playerRow);
                }
                headerOnline.setVisibility(android.view.View.VISIBLE);
                containerOnline.setVisibility(android.view.View.VISIBLE);
                if (emptyState != null) emptyState.setVisibility(android.view.View.GONE);
            } else {
                // show the empty state or hide the whole block
                headerOnline.setVisibility(android.view.View.GONE);
                containerOnline.setVisibility(android.view.View.GONE);
                if (emptyState != null) emptyState.setVisibility(android.view.View.VISIBLE);
            }
            
            new Thread(() -> {
                try {
                    java.io.File cacheFile = new java.io.File(server.getServerDir(), "usercache.json");
                    if (!cacheFile.exists()) cacheFile = new java.io.File(server.getServerDir(), "whitelist.json");
                    
                    if (cacheFile.exists()) {
                        StringBuilder sb = new StringBuilder();
                        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(cacheFile))) {
                            String line;
                            while ((line = br.readLine()) != null) sb.append(line);
                        }
                        org.json.JSONArray arr = new org.json.JSONArray(sb.toString());
                        java.util.List<String> offlineNames = new java.util.ArrayList<>();
                        for (int i = 0; i < arr.length(); i++) {
                            org.json.JSONObject obj = arr.getJSONObject(i);
                            String name = obj.optString("name");
                            if (name != null && !name.isEmpty() && (server.onlinePlayerNames == null || !server.onlinePlayerNames.contains(name))) {
                                if (!offlineNames.contains(name)) offlineNames.add(name);
                            }
                        }
                        
                        if (!offlineNames.isEmpty()) {
                            runOnUiThread(() -> {
                                for (String offlineName : offlineNames) {
                                    android.view.View playerRow = getLayoutInflater().inflate(R.layout.item_player_row, containerOffline, false);;
        eu.kodanetwork.mchost.util.TerminalThemeHelper.applyThemeToView(playerRow.getContext(), playerRow);
                                    android.widget.TextView tvName = playerRow.findViewById(R.id.tv_row_player_name);
                                    tvName.setText(offlineName);
                                    tvName.setTextColor(0xFF888899); // gray, this one is offline
                                    
                                    android.widget.ImageView ivHead = playerRow.findViewById(R.id.iv_row_player_head);
                                    // offline players stay gray, the helper desaturates the head
                                    loadPlayerHeadImage(offlineName, ivHead, true);
                                    
                                    playerRow.setOnClickListener(v -> {
                                        sheet.dismiss();
                                        showPlayerActionSheet(offlineName, false); // offline player
                                    });
                                    
                                    containerOffline.addView(playerRow);
                                }
                                headerOffline.setVisibility(android.view.View.VISIBLE);
                                containerOffline.setVisibility(android.view.View.VISIBLE);
                                if (emptyState != null) emptyState.setVisibility(android.view.View.GONE);
                            });
                        }
                    }
                } catch (Exception e) {}
            }).start();
        }

        eu.kodanetwork.mchost.util.SheetFix.apply(sheet);
        sheet.show();
        android.view.View listRoot = sheet.findViewById(R.id.sheet_player_list_root);
        if (listRoot != null) listRoot.post(() ->
                eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(listRoot));
    }

    private void showPlayerActionSheet(String player, boolean isOnline) {
        com.google.android.material.bottomsheet.BottomSheetDialog sheet = 
            new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        
        View view = getLayoutInflater().inflate(R.layout.bottom_sheet_player_manage, null);;
        eu.kodanetwork.mchost.util.TerminalThemeHelper.applyThemeToView(view.getContext(), view);
        sheet.setContentView(view);
        
        android.view.Window w = sheet.getWindow();
        setupWindowDecor(w);
        eu.kodanetwork.mchost.util.KodaSheet.applyInsets(view, 24);
        
        // header: wordmark, the name as the title and the state one size smaller
        TextView pmWordmark = view.findViewById(R.id.tv_pm_manage_wordmark);
        if (pmWordmark != null) {
            pmWordmark.setText(android.text.Html.fromHtml(
                    "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                    android.text.Html.FROM_HTML_MODE_LEGACY));
        }
        TextView tvName = view.findViewById(R.id.tv_pm_player_name);
        tvName.setText(player);
        TextView tvState = view.findViewById(R.id.tv_pm_player_state);
        if (tvState != null) {
            tvState.setText(getString(isOnline ? R.string.pm_state_online : R.string.pm_state_offline));
            tvState.setTextColor(isOnline ? 0xFF00E676 : 0xFF8A8A9A);
        }
        android.widget.ImageView head = view.findViewById(R.id.iv_pm_player_head);
        if (head != null) loadPlayerHeadImage(player, head, !isOnline);
        
        // buttons
        android.widget.Button btnHeal = view.findViewById(R.id.btn_pm_heal);
        android.widget.Button btnStarve = view.findViewById(R.id.btn_pm_starve);
        android.widget.Button btnKill = view.findViewById(R.id.btn_pm_kill);
        android.widget.Button btnDelete = view.findViewById(R.id.btn_pm_delete);
        android.widget.Button btnFeed = view.findViewById(R.id.btn_pm_feed);
        android.widget.Button btnOp = view.findViewById(R.id.btn_pm_op);
        android.widget.Button btnKick = view.findViewById(R.id.btn_pm_kick);
        android.widget.Button btnBan = view.findViewById(R.id.btn_pm_ban);
        com.google.android.material.switchmaterial.SwitchMaterial switchWhitelist = view.findViewById(R.id.switch_pm_whitelist);

        // player heads, UUID lookups and item icons all need internet, so gray out
        // every action while offline; effect/kick commands additionally need the
        // player entity to exist on the server
        applyPmAvailability(view, isOnline,
            eu.kodanetwork.mchost.util.NetworkMonitorManager.isInternetAvailable(this));

        btnHeal.setOnClickListener(v -> {
            sendCmd("effect give " + player + " instant_health 1 255");
            android.widget.Toast.makeText(this, "Healed " + player, android.widget.Toast.LENGTH_SHORT).show();
        });

        btnFeed.setOnClickListener(v -> {
            sendCmd("effect give " + player + " saturation 30 0");
            android.widget.Toast.makeText(this, getString(R.string.pm_fed_toast, player), android.widget.Toast.LENGTH_SHORT).show();
        });

        btnStarve.setOnClickListener(v -> {
            sendCmd("effect give " + player + " hunger 100 255");
            android.widget.Toast.makeText(this, "Starving " + player, android.widget.Toast.LENGTH_SHORT).show();
        });

        btnKill.setOnClickListener(v -> {
            sendCmd("kill " + player);
            android.widget.Toast.makeText(this, "Killed " + player, android.widget.Toast.LENGTH_SHORT).show();
        });

        btnKick.setOnClickListener(v -> {
            sendCmd("kick " + player);
            android.widget.Toast.makeText(this, getString(R.string.pm_kicked_toast, player), android.widget.Toast.LENGTH_SHORT).show();
        });

        // shared ban state, the refresh tick flips the button between Ban and Pardon
        final boolean[] bannedState = { false };
        btnBan.setOnClickListener(v -> {
            if (bannedState[0]) {
                sendCmd("pardon " + player);
                android.widget.Toast.makeText(this, getString(R.string.pm_pardoned_toast, player), android.widget.Toast.LENGTH_SHORT).show();
                bannedState[0] = false;
                btnBan.setText(getString(R.string.pm_ban));
                btnBan.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF1A0000));
                btnBan.setTextColor(0xFFFF3344);
                return;
            }
            final eu.kodanetwork.mchost.util.KodaSheet banSheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                    this, getString(R.string.pm_ban_title), getString(R.string.pm_ban_desc, player));
            banSheet.primaryWithCountdown(getString(R.string.pm_ban_confirm), 5, x -> {
                banSheet.sheet.dismiss();
                sendCmd("ban " + player + " Banned via KodaNetwork");
                android.widget.Toast.makeText(this, getString(R.string.pm_banned_toast, player), android.widget.Toast.LENGTH_SHORT).show();
            });
            banSheet.secondary(getString(android.R.string.cancel), x -> banSheet.sheet.dismiss());
            banSheet.show();
        });

        // op state comes from ops.json, so the button reflects reality and also
        // works for players who are offline
        final boolean[] opped = { isOperator(new java.io.File(server.getServerDir()), player) };
        btnOp.setText(getString(opped[0] ? R.string.pm_deop : R.string.pm_op));
        btnOp.setOnClickListener(v -> {
            opped[0] = !opped[0];
            sendCmd((opped[0] ? "op " : "deop ") + player);
            btnOp.setText(getString(opped[0] ? R.string.pm_deop : R.string.pm_op));
            android.widget.Toast.makeText(this, getString(opped[0] ? R.string.pm_opped_toast : R.string.pm_deopped_toast, player), android.widget.Toast.LENGTH_SHORT).show();
        });

        btnDelete.setOnClickListener(v -> {
            final eu.kodanetwork.mchost.util.KodaSheet wipeSheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                    this, getString(R.string.pm_wipe_title), getString(R.string.pm_wipe_desc));
            wipeSheet.primary(getString(R.string.pm_wipe), x -> {
                wipeSheet.sheet.dismiss();
                sendCmd("kick " + player + " Your data is being wiped.");
                new Thread(() -> {
                    try { Thread.sleep(1000); } catch (Exception ignored) {}
                    String uuid = eu.kodanetwork.mchost.util.PlayerStatsParser.getUuidFromName(new java.io.File(server.getServerDir()), player);
                    if (uuid != null) {
                        java.io.File serverDir = new java.io.File(server.getServerDir());
                        eu.kodanetwork.mchost.util.PlayerStatsParser.getPlayerDataFile(serverDir, uuid).delete();
                        eu.kodanetwork.mchost.util.PlayerStatsParser.getStatsFile(serverDir, uuid).delete();
                        runOnUiThread(() -> {
                            android.widget.Toast.makeText(this, "Wiped " + player, android.widget.Toast.LENGTH_SHORT).show();
                            sheet.dismiss();
                        });
                    }
                }).start();
            });
            wipeSheet.secondary(getString(android.R.string.cancel), x -> wipeSheet.sheet.dismiss());
            wipeSheet.show();
        });
        
        // stats & live updates: the loop keeps running (and retrying) while the
        // sheet is open, so a failed or crashed load recovers on its own
        new Thread(() -> {
            java.io.File serverDir = new java.io.File(server.getServerDir());
            final boolean[] statsAnimated = {false};
            final boolean[] invAnimated = {false};
            long lastFlush = 0;
            while (sheet.isShowing()) {
                boolean hasInternet = eu.kodanetwork.mchost.util.NetworkMonitorManager.isInternetAvailable(ServerDetailActivity.this);
                String uuid = null;
                eu.kodanetwork.mchost.util.PlayerStatsParser.PlayerStats stats = null;
                boolean statsAvailable = false;
                java.util.Map<String, Object> dat = null;
                boolean datExists = false;
                try {
                    uuid = eu.kodanetwork.mchost.util.PlayerStatsParser.getUuidFromName(serverDir, player);
                    if (uuid != null) {
                        stats = eu.kodanetwork.mchost.util.PlayerStatsParser.getStats(serverDir, uuid);
                        statsAvailable = eu.kodanetwork.mchost.util.PlayerStatsParser.getStatsFile(serverDir, uuid).exists()
                                || eu.kodanetwork.mchost.util.PlayerStatsParser.getLiveStatsFile(serverDir, uuid).exists();
                        java.io.File datFile = eu.kodanetwork.mchost.util.PlayerStatsParser.getPlayerDataFile(serverDir, uuid);
                        datExists = datFile.exists();
                        if (datExists) {
                            // reading playerdata while it is being rewritten fails, retry next tick
                            try { dat = eu.kodanetwork.mchost.util.NbtParser.parsePlayerDat(datFile); } catch (Exception ignored) {}
                        }
                    }
                } catch (Exception ignored) {}

                // read the whitelist
                boolean isWhitelisted = false;
                if (uuid != null) {
                    try {
                        java.io.File wl = new java.io.File(server.getServerDir(), "whitelist.json");
                        if (wl.exists()) {
                            byte[] bytes = new byte[(int) wl.length()];
                            try (java.io.FileInputStream fis = new java.io.FileInputStream(wl)) { fis.read(bytes); }
                            org.json.JSONArray arr = new org.json.JSONArray(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                            for (int i = 0; i < arr.length(); i++) {
                                if (arr.getJSONObject(i).getString("uuid").equalsIgnoreCase(uuid)) {
                                    isWhitelisted = true; break;
                                }
                            }
                        }
                    } catch(Exception ignored){}
                }

                boolean finalIsWhitelisted = isWhitelisted;
                final String fUuid = uuid;
                final eu.kodanetwork.mchost.util.PlayerStatsParser.PlayerStats fStats = stats;
                final boolean fStatsAvailable = statsAvailable;
                final java.util.Map<String, Object> fDat = dat;
                final boolean fDatExists = datExists;
                final boolean fHasInternet = hasInternet;
                runOnUiThread(() -> {
                    if (!sheet.isShowing()) return;
                    applyPmAvailability(view, isOnline, fHasInternet);

                    android.view.View pbStats = view.findViewById(R.id.pb_pm_stats);
                    android.widget.GridLayout gridStats = view.findViewById(R.id.grid_pm_stats);
                    if (fStatsAvailable) {
                        if (fStats != null) {
                            TextView tvDeaths = view.findViewById(R.id.tv_pm_stat_deaths);
                            TextView tvMined = view.findViewById(R.id.tv_pm_stat_mined);
                            TextView tvHours = view.findViewById(R.id.tv_pm_stat_hours);
                            TextView tvMobs = view.findViewById(R.id.tv_pm_stat_mobs);
                            TextView tvDmg = view.findViewById(R.id.tv_pm_stat_dmg);

                            tvDeaths.setText(String.valueOf(fStats.deaths));
                            tvMined.setText(String.valueOf(fStats.blocksMined));
                            tvHours.setText(String.valueOf(fStats.hoursPlayed));
                            tvMobs.setText(String.valueOf(fStats.mobsKilled));
                            tvDmg.setText(String.valueOf(fStats.damageTaken));
                        }
                        showLottie(pbStats, false);
                        if (!statsAnimated[0]) {
                            statsAnimated[0] = true;
                            fadeIn(gridStats);
                        }
                    } else {
                        // an online player gets live stats within seconds, an
                        // offline player without a stats file stays at 0
                        showLottie(pbStats, isOnline);
                        statsAnimated[0] = false;
                    }

                    if (fUuid != null) {
                        switchWhitelist.setOnCheckedChangeListener(null);
                        switchWhitelist.setChecked(finalIsWhitelisted);
                        switchWhitelist.setOnCheckedChangeListener((btn, isChecked) -> {
                            sendCmd((isChecked ? "whitelist add " : "whitelist remove ") + player);
                        });
                    }

                    // ban/pardon toggle, banned-players.json is the source of truth
                    boolean nowBanned = isPlayerBanned(serverDir, player);
                    if (nowBanned != bannedState[0]) {
                        bannedState[0] = nowBanned;
                        btnBan.setText(getString(nowBanned ? R.string.pm_pardon : R.string.pm_ban));
                        btnBan.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                                nowBanned ? 0xFF2A2226 : 0xFF1A0000));
                        btnBan.setTextColor(nowBanned ? 0xFFF0F0F0 : 0xFFFF3344);
                    }

                    // inventory: rebuild the grid whenever it is incomplete, a
                    // crashed build can otherwise leave a single slot behind
                    android.widget.GridLayout gridMain = view.findViewById(R.id.grid_inventory_main);
                    android.widget.GridLayout gridHotbar = view.findViewById(R.id.grid_inventory_hotbar);
                    android.widget.LinearLayout containerArmor = view.findViewById(R.id.container_armor);
                    android.widget.FrameLayout containerOffhand = view.findViewById(R.id.container_offhand);
                    if (gridMain == null || gridHotbar == null || containerArmor == null || containerOffhand == null) return;
                    if (gridMain.getChildCount() != 27 || gridHotbar.getChildCount() != 9
                            || containerArmor.getChildCount() != 4 || containerOffhand.getChildCount() != 1) {
                        gridMain.removeAllViews();
                        gridHotbar.removeAllViews();
                        containerArmor.removeAllViews();
                        containerOffhand.removeAllViews();
                        buildInventoryGrid(view);
                    }

                    android.view.View pbInv = view.findViewById(R.id.pb_pm_inventory);
                    android.view.View invContainer = view.findViewById(R.id.container_pm_inventory);
                    java.util.List<Object> items = collectInventoryItems(fDat);
                    // fillInventoryItems resets every slot first, so an empty
                    // list clears the stale icons while (re)loading
                    fillInventoryItems(view, items);
                    if (fDat != null && (fDat.containsKey("Inventory") || fDat.containsKey("equipment"))) {
                        showLottie(pbInv, false);
                        if (!invAnimated[0]) {
                            invAnimated[0] = true;
                            fadeIn(invContainer);
                        }
                    } else {
                        // spinner only while data is actually expected: unreadable
                        // playerdata is retried, an online player's file may still
                        // appear, an offline player without data is just empty
                        boolean waitingForData = fDat == null && (fDatExists || isOnline);
                        showLottie(pbInv, waitingForData);
                        invAnimated[0] = false;
                    }
                });

                // without KodaTransfer (e.g. on Fabric) vanilla only writes
                // playerdata/stats on save or quit, so flush from time to time while
                // the player is online and the data is still missing
                if (isOnline && (dat == null || !statsAvailable)
                        && System.currentTimeMillis() - lastFlush > 12000) {
                    lastFlush = System.currentTimeMillis();
                    runOnUiThread(() -> {
                        if (sheet.isShowing()) sendCmd("save-all");
                    });
                }

                try { Thread.sleep(2000); } catch (Exception ignored) {}
            }
        }).start();

        sheet.show();
        android.view.View manageRoot = view.findViewById(R.id.sheet_player_manage_root);
        if (manageRoot != null) manageRoot.post(() ->
                eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(manageRoot));
    }

    /** true when the player has an entry in banned-players.json. */
    private boolean isPlayerBanned(java.io.File serverDir, String playerName) {
        try {
            java.io.File f = new java.io.File(serverDir, "banned-players.json");
            if (!f.exists()) return false;
            byte[] bytes = new byte[(int) f.length()];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                fis.read(bytes);
            }
            org.json.JSONArray arr = new org.json.JSONArray(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optString("name", "").equalsIgnoreCase(playerName)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }
    
    private boolean isOperator(java.io.File serverDir, String playerName) {
        try {
            java.io.File ops = new java.io.File(serverDir, "ops.json");
            if (!ops.exists()) return false;
            byte[] bytes = new byte[(int) ops.length()];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(ops)) { fis.read(bytes); }
            org.json.JSONArray arr = new org.json.JSONArray(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                if (arr.getJSONObject(i).optString("name", "").equalsIgnoreCase(playerName)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * grays out every player-manager action while there is no internet
     * connection; effect/kick commands additionally need the target player
     * to be online. re-applied on every refresh tick so the buttons come back
     * on their own once connectivity returns.
     */
    private void applyPmAvailability(android.view.View view, boolean isOnline, boolean hasInternet) {
        android.widget.Button[] all = {
            view.findViewById(R.id.btn_pm_heal), view.findViewById(R.id.btn_pm_starve),
            view.findViewById(R.id.btn_pm_kill), view.findViewById(R.id.btn_pm_delete),
            view.findViewById(R.id.btn_pm_feed), view.findViewById(R.id.btn_pm_op),
            view.findViewById(R.id.btn_pm_kick), view.findViewById(R.id.btn_pm_ban)
        };
        java.util.List<android.widget.Button> needOnline = java.util.Arrays.asList(
            view.findViewById(R.id.btn_pm_heal), view.findViewById(R.id.btn_pm_starve),
            view.findViewById(R.id.btn_pm_kill), view.findViewById(R.id.btn_pm_feed),
            view.findViewById(R.id.btn_pm_kick));
        for (android.widget.Button b : all) {
            if (b == null) continue;
            boolean enabled = hasInternet && (isOnline || !needOnline.contains(b));
            b.setEnabled(enabled);
            b.setAlpha(enabled ? 1f : 0.4f);
        }
        android.widget.CompoundButton sw = view.findViewById(R.id.switch_pm_whitelist);
        if (sw != null) {
            sw.setEnabled(hasInternet);
            sw.setAlpha(hasInternet ? 1f : 0.4f);
        }
        android.view.View hint = view.findViewById(R.id.tv_pm_offline_hint);
        if (hint != null) hint.setVisibility(hasInternet ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    /** short fade-in for stats/inventory content that just (re)loaded. */
    private void fadeIn(android.view.View v) {
        if (v == null) return;
        v.clearAnimation();
        v.animate().cancel();
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(350).start();
    }

    /** shows or hides a loading view; Lottie views also pause/resume with it. */
    private void showLottie(android.view.View v, boolean show) {
        if (v == null) return;
        v.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
        if (v instanceof com.airbnb.lottie.LottieAnimationView) {
            com.airbnb.lottie.LottieAnimationView lav = (com.airbnb.lottie.LottieAnimationView) v;
            if (show) lav.playAnimation(); else lav.pauseAnimation();
        }
    }

    /** inflates the empty armor/offhand/main/hotbar slots. runs once per sheet. */
    private void buildInventoryGrid(android.view.View view) {
        android.widget.LinearLayout containerArmor = view.findViewById(R.id.container_armor);
        android.widget.FrameLayout containerOffhand = view.findViewById(R.id.container_offhand);
        android.widget.GridLayout gridMain = view.findViewById(R.id.grid_inventory_main);
        android.widget.GridLayout gridHotbar = view.findViewById(R.id.grid_inventory_hotbar);
        if (containerArmor == null || containerOffhand == null || gridMain == null || gridHotbar == null) return;

        for (int i = 0; i < 4; i++) {
            containerArmor.addView(getLayoutInflater().inflate(R.layout.item_inventory_slot, containerArmor, false));
        }
        containerOffhand.addView(getLayoutInflater().inflate(R.layout.item_inventory_slot, containerOffhand, false));

        for (int i = 0; i < 27; i++) {
            android.view.View slot = getLayoutInflater().inflate(R.layout.item_inventory_slot, gridMain, false);;
        eu.kodanetwork.mchost.util.TerminalThemeHelper.applyThemeToView(slot.getContext(), slot);
            android.widget.GridLayout.LayoutParams params = new android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(i / 9), android.widget.GridLayout.spec(i % 9)
            );
            gridMain.addView(slot, params);
        }

        for (int i = 0; i < 9; i++) {
            android.view.View slot = getLayoutInflater().inflate(R.layout.item_inventory_slot, gridHotbar, false);;
        eu.kodanetwork.mchost.util.TerminalThemeHelper.applyThemeToView(slot.getContext(), slot);
            android.widget.GridLayout.LayoutParams params = new android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(0), android.widget.GridLayout.spec(i)
            );
            gridHotbar.addView(slot, params);
        }
    }

    /**
     * the items for the grid, from both storage places of the game. up to 1.21.4
     * armour and offhand live inside the Inventory list under slots 100-103/-106,
     * newer versions write them into their own equipment compound. both get mapped
     * to the same slot ids here so the renderer only sees one format.
     */
    private java.util.List<Object> collectInventoryItems(java.util.Map<String, Object> fDat) {
        java.util.List<Object> items = new java.util.ArrayList<>();
        if (fDat == null) return items;
        if (fDat.get("Inventory") instanceof java.util.List) {
            items.addAll((java.util.List<Object>) fDat.get("Inventory"));
        }
        if (fDat.get("equipment") instanceof java.util.Map) {
            java.util.Map<?, ?> equipment = (java.util.Map<?, ?>) fDat.get("equipment");
            addEquipmentItem(items, equipment, "head", 103);
            addEquipmentItem(items, equipment, "chest", 102);
            addEquipmentItem(items, equipment, "legs", 101);
            addEquipmentItem(items, equipment, "feet", 100);
            addEquipmentItem(items, equipment, "offhand", -106);
        }
        return items;
    }

    private void addEquipmentItem(java.util.List<Object> items, java.util.Map<?, ?> equipment,
                                  String key, int slot) {
        Object entry = equipment.get(key);
        if (!(entry instanceof java.util.Map)) return;
        java.util.Map<?, ?> stack = (java.util.Map<?, ?>) entry;
        java.util.Map<String, Object> item = new java.util.HashMap<>(4);
        item.put("Slot", slot);
        item.put("id", stack.get("id"));
        Object count = stack.containsKey("count") ? stack.get("count") : stack.get("Count");
        item.put("count", count instanceof Number ? count : 1);
        items.add(item);
    }

    private static final String TEXTURE_BASE =
            "https://cdn.jsdelivr.net/gh/InventivetalentDev/minecraft-assets@1.21.4/assets/minecraft/textures/";

    // a few items have no png in item/ or block/ at all, their texture lives
    // elsewhere in the assets (checks done against the 1.21.4 branch)
    private static final java.util.Map<String, String> ITEM_TEXTURE_ALIASES = new java.util.HashMap<>();
    static {
        ITEM_TEXTURE_ALIASES.put("chest", "entity/chest/normal");
        ITEM_TEXTURE_ALIASES.put("trapped_chest", "entity/chest/trapped");
        ITEM_TEXTURE_ALIASES.put("ender_chest", "entity/chest/ender");
        ITEM_TEXTURE_ALIASES.put("shield", "entity/shield/base");
        ITEM_TEXTURE_ALIASES.put("grass_block", "block/grass_block_side");
        ITEM_TEXTURE_ALIASES.put("crafting_table", "block/crafting_table_front");
        ITEM_TEXTURE_ALIASES.put("furnace", "block/furnace_front");
        ITEM_TEXTURE_ALIASES.put("blast_furnace", "block/blast_furnace_front");
        ITEM_TEXTURE_ALIASES.put("smoker", "block/smoker_front");
        ITEM_TEXTURE_ALIASES.put("tnt", "block/tnt_side");
        ITEM_TEXTURE_ALIASES.put("barrel", "block/barrel_side");
        ITEM_TEXTURE_ALIASES.put("grindstone", "block/grindstone_side");
        ITEM_TEXTURE_ALIASES.put("stonecutter", "block/stonecutter_saw");
        ITEM_TEXTURE_ALIASES.put("lectern", "block/lectern_base");
        ITEM_TEXTURE_ALIASES.put("dropper", "block/dropper_front");
        ITEM_TEXTURE_ALIASES.put("dispenser", "block/dispenser_front");
        ITEM_TEXTURE_ALIASES.put("observer", "block/observer_front");
        ITEM_TEXTURE_ALIASES.put("piston", "block/piston_top");
        ITEM_TEXTURE_ALIASES.put("sticky_piston", "block/piston_top_sticky");
        ITEM_TEXTURE_ALIASES.put("jukebox", "block/jukebox_side");
        ITEM_TEXTURE_ALIASES.put("enchanting_table", "block/enchanting_table_top");
    }

    /** beds only exist as entity textures, one per colour */
    private static String itemTextureUrl(String itemName) {
        String alias = ITEM_TEXTURE_ALIASES.get(itemName);
        if (alias != null) return TEXTURE_BASE + alias + ".png";
        if (itemName.endsWith("_bed")) {
            return TEXTURE_BASE + "entity/bed/"
                    + itemName.substring(0, itemName.length() - "_bed".length()) + ".png";
        }
        return TEXTURE_BASE + "item/" + itemName + ".png";
    }

    private void fillInventoryItems(android.view.View view, java.util.List<Object> inventory) {
        android.widget.LinearLayout containerArmor = view.findViewById(R.id.container_armor);
        android.widget.FrameLayout containerOffhand = view.findViewById(R.id.container_offhand);
        android.widget.GridLayout gridMain = view.findViewById(R.id.grid_inventory_main);
        android.widget.GridLayout gridHotbar = view.findViewById(R.id.grid_inventory_hotbar);
        if (containerArmor == null || containerOffhand == null || gridMain == null || gridHotbar == null) return;

        // reset all slots, otherwise moved or removed items stay on screen
        resetInventorySlot(containerOffhand.getChildAt(0));
        for (int i = 0; i < containerArmor.getChildCount(); i++) resetInventorySlot(containerArmor.getChildAt(i));
        for (int i = 0; i < gridMain.getChildCount(); i++) resetInventorySlot(gridMain.getChildAt(i));
        for (int i = 0; i < gridHotbar.getChildCount(); i++) resetInventorySlot(gridHotbar.getChildAt(i));

        for (Object itemObj : inventory) {
            if (!(itemObj instanceof java.util.Map)) continue;
            java.util.Map<String, Object> item = (java.util.Map<String, Object>) itemObj;

            int slotId = -1;
            Object slotVal = item.get("Slot");
            if (slotVal instanceof Byte) slotId = (Byte) slotVal; // signed: offhand arrives as -106
            else if (slotVal instanceof Number) slotId = ((Number) slotVal).intValue();

            String id = (String) item.get("id"); // e.g. minecraft:stone
            int count = 1;
            // up to 1.20.4 the key is "Count" (byte), 1.20.5+ uses "count" (int)
            Object countVal = item.containsKey("count") ? item.get("count") : item.get("Count");
            if (countVal instanceof Number) count = ((Number) countVal).intValue();

            android.view.View targetView = null;
            if (slotId >= 0 && slotId <= 8) targetView = gridHotbar.getChildAt(slotId);
            else if (slotId >= 9 && slotId <= 35) targetView = gridMain.getChildAt(slotId - 9);
            else if (slotId >= 100 && slotId <= 103) targetView = containerArmor.getChildAt(103 - slotId); // 103=helmet, 102=chest, 101=legs, 100=boots
            else if (slotId == -106) targetView = containerOffhand.getChildAt(0);

            if (targetView != null && id != null) {
                android.widget.ImageView iv = targetView.findViewById(R.id.iv_item_icon);
                android.widget.TextView tvCount = targetView.findViewById(R.id.tv_item_count);

                String itemName = id.replace("minecraft:", "");
                com.bumptech.glide.RequestManager rm = com.bumptech.glide.Glide.with(this);
                // blocks only have their png under block/, that retry runs here,
                // special items (chest, beds, shield...) come from itemTextureUrl
                rm.load(itemTextureUrl(itemName))
                        .error(rm.load(TEXTURE_BASE + "block/" + itemName + ".png"))
                        .into(iv);

                if (count > 1) {
                    tvCount.setVisibility(android.view.View.VISIBLE);
                    tvCount.setText(String.valueOf(count));
                }
            }
        }
    }

    private void resetInventorySlot(android.view.View slot) {
        if (slot == null) return;
        android.widget.ImageView iv = slot.findViewById(R.id.iv_item_icon);
        if (iv != null) iv.setImageDrawable(null);
        android.widget.TextView tvCount = slot.findViewById(R.id.tv_item_count);
        if (tvCount != null) {
            tvCount.setVisibility(android.view.View.GONE);
            tvCount.setText("");
        }
    }

    private void showTab(int i) {
        // a banned server never shows a tab panel, the ban overlay owns the screen
        if (isServerBannedCached()) i = -1;
        // on the console tab sync the follow state with the server preference
        consoleAutoScroll = server == null || server.isConsoleAutoScroll();
        updateScrollButton();
        // a tab switch brings the bar back
        setHeadersCollapsed(false, getResources().getDisplayMetrics().density);
        for (View extensionPanel : extensionTabPanels) animatePanel(extensionPanel, false);
        int targetSettings = hasPluginsTab() ? 4 : 3;
        animatePanel(pDash, i == 0);
        animatePanel(pConsole, i == 1);
        animatePanel(pFiles, i == 2);
        if (pPlugins != null) animatePanel(pPlugins, hasPluginsTab() && i == 3);
        animatePanel(pSettings, i == targetSettings);
        android.view.View shownPanel = i == 0 ? pDash
                : i == 1 ? pConsole
                : i == 2 ? pFiles
                : (pPlugins != null && hasPluginsTab() && i == 3 ? pPlugins
                : (i == targetSettings ? pSettings : null));
        if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this)) {
            eu.kodanetwork.mchost.util.MonoSkinHelper.fadePanel(shownPanel);
        } else {
            eu.kodanetwork.mchost.util.KodaMotion.revealPanel(shownPanel);
        }
        if (i == 2) refreshFiles();
    }

    /** toggles a panel for the tab switch, without animation. */
    private void animatePanel(android.view.View panel, boolean show) {
        if (panel == null) return;
        panel.animate().cancel();
        panel.setAlpha(1f);
        panel.setTranslationY(0f);
        panel.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private boolean successFlyRunning = false;

    /**
     * success sequence when a setup finishes: the three orange loader blocks
     * fly into the server name and merge with its letters while the loading
     * overlay slowly turns transparent and disappears.
     */
    private void playSuccessFlyAndDismiss() {
        if (layoutFullLoading == null || layoutFullLoading.getVisibility() != View.VISIBLE || successFlyRunning) return;
        successFlyRunning = true;

        com.airbnb.lottie.LottieAnimationView boot = findViewById(R.id.lottie_full_loading);
        TextView title = findViewById(R.id.tv_title);
        android.view.ViewGroup contentRoot = (android.view.ViewGroup) findViewById(android.R.id.content);

        int[] bootPos = new int[2];
        int bootW = 0, bootH = 0;
        if (boot != null) {
            boot.getLocationOnScreen(bootPos);
            bootW = boot.getWidth();
            bootH = boot.getHeight();
            boot.pauseAnimation();
        }
        int[] titlePos = new int[2];
        int titleW = 0, titleH = 0;
        if (title != null) {
            title.getLocationOnScreen(titlePos);
            titleW = title.getWidth();
            titleH = title.getHeight();
        }
        int[] rootPos = new int[2];
        if (contentRoot != null) contentRoot.getLocationOnScreen(rootPos);

        boolean canFly = contentRoot != null && bootW > 0 && bootH > 0 && titleW > 0 && titleH > 0;
        if (canFly) {
            float density = getResources().getDisplayMetrics().density;
            // in the boot animation the blocks sit at x 70/120/170 (of 240) and y 40 (of 80)
            float[] relX = {70f, 120f, 170f};
            float targetX = titlePos[0] - rootPos[0] + titleW / 2f;
            float targetY = titlePos[1] - rootPos[1] + titleH / 2f;
            float size = bootW * (28f / 240f);

            for (int i = 0; i < 3; i++) {
                float startX = bootPos[0] - rootPos[0] + bootW * (relX[i] / 240f) - size / 2f;
                float startY = bootPos[1] - rootPos[1] + bootH * (40f / 80f) - size / 2f;

                android.widget.ImageView block = new android.widget.ImageView(this);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                bg.setCornerRadius(3f * density);
                bg.setColor(i == 1 ? 0xFFFF8C38 : 0xFFFF6B00);
                block.setBackground(bg);
                block.setLayoutParams(new android.view.ViewGroup.LayoutParams((int) size, (int) size));
                block.setElevation(200f * density); // above the fading overlay
                contentRoot.addView(block);
                block.setTranslationX(startX);
                block.setTranslationY(startY);

                // fly into the letters, shrinking and fading as they merge
                block.animate()
                    .translationX(targetX - size / 2f)
                    .translationY(targetY - size / 2f)
                    .scaleX(0.15f).scaleY(0.15f)
                    .alpha(0f)
                    .setStartDelay(i * 90L)
                    .setDuration(680L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .withEndAction(() -> contentRoot.removeView(block))
                    .start();
            }

            // the name swallows the blocks with a small pulse
            if (title != null) {
                title.animate().cancel();
                title.animate().scaleX(1.14f).scaleY(1.14f)
                    .setStartDelay(240L).setDuration(160L)
                    .withEndAction(() -> title.animate().scaleX(1f).scaleY(1f).setDuration(220L).start())
                    .start();
            }

            if (boot != null) boot.setVisibility(View.INVISIBLE); // blocks took over
        }

        // the overlay goes transparent and vanishes while the blocks fly
        layoutFullLoading.animate()
            .alpha(0f)
            .setDuration(canFly ? 950L : 450L)
            .setInterpolator(new android.view.animation.DecelerateInterpolator())
            .withEndAction(() -> {
                layoutFullLoading.setVisibility(View.GONE);
                layoutFullLoading.setAlpha(1f);
                successFlyRunning = false;
            })
            .start();
    }

    // ── Dashboard ─────────────────────────────────────────────────────────────

    private void setupDashButtons() {
        if (btnStart != null) btnStart.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            pulseDashButton(v);
            eu.kodanetwork.mchost.util.AppLogger.log("UI", "START android.widget.Button clicked for server: " + server.getName());
            File serverDir = new File(server.getServerDir());
            if (!serverDir.exists()) {
                eu.kodanetwork.mchost.util.AppLogger.log("UI", "Server directory does not exist: " + serverDir.getAbsolutePath());
                serverDir.mkdirs();
            }

            if (!server.isDatabase()) {
                if (server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.PUMPKIN) {
                    // native Rust binary, no jar in the server dir to check
                    checkEulaAndStart();
                    return;
                }
                File[] jars = serverDir.listFiles((d, name) -> name.endsWith(".jar"));
                if (jars == null || jars.length == 0) {
                    eu.kodanetwork.mchost.util.AppLogger.log("UI", "No .jar file found in " + serverDir.getAbsolutePath());
                    Toast.makeText(this, "Bitte zuerst die Server .jar herunterladen (Settings-Tab)", Toast.LENGTH_LONG).show();
                    if (tabs != null) tabs.selectTab(tabs.getTabAt(tabs.getTabCount() - 1));
                    return;
                }
                eu.kodanetwork.mchost.util.AppLogger.log("UI", "Found jar: " + jars[0].getName() + ". Binding and starting service...");
                checkEulaAndStart();
            } else {
                checkQueueAndStart();
            }
        });
        if (btnStop != null) btnStop.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            pulseDashButton(v);
            if (stopSpin != null) setDashLoading(btnStop, stopSpin, true, 0xFFF87171);
            sendAction(KodaServerService.ACTION_STOP);
        });
        if (btnRestart != null) btnRestart.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            pulseDashButton(v);
            if (restartSpin != null) setDashLoading(btnRestart, restartSpin, true, 0xFFA1A1AA);
            sendAction(KodaServerService.ACTION_RESTART);
        });
        if (btnKill != null) btnKill.setOnClickListener(v ->
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.sd_dialog_force_kill_title))
                .setMessage("Welt-Daten werden möglicherweise nicht gespeichert. Fortfahren?")
                .setPositiveButton("Kill", (d, w) -> sendAction(KodaServerService.ACTION_KILL))
                .setNegativeButton("Abbrechen", null)
                .show());
    }

    private void pulseDashButton(View view) {
        view.animate().cancel();
        view.animate().scaleX(0.9f).scaleY(0.9f).setDuration(70)
                .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(200)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f))
                        .start())
                .start();
    }

    private void checkEulaAndStart() {
        android.content.SharedPreferences prefs = getSharedPreferences("koda_eula", MODE_PRIVATE);
        if (prefs.getBoolean("eula_" + server.getId(), false)) {
            checkQueueAndStart();
            return;
        }

        if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);

        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.setContentView(R.layout.dialog_praetor_eula);
        dialog.setCancelable(true);

        android.widget.TextView tvTitle = dialog.findViewById(R.id.tv_dialog_title);
        if (tvTitle != null) {
            String mcHtml = "<font color=\"#55FF55\">Minecraft</font> <font color=\"#AAAAAA\">EULA</font>";
            tvTitle.setText(android.text.Html.fromHtml(mcHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        }

        com.google.android.material.button.MaterialButton btnDecline = dialog.findViewById(R.id.btn_dialog_decline);
        if (btnDecline != null) {
            btnDecline.setOnClickListener(v -> dialog.dismiss());
        }

        com.google.android.material.button.MaterialButton btnAccept = dialog.findViewById(R.id.btn_dialog_accept);
        if (btnAccept != null) {
            btnAccept.setOnClickListener(v -> {
                prefs.edit().putBoolean("eula_" + server.getId(), true).apply();
                dialog.dismiss();
                checkQueueAndStart();
            });
        }

        dialog.show();
    }



    /** the loading panel rises from the bottom over a soft scrim instead of taking over the screen. */
    private void showFullLoading() {
        if (layoutFullLoading == null) return;
        View panel = findViewById(R.id.full_loading_panel);
        View scrim = findViewById(R.id.full_loading_scrim);
        boolean wasVisible = layoutFullLoading.getVisibility() == View.VISIBLE;
        if (wasVisible) return;
        layoutFullLoading.animate().cancel();
        layoutFullLoading.setVisibility(View.VISIBLE);
        layoutFullLoading.setAlpha(1f);
        float d = getResources().getDisplayMetrics().density;
        if (panel != null) {
            panel.animate().cancel();
            int screenH = getResources().getDisplayMetrics().heightPixels;
            panel.setTranslationY(screenH);
            panel.post(() -> panel.animate()
                    .translationY(0f)
                    .setDuration(420L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .start());
            if (scrim != null) {
                scrim.animate().cancel();
                scrim.setAlpha(0f);
                scrim.animate().alpha(1f).setDuration(260L).start();
            }
        } else {
            // other detail layouts with the same overlay id still get a bottom slide
            layoutFullLoading.setTranslationY(140f * d);
            layoutFullLoading.setAlpha(0.55f);
            layoutFullLoading.animate().translationY(0f).alpha(1f)
                    .setDuration(320L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f))
                    .start();
        }
    }

    private void startServer() {
        if (!bound || svc == null) return;
        
        // tell the service to start it
        Intent i = new Intent(this, KodaServerService.class);
        i.setAction(KodaServerService.ACTION_START);
        i.putExtra(KodaServerService.EXTRA_ID, server.getId());
        startService(i);
        
        // and show the loading screen while it boots
        if (layoutFullLoading != null) {
            showFullLoading();
            if (bootSteps != null) bootSteps.reset();
        }
    }
    
    private void checkForUpdatesAsync() {
        if (!OnlineFeatures.available(this)) return;
        android.widget.Button btnUpdate = findViewById(R.id.btn_settings_update);
        if (btnUpdate == null) return;
        
        new Thread(() -> {
            boolean hasUpdates = false;
            
            // check the server software
            if (server.getType() == ServerInstance.Type.PAPER) {
                try {
                    // v3 API: the old api.papermc.io/v2 was sunset, it answers HTTP 410 now
                    String buildUrl = "https://fill.papermc.io/v3/projects/paper/versions/" + server.getVersion() + "/builds";
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(buildUrl).openConnection();
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("User-Agent", "KodaHosting/1.0 (contact@kodanetwork.eu)");
                    if (conn.getResponseCode() == 200) {
                        java.io.InputStream is = conn.getInputStream();
                        java.util.Scanner s = new java.util.Scanner(is).useDelimiter("\\A");
                        String result = s.hasNext() ? s.next() : "";
                        is.close();
                        
                        // v3 answers with a plain array, newest first (v2 had: {"builds":[...]})
                        org.json.JSONArray builds = new org.json.JSONArray(result);
                        if (builds.length() > 0) {
                            int latestBuildNum = builds.getJSONObject(0).getInt("id");
                            
                            // is that build already on disk
                            File serverJar = new File(server.getServerDir(), "paper-" + server.getVersion() + "-" + latestBuildNum + ".jar");
                            if (!serverJar.exists()) {
                                hasUpdates = true;
                            }
                        }
                    }
                } catch (Exception e) {}
            }
            
            // check the plugins
            if (!hasUpdates) {
                java.util.List<String> projectIds = new java.util.ArrayList<>(server.pluginVersions.keySet());
                for (String pid : projectIds) {
                    try {
                        String latestVersionId = eu.kodanetwork.mchost.util.ModrinthHelper.getLatestVersionIdSync(pid, server);
                        if (latestVersionId != null && !latestVersionId.equals(server.pluginVersions.get(pid))) {
                            hasUpdates = true;
                            break;
                        }
                    } catch (Exception e) {}
                }
            }
            
            if (hasUpdates) {
                runOnUiThread(() -> {
                    btnUpdate.setText(getString(R.string.sd_updates_available));
                    btnUpdate.setTextColor(0xFF00E676);
                    
                    android.view.View btnDashUpdate = findViewById(R.id.btn_dashboard_update);
                    if (btnDashUpdate != null) {
                        btnDashUpdate.setVisibility(View.VISIBLE);
                        btnDashUpdate.setOnClickListener(v -> {
                            android.content.Intent intent = new android.content.Intent(ServerDetailActivity.this, UpdateServerActivity.class);
                            intent.putExtra("SERVER_ID", server.getId());
                            startActivity(intent);
                        });
                    }
                });
            } else {
                runOnUiThread(() -> {
                    btnUpdate.setText(getString(R.string.sd_check_updates));
                    btnUpdate.setTextColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFF333333 : 0xFFDDDDDD);
                    
                    android.view.View btnDashUpdate = findViewById(R.id.btn_dashboard_update);
                    if (btnDashUpdate != null) {
                        btnDashUpdate.setVisibility(View.GONE);
                    }
                });
            }
        }).start();
    }

    public static int MAX_GLOBAL_SERVERS = 250;
    private boolean isWaitingInQueue = false;

    private void checkQueueAndStart() {
        if (server.state == ServerInstance.State.ONLINE || server.state == ServerInstance.State.SETTING_UP) {
            return;
        }
        if (!OnlineFeatures.available(this)) {
            isWaitingInQueue = false;
            autoStartAll();
            return;
        }
        isWaitingInQueue = true;
        if (layoutFullLoading != null) {
            showFullLoading();
            if (tvFullLoadingMsg != null) tvFullLoadingMsg.setText(getString(R.string.queue_checking));
        }

        io.execute(() -> {
            try {
                okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                        // bounds the WHOLE call incl. DNS/TLS, without this a hung
                        // lookup blocks the single-thread io executor forever and every
                        // later START tap silently queues behind it
                        .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                        .build();

                // global server count; since the security fix it comes through the RPC
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_get_global_server_count")
                        .post(okhttp3.RequestBody.create("{}", okhttp3.MediaType.parse("application/json")))
                        .header("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                        .header("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                        .build();

                try (okhttp3.Response res = client.newCall(req).execute()) {
                    int count = 0;
                    if (res.isSuccessful() && res.body() != null) {
                        count = Integer.parseInt(res.body().string().trim());
                    }
                    
                    final int currentCount = count;
                    runOnUiThread(() -> {
                        if (!isWaitingInQueue) return;
                        if (currentCount >= MAX_GLOBAL_SERVERS) {
                            if (tvFullLoadingMsg != null) {
                                tvFullLoadingMsg.setText(getString(R.string.queue_waiting, currentCount, MAX_GLOBAL_SERVERS));
                            }
                            h.postDelayed(() -> { if (isWaitingInQueue) checkQueueAndStart(); }, 15000);
                        } else {
                            isWaitingInQueue = false;
                            autoStartAll();
                        }
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isWaitingInQueue) return;
                    isWaitingInQueue = false;
                    autoStartAll(); // no answer from the count check, just start
                });
            }
        });
    }

    private void autoStartAll() {
        if (btnStart != null) btnStart.setEnabled(false);
        // RAM / ultra checks run before any state is persisted, so a refused start
        // never leaves the server stuck in SETTING_UP
        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkRamForStart(this, server)) {
            if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
            if (btnStart != null) btnStart.setEnabled(true);
            server.state = ServerInstance.State.OFFLINE;
            repo.update(server);
            updateDash();
            return;
        }
        if (server.state == ServerInstance.State.OFFLINE || server.state == ServerInstance.State.SETTING_UP) {
            if (layoutFullLoading != null) {
                showFullLoading();
                if (tvFullLoadingMsg != null) tvFullLoadingMsg.setText(getString(R.string.sd_auto_setup_running));
            }
            server.state = ServerInstance.State.SETTING_UP;
            repo.update(server);
        }
        io.execute(() -> {
            StartOrchestrator orchestrator = new StartOrchestrator(this, new StartOrchestrator.Callback() {
                @Override
                public void onStep(StartOrchestrator.Step step, String message) {
                    runOnUiThread(() -> {
                        switch (step) {
                            case PREPARE:
                            case JAVA_DOWNLOAD:
                            case JAVA_INSTALL:
                                if (tvFullLoadingMsg != null) tvFullLoadingMsg.setText(message);
                                break;
                            case DNS_LINK:
                            case READY:
                                tvDomainStatus.setText("Domain: " + message);
                                break;
                        }
                    });
                }

                @Override
                public void onError(StartOrchestrator.Step step, String message) {
                    runOnUiThread(() -> {
                        String error = "Error [" + step.name() + "]: " + message;
                        tvDomainStatus.setText(error);
                        Toast.makeText(ServerDetailActivity.this, error, Toast.LENGTH_LONG).show();
                    });
                }

                @Override
                public void requestServerStartIntent() {
                    runOnUiThread(() -> {
                        if (eu.kodanetwork.mchost.security.PraetorSystem.checkRamForStart(ServerDetailActivity.this, server)) {
                            server.state = ServerInstance.State.STARTING;
                            eu.kodanetwork.mchost.model.ServerRepo.get(ServerDetailActivity.this).update(server);
                            sendAction(KodaServerService.ACTION_START);
                        } else {
                            // refused by the warning sheet: clear the pending setup state
                            server.state = ServerInstance.State.OFFLINE;
                            eu.kodanetwork.mchost.model.ServerRepo.get(ServerDetailActivity.this).update(server);
                            if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
                            if (btnStart != null) btnStart.setEnabled(true);
                            updateDash();
                        }
                    });
                }
            });
            try {
                orchestrator.run(server, "");
            } catch (Exception e) {
                runOnUiThread(() -> tvDomainStatus.setText("Domain error: " + e.getMessage()));
            }
        });
    }
    private void sendAction(String action) {
        if (server == null) return;
        android.content.Intent i = new android.content.Intent(this, eu.kodanetwork.mchost.service.KodaServerService.class);
        i.setAction(action);
        i.putExtra(eu.kodanetwork.mchost.service.KodaServerService.EXTRA_ID, server.getId());
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void handleDnsOccupied() {
        final com.google.android.material.bottomsheet.BottomSheetDialog dialog =
                inflateSheet(R.layout.dialog_join_address, true);

        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
        android.widget.TextView tvTitle = dialog.findViewById(R.id.tv_dialog_title);
        if (tvTitle != null) {
            tvTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        }

        ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_subtitle)).setText(R.string.praetor_subtitle_dns_conflict);
        ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_message)).setText(R.string.praetor_message_dns_conflict);

        android.widget.EditText input = dialog.findViewById(R.id.et_dialog_input);
        input.setHint(R.string.praetor_hint_change_domain);

        // no domain switch on this screen, so hide the toggle and keep the suffix static
        android.view.View domainToggle = dialog.findViewById(R.id.container_join_domain);
        if (domainToggle != null) domainToggle.setVisibility(android.view.View.GONE);
        android.widget.TextView suffix = dialog.findViewById(R.id.tv_dialog_suffix);
        if (suffix != null) suffix.setText("." + server.getBaseDomain());

        final android.widget.TextView[] stepIcons = {
                dialog.findViewById(R.id.step_icon_1), dialog.findViewById(R.id.step_icon_2),
                dialog.findViewById(R.id.step_icon_3), dialog.findViewById(R.id.step_icon_4)};
        final android.widget.TextView[] stepTexts = {
                dialog.findViewById(R.id.step_text_1), dialog.findViewById(R.id.step_text_2),
                dialog.findViewById(R.id.step_text_3), dialog.findViewById(R.id.step_text_4)};
        final android.view.View inputPhase = dialog.findViewById(R.id.layout_join_input_phase);
        final android.view.View stepsPhase = dialog.findViewById(R.id.layout_join_steps_phase);
        final com.google.android.material.button.MaterialButton btnConfirm = dialog.findViewById(R.id.btn_dialog_confirm);
        final com.google.android.material.button.MaterialButton btnCancel = dialog.findViewById(R.id.btn_dialog_cancel);

        // steps: 1) DB sync of the new host, 2) wake the server, 3) done
        stepTexts[0].setText(getString(R.string.join_step_db));
        stepTexts[1].setText(getString(R.string.sd_toast_server_woken));
        stepTexts[2].setText(getString(R.string.join_step_done));
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            stepIcons[idx].setText("•");
            stepIcons[idx].setTextColor(0xFF555566);
            stepTexts[idx].setTextColor(0xFF555566);
        }

        btnCancel.setOnClickListener(view -> dialog.dismiss());
        btnConfirm.setOnClickListener(view -> {
            String newSubdomain = input.getText().toString().trim().toLowerCase();
            if (!newSubdomain.matches("^[a-z0-9-]+$") || newSubdomain.length() < 3) {
                android.widget.Toast.makeText(this, getString(R.string.sd_toast_invalid_address), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            String oldSubdomain = server.getSubdomain();
            inputPhase.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                inputPhase.setVisibility(android.view.View.GONE);
                stepsPhase.setAlpha(0f);
                stepsPhase.setVisibility(android.view.View.VISIBLE);
                stepsPhase.animate().alpha(1f).setDuration(200).start();
            }).start();
            btnConfirm.setVisibility(android.view.View.GONE);
            btnCancel.setEnabled(false);

            new Thread(() -> {
                boolean dbPatched = false;
                try {
                    stepIcons[0].post(() -> { stepIcons[0].setTextColor(0xFFFF6B00); stepTexts[0].setTextColor(0xFFF0F0F0); });
                    dbPatched = patchServerHostInSupabase(oldSubdomain, newSubdomain, server.getBaseDomain());
                    if (!dbPatched) throw new IllegalStateException("DB sync failed");
                    stepIcons[0].post(() -> { stepIcons[0].setText("✓"); stepIcons[0].setTextColor(0xFF00E676); });

                    server.setSubdomain(newSubdomain);
                    server.setDomainLink(newSubdomain + "." + server.getBaseDomain());
                    repo.update(server);

                    stepIcons[1].post(() -> { stepIcons[1].setTextColor(0xFFFF6B00); stepTexts[1].setTextColor(0xFFF0F0F0); });
                    eu.kodanetwork.mchost.utils.HibernationManager.wakeUpServer(this, server, repo);
                    stepIcons[1].post(() -> { stepIcons[1].setText("✓"); stepIcons[1].setTextColor(0xFF00E676); });

                    stepIcons[2].post(() -> { stepIcons[2].setText("✓"); stepIcons[2].setTextColor(0xFF00E676); stepTexts[2].setTextColor(0xFFF0F0F0); });
                    runOnUiThread(() -> {
                        updateDash();
                        android.widget.Toast.makeText(this, getString(R.string.sd_toast_server_woken), android.widget.Toast.LENGTH_SHORT).show();
                    });
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(dialog::dismiss, 700);
                } catch (Exception ex) {
                    int failedIdx = dbPatched ? 1 : 0;
                    final int fi = failedIdx;
                    stepIcons[fi].post(() -> { stepIcons[fi].setText("✗"); stepIcons[fi].setTextColor(0xFFFF3344); stepTexts[fi].setTextColor(0xFFFF3344); });
                    if (dbPatched) {
                        stepTexts[fi].post(() -> stepTexts[fi].setText(getString(R.string.join_rollback)));
                        try { patchServerHostInSupabase(newSubdomain, oldSubdomain, server.getBaseDomain()); } catch (Exception ignored) {}
                    }
                    String msg = ex.getMessage() == null ? "unknown" : ex.getMessage();
                    stepTexts[fi].post(() -> stepTexts[fi].setText(getString(R.string.join_failed_rolled_back, 0, msg)));
                    runOnUiThread(() -> btnCancel.setEnabled(true));
                }
            }).start();
        });
        dialog.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, dialog);
    }

    private Runnable autoCloseRunnable;

    private void updateDash() {
        maybeOfferDomainSwitch();
        if (ultraCard != null) updateUltraStatus(ultraCard);
        ServerInstance.State st = server.state;
        boolean bannedNow = isServerBannedCached();
        String label;
        int col;
        switch (st) {
            case ONLINE:     label = getString(R.string.status_online);     col = 0xFF69781D; break;
            case STARTING:   label = getString(R.string.status_starting) + "…";  col = 0xFFFFCC00; break;
            case STOPPING:   label = getString(R.string.status_stopping) + "…";  col = 0xFFFF8800;
                if (tvBadge != null) {
                    tvBadge.animate().alpha(0.3f).setDuration(400).withEndAction(() ->
                        tvBadge.animate().alpha(1f).setDuration(400).start()
                    ).start();
                }
                break;
            case CRASHED:    label = getString(R.string.status_crashed);    col = 0xFFFF4444; break;
            case INSTALLING: label = "Loading…";   col = 0xFF44AAFF; break;
            case SETTING_UP: label = "Setting up…";col = 0xFFB388FF;
                if (tvBadge != null) {
                    tvBadge.animate().alpha(0.3f).setDuration(400).withEndAction(() ->
                        tvBadge.animate().alpha(1f).setDuration(400).start()
                    ).start();
                }
                break;
            case RESTARTING: label = "Restarting…";col = 0xFFFF8800;
                if (tvBadge != null) {
                    tvBadge.animate().alpha(0.3f).setDuration(400).withEndAction(() ->
                        tvBadge.animate().alpha(1f).setDuration(400).start()
                    ).start();
                }
                break;
            case HIBERNATED: label = getString(R.string.status_hibernated); col = 0xFF44AAFF; break;
            default:         label = getString(R.string.status_offline);    col = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFF555566 : 0xFF888888; break;
        }

        if (server.isUpdating()) {
            label = "Updating…";
            col = 0xFF00E676;
        }
        // the ban beats every other state, that is the one thing the user must see
        if (bannedNow) {
            label = getString(R.string.status_banned);
            col = 0xFFFF3333;
        }
        if (tvBadge != null) {
            tvBadge.setText(label);
            tvBadge.setTextColor(col);
        }
        int playerCount = server.onlinePlayerNames != null ? server.onlinePlayerNames.size() : server.onlinePlayers;
        if (tvPlayers != null) tvPlayers.setText(getString(R.string.players_count_format, playerCount, server.getMaxPlayers()));
        updateSleekDash(st, label, col, playerCount);

        boolean running = server.isRunning();
        boolean restarting = st == ServerInstance.State.RESTARTING;
        boolean settingUp = st == ServerInstance.State.SETTING_UP;
        boolean hibernated = st == ServerInstance.State.HIBERNATED;
        
        View cardControls = findViewById(R.id.card_controls);
        View tabLayout = findViewById(R.id.tabs);
        View btnWakeUpDash = findViewById(R.id.btn_wake_up_dash);
        View btnChangeDns = findViewById(R.id.btn_change_dns_hibernated);
        
        if (hibernated) {
            if (cardControls != null) cardControls.setVisibility(View.GONE);
            if (tabLayout != null) tabLayout.setVisibility(View.GONE);
            if (btnWakeUpDash != null) btnWakeUpDash.setVisibility(View.VISIBLE);
            if (btnChangeDns != null) {
                btnChangeDns.setVisibility(View.VISIBLE);
                btnChangeDns.setOnClickListener(v -> {
                    if (!OnlineFeatures.available(this)) return;
                    
                    long lastChange = eu.kodanetwork.mchost.App.getPrefs(this).getLong("last_join_change_" + server.getId(), 0);
                    if (System.currentTimeMillis() - lastChange < 24 * 60 * 60 * 1000L) {
                        android.widget.Toast.makeText(this, getString(R.string.sd_toast_subdomain_limit), android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    
                    android.app.Dialog dialog = new android.app.Dialog(this);
                    dialog.setContentView(R.layout.dialog_praetor_input);
        eu.kodanetwork.mchost.util.DialogLandFix.apply(dialog);
                    dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                    dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                    
                    ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_title)).setText(getString(R.string.sd_join_address));
                    ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_subtitle)).setText(getString(R.string.sd_change_subdomain));
                    ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_message)).setText(getString(R.string.sd_change_subdomain_hint));
                    
                    android.widget.EditText input = dialog.findViewById(R.id.et_dialog_input);
                    input.setHint("Neuer Name (z.B. meincoolerserver)");
                    input.setText(server.getSubdomain());
                    
                    android.view.View suffix = dialog.findViewById(R.id.tv_dialog_suffix);
                    if (suffix != null) suffix.setVisibility(android.view.View.VISIBLE);
                    
                    dialog.findViewById(R.id.btn_dialog_cancel).setOnClickListener(view -> dialog.dismiss());
                    dialog.findViewById(R.id.btn_dialog_confirm).setOnClickListener(view -> {
                        String newSubdomain = input.getText().toString().trim().toLowerCase();
                        if (newSubdomain.matches("^[a-z0-9-]+$") && newSubdomain.length() >= 3) {
                            server.setSubdomain(newSubdomain);
                            server.setDomainLink(""); // clear it, the subdomain takes over again
                            repo.update(server);
                            updateJoinAddressDisplay();
                            eu.kodanetwork.mchost.App.getPrefs(this).edit().putLong("last_join_change_" + server.getId(), System.currentTimeMillis()).apply();
                            android.widget.Toast.makeText(this, getString(R.string.sd_toast_subdomain_updated_next_boot), android.widget.Toast.LENGTH_LONG).show();
                            dialog.dismiss();
                        } else {
                            android.widget.Toast.makeText(this, getString(R.string.sd_toast_invalid_address), android.widget.Toast.LENGTH_SHORT).show();
                        }
                    });
                    dialog.show();
                });
            }
        } else {
            if (cardControls != null) cardControls.setVisibility(View.VISIBLE);
            // in console fullscreen the tab strip stays hidden; this runs on every state refresh
            if (tabLayout != null && !consoleFullscreen) tabLayout.setVisibility(View.VISIBLE);
            if (btnWakeUpDash != null) btnWakeUpDash.setVisibility(View.GONE);
            if (btnChangeDns != null) btnChangeDns.setVisibility(View.GONE);
        }

        // a banned server keeps the ban screen on every refresh: tab strip, controls
        // and wake buttons stay away and the overlay stays on top
        if (bannedNow) {
            if (cardControls != null) cardControls.setVisibility(View.GONE);
            if (tabLayout != null) tabLayout.setVisibility(View.GONE);
            if (btnWakeUpDash != null) btnWakeUpDash.setVisibility(View.GONE);
            if (btnChangeDns != null) btnChangeDns.setVisibility(View.GONE);
            if (!bannedOverlayShown) showBannedOverlay(banReasonForUi());
        } else if (bannedOverlayShown) {
            hideBannedOverlay();
        }
        
        boolean updating = server.isUpdating();
        boolean stopping = st == ServerInstance.State.STOPPING;
        boolean startEnabled = !running && !stopping && st != ServerInstance.State.INSTALLING && !restarting && !settingUp && !hibernated && !updating;
        boolean stopEnabled = running && !updating;
        boolean restartEnabled = running && !stopping && !updating;
        if (btnStart != null) btnStart.setEnabled(startEnabled);
        if (btnStop != null) btnStop.setEnabled(stopEnabled);
        if (btnRestart != null) btnRestart.setEnabled(restartEnabled);
        if (btnKill != null) btnKill.setEnabled((running || restarting) && !updating);
        bindDashboardPillButtons(st, updating, startEnabled, stopEnabled, restartEnabled);
        
        android.widget.TextView tvHibernateTitle = findViewById(R.id.tv_hibernate_title);
        if (tvHibernateTitle != null) {
            tvHibernateTitle.setText(hibernated ? getString(R.string.wake_up) : getString(R.string.hibernate));
        }
        // the little dot in the header
        if (dot != null) {
            int dotDrw;
            switch (st) {
                case ONLINE:   dotDrw = R.drawable.dot_online;  break;
                case STARTING:
                case STOPPING:
                case SETTING_UP:
                case INSTALLING: dotDrw = R.drawable.dot_warn; break;
                case CRASHED:  dotDrw = R.drawable.dot_err;    break;
                default:       dotDrw = R.drawable.dot_offline; break;
            }
            if (bannedNow) dotDrw = R.drawable.dot_err;
            dot.setBackgroundResource(dotDrw);
        }

        // server died while we sit on the Console tab (1)? kick back to Dashboard (0)
        if (st == ServerInstance.State.OFFLINE || st == ServerInstance.State.CRASHED) {
            if (tabs != null && tabs.getSelectedTabPosition() == 1) {
                tabs.selectTab(tabs.getTabAt(0));
            }
        }
        
        if (st == ServerInstance.State.CRASHED || (st == ServerInstance.State.OFFLINE && !server.isAutoSetup())) {
            if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
        }

        updateCrashBanner(st);
    }

    /** same website pill motion for the classic dashboard: stateList bounce + spinner. */
    private void bindDashboardPillButtons(ServerInstance.State st, boolean updating,
                                          boolean startEnabled, boolean stopEnabled, boolean restartEnabled) {
        if (btnStart == null || startSpin == null) return;
        boolean starting = st == ServerInstance.State.STARTING
                || st == ServerInstance.State.INSTALLING
                || st == ServerInstance.State.SETTING_UP;
        boolean restarting = st == ServerInstance.State.RESTARTING;
        boolean stopping = st == ServerInstance.State.STOPPING;
        btnStart.setText(getString(st == ServerInstance.State.HIBERNATED ? R.string.wake_up : R.string.start));
        if (btnStop != null) btnStop.setText(getString(R.string.stop));
        if (btnRestart != null) btnRestart.setText(getString(R.string.restart));

        setDashPillEnabled(btnStart, startEnabled);
        setDashPillEnabled(btnStop, stopEnabled);
        setDashPillEnabled(btnRestart, restartEnabled);

        setDashLoading(btnStart, startSpin, starting, 0xFFFFFFFF);
        setDashLoading(btnStop, stopSpin, stopping, 0xFFF87171);
        setDashLoading(btnRestart, restartSpin, restarting, 0xFFA1A1AA);
    }

    private void setDashPillEnabled(TextView label, boolean enabled) {
        if (label == null) return;
        label.setEnabled(enabled);
        label.setAlpha(enabled ? 1f : 0.45f);
    }

    private void setDashLoading(TextView label, android.widget.ProgressBar spinner,
                                boolean loading, int normalColor) {
        if (label == null) return;
        label.setTextColor(loading ? 0x00000000 : normalColor);
        if (spinner != null) spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private void updateCrashBanner(ServerInstance.State st) {
        android.widget.FrameLayout bannerContainer = findViewById(R.id.layout_crash_banner);
        if (bannerContainer == null) return;

        if (st != ServerInstance.State.CRASHED) {
            bannerContainer.setVisibility(View.GONE);
            bannerContainer.removeAllViews();
            return;
        }

        if (bannerContainer.getChildCount() > 0) {
            bannerContainer.setVisibility(View.VISIBLE);
            return;
        }

        // build the crash banner in code, it only exists after a crash
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(dp(16), dp(16), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        bg.setCornerRadius(getResources().getDimension(R.dimen.koda_corner_radius));
        bg.setColor(0xFF201015);
        bg.setStroke(dp(1), 0xFF4A1520);
        banner.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(16), 0, dp(16), dp(16));
        banner.setLayoutParams(params);

        TextView title = new TextView(this);
        title.setText("⚠  " + getString(R.string.crash_title));
        title.setTextColor(0xFFFF4444);
        title.setTextSize(14f);
        title.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda));
        title.setPadding(0, 0, 0, dp(8));
        banner.addView(title);

        TextView desc = new TextView(this);
        desc.setText(server.crashReason != null ? server.crashReason : getString(R.string.crash_reason_unknown, server.crashExitCode));
        desc.setTextColor(0xFFF0F0F0);
        desc.setTextSize(12f);
        desc.setPadding(0, 0, 0, dp(12));
        banner.addView(desc);

        LinearLayout btnLayout = new LinearLayout(this);
        btnLayout.setOrientation(LinearLayout.HORIZONTAL);
        btnLayout.setGravity(android.view.Gravity.END);
        
        com.google.android.material.button.MaterialButton btnDetails = eu.kodanetwork.mchost.util.KodaButtons.dark(this, "DETAILS");
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        btnParams.setMargins(0, 0, dp(8), 0);
        btnDetails.setLayoutParams(btnParams);
        btnDetails.setTextSize(11f);
        btnDetails.setOnClickListener(v -> {
            Intent alertIntent = new Intent(this, CrashAlertActivity.class);
            alertIntent.putExtra("id", server.getId());
            alertIntent.putExtra("name", server.getName());
            alertIntent.putExtra("crashReason", server.crashReason);
            alertIntent.putExtra("crashCategory", server.crashCategory);
            alertIntent.putExtra("crashFix", server.crashFix);
            alertIntent.putExtra("crashFixAction", server.crashFixAction);
            alertIntent.putExtra("crashStackTrace", server.crashStackTrace);
            alertIntent.putExtra("crashExitCode", server.crashExitCode);
            alertIntent.putExtra("serverType", server.getType() != null ? server.getType().name() : "PAPER");
            alertIntent.putExtra("serverVersion", server.getVersion());
            alertIntent.putExtra("serverRam", server.getRamMB());
            alertIntent.putExtra("serverPort", server.getPort());
            alertIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(alertIntent);
        });
        btnLayout.addView(btnDetails);

        if (server.crashFixAction != null) {
            com.google.android.material.button.MaterialButton btnFix = eu.kodanetwork.mchost.util.KodaButtons.primary(this, "FIX");
            btnFix.setLayoutParams(new LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
            btnFix.setTextSize(11f);
            if (server.crashFixAction.startsWith("REDOWNLOAD")) OnlineFeatures.onlyOnline(btnFix);
            btnFix.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.CrashFixer.FixResult result = eu.kodanetwork.mchost.util.CrashFixer.executeFix(this, server, server.crashFixAction);
                if (result.success) {
                    Toast.makeText(this, getString(R.string.crash_fix_success, result.message), Toast.LENGTH_LONG).show();
                    bannerContainer.setVisibility(View.GONE);
                } else {
                    Toast.makeText(this, getString(R.string.crash_fix_failed, result.message), Toast.LENGTH_LONG).show();
                }
            });
            btnLayout.addView(btnFix);
        }
        
        
        // ASK AI: only starts the analysis after the user consented
        com.google.android.material.button.MaterialButton btnAskAi = eu.kodanetwork.mchost.util.KodaButtons.primary(this, getString(R.string.ai_ask_button));
        btnAskAi.setTextSize(11f);
        OnlineFeatures.onlyOnline(btnAskAi);
        btnAskAi.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            requestAiAnalysis();
        });
        btnLayout.addView(btnAskAi, new LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        banner.addView(btnLayout);
        bannerContainer.addView(banner);
        bannerContainer.setVisibility(View.VISIBLE);
    }

    private int dp(int dp) {
        return (int)(dp * getResources().getDisplayMetrics().density);
    }

    // ── Console ───────────────────────────────────────────────────────────────

    /**
     * console scrolling: the log follows the newest line by default. scrolling up turns that off
     * and shows the round button that jumps back down.
     */
    private void setupConsoleScroll() {
        consoleAutoScroll = server == null || server.isConsoleAutoScroll();
        if (scrollLog != null) {
            scrollLog.setOnScrollChangeListener((view, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                if (consoleScrollByApp) return;
                boolean atBottom = !view.canScrollVertically(1);
                if (atBottom && !consoleAutoScroll) {
                    consoleAutoScroll = true;
                    updateScrollButton();
                } else if (!atBottom && consoleAutoScroll) {
                    consoleAutoScroll = false;
                    updateScrollButton();
                }
            });
        }
        android.view.View scrollButton = findViewById(R.id.btn_console_scroll_bottom);
        if (scrollButton != null) {
            scrollButton.setOnClickListener(v -> {
                consoleAutoScroll = true;
                if (server != null) {
                    server.setConsoleAutoScroll(true);
                    eu.kodanetwork.mchost.model.ServerRepo.get(this).update(server);
                }
                updateScrollButton();
                scrollConsoleToBottom();
            });
        }
        updateScrollButton();
    }

    /**
     * console fullscreen: hides every sibling of the console panel (top bar, tabs,
     * the other panels, extension pages) and the system bars, so only the log and the
     * input line remain. the console's own tools keep the button that leaves the mode.
     */
    private void setConsoleFullscreen(boolean on) {
        if (pConsole == null || !(pConsole.getParent() instanceof android.view.ViewGroup)) return;
        if (on == consoleFullscreen) return;
        consoleFullscreen = on;
        float d = getResources().getDisplayMetrics().density;
        View inputRow = findViewById(R.id.console_input_row);
        if (on) {
            consoleFullscreenPanelPad = pConsole.getPaddingBottom();
            consoleFullscreenInputPad = -1;
            if (inputRow != null) {
                consoleFullscreenInputPad = inputRow.getPaddingBottom();
                inputRow.setPadding(inputRow.getPaddingLeft(), inputRow.getPaddingTop(),
                        inputRow.getPaddingRight(), (int) (10 * d));
            }
            // the bars are gone, so the console no longer needs their inset
            pConsole.setPadding(pConsole.getPaddingLeft(), pConsole.getPaddingTop(),
                    pConsole.getPaddingRight(), 0);
            hideConsoleChrome(true);
            // the tools stay reachable in fullscreen, just as icons at the side
            applyConsoleToolsCompact(true);
            showConsoleTools();
        } else {
            applyConsoleToolsCompact(false);
            restoreConsoleTools();
            for (java.util.Map.Entry<View, Integer> e : consoleFullscreenHidden.entrySet()) {
                final View v = e.getKey();
                v.animate().cancel();
                v.setVisibility(e.getValue());
                if (e.getValue() != View.GONE) {
                    v.setAlpha(0f);
                    v.setTranslationY(-24 * d);
                    v.animate().alpha(1f).translationY(0f).setDuration(200).start();
                }
            }
            consoleFullscreenHidden.clear();
            if (inputRow != null && consoleFullscreenInputPad >= 0) {
                inputRow.setPadding(inputRow.getPaddingLeft(), inputRow.getPaddingTop(),
                        inputRow.getPaddingRight(), consoleFullscreenInputPad);
            }
            pConsole.setPadding(pConsole.getPaddingLeft(), pConsole.getPaddingTop(),
                    pConsole.getPaddingRight(), consoleFullscreenPanelPad);
            // the snapshot may be older than the last tab change, so rebuild the visible state.
            if (tabs != null) showTab(Math.max(0, tabs.getSelectedTabPosition()));
        }
        applyConsoleSystemBars(on);
        updateConsoleFullscreenIcon();
    }

    /**
     * hides every sibling of the console panel (top bar, tab strip, the other panels,
     * extension pages). idempotent on purpose: the log and the one second ticker keep
     * calling it while fullscreen is on, so nothing that pops up again stays on screen.
     */
    private void hideConsoleChrome(boolean animated) {
        if (pConsole == null || !(pConsole.getParent() instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup parent = (android.view.ViewGroup) pConsole.getParent();
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < parent.getChildCount(); i++) {
            final View child = parent.getChildAt(i);
            if (child == pConsole || child.getVisibility() == View.GONE) continue;
            if (!consoleFullscreenHidden.containsKey(child)) {
                consoleFullscreenHidden.put(child, child.getVisibility());
            }
            child.animate().cancel();
            if (animated) {
                // slide the chrome up and fade it out instead of cutting it off
                child.animate().alpha(0f).translationY(-28 * d).setDuration(170)
                        .withEndAction(() -> {
                            child.setVisibility(View.GONE);
                            child.setAlpha(1f);
                            child.setTranslationY(0f);
                        }).start();
            } else {
                child.setVisibility(View.GONE);
            }
        }
        pConsole.setVisibility(View.VISIBLE);
    }

    /** slides the tool buttons in from the side when the mode starts. */
    private void showConsoleTools() {
        final View row = findViewById(R.id.console_tool_row);
        if (row == null) return;
        row.animate().cancel();
        row.setTranslationX(consoleToolOffset(row));
        row.setAlpha(0f);
        row.setVisibility(View.VISIBLE);
        row.animate().translationX(0f).alpha(1f).setDuration(220).start();
    }

    /** puts the tools back where they belong when the mode ends. */
    private void restoreConsoleTools() {
        View row = findViewById(R.id.console_tool_row);
        if (row == null) return;
        row.animate().cancel();
        row.setTranslationX(0f);
        row.setAlpha(1f);
        row.setVisibility(View.VISIBLE);
    }

    /**
     * in fullscreen the three tools shrink to icon-only buttons at the side, so they
     * take almost no room from the log while staying reachable.
     */
    private void applyConsoleToolsCompact(boolean compact) {
        float d = getResources().getDisplayMetrics().density;
        int small = (int) (44 * d);
        View[] buttons = { findViewById(R.id.btn_copy_log), findViewById(R.id.btn_clear) };
        for (int i = 0; i < buttons.length; i++) {
            View v = buttons[i];
            if (!(v instanceof com.google.android.material.button.MaterialButton)) continue;
            com.google.android.material.button.MaterialButton b =
                    (com.google.android.material.button.MaterialButton) v;
            boolean copyButton = b.getId() == R.id.btn_copy_log;
            int[] store = copyButton ? consoleCopyPaddings : consoleClearPaddings;
            android.view.ViewGroup.LayoutParams lp = b.getLayoutParams();
            if (compact) {
                if (store == null) {
                    // remember the normal padding once, MaterialButton recalculates its own on text changes
                    store = new int[]{ b.getPaddingLeft(), b.getPaddingTop(),
                                       b.getPaddingRight(), b.getPaddingBottom() };
                    if (copyButton) consoleCopyPaddings = store; else consoleClearPaddings = store;
                }
                b.setText("");
                b.setContentDescription(getString(copyButton ? R.string.copy_log : R.string.clear));
                lp.width = small;
                b.setLayoutParams(lp);
                b.setPadding((int) (10 * d), store[1], 0, store[3]);
            } else {
                b.setText(copyButton ? R.string.copy_log : R.string.clear);
                b.setContentDescription(null);
                lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                b.setLayoutParams(lp);
                if (store != null) b.setPadding(store[0], store[1], store[2], store[3]);
            }
        }
    }

    private float consoleToolOffset(View row) {
        float d = getResources().getDisplayMetrics().density;
        int w = row.getWidth();
        return (w > 0 ? w : (int) (210 * d)) + 24 * d;
    }

    /** hides or restores the status and navigation bars while the console owns the screen. */
    private void applyConsoleSystemBars(boolean immersive) {
        try {
            androidx.core.view.WindowInsetsControllerCompat c =
                    androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            if (immersive) {
                c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars());
                c.setSystemBarsBehavior(
                        androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            }
        } catch (Throwable ignored) { }
    }

    private void updateConsoleFullscreenIcon() {
        View btn = findViewById(R.id.btn_console_fullscreen);
        if (btn == null) return;
        int icon = consoleFullscreen ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen;
        int desc  = consoleFullscreen ? R.string.console_fullscreen_exit : R.string.console_fullscreen;
        if (btn instanceof android.widget.ImageButton) {
            ((android.widget.ImageButton) btn).setImageResource(icon);
        } else if (btn instanceof com.google.android.material.button.MaterialButton) {
            ((com.google.android.material.button.MaterialButton) btn).setIconResource(icon);
        }
        btn.setContentDescription(getString(desc));
    }

    @Override
    public void onBackPressed() {
        // back leaves fullscreen first instead of the screen, so the console keeps its place
        if (consoleFullscreen) {
            setConsoleFullscreen(false);
            return;
        }
        super.onBackPressed();
    }

    private void setupConsole() {
        View btnSend  = findViewById(R.id.btn_send);
        View btnClear = findViewById(R.id.btn_clear);
        View btnCopy  = findViewById(R.id.btn_copy_log);
        boolean sleek = eu.kodanetwork.mchost.util.SleekThemeHelper.isSleekEnabled(this);
        if (btnSend != null) {
            if (sleek) {
                // sleek wants its own press feedback, not the ripple
                eu.kodanetwork.mchost.util.SleekTouch.apply(btnSend, this::sendCmd, 40);
            } else {
                btnSend.setOnClickListener(v -> sendCmd());
            }
        }
        if (btnClear != null) btnClear.setOnClickListener(v -> { if (tvLog != null) tvLog.setText(""); });
        View btnFullscreen = findViewById(R.id.btn_console_fullscreen);
        if (btnFullscreen != null) {
            btnFullscreen.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                setConsoleFullscreen(!consoleFullscreen);
            });
        }
        if (btnCopy != null) btnCopy.setOnClickListener(v -> {
            if (tvLog == null) return;
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                android.content.ClipData clip = android.content.ClipData.newPlainText("Server Log", tvLog.getText().toString());
                clipboard.setPrimaryClip(clip);
            Toast.makeText(this, getString(R.string.sd_toast_log_copied), Toast.LENGTH_SHORT).show();
        });
        if (etCmd != null) etCmd.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_SEND ||
                    (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                sendCmd(); return true;
            }
            return false;
        });
        setupConsoleCompletion();

        java.util.List<String> cmds = new java.util.ArrayList<>(java.util.Arrays.asList(
            "/stop", "/help", "/list", "/tps", "/say", "/time set day", "/weather clear", "/op"
        ));
        // extra quick commands from extensions (contributes.ui.console_chips)
        cmds.addAll(eu.kodanetwork.mchost.extension.ExtensionUiTweaks.consoleChips(this));
        for (String c : cmds) {
            Chip chip = new Chip(this);
            chip.setText(c);
            if (c.equals("/stop")) {
                chip.setTextColor(0xFFFF5252);
                chip.setChipStrokeColor(android.content.res.ColorStateList.valueOf(0xFFFF5252));
            } else {
                boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
                chip.setTextColor(light ? 0xFF333333 : 0xFFF0F0F0);
                chip.setChipStrokeColor(android.content.res.ColorStateList.valueOf(light ? 0xFFCCCCCC : 0xFF8A8A9A));
            }
            chip.setChipStrokeWidth(3f);
            chip.setChipBackgroundColor(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
            chip.setOnClickListener(v -> etCmd.setText(c.replace("/", "")));
            if (layoutChips != null) {
                layoutChips.addView(chip);
            }
        }

        android.view.View btnModrinth = findViewById(R.id.btn_search_modrinth);
        if (btnModrinth != null) {
            btnModrinth.setOnClickListener(v -> showModrinthSearch());
        }
        
        android.view.View btnUpload = findViewById(R.id.btn_upload_resource_pack);
        if (btnUpload != null) {
            btnUpload.setOnClickListener(v -> {
                android.content.Intent w = new android.content.Intent(ServerDetailActivity.this, PraetorWarningActivity.class);
                w.putExtra("praetor_mode", "resource_pack_upload");
                startActivity(w);
            });
        }
        
        android.view.View btnRpClear = findViewById(R.id.btn_clear_resource_pack);
        if (btnRpClear != null) {
            btnRpClear.setOnClickListener(v -> {
                java.io.File propsFile = new java.io.File(server.getServerDir(), "server.properties");
                try {
                    java.util.List<String> linesProps = new java.util.ArrayList<>();
                    if (propsFile.exists()) {
                        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(propsFile))) {
                            String l; while ((l = br.readLine()) != null) {
                                if (!l.trim().startsWith("resource-pack=") && !l.trim().startsWith("resource-pack-sha1=")) {
                                    linesProps.add(l);
                                }
                            }
                        }
                    }
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(propsFile))) {
                        for (String l : linesProps) pw.println(l);
                    }
                    android.widget.TextView tvUrl = findViewById(R.id.tv_resource_pack_url);
                    if (tvUrl != null) tvUrl.setText("No resource pack active.");
                    android.widget.Toast.makeText(ServerDetailActivity.this, "Resource Pack cleared.", android.widget.Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {}
            });
        }
        
        com.google.android.material.switchmaterial.SwitchMaterial swRequire = findViewById(R.id.switch_require_resource_pack);
        if (swRequire != null) {
            swRequire.setOnCheckedChangeListener((btnView, isChecked) -> {
                java.io.File propsFile = new java.io.File(server.getServerDir(), "server.properties");
                try {
                    java.util.List<String> linesProps = new java.util.ArrayList<>();
                    boolean found = false;
                    if (propsFile.exists()) {
                        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(propsFile))) {
                            String l; while ((l = br.readLine()) != null) {
                                if (l.trim().startsWith("require-resource-pack=")) {
                                    linesProps.add("require-resource-pack=" + isChecked);
                                    found = true;
                                } else {
                                    linesProps.add(l);
                                }
                            }
                        }
                    }
                    if (!found) linesProps.add("require-resource-pack=" + isChecked);
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(propsFile))) {
                        for (String l : linesProps) pw.println(l);
                    }
                } catch (Exception ignored) {}
            });
            // current state on open
            java.io.File pF = new java.io.File(server.getServerDir(), "server.properties");
            if (pF.exists()) {
                try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(pF))) {
                    String l; while ((l = br.readLine()) != null) {
                        if (l.trim().startsWith("require-resource-pack=true")) swRequire.setChecked(true);
                    }
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * full command completion for the app console: KodaDash answers with the same brigadier
     * and command-map suggestions a PC console gets. the popup never takes focus, so typing
     * keeps working while it is open.
     */
    private void setupConsoleCompletion() {
        if (etCmd == null) return;
        consoleCompleter = new eu.kodanetwork.mchost.util.ConsoleCompleter();
        consoleCompletionAdapter = new ConsoleSuggestionAdapter();
        consoleCompletionAnchor = etCmd.getParent() instanceof android.view.View
                ? (android.view.View) etCmd.getParent() : etCmd;

        consoleCompletionPopup = new ListPopupWindow(this);
        consoleCompletionPopup.setAdapter(consoleCompletionAdapter);
        consoleCompletionPopup.setAnchorView(consoleCompletionAnchor);
        consoleCompletionPopup.setModal(false);
        consoleCompletionPopup.setInputMethodMode(ListPopupWindow.INPUT_METHOD_NOT_NEEDED);
        consoleCompletionPopup.setHeight(dp(280));
        consoleCompletionPopup.setVerticalOffset(-dp(12));
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
        // the list reads as one piece with the command field: same colour, same radius
        background.setColor(light ? 0xFFFFFFFF : 0xFF1A1412);
        background.setCornerRadius(getResources().getDimension(R.dimen.koda_corner_radius));
        background.setStroke(dp(1), light ? 0xFFE0E0E0 : 0xFF2B221E);
        consoleCompletionPopup.setBackgroundDrawable(background);
        consoleCompletionPopup.setOnItemClickListener((parent, view, position, id) -> {
            String choice = consoleCompletionAdapter.getItem(position);
            if (choice != null) applyConsoleCompletion(choice);
        });

        etCmd.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (consoleCompletionApplying) {
                    consoleCompletionApplying = false;
                    return;
                }
                if (consoleCompletionPending != null) {
                    etCmd.removeCallbacks(consoleCompletionPending);
                    consoleCompletionPending = null;
                }
                if (consoleCompletionPopup != null) consoleCompletionPopup.dismiss();
                String raw = s == null ? "" : s.toString();
                if (raw.trim().isEmpty()) return;

                int cursor = etCmd.getSelectionStart();
                if (cursor < 0 || cursor > raw.length()) cursor = raw.length();
                boolean slash = raw.startsWith("/");
                String input = slash ? raw.substring(1) : raw;
                int adjusted = Math.max(0, Math.min(cursor - (slash ? 1 : 0), input.length()));
                final boolean hadSlash = slash;
                consoleCompletionPending = () -> requestConsoleCompletion(input, adjusted, hadSlash);
                etCmd.postDelayed(consoleCompletionPending, 140);
            }
        });

        // hardware keyboards: TAB accepts the first suggestion, like a real console
        etCmd.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_TAB && event.getAction() == KeyEvent.ACTION_DOWN) {
                if (consoleCompletionPopup != null && consoleCompletionPopup.isShowing()
                        && consoleCompletionAdapter != null && consoleCompletionAdapter.getCount() > 0) {
                    applyConsoleCompletion(consoleCompletionAdapter.getItem(0));
                } else {
                    String raw = etCmd.getText() == null ? "" : etCmd.getText().toString();
                    boolean slash = raw.startsWith("/");
                    String input = slash ? raw.substring(1) : raw;
                    int cursor = etCmd.getSelectionStart();
                    if (cursor < 0) cursor = raw.length();
                    requestConsoleCompletion(input,
                            Math.max(0, Math.min(cursor - (slash ? 1 : 0), input.length())), slash);
                }
                return true;
            }
            return false;
        });
    }

    private void requestConsoleCompletion(String input, int cursor, boolean hadSlash) {
        if (consoleCompleter == null) return;
        consoleCompleter.request(readKodadashToken(), input, cursor, result -> {
            if (isFinishing() || isDestroyed()) return;
            java.util.List<String> values = new java.util.ArrayList<>();
            if (result != null) values.addAll(result.suggestions);
            if (values.isEmpty()) {
                eu.kodanetwork.mchost.util.ConsoleCompleter.Result local =
                        eu.kodanetwork.mchost.util.ConsoleCompleter.localFallback(
                                input, cursor, server == null ? null : server.onlinePlayerNames);
                values.addAll(local.suggestions);
                consoleCompletionFrom = local.from;
                consoleCompletionTo = local.to;
            } else {
                consoleCompletionFrom = result.from;
                consoleCompletionTo = result.to;
            }
            if (values.isEmpty()) {
                if (consoleCompletionPopup != null) consoleCompletionPopup.dismiss();
                return;
            }
            if (hadSlash) {
                consoleCompletionFrom++;
                consoleCompletionTo++;
            }
            showConsoleCompletion(values);
        });
    }

    private void showConsoleCompletion(java.util.List<String> values) {
        if (consoleCompletionPopup == null || consoleCompletionAdapter == null || etCmd == null) return;
        if (!etCmd.hasFocus()) return;
        consoleCompletionAdapter.setValues(values);
        int width = consoleCompletionAnchor != null && consoleCompletionAnchor.getWidth() > 0
                ? consoleCompletionAnchor.getWidth() : etCmd.getWidth();
        consoleCompletionPopup.setWidth(Math.max(width, dp(220)));
        // grow with the result instead of showing a tall empty card, capped for long lists
        consoleCompletionPopup.setHeight(Math.min(dp(280), values.size() * dp(48) + dp(8)));
        try {
            consoleCompletionPopup.show();
        } catch (Exception ignored) {
            // the view was detached between the request and the answer
        }
    }

    private void applyConsoleCompletion(String choice) {
        if (etCmd == null || choice == null) return;
        String text = etCmd.getText() == null ? "" : etCmd.getText().toString();
        int from = Math.max(0, Math.min(consoleCompletionFrom, text.length()));
        int to = Math.max(from, Math.min(consoleCompletionTo, text.length()));
        String value = choice.indexOf(' ') >= 0 ? "\"" + choice + "\"" : choice;
        String next = text.substring(0, from) + value + text.substring(to);
        consoleCompletionApplying = true;
        etCmd.setText(next);
        etCmd.setSelection(Math.min(next.length(), from + value.length()));
        consoleCompletionApplying = false;
        etCmd.requestFocus();
        if (consoleCompletionPopup != null) consoleCompletionPopup.dismiss();
    }

    private final class ConsoleSuggestionAdapter extends android.widget.BaseAdapter {
        private final java.util.List<String> values = new java.util.ArrayList<>();

        void setValues(java.util.List<String> next) {
            values.clear();
            values.addAll(next);
            notifyDataSetChanged();
        }

        @Override public int getCount() { return values.size(); }
        @Override public String getItem(int position) { return values.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView != null ? convertView
                    : getLayoutInflater().inflate(R.layout.item_console_suggestion, parent, false);
            TextView icon = row.findViewById(R.id.tv_suggestion_icon);
            TextView text = row.findViewById(R.id.tv_suggestion_text);
            String value = getItem(position);
            boolean player = value.startsWith("@")
                    || (server != null && server.onlinePlayerNames != null && server.onlinePlayerNames.contains(value));
            boolean namespaced = !player && value.indexOf(':') >= 0;
            icon.setText(player ? "@" : (namespaced ? "#" : ">"));
            text.setText(value);
            boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(ServerDetailActivity.this);
            text.setTextColor(light ? 0xFF333333 : 0xFFF0F0F0);
            icon.setTextColor(light ? 0xFFD9701A : 0xFFFF6B00);
            return row;
        }
    }

    private void sendCmd() {
        if (etCmd == null || etCmd.getText() == null) return;
        if (consoleCompletionPopup != null) consoleCompletionPopup.dismiss();
        if (consoleCompleter != null) consoleCompleter.cancel();
        String cmd = etCmd.getText().toString().trim();
        if (cmd.isEmpty()) return;
        consoleCompletionApplying = true;
        etCmd.setText("");
        consoleCompletionApplying = false;
        sendCmd(cmd);
    }

    private void sendCmd(String cmd) {
        if (bound && svc != null) svc.sendCmd(server.getId(), cmd);
        else appendLog(getString(R.string.con_ui_service_not_connected));
    }

    private long lastScrollTime = 0;

    /** walks a view tree and gives every plain text the Koda font back. */
    private void applyKodaFont(android.view.ViewGroup group, android.graphics.Typeface face) {
        if (face == null) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            android.view.View child = group.getChildAt(i);
            if (child instanceof android.view.ViewGroup) {
                applyKodaFont((android.view.ViewGroup) child, face);
            } else if (child instanceof android.widget.TextView
                    && !(child instanceof android.widget.Button)) {
                ((android.widget.TextView) child).setTypeface(face);
            }
        }
    }

    /** maps the real startup lines to the short boot story on the loading screen. */
    private void feedBootStep(String line) {
        if (bootSteps == null || layoutFullLoading == null
                || layoutFullLoading.getVisibility() != View.VISIBLE) return;
        String l = line.toLowerCase();
        if (l.contains("done (") || l.contains("server started successfully")) {
            bootSteps.push(getString(R.string.boot_step_ready));
        } else if (l.contains("preparing level") || l.contains("preparing spawn area")) {
            bootSteps.push(getString(R.string.boot_step_world));
        } else if (l.contains("modlauncher") || l.contains("loading mods")) {
            bootSteps.push(getString(R.string.boot_step_mods));
        } else if (l.contains("loading minecraft") || l.contains("starting minecraft server")
                || l.contains("starting org.bukkit") || l.contains("loading properties")) {
            bootSteps.push(getString(R.string.boot_step_minecraft));
        } else if (l.contains("running") && l.contains("installer")) {
            bootSteps.push(getString(R.string.boot_step_install));
        } else if (l.contains("starting java") || l.contains("jvm")) {
            bootSteps.push(getString(R.string.boot_step_java));
        }
    }

    private void appendLog(String raw) {
        if (raw == null || raw.isEmpty() || tvLog == null) return;
        
        String[] lines = raw.split("\n");
        android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder();
        
        for (String line : lines) {
            if (line.isEmpty()) continue;
            // strip the ANSI escape codes, the log is full of them
            line = line.replaceAll("\\\u001B\\[[;\\d]*[ -/]*[@-~]", "").replaceAll("\\[[0-9;]*m", "");
            feedBootStep(line);

            int col;
            if (line.contains("ERROR") || line.contains("Exception")) col = Color.parseColor("#FF5555");
            else if (line.contains("WARN"))                            col = Color.parseColor("#FFCC00");
            else if (line.startsWith(">") || line.contains("KodaNet"))  col = Color.parseColor("#FF6B00");
            else if (line.contains("Done (") || line.contains("✓"))    col = Color.parseColor("#00E676");
            else if (line.startsWith("  ─") || line.startsWith("  🍊")) col = Color.parseColor("#FF8C42");
            else                                                       col = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFF333333 : Color.parseColor("#CCCCCC");

            int start = ssb.length();
            ssb.append(line).append("\n");
            ssb.setSpan(new ForegroundColorSpan(col), start, ssb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        
        tvLog.append(ssb);

        // new output scrolls the log, which can flip the header logic back on
        if (consoleFullscreen) hideConsoleChrome(false);
        
        android.text.Editable editable = tvLog.getEditableText();
        if (editable != null && editable.length() > 25000) {
            editable.delete(0, editable.length() - 20000);
        }
        
        long now = System.currentTimeMillis();
        if (now - lastScrollTime > 250) {
            lastScrollTime = now;
            // smoothScrollTo instead of fullScroll: fullScroll calls requestFocus()
            // on tv_log (textIsSelectable = focusable) and rips the keyboard away
            // from the EditText. smoothScrollTo only scrolls, focus stays where it was.
            if (scrollLog != null) scrollLog.post(() -> {
                android.view.View child = scrollLog.getChildAt(scrollLog.getChildCount() - 1);
                if (child != null) {
                    // autoscroll only while the console tab is visible and nobody is typing
                    android.view.View focused = getCurrentFocus();
                    boolean typing = focused instanceof android.widget.EditText;
                    if (!typing && consoleAutoScroll) {
                        scrollLog.smoothScrollTo(0, child.getHeight());
                    }
                }
            });
        }
    }

    // ── Files ─────────────────────────────────────────────────────────────────

    private File getProtectedOverrideFile(File target) {
        String path = target.getAbsolutePath().replace('\\', '/');
        if (path.contains("/plugins/Geyser-Spigot")) {
            return new File(path.substring(0, path.indexOf("/plugins/Geyser-Spigot") + 22), ".manual_override");
        }
        if (path.contains("/plugins/floodgate")) {
            return new File(path.substring(0, path.indexOf("/plugins/floodgate") + 18), ".manual_override");
        }
        if (path.contains("/plugins/voicechat")) {
            return new File(path.substring(0, path.indexOf("/plugins/voicechat") + 18), ".manual_override");
        }
        return null;
    }

    private void addProtectedHeader(File currentDir) {
        File overrideFile = getProtectedOverrideFile(currentDir);
        if (overrideFile == null) return;
        
        // only show the header at the root of the protected folder, otherwise every subdir gets one
        String p = currentDir.getAbsolutePath().replace('\\', '/');
        if (!p.endsWith("/plugins/Geyser-Spigot") && !p.endsWith("/plugins/floodgate") && !p.endsWith("/plugins/voicechat")) return;

        android.widget.Button btn = new android.widget.Button(this);
        if (!overrideFile.exists()) {
            btn.setText(getString(R.string.sd_unlock_manual_editing));
            btn.setTextColor(0xFFFFFFFF);
            btn.setBackgroundColor(0xFFFF4444);
            btn.setOnClickListener(v -> {
                Intent i = new Intent(this, PraetorWarningActivity.class);
                i.putExtra("target_folder_path", currentDir.getAbsolutePath());
                startActivityForResult(i, 9001); // 9001 = Praetor Override
            });
        } else {
            btn.setText(getString(R.string.sd_restore_auto_config));
            btn.setTextColor(0xFF000000);
            btn.setBackgroundColor(0xFF00E676);
            btn.setOnClickListener(v -> {
                overrideFile.delete();
                Toast.makeText(this, getString(R.string.sd_toast_auto_config_restored), Toast.LENGTH_SHORT).show();
                refreshFiles();
            });
        }
        
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(16, 16, 16, 16);
        layoutFileList.addView(btn, lp);
        
        View div = new View(this);
        div.setBackgroundColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFFE0E0E0 : 0xFF2A241E);
        div.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2));
        layoutFileList.addView(div);
    }

    private void refreshFiles() {
        layoutFileList.removeAllViews();
        String rootPath = new File(server.getServerDir()).getAbsolutePath();
        String relPath = currentDir.getAbsolutePath().replace(rootPath, "");
        if (relPath.isEmpty()) relPath = "/";
        tvFilesRoot.setText(relPath);

        if (!currentDir.exists()) {
            addFRow(getString(R.string.sd_files_not_downloaded), null);
            return;
        }

        addProtectedHeader(currentDir);

        // back button, only when we are not in the root folder
        if (!currentDir.getAbsolutePath().equals(rootPath)) {
            addFRow(getString(R.string.sd_files_parent), currentDir.getParentFile());
        }

        File[] files = currentDir.listFiles();
        if (files == null || files.length == 0) {
            if (currentDir.getAbsolutePath().equals(rootPath)) addFilesEmptyState();
            return;
        }

        Arrays.sort(files, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });

        for (File f : files) {
            if (f.getName().startsWith(".frpc") || f.getName().equals(".sys")) continue;
            String size = f.isFile() ? " (" + f.length() / 1024 + " KB)" : "";
            addFRow((f.isDirectory() ? "📁 " : fileIcon(f)) + f.getName() + size, f);
        }
    }

    private File clipFile;
    private boolean clipCut;
    private File pendingExportFile;

    /** animated empty state for the files tab (Lottie cube + hint). */
    private void addFilesEmptyState() {
        float d = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, (int) (48 * d), 0, (int) (48 * d));

        int size = (int) (96 * d);
        com.airbnb.lottie.LottieAnimationView lav = new com.airbnb.lottie.LottieAnimationView(this);
        lav.setLayoutParams(new android.view.ViewGroup.LayoutParams(size, size));
        lav.setAnimation(R.raw.koda_empty);
        lav.loop(true);
        lav.playAnimation();
        box.addView(lav);

        TextView tv = new TextView(this);
        tv.setText(getString(R.string.sd_files_empty));
        tv.setTextColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFF6B6B6B : 0xFF8A8A9A);
        tv.setTextSize(13);
        tv.setGravity(android.view.Gravity.CENTER);
        box.addView(tv);

        layoutFileList.addView(box);
    }

    private void addFRow(String text, File file) {
        boolean up = file != null && file.equals(currentDir.getParentFile());
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setPadding(16, 24, 16, 24);
        android.graphics.Typeface mono = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda_mono);
        if (mono != null) tv.setTypeface(mono);
        boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
        tv.setTextColor(text.contains("📁") || text.startsWith("..") ? 0xFFFF6B00 : (light ? 0xFF1A1A1A : 0xFFE8E2D6));
        if (file != null) tv.setBackgroundResource(android.R.drawable.list_selector_background);
        View row = tv;
        if (file != null) {
            row.setOnClickListener(v -> {
                if (file.isDirectory()) {
                    currentDir = file;
                    refreshFiles();
                } else {
                    File overrideFile = getProtectedOverrideFile(file);
                    if (overrideFile != null && !overrideFile.exists()) {
                        Toast.makeText(this, getString(R.string.sd_toast_manual_locked), Toast.LENGTH_LONG).show();
                    } else {
                        openFileEditor(file);
                    }
                }
            });
            
            // file manager actions on long press
            row.setOnLongClickListener(v -> {
                if (up) {
                    if (clipFile != null) {
                        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                            .setTitle(getString(R.string.sd_dialog_paste_action))
                            .setPositiveButton(getString(R.string.sd_action_paste, clipFile.getName()), (d, w) -> {
                                try {
                                    File dest = new File(currentDir, clipFile.getName());
                                    if (clipCut) {
                                        clipFile.renameTo(dest);
                                        clipFile = null;
                                    } else {
                                        try (java.io.InputStream in = new java.io.FileInputStream(clipFile);
                                             java.io.OutputStream out = new java.io.FileOutputStream(dest)) {
                                            byte[] buf = new byte[1024];
                                            int len;
                                            while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                                        }
                                    }
                                    refreshFiles();
                                } catch (Exception e) { 
                                    runOnUiThread(() -> {
                                        Toast.makeText(this, getString(R.string.sd_toast_error_prefix) + getFriendlyErrorMsg(e.getMessage()), Toast.LENGTH_LONG).show();
                                    });
                                }
                            })
                            .setNegativeButton(getString(R.string.sd_action_cancel), null)
                            .show();
                    }
                    return true;
                }
                
                boolean isZip = file.isFile()
                        && (file.getName().toLowerCase().endsWith(".zip")
                            || file.getName().toLowerCase().endsWith(".rar"));
                boolean inTrash = file.getAbsolutePath()
                        .contains("/" + eu.kodanetwork.mchost.util.FileTrash.DIR + "/");
                java.util.List<String> actionList = new java.util.ArrayList<>(java.util.Arrays.asList(
                        getString(R.string.sd_dialog_rename), getString(R.string.sd_action_copy),
                        getString(R.string.sd_action_cut), getString(R.string.sd_action_delete),
                        getString(R.string.sd_files_export)));
                if (isZip) actionList.add(getString(R.string.sd_files_unpack));
                actionList.add(getString(R.string.sd_files_info));
                if (inTrash) actionList.add(getString(R.string.trash_restore));
                String[] actions = actionList.toArray(new String[0]);
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(file.getName())
                    .setItems(actions, (d, which) -> {
                        if (which == 0) { // rename
                            final android.widget.EditText input = new android.widget.EditText(this);
                            input.setText(file.getName());
                            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                                .setTitle(getString(R.string.sd_dialog_rename))
                                .setView(input)
                                .setPositiveButton(getString(R.string.sd_action_ok), (d2, w2) -> {
                                    file.renameTo(new File(file.getParent(), input.getText().toString()));
                                    refreshFiles();
                                })
                                .setNegativeButton(getString(R.string.sd_action_cancel), null).show();
                        } else if (which == 1) { // copy
                            clipFile = file;
                            clipCut = false;
                            Toast.makeText(this, getString(R.string.sd_toast_copied_hint), Toast.LENGTH_LONG).show();
                        } else if (which == 2) { // cut
                            clipFile = file;
                            clipCut = true;
                            Toast.makeText(this, getString(R.string.sd_toast_cut_hint), Toast.LENGTH_LONG).show();
                        } else if (which == 3) { // delete
                            File serverRoot = new File(server.getServerDir());
                            File trashed = eu.kodanetwork.mchost.util.FileTrash.moveToTrash(serverRoot, file);
                            refreshFiles();
                            if (trashed == null) {
                                Toast.makeText(this, getString(R.string.sd_toast_error_prefix) + file.getName(), Toast.LENGTH_SHORT).show();
                            } else {
                                final File trashedRef = trashed;
                                eu.kodanetwork.mchost.util.KodaUndo.show(findViewById(android.R.id.content),
                                        getString(R.string.undo_file_deleted, file.getName()),
                                        () -> {
                                            if (eu.kodanetwork.mchost.util.FileTrash.restore(serverRoot, trashedRef)) refreshFiles();
                                        });
                            }
                        } else if (which == 4 && file.isFile()) { // export through SAF
                            pendingExportFile = file;
                            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("*/*");
                            intent.putExtra(Intent.EXTRA_TITLE, file.getName());
                            startActivityForResult(intent, REQ_EXPORT_FILE);
                        } else if (actions[which].equals(getString(R.string.sd_files_info))) {
                            showFileInfo(file);
                        } else if (actions[which].equals(getString(R.string.trash_restore))) {
                            if (eu.kodanetwork.mchost.util.FileTrash.restore(new File(server.getServerDir()), file)) {
                                Toast.makeText(this, getString(R.string.trash_restored), Toast.LENGTH_SHORT).show();
                                refreshFiles();
                            }
                        } else if (isZip && actions[which].equals(getString(R.string.sd_files_unpack))) {
                            unpackZipHere(file);
                        }
                    })
                    .show();
                return true;
            });
        }

        layoutFileList.addView(row);
        View div = new View(this);
        div.setBackgroundColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFFE0E0E0 : 0xFF2A241E);
        div.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1));
        layoutFileList.addView(div);
    }
    
    /**
     * unpacks an archive from the files tab into the folder it sits in
     * (how archives normally behave; a wrapper folder inside the archive stays).
     * ZIPs go through ZipUtils (with zip-slip protection), RARs through junrar
     * (RAR4 + RAR5; password-protected parts ask for the password in a dialog).
     */
    private void unpackZipHere(File archive) {
        final File targetDir = archive.getParentFile();
        final boolean rar = archive.getName().toLowerCase().endsWith(".rar");
        Toast.makeText(this, getString(R.string.sd_toast_unpacking, archive.getName()), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                if (rar) {
                    try {
                        com.github.junrar.Junrar.extract(archive, targetDir);
                    } catch (Exception e) {
                        // password-protected parts only show up in the cause chain
                        String msg = String.valueOf(e.getMessage());
                        Throwable c = e.getCause();
                        while (c != null) {
                            msg += " " + c.getMessage();
                            c = c.getCause();
                        }
                        if (msg.toLowerCase().contains("password") || msg.toLowerCase().contains("encrypted")) {
                            throw new IllegalStateException(getString(R.string.sd_toast_rar_password));
                        }
                        throw e;
                    }
                } else {
                    eu.kodanetwork.mchost.utils.ZipUtils.unzip(archive.getAbsolutePath(), targetDir.getAbsolutePath());
                }
                runOnUiThread(() -> {
                    Toast.makeText(this, getString(R.string.sd_toast_unpacked, archive.getName()), Toast.LENGTH_LONG).show();
                    refreshFiles();
                });
            } catch (final Exception e) {
                android.util.Log.w("KodaUnrar", "unpack failed", e);
                runOnUiThread(() -> Toast.makeText(this,
                        getString(R.string.sd_toast_unpack_failed, archive.getName(), getFriendlyErrorMsg(e.getMessage())),
                        Toast.LENGTH_LONG).show());
            }
        }, "KodaUnzip").start();
    }

    private void deleteRecursive(File fileOrDirectory) {
        if (fileOrDirectory.isDirectory()) {
            File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        fileOrDirectory.delete();
    }

    /** "Info" dialog from the files tab: type, size, date, path and the sha256. */
    private void showFileInfo(final File file) {
        final float d = getResources().getDisplayMetrics().density;
        final boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
        final android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (20 * d), (int) (4 * d), (int) (20 * d), 0);
        scroll.addView(root);

        java.util.function.BiConsumer<String, String> addRow = (label, value) -> {
            TextView tvLabel = new TextView(this);
            tvLabel.setText(label.toUpperCase());
            tvLabel.setTextColor(light ? 0xFF6B6B6B : 0xFF8A8A9A);
            tvLabel.setTextSize(10);
            tvLabel.setLetterSpacing(0.08f);
            tvLabel.setPadding(0, (int) (14 * d), 0, 0);
            root.addView(tvLabel);
            TextView tvValue = new TextView(this);
            tvValue.setText(value);
            tvValue.setTextColor(light ? 0xFF1A1A1A : 0xFFF0F0F0);
            tvValue.setTextSize(13);
            tvValue.setTextIsSelectable(true);
            root.addView(tvValue);
        };

        String name = file.getName();
        String ext = name.contains(".")
                ? name.substring(name.lastIndexOf('.') + 1).toUpperCase(java.util.Locale.US) : "";
        addRow.accept(getString(R.string.file_info_type), file.isDirectory()
                ? getString(R.string.file_info_folder)
                : (ext.isEmpty() ? getString(R.string.file_info_file) : ext + " " + getString(R.string.file_info_file)));

        if (file.isDirectory()) {
            File[] kids = file.listFiles();
            addRow.accept(getString(R.string.file_info_items), String.valueOf(kids == null ? 0 : kids.length));
            addRow.accept(getString(R.string.file_info_size), getString(R.string.jdk_info_calculating));
            final TextView sizeView = (TextView) root.getChildAt(root.getChildCount() - 1);
            final File dir = file;
            new Thread(() -> {
                long bytes = eu.kodanetwork.mchost.util.RuntimeManager.dirSize(dir);
                final String text = eu.kodanetwork.mchost.util.DownloadVerifier.humanBytes(bytes);
                runOnUiThread(() -> sizeView.setText(text));
            }, "KodaDirSize").start();
        } else {
            addRow.accept(getString(R.string.file_info_size), eu.kodanetwork.mchost.util.DownloadVerifier.humanBytes(file.length()));
        }

        addRow.accept(getString(R.string.file_info_modified),
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                        .format(new java.util.Date(file.lastModified())));
        addRow.accept(getString(R.string.file_info_path), file.getAbsolutePath());

        // where the file came from: recorded at download time, with a fallback for
        // files that were installed before the recording existed
        String source = server.pluginSources.get(file.getName());
        if (source == null) source = guessFileSource(file);
        if (source != null) addRow.accept(getString(R.string.jdk_info_source), source);

        if (!file.isDirectory()) {
            final boolean[] computed = {false};
            final boolean big = file.length() > 64L * 1024 * 1024;
            addRow.accept(getString(R.string.jdk_info_sha),
                    big ? "\u2014" : getString(R.string.jdk_info_calculating));
            final TextView shaView = (TextView) root.getChildAt(root.getChildCount() - 1);

            final MaterialButton copy = eu.kodanetwork.mchost.util.KodaButtons.dark(this, getString(R.string.jdk_info_copy));
            LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, (int) (40 * d));
            copyLp.topMargin = (int) (10 * d);
            copy.setOnClickListener(v -> {
                if (!computed[0]) {
                    Toast.makeText(this, R.string.jdk_info_calculating, Toast.LENGTH_SHORT).show();
                    return;
                }
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("sha256", shaView.getText()));
                Toast.makeText(this, R.string.jdk_info_copied, Toast.LENGTH_SHORT).show();
            });

            if (big) {
                // big files (worlds, big jars) only hash on request
                final MaterialButton calculate = eu.kodanetwork.mchost.util.KodaButtons.dark(this, getString(R.string.file_info_calculate));
                LinearLayout.LayoutParams calcLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, (int) (40 * d));
                calcLp.topMargin = (int) (10 * d);
                calculate.setOnClickListener(v -> {
                    calculate.setEnabled(false);
                    shaView.setText(getString(R.string.jdk_info_calculating));
                    computeFileSha(file, shaView, computed);
                });
                root.addView(calculate, calcLp);
            } else {
                computeFileSha(file, shaView, computed);
            }
            root.addView(copy, copyLp);
        }

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(name)
                .setView(scroll)
                .setPositiveButton(getString(R.string.sd_action_ok), null)
                .show();
    }

    private void computeFileSha(final File file, final TextView target, final boolean[] computed) {
        new Thread(() -> {
            String text;
            boolean ok = true;
            try {
                text = eu.kodanetwork.mchost.util.DownloadVerifier.hashHex(file, "SHA-256");
            } catch (Exception e) {
                text = getString(R.string.file_info_read_failed);
                ok = false;
            }
            final String out = text;
            final boolean success = ok;
            runOnUiThread(() -> {
                target.setText(out);
                if (success) computed[0] = true;
            });
        }, "KodaFileSha").start();
    }

    /**
     * known sources by file name, for files that were downloaded before the app
     * started recording where things come from. only names the app itself installs.
     */
    private String guessFileSource(File file) {
        String n = file.getName().toLowerCase(java.util.Locale.US);
        File parentFile = file.getParentFile();
        String parent = parentFile != null ? parentFile.getName().toLowerCase(java.util.Locale.US) : "";
        if (n.startsWith("paper-") || n.startsWith("folia-") || n.startsWith("velocity-")) return "fill.papermc.io";
        if (n.equals("fabric-server.jar")) return "meta.fabricmc.net";
        if (n.equals("server.jar")) return "piston-meta.mojang.com";
        if (n.startsWith("forge-")) return "maven.minecraftforge.net";
        if (n.startsWith("neoforge-")) return "maven.neoforged.net";
        if (n.startsWith("pumpkin")) return "github.com/Pumpkin-MC/Pumpkin";
        if (n.equals("geyser.jar") || n.equals("floodgate.jar")) return "download.geysermc.org";
        if (parent.equals("plugins") || parent.equals("mods")) {
            if (n.startsWith("chunky") || n.startsWith("voicechat") || n.equals("luckperms.jar")
                    || n.startsWith("placeholderapi") || n.startsWith("tab")) {
                return "Modrinth (api.modrinth.com)";
            }
        }
        return null;
    }

    /** the Praetor-styled action picker behind the plus button in the files tab. */
    private void showFilesActionDialog() {
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_praetor_files_action);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        TextView filesActionTitle = dialog.findViewById(R.id.tv_praetor_title);
        if (filesActionTitle != null) {
            String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
            filesActionTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        }

        dialog.findViewById(R.id.btn_files_new_file).setOnClickListener(v -> {
            dialog.dismiss();
            showCreateEntryDialog(true);
        });
        dialog.findViewById(R.id.btn_files_new_folder).setOnClickListener(v -> {
            dialog.dismiss();
            showCreateEntryDialog(false);
        });
        dialog.findViewById(R.id.btn_files_import_files).setOnClickListener(v -> {
            dialog.dismiss();
            // the SAF picker reaches every DocumentsProvider (USB, Drive,
            // Downloads, ...), no chooser wrapper - it breaks the UI
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, REQ_IMPORT_FILE);
        });
        dialog.findViewById(R.id.btn_files_import_folder).setOnClickListener(v -> {
            dialog.dismiss();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_IMPORT_FOLDER);
        });

        dialog.show();
    }

    /** the trash as a praetor sheet: list, restore, delete for good, info, empty all. */
    private void showTrashSheet() {
        final File serverRoot = new File(server.getServerDir());
        final float d = getResources().getDisplayMetrics().density;

        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundResource(R.drawable.bg_koda_sheet);
        content.setPadding((int) (24 * d), (int) (12 * d), (int) (24 * d), (int) (24 * d));

        View handle = new View(this);
        android.graphics.drawable.GradientDrawable handleBg = new android.graphics.drawable.GradientDrawable();
        handleBg.setColor(0xFF3A3A44);
        handleBg.setCornerRadius(2 * d);
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams((int) (32 * d), (int) (4 * d));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = (int) (18 * d);
        content.addView(handle, handleLp);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView wordmark = new TextView(this);
        wordmark.setText(android.text.Html.fromHtml(
                "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                android.text.Html.FROM_HTML_MODE_LEGACY));
        wordmark.setTextSize(11f);
        wordmark.setLetterSpacing(0.18f);
        headerRow.addView(wordmark);
        headerRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView triangle = new TextView(this);
        triangle.setText("\u26A0");
        triangle.setTextColor(0xFFFF5449);
        triangle.setTextSize(15f);
        headerRow.addView(triangle);
        content.addView(headerRow);

        TextView title = new TextView(this);
        title.setText(getString(R.string.trash_title));
        title.setTextColor(0xFFF5F5F7);
        title.setTextSize(21f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setPadding(0, (int) (10 * d), 0, 0);
        content.addView(title);

        java.util.List<eu.kodanetwork.mchost.util.FileTrash.Entry> entries =
                eu.kodanetwork.mchost.util.FileTrash.list(serverRoot);
        long totalBytes = 0;
        for (eu.kodanetwork.mchost.util.FileTrash.Entry e : entries) totalBytes += e.size;

        TextView summary = new TextView(this);
        summary.setText(getString(R.string.trash_summary, entries.size(),
                eu.kodanetwork.mchost.util.FileTrash.humanSize(totalBytes)));
        summary.setTextColor(0xFF8A8A9A);
        summary.setTextSize(13f);
        summary.setPadding(0, (int) (6 * d), 0, 0);
        content.addView(summary);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = (int) (12 * d);
        content.addView(scroll, scrollLp);

        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(getString(R.string.trash_nothing));
            empty.setTextColor(0xFF8A8A9A);
            empty.setTextSize(13f);
            empty.setPadding(0, (int) (8 * d), 0, (int) (8 * d));
            rows.addView(empty);
        } else {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault());
            for (eu.kodanetwork.mchost.util.FileTrash.Entry e : entries) {
                rows.addView(buildTrashRow(e, sheet, fmt), trashRowParams(d));
            }
        }

        LinearLayout actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = (int) (14 * d);

        TextView restoreAll = new TextView(this);
        restoreAll.setText(getString(R.string.trash_restore_all));
        restoreAll.setTextColor(0xFFBCBCC6);
        restoreAll.setTextSize(13f);
        restoreAll.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (12 * d));
        restoreAll.setClickable(true);
        restoreAll.setFocusable(true);
        restoreAll.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            int restored = eu.kodanetwork.mchost.util.FileTrash.restoreAll(serverRoot);
            Toast.makeText(this, getString(R.string.trash_restored_all, restored), Toast.LENGTH_SHORT).show();
            refreshFiles();
            sheet.dismiss();
        });
        actionsRow.addView(restoreAll);

        com.google.android.material.button.MaterialButton emptyBtn = new com.google.android.material.button.MaterialButton(this);
        emptyBtn.setText(getString(R.string.trash_empty));
        emptyBtn.setTextColor(0xFFFFFFFF);
        emptyBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF5449));
        emptyBtn.setCornerRadius(getResources().getDimensionPixelSize(R.dimen.koda_control_radius));
        emptyBtn.setTextSize(13f);
        emptyBtn.setAllCaps(false);
        emptyBtn.setInsetTop(0);
        emptyBtn.setInsetBottom(0);
        emptyBtn.setEnabled(!entries.isEmpty());
        emptyBtn.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            confirmEmptyTrash(entries.size(), serverRoot, sheet);
        });
        actionsRow.addView(emptyBtn);

        content.addView(actionsRow, actionsLp);
        sheet.setContentView(content);
        sheet.setCancelable(true);
        sheet.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, sheet);
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        // long lists scroll, short ones keep the sheet small
        scroll.post(() -> {
            int cap = (int) (340 * d);
            if (rows.getHeight() > cap) {
                scroll.getLayoutParams().height = cap;
                scroll.requestLayout();
            }
        });
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(content);
    }

    private LinearLayout.LayoutParams trashRowParams(float d) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        return lp;
    }

    private View buildTrashRow(final eu.kodanetwork.mchost.util.FileTrash.Entry entry,
                               final com.google.android.material.bottomsheet.BottomSheetDialog sheet,
                               java.text.SimpleDateFormat fmt) {
        final float d = getResources().getDisplayMetrics().density;
        final File serverRoot = new File(server.getServerDir());

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFF1C1C22);
        bg.setCornerRadius(getResources().getDimension(R.dimen.koda_corner_radius));
        row.setBackground(bg);
        row.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (6 * d));

        TextView name = new TextView(this);
        name.setText(entry.name);
        name.setTextColor(0xFFF5F5F7);
        name.setTextSize(14f);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(name);

        TextView path = new TextView(this);
        path.setText(entry.original);
        path.setTextColor(0xFF8A8A9A);
        path.setTextSize(11f);
        path.setSingleLine(true);
        path.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        path.setPadding(0, (int) (3 * d), 0, 0);
        row.addView(path);

        TextView meta = new TextView(this);
        meta.setText(eu.kodanetwork.mchost.util.FileTrash.humanSize(entry.size)
                + " · " + fmt.format(new java.util.Date(entry.deletedAt)));
        meta.setTextColor(0xFF6E6E7A);
        meta.setTextSize(11f);
        meta.setPadding(0, (int) (3 * d), 0, 0);
        row.addView(meta);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

        TextView restore = trashAction(getString(R.string.trash_action_restore), 0xFFFF6B00);
        restore.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            if (eu.kodanetwork.mchost.util.FileTrash.restore(serverRoot, entry.payload)) {
                Toast.makeText(this, getString(R.string.trash_restored), Toast.LENGTH_SHORT).show();
                refreshFiles();
                sheet.dismiss();
            } else {
                Toast.makeText(this, getString(R.string.trash_restore_failed), Toast.LENGTH_LONG).show();
            }
        });
        actions.addView(restore);

        TextView delete = trashAction(getString(R.string.trash_action_delete), 0xFFFF8A80);
        delete.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            if (eu.kodanetwork.mchost.util.FileTrash.deleteEntry(entry)) {
                Toast.makeText(this, getString(R.string.trash_deleted), Toast.LENGTH_SHORT).show();
                sheet.dismiss();
                showTrashSheet();
            }
        });
        actions.addView(delete);

        TextView info = trashAction(getString(R.string.trash_action_info), 0xFFBCBCC6);
        info.setOnClickListener(v -> showFileInfo(entry.payload));
        actions.addView(info);

        row.addView(actions);
        return row;
    }

    private TextView trashAction(String label, int color) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(color);
        tv.setTextSize(12f);
        tv.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private void confirmEmptyTrash(int count, final File serverRoot,
                                   final com.google.android.material.bottomsheet.BottomSheetDialog trashSheet) {
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());
        sheet.setContentView(R.layout.sheet_praetor_confirm);

        TextView wordmark = sheet.findViewById(R.id.tv_praetor_wordmark);
        if (wordmark != null) {
            wordmark.setText(android.text.Html.fromHtml(
                    "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                    android.text.Html.FROM_HTML_MODE_LEGACY));
        }
        ((TextView) sheet.findViewById(R.id.tv_delete_title)).setText(getString(R.string.trash_confirm_title));
        ((TextView) sheet.findViewById(R.id.tv_delete_body)).setText(getString(R.string.trash_confirm_body, count));

        final android.widget.Button pos = sheet.findViewById(R.id.btn_dialog_delete);
        View neg = sheet.findViewById(R.id.btn_dialog_cancel);
        pos.setEnabled(false);
        pos.setText(getString(R.string.trash_confirm_waiting, 3));
        final android.os.CountDownTimer timer = new android.os.CountDownTimer(3000, 1000) {
            @Override public void onTick(long ms) {
                pos.setText(getString(R.string.trash_confirm_waiting, (int) (ms / 1000)));
            }
            @Override public void onFinish() {
                pos.setText(getString(R.string.trash_confirm_btn));
                pos.setEnabled(true);
            }
        };
        timer.start();
        neg.setOnClickListener(v -> { timer.cancel(); sheet.dismiss(); });
        pos.setOnClickListener(v -> {
            timer.cancel();
            eu.kodanetwork.mchost.util.FileTrash.empty(serverRoot);
            Toast.makeText(this, getString(R.string.trash_emptied), Toast.LENGTH_SHORT).show();
            sheet.dismiss();
            trashSheet.dismiss();
        });
        sheet.setOnDismissListener(x -> timer.cancel());
        sheet.show();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(sheet.findViewById(R.id.sheet_root));
    }

    /** creates a file (opened in the editor right away) or a folder in the current files-tab dir. */
    private void showCreateEntryDialog(boolean isFile) {
        if (currentDir == null || !currentDir.exists()) return;
        String rel = currentDir.getAbsolutePath().replace(server.getServerDir(), "");
        if (rel.isEmpty()) rel = "/";

        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_praetor_input);
        eu.kodanetwork.mchost.util.DialogLandFix.apply(dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
        ((TextView) dialog.findViewById(R.id.tv_dialog_title)).setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        ((TextView) dialog.findViewById(R.id.tv_dialog_subtitle)).setText(getString(R.string.sd_files_action_title));
        ((TextView) dialog.findViewById(R.id.tv_dialog_message)).setText(getString(
                isFile ? R.string.sd_files_create_file_msg : R.string.sd_files_create_folder_msg, rel));

        android.widget.EditText input = dialog.findViewById(R.id.et_dialog_input);
        input.setHint(isFile ? "config.yml" : "plugins/myfolder");
        ((android.widget.Button) dialog.findViewById(R.id.btn_dialog_confirm)).setText(getString(R.string.sd_files_create));

        dialog.findViewById(R.id.btn_dialog_cancel).setOnClickListener(view -> dialog.dismiss());
        dialog.findViewById(R.id.btn_dialog_confirm).setOnClickListener(view -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty() || name.contains("..")) {
                android.widget.Toast.makeText(this, getString(R.string.sd_files_name_invalid), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            File target = new File(currentDir, name);
            if (target.exists()) {
                android.widget.Toast.makeText(this, getString(R.string.sd_files_exists), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            boolean ok = isFile ? false : target.mkdirs();
            if (isFile) {
                try { ok = target.createNewFile(); } catch (Exception e) { ok = false; }
            }
            if (!ok) {
                android.widget.Toast.makeText(this, getString(R.string.sd_files_create_failed, name), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            refreshFiles();
            if (isFile) openFileEditor(target);
        });

        dialog.show();
    }

    private void openFileEditor(File f) {
        Intent i = new Intent(this, FileEditorActivity.class);
        i.putExtra("path", f.getAbsolutePath());
        startActivity(i);
    }

    private String fileIcon(File f) {
        String n = f.getName().toLowerCase();
        if (n.endsWith(".jar"))                    return "☕ ";
        if (n.endsWith(".yml") || n.endsWith(".yaml")) return "⚙ ";
        if (n.endsWith(".properties"))             return "🔧 ";
        if (n.endsWith(".json"))                   return "{ ";
        if (n.endsWith(".log"))                    return "📋 ";
        if (n.endsWith(".dat") || n.endsWith(".dat_old") || n.endsWith(".nbt")) return "💠 ";
        if (n.endsWith(".zip"))                    return "🗂 ";
        if (n.endsWith(".rar"))                    return "📦 ";
        return "📄 ";
    }

    // ── Settings ──────────────────────────────────────────────────────────────

    /** the enum name is all caps, the dashboard shows the normal product spelling. */
    private String typeDisplayName() {
        return server.getTypeDisplayName();
    }

    private void updateRunScriptLabel(TextView tvRunScript) {
        if (tvRunScript == null) return;
        File custom = new File(server.getServerDir(), "start_custom.sh");
        tvRunScript.setText(custom.isFile() && custom.length() > 0
                ? R.string.run_script_custom : R.string.run_script_default);
    }

    private void showRunScriptSheet(TextView tvRunScript) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.run_script));
        sheet.text(getString(R.string.run_script_desc), 0xFFB8B8C0);
        sheet.row(getString(R.string.run_script_edit), null, false, v -> {
            sheet.sheet.dismiss();
            editRunScript(tvRunScript);
        });
        final File custom = new File(server.getServerDir(), "start_custom.sh");
        if (custom.isFile() && custom.length() > 0) {
            sheet.row(getString(R.string.run_script_reset), null, false, v -> {
                sheet.sheet.dismiss();
                if (custom.delete()) {
                    updateRunScriptLabel(tvRunScript);
                    Toast.makeText(this, getString(R.string.run_script_reset_done),
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
        sheet.show();
    }

    private void editRunScript(TextView tvRunScript) {
        File dir = new File(server.getServerDir());
        File custom = new File(dir, "start_custom.sh");
        if (!custom.isFile() || custom.length() == 0) {
            File generated = new File(dir, "start_native.sh");
            try {
                if (generated.isFile() && generated.length() > 0) {
                    java.nio.file.Files.copy(generated.toPath(), custom.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    File jar = findRunJar(dir);
                    int javaVersion = server.getJavaRuntime() != 0
                            ? server.getJavaRuntime()
                            : eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server);
                    String javaPath = eu.kodanetwork.mchost.util.JavaFinder.find(this, javaVersion);
                    if (jar == null || javaPath == null) {
                        Toast.makeText(this, getString(R.string.run_script_start_once),
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    java.nio.file.Files.write(custom.toPath(),
                            buildRunScript(dir, jar, javaPath).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                custom.setExecutable(true, false);
                updateRunScriptLabel(tvRunScript);
                Toast.makeText(this, getString(R.string.run_script_created),
                        Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
        }
        openFileEditor(custom);
    }

    /** the jar the app would launch, so the template starts the same server. */
    private File findRunJar(File dir) {
        String chosen = server.getLauncherJar();
        if (chosen != null && !chosen.isEmpty()) {
            File f = new File(dir, chosen);
            if (f.isFile()) return f;
        }
        File[] files = dir.listFiles();
        if (files == null) return null;
        File any = null;
        for (File f : files) {
            if (!f.isFile() || !f.getName().toLowerCase().endsWith(".jar")) continue;
            String n = f.getName().toLowerCase();
            if (n.contains("installer")) continue;
            if (n.startsWith("forge-") || n.startsWith("neoforge-")) return f;
            if (n.equals("server.jar") || n.startsWith("paper") || n.startsWith("purpur")
                    || n.startsWith("fabric") || n.startsWith("folia")) return f;
            if (any == null) any = f;
        }
        return any;
    }

    /** a complete native start script, so the editor has something valid to edit. */
    private String buildRunScript(File dir, File jar, String javaPath) {
        File javaBin = new File(javaPath);
        File usr = javaBin.getParentFile().getParentFile();
        String dp = dir.getAbsolutePath();
        String ld = usr.getAbsolutePath() + "/lib:" + usr.getAbsolutePath() + "/bin:"
                + usr.getAbsolutePath() + "/lib/server:" + getApplicationInfo().nativeLibraryDir
                + ":/system/lib64:/system/lib:/vendor/lib64";
        return "#!/system/bin/sh\n"
                + "exec > server.log 2>&1\n"
                + "export LD_LIBRARY_PATH=\"" + ld + "\"\n"
                + "export PATH=\"" + usr.getAbsolutePath() + "/bin:$PATH\"\n"
                + "export HOME=\"" + dp + "\"\n"
                + "export JAVA_HOME=\"" + usr.getAbsolutePath() + "\"\n"
                + "export PATH=\"$JAVA_HOME/bin:$PATH\"\n"
                + "cd \"" + dp + "\"\n"
                + "mkdir -p tmp\n"
                + "rm -f in.fifo\n"
                + "mkfifo in.fifo\n"
                + "tail -f in.fifo | sh -c 'echo $$ > server.pid; exec \"" + javaPath + "\""
                + " -Djava.awt.headless=true -Djava.io.tmpdir=\"" + dp + "/tmp\""
                + " -Xmx" + server.getRamMB() + "M -Xms" + server.getRamMB() + "M"
                + " -jar \"" + jar.getAbsolutePath() + "\" nogui' &\n"
                + "wait\n";
    }

    private void updateJavaRuntimeLabel(TextView tvJavaRuntime) {
        if (tvJavaRuntime == null) return;
        if (server.getJavaRuntime() == 0) {
            int auto = eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server);
            tvJavaRuntime.setText(getString(R.string.java_runtime_auto, auto));
        } else {
            tvJavaRuntime.setText(getString(R.string.java_runtime_manual, server.getJavaRuntime()));
        }
    }

    private void updateStartJarLabel(TextView tv) {
        if (tv == null) return;
        String chosen = server.getLauncherJar();
        tv.setText(chosen.isEmpty() ? getString(R.string.sd_start_jar_auto_value) : chosen);
    }

    private boolean isJarCandidate(File f) {
        if (f == null || !f.isFile()) return false;
        String n = f.getName().toLowerCase();
        return n.endsWith(".jar") && !n.contains("installer");
    }

    /** the jar the launcher would pick on its own right now, shown as the auto preview. */
    private File autoDetectStartJar() {
        File dir = new File(server.getServerDir());
        File[] files = dir.listFiles();
        if (files == null) return null;
        boolean forge = server.getType() == ServerInstance.Type.FORGE
                || server.getType() == ServerInstance.Type.NEOFORGE;
        File best = null;
        for (File f : files) {
            if (!isJarCandidate(f)) continue;
            String n = f.getName().toLowerCase();
            if (n.contains("paperclip")) continue;
            if (forge && !n.startsWith("forge") && !n.startsWith("neoforge")) continue;
            if (best == null
                    || (forge && f.lastModified() > best.lastModified())
                    || (!forge && n.compareTo(best.getName().toLowerCase()) < 0)) {
                best = f;
            }
        }
        return best;
    }

    /** every jar the server folder offers, root first and one level of subfolders. */
    private java.util.List<String> listServerJars() {
        java.util.List<String> out = new java.util.ArrayList<>();
        File dir = new File(server.getServerDir());
        File[] rootFiles = dir.listFiles();
        if (rootFiles == null) return out;
        java.util.Arrays.sort(rootFiles, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : rootFiles) if (isJarCandidate(f)) out.add(f.getName());

        File[] subs = dir.listFiles(File::isDirectory);
        if (subs == null) return out;
        java.util.Arrays.sort(subs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File sub : subs) {
            String n = sub.getName().toLowerCase();
            if (n.startsWith("world") || n.equals("libraries") || n.equals("mods") || n.equals("plugins")
                    || n.equals("logs") || n.equals("cache") || n.equals(".sys") || n.equals("config")
                    || n.equals("koda_transfer")) {
                continue;
            }
            File[] jars = sub.listFiles();
            if (jars == null) continue;
            java.util.Arrays.sort(jars, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : jars) if (isJarCandidate(f)) out.add(sub.getName() + "/" + f.getName());
        }
        return out;
    }

    private android.graphics.drawable.GradientDrawable jarRowBackground(boolean selected) {
        float d = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(selected ? 0xFF2A2226 : 0xFF1C1C22);
        bg.setCornerRadius(getResources().getDimension(R.dimen.koda_corner_radius));
        if (selected) bg.setStroke((int) Math.max(1, d), 0xFFFF8C38);
        return bg;
    }

    private void addStartJarRow(LinearLayout parent, final java.util.List<android.view.View> rows,
                                final java.util.List<String> values, String title, String sub, String value,
                                final String[] picked, final Runnable repaint) {
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int padH = (int) (14 * d);
        int padV = (int) (10 * d);
        row.setPadding(padH, padV, padH, padV);
        row.setClickable(true);
        row.setFocusable(true);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(0xFFF5F5F7);
        tvTitle.setTextSize(14);
        tvTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        row.addView(tvTitle);

        if (sub != null && !sub.isEmpty()) {
            TextView tvSub = new TextView(this);
            tvSub.setText(sub);
            tvSub.setTextColor(0xFF8A8A9A);
            tvSub.setTextSize(11);
            row.addView(tvSub);
        }

        row.setOnClickListener(v -> {
            picked[0] = value;
            repaint.run();
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        parent.addView(row, lp);
        rows.add(row);
        values.add(value);
    }

    /** pick the file the server launches, as the praetor sheet with the danger styling. */
    private void showStartJarPicker(TextView tvStartJar) {
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());
        sheet.setContentView(R.layout.sheet_praetor_jar);
        sheet.setCancelable(true);

        final float d = getResources().getDisplayMetrics().density;
        View root = sheet.findViewById(R.id.sheet_jar_root);
        if (root != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                        (int) (24 * d) + bottom);
                return insets;
            });
        }

        android.widget.TextView wordmark = sheet.findViewById(R.id.tv_praetor_wordmark);
        if (wordmark != null) {
            wordmark.setText(android.text.Html.fromHtml(
                    "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                    android.text.Html.FROM_HTML_MODE_LEGACY));
        }

        File autoJar = autoDetectStartJar();
        String autoName = autoJar != null ? autoJar.getName() : getString(R.string.sd_start_jar_none);
        TextView tvCurrent = sheet.findViewById(R.id.tv_jar_current);
        if (tvCurrent != null) {
            String current = server.getLauncherJar().isEmpty()
                    ? getString(R.string.sd_start_jar_auto) + " · " + autoName
                    : server.getLauncherJar();
            tvCurrent.setText(getString(R.string.sd_start_jar_current, current));
        }

        final String[] picked = { server.getLauncherJar() };
        LinearLayout options = sheet.findViewById(R.id.layout_jar_options);
        final java.util.List<android.view.View> rows = new java.util.ArrayList<>();
        final java.util.List<String> values = new java.util.ArrayList<>();

        final Runnable repaint = () -> {
            for (int i = 0; i < rows.size(); i++) {
                boolean selected = values.get(i).equals(picked[0]);
                rows.get(i).setBackground(jarRowBackground(selected));
            }
        };

        if (options != null) {
            addStartJarRow(options, rows, values, getString(R.string.sd_start_jar_auto),
                    autoName, "", picked, repaint);
            for (String rel : listServerJars()) {
                addStartJarRow(options, rows, values, rel, null, rel, picked, repaint);
            }
            repaint.run();
            // the sheet only takes the space the file list needs, a long list scrolls
            options.post(() -> {
                android.view.View scroll = sheet.findViewById(R.id.scroll_jar_options);
                if (scroll == null) return;
                int cap = (int) (216 * d);
                if (options.getHeight() > cap) {
                    scroll.getLayoutParams().height = cap;
                    scroll.requestLayout();
                }
            });
        }

        final MaterialButton apply = sheet.findViewById(R.id.btn_jar_apply);
        View cancel = sheet.findViewById(R.id.btn_jar_cancel);
        apply.setEnabled(false);
        apply.setText(getString(R.string.sd_start_jar_waiting, 5));

        final android.os.CountDownTimer timer = new android.os.CountDownTimer(5000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                apply.setText(getString(R.string.sd_start_jar_waiting,
                        (int) (millisUntilFinished / 1000)));
            }

            @Override
            public void onFinish() {
                apply.setText(R.string.sd_start_jar_apply);
                apply.setEnabled(true);
                eu.kodanetwork.mchost.util.KodaSheetMotion.pop(apply);
            }
        };
        timer.start();

        if (cancel != null) {
            cancel.setOnClickListener(v -> {
                timer.cancel();
                sheet.dismiss();
            });
        }
        apply.setOnClickListener(v -> {
            timer.cancel();
            server.setLauncherJar(picked[0]);
            repo.update(server);
            updateStartJarLabel(tvStartJar);
            sheet.dismiss();
            android.widget.Toast.makeText(this, getString(R.string.sd_start_jar_saved),
                    android.widget.Toast.LENGTH_LONG).show();
        });
        sheet.setOnDismissListener(x -> timer.cancel());

        sheet.show();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 300), 300);
        android.view.View jarTriangle = sheet.findViewById(R.id.tv_warning_triangle);
        if (jarTriangle != null) jarTriangle.setVisibility(android.view.View.GONE);
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(root);
    }

    /**
     * java runtime of this server, in the same sheet as the start-jar picker: same message,
     * same rows, same apply with the wait, so both launcher choices look the same.
     */
    private void showJavaRuntimePicker(final TextView tvJavaRuntime) {
        final float d = getResources().getDisplayMetrics().density;
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());
        sheet.setContentView(R.layout.sheet_praetor_jar);
        sheet.setCancelable(true);

        View root = sheet.findViewById(R.id.sheet_jar_root);
        if (root != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                        (int) (24 * d) + bottom);
                return insets;
            });
        }

        TextView wordmark = sheet.findViewById(R.id.tv_praetor_wordmark);
        if (wordmark != null) {
            wordmark.setText(android.text.Html.fromHtml(
                    "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                    android.text.Html.FROM_HTML_MODE_LEGACY));
        }
        // no warning triangle, the red apply and the wait carry the risk
        View triangle = sheet.findViewById(R.id.tv_warning_triangle);
        if (triangle != null) triangle.setVisibility(View.GONE);

        ((TextView) sheet.findViewById(R.id.tv_jar_title)).setText(getString(R.string.java_runtime_label));
        ((TextView) sheet.findViewById(R.id.tv_jar_message)).setText(getString(R.string.java_runtime_pick_message));
        View jarWarning = sheet.findViewById(R.id.tv_jar_warning);
        if (jarWarning != null) jarWarning.setVisibility(View.GONE);

        final String[] picked = {String.valueOf(server.getJavaRuntime())};
        String current = server.getJavaRuntime() == 0
                ? getString(R.string.java_runtime_auto,
                eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server))
                : getString(R.string.java_runtime_manual, server.getJavaRuntime());
        ((TextView) sheet.findViewById(R.id.tv_jar_current)).setText(
                getString(R.string.java_runtime_current, current));

        LinearLayout options = sheet.findViewById(R.id.layout_jar_options);
        final java.util.List<android.view.View> rows = new java.util.ArrayList<>();
        final java.util.List<String> values = new java.util.ArrayList<>();
        final Runnable repaint = () -> {
            for (int i = 0; i < rows.size(); i++) {
                boolean selected = values.get(i).equals(picked[0]);
                rows.get(i).setBackground(jarRowBackground(selected));
            }
        };

        if (options != null) {
            final int[] choices = {0, 8, 17, 21, 25};
            for (int choice : choices) {
                String label = choice == 0
                        ? getString(R.string.java_runtime_auto,
                        eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server))
                        : getString(R.string.java_runtime_manual, choice);
                addStartJarRow(options, rows, values, label,
                        choice == 0 ? getString(R.string.java_runtime_auto_desc) : null,
                        String.valueOf(choice), picked, repaint);
                if (runtimeNeedsDownload(choice)) OnlineFeatures.onlyOnline(rows.get(rows.size() - 1));
            }
            repaint.run();
        }

        final MaterialButton apply = sheet.findViewById(R.id.btn_jar_apply);
        View cancel = sheet.findViewById(R.id.btn_jar_cancel);
        apply.setEnabled(false);
        apply.setText(getString(R.string.sd_start_jar_waiting, 5));

        final android.os.CountDownTimer timer = new android.os.CountDownTimer(5000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                apply.setText(getString(R.string.sd_start_jar_waiting, (int) (millisUntilFinished / 1000)));
            }

            @Override
            public void onFinish() {
                apply.setText(R.string.sd_start_jar_apply);
                apply.setEnabled(true);
                eu.kodanetwork.mchost.util.KodaSheetMotion.pop(apply);
            }
        };
        timer.start();

        if (cancel != null) {
            cancel.setOnClickListener(v -> {
                timer.cancel();
                sheet.dismiss();
            });
        }
        apply.setOnClickListener(v -> {
            timer.cancel();
            int choice = Integer.parseInt(picked[0]);
            if (runtimeNeedsDownload(choice) && !OnlineFeatures.available(this)) {
                toast(getString(R.string.sd_toast_no_internet));
                return;
            }
            server.setJavaRuntime(choice);
            repo.update(server);
            updateJavaRuntimeLabel(tvJavaRuntime);
            sheet.dismiss();
            applyJavaRuntimeChange();
        });
        sheet.setOnDismissListener(x -> timer.cancel());

        sheet.show();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 300), 300);
        android.view.View runtimeRoot = sheet.findViewById(R.id.sheet_jar_root);
        if (runtimeRoot != null) runtimeRoot.post(() ->
                eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(runtimeRoot));
    }

    private void showJavaRuntimeInfo(int choice) {
        final int version = choice == 0
                ? eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server) : choice;
        final float d = getResources().getDisplayMetrics().density;

        com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0807);
        int pad = (int)(20 * d);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText(getString(R.string.jdk_info_title, version));
        title.setTextColor(0xFFFF6B00);
        title.setTextSize(13);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.12f);
        root.addView(title);

        java.util.function.BiConsumer<String, String> addRow = (label, value) -> {
            TextView tvLabel = new TextView(this);
            tvLabel.setText(label.toUpperCase());
            tvLabel.setTextColor(0xFF8A8A9A);
            tvLabel.setTextSize(10);
            tvLabel.setLetterSpacing(0.08f);
            tvLabel.setPadding(0, (int)(14 * d), 0, 0);
            root.addView(tvLabel);
            TextView tvValue = new TextView(this);
            tvValue.setText(value);
            tvValue.setTextColor(0xFFF0F0F0);
            tvValue.setTextSize(13);
            tvValue.setTextIsSelectable(true);
            root.addView(tvValue);
        };

        if (choice == 0) {
            TextView auto = new TextView(this);
            auto.setText(getString(R.string.jdk_info_auto, version));
            auto.setTextColor(0xFFB7AE9F);
            auto.setTextSize(12);
            auto.setPadding(0, (int)(10 * d), 0, 0);
            root.addView(auto);
        }

        if (version == 25) {
            addRow.accept(getString(R.string.jdk_info_file), "jre25 (assets, java-runtime)");
            addRow.accept(getString(R.string.jdk_info_status), getString(R.string.jdk_info_status_bundled));
        } else {
            addRow.accept(getString(R.string.jdk_info_file), eu.kodanetwork.mchost.util.RuntimeManager.runtimeFileName(version));
            String host = eu.kodanetwork.mchost.util.RuntimeManager.archiveHost(version);
            if (host != null) addRow.accept(getString(R.string.jdk_info_source), host);
            boolean installed = eu.kodanetwork.mchost.util.RuntimeManager.isRuntimeInstalled(this, version);
            addRow.accept(getString(R.string.jdk_info_status),
                    installed ? getString(R.string.jdk_info_status_installed) : getString(R.string.jdk_info_status_missing));

            if (installed) {
                final TextView sizeLabel = new TextView(this);
                sizeLabel.setText(getString(R.string.jdk_info_size).toUpperCase());
                sizeLabel.setTextColor(0xFF8A8A9A);
                sizeLabel.setTextSize(10);
                sizeLabel.setLetterSpacing(0.08f);
                sizeLabel.setPadding(0, (int)(14 * d), 0, 0);
                root.addView(sizeLabel);
                final TextView sizeValue = new TextView(this);
                sizeValue.setText(getString(R.string.jdk_info_calculating));
                sizeValue.setTextColor(0xFFF0F0F0);
                sizeValue.setTextSize(13);
                root.addView(sizeValue);
                final java.io.File dir = new java.io.File(getFilesDir(), "jre" + version);
                new Thread(() -> {
                    long bytes = eu.kodanetwork.mchost.util.RuntimeManager.dirSize(dir);
                    String text = String.format(java.util.Locale.US, "%.0f MB", bytes / 1048576.0);
                    runOnUiThread(() -> sizeValue.setText(text));
                }, "KodaJreSize").start();
            }

            String sha = eu.kodanetwork.mchost.util.RuntimeManager.expectedSha256(version);
            addRow.accept(getString(R.string.jdk_info_sha), sha != null ? sha : getString(R.string.jdk_info_sha_missing));
            if (sha != null) {
                MaterialButton copy = eu.kodanetwork.mchost.util.KodaButtons.dark(this, getString(R.string.jdk_info_copy));
                LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, (int)(40 * d));
                copyLp.topMargin = (int)(10 * d);
                final String shaFinal = sha;
                copy.setOnClickListener(v -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("sha256", shaFinal));
                    Toast.makeText(this, R.string.jdk_info_copied, Toast.LENGTH_SHORT).show();
                });
                root.addView(copy, copyLp);
            }
            addRow.accept(getString(R.string.jdk_info_path), new java.io.File(getFilesDir(), "jre" + version).getAbsolutePath());
        }

        TextView note = new TextView(this);
        note.setText(getString(R.string.jdk_info_verified_note));
        note.setTextColor(0xFF8A8A9A);
        note.setTextSize(11);
        note.setLineSpacing(0, 1.2f);
        note.setPadding(0, (int)(16 * d), 0, 0);
        root.addView(note);

        sheet.setContentView(scroll);
        eu.kodanetwork.mchost.util.SheetFix.apply(sheet);
        sheet.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, sheet);
    }

    /** applies a runtime change: restarts a running server, else pre-downloads the runtime. */
    private boolean runtimeNeedsDownload(int choice) {
        int version = choice == 0 ? eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server) : choice;
        return version != 25 && !eu.kodanetwork.mchost.util.RuntimeManager.isRuntimeInstalled(this, version);
    }

    private void applyJavaRuntimeChange() {
        int version = server.getJavaRuntime() != 0
                ? server.getJavaRuntime()
                : eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(server);
        boolean running = server.state == ServerInstance.State.ONLINE
                || server.state == ServerInstance.State.STARTING
                || server.state == ServerInstance.State.RESTARTING;
        if (running) {
            Toast.makeText(this, getString(R.string.java_runtime_restarting, version), Toast.LENGTH_SHORT).show();
            Intent kill = new Intent(this, KodaServerService.class);
            kill.setAction(KodaServerService.ACTION_KILL);
            kill.putExtra(KodaServerService.EXTRA_ID, server.getId());
            startService(kill);
            new Thread(() -> {
                int retries = 0;
                ServerInstance s = server;
                while (retries < 30) {
                    try { Thread.sleep(500); } catch (InterruptedException ignored) {}
                    s = repo.byId(server.getId());
                    if (s == null) return;
                    if (s.state == ServerInstance.State.OFFLINE || s.state == ServerInstance.State.CRASHED) break;
                    retries++;
                }
                Intent start = new Intent(ServerDetailActivity.this, KodaServerService.class);
                start.setAction(KodaServerService.ACTION_START);
                start.putExtra("id", server.getId());
                startService(start);
                
                runOnUiThread(() -> {
                    updateDash();
                    Toast.makeText(ServerDetailActivity.this, getString(R.string.java_runtime_updated,
                            getString(R.string.java_runtime_manual, version)), Toast.LENGTH_SHORT).show();
                });
            }).start();
        } else if (version != 25 && !eu.kodanetwork.mchost.util.RuntimeManager.isRuntimeInstalled(this, version)) {
            Intent w = new Intent(this, eu.kodanetwork.mchost.ui.DownloadJreActivity.class);
            w.putExtra("VERSION", version);
            startActivity(w);
            updateDash();
        } else {
            Toast.makeText(this, getString(R.string.java_runtime_updated,
                    getString(R.string.java_runtime_manual, version)), Toast.LENGTH_SHORT).show();
        }
    }

    private void updateSettingsSummary() {
        String addressLabel = server.isDatabase() ? "Verbindungs-Adresse:" : "Beitritts-Adresse:";
        String addressValue = server.isDatabase() ? "127.0.0.1 (Lokal)" : OnlineFeatures.address(this, server);

        String modpackLine = server.getModpackName().isEmpty()
                ? ""
                : "Modpack:   " + server.getModpackName() + "\n";

        tvSettingsInfo.setText(
            "Name:       " + server.getName() + "\n" +
            "Typ:        " + typeDisplayName() + " " + server.getVersion() + "\n" +
            modpackLine +
            "RAM:        " + server.getRamMB() + " MB\n" +
            "Port:       " + server.getPort() + "\n" +
            addressLabel + "\n" + addressValue + "\n\n" +
            getString(R.string.sd_file_path_label) + "\n" + server.getServerDir()
        );

    }

    private eu.kodanetwork.mchost.ui.widget.UltraModeCard ultraCard;

    /** device-aware RAM slider: stops up to the real device ceiling, live details and warnings. */
    private void setupRamSettings() {
        android.widget.SeekBar seekRam = findViewById(R.id.seek_settings_ram);
        TextView tvSettingsRam = findViewById(R.id.tv_settings_ram);
        TextView tvDetails = findViewById(R.id.tv_settings_ram_details);
        TextView tvWarning = findViewById(R.id.tv_settings_ram_warning);
        if (seekRam == null || tvSettingsRam == null) return;
        final java.util.List<Integer> steps = eu.kodanetwork.mchost.util.RamBudget.stepsMb(
                this, server.getId(), server.getRamMB(), server.isUltraPerformance());
        int currentMb = server.getRamMB();
        int targetIndex = 0;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i) <= currentMb) targetIndex = i;
        }
        seekRam.setMax(Math.max(0, steps.size() - 1));
        seekRam.setProgress(targetIndex);
        updateRamSettingsViews(currentMb, tvSettingsRam, tvDetails, tvWarning);
        seekRam.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                if (!fromUser || p < 0 || p >= steps.size()) return;
                int mb = steps.get(p);
                server.setRamMB(mb);
                repo.update(server);
                updateRamSettingsViews(mb, tvSettingsRam, tvDetails, tvWarning);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
    }

    private void updateRamSettingsViews(int mb, TextView tvValue, TextView tvDetails, TextView tvWarning) {
        boolean ultra = server.isUltraPerformance();
        long total = eu.kodanetwork.mchost.util.RamBudget.totalMb(this);
        long ceiling = eu.kodanetwork.mchost.util.RamBudget.maxSelectableMb(this, server.getId(), ultra);
        int level = eu.kodanetwork.mchost.util.RamBudget.level(this, mb, server.getId(), ultra);
        tvValue.setText(eu.kodanetwork.mchost.util.RamBudget.format(mb));
        tvValue.setTextColor(level >= 2 ? 0xFFFF6B6B : level == 1 ? 0xFFFFCC00 : 0xFFFF6B00);
        if (tvDetails != null) {
            tvDetails.setText(getString(R.string.ram_details_with_max,
                    eu.kodanetwork.mchost.util.RamBudget.formatLong(total),
                    eu.kodanetwork.mchost.util.RamBudget.percent(this, mb),
                    eu.kodanetwork.mchost.util.RamBudget.formatLong(
                            eu.kodanetwork.mchost.util.RamBudget.availMb(this)),
                    eu.kodanetwork.mchost.util.RamBudget.formatLong(ceiling)));
        }
        if (tvWarning != null) {
            String warning = null;
            if (mb > ceiling) {
                warning = getString(R.string.ram_warning_over,
                        eu.kodanetwork.mchost.util.RamBudget.formatLong(ceiling));
            } else if (level >= 2) {
                warning = getString(R.string.ram_warning_critical);
            } else if (level >= 1) {
                warning = getString(R.string.ram_warning_high);
            }
            if (warning == null) {
                tvWarning.setVisibility(android.view.View.GONE);
            } else {
                tvWarning.setText(warning);
                tvWarning.setTextColor(level >= 2 ? 0xFFFF6B6B : 0xFFFFCC00);
                tvWarning.setVisibility(android.view.View.VISIBLE);
            }
        }
    }

    /** Ultra Performance Mode: custom aurora card, warning sheet, burst animation, battery prompt. */
    private void setupUltraSettings() {
        ultraCard = findViewById(R.id.card_settings_ultra);
        if (ultraCard == null) return;
        ultraCard.setListener(enabled -> {
            if (enabled) {
                playUltraExplosion();
            } else {
                applyUltraEnabled(false);
            }
        });
        ultraCard.setActive(server.isUltraPerformance());
        ultraCard.setRunning(server.isRunning());
        updateUltraStatus(ultraCard);
    }

    /** full screen explosion: light tunnel + fast stroke text + extreme haptics, then enable ultra. */
    private void playUltraExplosion() {
        if (ultraCard == null) {
            applyUltraEnabled(true, true);
            return;
        }
        android.graphics.Rect rect = new android.graphics.Rect();
        ultraCard.getThrottleButtonScreenRect(rect);
        String title = getString(R.string.ultra_card_title);
        eu.kodanetwork.mchost.ui.widget.UltraExplosionOverlay.show(this, rect, title, () -> {
            if (isFinishing() || isDestroyed()) return;
            applyUltraEnabled(true, true);
        });
    }

    private void applyUltraEnabled(boolean enabled) {
        applyUltraEnabled(enabled, false);
    }

    private void applyUltraEnabled(boolean enabled, boolean afterExplosion) {
        if (server.isUltraPerformance() == enabled) {
            updateUltraStatus(ultraCard);
            return;
        }
        if (!afterExplosion) {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, enabled ? 90 : 40);
        }
        server.setUltraPerformance(enabled);
        repo.update(server);
        if (ultraCard != null) {
            ultraCard.setActive(enabled);
            if (!afterExplosion) {
                if (enabled) ultraCard.playActivation(); else ultraCard.playDeactivation();
            }
        }
        updateUltraStatus(ultraCard);
        setupRamSettings();
        if (enabled) {
            if (!afterExplosion) {
                Toast.makeText(this, R.string.ultra_warning_arming, Toast.LENGTH_SHORT).show();
            }
            h.postDelayed(this::askBatteryExemptionForUltra, afterExplosion ? 900 : 1300);
        }
        if (server.isRunning()) {
            try {
                Intent u = new Intent(this, eu.kodanetwork.mchost.service.KodaServerService.class);
                u.setAction(eu.kodanetwork.mchost.service.KodaServerService.ACTION_ULTRA_REFRESH);
                u.putExtra(eu.kodanetwork.mchost.service.KodaServerService.EXTRA_ID, server.getId());
                startService(u);
            } catch (Exception ignored) {
            }
        }
        updateDash();
    }

    private void updateUltraStatus(eu.kodanetwork.mchost.ui.widget.UltraModeCard card) {
        if (card == null) return;
        if (!server.isUltraPerformance()) {
            card.setRunning(server.isRunning());
            card.setActive(false);
            card.setBody(getString(R.string.ultra_performance_desc), 0xFFC9CBD8);
            return;
        }
        String maxRam = eu.kodanetwork.mchost.util.RamBudget.formatLong(
                eu.kodanetwork.mchost.util.RamBudget.absoluteMaxMb(this, true));
        String text = getString(R.string.ultra_status_on, maxRam);
        if (server.isRunning()) text = text + "\n" + getString(R.string.ultra_status_restart);
        card.setRunning(server.isRunning());
        card.setActive(true);
        card.setBody(text, 0xFFD6FFD0);
    }

    private void askBatteryExemptionForUltra() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) return;
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.ultra_battery_title)
                    .setMessage(R.string.ultra_battery_message)
                    .setPositiveButton(R.string.ultra_battery_open, (d, w) -> {
                        try {
                            Intent intent = new Intent(
                                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                            intent.setData(android.net.Uri.parse("package:" + getPackageName()));
                            startActivity(intent);
                        } catch (Exception ignored) {
                        }
                    })
                    .setNegativeButton(R.string.sd_action_cancel, null)
                    .show();
        } catch (Exception ignored) {
        }
    }

    private void setupSettings() {
        updateSettingsSummary();
        // java runtime selector (per server; auto = Fabric 21, everything else 25)
        View javaRuntimeRow = findViewById(R.id.layout_java_runtime);
        TextView tvJavaRuntime = findViewById(R.id.tv_java_runtime);
        if (javaRuntimeRow != null && tvJavaRuntime != null) {
            updateJavaRuntimeLabel(tvJavaRuntime);
            javaRuntimeRow.setOnClickListener(v -> showJavaRuntimePicker(tvJavaRuntime));
        }

        // start jar: the file the server really launches. automatic stays the default,
        // this is the way out when the installer left something the launcher cannot pick.
        View startJarRow = findViewById(R.id.layout_start_jar);
        TextView tvStartJar = findViewById(R.id.tv_start_jar);
        if (startJarRow != null && tvStartJar != null) {
            if (server.isDatabase()) {
                startJarRow.setVisibility(View.GONE);
            } else {
                updateStartJarLabel(tvStartJar);
                startJarRow.setOnClickListener(v -> showStartJarPicker(tvStartJar));
            }
        }

        // run script: a custom copy wins over the generated start_native.sh on the next start
        View runScriptRow = findViewById(R.id.layout_run_script);
        TextView tvRunScript = findViewById(R.id.tv_run_script);
        if (runScriptRow != null && tvRunScript != null) {
            if (server.isDatabase()) {
                runScriptRow.setVisibility(View.GONE);
            } else {
                updateRunScriptLabel(tvRunScript);
                runScriptRow.setOnClickListener(v -> showRunScriptSheet(tvRunScript));
            }
        }

        updateIntegrationStatus();
        
        // server icon
        android.widget.ImageView ivServerIcon = findViewById(R.id.iv_server_icon);
        View btnUploadIcon = findViewById(R.id.btn_upload_icon);
        View btnResetIcon = findViewById(R.id.btn_reset_icon);
        if (ivServerIcon != null && btnUploadIcon != null && btnResetIcon != null) {
            File currentIcon = new File(server.getServerDir(), "server-icon.png");
            if (currentIcon.exists()) {
                ivServerIcon.setImageBitmap(android.graphics.BitmapFactory.decodeFile(currentIcon.getAbsolutePath()));
            } else {
                ivServerIcon.setImageDrawable(null);
            }
            
            btnUploadIcon.setOnClickListener(v -> {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("image/*");
                iconPickerLauncher.launch(intent);
            });
            
            btnResetIcon.setOnClickListener(v -> {
                if (currentIcon.exists()) {
                    currentIcon.delete();
                    ivServerIcon.setImageDrawable(null);
                    Toast.makeText(this, getString(R.string.sd_toast_icon_removed), Toast.LENGTH_SHORT).show();
                }
            });
        }
        
        // RAM slider (device-aware ceiling, warnings) and Ultra Performance Mode
        setupRamSettings();
        setupUltraSettings();

        btnDlJar.setOnClickListener(v -> downloadJar());
        btnTermuxSetup.setVisibility(android.view.View.GONE);
        btnLinkDomain.setOnClickListener(v -> handleDomainLink());

        btnCreateInvite = findViewById(R.id.btn_create_invite);
        layoutInvites = findViewById(R.id.layout_invites);
        if (btnCreateInvite != null) {
            btnCreateInvite.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                showCreateInviteSheet();
            });
            loadInvites();
        }

        // the controls tilt in LiquidGlass, and only there
        if (eu.kodanetwork.mchost.util.ThemeHelper.isLiquidGlass(this)) {
            android.view.View[] controlsToTilt = new android.view.View[] {
                btnStart, btnStop, btnRestart, btnKill,
                btnDlJar, btnTermuxSetup, btnLinkDomain
            };
            for (android.view.View v : controlsToTilt) {
                if (v != null) {
                    TiltEffectHelper helper = new TiltEffectHelper(this, v, true);
                    tiltHelpers.add(helper);
                    helper.register(); // make it work right away, not on the next resume
                }
            }
        }



        android.widget.CompoundButton swBedrock = findViewById(R.id.switch_bedrock);
        View rowBedrock = findViewById(R.id.row_bedrock);
        if (swBedrock != null) {
            swBedrock.setChecked(server.isBedrockSupport());
            swBedrock.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) {
                    swBedrock.setChecked(false); // back off, no network
                    return;
                }
                boolean isChecked = swBedrock.isChecked();
                if (isChecked) {
                    if (server.getBedrockPort() > 0) {
                        server.setBedrockSupport(true);
                        repo.update(server);
                        patchServerPorts();
                        
                        updateBedrockDisplay();
                        triggerAddonRestart();
                    } else {
                        // no port yet, so allocate one
                        android.widget.Toast.makeText(this, getString(R.string.sd_toast_allocating_proxy), android.widget.Toast.LENGTH_SHORT).show();
                        new Thread(() -> {
                            try {
                                int allocatedPort = new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this).allocatePort("", server.getSubdomain(), "bedrock");
                                runOnUiThread(() -> {
                                    server.setBedrockPort(allocatedPort);
                                    server.setBedrockSupport(true);
                                    repo.update(server);
                                    
                                    updateBedrockDisplay();
                                    triggerAddonRestart();
                                });
                            } catch (Exception e) {
                                runOnUiThread(() -> {
                                    swBedrock.setChecked(false);
                                    if (e.getMessage() != null && e.getMessage().contains("ports_exhausted")) {
                                        eu.kodanetwork.mchost.ui.components.PraetorDialog.showApology(ServerDetailActivity.this, "P.R.A.E.T.O.R.", "Alle Bedrock Proxy-Ports sind derzeit belegt. Bitte versuche es später erneut.");
                                    } else {
                                        android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_error_prefix) + getFriendlyErrorMsg(e.getMessage()), android.widget.Toast.LENGTH_LONG).show();
                                    }
                                });
                            }
                        }).start();
                    }
                } else {
                    swBedrock.setChecked(true); // stay on, the warning dialog decides
                    showAddonWarningDialog("bedrock", swBedrock);
                }
            });
        }
        if (rowBedrock != null) {
            rowBedrock.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;
                showAddonOptions("bedrock", swBedrock);
            });
        }

        android.widget.CompoundButton swVoicechat = findViewById(R.id.switch_voicechat);
        View rowVoicechat = findViewById(R.id.row_voicechat);
        if (swVoicechat != null) {
            swVoicechat.setChecked(server.isVoicechat());
            swVoicechat.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) {
                    swVoicechat.setChecked(false); // back off, no network
                    return;
                }
                boolean isChecked = swVoicechat.isChecked();
                if (isChecked) {
                    if (server.getVoicechatPort() > 0) {
                        server.setVoicechat(true);
                        repo.update(server);
                        patchServerPorts();
                        triggerAddonRestart();
                    } else {
                        android.widget.Toast.makeText(this, getString(R.string.sd_toast_allocating_voice), android.widget.Toast.LENGTH_SHORT).show();
                        new Thread(() -> {
                            try {
                                int allocatedPort = new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this).allocatePort("", server.getSubdomain(), "voicechat");
                                runOnUiThread(() -> {
                                    server.setVoicechatPort(allocatedPort);
                                    server.setVoicechat(true);
                                    repo.update(server);
                                    triggerAddonRestart();
                                });
                            } catch (Exception e) {
                                runOnUiThread(() -> {
                                    swVoicechat.setChecked(false);
                                    if (e.getMessage() != null && e.getMessage().contains("ports_exhausted")) {
                                        eu.kodanetwork.mchost.ui.components.PraetorDialog.showApology(ServerDetailActivity.this, "P.R.A.E.T.O.R.", "Alle Voicechat Proxy-Ports sind derzeit belegt. Bitte versuche es später erneut.");
                                    } else {
                                        android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_error_prefix) + getFriendlyErrorMsg(e.getMessage()), android.widget.Toast.LENGTH_LONG).show();
                                    }
                                });
                            }
                        }).start();
                    }
                } else {
                    swVoicechat.setChecked(true); // stay on, the warning dialog decides
                    showAddonWarningDialog("voicechat", swVoicechat);
                }
            });
        }
        if (rowVoicechat != null) {
            rowVoicechat.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;
                showAddonOptions("voicechat", swVoicechat);
            });
        }

        // KodaDash web control addon (per-account beta flag from rpc_get_user_profile)
        boolean isPaperOrPurpur = server.getType() == ServerInstance.Type.PAPER || server.getType() == ServerInstance.Type.PURPUR;

        android.widget.CompoundButton swKodadash = findViewById(R.id.switch_kodadash);
        View rowKodadash = findViewById(R.id.row_kodadash);
        View dividerKodadash = findViewById(R.id.divider_kodadash);
        View rowMcp = findViewById(R.id.row_mcp);

        if (isPaperOrPurpur && swKodadash != null && rowKodadash != null) {
            eu.kodanetwork.mchost.util.KodaDashAccess.check(this, enabled -> {
                if (!enabled || isFinishing() || isDestroyed()) return;
                rowKodadash.setVisibility(View.VISIBLE);
                if (dividerKodadash != null) dividerKodadash.setVisibility(View.VISIBLE);
                if (rowMcp != null) {
                    rowMcp.setVisibility(View.VISIBLE);
                    rowMcp.setOnClickListener(v -> showMcpSheet(server));
                }

                swKodadash.setChecked(server.isKodadashSupport());
                swKodadash.setOnClickListener(v -> {
                    if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) {
                        swKodadash.setChecked(false);
                        return;
                    }
                    boolean isChecked = swKodadash.isChecked();
                    if (isChecked) {
                        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                            .setTitle("KodaDash Beta Warning")
                            .setMessage("KodaDash Web Control Panel is a Beta feature. It uses ~50MB extra RAM and might be unstable. Are you sure you want to enable it?")
                            .setPositiveButton("Enable", (dialog, which) -> {
                                if (server.getKodadashPort() > 0) {
                                    server.setKodadashSupport(true);
                                    repo.update(server);
                                    
                                    // push the existing port to Supabase
                                    new Thread(() -> {
                                        try {
                                            String patchPayload = "{\"kodadash_port\": " + server.getKodadashPort() + "}";
                                            String appUuid = eu.kodanetwork.mchost.App.getPrefs(ServerDetailActivity.this).getString("app_uuid", "");
                                            String rpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "") + "\", \"p_host\":\"" + server.getSubdomain() + "\", \"p_payload\": " + patchPayload + "}";
                                            okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
                                            okhttp3.Request patchReq = new okhttp3.Request.Builder()
                                                .url(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_server")
                                                .post(body)
                                                .addHeader("Content-Type", "application/json")
                                                .addHeader("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                                                .addHeader("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                                                .build();
                                            new okhttp3.OkHttpClient().newCall(patchReq).execute().close();
                                        } catch (Exception ignored) {}
                                    }).start();

                                    triggerAddonRestart();
                                } else {
                                    android.widget.Toast.makeText(this, "Allocating KodaDash Proxy Port...", android.widget.Toast.LENGTH_SHORT).show();
                                    new Thread(() -> {
                                        try {
                                            int allocatedPort = new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this).allocatePort("", server.getSubdomain(), "kodadash");
                                            runOnUiThread(() -> {
                                                server.setKodadashPort(allocatedPort);
                                                server.setKodadashSupport(true);
                                                repo.update(server);
                                                
                                                // push the new port to Supabase
                                                new Thread(() -> {
                                                    try {
                                                        String patchPayload = "{\"kodadash_port\": " + allocatedPort + "}";
                                                        String appUuid = eu.kodanetwork.mchost.App.getPrefs(ServerDetailActivity.this).getString("app_uuid", "");
                                                        String rpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "") + "\", \"p_host\":\"" + server.getSubdomain() + "\", \"p_payload\": " + patchPayload + "}";
                                                        okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
                                                        okhttp3.Request patchReq = new okhttp3.Request.Builder()
                                                            .url(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_server")
                                                            .post(body)
                                                            .addHeader("Content-Type", "application/json")
                                                            .addHeader("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                                                            .addHeader("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                                                            .build();
                                                        new okhttp3.OkHttpClient().newCall(patchReq).execute().close();
                                                    } catch (Exception ignored) {}
                                                }).start();
                                                triggerAddonRestart();
                                            });
                                        } catch (Exception e) {
                                            runOnUiThread(() -> {
                                                swKodadash.setChecked(false);
                                                android.widget.Toast.makeText(ServerDetailActivity.this, "Port Allocation Error: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                                            });
                                        }
                                    }).start();
                                }
                            })
                            .setNegativeButton("Cancel", (dialog, which) -> {
                                swKodadash.setChecked(false);
                            })
                            .setOnCancelListener(dialog -> swKodadash.setChecked(false))
                            .show();
                    } else {
                        server.setKodadashSupport(false);
                        repo.update(server);

                        // and drop the port in Supabase again
                        new Thread(() -> {
                            try {
                                String patchPayload = "{\"kodadash_port\": null}";
                                String appUuid = eu.kodanetwork.mchost.App.getPrefs(ServerDetailActivity.this).getString("app_uuid", "");
                                String rpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "") + "\", \"p_host\":\"" + server.getSubdomain() + "\", \"p_payload\": " + patchPayload + "}";
                                okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
                                okhttp3.Request patchReq = new okhttp3.Request.Builder()
                                    .url(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_server")
                                    .post(body)
                                    .addHeader("Content-Type", "application/json")
                                    .addHeader("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                                    .addHeader("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey())
                                    .build();
                                new okhttp3.OkHttpClient().newCall(patchReq).execute().close();
                            } catch (Exception ignored) {}
                        }).start();

                        triggerAddonRestart();
                    }
                });
            });
        }

        setupGameplaySettings();

        android.view.View btnExportZip = findViewById(R.id.btn_export_zip);
        if (btnExportZip != null) {
            btnExportZip.setOnClickListener(v -> exportZip());
        }

        android.view.View btnTransferDevice = findViewById(R.id.btn_transfer_device);
        if (btnTransferDevice != null) {
            btnTransferDevice.setOnClickListener(v -> startDeviceTransfer());
        }

        android.view.View btnHibernate = findViewById(R.id.btn_hibernate);
        if (btnHibernate != null) {
            btnHibernate.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(ServerDetailActivity.this)) return;
                if (server.state == ServerInstance.State.HIBERNATED) {
                    if (isFilesHibernatedPlaceholder()) {
                        showFilesRecoveryDialog();
                        return;
                    }
                    new Thread(() -> {
                        try {
                            runOnUiThread(() -> android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_waking_up), android.widget.Toast.LENGTH_SHORT).show());
                            eu.kodanetwork.mchost.utils.HibernationManager.wakeUpServer(this, server, repo);
                            runOnUiThread(() -> {
                                updateDash();
                                android.widget.Toast.makeText(this, getString(R.string.sd_toast_server_woken), android.widget.Toast.LENGTH_SHORT).show();
                            });
                        } catch (Exception e) {
                            if ("DNS_OCCUPIED".equals(e.getMessage())) {
                                runOnUiThread(() -> handleDnsOccupied());
                            } else {
                                runOnUiThread(() -> android.widget.Toast.makeText(this, getString(R.string.sd_toast_wakeup_error) + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show());
                            }
                        }
                    }).start();
                } else {
                    if (server.isRunning()) {
                        android.widget.Toast.makeText(this, getString(R.string.sd_toast_stop_server_first), android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    
                    showHibernateSheet();
                }
            });
        }
        
        android.view.View btnWakeUpDash = findViewById(R.id.btn_wake_up_dash);
        if (btnWakeUpDash != null) {
            btnWakeUpDash.setOnClickListener(v -> {
                if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(ServerDetailActivity.this)) return;
                if (isFilesHibernatedPlaceholder()) {
                    showFilesRecoveryDialog();
                    return;
                }
                new Thread(() -> {
                    try {
                        runOnUiThread(() -> android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_waking_up), android.widget.Toast.LENGTH_SHORT).show());
                        eu.kodanetwork.mchost.utils.HibernationManager.wakeUpServer(this, server, repo);
                        runOnUiThread(() -> {
                            updateDash();
                            android.widget.Toast.makeText(this, getString(R.string.sd_toast_server_woken), android.widget.Toast.LENGTH_SHORT).show();
                        });
                    } catch (Exception e) {
                        if ("DNS_OCCUPIED".equals(e.getMessage())) {
                            runOnUiThread(() -> handleDnsOccupied());
                        } else {
                            runOnUiThread(() -> android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_wakeup_error) + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show());
                        }
                    }
                }).start();
            });
        }

        btnDelServer.setOnClickListener(v -> {
            final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                    new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
            // same edge-to-edge window the network rules sheet uses, otherwise the nav bar
            // stays with the activity and shows up black
            setupWindowDecor(sheet.getWindow());
            sheet.setContentView(R.layout.sheet_praetor_confirm);
            sheet.setCancelable(true);
            final float sheetDensity = getResources().getDisplayMetrics().density;
            android.view.View sheetRoot = sheet.findViewById(R.id.sheet_root);
            if (sheetRoot != null) {
                androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(sheetRoot, (sheetView, insets) -> {
                    int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
                    sheetView.setPadding(sheetView.getPaddingLeft(), sheetView.getPaddingTop(),
                            sheetView.getPaddingRight(), (int) (24 * sheetDensity) + bottom);
                    return insets;
                });
            }

            android.widget.TextView wordmark = sheet.findViewById(R.id.tv_praetor_wordmark);
            if (wordmark != null) {
                wordmark.setText(android.text.Html.fromHtml(
                        "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                        android.text.Html.FROM_HTML_MODE_LEGACY));
            }
            android.widget.TextView delTitle = sheet.findViewById(R.id.tv_delete_title);
            if (delTitle != null && server.getName() != null && !server.getName().trim().isEmpty()) {
                delTitle.setText(getString(R.string.sd_delete_title_named, server.getName()));
            }

            android.widget.Button btnPos = sheet.findViewById(R.id.btn_dialog_delete);
            android.view.View btnNeg = sheet.findViewById(R.id.btn_dialog_cancel);

            btnPos.setEnabled(false);
            btnPos.setEnabled(false);

            android.os.CountDownTimer timer = new android.os.CountDownTimer(10000, 1000) {
                @Override
                public void onTick(long millisUntilFinished) {
                    btnPos.setText(String.format(getString(R.string.sd_delete_btn_waiting), (millisUntilFinished / 1000)));
                }

                @Override
                public void onFinish() {
                    btnPos.setText(getString(R.string.sd_delete_btn_ready));
                    btnPos.setEnabled(true);
                }
            };
            timer.start();

            btnNeg.setOnClickListener(v2 -> {
                timer.cancel();
                sheet.dismiss();
            });

            btnPos.setOnClickListener(v2 -> {
                btnPos.setEnabled(false);
                btnPos.setText("...");
                new Thread(() -> {
                    boolean hasNet = eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(ServerDetailActivity.this);
                    runOnUiThread(() -> {
                        if (hasNet) {
                            sheet.dismiss();
                            Intent intent = new Intent(ServerDetailActivity.this, DeleteServerActivity.class);
                            intent.putExtra("SERVER_ID", server.getId());
                            startActivity(intent);
                        } else {
                            btnPos.setEnabled(true);
                            btnPos.setText(getString(R.string.sd_delete_btn_ready));
                            android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_no_internet), android.widget.Toast.LENGTH_SHORT).show();
                        }
                    });
                }).start();
            });

            OnlineFeatures.dismissOffline(sheet);
            sheet.show();
            if (sheet.getWindow() != null) {
                sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    sheet.getWindow().setNavigationBarContrastEnforced(false);
                }
            }
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                    eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 300), 300);
            blinkWarning(sheet.findViewById(R.id.tv_warning_triangle));
            eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(sheet.findViewById(R.id.sheet_root));
        });
    }

    /** hibernate confirmation as a real bottom sheet: slides up, dismisses on outside tap. */
    private void showHibernateSheet() {
        if (!OnlineFeatures.available(this)) return;
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());
        sheet.setContentView(R.layout.sheet_praetor_hibernate);
        sheet.setCancelable(true);

        final float density = getResources().getDisplayMetrics().density;
        android.view.View sheetRoot = sheet.findViewById(R.id.sheet_hibernate_root);
        if (sheetRoot != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(sheetRoot, (sheetView, insets) -> {
                int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
                sheetView.setPadding(sheetView.getPaddingLeft(), sheetView.getPaddingTop(),
                        sheetView.getPaddingRight(), (int) (24 * density) + bottom);
                return insets;
            });
        }

        android.widget.TextView wordmark = sheet.findViewById(R.id.tv_praetor_title);
        if (wordmark != null) {
            wordmark.setText(android.text.Html.fromHtml(
                    "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                    android.text.Html.FROM_HTML_MODE_LEGACY));
        }

        android.view.View explain = sheet.findViewById(R.id.btn_praetor_explanation);
        if (explain != null) {
            explain.setOnClickListener(v -> new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.praetor_hibernate_title)
                    .setMessage(R.string.praetor_hibernate_explanation)
                    .setPositiveButton(android.R.string.ok, null)
                    .show());
        }

        final android.widget.Button confirm = sheet.findViewById(R.id.btn_praetor_confirm);
        android.view.View cancel = sheet.findViewById(R.id.btn_praetor_cancel);
        confirm.setEnabled(false);
        confirm.setText(getString(R.string.praetor_hibernate_btn_waiting, 10));

        final android.os.CountDownTimer[] timer = new android.os.CountDownTimer[1];
        timer[0] = new android.os.CountDownTimer(10000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                confirm.setText(getString(R.string.praetor_hibernate_btn_waiting,
                        (int) (millisUntilFinished / 1000)));
            }

            @Override
            public void onFinish() {
                confirm.setText(R.string.praetor_hibernate_confirm);
                confirm.setEnabled(true);
                eu.kodanetwork.mchost.util.KodaSheetMotion.pop(confirm);
            }
        };
        timer[0].start();

        if (cancel != null) {
            cancel.setOnClickListener(v -> {
                timer[0].cancel();
                sheet.dismiss();
            });
        }
        confirm.setOnClickListener(v -> {
            timer[0].cancel();
            sheet.dismiss();
            performHibernate();
        });
        sheet.setOnDismissListener(d -> timer[0].cancel());

        OnlineFeatures.dismissOffline(sheet);
        sheet.show();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 300), 300);
        blinkWarning(sheet.findViewById(R.id.tv_warning_triangle));
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(sheet.findViewById(R.id.sheet_hibernate_root));
    }

    /** the small red triangle blinks twice and then stays visible. */
    /**
     * risk is carried by the red button, the countdown and the double vibration. the
     * small triangle is gone from the destructive sheets on purpose.
     */
    private void blinkWarning(android.view.View triangle) {
        if (triangle != null) triangle.setVisibility(android.view.View.GONE);
    }

    /** runs the hibernation with the full screen progress overlay. */
    private void performHibernate() {
        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.setContentView(R.layout.dialog_hibernating);
        dialog.setCancelable(false);

        android.view.View topBar = findViewById(R.id.app_top_bar);
        if (topBar != null) topBar.setVisibility(android.view.View.INVISIBLE);
        dialog.show();

        new Thread(() -> {
            try {
                eu.kodanetwork.mchost.utils.HibernationManager.hibernateServer(this, server, repo);
                runOnUiThread(() -> {
                    try { dialog.dismiss(); } catch (Exception ignored) {}
                    if (topBar != null) topBar.setVisibility(android.view.View.VISIBLE);
                    updateDash();
                    android.widget.Toast.makeText(this, getString(R.string.status_hibernated), android.widget.Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    try { dialog.dismiss(); } catch (Exception ignored) {}
                    if (topBar != null) topBar.setVisibility(android.view.View.VISIBLE);
                    android.widget.Toast.makeText(this, getString(R.string.sd_toast_error_prefix) + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void deleteRecursively(File fileOrDirectory) {
        if (fileOrDirectory.isDirectory()) {
            File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        fileOrDirectory.delete();
    }

    private void triggerAddonRestart() {
        if (server.state == ServerInstance.State.ONLINE || server.state == ServerInstance.State.STARTING) {
            sendAction(KodaServerService.ACTION_RESTART);
        }
    }

    private void updateIntegrationStatus() {
        tvTermuxStatus.setText(getString(R.string.sd_native_mode_active));
        if (server.getDomainLink().isEmpty()) {
            tvDomainStatus.setText(getString(R.string.sd_domain_not_linked));
        } else {
            tvDomainStatus.setText("Domain: " + server.getDomainLink());
        }
    }

    // ── Plugins (Modrinth) ────────────────────────────────────────────────────

    private void setupPlugins() {
        EditText etSearch = findViewById(R.id.et_plugin_search);
        android.widget.ImageButton btnSearch = findViewById(R.id.btn_plugin_search);
        android.widget.ProgressBar pbPlugins = findViewById(R.id.pb_plugins);
        androidx.recyclerview.widget.RecyclerView rvPlugins = findViewById(R.id.rv_plugins);
        if (etSearch == null || rvPlugins == null) return;

        // one compact button: download icon = install, check icon = already installed
        final android.view.View installPane = findViewById(R.id.ll_plugin_install);
        final android.view.View installedPane = findViewById(R.id.ll_plugin_installed);
        final android.widget.FrameLayout modeHost = findViewById(R.id.fl_plugins_mode);
        if (modeHost != null && installPane != null && installedPane != null) {
            modeHost.removeAllViews();
            android.view.View modeToggle = makeAddonModeToggle(0, sel -> {
                if (sel != addonMode) {
                    installedFilter = "";
                    if (etSearch != null) etSearch.setText("");
                }
                addonMode = sel;
                installPane.setVisibility(sel == 0 ? View.VISIBLE : View.GONE);
                installedPane.setVisibility(sel == 1 ? View.VISIBLE : View.GONE);
                if (sel == 1) renderJarList();
            });
            modeHost.addView(modeToggle, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // CurseForge is only offered where mods make sense, plugin servers stay on Modrinth.
        ivAddonSource = findViewById(R.id.iv_addon_source);
        ivAddonSource2 = findViewById(R.id.iv_addon_source_2);
        android.view.View sourceButton = findViewById(R.id.btn_addon_source);
        boolean modded = server.getType() == ServerInstance.Type.FABRIC
                || server.getType() == ServerInstance.Type.FORGE
                || server.getType() == ServerInstance.Type.NEOFORGE;
        if (sourceButton != null) {
            if (modded) {
                addonSources = readAddonSources();
                sourceButton.setVisibility(View.VISIBLE);
                updateAddonSourceButton();
                sourceButton.setOnClickListener(v -> showAddonSourceSheet());
            } else {
                addonSources = new java.util.LinkedHashSet<>();
                addonSources.add("modrinth");
                sourceButton.setVisibility(View.GONE);
            }
        }

        etSearch.setHint(addonSearchHint());


        java.util.List<eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject> pluginList = new java.util.ArrayList<>();
        androidx.recyclerview.widget.RecyclerView.Adapter<?> pluginAdapter = new androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
            @Override public androidx.recyclerview.widget.RecyclerView.ViewHolder onCreateViewHolder(android.view.ViewGroup parent, int viewType) {
                View v = getLayoutInflater().inflate(R.layout.item_modrinth_project, parent, false);
                eu.kodanetwork.mchost.util.TerminalThemeHelper.applyThemeToView(v.getContext(), v);
                return new androidx.recyclerview.widget.RecyclerView.ViewHolder(v) {};
            }
            @Override public void onBindViewHolder(androidx.recyclerview.widget.RecyclerView.ViewHolder holder, int position) {
                eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject p = pluginList.get(position);
                
                android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(ServerDetailActivity.this);
                boolean lightMode = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(ServerDetailActivity.this);
                boolean isCyber = prefs.getBoolean("dev_cyber", false);
                int themeColor = prefs.getInt("app_theme_color", 0xFFFF6B00);
                eu.kodanetwork.mchost.util.ThemeHelper.applyToView(holder.itemView, lightMode, themeColor, isCyber);

                TextView tvTitle = holder.itemView.findViewById(R.id.tv_project_title);
                TextView tvAuthor = holder.itemView.findViewById(R.id.tv_project_author);
                TextView tvDesc = holder.itemView.findViewById(R.id.tv_project_desc);
                android.widget.ImageView ivIcon = holder.itemView.findViewById(R.id.iv_project_icon);
                android.widget.ImageButton btnDl = holder.itemView.findViewById(R.id.btn_project_download);
                android.widget.ProgressBar pbDl = holder.itemView.findViewById(R.id.pb_project_download);
                tvTitle.setText(p.title);
                tvAuthor.setText(("curseforge".equals(p.source) ? "CurseForge" : "Modrinth")
                        + " · by " + p.author);
                tvDesc.setText(p.description);
                eu.kodanetwork.mchost.util.ModrinthHelper.loadIcon(p.iconUrl, ivIcon);
                btnDl.setOnClickListener(v -> {
                    if (!OnlineFeatures.available(ServerDetailActivity.this)) return;
                    // a source change dismisses a sheet; ignore the trailing tap for a moment
                    if (System.currentTimeMillis() - addonSourceChangedAt < 500) return;
                    btnDl.setVisibility(View.GONE);
                    pbDl.setVisibility(View.VISIBLE);
                    downloadAddon(p, server, new eu.kodanetwork.mchost.util.ModrinthHelper.DownloadCallback() {
                        @Override public void onProgress(int percent) {}
                        @Override public void onDependencies(java.util.List<String> names) {
                            android.widget.Toast.makeText(ServerDetailActivity.this,
                                    getString(R.string.sd_toast_dependencies_installed,
                                            android.text.TextUtils.join(", ", names)),
                                    android.widget.Toast.LENGTH_LONG).show();
                        }
                        @Override public void onSuccess(java.io.File file) {
                            pbDl.setVisibility(View.GONE);
                            btnDl.setVisibility(View.VISIBLE);
                            showAddonRestartHint(file);
                        }
                        @Override public void onError(String err) {
                            pbDl.setVisibility(View.GONE);
                            btnDl.setVisibility(View.VISIBLE);
                            android.widget.Toast.makeText(ServerDetailActivity.this, "✗ " + err, android.widget.Toast.LENGTH_LONG).show();
                        }
                    });
                });
                
                holder.itemView.setOnClickListener(v -> {
                    if (!OnlineFeatures.available(ServerDetailActivity.this)) return;
                    if (System.currentTimeMillis() - addonSourceChangedAt < 500) return;
                    if ("curseforge".equals(p.source)) {
                        showCurseForgeVersions(p);
                        return;
                    }
                    // a loading dialog instead of pbDl, that spinner belongs to the download button
                    android.app.ProgressDialog pd = new android.app.ProgressDialog(ServerDetailActivity.this);
                    pd.setMessage(getString(R.string.sd_dialog_loading_versions));
                    pd.setCancelable(false);
                    pd.show();
                    
                    new Thread(() -> {
                        try {
                            String loader = server.getType().name().toLowerCase();
                            if (server.getType() == ServerInstance.Type.PURPUR) loader = "paper";
                            String mcVer = server.getVersion();
                            java.util.List<String> compLoaders = new java.util.ArrayList<>();
                            if (server.getType() == ServerInstance.Type.PAPER || server.getType() == ServerInstance.Type.PURPUR) {
                                compLoaders.add("paper");
                                compLoaders.add("spigot");
                                compLoaders.add("bukkit");
                            } else {
                                compLoaders.add(loader);
                            }
                            
                            org.json.JSONArray versions = null;
                            for (String l : compLoaders) {
                                String qL = java.net.URLEncoder.encode("[\"" + l + "\"]", "UTF-8");
                                String qG = java.net.URLEncoder.encode("[\"" + mcVer + "\"]", "UTF-8");
                                String u = "https://api.modrinth.com/v2/project/" + p.id + "/version?loaders=" + qL + "&game_versions=" + qG;
                                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                                conn.setRequestProperty("User-Agent", "KodaNetwork/3.0");
                                if (conn.getResponseCode() == 200) {
                                    java.io.InputStream is = conn.getInputStream();
                                    java.util.Scanner s = new java.util.Scanner(is).useDelimiter("\\A");
                                    versions = new org.json.JSONArray(s.hasNext() ? s.next() : "");
                                    is.close();
                                    if (versions.length() > 0) break;
                                }
                            }
                            
                            if (versions == null || versions.length() == 0) {
                                runOnUiThread(() -> {
                                    pd.dismiss();
                                    android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_no_compatible_version), android.widget.Toast.LENGTH_SHORT).show();
                                });
                                return;
                            }
                            
                            java.util.List<org.json.JSONObject> verObjs = new java.util.ArrayList<>();
                            for (int i = 0; i < versions.length(); i++) {
                                verObjs.add(versions.getJSONObject(i));
                            }
                            
                            runOnUiThread(() -> {
                                pd.dismiss();
                                final eu.kodanetwork.mchost.util.KodaSheet sheet =
                                        eu.kodanetwork.mchost.util.KodaSheet.create(
                                                ServerDetailActivity.this,
                                                getString(R.string.select_version));
                                sheet.tall();
                                for (org.json.JSONObject ver : verObjs) {
                                    String name = ver.optString("name",
                                            ver.optString("version_number", "Version"));
                                    String number = ver.optString("version_number", "");
                                    String type = ver.optString("version_type", "");
                                    String desc = type.isEmpty() ? number : type + " · " + number;
                                    sheet.row(name, desc, false, pick -> {
                                        sheet.sheet.dismiss();
                                        downloadModrinthVersion(p, ver, btnDl, pbDl);
                                    });
                                }
                                sheet.secondary(getString(R.string.praetor_action_cancel),
                                        vv -> sheet.sheet.dismiss());
                                OnlineFeatures.dismissOffline(sheet.sheet);
                                sheet.show();
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> {
                                pd.dismiss();
                                android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_loading_error), android.widget.Toast.LENGTH_SHORT).show();
                            });
                        }
                    }).start();
                });
            }
            @Override public int getItemCount() { return pluginList.size(); }
        };
        rvPlugins.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        rvPlugins.setAdapter(pluginAdapter);

        Runnable doSearch = () -> {
            if (!OnlineFeatures.available(this)) return;
            final String q = etSearch.getText().toString().trim();
            if (addonMode == 1) {
                installedFilter = q;
                renderJarList();
                if (pbPlugins != null) pbPlugins.setVisibility(View.GONE);
                return;
            }
            installedFilter = "";
            if (pbPlugins != null) pbPlugins.setVisibility(View.VISIBLE);
            final int gen = ++addonSearchGeneration;
            final java.util.List<eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject> combined =
                    new java.util.ArrayList<>();
            final int[] pending = {addonSources.size()};
            if (pending[0] == 0) {
                if (pbPlugins != null) pbPlugins.setVisibility(View.GONE);
                return;
            }

            final Runnable[] finish = new Runnable[1];
            finish[0] = () -> {
                if (gen != addonSearchGeneration) return;
                pluginList.clear();
                pluginList.addAll(combined);
                pluginAdapter.notifyDataSetChanged();
                if (pbPlugins != null) pbPlugins.setVisibility(View.GONE);
            };

            for (final String source : addonSources) {
                eu.kodanetwork.mchost.util.ModrinthHelper.SearchCallback callback =
                        new eu.kodanetwork.mchost.util.ModrinthHelper.SearchCallback() {
                    @Override public void onResult(java.util.List<eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject> results) {
                        if (gen != addonSearchGeneration) return;
                        combined.addAll(results);
                        if (--pending[0] == 0) finish[0].run();
                    }
                    @Override public void onError(String err) {
                        if (gen != addonSearchGeneration) return;
                        String provider = "curseforge".equals(source)
                                ? getString(R.string.addon_source_curseforge)
                                : getString(R.string.addon_source_modrinth);
                        String message = err;
                        if ("cf_403".equals(err)) message = getString(R.string.addon_source_key_error);
                        else if ("missing_key".equals(err)) message = getString(R.string.addon_source_missing_key);
                        Toast.makeText(ServerDetailActivity.this,
                                provider + ": " + message, Toast.LENGTH_LONG).show();
                        if (--pending[0] == 0) finish[0].run();
                    }
                };
                if ("curseforge".equals(source)) {
                    eu.kodanetwork.mchost.util.CurseForgeHelper.search(q, server, callback);
                } else {
                    eu.kodanetwork.mchost.util.ModrinthHelper.search(q, server.getType(), callback);
                }
            }
        };
        addonSearchAction = doSearch;
        if (btnSearch != null) {
            btnSearch.setOnClickListener(v -> doSearch.run());
        }
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            doSearch.run();
            return true;
        });

        // search once on open, that fills the list with the popular stuff
        doSearch.run();
    }
    
    private String getFriendlyErrorMsg(String msg) {
        if (msg == null) return getString(R.string.error_unknown);
        if (msg.contains("Connection refused")) return getString(R.string.error_connection_refused);
        if (msg.contains("timeout")) return getString(R.string.error_timeout);
        if (msg.contains("ports_exhausted")) return getString(R.string.error_ports_exhausted);
        if (msg.contains("DNS_OCCUPIED")) return getString(R.string.error_dns_occupied);
        if (msg.contains("profanity_detected")) return getString(R.string.error_profanity_detected);
        if (msg.contains("invalid_characters")) return getString(R.string.error_invalid_characters);
        if (msg.contains("length_invalid")) return getString(R.string.error_length_invalid);
        return msg;
    }

    private void handleDomainLink() {
        if (!OnlineFeatures.available(this)) return;
        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(this)) return;

        long lastChange = eu.kodanetwork.mchost.App.getPrefs(this).getLong("last_join_change_" + server.getId(), 0);
        if (System.currentTimeMillis() - lastChange < 24 * 60 * 60 * 1000L) {
            Toast.makeText(this, getString(R.string.sd_toast_subdomain_limit), Toast.LENGTH_LONG).show();
            return;
        }

        final com.google.android.material.bottomsheet.BottomSheetDialog dialog =
                inflateSheet(R.layout.dialog_join_address, true);

        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
        ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_title)).setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_subtitle)).setText(R.string.change_join_address);
        ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_message)).setText(R.string.praetor_message_change_domain);

        android.widget.EditText input = dialog.findViewById(R.id.et_dialog_input);
        if (server.getSubdomain() != null) input.setText(server.getSubdomain());

        // --- base domain toggle (same sliding-pill style as the create screen) ---
        final String[] selectedDomain = {server.getBaseDomain()};
        android.widget.TextView btnKn = dialog.findViewById(R.id.btn_join_kodanetwork);
        android.widget.TextView btnKs = dialog.findViewById(R.id.btn_join_kodaserv);
        android.view.View wrapKn = dialog.findViewById(R.id.wrapper_join_kodanetwork);
        android.view.View wrapKs = dialog.findViewById(R.id.wrapper_join_kodaserv);
        android.view.View pill = dialog.findViewById(R.id.pill_join_domain);
        android.widget.TextView suffix = dialog.findViewById(R.id.tv_dialog_suffix);

        final Runnable[] updateDomainUi = {null};
        updateDomainUi[0] = () -> {
            boolean kn = "kodanetwork.eu".equals(selectedDomain[0]);
            btnKn.setTextColor(kn ? 0xFFFFFFFF : 0xFF888899);
            btnKs.setTextColor(kn ? 0xFF888899 : 0xFFFFFFFF);
            suffix.setText("." + selectedDomain[0]);
            android.view.View activeWrapper = kn ? wrapKn : wrapKs;
            activeWrapper.post(() -> {
                pill.animate()
                        .translationX(activeWrapper.getX())
                        .setDuration(200)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
                android.view.ViewGroup.LayoutParams params = pill.getLayoutParams();
                params.width = activeWrapper.getWidth();
                pill.requestLayout();
            });
        };
        android.view.View.OnClickListener domainListener = v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            selectedDomain[0] = v.getId() == R.id.wrapper_join_kodaserv || v.getId() == R.id.btn_join_kodaserv
                    ? "kodaserv.eu" : "kodanetwork.eu";
            updateDomainUi[0].run();
        };
        btnKn.setOnClickListener(domainListener);
        btnKs.setOnClickListener(domainListener);
        wrapKn.setOnClickListener(domainListener);
        wrapKs.setOnClickListener(domainListener);
        // place the pill once the layout is done
        wrapKn.post(() -> {
            android.view.View activeWrapper = "kodanetwork.eu".equals(selectedDomain[0]) ? wrapKn : wrapKs;
            pill.setTranslationX(activeWrapper.getX());
            android.view.ViewGroup.LayoutParams params = pill.getLayoutParams();
            params.width = activeWrapper.getWidth();
            pill.requestLayout();
        });

        // --- step views ---
        final android.widget.TextView[] stepIcons = {
                dialog.findViewById(R.id.step_icon_1), dialog.findViewById(R.id.step_icon_2),
                dialog.findViewById(R.id.step_icon_3), dialog.findViewById(R.id.step_icon_4)};
        final android.widget.TextView[] stepTexts = {
                dialog.findViewById(R.id.step_text_1), dialog.findViewById(R.id.step_text_2),
                dialog.findViewById(R.id.step_text_3), dialog.findViewById(R.id.step_text_4)};
        final android.view.View inputPhase = dialog.findViewById(R.id.layout_join_input_phase);
        final android.view.View stepsPhase = dialog.findViewById(R.id.layout_join_steps_phase);
        final com.google.android.material.button.MaterialButton btnConfirm = dialog.findViewById(R.id.btn_dialog_confirm);
        final com.google.android.material.button.MaterialButton btnCancel = dialog.findViewById(R.id.btn_dialog_cancel);

        final int ST_ACTIVE = 0, ST_OK = 1, ST_FAIL = 2, ST_PENDING = 3;
        //noinspection Convert2Lambda
        final java.util.function.BiConsumer<Integer, Integer>[] setStep = new java.util.function.BiConsumer[1];
        setStep[0] = (idx, state) -> runOnUiThread(() -> {
            android.widget.TextView icon = stepIcons[idx];
            android.widget.TextView text = stepTexts[idx];
            if (state == ST_ACTIVE) {
                icon.setText("•"); icon.setTextColor(0xFFFF6B00);
                text.setTextColor(0xFFF0F0F0);
            } else if (state == ST_OK) {
                icon.setText("✓"); icon.setTextColor(0xFF00E676);
                text.setTextColor(0xFFF0F0F0);
                icon.setScaleX(0.3f); icon.setScaleY(0.3f);
                icon.animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(new android.view.animation.OvershootInterpolator()).start();
            } else if (state == ST_FAIL) {
                icon.setText("✗"); icon.setTextColor(0xFFFF3344);
                text.setTextColor(0xFFFF3344);
            } else {
                icon.setText("•"); icon.setTextColor(0xFF555566);
                text.setTextColor(0xFF555566);
            }
        });

        stepTexts[0].setText(getString(R.string.join_step_dns_delete));
        stepTexts[1].setText(getString(R.string.join_step_dns_create));
        stepTexts[2].setText(getString(R.string.join_step_db));
        stepTexts[3].setText(getString(R.string.join_step_done));
        for (int i = 1; i < 4; i++) setStep[0].accept(i, ST_PENDING);

        dialog.setCancelable(true);
        btnCancel.setOnClickListener(v -> dialog.dismiss());

        btnConfirm.setOnClickListener(v -> {
            String newSubdomain = input.getText().toString().trim().toLowerCase();
            if (!newSubdomain.matches("^[a-z0-9-]+$") || newSubdomain.length() < 3) {
                Toast.makeText(this, getString(R.string.sd_toast_invalid_address_length), Toast.LENGTH_SHORT).show();
                return;
            }
            if (newSubdomain.equals(server.getSubdomain()) && selectedDomain[0].equals(server.getBaseDomain())) {
                Toast.makeText(this, getString(R.string.sd_toast_invalid_address), Toast.LENGTH_SHORT).show();
                return;
            }
            String newBaseDomain = selectedDomain[0];
            // slide into the steps phase with a small transition
            inputPhase.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                inputPhase.setVisibility(android.view.View.GONE);
                stepsPhase.setAlpha(0f);
                stepsPhase.setVisibility(android.view.View.VISIBLE);
                stepsPhase.animate().alpha(1f).setDuration(200).start();
            }).start();
            btnConfirm.setVisibility(android.view.View.GONE);
            btnCancel.setEnabled(false);

            io.execute(() -> {
                String oldSubdomain = server.getSubdomain();
                String oldBaseDomain = server.getBaseDomain();
                boolean oldDnsDeleted = false;
                boolean newDnsCreated = false;
                // the VPS proxy is the DNS target, exactly like every other link flow
                String target = eu.kodanetwork.mchost.security.PraetorSecurity.getBoreHost();
                try {
                    target = java.net.InetAddress.getByName(target).getHostAddress();
                } catch (Exception ignored) { /* plain hostname is fine for the record */ }
                int port = server.getPort();
                eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient client =
                        new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this);
                try {
                    // step 1: delete the old DNS entry (old zone)
                    setStep[0].accept(0, ST_ACTIVE);
                    if (oldSubdomain != null && !oldSubdomain.isEmpty()) {
                        client.deleteDnsLink("", oldSubdomain, oldBaseDomain);
                    }
                    oldDnsDeleted = true;
                    setStep[0].accept(0, ST_OK);

                    // step 2: create the new DNS entry (new zone)
                    setStep[0].accept(1, ST_ACTIVE);
                    client.createDnsLink("", newSubdomain, newBaseDomain, target, port, "tcp");
                    newDnsCreated = true;
                    setStep[0].accept(1, ST_OK);

                    // step 3: sync the database
                    setStep[0].accept(2, ST_ACTIVE);
                    if (!patchServerHostInSupabase(oldSubdomain, newSubdomain, newBaseDomain)) {
                        throw new IllegalStateException("DB sync failed");
                    }
                    setStep[0].accept(2, ST_OK);

                    // all network steps are done, now the local state catches up
                    String domain = newSubdomain + "." + newBaseDomain;
                    server.setDomainLink(domain);
                    server.setSubdomain(newSubdomain);
                    server.setBaseDomain(newBaseDomain);
                    repo.update(server);
                    eu.kodanetwork.mchost.App.getPrefs(this).edit()
                            .putLong("last_join_change_" + server.getId(), System.currentTimeMillis()).apply();

                    setStep[0].accept(3, ST_OK);
                    runOnUiThread(() -> {
                        tvDomainStatus.setText("Domain: " + server.getDomainLink());
                        updateJoinAddressDisplay();
                        Toast.makeText(this, getString(R.string.sd_toast_subdomain_updated), Toast.LENGTH_SHORT).show();
                    });
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(dialog::dismiss, 900);
                } catch (Exception e) {
                    int failedIdx = !oldDnsDeleted ? 0 : (!newDnsCreated ? 1 : 2);
                    setStep[0].accept(failedIdx, ST_FAIL);
                    // roll back everything that already went through, in reverse order
                    runOnUiThread(() -> stepTexts[failedIdx].setText(getString(R.string.join_rollback)));
                    try { if (newDnsCreated) client.deleteDnsLink("", newSubdomain, newBaseDomain); } catch (Exception ignored) {}
                    try { if (oldDnsDeleted) client.createDnsLink("", oldSubdomain, oldBaseDomain, target, port, "tcp"); } catch (Exception ignored) {}
                    String msg = e.getMessage() == null ? "unknown" : e.getMessage();
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("HTTP (\\d{3})").matcher(msg);
                    int code = m.find() ? Integer.parseInt(m.group(1)) : 0;
                    String apiMsg = msg.contains(":") ? msg.substring(msg.indexOf(":") + 1).trim() : msg;
                    int fCode = code;
                    runOnUiThread(() -> {
                        stepTexts[failedIdx].setText(getString(R.string.join_failed_rolled_back, fCode, apiMsg));
                        btnCancel.setEnabled(true);
                        tvDomainStatus.setText("Domain: " + server.getSubdomain() + "." + server.getBaseDomain());
                    });
                }
            });
        });
        OnlineFeatures.dismissOffline(dialog);
        dialog.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, dialog);
        android.view.View domainContainer = dialog.findViewById(R.id.container_join_domain);
        if (domainContainer != null) {
            domainContainer.post(() -> {
                if (updateDomainUi[0] != null) updateDomainUi[0].run();
            });
        }
    }

    // ── guest invite links (share the server with friends) ──────────────

    private static final String INVITE_BASE_URL = "https://host.kodanetwork.eu/invite/";

    /** device authorised rpc call, returns the raw JSON body. */
    private String postRpc(String fn, org.json.JSONObject params) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/" + fn).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        String key = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
        conn.setRequestProperty("apikey", key);
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setDoOutput(true);
        conn.getOutputStream().write(params.toString().getBytes());
        int code = conn.getResponseCode();
        java.io.InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = in.read(buf)) > 0) sb.append(new String(buf, 0, len, java.nio.charset.StandardCharsets.UTF_8));
            in.close();
        }
        conn.disconnect();
        if (code >= 400) throw new Exception(sb.toString());
        return sb.toString().trim();
    }

    private org.json.JSONObject inviteParams() throws org.json.JSONException {
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        return new org.json.JSONObject()
                .put("p_app_uuid", prefs.getString("app_uuid", ""))
                .put("p_device_token", prefs.getString("device_token", ""))
                .put("p_host", server.getSubdomain());
    }

    private void loadInvites() {
        if (!OnlineFeatures.available(this)) return;
        if (layoutInvites == null || server == null) return;
        new Thread(() -> {
            org.json.JSONArray arr = new org.json.JSONArray();
            try {
                arr = new org.json.JSONArray(postRpc("rpc_list_server_invites", inviteParams()));
            } catch (Exception ignored) { /* offline: show the empty state */ }
            final org.json.JSONArray rows = arr;
            runOnUiThread(() -> renderInvites(rows));
        }, "KodaInvites").start();
    }

    /** rows are built here, the card itself lives in the layout. */
    private void renderInvites(org.json.JSONArray arr) {
        if (layoutInvites == null) return;
        layoutInvites.removeAllViews();
        float d = getResources().getDisplayMetrics().density;
        if (arr.length() == 0) {
            android.widget.TextView empty = new android.widget.TextView(this);
            empty.setText(getString(R.string.share_list_empty));
            empty.setTextColor(0xFF8A8A9A);
            empty.setTextSize(12);
            layoutInvites.addView(empty);
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String token = o.optString("token", "");
            final String url = INVITE_BASE_URL + token;
            int uses = o.optInt("uses", 0);
            int maxUses = o.optInt("max_uses", 0);
            String expiresAt = o.isNull("expires_at") ? "" : o.optString("expires_at", "");
            String expiry = expiresAt.length() >= 10
                    ? getString(R.string.share_expires_in, expiresAt.substring(0, 10))
                    : getString(R.string.share_expires_never);
            String usesText = maxUses > 0 ? (uses + "/" + maxUses) : String.valueOf(uses);
            String meta = getString(R.string.share_row_meta, usesText, expiry);
            if (o.optBoolean("can_control", false)) {
                meta = meta + " · " + getString(R.string.share_row_control);
            }

            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            android.widget.LinearLayout.LayoutParams rowLp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = (int) (12 * d);
            row.setLayoutParams(rowLp);

            android.widget.LinearLayout texts = new android.widget.LinearLayout(this);
            texts.setOrientation(android.widget.LinearLayout.VERTICAL);
            texts.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            android.widget.TextView tvUrl = new android.widget.TextView(this);
            tvUrl.setText(url);
            tvUrl.setTextColor(0xFFF0F0F0);
            tvUrl.setTextSize(12);
            tvUrl.setTypeface(android.graphics.Typeface.MONOSPACE);
            tvUrl.setMaxLines(1);
            tvUrl.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            android.widget.TextView tvMeta = new android.widget.TextView(this);
            tvMeta.setText(meta);
            tvMeta.setTextColor(0xFF8A8A9A);
            tvMeta.setTextSize(10);
            texts.addView(tvUrl);
            texts.addView(tvMeta);
            row.addView(texts);

            android.widget.TextView btnRevoke = new android.widget.TextView(this);
            btnRevoke.setText("✕");
            btnRevoke.setTextColor(0xFFFF6666);
            btnRevoke.setTextSize(16);
            btnRevoke.setPadding((int) (12 * d), (int) (6 * d), (int) (4 * d), (int) (6 * d));
            btnRevoke.setContentDescription(getString(R.string.share_revoke));
            row.addView(btnRevoke);

            texts.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                copyToClipboard(getString(R.string.share_copied_label), url);
            });
            btnRevoke.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                new Thread(() -> {
                    try {
                        postRpc("rpc_revoke_server_invite", inviteParams().put("p_token", token));
                        runOnUiThread(() -> {
                            android.widget.Toast.makeText(this, getString(R.string.share_revoked),
                                    android.widget.Toast.LENGTH_SHORT).show();
                            loadInvites();
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> android.widget.Toast.makeText(this, getString(R.string.share_create_failed),
                                android.widget.Toast.LENGTH_LONG).show());
                    }
                }, "KodaInviteRevoke").start();
            });

            layoutInvites.addView(row);
        }
    }

    private void showCreateInviteSheet() {
        if (!OnlineFeatures.available(this)) return;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.share_sheet_title));

        final int[] hours = {168};
        sheet.label(getString(R.string.share_validity_label));
        android.widget.FrameLayout validityPill = makePillSwitch(
                new String[]{getString(R.string.share_hours_24), getString(R.string.share_days_7),
                        getString(R.string.share_days_30), getString(R.string.share_unlimited)},
                1, sel -> hours[0] = new int[]{24, 168, 720, 0}[sel]);
        sheet.add(validityPill, 44);

        final int[] maxUses = {0};
        sheet.label(getString(R.string.share_uses_label));
        android.widget.FrameLayout usesPill = makePillSwitch(
                new String[]{getString(R.string.share_unlimited), getString(R.string.share_once)},
                0, sel -> maxUses[0] = sel == 0 ? 0 : 1);
        sheet.add(usesPill, 44);

        final boolean[] withControl = {false};
        sheet.label(getString(R.string.share_perm_label));
        android.widget.FrameLayout permPill = makePillSwitch(
                new String[]{getString(R.string.share_perm_join), getString(R.string.share_perm_control)},
                0, sel -> withControl[0] = sel == 1);
        sheet.add(permPill, 44);

        final com.google.android.material.button.MaterialButton create = sheet.primary(
                getString(R.string.share_create_button), null);
        create.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
            create.setEnabled(false);
            new Thread(() -> {
                try {
                    String raw = postRpc("rpc_create_server_invite", inviteParams()
                            .put("p_hours", hours[0]).put("p_max_uses", maxUses[0])
                            .put("p_can_control", withControl[0]));
                    String token = raw.replace("\"", "").trim();
                    final String url = INVITE_BASE_URL + token;
                    runOnUiThread(() -> {
                        copyToClipboard(getString(R.string.share_copied_label), url);
                        sheet.sheet.dismiss();
                        loadInvites();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        create.setEnabled(true);
                        android.widget.Toast.makeText(this, getString(R.string.share_create_failed),
                                android.widget.Toast.LENGTH_LONG).show();
                    });
                }
            }, "KodaInviteCreate").start();
        });

        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    /** patches host (+ base_domain) of the koda_servers row so the DB matches the app. */
    private boolean patchServerHostInSupabase(String oldHost, String newHost, String baseDomain) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                org.json.JSONObject payload = new org.json.JSONObject().put("host", newHost);
                if (baseDomain != null) payload.put("base_domain", baseDomain);
                org.json.JSONObject body = new org.json.JSONObject()
                        .put("p_app_uuid", eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", ""))
                        .put("p_device_token", eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", ""))
                        .put("p_host", oldHost)
                        .put("p_payload", payload);
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                        eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_server").openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                conn.setRequestProperty("Authorization", "Bearer " +
                        eu.kodanetwork.mchost.network.supabase.SupabaseAuth.getSessionToken(this));
                conn.setRequestProperty("Prefer", "return=minimal");
                conn.setDoOutput(true);
                conn.getOutputStream().write(body.toString().getBytes());
                int code = conn.getResponseCode();
                conn.disconnect();
                if (code == 401 && attempt == 0) {
                    eu.kodanetwork.mchost.network.supabase.SupabaseAuth.refreshTokenSync(this);
                    continue;
                }
                if (code >= 200 && code < 300) return true;
                android.util.Log.w("ServerDetail", "patchServerHost HTTP " + code);
            } catch (Exception e) {
                android.util.Log.e("ServerDetail", "patchServerHost error", e);
            }
        }
        return false;
    }

    /** header heights: the tab bar shrinks while the content is scrolled down. */
    private static final int TAB_BAR_EXPANDED_DP = 44;
    private boolean headersCollapsed = false;

    /**
     * shrinks the tab bar (DASHBOARD, CONSOLE, ...) while the content is scrolled down and grows it
     * back at the top, so more of the page is visible while reading.
     */
    private void attachHeaderCollapse(android.view.View scrollable) {
        if (scrollable == null) return;
        final android.view.View tabBar = findViewById(R.id.tabs);
        if (tabBar == null) return;
        final float d = getResources().getDisplayMetrics().density;
        if (scrollable instanceof androidx.recyclerview.widget.RecyclerView) {
            ((androidx.recyclerview.widget.RecyclerView) scrollable).addOnScrollListener(
                    new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                        @Override
                        public void onScrolled(androidx.recyclerview.widget.RecyclerView rv, int dx, int dy) {
                            if (dy > 4) setHeadersCollapsed(true, d);
                            else if (!rv.canScrollVertically(-1)) setHeadersCollapsed(false, d);
                        }
                    });
        } else {
            scrollable.setOnScrollChangeListener(new android.view.View.OnScrollChangeListener() {
                @Override
                public void onScrollChange(android.view.View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
                    if (scrollY > oldScrollY + 4) setHeadersCollapsed(true, d);
                    else if (scrollY <= 2) setHeadersCollapsed(false, d);
                }
            });
        }
    }

    /** closes the tab bar completely while the content is scrolled down. */
    private void setHeadersCollapsed(boolean collapsed, float d) {
        // in fullscreen the chrome stays away, whatever the scroll position wants
        final boolean collapseNow = consoleFullscreen || collapsed;
        if (collapseNow == headersCollapsed) return;
        headersCollapsed = collapseNow;
        final android.view.View tabBar = findViewById(R.id.tabs);
        if (tabBar == null) return;

        final int expanded = (int) (TAB_BAR_EXPANDED_DP * d);
        android.animation.ValueAnimator animator;
        if (collapseNow) {
            animator = android.animation.ValueAnimator.ofInt(tabBar.getHeight() == 0 ? expanded : tabBar.getHeight(), 0);
        } else {
            tabBar.setVisibility(android.view.View.VISIBLE);
            animator = android.animation.ValueAnimator.ofInt(0, expanded);
        }
        animator.setDuration(160);
        animator.addUpdateListener(a -> {
            android.view.ViewGroup.LayoutParams lp = tabBar.getLayoutParams();
            lp.height = (Integer) a.getAnimatedValue();
            tabBar.setLayoutParams(lp);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (collapseNow) {
                    tabBar.setVisibility(android.view.View.GONE);
                } else {
                    android.view.ViewGroup.LayoutParams lp = tabBar.getLayoutParams();
                    lp.height = expanded;
                    tabBar.setLayoutParams(lp);
                }
            }
        });
        animator.start();
    }

    /** shows or hides the round button that jumps back to the newest console line. */
    private void updateScrollButton() {
        android.view.View button = findViewById(R.id.btn_console_scroll_bottom);
        if (button != null) {
            button.setVisibility(consoleAutoScroll ? android.view.View.GONE : android.view.View.VISIBLE);
        }
    }

    /** scrolls the console to the newest line without stealing the keyboard focus. */
    private void scrollConsoleToBottom() {
        if (scrollLog == null) return;
        consoleScrollByApp = true;
        scrollLog.post(() -> {
            android.view.View child = scrollLog.getChildAt(scrollLog.getChildCount() - 1);
            if (child != null) scrollLog.smoothScrollTo(0, child.getHeight());
        });
        scrollLog.postDelayed(() -> consoleScrollByApp = false, 600);
    }

    /**
     * automation card: the scheduled jobs of this server.
     *
     * the jobs live in the app (filesDir/schedules) and are executed by the hosting service, so
     * this works without the dashboard plugin. KodaDash only mirrors the list for display.
     */
    private void setupScheduleCard() {
        android.view.View add = findViewById(R.id.btn_schedule_add);
        if (add != null) add.setOnClickListener(v -> showScheduleEditor(null));
        renderScheduleList();
    }

    private void renderScheduleList() {
        android.widget.LinearLayout list = findViewById(R.id.ll_schedule);
        android.widget.TextView empty = findViewById(R.id.tv_schedule_empty);
        if (list == null) return;

        java.util.List<eu.kodanetwork.mchost.util.ScheduleStore.Job> jobs =
                eu.kodanetwork.mchost.util.ScheduleStore.list(this, server.getId());
        list.removeAllViews();
        if (empty != null) empty.setVisibility(jobs.isEmpty() ? android.view.View.VISIBLE : android.view.View.GONE);

        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);
        for (eu.kodanetwork.mchost.util.ScheduleStore.Job job : jobs) {
            android.view.View row = inflater.inflate(R.layout.item_schedule_job, list, false);
            android.widget.TextView title = row.findViewById(R.id.tv_schedule_title);
            android.widget.TextView meta = row.findViewById(R.id.tv_schedule_meta);
            title.setText(scheduleTypeLabel(job.type)
                    + (job.enabled ? "" : " · " + getString(R.string.schedule_paused)));
            String next = job.nextRunText();
            meta.setText(job.describe() + (next.isEmpty() ? "" : " · " + getString(R.string.schedule_next, next)));

            com.google.android.material.button.MaterialButton toggle = row.findViewById(R.id.btn_schedule_toggle);
            toggle.setText(job.enabled ? R.string.schedule_pause : R.string.schedule_resume);
            toggle.setOnClickListener(v -> {
                job.enabled = !job.enabled;
                eu.kodanetwork.mchost.util.ScheduleStore.upsert(this, server.getId(), job, server);
                renderScheduleList();
            });
            row.findViewById(R.id.btn_schedule_delete).setOnClickListener(v ->
                    confirmDialog(getString(R.string.schedule_delete_title),
                            getString(R.string.schedule_delete_text),
                            () -> {
                                eu.kodanetwork.mchost.util.ScheduleStore.remove(this, server.getId(), job.id, server);
                                renderScheduleList();
                            }));
            row.setOnClickListener(v -> showScheduleEditor(job));
            list.addView(row);
        }
    }

    /** simple yes/no question in the shared sheet chrome. */
    private void confirmDialog(String title, String message, Runnable onConfirm) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, title, message);
        sheet.primary(getString(android.R.string.ok), v -> {
            sheet.sheet.dismiss();
            onConfirm.run();
        });
        sheet.secondary(getString(android.R.string.cancel), v -> sheet.sheet.dismiss());
        sheet.show();
    }

    private String scheduleTypeLabel(String type) {
        if ("restart".equals(type)) return getString(R.string.schedule_type_restart);
        if ("stop".equals(type)) return getString(R.string.schedule_type_stop);
        if ("announce".equals(type)) return getString(R.string.schedule_type_announce);
        if ("command".equals(type)) return getString(R.string.schedule_type_command);
        return getString(R.string.schedule_type_save);
    }

    /**
     * create or edit one job, in the shared sheet chrome with pill switches for type and time.
     */
    private void showScheduleEditor(final eu.kodanetwork.mchost.util.ScheduleStore.Job existing) {
        final eu.kodanetwork.mchost.util.ScheduleStore.Job job = existing != null
                ? existing : new eu.kodanetwork.mchost.util.ScheduleStore.Job();

        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, existing != null ? getString(R.string.schedule_edit) : getString(R.string.schedule_new));

        sheet.label(getString(R.string.schedule_what));

        // the value field (announcement text or command)
        final android.widget.EditText etValue = sheet.field(job.value, getString(R.string.schedule_announce_hint), false);

        final String[] chosenType = {job.type};
        final String[] typeKeys = {"restart", "stop", "save", "announce", "command"};
        final String[] typeLabels = {getString(R.string.schedule_type_short_restart),
                getString(R.string.schedule_type_short_stop), getString(R.string.schedule_type_short_save),
                getString(R.string.schedule_type_short_announce), getString(R.string.schedule_type_short_command)};
        int typeIndex = 2;
        for (int i = 0; i < typeKeys.length; i++) {
            if (typeKeys[i].equals(job.type)) typeIndex = i;
        }
        android.widget.FrameLayout typePill = makePillSwitch(typeLabels, typeIndex, sel -> {
            chosenType[0] = typeKeys[sel];
            boolean needsValueNow = "announce".equals(chosenType[0]) || "command".equals(chosenType[0]);
            etValue.setVisibility(needsValueNow ? android.view.View.VISIBLE : android.view.View.GONE);
            etValue.setHint("command".equals(chosenType[0])
                    ? R.string.schedule_command_hint : R.string.schedule_announce_hint);
        });
        sheet.add(typePill, 44);

        boolean needsValue = "announce".equals(job.type) || "command".equals(job.type);
        etValue.setVisibility(needsValue ? android.view.View.VISIBLE : android.view.View.GONE);
        etValue.setHint("command".equals(job.type) ? R.string.schedule_command_hint : R.string.schedule_announce_hint);
        sheet.add(etValue, 44);

        sheet.label(getString(R.string.schedule_when));

        final android.widget.EditText etInterval = sheet.field(
                String.valueOf(job.intervalMinutes), getString(R.string.schedule_interval), true);
        final android.widget.EditText etTime = sheet.field(job.time, "HH:MM", false);

        android.widget.FrameLayout modePill = makePillSwitch(
                new String[]{getString(R.string.schedule_mode_interval), getString(R.string.schedule_mode_daily)},
                "daily".equals(job.mode) ? 1 : 0, sel -> {
                    job.mode = sel == 1 ? "daily" : "interval";
                    boolean daily = sel == 1;
                    etTime.setVisibility(daily ? android.view.View.VISIBLE : android.view.View.GONE);
                    etInterval.setVisibility(daily ? android.view.View.GONE : android.view.View.VISIBLE);
                });
        sheet.add(modePill, 44);

        boolean daily = "daily".equals(job.mode);
        etTime.setVisibility(daily ? android.view.View.VISIBLE : android.view.View.GONE);
        etInterval.setVisibility(daily ? android.view.View.GONE : android.view.View.VISIBLE);
        sheet.add(etInterval, 44);
        sheet.add(etTime, 44);

        com.google.android.material.switchmaterial.SwitchMaterial emptySwitch =
                sheet.toggle(getString(R.string.schedule_only_empty), job.onlyWhenEmpty);

        sheet.primary(getString(R.string.schedule_save), v -> {
            job.type = chosenType[0];
            job.value = etValue.getText().toString().trim();
            String time = etTime.getText().toString().trim();
            if (time.matches("^([01]?[0-9]|2[0-3]):[0-5][0-9]$")) job.time = time;
            try {
                job.intervalMinutes = Math.max(1, Math.min(10080, Integer.parseInt(etInterval.getText().toString().trim())));
            } catch (Exception ignored) {
                job.intervalMinutes = 180;
            }
            job.onlyWhenEmpty = emptySwitch.isChecked();
            eu.kodanetwork.mchost.util.ScheduleStore.upsert(this, server.getId(), job, server);
            sheet.sheet.dismiss();
            renderScheduleList();
            toast(getString(R.string.schedule_saved));
        });

        if (existing != null) {
            sheet.row(getString(R.string.schedule_delete_title), null, true, v -> {
                sheet.sheet.dismiss();
                confirmDialog(getString(R.string.schedule_delete_title), getString(R.string.schedule_delete_text), () -> {
                    eu.kodanetwork.mchost.util.ScheduleStore.remove(this, server.getId(), job.id, server);
                    renderScheduleList();
                });
            });
        }

        sheet.show();
    }

    /**
     * changes the Minecraft version of a Paper server.
     *
     * shows the same version scroller as the server setup, then hands over to the
     * P.R.A.E.T.O.R. screen, which explains the risks: downgrades require a backup,
     * upgrades offer one.
     */
    private void showVersionSwitchSheet() {
        if (!OnlineFeatures.available(this)) return;
        if (server.getType() != eu.kodanetwork.mchost.model.ServerInstance.Type.PAPER) {
            toast(getString(R.string.version_switch_only_paper));
            return;
        }
        boolean running = server.state == eu.kodanetwork.mchost.model.ServerInstance.State.ONLINE
                || server.state == eu.kodanetwork.mchost.model.ServerInstance.State.STARTING;
        if (running) {
            toast(getString(R.string.version_switch_stop_first));
            return;
        }
        toast(getString(R.string.version_switch_loading));
        new Thread(() -> {
            // full list, newest first - identical to the one the setup wizard shows
            final java.util.List<String> versions = eu.kodanetwork.mchost.util.PaperMCDownloader.fetchPaperVersions();
            runOnUiThread(() -> {
                if (versions.isEmpty()) {
                    toast(getString(R.string.version_switch_failed));
                    return;
                }
                java.util.Map<String, String> descriptions = new java.util.HashMap<>();
                if (!versions.isEmpty()) descriptions.put(versions.get(0), getString(R.string.version_desc_latest));
                if (versions.size() > 1) descriptions.put(versions.get(1), getString(R.string.version_desc_stable));
                eu.kodanetwork.mchost.util.KodaVersionWheel.show(this, versions, descriptions,
                        server.getVersion(), getString(R.string.version_switch_title), picked -> {
                            if (picked == null || picked.equals(server.getVersion()) || !OnlineFeatures.available(this)) return;
                            android.content.Intent intent = new android.content.Intent(this,
                                    eu.kodanetwork.mchost.ui.PraetorVersionActivity.class);
                            intent.putExtra(eu.kodanetwork.mchost.ui.PraetorVersionActivity.EXTRA_SERVER_ID, server.getId());
                            intent.putExtra(eu.kodanetwork.mchost.ui.PraetorVersionActivity.EXTRA_TARGET_VERSION, picked);
                            startActivity(intent);
                        });
            });
        }, "KodaVersions").start();
    }

    private void downloadAddon(eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject project,
                               ServerInstance server,
                               eu.kodanetwork.mchost.util.ModrinthHelper.DownloadCallback cb) {
        if (!OnlineFeatures.available(this)) return;
        if ("curseforge".equals(project.source)) {
            eu.kodanetwork.mchost.util.CurseForgeHelper.autoDownload(project.id, server, cb);
        } else {
            eu.kodanetwork.mchost.util.ModrinthHelper.autoDownload(project.id, server, cb);
        }
    }

    private void showAddonRestartHint(java.io.File file) {
        View headerRestart = findViewById(R.id.layout_header_restart);
        android.view.View btnRestart = findViewById(R.id.btn_header_restart);
        if (headerRestart != null && btnRestart != null) {
            headerRestart.setVisibility(View.VISIBLE);
            btnRestart.setOnClickListener(v2 -> {
                triggerAddonRestart();
                headerRestart.setVisibility(View.GONE);
            });
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (headerRestart.getVisibility() == View.VISIBLE) {
                    headerRestart.setVisibility(View.GONE);
                }
            }, 5000);
        }
        Toast.makeText(this, "✓ " + file.getName()
                + getString(R.string.sd_toast_installed_suffix), Toast.LENGTH_SHORT).show();
    }

    /** installs the version the user picked from the Modrinth version sheet. */
    private void downloadModrinthVersion(
            final eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject p,
            final org.json.JSONObject version,
            final android.widget.ImageView btnDl,
            final android.widget.ProgressBar pbDl) {
        if (!OnlineFeatures.available(this)) return;
        btnDl.setVisibility(View.GONE);
        pbDl.setVisibility(View.VISIBLE);
        new Thread(() -> {
            try {
                org.json.JSONArray files = version.getJSONArray("files");
                org.json.JSONObject fileObj = files.getJSONObject(0);
                for (int j = 0; j < files.length(); j++) {
                    if (files.getJSONObject(j).optBoolean("primary", false)) {
                        fileObj = files.getJSONObject(j);
                        break;
                    }
                }

                String dlUrl = fileObj.getString("url");
                String fName = fileObj.getString("filename");
                java.io.File targetDir = new java.io.File(server.getServerDir(),
                        (server.getType() == ServerInstance.Type.PAPER
                                || server.getType() == ServerInstance.Type.PURPUR)
                                ? "plugins" : "mods");
                targetDir.mkdirs();
                final java.io.File targetFile = new java.io.File(targetDir, fName);

                eu.kodanetwork.mchost.util.ModrinthHelper.deleteOldVersion(
                        server.pluginVersions.get(p.id), targetDir, fName);

                java.net.HttpURLConnection dlConn =
                        (java.net.HttpURLConnection) new java.net.URL(dlUrl).openConnection();
                dlConn.setRequestProperty("User-Agent", "KodaNetwork/3.0");
                dlConn.setInstanceFollowRedirects(true);

                if (dlConn.getResponseCode() < 300) {
                    try (java.io.InputStream in = dlConn.getInputStream();
                         java.io.FileOutputStream out = new java.io.FileOutputStream(targetFile)) {
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                    }

                    // modrinth publishes sha512 for every file
                    String expectedSha = fileObj.optJSONObject("hashes") != null
                            ? fileObj.getJSONObject("hashes").optString("sha512", "") : "";
                    if (expectedSha.matches("[0-9a-fA-F]{128}")) {
                        String actual = eu.kodanetwork.mchost.util.DownloadVerifier
                                .hashHex(targetFile, "SHA-512");
                        if (!eu.kodanetwork.mchost.util.DownloadVerifier
                                .matches(expectedSha, actual)) {
                            //noinspection ResultOfMethodCallIgnored
                            targetFile.delete();
                            throw new IllegalStateException(
                                    "Checksum mismatch (SHA-512), the file was discarded");
                        }
                    }

                    server.pluginVersions.put(p.id, version.getString("id"));
                    server.pluginSources.put(fName, "Modrinth \u00b7 " + p.id);
                    ServerRepo.get(this).update(server);

                    runOnUiThread(() -> {
                        pbDl.setVisibility(View.GONE);
                        btnDl.setVisibility(View.VISIBLE);
                        showAddonRestartHint(targetFile);
                    });
                } else {
                    runOnUiThread(() -> {
                        pbDl.setVisibility(View.GONE);
                        btnDl.setVisibility(View.VISIBLE);
                        Toast.makeText(this, R.string.sd_toast_download_error,
                                Toast.LENGTH_SHORT).show();
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    pbDl.setVisibility(View.GONE);
                    btnDl.setVisibility(View.VISIBLE);
                    Toast.makeText(this,
                            getString(R.string.sd_toast_error_prefix)
                                    + getFriendlyErrorMsg(e.getMessage()),
                            Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    /** CurseForge versions, opened by tapping a CurseForge result. */
    private void showCurseForgeVersions(final eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject p) {
        if (!OnlineFeatures.available(this)) return;
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage(getString(R.string.sd_dialog_loading_versions));
        pd.setCancelable(false);
        pd.show();

        eu.kodanetwork.mchost.util.CurseForgeHelper.listFiles(p.id, server,
                new eu.kodanetwork.mchost.util.CurseForgeHelper.FileListCallback() {
            @Override public void onResult(java.util.List<org.json.JSONObject> files) {
                runOnUiThread(() -> {
                    pd.dismiss();
                    if (files.isEmpty()) {
                        Toast.makeText(ServerDetailActivity.this,
                                getString(R.string.sd_toast_no_compatible_version),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    showCurseForgeVersionSheet(p, files);
                });
            }
            @Override public void onError(String err) {
                runOnUiThread(() -> {
                    pd.dismiss();
                    Toast.makeText(ServerDetailActivity.this,
                            curseForgeError(err), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showCurseForgeVersionSheet(
            final eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject p,
            java.util.List<org.json.JSONObject> files) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet =
                eu.kodanetwork.mchost.util.KodaSheet.create(
                        this, getString(R.string.select_version));
        sheet.tall();
        for (final org.json.JSONObject file : files) {
            String name = file.optString("displayName",
                    file.optString("fileName", "Version"));
            String fileName = file.optString("fileName", "");
            int releaseType = file.optInt("releaseType", 3);
            String kind = releaseType == 1 ? "Release" : releaseType == 2 ? "Beta" : "Alpha";
            sheet.row(name, kind + " · " + fileName, false, v -> {
                sheet.sheet.dismiss();
                installCurseForgeFile(p, file);
            });
        }
        sheet.secondary(getString(R.string.praetor_action_cancel),
                v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void installCurseForgeFile(
            final eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject p,
            org.json.JSONObject file) {
        if (!OnlineFeatures.available(this)) return;
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage(getString(R.string.installing));
        pd.setIndeterminate(true);
        pd.setCancelable(false);
        pd.show();

        eu.kodanetwork.mchost.util.CurseForgeHelper.installFile(p.id, file, server,
                new eu.kodanetwork.mchost.util.ModrinthHelper.DownloadCallback() {
            @Override public void onProgress(int percent) {}
            @Override public void onDependencies(java.util.List<String> names) {
                Toast.makeText(ServerDetailActivity.this,
                        getString(R.string.sd_toast_dependencies_installed,
                                android.text.TextUtils.join(", ", names)),
                        Toast.LENGTH_LONG).show();
            }
            @Override public void onSuccess(java.io.File downloaded) {
                runOnUiThread(() -> {
                    pd.dismiss();
                    showAddonRestartHint(downloaded);
                });
            }
            @Override public void onError(String err) {
                runOnUiThread(() -> {
                    pd.dismiss();
                    Toast.makeText(ServerDetailActivity.this,
                            curseForgeError(err), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private String curseForgeError(String err) {
        if ("cf_403".equals(err)) return getString(R.string.addon_source_key_error);
        if ("missing_key".equals(err)) return getString(R.string.addon_source_missing_key);
        return getString(R.string.sd_toast_search_error) + err;
    }

    /**
     * one square button with two cards: the active mode is white and in front, the
     * other one sits behind it, slightly tilted, smaller and grey. Tapping shuffles
     * the cards and swaps the colours.
     */
    private android.view.View makeAddonModeToggle(int selected, final java.util.function.IntConsumer onPick) {
        float d = getResources().getDisplayMetrics().density;

        final android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackground(null);

        final android.widget.ImageView install = new android.widget.ImageView(this);
        install.setImageResource(R.drawable.ic_addon_install);
        final android.widget.ImageView installed = new android.widget.ImageView(this);
        installed.setImageResource(R.drawable.ic_addon_installed);
        int iconSize = Math.round(24 * d);
        int backSize = Math.round(20 * d);
        android.widget.FrameLayout.LayoutParams frontLp =
                new android.widget.FrameLayout.LayoutParams(iconSize, iconSize);
        frontLp.gravity = android.view.Gravity.CENTER;
        root.addView(install, frontLp);
        android.widget.FrameLayout.LayoutParams backLp =
                new android.widget.FrameLayout.LayoutParams(backSize, backSize);
        backLp.gravity = android.view.Gravity.CENTER;
        root.addView(installed, backLp);

        final android.widget.ImageView[] icons = {install, installed};
        final int[] current = {Math.max(0, Math.min(1, selected))};
        applyAddonToggleState(icons, current[0], current[0], false, d);
        root.setOnClickListener(v -> {
            int previous = current[0];
            current[0] = current[0] == 0 ? 1 : 0;
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 25);
            applyAddonToggleState(icons, current[0], previous, true, d);
            onPick.accept(current[0]);
        });
        return root;
    }

    private void applyAddonToggleState(android.widget.ImageView[] icons, int selected,
                                       int previous, boolean animate, float d) {
        int active = 0xFFFFFFFF;
        int idle = 0xFF8A8A8A;
        for (int i = 0; i < icons.length; i++) {
            android.widget.ImageView icon = icons[i];
            boolean isActive = i == selected;
            boolean wasActive = i == previous;
            float targetScale = isActive ? 1f : 0.85f;
            float targetX = isActive ? 0f : 4 * d;
            float targetY = isActive ? 0f : -4 * d;
            float targetRotation = isActive ? 0f : 13f;
            float targetAlpha = isActive ? 1f : 0.7f;
            int targetColor = isActive ? active : idle;
            int fromColor = wasActive ? active : idle;

            icon.setTranslationZ(isActive ? 3 * d : 1 * d);
            if (animate) {
                icon.animate().scaleX(targetScale).scaleY(targetScale)
                        .translationX(targetX).translationY(targetY)
                        .rotation(targetRotation).alpha(targetAlpha)
                        .setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
                android.animation.ValueAnimator colorAnim =
                        android.animation.ValueAnimator.ofArgb(fromColor, targetColor);
                colorAnim.setDuration(180);
                colorAnim.addUpdateListener(a -> icon.setColorFilter((int) a.getAnimatedValue()));
                colorAnim.start();
            } else {
                icon.setScaleX(targetScale);
                icon.setScaleY(targetScale);
                icon.setTranslationX(targetX);
                icon.setTranslationY(targetY);
                icon.setRotation(targetRotation);
                icon.setAlpha(targetAlpha);
                icon.setColorFilter(targetColor);
            }
        }
        rootContentDescription(icons, selected);
    }

    private void rootContentDescription(android.widget.ImageView[] icons, int selected) {
        // the array does not expose its parent, so keep the description on the front icon's parent
        if (icons.length == 0 || icons[0].getParent() == null) return;
        ((android.view.View) icons[0].getParent()).setContentDescription(getString(
                selected == 0 ? R.string.plugins_mode_install : R.string.plugins_mode_installed));
    }

    private void updateAddonSourceButton() {
        boolean both = addonSources.size() > 1;
        boolean cfOnly = addonSources.size() == 1 && addonSources.contains("curseforge");
        if (ivAddonSource != null) {
            ivAddonSource.setImageResource(cfOnly
                    ? R.drawable.ic_provider_curseforge : R.drawable.ic_provider_modrinth);
        }
        if (ivAddonSource2 != null) {
            ivAddonSource2.setVisibility(both ? View.VISIBLE : View.GONE);
            if (both) ivAddonSource2.setImageResource(R.drawable.ic_provider_curseforge);
        }
        float d = getResources().getDisplayMetrics().density;
        if (both) {
            // the front logo covers the left 28% of the one behind it
            ivAddonSource.setTranslationX(-6.5f * d);
            ivAddonSource.setTranslationZ(2 * d);
            ivAddonSource.clearColorFilter();
            if (ivAddonSource2 != null) {
                ivAddonSource2.setTranslationX(6.5f * d);
                ivAddonSource2.setTranslationZ(1 * d);
                ivAddonSource2.clearColorFilter();
            }
        } else {
            ivAddonSource.setTranslationX(0f);
            ivAddonSource.setTranslationZ(0f);
            ivAddonSource.clearColorFilter();
            if (ivAddonSource2 != null) {
                ivAddonSource2.setTranslationX(0f);
                ivAddonSource2.setTranslationZ(0f);
                ivAddonSource2.clearColorFilter();
            }
        }
        android.view.View sourceButton = findViewById(R.id.btn_addon_source);
        if (sourceButton != null) {
            sourceButton.setContentDescription(getString(both ? R.string.addon_source_both
                    : (cfOnly ? R.string.addon_source_curseforge : R.string.addon_source_modrinth)));
        }
    }

    private java.util.Set<String> readAddonSources() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        String raw = eu.kodanetwork.mchost.App.getPrefs(this)
                .getString("addon_sources_" + server.getId(), "");
        if (raw == null || raw.trim().isEmpty()) {
            out.add("modrinth");
            if (eu.kodanetwork.mchost.util.CurseForgeHelper.isConfigured()) {
                out.add("curseforge");
            }
        } else {
            for (String part : raw.split(",")) {
                String value = part.trim();
                if ("modrinth".equals(value) || "curseforge".equals(value)) out.add(value);
            }
        }
        if (!eu.kodanetwork.mchost.util.CurseForgeHelper.isConfigured()) {
            out.remove("curseforge");
        }
        if (out.isEmpty()) out.add("modrinth");
        return out;
    }

    private int addonSearchHint() {
        if (addonSources.size() > 1) return R.string.addon_search_both;
        return addonSources.contains("curseforge")
                ? R.string.addon_search_curseforge : R.string.addon_search_modrinth;
    }

    private void setAddonSources(java.util.Set<String> selected) {
        java.util.LinkedHashSet<String> next = new java.util.LinkedHashSet<>();
        if (selected.contains("modrinth")) next.add("modrinth");
        if (eu.kodanetwork.mchost.util.CurseForgeHelper.isConfigured()
                && selected.contains("curseforge")) {
            next.add("curseforge");
        }
        if (next.isEmpty()) next.add("modrinth");

        addonSources = next;
        addonSourceChangedAt = System.currentTimeMillis();
        StringBuilder raw = new StringBuilder();
        for (String source : next) {
            if (raw.length() > 0) raw.append(',');
            raw.append(source);
        }
        eu.kodanetwork.mchost.App.getPrefs(this).edit()
                .putString("addon_sources_" + server.getId(), raw.toString()).apply();
        updateAddonSourceButton();
        android.widget.EditText etSearch = findViewById(R.id.et_plugin_search);
        if (etSearch != null) etSearch.setHint(addonSearchHint());
        if (addonSearchAction != null) addonSearchAction.run();
    }

    private void showAddonSourceSheet() {
        if (!OnlineFeatures.available(this)) return;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.addon_source_title), getString(R.string.addon_source_desc));
        final java.util.LinkedHashSet<String> selected =
                new java.util.LinkedHashSet<>(addonSources);

        final ProviderRow[] modrinthRow = new ProviderRow[1];
        modrinthRow[0] = makeProviderRow(R.drawable.ic_provider_modrinth,
                getString(R.string.addon_source_modrinth),
                getString(R.string.addon_source_modrinth_desc),
                selected.contains("modrinth"), () -> {
                    if (selected.contains("modrinth")) selected.remove("modrinth");
                    else selected.add("modrinth");
                    setProviderRowChecked(modrinthRow[0], selected.contains("modrinth"));
                });
        sheet.add(modrinthRow[0].view);

        if (eu.kodanetwork.mchost.util.CurseForgeHelper.isConfigured()) {
            final ProviderRow[] cfRow = new ProviderRow[1];
            cfRow[0] = makeProviderRow(R.drawable.ic_provider_curseforge,
                    getString(R.string.addon_source_curseforge),
                    getString(R.string.addon_source_curseforge_desc),
                    selected.contains("curseforge"), () -> {
                        if (selected.contains("curseforge")) selected.remove("curseforge");
                        else selected.add("curseforge");
                        setProviderRowChecked(cfRow[0], selected.contains("curseforge"));
                    });
            sheet.add(cfRow[0].view);
        }

        sheet.primary(getString(R.string.addon_source_done), v -> {
            if (selected.isEmpty()) {
                Toast.makeText(this, R.string.addon_source_choose_one,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            setAddonSources(selected);
            sheet.sheet.dismiss();
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private static final class ProviderRow {
        final android.view.View view;
        final android.widget.ImageView check;

        ProviderRow(android.view.View view, android.widget.ImageView check) {
            this.view = view;
            this.check = check;
        }
    }

    private void setProviderRowChecked(ProviderRow row, boolean checked) {
        boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
        row.check.setColorFilter(checked ? 0xFFFF6B00
                : (light ? 0x337A6A5A : 0x33FFFFFF));
    }

    private ProviderRow makeProviderRow(int iconRes, String title, String description,
                                        boolean selected, final Runnable onClick) {
        float d = getResources().getDisplayMetrics().density;
        boolean light = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Math.round(14 * d), Math.round(12 * d),
                Math.round(14 * d), Math.round(12 * d));
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        row.setBackgroundResource(tv.resourceId);
        row.setClickable(true);
        row.setFocusable(true);

        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(iconRes);
        row.addView(icon, new android.widget.LinearLayout.LayoutParams(
                Math.round(24 * d), Math.round(24 * d)));

        android.widget.LinearLayout texts = new android.widget.LinearLayout(this);
        texts.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout.LayoutParams textLp = new android.widget.LinearLayout.LayoutParams(
                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = Math.round(12 * d);
        row.addView(texts, textLp);

        android.widget.TextView name = new android.widget.TextView(this);
        name.setText(title);
        name.setTextColor(light ? 0xFF241C18 : 0xFFF2EFE9);
        name.setTextSize(15);
        name.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda),
                android.graphics.Typeface.BOLD);
        texts.addView(name);

        android.widget.TextView sub = new android.widget.TextView(this);
        sub.setText(description);
        sub.setTextColor(light ? 0xFF6F6258 : 0xFF9A8B80);
        sub.setTextSize(12);
        sub.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda));
        texts.addView(sub);

        android.widget.ImageView check = new android.widget.ImageView(this);
        check.setImageResource(R.drawable.ic_addon_installed);
        check.setColorFilter(selected ? 0xFFFF6B00 : (light ? 0x337A6A5A : 0x33FFFFFF));
        row.addView(check, new android.widget.LinearLayout.LayoutParams(
                Math.round(20 * d), Math.round(20 * d)));

        row.setOnClickListener(v -> onClick.run());
        return new ProviderRow(row, check);
    }

    /**
     * mods and plugins that are installed on the server: enable/disable without deleting and a
     * trash folder to recover a file that broke the server.
     *
     * disabling renames "x.jar" to "x.jar.disabled" (every server software ignores that), the
     * trash lives outside the plugins/mods folder so no loader picks it up.
     */

    /** icon urls we already looked up, so switching tabs does not search again. */
    private static final java.util.Map<String, String> jarIconCache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * most Bukkit plugins ship no image inside the jar, so the icon is looked up on Modrinth
     * with the file name (cached per name; "none" marks a file with no project).
     */
    private void loadModrinthIconFor(final String fileName, final android.widget.ImageView target,
                                     final android.graphics.Bitmap fallback) {
        if (!OnlineFeatures.available(this)) return;
        final String key = fileName.toLowerCase().replace(".disabled", "").replace(".jar", "");
        String cached = jarIconCache.get(key);
        if (cached != null) {
            if ("none".equals(cached)) {
                if (fallback != null) target.setImageBitmap(fallback);
                else eu.kodanetwork.mchost.util.ModrinthHelper.showErrorIcon(target, "NO ICON");
            } else {
                eu.kodanetwork.mchost.util.ModrinthHelper.loadIcon(cached, target);
            }
            return;
        }
        String query = key.replaceAll("[-_].*$", "").replaceAll("[0-9.]+$", "").trim();
        if (query.length() < 2) query = key;
        eu.kodanetwork.mchost.util.ModrinthHelper.search(query, server.getType(),
                new eu.kodanetwork.mchost.util.ModrinthHelper.SearchCallback() {
                    @Override
                    public void onResult(java.util.List<eu.kodanetwork.mchost.util.ModrinthHelper.ModrinthProject> results) {
                        if (results == null || results.isEmpty()) {
                            jarIconCache.put(key, "none");
                            if (fallback != null) target.setImageBitmap(fallback);
                            else eu.kodanetwork.mchost.util.ModrinthHelper.showErrorIcon(target, "NO ICON");
                            return;
                        }
                        String url = results.get(0).iconUrl;
                        if (url == null || url.isEmpty()) {
                            jarIconCache.put(key, "none");
                            if (fallback != null) target.setImageBitmap(fallback);
                            else eu.kodanetwork.mchost.util.ModrinthHelper.showErrorIcon(target, "NO ICON");
                            return;
                        }
                        jarIconCache.put(key, url);
                        eu.kodanetwork.mchost.util.ModrinthHelper.loadIcon(url, target);
                    }

                    @Override
                    public void onError(String err) {
                        jarIconCache.put(key, "none");
                        if (fallback != null) target.setImageBitmap(fallback);
                        else eu.kodanetwork.mchost.util.ModrinthHelper.showErrorIcon(target, "ERR");
                    }
                });
    }

    /** the folder that holds the loadable files of this server type. */
    private java.io.File jarDir() {
        boolean modded = server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.FABRIC
                || server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.FORGE
                || server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.NEOFORGE;
        return new java.io.File(server.getServerDir(), modded ? "mods" : "plugins");
    }

    private java.io.File jarTrashDir() {
        // outside plugins/ and mods/, so no loader ever sees a trashed file
        return new java.io.File(server.getServerDir(), ".koda_trash");
    }

    private void renderJarList() {
        renderJarList(installedFilter);
    }

    private void renderJarList(String filter) {
        android.widget.LinearLayout list = findViewById(R.id.ll_jars);
        android.widget.LinearLayout trashList = findViewById(R.id.ll_jars_trash);
        android.widget.TextView empty = findViewById(R.id.tv_jars_empty);
        android.widget.TextView trashTitle = findViewById(R.id.tv_trash_title);
        if (list == null) return;

        java.io.File dir = jarDir();
        java.io.File[] files = dir.listFiles();
        java.util.List<java.io.File> entries = new java.util.ArrayList<>();
        if (files != null) {
            for (java.io.File file : files) {
                String name = file.getName().toLowerCase();
                if (file.isFile() && (name.endsWith(".jar") || name.endsWith(".jar.disabled"))) entries.add(file);
            }
        }
        java.util.Collections.sort(entries, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        String needle = filter == null ? "" : filter.trim().toLowerCase();
        if (!needle.isEmpty()) {
            java.util.Iterator<java.io.File> it = entries.iterator();
            while (it.hasNext()) {
                if (!it.next().getName().toLowerCase().contains(needle)) it.remove();
            }
        }

        list.removeAllViews();
        if (empty != null) empty.setVisibility(entries.isEmpty() ? android.view.View.VISIBLE : android.view.View.GONE);

        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);
        for (final java.io.File file : entries) {
            final boolean enabled = file.getName().toLowerCase().endsWith(".jar");
            android.view.View row = inflater.inflate(R.layout.item_installed_jar, list, false);

            final android.widget.TextView name = row.findViewById(R.id.tv_jar_name);
            final android.widget.TextView desc = row.findViewById(R.id.tv_jar_desc);
            final android.widget.TextView version = row.findViewById(R.id.tv_jar_version);
            final android.widget.ImageView icon = row.findViewById(R.id.iv_jar_icon);
            name.setText(file.getName().replace(".disabled", "").replace(".jar", ""));
            desc.setText(eu.kodanetwork.mchost.util.BackupManager.humanSize(file.length()));
            version.setText(enabled ? getString(R.string.jars_enabled) : getString(R.string.jars_disabled));

            // read name, description, version and icon out of the jar, in the background
            new Thread(() -> {
                final eu.kodanetwork.mchost.util.JarInfo info = eu.kodanetwork.mchost.util.JarInfo.read(file);
                runOnUiThread(() -> {
                    if (info.name != null && !info.name.isEmpty()) name.setText(info.name + "  \u00b7  " + info.fileName);
                    if (info.description != null && !info.description.isEmpty()) desc.setText(info.description);
                    StringBuilder meta = new StringBuilder();
                    if (info.version != null && !info.version.isEmpty()) meta.append(info.version).append("  \u00b7  ");
                    meta.append(eu.kodanetwork.mchost.util.BackupManager.humanSize(file.length()));
                    if (!enabled) meta.append("  \u00b7  ").append(getString(R.string.jars_disabled));
                    version.setText(meta.toString());
                    loadModrinthIconFor(info.fileName, icon, info.icon);
                });
            }, "KodaJarInfo").start();

            android.widget.CompoundButton toggle = row.findViewById(R.id.switch_jar_enabled);
            toggle.setChecked(enabled);
            toggle.setOnCheckedChangeListener((buttonView, isChecked) -> setJarEnabled(file, isChecked));
            row.findViewById(R.id.btn_jar_trash).setOnClickListener(v -> moveJarToTrash(file));
            list.addView(row);
        }

        java.io.File[] trashFiles = jarTrashDir().listFiles();
        java.util.List<java.io.File> trashed = new java.util.ArrayList<>();
        if (trashFiles != null) {
            for (java.io.File file : trashFiles) if (file.isFile()) trashed.add(file);
        }
        java.util.Collections.sort(trashed, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        if (trashTitle != null) {
            trashTitle.setVisibility(trashed.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
        }
        if (trashList != null) {
            trashList.removeAllViews();
            for (java.io.File file : trashed) {
                android.view.View row = inflater.inflate(R.layout.item_jar_trash, trashList, false);
                ((android.widget.TextView) row.findViewById(R.id.tv_trash_name)).setText(file.getName().replace(".jar", ""));
                ((android.widget.TextView) row.findViewById(R.id.tv_trash_meta)).setText(
                        eu.kodanetwork.mchost.util.BackupManager.humanSize(file.length()));
                row.findViewById(R.id.btn_trash_restore).setOnClickListener(v -> restoreJar(file));
                row.findViewById(R.id.btn_trash_delete).setOnClickListener(v ->
                        confirmDialog(getString(R.string.jars_delete_forever),
                                getString(R.string.jars_delete_forever_text, file.getName()), () -> {
                                    if (!file.delete()) toast(getString(R.string.jars_action_failed));
                                    renderJarList();
                                }));
                trashList.addView(row);
            }
        }
    }

    /** renames the file so the server loads it or ignores it. */
    private void setJarEnabled(java.io.File file, boolean enabled) {
        try {
            String name = file.getName();
            java.io.File target;
            if (enabled) {
                if (!name.toLowerCase().endsWith(".disabled")) return;
                target = new java.io.File(file.getParentFile(), name.substring(0, name.length() - ".disabled".length()));
            } else {
                if (name.toLowerCase().endsWith(".disabled")) return;
                target = new java.io.File(file.getParentFile(), name + ".disabled");
            }
            if (target.exists() || !file.renameTo(target)) {
                toast(getString(R.string.jars_action_failed));
                renderJarList();
                return;
            }
            toast(getString(R.string.jars_restart_hint));
            renderJarList();
        } catch (Exception e) {
            toast(getString(R.string.jars_action_failed));
        }
    }

    /** moves a file into the trash folder instead of deleting it. */
    private void moveJarToTrash(java.io.File file) {
        try {
            java.io.File trash = jarTrashDir();
            if (!trash.exists() && !trash.mkdirs()) {
                toast(getString(R.string.jars_action_failed));
                return;
            }
            java.io.File target = new java.io.File(trash, file.getName());
            if (target.exists()) target = new java.io.File(trash, System.currentTimeMillis() + "_" + file.getName());
            if (file.renameTo(target)) {
                toast(getString(R.string.jars_trashed));
            } else {
                toast(getString(R.string.jars_action_failed));
            }
            renderJarList();
        } catch (Exception e) {
            toast(getString(R.string.jars_action_failed));
        }
    }

    private void restoreJar(java.io.File file) {
        try {
            java.io.File dir = jarDir();
            if (!dir.exists() && !dir.mkdirs()) {
                toast(getString(R.string.jars_action_failed));
                return;
            }
            java.io.File target = new java.io.File(dir, file.getName());
            if (target.exists() || !file.renameTo(target)) {
                toast(getString(R.string.jars_action_failed));
            } else {
                toast(getString(R.string.jars_restart_hint));
            }
            renderJarList();
        } catch (Exception e) {
            toast(getString(R.string.jars_action_failed));
        }
    }

    /**
     * colour builder under the MOTD field: the codes are plain text side by side, tapping one
     * inserts it at the cursor. the preview below shows the result with real Minecraft colours.
     */
    private void setupMotdBuilder(final android.widget.EditText etMotd) {
        if (etMotd == null) return;
        eu.kodanetwork.mchost.util.MotdBuilder.attach(this, etMotd, R.id.ll_motd_codes, R.id.tv_motd_preview);
        // freely resizable input field: drag grip right under it
        attachMotdResizeHandle(etMotd, getResources().getDisplayMetrics().density);
    }

    /**
     * adds (once) a drag grip under the MOTD field: pulling it grows or shrinks
     * the field freely between two and many lines; the size is remembered.
     * built in code so every layout variant gets it without XML churn.
     */
    private void attachMotdResizeHandle(final android.widget.EditText etMotd, float d) {
        android.view.ViewGroup parent = (android.view.ViewGroup) etMotd.getParent();
        if (parent == null) return;
        if (parent.findViewWithTag("motd_resize") != null) return;

        // restore the remembered size
        int saved = eu.kodanetwork.mchost.App.getPrefs(this).getInt("motd_field_height", 0);
        if (saved > 0) {
            android.view.ViewGroup.LayoutParams lp = etMotd.getLayoutParams();
            lp.height = saved;
            etMotd.setLayoutParams(lp);
        }

        final android.widget.TextView handle = new android.widget.TextView(this);
        handle.setTag("motd_resize");
        handle.setText("⇕");
        handle.setGravity(android.view.Gravity.CENTER);
        handle.setTextSize(15);
        handle.setTextColor(0xFFFF6B00);
        handle.setPadding(0, (int) (4 * d), 0, (int) (4 * d));
        handle.setBackgroundResource(android.R.drawable.list_selector_background);
        parent.addView(handle, parent.indexOfChild(etMotd) + 1);

        final float[] dragStart = new float[2];
        handle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    dragStart[0] = event.getRawY();
                    dragStart[1] = etMotd.getHeight();
                    v.setPressed(true);
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    int max = getResources().getDisplayMetrics().heightPixels / 2;
                    int min = (int) (48 * d);
                    int next = Math.max(min, Math.min(max, (int) (dragStart[1] + (event.getRawY() - dragStart[0]))));
                    android.view.ViewGroup.LayoutParams lp = etMotd.getLayoutParams();
                    lp.height = next;
                    etMotd.setLayoutParams(lp);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    eu.kodanetwork.mchost.App.getPrefs(this)
                            .edit().putInt("motd_field_height", etMotd.getHeight()).apply();
                    return true;
            }
            return false;
        });
    }

    /** battery and temperature warnings while a server runs (pref is read by the service). */
    private void setupDeviceWarningSwitch() {
        com.google.android.material.switchmaterial.SwitchMaterial sw = findViewById(R.id.switch_device_warnings);
        if (sw == null) return;
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        sw.setChecked(prefs.getBoolean("notify_device_warnings", true));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("notify_device_warnings", isChecked).apply();
            toast(getString(isChecked ? R.string.notify_device_on : R.string.notify_device_off));
        });
    }

    /**
     * wires the "Automatik & Backups" card in the settings tab. the card itself lives in
     * activity_server_detail.xml so it uses the same colours, fonts and shapes as the rest.
     */
    private void setupExtrasCard() {
        try {
            android.view.View rowBackups = findViewById(R.id.row_backups);
            if (rowBackups != null) {
                rowBackups.setOnClickListener(v -> showBackupsDialog());
            }

            com.google.android.material.switchmaterial.SwitchMaterial swPower = findViewById(R.id.switch_power_saving);
            if (swPower != null) {
                swPower.setChecked(readPluginEfficiencyFlag());
                swPower.setOnCheckedChangeListener((buttonView, isChecked) -> writePluginEfficiencyFlag(isChecked));
            }

            updateBackupsSummary();
        } catch (Exception e) {
            android.util.Log.w("ServerDetail", "Extras card failed: " + e.getMessage());
        }
    }

    /** subtitle under "Backups": schedule, number of copies and the space they use. */
    private void updateBackupsSummary() {
        android.widget.TextView info = findViewById(R.id.tv_backups_info);
        if (info == null) return;
        java.util.List<eu.kodanetwork.mchost.util.BackupManager.Backup> backups =
                eu.kodanetwork.mchost.util.BackupManager.list(this, server.getId());
        String mode = "daily".equals(server.getBackupMode()) ? getString(R.string.extras_backup_daily)
                : ("on_stop".equals(server.getBackupMode()) ? getString(R.string.extras_backup_stop)
                : getString(R.string.extras_backup_off));
        if (backups.isEmpty()) {
            info.setText(mode + " · " + getString(R.string.extras_backup_none));
        } else {
            info.setText(mode + " · " + getString(R.string.extras_backup_list, backups.size(),
                    eu.kodanetwork.mchost.util.BackupManager.humanSize(
                            eu.kodanetwork.mchost.util.BackupManager.totalSize(this, server.getId()))));
        }
    }

    /**
     * backups in the shared sheet chrome: the schedule and the number of copies as pill
     * switches, one row per stored backup and the orange action at the bottom.
     */
    private void showBackupsDialog() {
        float d = getResources().getDisplayMetrics().density;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.extras_backups));

        sheet.label(getString(R.string.extras_backup_mode));
        String[] modeValues = {"off", "daily", "on_stop"};
        int modeIndex = "daily".equals(server.getBackupMode()) ? 1 : ("on_stop".equals(server.getBackupMode()) ? 2 : 0);
        android.widget.FrameLayout modePill = makePillSwitch(
                new String[]{getString(R.string.extras_backup_off), getString(R.string.extras_backup_daily),
                        getString(R.string.extras_backup_stop)}, modeIndex, sel -> {
                    server.setBackupMode(modeValues[sel]);
                    eu.kodanetwork.mchost.model.ServerRepo.get(this).update(server);
                    updateBackupsSummary();
                });
        sheet.add(modePill, 44);

        sheet.label(getString(R.string.extras_backup_keep_label));
        int[] keepValues = {1, 2, 3, 5, 10};
        int keepIndex = 2;
        for (int i = 0; i < keepValues.length; i++) {
            if (keepValues[i] == server.getBackupKeep()) keepIndex = i;
        }
        android.widget.FrameLayout keepPill = makePillSwitch(
                new String[]{"1", "2", "3", "5", "10"}, keepIndex, sel -> {
                    server.setBackupKeep(keepValues[sel]);
                    eu.kodanetwork.mchost.model.ServerRepo.get(this).update(server);
                    updateBackupsSummary();
                });
        sheet.add(keepPill, 44);

        java.util.List<eu.kodanetwork.mchost.util.BackupManager.Backup> backups =
                eu.kodanetwork.mchost.util.BackupManager.list(this, server.getId());
        sheet.label(backups.isEmpty()
                ? getString(R.string.extras_backup_none)
                : getString(R.string.extras_backup_list, backups.size(),
                eu.kodanetwork.mchost.util.BackupManager.humanSize(
                        eu.kodanetwork.mchost.util.BackupManager.totalSize(this, server.getId()))));

        for (int i = 0; i < backups.size(); i++) {
            final eu.kodanetwork.mchost.util.BackupManager.Backup backup = backups.get(i);
            final java.io.File file = backup.file;
            if (i > 0) sheet.divider();
            sheet.row(eu.kodanetwork.mchost.util.BackupManager.humanDate(backup.time),
                    eu.kodanetwork.mchost.util.BackupManager.humanSize(backup.size), false,
                    v -> showBackupActions(sheet.sheet, file));
        }

        sheet.primary(getString(R.string.extras_backup_now), v -> {
            sheet.sheet.dismiss();
            createBackupNow();
        });
        sheet.show();
    }

    /** restore or delete one stored backup, in the same sheet chrome. */
    private void showBackupActions(final com.google.android.material.bottomsheet.BottomSheetDialog parent,
                                   final java.io.File file) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, eu.kodanetwork.mchost.util.BackupManager.humanDate(file.lastModified()),
                getString(R.string.extras_backup_hint));

        sheet.row(getString(R.string.extras_backup_restore), null, false, v -> {
            sheet.sheet.dismiss();
            if (parent != null && parent.isShowing()) parent.dismiss();
            confirmRestore(file);
        });
        sheet.divider();
        sheet.row(getString(R.string.extras_backup_delete), null, true, v -> {
            sheet.sheet.dismiss();
            if (parent != null && parent.isShowing()) parent.dismiss();
            eu.kodanetwork.mchost.util.BackupManager.delete(this, server.getId(), file.getName());
            eu.kodanetwork.mchost.util.BackupManager.writeDashboardIndex(this, server);
            updateBackupsSummary();
            showBackupsDialog();
        });
        sheet.show();
    }

    private void createBackupNow() {
        toast(getString(R.string.extras_backup_started));
        new Thread(() -> {
            java.io.File file = eu.kodanetwork.mchost.util.BackupManager.createBackup(this, server, "manual");
            eu.kodanetwork.mchost.util.BackupManager.rotate(this, server.getId(), server.getBackupKeep());
            runOnUiThread(() -> {
                if (file == null) {
                    toast(getString(R.string.extras_backup_failed));
                    return;
                }
                server.setLastBackupAt(System.currentTimeMillis());
                eu.kodanetwork.mchost.model.ServerRepo.get(this).update(server);
                toast(getString(R.string.extras_backup_done,
                        eu.kodanetwork.mchost.util.BackupManager.humanSize(file.length())));
                updateBackupsSummary();
                showBackupsDialog();
            });
        }, "KodaBackup").start();
    }

    private void confirmRestore(final java.io.File file) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.extras_backup_restore),
                getString(R.string.extras_backup_restore_warning,
                        eu.kodanetwork.mchost.util.BackupManager.humanDate(file.lastModified())));

        sheet.primary(getString(R.string.extras_backup_restore), v -> {
            sheet.sheet.dismiss();
            boolean running = server.state == eu.kodanetwork.mchost.model.ServerInstance.State.ONLINE
                    || server.state == eu.kodanetwork.mchost.model.ServerInstance.State.STARTING;
            if (running) {
                toast(getString(R.string.extras_backup_stop_first));
                return;
            }
            toast(getString(R.string.extras_backup_restoring));
            new Thread(() -> {
                boolean ok = eu.kodanetwork.mchost.util.BackupManager.restore(this, server, file);
                eu.kodanetwork.mchost.util.BackupManager.writeDashboardIndex(this, server);
                runOnUiThread(() -> {
                    toast(getString(ok ? R.string.extras_backup_restored : R.string.extras_backup_failed));
                    updateBackupsSummary();
                });
            }, "KodaBackupRestore").start();
        });
        sheet.secondary(getString(android.R.string.cancel), v -> sheet.sheet.dismiss());
        sheet.show();
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** reads {@code efficiency.enabled} from plugins/KodaDash/config.yml. */
    private boolean readPluginEfficiencyFlag() {
        try {
            java.io.File config = new java.io.File(server.getServerDir() + "/plugins/KodaDash/config.yml");
            if (!config.exists()) return false;
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(config))) {
                String line;
                boolean inEfficiency = false;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("efficiency:")) { inEfficiency = true; continue; }
                    if (inEfficiency) {
                        if (!line.startsWith(" ") && !line.startsWith("\t")) { inEfficiency = false; continue; }
                        if (trimmed.startsWith("enabled:")) return trimmed.toLowerCase().contains("true");
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * writes {@code efficiency.enabled} into plugins/KodaDash/config.yml. the dashboard plugin
     * reads this value when it starts; a running server picks it up after a restart.
     */
    private void writePluginEfficiencyFlag(boolean enabled) {
        try {
            java.io.File config = new java.io.File(server.getServerDir() + "/plugins/KodaDash/config.yml");
            if (!config.exists()) {
                toast(getString(R.string.extras_power_needs_dash));
                return;
            }
            java.util.List<String> lines = new java.util.ArrayList<>();
            boolean inEfficiency = false, replaced = false;
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(config))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("efficiency:")) { inEfficiency = true; lines.add(line); continue; }
                    if (inEfficiency) {
                        if (!line.startsWith(" ") && !line.startsWith("\t")) inEfficiency = false;
                        else if (trimmed.startsWith("enabled:")) {
                            lines.add("  enabled: " + enabled);
                            replaced = true;
                            continue;
                        }
                    }
                    lines.add(line);
                }
            }
            if (!replaced) {
                lines.add("efficiency:");
                lines.add("  enabled: " + enabled);
            }
            try (java.io.BufferedWriter writer = new java.io.BufferedWriter(new java.io.FileWriter(config))) {
                for (String line : lines) {
                    writer.write(line);
                    writer.newLine();
                }
            }
            toast(getString(enabled ? R.string.extras_power_on : R.string.extras_power_off));
        } catch (Exception e) {
            android.util.Log.w("ServerDetail", "Could not write the efficiency flag: " + e.getMessage());
        }
    }

    private void showAddonOptions(String addonType, android.widget.CompoundButton toggleSwitch) {
        final com.google.android.material.bottomsheet.BottomSheetDialog dialog =
                inflateSheet(R.layout.dialog_praetor_addon, false);
        
        TextView tvTitle = dialog.findViewById(R.id.tv_praetor_title);
        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
        tvTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));

        TextView tvSubtitle = dialog.findViewById(R.id.tv_addon_title);
        tvSubtitle.setText(addonType.equals("bedrock") ? "BEDROCK SUPPORT" : "VOICECHAT SUPPORT");

        boolean isEnabled = addonType.equals("bedrock") ? server.isBedrockSupport() : server.isVoicechat();
        boolean hasCustomDomain = server.getCustomDomain() != null && !server.getCustomDomain().isEmpty();

        com.google.android.material.button.MaterialButton btnToggle = dialog.findViewById(R.id.btn_addon_toggle);
        com.google.android.material.button.MaterialButton btnChange = dialog.findViewById(R.id.btn_addon_change_domain);
        com.google.android.material.button.MaterialButton btnUnlink = dialog.findViewById(R.id.btn_addon_unlink_domain);

        btnToggle.setText(isEnabled ? "TURN OFF" : "TURN ON");
        btnToggle.setOnClickListener(v -> {
            if (!isEnabled) {
                toggleSwitch.setChecked(true);
                if (addonType.equals("bedrock")) {
                    server.setBedrockSupport(true);
                    updateBedrockDisplay();
                } else {
                    server.setVoicechat(true);
                }
                repo.update(server);
                triggerAddonRestart();
                
                android.content.Intent intent = new android.content.Intent(ServerDetailActivity.this, CustomDnsWizardActivity.class);
                intent.putExtra("SERVER_ID", server.getId());
                intent.putExtra("SERVER_PORT", server.getPort());
                intent.putExtra("TARGET_RECORD", addonType);
                startActivity(intent);
                
                dialog.dismiss();
            } else {
                dialog.dismiss();
                showAddonWarningDialog(addonType, toggleSwitch);
            }
        });

        if (isEnabled && hasCustomDomain) {
            btnChange.setVisibility(View.VISIBLE);
            btnUnlink.setVisibility(View.VISIBLE);
            
            btnChange.setOnClickListener(v -> {
                android.content.Intent intent = new android.content.Intent(ServerDetailActivity.this, CustomDnsWizardActivity.class);
                intent.putExtra("SERVER_ID", server.getId());
                intent.putExtra("SERVER_PORT", server.getPort());
                intent.putExtra("TARGET_RECORD", addonType);
                startActivity(intent);
                dialog.dismiss();
            });

            btnUnlink.setOnClickListener(v -> {
                android.widget.Toast.makeText(this, getString(R.string.sd_toast_unlinked_domain), android.widget.Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            });
        } else if (isEnabled) {
            btnChange.setVisibility(View.VISIBLE);
            btnUnlink.setVisibility(View.GONE);
            
            btnChange.setText(getString(R.string.sd_link_custom_domain));
            btnChange.setOnClickListener(v -> {
                android.content.Intent intent = new android.content.Intent(ServerDetailActivity.this, CustomDnsWizardActivity.class);
                intent.putExtra("SERVER_ID", server.getId());
                intent.putExtra("SERVER_PORT", server.getPort());
                intent.putExtra("TARGET_RECORD", addonType);
                startActivity(intent);
                dialog.dismiss();
            });
        } else {
            btnChange.setVisibility(View.GONE);
            btnUnlink.setVisibility(View.GONE);
        }

        dialog.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, dialog);
    }

    private void showAddonWarningDialog(String addonType, android.widget.CompoundButton toggleSwitch) {
        final com.google.android.material.bottomsheet.BottomSheetDialog dialog =
                inflateSheet(R.layout.dialog_praetor_addon, false);
        
        TextView tvTitle = dialog.findViewById(R.id.tv_praetor_title);
        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
        tvTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));

        TextView tvSubtitle = dialog.findViewById(R.id.tv_addon_title);
        tvSubtitle.setText(addonType.equals("bedrock") ? "BEDROCK SUPPORT" : "VOICECHAT SUPPORT");
        
        boolean hasCustomDomain = server.getCustomDomain() != null && !server.getCustomDomain().trim().isEmpty() && !server.getCustomDomain().contains("koda.network");
        
        dialog.findViewById(R.id.layout_addon_options).setVisibility(View.GONE);
        dialog.findViewById(R.id.layout_addon_warning).setVisibility(View.VISIBLE);
        
        TextView tvWarningText = dialog.findViewById(R.id.tv_addon_warning_text);
        String warningText = "The server will be stopped.\n";
        if (addonType.equals("bedrock")) {
            warningText += "The 'Geyser-Spigot' and 'floodgate' plugins and their folders will be deleted.\n";
        } else {
            warningText += "The 'voicechat' plugin and its folder will be deleted.\n";
        }
        if (hasCustomDomain) {
            warningText += "\n⚠ YOU MUST DELETE THE SRV RECORD ⚠\n";
            if (addonType.equals("bedrock")) {
                warningText += "_minecraft._udp." + server.getCustomDomain();
            } else {
                warningText += "_voicechat._udp." + server.getCustomDomain();
            }
            warningText += "\nfrom your DNS provider manually!";
        }
        tvWarningText.setText(warningText);
        
        TextView tvCountdown = dialog.findViewById(R.id.tv_addon_countdown);
        com.google.android.material.button.MaterialButton btnConfirm = dialog.findViewById(R.id.btn_addon_confirm_off);
        
        new android.os.CountDownTimer(10000, 1000) {
            public void onTick(long millisUntilFinished) {
                tvCountdown.setText(String.valueOf(millisUntilFinished / 1000));
            }
            public void onFinish() {
                tvCountdown.setVisibility(View.GONE);
                btnConfirm.setEnabled(true);
            }
        }.start();
        
        btnConfirm.setOnClickListener(confirmView -> {
            if (addonType.equals("bedrock")) {
                server.setBedrockSupport(false);
                updateBedrockDisplay();
            } else {
                server.setVoicechat(false);
            }
            repo.update(server);
            toggleSwitch.setChecked(false);
            
            cleanupAddonFiles(addonType);
            dialog.dismiss();
        });
        
        dialog.findViewById(R.id.btn_addon_cancel).setOnClickListener(cancelView -> {
            dialog.dismiss();
        });
        
        dialog.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, dialog);
    }

    private void cleanupAddonFiles(String addonType) {
        if (server.isRunning()) {
            android.content.Intent intent = new android.content.Intent(this, eu.kodanetwork.mchost.service.KodaServerService.class);
            intent.setAction(eu.kodanetwork.mchost.service.KodaServerService.ACTION_STOP);
            intent.putExtra(eu.kodanetwork.mchost.service.KodaServerService.EXTRA_ID, server.getId());
            startService(intent);
        }
        
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            File pluginsDir = new File(server.getServerDir(), "plugins");
            if (addonType.equals("bedrock")) {
                File geyserJar = new File(pluginsDir, "Geyser.jar");
                File geyserSpigotJar = new File(pluginsDir, "Geyser-Spigot.jar");
                File floodgateJar = new File(pluginsDir, "Floodgate.jar");
                File floodgateBukkitJar = new File(pluginsDir, "floodgate-bukkit.jar");
                File floodgateOldJar = new File(pluginsDir, "floodgate-spigot.jar");
                if (geyserJar.exists()) geyserJar.delete();
                if (geyserSpigotJar.exists()) geyserSpigotJar.delete();
                if (floodgateJar.exists()) floodgateJar.delete();
                if (floodgateBukkitJar.exists()) floodgateBukkitJar.delete();
                if (floodgateOldJar.exists()) floodgateOldJar.delete();
                deleteRecursive(new File(pluginsDir, "Geyser-Spigot"));
                deleteRecursive(new File(pluginsDir, "floodgate"));
            } else {
                File vcJar = new File(pluginsDir, "Voicechat.jar");
                File vcJarOld = new File(pluginsDir, "voicechat-bukkit.jar");
                if (vcJar.exists()) vcJar.delete();
                if (vcJarOld.exists()) vcJarOld.delete();
                deleteRecursive(new File(pluginsDir, "voicechat"));
            }
            android.widget.Toast.makeText(this, getString(R.string.sd_toast_addon_removed), android.widget.Toast.LENGTH_SHORT).show();
        }, server.isRunning() ? 4000 : 500);
    }

    private void setupGameplaySettings() {
        File propsFile = new File(server.getServerDir(), "server.properties");
        java.util.Properties props = new java.util.Properties();
        if (propsFile.exists()) {
            try (java.io.FileInputStream fis = new java.io.FileInputStream(propsFile)) {
                props.load(fis);
            } catch (Exception ignored) {}
        }

        EditText etMaxPlayers = findViewById(R.id.et_max_players);
        android.widget.Spinner spinnerDifficulty = findViewById(R.id.spinner_difficulty);
        android.widget.SeekBar sbViewDistance = findViewById(R.id.sb_view_distance);
        android.widget.SeekBar sbSimDistance = findViewById(R.id.sb_sim_distance);
        TextView tvViewDistanceVal = findViewById(R.id.tv_view_distance_val);
        TextView tvSimDistanceVal = findViewById(R.id.tv_sim_distance_val);
        android.widget.CompoundButton switchOnlineMode = findViewById(R.id.switch_online_mode);
        android.widget.CompoundButton switchHardcore = findViewById(R.id.switch_hardcore);
        android.widget.CompoundButton switchPvp = findViewById(R.id.switch_pvp);
        android.widget.CompoundButton switchFlight = findViewById(R.id.switch_flight);
        EditText etMotd = findViewById(R.id.et_motd);
        android.widget.Spinner spinnerGamemode = findViewById(R.id.spinner_gamemode);
        android.widget.CompoundButton switchForceGamemode = findViewById(R.id.switch_force_gamemode);

        if (etMaxPlayers == null) return;

        // extra card: backups and power saving (world pre-generation is asked in the wizard)
        setupExtrasCard();
        // automation: jobs are created here, the app service runs them
        setupScheduleCard();
        // MOTD colour builder and the device warning switch
        setupMotdBuilder(etMotd);
        setupDeviceWarningSwitch();

        // switch the Minecraft version of an existing Paper server (tappable row)
        android.view.View versionRow = findViewById(R.id.row_settings_version);
        if (versionRow != null) versionRow.setOnClickListener(v -> showVersionSwitchSheet());
        android.widget.TextView versionCurrent = findViewById(R.id.tv_version_current);
        if (versionCurrent != null) {
            versionCurrent.setText(getString(R.string.version_switch_current_label, server.getVersion()));
        }

        // fill in the current values
        etMaxPlayers.setText(props.getProperty("max-players", "20"));

        String[] difficulties = {"peaceful", "easy", "normal", "hard"};
        int selectedLayout = android.R.layout.simple_spinner_item;
        int choiceLayout = android.R.layout.simple_spinner_dropdown_item;
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(this, selectedLayout, difficulties);
        adapter.setDropDownViewResource(choiceLayout);
        spinnerDifficulty.setAdapter(adapter);

        String diff = difficultyNameFromProp(props.getProperty("difficulty", "easy"));
        for (int i=0; i<difficulties.length; i++) {
            if (difficulties[i].equalsIgnoreCase(diff)) spinnerDifficulty.setSelection(i);
        }

        final String[] gamemodes = {"survival", "creative", "adventure", "spectator"};
        if (spinnerGamemode != null) {
            android.widget.ArrayAdapter<String> gmAdapter = new android.widget.ArrayAdapter<>(this, selectedLayout, gamemodes);
            gmAdapter.setDropDownViewResource(choiceLayout);
            spinnerGamemode.setAdapter(gmAdapter);
            String gm = gamemodeNameFromProp(props.getProperty("gamemode", "survival"));
            for (int i = 0; i < gamemodes.length; i++) {
                if (gamemodes[i].equalsIgnoreCase(gm)) spinnerGamemode.setSelection(i);
            }
        }
        if (switchForceGamemode != null) {
            switchForceGamemode.setChecked("true".equalsIgnoreCase(props.getProperty("force-gamemode", "false")));
        }
        if (etMotd != null) {
            // the file keeps section signs, the field works with ampersands
            String motd = props.getProperty("motd", server.getMotd() != null ? server.getMotd() : "");
            etMotd.setText(eu.kodanetwork.mchost.util.MinecraftColors.toAmpersand(motd));
        }

        int viewDist = 10;
        int simDist = 10;
        try { viewDist = Integer.parseInt(props.getProperty("view-distance", "10")); } catch (Exception ignored) {}
        try { simDist = Integer.parseInt(props.getProperty("simulation-distance", "10")); } catch (Exception ignored) {}
        sbViewDistance.setProgress(Math.max(5, Math.min(32, viewDist)) - 5);
        sbSimDistance.setProgress(Math.max(5, Math.min(32, simDist)) - 5);
        tvViewDistanceVal.setText(String.valueOf(viewDist));
        tvSimDistanceVal.setText(String.valueOf(simDist));

        switchOnlineMode.setChecked("true".equalsIgnoreCase(props.getProperty("online-mode", "true")));
        switchHardcore.setChecked("true".equalsIgnoreCase(props.getProperty("hardcore", "false")));
        switchPvp.setChecked("true".equalsIgnoreCase(props.getProperty("pvp", "true")));
        switchFlight.setChecked("true".equalsIgnoreCase(props.getProperty("allow-flight", "false")));

        // saving
        Runnable saveProps = () -> {
            // a MOTD with crisis phrases reaches every player in the server list, so the
            // support screen opens once (in-memory flag, nothing is logged or sent anywhere)
            if (etMotd != null && !crisisShown
                    && eu.kodanetwork.mchost.util.CrisisTextDetector.matches(etMotd.getText().toString())) {
                crisisShown = true;
                startActivity(new android.content.Intent(this,
                        eu.kodanetwork.mchost.ui.CrisisSupportActivity.class));
            }
            java.util.Map<String, String> updates = new java.util.HashMap<>();
            updates.put("max-players", etMaxPlayers.getText().toString());
            String diffChoice = difficulties[spinnerDifficulty.getSelectedItemPosition()];
            updates.put("difficulty", server.isLegacyProperties()
                    ? String.valueOf(java.util.Arrays.asList(difficulties).indexOf(diffChoice))
                    : diffChoice);
            // vanilla and paper only read section signs, so the typed ampersand codes and
            // hex values are turned into the form the server actually understands
            if (etMotd != null) updates.put("motd",
                    eu.kodanetwork.mchost.util.MinecraftColors.toServerMotd(
                            etMotd.getText().toString(), serverSupportsHexColor()));
            if (spinnerGamemode != null && spinnerGamemode.getSelectedItemPosition() >= 0) {
                String gmChoice = gamemodes[spinnerGamemode.getSelectedItemPosition()];
                updates.put("gamemode", server.isLegacyProperties()
                        ? String.valueOf(java.util.Arrays.asList(gamemodes).indexOf(gmChoice))
                        : gmChoice);
            }
            if (switchForceGamemode != null) updates.put("force-gamemode", String.valueOf(switchForceGamemode.isChecked()));
            updates.put("view-distance", String.valueOf(sbViewDistance.getProgress() + 5));
            updates.put("simulation-distance", String.valueOf(sbSimDistance.getProgress() + 5));
            updates.put("online-mode", String.valueOf(switchOnlineMode.isChecked()));
            updates.put("hardcore", String.valueOf(switchHardcore.isChecked()));
            updates.put("pvp", String.valueOf(switchPvp.isChecked()));
            updates.put("allow-flight", String.valueOf(switchFlight.isChecked()));

            // keep the model in sync so KodaServerService.writeProps() rewrites
            // the same values on the next server start instead of stale ones
            try { server.setMaxPlayers(Integer.parseInt(etMaxPlayers.getText().toString())); } catch (Exception ignored) {}
            if (etMotd != null) server.setMotd(etMotd.getText().toString());
            try { server.setDifficulty(ServerInstance.Difficulty.valueOf(difficulties[spinnerDifficulty.getSelectedItemPosition()])); } catch (Exception ignored) {}
            if (spinnerGamemode != null && spinnerGamemode.getSelectedItemPosition() >= 0) {
                try { server.setGamemode(ServerInstance.Gamemode.valueOf(gamemodes[spinnerGamemode.getSelectedItemPosition()])); } catch (Exception ignored) {}
            }
            server.setPvp(switchPvp.isChecked());
            repo.update(server);

            writePropsEntries(propsFile, updates);
        };

        // Listeners
        etMaxPlayers.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable s) { saveProps.run(); }
        });

        if (etMotd != null) {
            etMotd.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                public void afterTextChanged(android.text.Editable s) { saveProps.run(); }
            });
        }

        spinnerDifficulty.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) { saveProps.run(); }
            public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });

        if (spinnerGamemode != null) {
            spinnerGamemode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) { saveProps.run(); }
                public void onNothingSelected(android.widget.AdapterView<?> p) {}
            });
        }

        android.widget.SeekBar.OnSeekBarChangeListener seekListener = new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar seekBar, int progress, boolean fromUser) {
                if (seekBar == sbViewDistance) tvViewDistanceVal.setText(String.valueOf(progress + 5));
                if (seekBar == sbSimDistance) tvSimDistanceVal.setText(String.valueOf(progress + 5));
            }
            public void onStartTrackingTouch(android.widget.SeekBar seekBar) {}
            public void onStopTrackingTouch(android.widget.SeekBar seekBar) { saveProps.run(); }
        };
        sbViewDistance.setOnSeekBarChangeListener(seekListener);
        sbSimDistance.setOnSeekBarChangeListener(seekListener);

        android.widget.CompoundButton.OnCheckedChangeListener checkListener = (b, c) -> saveProps.run();
        switchOnlineMode.setOnCheckedChangeListener(checkListener);
        switchHardcore.setOnCheckedChangeListener(checkListener);
        switchPvp.setOnCheckedChangeListener(checkListener);
        switchFlight.setOnCheckedChangeListener(checkListener);
        if (switchForceGamemode != null) switchForceGamemode.setOnCheckedChangeListener(checkListener);

        // manual edits of server.properties are allowed, but writeProps() would
        // silently overwrite them from the model on the next start, so warn instead
        checkPropsDriftAndWarn();
    }

    /**
     * re-reads server.properties, restores the strictly app-managed port/ip and
     * warns about manual edits of app-tracked values instead of clobbering them
     * on the next server start. called on screen setup and whenever the user
     * (re)enters the dashboard tab.
     */
    private void checkPropsDriftAndWarn() {
        File propsFile = new File(server.getServerDir(), "server.properties");
        if (!propsFile.exists()) return;
        if (propsDriftDialog != null && propsDriftDialog.isShowing()) return;

        java.util.Properties props = new java.util.Properties();
        try (java.io.FileInputStream fis = new java.io.FileInputStream(propsFile)) {
            props.load(fis);
        } catch (Exception ignored) { return; }

        // server-port and server-ip are strictly app-managed (the tunnel/DNS wiring
        // depends on them), so restore them right away, never offer them as a choice
        java.util.Map<String, String> enforce = new java.util.HashMap<>();
        String filePort = props.getProperty("server-port");
        if (filePort != null && !filePort.trim().equals(String.valueOf(server.getPort()).trim())) {
            enforce.put("server-port", String.valueOf(server.getPort()));
        }
        String fileIp = props.getProperty("server-ip");
        if (fileIp != null && !fileIp.trim().equals("127.0.0.1")) {
            enforce.put("server-ip", "127.0.0.1");
        }
        if (!enforce.isEmpty()) {
            writePropsEntries(propsFile, enforce);
            android.widget.Toast.makeText(this, getString(R.string.sd_props_port_ip_managed), android.widget.Toast.LENGTH_LONG).show();
        }

        java.util.LinkedHashMap<String, String> fileVals = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, String> modelVals = new java.util.LinkedHashMap<>();
        // the file holds the section sign form, the model the ampersand form, so both
        // sides are compared in the server form. without this the dialog showed up on
        // every single server open.
        String rawFileMotd = props.getProperty("motd");
        String fileMotd = rawFileMotd == null ? null
                : eu.kodanetwork.mchost.util.MinecraftColors.repairMojibake(rawFileMotd);
        String modelMotd = server.getMotd();
        if (fileMotd != null && modelMotd != null) {
            boolean hexOk = serverSupportsHexColor();
            String fileCanonical = eu.kodanetwork.mchost.util.MinecraftColors.toPropertiesEscaped(fileMotd);
            String modelCanonical = eu.kodanetwork.mchost.util.MinecraftColors.toServerMotd(modelMotd, hexOk);
            if (fileCanonical.equals(modelCanonical)) {
                if (!fileMotd.equals(rawFileMotd)) {
                    // the file sat in utf-8, rewrite the one value in the server form
                    java.util.Map<String, String> fix = new java.util.HashMap<>();
                    fix.put("motd", eu.kodanetwork.mchost.util.MinecraftColors.toServerMotd(modelMotd, hexOk));
                    writePropsEntries(propsFile, fix);
                }
            } else {
                fileVals.put("motd", eu.kodanetwork.mchost.util.MinecraftColors.toAmpersand(fileMotd));
                modelVals.put("motd", eu.kodanetwork.mchost.util.MinecraftColors.toAmpersand(modelMotd));
            }
        }
        collectPropsDrift(props, "gamemode", server.getGamemodePropValue(), fileVals, modelVals);
        collectPropsDrift(props, "difficulty", server.getDifficultyPropValue(), fileVals, modelVals);
        collectPropsDrift(props, "pvp", String.valueOf(server.isPvp()), fileVals, modelVals);
        collectPropsDrift(props, "white-list", String.valueOf(server.isWhitelist()), fileVals, modelVals);
        collectPropsDrift(props, "max-players", String.valueOf(server.getMaxPlayers()), fileVals, modelVals);

        if (fileVals.isEmpty()) return;

        StringBuilder msg = new StringBuilder(getString(R.string.sd_props_changed_prefix) + "\n\n");
        for (java.util.Map.Entry<String, String> e : fileVals.entrySet()) {
            msg.append(e.getKey()).append(": \"").append(e.getValue())
               .append("\"\n").append(getString(R.string.sd_props_app_value)).append(" \"")
               .append(modelVals.get(e.getKey())).append("\"\n\n");
        }
        msg.append(getString(R.string.sd_props_changed_suffix));

        android.app.Dialog driftDialog = new android.app.Dialog(this);
        driftDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        driftDialog.setContentView(R.layout.dialog_praetor_delete);
        eu.kodanetwork.mchost.util.DialogLandFix.apply(driftDialog);
        if (driftDialog.getWindow() != null) {
            driftDialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            driftDialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        }
        TextView driftTitle = driftDialog.findViewById(R.id.tv_dialog_title);
        if (driftTitle != null) {
            String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
            driftTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        }
        ((TextView) driftDialog.findViewById(R.id.tv_delete_title)).setText(getString(R.string.sd_props_changed_title));
        ((TextView) driftDialog.findViewById(R.id.tv_delete_body)).setText(msg.toString());

        android.widget.Button btnUseManual = driftDialog.findViewById(R.id.btn_dialog_delete);
        btnUseManual.setText(getString(R.string.sd_props_use_manual));
        btnUseManual.setOnClickListener(x -> {
            for (java.util.Map.Entry<String, String> e : fileVals.entrySet()) {
                String v = e.getValue();
                switch (e.getKey()) {
                    case "motd": server.setMotd(eu.kodanetwork.mchost.util.MinecraftColors.toAmpersand(v)); break;
                    case "gamemode":
                        try { server.setGamemode(ServerInstance.Gamemode.valueOf(
                                gamemodeNameFromProp(v))); } catch (Exception ignored) {} break;
                    case "difficulty":
                        try { server.setDifficulty(ServerInstance.Difficulty.valueOf(
                                difficultyNameFromProp(v))); } catch (Exception ignored) {} break;
                    case "pvp": server.setPvp(Boolean.parseBoolean(v)); break;
                    case "white-list": server.setWhitelist(Boolean.parseBoolean(v)); break;
                    case "max-players":
                        try { server.setMaxPlayers(Integer.parseInt(v)); } catch (Exception ignored) {} break;
                }
            }
            repo.update(server);
            driftDialog.dismiss();
        });

        android.widget.Button btnUseApp = driftDialog.findViewById(R.id.btn_dialog_cancel);
        btnUseApp.setText(getString(R.string.sd_props_use_app));
        btnUseApp.setOnClickListener(x -> {
            java.util.Map<String, String> restore = new java.util.HashMap<>();
            if (server.getMotd() != null) {
                // the model is in ampersand form, the file needs the server form
                restore.put("motd", eu.kodanetwork.mchost.util.MinecraftColors.toServerMotd(
                        server.getMotd(), serverSupportsHexColor()));
            }
            if (server.getGamemode() != null) restore.put("gamemode", server.getGamemodePropValue());
            if (server.getDifficulty() != null) restore.put("difficulty", server.getDifficultyPropValue());
            restore.put("pvp", String.valueOf(server.isPvp()));
            restore.put("white-list", String.valueOf(server.isWhitelist()));
            restore.put("max-players", String.valueOf(server.getMaxPlayers()));

            // reflect the restored model values in the widgets; every programmatic
            // change re-fires saveProps, so write the model values again last to
            // make sure the file ends up matching the model
            EditText etMaxPlayers = findViewById(R.id.et_max_players);
            EditText etMotd = findViewById(R.id.et_motd);
            android.widget.Spinner spinnerDifficulty = findViewById(R.id.spinner_difficulty);
            android.widget.Spinner spinnerGamemode = findViewById(R.id.spinner_gamemode);
            android.widget.CompoundButton switchPvp = findViewById(R.id.switch_pvp);
            if (etMaxPlayers != null) etMaxPlayers.setText(String.valueOf(server.getMaxPlayers()));
            if (etMotd != null && server.getMotd() != null) {
                etMotd.setText(eu.kodanetwork.mchost.util.MinecraftColors.toAmpersand(server.getMotd()));
            }
            if (spinnerGamemode != null && server.getGamemode() != null) {
                String[] gamemodes = {"survival", "creative", "adventure", "spectator"};
                for (int i = 0; i < gamemodes.length; i++) {
                    if (gamemodes[i].equalsIgnoreCase(server.getGamemode().name())) spinnerGamemode.setSelection(i);
                }
            }
            if (spinnerDifficulty != null && server.getDifficulty() != null) {
                String[] difficulties = {"peaceful", "easy", "normal", "hard"};
                for (int i = 0; i < difficulties.length; i++) {
                    if (difficulties[i].equalsIgnoreCase(server.getDifficulty().name())) spinnerDifficulty.setSelection(i);
                }
            }
            if (switchPvp != null) switchPvp.setChecked(server.isPvp());
            writePropsEntries(propsFile, restore);

            driftDialog.dismiss();
        });

        driftDialog.setOnDismissListener(d -> propsDriftDialog = null);
        propsDriftDialog = driftDialog;
        driftDialog.show();
    }

    /** 1.12.2 writes gamemode/difficulty as a number, 1.13+ as a name. */
    private static String gamemodeNameFromProp(String v) {
        String[] names = {"survival", "creative", "adventure", "spectator"};
        try {
            int i = Integer.parseInt(v.trim());
            if (i >= 0 && i < names.length) return names[i];
        } catch (Exception ignored) {}
        return v.trim().toLowerCase();
    }

    private static String difficultyNameFromProp(String v) {
        String[] names = {"peaceful", "easy", "normal", "hard"};
        try {
            int i = Integer.parseInt(v.trim());
            if (i >= 0 && i < names.length) return names[i];
        } catch (Exception ignored) {}
        return v.trim().toLowerCase();
    }

    private void collectPropsDrift(java.util.Properties props, String key, String modelVal,
                                   java.util.Map<String, String> fileVals, java.util.Map<String, String> modelVals) {
        if (modelVal == null) return;
        String fileVal = props.getProperty(key);
        if (fileVal != null && !fileVal.trim().equalsIgnoreCase(modelVal.trim())) {
            fileVals.put(key, fileVal.trim());
            modelVals.put(key, modelVal.trim());
        }
    }

    /** updates the given keys in a .properties-style file, all other lines stay. */
    private void writePropsEntries(File propsFile, java.util.Map<String, String> updates) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (propsFile.exists()) {
            try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(propsFile))) {
                String l; while ((l = br.readLine()) != null) lines.add(l);
            } catch (Exception ignored) {}
        }
        for (java.util.Map.Entry<String, String> e : updates.entrySet()) {
            boolean found = false;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).trim().startsWith(e.getKey() + "=")) {
                    lines.set(i, e.getKey() + "=" + e.getValue());
                    found = true; break;
                }
            }
            if (!found) lines.add(e.getKey() + "=" + e.getValue());
        }
        try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(propsFile))) {
            for (String l : lines) pw.println(l);
        } catch (Exception ignored) {}
    }

    
    private void showModrinthSearch() {
        if (!OnlineFeatures.available(this)) return;
        com.google.android.material.bottomsheet.BottomSheetDialog dialog = new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        dialog.setContentView(R.layout.dialog_modrinth_search);
        
        android.view.Window window = dialog.getWindow();
        setupWindowDecor(window);
        
        dialog.setOnShowListener(d -> {
            com.google.android.material.bottomsheet.BottomSheetDialog bsd = (com.google.android.material.bottomsheet.BottomSheetDialog) d;
            android.widget.FrameLayout bottomSheet = bsd.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                com.google.android.material.bottomsheet.BottomSheetBehavior<android.view.View> behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(bottomSheet);
                bottomSheet.getLayoutParams().height = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
                bottomSheet.requestLayout();
                behavior.setPeekHeight(android.content.res.Resources.getSystem().getDisplayMetrics().heightPixels);
                behavior.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
            }
        });
        
        android.widget.EditText etSearch = dialog.findViewById(R.id.et_modrinth_search);
        android.widget.ImageButton btnSubmit = dialog.findViewById(R.id.btn_modrinth_search_submit);
        androidx.recyclerview.widget.RecyclerView rvResults = dialog.findViewById(R.id.rv_modrinth_results);
        android.widget.ProgressBar pb = dialog.findViewById(R.id.pb_modrinth_search);
        
        rvResults.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        
        eu.kodanetwork.mchost.ui.adapters.ModrinthSearchAdapter adapter = new eu.kodanetwork.mchost.ui.adapters.ModrinthSearchAdapter(this, (project, pbDownload, btn) -> {
            pbDownload.setVisibility(android.view.View.VISIBLE);
            btn.setVisibility(android.view.View.GONE);
            new Thread(() -> {
                try {
                    String projectId = project.optString("project_id", project.optString("id"));
                    String projectTitle = project.optString("title");
                    String versionUrl = "https://api.modrinth.com/v2/project/" + projectId + "/version";
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(versionUrl).openConnection();
                    conn.setRequestProperty("User-Agent", "KodaNetwork/1.0");
                    java.io.InputStream in = conn.getInputStream();
                    java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                    in.close();
                    
                    org.json.JSONArray versions = new org.json.JSONArray(sb.toString());
                    if (versions.length() > 0) {
                        org.json.JSONObject latest = versions.getJSONObject(0);
                        org.json.JSONArray files = latest.getJSONArray("files");
                        if (files.length() > 0) {
                            org.json.JSONObject file = files.getJSONObject(0);
                            String dlUrl = file.getString("url");
                            String sha1 = file.getJSONObject("hashes").getString("sha1");
                            
                            runOnUiThread(() -> {
                                pbDownload.setVisibility(android.view.View.GONE);
                                btn.setVisibility(android.view.View.VISIBLE);
                                dialog.dismiss();
                                
                                java.io.File propsFile = new java.io.File(server.getServerDir(), "server.properties");
                                try {
                                    java.util.List<String> linesProps = new java.util.ArrayList<>();
                                    if (propsFile.exists()) {
                                        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(propsFile))) {
                                            String l; while ((l = br.readLine()) != null) linesProps.add(l);
                                        }
                                    }
                                    boolean foundUrl = false, foundSha1 = false;
                                    for (int i = 0; i < linesProps.size(); i++) {
                                        if (linesProps.get(i).trim().startsWith("resource-pack=")) {
                                            linesProps.set(i, "resource-pack=" + dlUrl);
                                            foundUrl = true;
                                        } else if (linesProps.get(i).trim().startsWith("resource-pack-sha1=")) {
                                            linesProps.set(i, "resource-pack-sha1=" + sha1);
                                            foundSha1 = true;
                                        }
                                    }
                                    if (!foundUrl) linesProps.add("resource-pack=" + dlUrl);
                                    if (!foundSha1) linesProps.add("resource-pack-sha1=" + sha1);
                                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(propsFile))) {
                                        for (String l : linesProps) pw.println(l);
                                    }
                                } catch (Exception ignored) {}
                                
                                android.widget.TextView tvUrl = findViewById(R.id.tv_resource_pack_url);
                                if (tvUrl != null) tvUrl.setText(dlUrl);
                                
                                android.widget.Toast.makeText(ServerDetailActivity.this, "Resource Pack applied: " + projectTitle, android.widget.Toast.LENGTH_SHORT).show();
                            });
                            return;
                        }
                    }
                    runOnUiThread(() -> {
                        pbDownload.setVisibility(android.view.View.GONE);
                        btn.setVisibility(android.view.View.VISIBLE);
                        android.widget.Toast.makeText(ServerDetailActivity.this, "No valid files found for " + projectTitle, android.widget.Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        pbDownload.setVisibility(android.view.View.GONE);
                        btn.setVisibility(android.view.View.VISIBLE);
                        android.widget.Toast.makeText(ServerDetailActivity.this, "Error fetching versions: " + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                    });
                }
            }).start();
        });
        rvResults.setAdapter(adapter);
        
        android.view.View.OnClickListener doSearch = v -> {
            String query = etSearch.getText().toString().trim();
            
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
            pb.setVisibility(android.view.View.VISIBLE);
            
            new Thread(() -> {
                try {
                    String urlStr = "https://api.modrinth.com/v2/search?limit=100&facets=[[%22project_type:resourcepack%22]]";
                    if (!query.isEmpty()) {
                        urlStr += "&query=" + java.net.URLEncoder.encode(query, "UTF-8");
                    }
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
                    conn.setRequestProperty("User-Agent", "KodaNetwork/1.0");
                    
                    java.io.InputStream in = conn.getInputStream();
                    java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                    in.close();
                    
                    org.json.JSONObject result = new org.json.JSONObject(sb.toString());
                    org.json.JSONArray hits = result.getJSONArray("hits");
                    
                    runOnUiThread(() -> {
                        pb.setVisibility(android.view.View.GONE);
                        adapter.setResults(hits);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        pb.setVisibility(android.view.View.GONE);
                        android.widget.Toast.makeText(ServerDetailActivity.this, "Search error: " + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                    });
                }
            }).start();
        };
        
        btnSubmit.setOnClickListener(doSearch);
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                doSearch.onClick(v);
                return true;
            }
            return false;
        });
        
        // search once on open, that fills the list with popular packs
        doSearch.onClick(null);
        
        eu.kodanetwork.mchost.util.SheetFix.apply(dialog);
        OnlineFeatures.dismissOffline(dialog);
        dialog.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, dialog);
    }

    /** true when the server is 1.16 or newer and therefore understands the hex wire. */
    private boolean serverSupportsHexColor() {
        String v = server == null ? "" : server.getVersion();
        try {
            String[] parts = v.split("\\.");
            if (parts.length < 2) return true;
            int minor = Integer.parseInt(parts[1]);
            if (Integer.parseInt(parts[0]) > 1) return true;      // the 26.x scheme
            return minor >= 16;
        } catch (Exception e) {
            return true;
        }
    }

    /** true when a jar already sits in the server folder, in versions/ or one level deeper. */
    private boolean hasLocalServerJar() {
        java.io.File dir = new java.io.File(server.getServerDir());
        java.io.File[] root = dir.listFiles((d, name) -> name.endsWith(".jar"));
        if (root != null && root.length > 0) return true;
        java.io.File versions = new java.io.File(dir, "versions");
        java.io.File[] vdirs = versions.listFiles();
        if (vdirs != null) {
            for (java.io.File v : vdirs) {
                java.io.File[] jars = v.listFiles((d, name) -> name.endsWith(".jar"));
                if (jars != null && jars.length > 0) return true;
            }
        }
        java.io.File[] subs = dir.listFiles(java.io.File::isDirectory);
        if (subs != null) {
            for (java.io.File sub : subs) {
                String n = sub.getName().toLowerCase();
                if (n.equals("plugins") || n.equals("mods") || n.equals("libraries") || n.equals("logs")
                        || n.equals("cache") || n.equals("world") || n.startsWith("world_") || n.equals(".sys")) {
                    continue;
                }
                java.io.File[] jars = sub.listFiles((d, name) -> name.endsWith(".jar"));
                if (jars != null && jars.length > 0) return true;
            }
        }
        return false;
    }

    private void downloadJar() {
        if (!OnlineFeatures.available(this)) return;
        server.state = ServerInstance.State.INSTALLING;
        updateDash();
        dlProgress.setVisibility(View.VISIBLE);
        tvDlMsg.setVisibility(View.VISIBLE);
        btnDlJar.setEnabled(false);
        tabs.selectTab(tabs.getTabAt(1)); // show the console
        
        if (layoutFullLoading != null) {
            showFullLoading();
            if (tvFullLoadingMsg != null) tvFullLoadingMsg.setText(getString(R.string.dl_downloading, "0", "0"));
        }

        new JarDownloader(this).download(server, new JarDownloader.Cb() {
            @Override public void onProgress(int p, String m) {
                tvDlMsg.setText(m);
                if (layoutFullLoading != null && layoutFullLoading.getVisibility() == View.VISIBLE && tvFullLoadingMsg != null) {
                    tvFullLoadingMsg.setText(m);
                }
                appendLog("[Download] " + m);
            }
            @Override public void onDone(File f) {
                dlProgress.setVisibility(View.GONE);
                tvDlMsg.setVisibility(View.GONE);
                btnDlJar.setEnabled(true);
                if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
                
                server.state = ServerInstance.State.OFFLINE;
                updateDash();
                appendLog(getString(R.string.dl_done));
                Toast.makeText(ServerDetailActivity.this, "✓ " + getString(R.string.status_installing), Toast.LENGTH_SHORT).show();
                if (getIntent().getBooleanExtra("auto_setup", false)) {
                    getIntent().removeExtra("auto_setup");
                    server.state = ServerInstance.State.SETTING_UP;
                    repo.update(server);
                }
                checkEulaAndStart();
            }
            @Override public void onError(String e) {
                dlProgress.setVisibility(View.GONE);
                tvDlMsg.setVisibility(View.GONE);
                btnDlJar.setEnabled(true);
                if (layoutFullLoading != null) layoutFullLoading.setVisibility(View.GONE);
                server.state = ServerInstance.State.OFFLINE;
                updateDash();
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(ServerDetailActivity.this)
                    .setTitle(getString(R.string.sd_dialog_download_failed)).setMessage(e)
                    .setPositiveButton("OK", null).show();
            }
        });
    }

    // ── Uptime Ticker ─────────────────────────────────────────────────────────

    private String lastTheme = "modern";
    private String lastThemeMode = "dark";
    private boolean lastMonoEnabled = false;

    private android.net.ConnectivityManager.NetworkCallback netCb;

    /** slow-internet banner: link bandwidth below this threshold means warn the user. */
    private void registerNetQualityWatcher() {
        TextView banner = findViewById(R.id.tv_net_warning);
        if (banner == null) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            if (netCb != null) { try { cm.unregisterNetworkCallback(netCb); } catch (Exception ignored) {} }
            netCb = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities caps) {
                    boolean slow = caps.getLinkDownstreamBandwidthKbps() > 0
                            && caps.getLinkDownstreamBandwidthKbps() < 1500;
                    runOnUiThread(() -> {
                        if (!OnlineFeatures.available(ServerDetailActivity.this)) {
                            banner.setText(R.string.net_offline_warning);
                            banner.setVisibility(View.VISIBLE);
                        } else if (slow) {
                            banner.setText(getString(R.string.net_quality_warning));
                            banner.setBackgroundColor(0x33FFCC00);
                            banner.setTextColor(0xFFFFCC00);
                            banner.setVisibility(android.view.View.VISIBLE);
                        } else {
                            banner.setVisibility(android.view.View.GONE);
                        }
                    });
                }
                @Override public void onLost(android.net.Network n) {
                    runOnUiThread(() -> {
                        banner.setText(getString(R.string.net_offline_warning));
                        banner.setBackgroundColor(0x44FF4444);
                        banner.setTextColor(0xFFFF4444);
                        banner.setVisibility(android.view.View.VISIBLE);
                        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(ServerDetailActivity.this, 250);
                        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(ServerDetailActivity.this, 400), 450);
                    });
                }
            };
            cm.registerDefaultNetworkCallback(netCb);
        } catch (Exception e) {
            android.util.Log.d("ServerDetail", "net watcher failed", e);
        }
    }

    protected void onResume() {
        super.onResume();
        registerNetQualityWatcher();
        startNetworkUsageTicker();
        // re-theme the dynamically built dashboard/tab content for light mode
        eu.kodanetwork.mchost.util.ThemeHelper.reapply(this);
        // re-sync the control buttons: if the service died while we were in the
        // background (e.g. MIUI killed the app), nothing else ever re-enables START
        if (server != null) {
            try { updateDash(); } catch (Exception ignored) {}
        }
        if (tvJoinAddr != null && server != null) {
            updateJoinAddressDisplay();
        }
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        String currentTheme = prefs.getString("app_theme", "modern");
        String currentMode = prefs.getString("theme_mode", "dark");
        boolean currentMonoEnabled = eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this);
        if (lastTheme.equals("modern") && lastThemeMode.equals("dark")) {
            // first run init check, onCreate might not have set it up explicitly
        }
        
        if (!currentTheme.equals(lastTheme) || !currentMode.equals(lastThemeMode)
                || currentMonoEnabled != lastMonoEnabled) {
            lastTheme = currentTheme;
            lastThemeMode = currentMode;
            lastMonoEnabled = currentMonoEnabled;
            recreate();
        }
        
        
        checkForUpdatesAsync();
        for (TiltEffectHelper helper : tiltHelpers) {
            helper.register();
        }
    }

    private final android.os.Handler netUsageHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable netUsageTick = new Runnable() {
        @Override public void run() {
            TextView tv = findViewById(R.id.tv_network_usage);
            if (tv != null && server != null) {
                try {
                    android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                            getSystemService(Context.CONNECTIVITY_SERVICE);
                    boolean onMobile = cm != null && cm.isActiveNetworkMetered();
                    eu.kodanetwork.mchost.util.NetworkPolicy.Rule worst = null;
                    int worstPct = -1; long used = 0, limit = 0;
                    for (eu.kodanetwork.mchost.util.NetworkPolicy.Rule r :
                            eu.kodanetwork.mchost.util.NetworkPolicy.getRules(ServerDetailActivity.this, server.getId())) {
                        if (!(onMobile ? r.mobile : r.wifi)) continue;
                        eu.kodanetwork.mchost.util.NetworkPolicy.Usage u =
                                eu.kodanetwork.mchost.util.NetworkPolicy.usageFor(ServerDetailActivity.this, r.periodDays);
                        long ru = onMobile ? u.mobileBytes : u.wifiBytes;
                        if (r.limitBytes <= 0) continue;
                        int pct = (int) Math.min(100, ru * 100 / r.limitBytes);
                        if (pct > worstPct) { worstPct = pct; worst = r; used = ru; limit = r.limitBytes; }
                    }
                    if (netDashCard != null && tv.getParent() == netDashCard) {
                        netDashCard.setVisibility(worst != null ? View.VISIBLE : View.GONE);
                    }
                    if (worst != null) {
                        String type = getString(onMobile ? R.string.net_rule_mobile : R.string.net_rule_wifi);
                        if (netDashBar != null) {
                            netDashBar.setProgress(worstPct);
                            netDashBar.getProgressDrawable().setColorFilter(
                                    eu.kodanetwork.mchost.util.NetworkPolicy.colorForPercent(worstPct),
                                    android.graphics.PorterDuff.Mode.SRC_IN);
                        }
                        if (netDashExtra != null) {
                            eu.kodanetwork.mchost.util.NetworkPolicy.Usage u =
                                    eu.kodanetwork.mchost.util.NetworkPolicy.usageFor(ServerDetailActivity.this, worst.periodDays);
                            netDashExtra.setText(getString(R.string.net_rule_mobile) + " · " + eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(u.mobileBytes)
                                    + "   " + getString(R.string.net_rule_wifi) + " · " + eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(u.wifiBytes)
                                    + " · ↓ " + eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(
                                        (long) eu.kodanetwork.mchost.util.NetworkPolicy.speedBps()) + "/s");
                        }
                        tv.setText(getString(R.string.net_usage_label,
                                eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(used),
                                eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(limit),
                                worstPct, type));
                        tv.setTextColor(eu.kodanetwork.mchost.util.NetworkPolicy.colorForPercent(worstPct));
                        tv.setVisibility(android.view.View.VISIBLE);
                    } else {
                        tv.setVisibility(android.view.View.GONE);
                    }
                } catch (Exception ignored) {}
            }
            netUsageHandler.postDelayed(this, 3000);
        }
    };

    private android.view.ViewGroup netTileHome;

    /** moves the usage tile between the header spot and the dashboard (pref: net_usage_pos). */
    private void relocateNetUsageTile() {
        TextView tile = findViewById(R.id.tv_network_usage);
        if (tile == null) return;
        android.view.ViewGroup parent = (android.view.ViewGroup) tile.getParent();
        if (parent == null) return;
        if (netTileHome == null) netTileHome = parent; // original spot under the header
        boolean dash = "dash".equals(eu.kodanetwork.mchost.App.getPrefs(this).getString("net_usage_pos", "top"));
        View dashPanel = findViewById(R.id.panel_dash);
        android.view.ViewGroup dashHost = null;
        if (dashPanel instanceof android.view.ViewGroup) {
            dashHost = dashPanel instanceof android.widget.ScrollView && ((android.widget.ScrollView) dashPanel).getChildCount() > 0
                    ? (android.view.ViewGroup) ((android.widget.ScrollView) dashPanel).getChildAt(0)
                    : (android.view.ViewGroup) dashPanel;
        }
        boolean hasRules = !eu.kodanetwork.mchost.util.NetworkPolicy.getRules(this, server.getId()).isEmpty();
        if (!hasRules && netDashCard != null) netDashCard.setVisibility(android.view.View.GONE);
        float dd = getResources().getDisplayMetrics().density;
        if (dash && hasRules && dashHost != null && netDashCard != null && parent != netDashCard) {
            parent.removeView(tile);
            tile.setPadding(0, (int) (6 * dd), 0, 0);
            netDashCard.addView(tile, 1);
        }
        if (dash && hasRules && dashHost != null && netDashCard == null) {
            // its own network card BELOW all dashboard tiles, styled like card_controls
            android.widget.LinearLayout card = new android.widget.LinearLayout(this);
            netDashCard = card;
            card.setOrientation(android.widget.LinearLayout.VERTICAL);
            int cp = (int)(12*dd); card.setPadding(cp, cp, cp, cp);
            android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
            cardBg.setColor(eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this) ? 0xFFFFFFFF : 0xFF241C18);
            cardBg.setCornerRadius(getResources().getDimension(R.dimen.koda_corner_radius));
            card.setBackground(cardBg);
            card.setTag(R.id.tag_themed, "BLOCKED");
            android.widget.LinearLayout.LayoutParams cardLp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = (int)(12*dd);
            cardLp.topMargin = (int)(12*dd);
            card.setLayoutParams(cardLp);

            TextView cardTitle = new TextView(this);
            cardTitle.setText(R.string.website_network);
            cardTitle.setTextSize(16);
            cardTitle.setTextColor(0xFFFF6B00);
            cardTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            card.addView(cardTitle);

            parent.removeView(tile);
            tile.setPadding(0, (int)(6*dd), 0, 0);
            card.addView(tile);

            if (netDashBar == null) netDashBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            netDashBar.setMax(100);
            netDashBar.getProgressDrawable().setColorFilter(0xFF3DBE3D, android.graphics.PorterDuff.Mode.SRC_IN);
            card.addView(netDashBar, new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, (int)(6*dd)));

            netDashExtra = new TextView(this);
            netDashExtra.setTextColor(0xFFE8E2D6);
            netDashExtra.setTextSize(12);
            card.addView(netDashExtra);
            dashHost.addView(card);
        } else if (!dash && parent != netTileHome && netDashCard != null) {
            netDashCard.setVisibility(android.view.View.GONE);
            if (tile.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) tile.getParent()).removeView(tile);
                int pad = Math.round(12 * dd);
                tile.setPadding(pad, pad / 4, pad, pad / 4);
                netTileHome.addView(tile, netTileHome.indexOfChild(findViewById(R.id.tv_net_warning)) + 1);
            }
        }
    }

    private android.widget.LinearLayout netDashCard;
    private android.widget.ProgressBar netDashBar;
    private TextView netDashExtra;

    private int d() { return Math.round(16 * getResources().getDisplayMetrics().density / 16f); }

    private void startNetworkUsageTicker() {
        relocateNetUsageTile();
        netUsageHandler.removeCallbacks(netUsageTick);
        netUsageHandler.post(netUsageTick);
    }

    protected void onPause() {
        super.onPause();
        netUsageHandler.removeCallbacks(netUsageTick);
        for (TiltEffectHelper helper : tiltHelpers) {
            helper.unregister();
        }
        if (netCb != null) {
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                        getSystemService(Context.CONNECTIVITY_SERVICE);
                cm.unregisterNetworkCallback(netCb);
            } catch (Exception ignored) {}
            netCb = null;
        }
    }

    /**
     * shows the KodaDash address of this server (same DNS as the join address, plus the dashboard
     * port) as a link that opens the dashboard. the token is appended so it signs in automatically.
     */
    private void updateKodadashLink() {
        refreshHttpsDashboardFlag();
        android.view.View group = findViewById(R.id.layout_kodadash);
        android.widget.TextView tvUrl = findViewById(R.id.tv_kodadash_url);
        if (group == null || tvUrl == null) return;

        boolean enabled = server != null && server.isKodadashSupport() && server.getKodadashPort() > 0;
        group.setVisibility(enabled ? android.view.View.VISIBLE : android.view.View.GONE);
        if (!enabled) return;

        String host = server.getJoinAddress();
        int port = server.getKodadashPort();
        String token = readKodadashToken();

        // with HTTPS enabled the dashboard needs no port (nginx proxies to the tunnel),
        // until then the plain tunnel address is used.
        String shown;
        String url;
        final String directUrl = "http://" + host + ":" + port + (token.isEmpty() ? "" : "?token=" + token);
        if (requireHttpsDashboard()) {
            shown = host;
            url = "https://" + host + (token.isEmpty() ? "" : "/?token=" + token);
        } else {
            shown = host + ":" + port;
            url = directUrl;
        }
        final String finalUrl = url;
        final boolean overHttps = requireHttpsDashboard();

        tvUrl.setText(shown);
        View target = tvUrl;
        target.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            if (overHttps) {
                openKodadashChecked(finalUrl, directUrl);
            } else {
                openExternal(finalUrl);
            }
        });
        target.setOnLongClickListener(v -> {
            copyToClipboard("KodaDash", url);
            return true;
        });
    }

    private void openExternal(String url) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            copyToClipboard("KodaDash", url);
        }
    }

    /**
     * checks the https address before opening it. a 502 from the vps would otherwise land
     * in the browser as a bare error page; here it becomes a proper message with the
     * direct tunnel link as a way out.
     */
    private void openKodadashChecked(final String url, final String directUrl) {
        if (!OnlineFeatures.available(this)) return;
        Toast.makeText(this, getString(R.string.dash_checking), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int code = -1;
            String error = null;
            try {
                java.net.URL u = new java.net.URL(url);
                if (!"https".equalsIgnoreCase(u.getProtocol())) throw new IllegalArgumentException("https only");
                String target = u.getHost();
                if (target == null || target.isEmpty()) throw new IllegalArgumentException("no host");
                // never probe loopback, private or link local addresses
                java.net.InetAddress[] addrs = java.net.InetAddress.getAllByName(target);
                for (java.net.InetAddress a : addrs) {
                    if (a.isAnyLocalAddress() || a.isLoopbackAddress()
                            || a.isLinkLocalAddress() || a.isSiteLocalAddress()) {
                        throw new IllegalArgumentException("private address");
                    }
                }
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");
                code = c.getResponseCode();
                c.disconnect();
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            final int finalCode = code;
            final String finalError = error;
            runOnUiThread(() -> {
                if (finalCode >= 200 && finalCode < 400) {
                    openExternal(url);
                } else {
                    showDashUnreachable(finalCode, finalError, directUrl);
                }
            });
        }, "KodaDashCheck").start();
    }

    /** the "not reachable" sheet, with the direct tunnel link as the way out. */
    private void showDashUnreachable(int code, String error, final String directUrl) {
        final float d = getResources().getDisplayMetrics().density;
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundResource(R.drawable.bg_koda_sheet);
        content.setPadding((int) (24 * d), (int) (12 * d), (int) (24 * d), (int) (24 * d));

        View handle = new View(this);
        android.graphics.drawable.GradientDrawable handleBg = new android.graphics.drawable.GradientDrawable();
        handleBg.setColor(0xFF3A3A44);
        handleBg.setCornerRadius(2 * d);
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams((int) (32 * d), (int) (4 * d));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = (int) (18 * d);
        content.addView(handle, handleLp);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView wordmark = new TextView(this);
        wordmark.setText(android.text.Html.fromHtml(
                "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>",
                android.text.Html.FROM_HTML_MODE_LEGACY));
        wordmark.setTextSize(11f);
        wordmark.setLetterSpacing(0.18f);
        headerRow.addView(wordmark);
        headerRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView triangle = new TextView(this);
        triangle.setText("\u26A0");
        triangle.setTextColor(0xFFFF5449);
        triangle.setTextSize(15f);
        headerRow.addView(triangle);
        content.addView(headerRow);

        TextView title = new TextView(this);
        title.setText(getString(R.string.dash_unreachable_title));
        title.setTextColor(0xFFF5F5F7);
        title.setTextSize(21f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setPadding(0, (int) (10 * d), 0, 0);
        content.addView(title);

        String detail = code > 0
                ? getString(R.string.dash_unreachable_http, server.getJoinAddress(), code)
                : getString(R.string.dash_unreachable_error, server.getJoinAddress(),
                        error == null ? "?" : error);
        TextView body = new TextView(this);
        body.setText(detail + "\n\n" + getString(R.string.dash_unreachable_hint));
        body.setTextColor(0xFFBCBCC6);
        body.setTextSize(14f);
        body.setLineSpacing(2 * d, 1f);
        body.setPadding(0, (int) (10 * d), 0, 0);
        content.addView(body);

        LinearLayout actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = (int) (18 * d);

        TextView close = new TextView(this);
        close.setText(getString(R.string.dash_close));
        close.setTextColor(0xFFBCBCC6);
        close.setTextSize(13f);
        close.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (12 * d));
        close.setClickable(true);
        close.setFocusable(true);
        close.setOnClickListener(v -> sheet.dismiss());
        actionsRow.addView(close);

        com.google.android.material.button.MaterialButton direct =
                new com.google.android.material.button.MaterialButton(this);
        direct.setText(getString(R.string.dash_open_direct));
        direct.setTextColor(0xFF1A0F00);
        direct.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFFF6B00));
        direct.setCornerRadius(getResources().getDimensionPixelSize(R.dimen.koda_control_radius));
        direct.setTextSize(13f);
        direct.setAllCaps(false);
        direct.setInsetTop(0);
        direct.setInsetBottom(0);
        direct.setOnClickListener(v -> {
            sheet.dismiss();
            openExternal(directUrl);
        });
        actionsRow.addView(direct);

        content.addView(actionsRow, actionsLp);
        sheet.setContentView(content);
        sheet.setCancelable(true);
        sheet.show();
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyToSheet(this, sheet);
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(content);
    }

    /**
     * reads app_settings.kodadash_https once per screen (cached) to know whether dashboards are
     * served over HTTPS already. fails closed to the plain address when the setting is unreadable.
     */
    /**
     * whether dashboards are served over HTTPS (app_settings.kodadash_https).
     *
     * read from the preferences and refreshed in the background: the first render after a fresh
     * install may still use the plain address, the next refresh switches to https. doing the HTTP
     * call on the UI thread is not possible (NetworkOnMainThreadException) - that was the reason the
     * link stayed on http.
     */
    private boolean requireHttpsDashboard() {
        return eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("kodadash_https", false);
    }

    private void refreshHttpsDashboardFlag() {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            try {
                String baseUrl = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl();
                String apiKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                okhttp3.Request request = new okhttp3.Request.Builder()
                        .url(baseUrl + "/rest/v1/app_settings?key=eq.kodadash_https&select=value")
                        .addHeader("apikey", apiKey)
                        .addHeader("Authorization", "Bearer " + apiKey)
                        .build();
                try (okhttp3.Response response = new okhttp3.OkHttpClient().newCall(request).execute()) {
                    if (!response.isSuccessful() || response.body() == null) return;
                    org.json.JSONArray rows = new org.json.JSONArray(response.body().string());
                    if (rows.length() == 0) return;
                    boolean enabled = rows.getJSONObject(0).optJSONObject("value").optBoolean("enabled", false);
                    boolean previous = eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("kodadash_https", false);
                    eu.kodanetwork.mchost.App.getPrefs(this).edit().putBoolean("kodadash_https", enabled).apply();
                    if (previous != enabled) {
                        runOnUiThread(this::updateJoinAddressDisplay);
                    }
                }
            } catch (Exception ignored) {}
        }).start();
    }

    /** reads the dashboard token out of this server's plugin or mod config. */
    private String readKodadashToken() {
        try {
            java.io.File config = new java.io.File(server.getServerDir(), "plugins/KodaDash/config.yml");
            if (config.isFile()) {
                try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(config))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("api-token:")) {
                            return trimmed.substring(trimmed.indexOf(':') + 1).trim().replace("\"", "").replace("'", "");
                        }
                    }
                }
            }
            java.io.File modConfig = new java.io.File(server.getServerDir(), "config/kodadash/config.json");
            if (modConfig.isFile()) {
                String body = new String(java.nio.file.Files.readAllBytes(modConfig.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                org.json.JSONObject json = new org.json.JSONObject(body);
                if (json.has("token")) return json.optString("token", "");
            }
        } catch (Exception ignored) {}
        return "";
    }

    // ---------------------------------------------------------------- MCP setup

    private static final String MCP_LOCAL_URL = "http://127.0.0.1:7867/api/mcp";

    /** opens the AI access sheet, or explains why it cannot be opened yet. */
    private void showMcpSheet(final ServerInstance srv) {
        if (!OnlineFeatures.available(this)) return;
        if (srv == null) return;
        if (!srv.isKodadashSupport()) {
            Toast.makeText(this, R.string.mcp_kodadash_off, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!srv.isRunning()) {
            Toast.makeText(this, R.string.mcp_start_first, Toast.LENGTH_SHORT).show();
            return;
        }
        if (readKodadashToken().isEmpty()) {
            Toast.makeText(this, R.string.mcp_load_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        fetchMcp(srv, "");
    }

    private okhttp3.OkHttpClient mcpClient() {
        return new okhttp3.OkHttpClient.Builder()
                .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .build();
    }

    private void fetchMcp(final ServerInstance srv, final String password) {
        final String dashToken = readKodadashToken();
        new Thread(() -> {
            try {
                okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                        .url(MCP_LOCAL_URL)
                        .get()
                        .addHeader("Authorization", "Bearer " + dashToken);
                if (password != null && !password.isEmpty()) {
                    builder.addHeader("X-Dashboard-Password", password);
                }
                try (okhttp3.Response response = mcpClient().newCall(builder.build()).execute()) {
                    String body = response.body() != null ? response.body().string() : "";
                    if (response.code() == 401) {
                        runOnUiThread(() -> {
                            if (password != null && !password.isEmpty()) {
                                Toast.makeText(this, R.string.mcp_password_wrong, Toast.LENGTH_SHORT).show();
                            }
                            showMcpPasswordPrompt(srv);
                        });
                        return;
                    }
                    if (!response.isSuccessful()) {
                        runOnUiThread(() -> Toast.makeText(this, R.string.mcp_load_failed, Toast.LENGTH_SHORT).show());
                        return;
                    }
                    final org.json.JSONObject state = new org.json.JSONObject(body);
                    runOnUiThread(() -> buildMcpSheet(srv, state, password));
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.mcp_start_first, Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void showMcpPasswordPrompt(final ServerInstance srv) {
        if (isFinishing() || isDestroyed()) return;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.mcp_password_title), getString(R.string.mcp_password_desc));
        final android.widget.EditText input = sheet.field("", getString(R.string.mcp_password_hint), false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        sheet.add(input);
        sheet.primary(getString(R.string.mcp_continue), v -> {
            String password = input.getText().toString();
            sheet.sheet.dismiss();
            fetchMcp(srv, password);
        });
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void buildMcpSheet(final ServerInstance srv, final org.json.JSONObject state,
                               final String password) {
        if (isFinishing() || isDestroyed()) return;

        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.mcp_title), srv.getSubdomain());
        sheet.text(getString(R.string.mcp_warning), 0xFFFF8A80);

        String status = getString(state.optBoolean("enabled", false)
                ? R.string.enabled : R.string.disabled);
        sheet.row(getString(R.string.mcp_access),
                status + " · " + getString(R.string.mcp_access_desc), false, v -> {
                    sheet.sheet.dismiss();
                    showMcpAccessSheet(srv, state, password);
                });
        sheet.divider();
        sheet.row(getString(R.string.mcp_permissions), mcpPermissionsSummary(state), false, v -> {
            sheet.sheet.dismiss();
            showMcpPermissionsSheet(srv, state, password);
        });
        sheet.divider();
        sheet.row(getString(R.string.mcp_preview), getString(R.string.mcp_instructions_desc), false, v -> {
            sheet.sheet.dismiss();
            showMcpInstructions(state.optString("instructions", ""), () -> reopenMcp(srv, password));
        });
        sheet.divider();
        sheet.row(getString(R.string.mcp_setup), getString(R.string.mcp_setup_desc), false, v -> {
            sheet.sheet.dismiss();
            showMcpHelpSheet(getString(R.string.mcp_setup), getString(R.string.mcp_setup_body),
                    () -> reopenMcp(srv, password));
        });
        sheet.divider();
        sheet.row(getString(R.string.mcp_troubleshooting), getString(R.string.mcp_troubleshooting_desc), false, v -> {
            sheet.sheet.dismiss();
            showMcpHelpSheet(getString(R.string.mcp_troubleshooting),
                    getString(R.string.mcp_troubleshooting_body), () -> reopenMcp(srv, password));
        });

        sheet.secondary(getString(R.string.praetor_action_cancel), v -> sheet.sheet.dismiss());
        sheet.tall();
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void reopenMcp(ServerInstance srv, String password) {
        fetchMcp(srv, password);
    }

    private String mcpPermissionsSummary(org.json.JSONObject state) {
        if (state.optBoolean("readOnly", false)) return getString(R.string.mcp_readonly);
        java.util.ArrayList<String> parts = new java.util.ArrayList<String>();
        if (state.optBoolean("allowConsole", true)) parts.add(getString(R.string.mcp_cap_console));
        if (state.optBoolean("allowFileWrite", true)) parts.add(getString(R.string.mcp_cap_files));
        if (state.optBoolean("allowSettings", true)) parts.add(getString(R.string.mcp_cap_settings));
        if (state.optBoolean("allowPlugins", true)) parts.add(getString(R.string.mcp_cap_plugins));
        if (state.optBoolean("allowModrinth", true)) parts.add(getString(R.string.mcp_cap_modrinth));
        if (parts.isEmpty()) return getString(R.string.mcp_no_write);
        return android.text.TextUtils.join(" · ", parts);
    }

    private void showMcpAccessSheet(final ServerInstance srv, final org.json.JSONObject state,
                                    final String password) {
        if (isFinishing() || isDestroyed()) return;
        final String[] token = {state.optString("token", "")};
        final boolean[] revealed = {false};
        final android.widget.TextView[] tokenViewHolder = {null};
        final String masked = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022";

        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.mcp_access), srv.getSubdomain());

        final com.google.android.material.switchmaterial.SwitchMaterial enable = sheet.toggle(
                getString(R.string.mcp_enable), state.optBoolean("enabled", false));
        final String endpoint = mcpEndpoint(srv);
        sheet.row(getString(R.string.mcp_endpoint), endpoint, false, v -> {
            copyToClipboard("MCP endpoint", endpoint);
            Toast.makeText(this, R.string.mcp_copied, Toast.LENGTH_SHORT).show();
        });

        sheet.label(getString(R.string.mcp_token));
        final android.widget.TextView tokenView = sheet.text(
                token[0].isEmpty() ? getString(R.string.mcp_token_empty) : masked, 0xFFF0F0F0);
        tokenViewHolder[0] = tokenView;
        tokenView.setTextSize(13);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                this, R.font.font_koda);
        if (koda != null) tokenView.setTypeface(koda);
        tokenView.setOnClickListener(v -> {
            if (token[0].isEmpty()) return;
            revealed[0] = !revealed[0];
            tokenView.setText(revealed[0] ? token[0] : masked);
        });

        enable.setOnCheckedChangeListener((button, checked) -> postMcp(srv,
                mcpBoolPatch("enabled", checked), password,
                updated -> {
                    String fresh = updated.optString("token", "");
                    if (!fresh.isEmpty()) {
                        token[0] = fresh;
                        if (tokenViewHolder[0] != null) {
                            revealed[0] = false;
                            tokenViewHolder[0].setText(masked);
                        }
                    }
                    Toast.makeText(this, R.string.mcp_saved, Toast.LENGTH_SHORT).show();
                },
                this::toastMcpError));

        sheet.row(getString(R.string.mcp_copy), getString(R.string.mcp_token), false, v -> {
            if (token[0].isEmpty()) {
                Toast.makeText(this, R.string.mcp_token_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            copyToClipboard("MCP token", token[0]);
            Toast.makeText(this, R.string.mcp_copied, Toast.LENGTH_SHORT).show();
        });
        sheet.row(getString(R.string.mcp_copy_json), getString(R.string.mcp_copy_json_desc), false, v -> {
            if (token[0].isEmpty()) {
                Toast.makeText(this, R.string.mcp_token_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            copyToClipboard("MCP JSON", mcpJson(endpoint, token[0]));
            Toast.makeText(this, R.string.mcp_copied, Toast.LENGTH_SHORT).show();
        });
        sheet.row(getString(R.string.mcp_regenerate), getString(R.string.mcp_regenerate_desc), false,
                v -> confirmMcpRegenerate(srv, password, token, revealed, tokenView, masked));

        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            reopenMcp(srv, password);
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void showMcpPermissionsSheet(final ServerInstance srv, final org.json.JSONObject state,
                                         final String password) {
        if (isFinishing() || isDestroyed()) return;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.mcp_permissions), srv.getSubdomain());

        final com.google.android.material.switchmaterial.SwitchMaterial readOnly = sheet.toggle(
                getString(R.string.mcp_readonly), state.optBoolean("readOnly", false));
        final com.google.android.material.switchmaterial.SwitchMaterial capConsole = sheet.toggle(
                getString(R.string.mcp_cap_console), state.optBoolean("allowConsole", true));
        final com.google.android.material.switchmaterial.SwitchMaterial capFiles = sheet.toggle(
                getString(R.string.mcp_cap_files), state.optBoolean("allowFileWrite", true));
        final com.google.android.material.switchmaterial.SwitchMaterial capSettings = sheet.toggle(
                getString(R.string.mcp_cap_settings), state.optBoolean("allowSettings", true));
        final com.google.android.material.switchmaterial.SwitchMaterial capPlugins = sheet.toggle(
                getString(R.string.mcp_cap_plugins), state.optBoolean("allowPlugins", true));
        final com.google.android.material.switchmaterial.SwitchMaterial capModrinth = sheet.toggle(
                getString(R.string.mcp_cap_modrinth), state.optBoolean("allowModrinth", true));
        setMcpCapsEnabled(!readOnly.isChecked(), capConsole, capFiles, capSettings, capPlugins, capModrinth);

        readOnly.setOnCheckedChangeListener((button, checked) -> {
            setMcpCapsEnabled(!checked, capConsole, capFiles, capSettings, capPlugins, capModrinth);
            postMcp(srv, mcpBoolPatch("readOnly", checked), password,
                    updated -> Toast.makeText(this, R.string.mcp_saved, Toast.LENGTH_SHORT).show(),
                    this::toastMcpError);
        });
        bindMcpCap(srv, capConsole, "allowConsole", password);
        bindMcpCap(srv, capFiles, "allowFileWrite", password);
        bindMcpCap(srv, capSettings, "allowSettings", password);
        bindMcpCap(srv, capPlugins, "allowPlugins", password);
        bindMcpCap(srv, capModrinth, "allowModrinth", password);

        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            reopenMcp(srv, password);
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void bindMcpCap(final ServerInstance srv, final com.google.android.material.switchmaterial.SwitchMaterial toggle,
                            final String key, final String password) {
        toggle.setOnCheckedChangeListener((button, checked) -> postMcp(srv,
                mcpBoolPatch(key, checked), password,
                updated -> Toast.makeText(this, R.string.mcp_saved, Toast.LENGTH_SHORT).show(),
                this::toastMcpError));
    }

    private void setMcpCapsEnabled(boolean enabled, com.google.android.material.switchmaterial.SwitchMaterial... caps) {
        for (com.google.android.material.switchmaterial.SwitchMaterial cap : caps) {
            if (cap == null) continue;
            cap.setEnabled(enabled);
            cap.setAlpha(enabled ? 1f : 0.4f);
        }
    }

    private void toastMcpError(String message) {
        Toast.makeText(this, message == null || message.isEmpty()
                ? getString(R.string.mcp_load_failed) : message, Toast.LENGTH_SHORT).show();
    }

    private org.json.JSONObject mcpBoolPatch(String key, boolean value) {
        org.json.JSONObject patch = new org.json.JSONObject();
        try {
            patch.put(key, value);
        } catch (Exception ignored) { }
        return patch;
    }

    private void postMcp(final ServerInstance srv, final org.json.JSONObject patch,
                         final String password,
                         final java.util.function.Consumer<org.json.JSONObject> onOk,
                         final java.util.function.Consumer<String> onError) {
        final String dashToken = readKodadashToken();
        new Thread(() -> {
            try {
                okhttp3.RequestBody body = okhttp3.RequestBody.create(
                        patch.toString(), okhttp3.MediaType.parse("application/json"));
                okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                        .url(MCP_LOCAL_URL)
                        .post(body)
                        .addHeader("Authorization", "Bearer " + dashToken)
                        .addHeader("Content-Type", "application/json");
                if (password != null && !password.isEmpty()) {
                    builder.addHeader("X-Dashboard-Password", password);
                }
                try (okhttp3.Response response = mcpClient().newCall(builder.build()).execute()) {
                    String text = response.body() != null ? response.body().string() : "";
                    if (!response.isSuccessful()) {
                        final String message = response.code() == 401
                                ? getString(R.string.mcp_password_wrong)
                                : getString(R.string.mcp_load_failed);
                        runOnUiThread(() -> onError.accept(message));
                        return;
                    }
                    final org.json.JSONObject updated = new org.json.JSONObject(text);
                    runOnUiThread(() -> onOk.accept(updated));
                }
            } catch (Exception e) {
                runOnUiThread(() -> onError.accept(getString(R.string.mcp_load_failed)));
            }
        }).start();
    }

    private void confirmMcpRegenerate(final ServerInstance srv, final String password,
                                      final String[] token, final boolean[] revealed,
                                      final android.widget.TextView tokenView, final String masked) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.mcp_regenerate)
                .setMessage(R.string.mcp_regenerate_confirm)
                .setPositiveButton(R.string.mcp_regen, (dialog, which) -> postMcp(srv,
                        mcpBoolPatch("regenerate", true), password,
                        updated -> {
                            token[0] = updated.optString("token", "");
                            revealed[0] = false;
                            tokenView.setText(token[0].isEmpty()
                                    ? getString(R.string.mcp_token_empty) : masked);
                            Toast.makeText(this, R.string.mcp_saved, Toast.LENGTH_SHORT).show();
                        },
                        this::toastMcpError))
                .setNegativeButton(R.string.praetor_action_cancel, null)
                .show();
    }

    private void showMcpHelpSheet(String title, String text, final Runnable onClose) {
        if (isFinishing() || isDestroyed()) return;
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, title);
        android.widget.TextView body = sheet.text(
                text == null || text.trim().isEmpty() ? "\u2014" : text, 0xFFBCBCC6);
        body.setTextSize(12);
        body.setTextIsSelectable(false);
        body.setFocusable(false);
        body.setClickable(false);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                this, R.font.font_koda);
        if (koda != null) body.setTypeface(koda);
        sheet.tall();
        sheet.lockSheet();
        sheet.secondary(getString(R.string.praetor_action_cancel), v -> {
            sheet.sheet.dismiss();
            if (onClose != null) onClose.run();
        });
        OnlineFeatures.dismissOffline(sheet.sheet);
        sheet.show();
    }

    private void showMcpInstructions(String text, final Runnable onClose) {
        if (isFinishing() || isDestroyed()) return;
        final eu.kodanetwork.mchost.util.KodaSheet preview = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.mcp_instructions_title));
        android.widget.TextView body = preview.text(
                text == null || text.trim().isEmpty() ? "\u2014" : text, 0xFFBCBCC6);
        body.setTextSize(11);
        // a selectable TextView swallows the drag gesture and the sheet stops scrolling
        body.setTextIsSelectable(false);
        body.setFocusable(false);
        body.setClickable(false);
        body.setLongClickable(false);
        body.setMovementMethod(null);
        android.graphics.Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                this, R.font.font_koda);
        if (koda != null) body.setTypeface(koda);
        preview.tall();
        preview.lockSheet();
        preview.secondary(getString(R.string.praetor_action_cancel), v -> {
            preview.sheet.dismiss();
            if (onClose != null) onClose.run();
        });
        preview.show();
    }

    private String mcpEndpoint(ServerInstance srv) {
        String host = srv.getJoinAddress();
        if (requireHttpsDashboard()) {
            return "https://" + host + "/mcp";
        }
        return "http://" + host + ":" + srv.getKodadashPort() + "/mcp";
    }

    /**
     * the ready-to-paste mcpServers object for ZCode, Cursor, Claude Code and
     * the other clients. ZCode also accepts the bare {"name": {...}} form, but
     * every client in the docs understands the wrapper.
     */
    private String mcpJson(String endpoint, String token) {
        try {
            org.json.JSONObject headers = new org.json.JSONObject();
            headers.put("Authorization", "Bearer " + token);
            org.json.JSONObject server = new org.json.JSONObject();
            server.put("type", "http");
            server.put("url", endpoint);
            server.put("headers", headers);
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("mcpServers", new org.json.JSONObject().put("KodaHosting", server));
            return root.toString(2);
        } catch (Exception e) {
            return "";
        }
    }

    private void updateJoinAddressDisplay() {
        updateKodadashLink();
        if (tvJoinAddr == null || server == null) return;
        String customDomain = server.getCustomDomain();
        String defaultDomain = OnlineFeatures.address(this, server);
        if (!OnlineFeatures.available(this)) customDomain = null;

        if (customDomain != null && !customDomain.trim().isEmpty() && !customDomain.contains("koda.network")) {
            String html = "<b>" + customDomain + "</b><br><small><font color='#AAAAAA'>" + defaultDomain + "</font></small>";
            tvJoinAddr.setText(android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY));
            tvJoinAddr.setOnClickListener(v -> copyToClipboard("Join Address", server.getCustomDomain()));
        } else {
            String displayDomain = (customDomain != null && !customDomain.trim().isEmpty()) ? customDomain : defaultDomain;
            tvJoinAddr.setText(displayDomain);
            tvJoinAddr.setOnClickListener(v -> copyToClipboard("Join Address", displayDomain));
        }
    }

    private boolean domainSwitchOffered = false;

    /**
     * when the server's own domain is switched off, offer a temporary move to the
     * other domain. the service moves it back automatically once the domain returns
     * (see checkRemoteCommands), so this is only the first half of the round trip.
     */
    private void maybeOfferDomainSwitch() {
        if (domainSwitchOffered || !OnlineFeatures.available(this)) return;
        final String ownDomain = server.getBaseDomain();
        if (ownDomain == null || ownDomain.isEmpty()) return;
        if (server.domainSwitchedFrom != null) return; // already on a temporary domain
        domainSwitchOffered = true;
        new Thread(() -> {
            String mode = eu.kodanetwork.mchost.util.DomainStates.modeOf(this, ownDomain);
            if (!eu.kodanetwork.mchost.util.DomainStates.isOff(mode)) return;
            final String fallback = eu.kodanetwork.mchost.util.DomainStates.fallbackDomain(this, ownDomain);
            if (fallback == null) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.domain_off_title)
                        .setMessage(getString(R.string.domain_off_body, ownDomain, fallback))
                        .setPositiveButton(R.string.domain_off_move, (d, w) -> switchDomainNow(fallback, ownDomain))
                        .setNegativeButton(R.string.domain_off_later, null)
                        .show();
            });
        }, "KodaDomainOffer").start();
    }

    private void switchDomainNow(final String toDomain, final String fromDomain) {
        if (!OnlineFeatures.available(this)) return;
        android.widget.Toast.makeText(this, getString(R.string.domain_switch_running, toDomain),
                android.widget.Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this)
                        .switchDomain(server.getSubdomain(), toDomain,
                                eu.kodanetwork.mchost.security.PraetorSecurity.getBoreHost(),
                                server.getPort(), server.getVoicechatPort());
                server.setBaseDomain(toDomain);
                server.domainSwitchedFrom = fromDomain;
                ServerRepo.get(this).update(server);
                runOnUiThread(() -> {
                    android.widget.Toast.makeText(this,
                            getString(R.string.domain_switch_done, server.getSubdomain() + "." + toDomain),
                            android.widget.Toast.LENGTH_LONG).show();
                    updateJoinAddressDisplay();
                    updateDash();
                });
            } catch (final Exception e) {
                runOnUiThread(() -> android.widget.Toast.makeText(this,
                        getString(R.string.domain_switch_failed, String.valueOf(e.getMessage())),
                        android.widget.Toast.LENGTH_LONG).show());
            }
        }, "KodaDomainSwitch").start();
    }

    /** true while the ban overlay owns this screen. */
    private boolean bannedOverlayShown = false;

    /** banned state for the UI: live model first, offline cache as fallback. */
    private boolean isServerBannedCached() {
        if (server == null) return false;
        if (server.banned) return true;
        return eu.kodanetwork.mchost.App.getPrefs(this)
                .getBoolean("banned_server_" + server.getId(), false);
    }

    private String banReasonForUi() {
        if (server != null && server.banReason != null && !server.banReason.trim().isEmpty()) {
            return server.banReason;
        }
        String cached = server == null ? null : eu.kodanetwork.mchost.App.getPrefs(this)
                .getString("banned_reason_" + server.getId(), null);
        if (cached != null && !cached.trim().isEmpty()) return cached;
        return getString(R.string.server_banned_generic);
    }

    private void checkServerBanStatus() {
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        String sessionToken = prefs.getString("koda_session_token", null);
        String cacheKey = "banned_server_" + server.getId();
        String reasonKey = "banned_reason_" + server.getId();
        
        // offline cache first, so a banned server shows up without internet
        if (prefs.getBoolean(cacheKey, false)) {
            showBannedOverlay(prefs.getString(reasonKey, "Unknown"));
        }
        
        if (!OnlineFeatures.available(this)) return;
        // then the real answer from Supabase
        new Thread(() -> {
            try {
                String responseStr = eu.kodanetwork.mchost.network.supabase.SupportApi.makeSupabaseRequest(
                        "rest/v1/v_servers_public?select=is_banned,ban_reason&host=eq." + server.getSubdomain(), "GET", null, sessionToken);
                org.json.JSONArray arr = new org.json.JSONArray(responseStr);
                if (arr.length() > 0) {
                    org.json.JSONObject obj = arr.getJSONObject(0);
                    boolean isBanned = obj.optBoolean("is_banned", false);
                    String banReason = obj.optString("ban_reason", "Verstoß gegen die Nutzungsbedingungen");
                    
                    if (isBanned) {
                        prefs.edit().putBoolean(cacheKey, true).putString(reasonKey, banReason).apply();
                        runOnUiThread(() -> showBannedOverlay(banReason));
                    } else {
                        prefs.edit().remove(cacheKey).remove(reasonKey).apply();
                        runOnUiThread(this::hideBannedOverlay);
                    }
                }
            } catch (Exception ignored) {}
        }).start();
    }
    
    private void showBannedOverlay(String reason) {
        View layoutBanned = findViewById(R.id.layout_server_banned);
        TextView tvBannedReason = findViewById(R.id.tv_banned_reason);
        if (layoutBanned != null && tvBannedReason != null) {
            bannedOverlayShown = true;
            tvBannedReason.setText(reason);
            layoutBanned.setVisibility(View.VISIBLE);
            
            // hide everything except the top bar
            View tabs = findViewById(R.id.tabs);
            if (tabs != null) tabs.setVisibility(View.GONE);
            View panelDash = findViewById(R.id.panel_dash);
            if (panelDash != null) panelDash.setVisibility(View.GONE);
            View panelConsole = findViewById(R.id.panel_console);
            if (panelConsole != null) panelConsole.setVisibility(View.GONE);
            View panelFiles = findViewById(R.id.panel_files);
            if (panelFiles != null) panelFiles.setVisibility(View.GONE);
            View panelPlugins = findViewById(R.id.panel_plugins);
            if (panelPlugins != null) panelPlugins.setVisibility(View.GONE);
            View panelSettings = findViewById(R.id.panel_settings);
            if (panelSettings != null) panelSettings.setVisibility(View.GONE);
            View restartHeader = findViewById(R.id.layout_header_restart);
            if (restartHeader != null) restartHeader.setVisibility(View.GONE);

            // no way back into the controls from here
            View cardControls = findViewById(R.id.card_controls);
            if (cardControls != null) cardControls.setVisibility(View.GONE);
            View btnWakeUpDash = findViewById(R.id.btn_wake_up_dash);
            if (btnWakeUpDash != null) btnWakeUpDash.setVisibility(View.GONE);
            View btnChangeDns = findViewById(R.id.btn_change_dns_hibernated);
            if (btnChangeDns != null) btnChangeDns.setVisibility(View.GONE);

            // the name is a label on this screen, not a door to the rename dialog
            TextView tvTitle = findViewById(R.id.tv_title);
            if (tvTitle != null) {
                tvTitle.setOnClickListener(null);
                tvTitle.setClickable(false);
                tvTitle.setFocusable(false);
                tvTitle.setBackground(null);
            }

            // the header status reads BANNED in red, same as the list card
            if (tvBadge != null) {
                tvBadge.setText(getString(R.string.status_banned));
                tvBadge.setTextColor(0xFFFF3333);
            }
            if (dot != null) dot.setBackgroundResource(R.drawable.dot_err);
        }
    }

    /** the ban is gone: give the normal screen its controls back. */
    private void hideBannedOverlay() {
        bannedOverlayShown = false;
        View layoutBanned = findViewById(R.id.layout_server_banned);
        if (layoutBanned == null || layoutBanned.getVisibility() != View.VISIBLE) return;
        layoutBanned.setVisibility(View.GONE);

        TextView tvTitle = findViewById(R.id.tv_title);
        if (tvTitle != null) {
            tvTitle.setClickable(true);
            tvTitle.setFocusable(true);
            android.util.TypedValue outValue = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
            tvTitle.setBackgroundResource(outValue.resourceId);
            tvTitle.setOnClickListener(v -> showNameEditDialog());
        }
        View cardControls = findViewById(R.id.card_controls);
        if (cardControls != null) cardControls.setVisibility(View.VISIBLE);
        View btnChangeName = findViewById(R.id.btn_change_name);
        if (btnChangeName != null) btnChangeName.setOnClickListener(v -> showNameEditDialog());
        // bring the panel of the active tab back
        if (tabs != null && tabs.getSelectedTabPosition() >= 0) showTab(tabs.getSelectedTabPosition());
        else showTab(0);
    }
    
    private void exportZip() {
        if (server != null) {
            new Thread(() -> {
                try {
                    // straight into the Downloads folder, no share dialog, no picker
                    File downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_DOWNLOADS);
                    if (!downloadsDir.exists()) downloadsDir.mkdirs();

                    String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                            .format(new java.util.Date());
                    File zipFile = new File(downloadsDir, server.getName() + "_" + stamp + ".zip");

                    runOnUiThread(() -> android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_zipping), android.widget.Toast.LENGTH_SHORT).show());

                    // flat archive: contents right in the ZIP root, no wrapper folder
                    eu.kodanetwork.mchost.utils.ZipUtils.zipFolderFlat(server.getServerDir(), zipFile.getAbsolutePath());

                    runOnUiThread(() -> {
                        android.widget.Toast.makeText(ServerDetailActivity.this,
                                getString(R.string.export_saved_to, zipFile.getName()),
                                android.widget.Toast.LENGTH_LONG).show();
                    });
                } catch (Exception e) {
                    e.printStackTrace();
                    runOnUiThread(() -> android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_export_failed) + e.getMessage(), android.widget.Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }

    /**
     * device transfer for THIS server: the whole folder (world, plugins, configs)
     * moves to another phone wirelessly. running servers get stopped first, the
     * sender activity waits for the stop to settle before it zips.
     */
    private void startDeviceTransfer() {
        if (!OnlineFeatures.available(this)) return;
        if (server == null) return;
        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(ServerDetailActivity.this)) return;

        boolean busy = server.isRunning() || server.state == ServerInstance.State.STOPPING
                || server.state == ServerInstance.State.RESTARTING;
        if (busy) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.transfer_stop_title))
                    .setMessage(getString(R.string.transfer_stop_text, server.getName()))
                    .setPositiveButton(getString(R.string.transfer_stop_yes), (d, w) -> {
                        sendAction(eu.kodanetwork.mchost.service.KodaServerService.ACTION_STOP);
                        Toast.makeText(this, getString(R.string.transfer_stop_toast), Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        android.content.Intent intent = new android.content.Intent(this,
                eu.kodanetwork.mchost.transfer.TransferSenderActivity.class);
        intent.putStringArrayListExtra(eu.kodanetwork.mchost.transfer.TransferSenderActivity.EXTRA_SERVER_IDS,
                new java.util.ArrayList<>(java.util.Collections.singletonList(server.getId())));
        startActivity(intent);
    }

    private void startTicker() {
        ticker = new Runnable() {
            @Override public void run() {
                if (tvUptime != null) tvUptime.setText(server.getFormattedUptime());
                // second safety net, a late callback must not bring the chrome back
                if (consoleFullscreen) hideConsoleChrome(false);
                // the service clears a stale "switched" mark while we sit here
                // (domain bookkeeping sync) - offer the move once it is gone,
                // otherwise that offer only came with the next state change
                maybeOfferDomainSwitch();
                h.postDelayed(this, 1000);
            }
        };
        h.post(ticker);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILES_RECOVERY_ZIP) {
            handleFilesRecoveryZip(resultCode, data);
            return;
        }
        if (requestCode == 5005 && resultCode == RESULT_OK) {
            if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(ServerDetailActivity.this)) return;
            android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
            dialog.setContentView(R.layout.dialog_hibernating);
            dialog.setCancelable(false);
            
            android.view.View topBar = findViewById(R.id.app_top_bar);
            if (topBar != null) topBar.setVisibility(android.view.View.INVISIBLE);
            
            dialog.show();

            new Thread(() -> {
                try {
                    eu.kodanetwork.mchost.utils.HibernationManager.hibernateServer(this, server, repo);
                    runOnUiThread(() -> {
                        try { dialog.dismiss(); } catch (Exception ignored) {}
                        if (topBar != null) topBar.setVisibility(android.view.View.VISIBLE);
                        updateDash();
                        android.widget.Toast.makeText(this, getString(R.string.status_hibernated), android.widget.Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    runOnUiThread(() -> {
                        try { dialog.dismiss(); } catch (Exception ignored) {}
                        if (topBar != null) topBar.setVisibility(android.view.View.VISIBLE);
                        android.widget.Toast.makeText(this, getString(R.string.sd_toast_error_prefix) + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                    });
                }
            }).start();
        }
        if (requestCode == 9001 && resultCode == RESULT_OK) {
            refreshFiles();
        } else if (requestCode == REQ_IMPORT_FILE && resultCode == RESULT_OK && data != null) {
            java.util.List<android.net.Uri> uris = new java.util.ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (!uris.isEmpty()) {
                importFilesToCurrentDir(uris);
            }
        } else if (requestCode == REQ_IMPORT_FOLDER && resultCode == RESULT_OK && data != null) {
            android.net.Uri treeUri = data.getData();
            if (treeUri != null && currentDir != null) {
                importFolderToCurrentDir(treeUri);
            }
        } else if (requestCode == REQ_EXPORT_FILE && resultCode == RESULT_OK && data != null) {
            android.net.Uri uri = data.getData();
            if (uri != null && pendingExportFile != null && pendingExportFile.exists()) {
                File src = pendingExportFile;
                pendingExportFile = null;
                new Thread(() -> {
                    boolean ok = false;
                    try (java.io.InputStream in = new java.io.FileInputStream(src);
                         java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                        ok = true;
                    } catch (Exception ignored) {}
                    final boolean okF = ok;
                    runOnUiThread(() -> Toast.makeText(this,
                            okF ? getString(R.string.sd_files_exported, src.getName()) : getString(R.string.sd_files_export_failed),
                            Toast.LENGTH_SHORT).show());
                }).start();
            }
        }
    }

    private String getFileNameFromUri(android.net.Uri uri) {
        String name = "imported_file";
        android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null);
        if (cursor != null && cursor.moveToFirst()) {
            int idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
            if (idx != -1) name = cursor.getString(idx);
            cursor.close();
        }
        return name;
    }

    private void importFilesToCurrentDir(java.util.List<android.net.Uri> uris) {
        if (currentDir == null) return;
        // check for duplicates first
        java.util.List<String> duplicates = new java.util.ArrayList<>();
        java.util.Map<android.net.Uri, String> uriNames = new java.util.LinkedHashMap<>();
        for (android.net.Uri uri : uris) {
            String name = getFileNameFromUri(uri);
            uriNames.put(uri, name);
            if (new File(currentDir, name).exists()) {
                duplicates.add(name);
            }
        }
        if (!duplicates.isEmpty()) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.sd_dialog_files_exist))
                .setMessage("The following files already exist:\n\n• " + String.join("\n• ", duplicates) + getString(R.string.sd_dialog_files_exist_msg_2))
                .setPositiveButton("Overwrite", (d, w) -> doImport(uriNames))
                .setNegativeButton("Cancel", null)
                .show();
        } else {
            doImport(uriNames);
        }
    }

    private void doImport(java.util.Map<android.net.Uri, String> uriNames) {
        new Thread(() -> {
            int success = 0;
            int failed = 0;
            for (java.util.Map.Entry<android.net.Uri, String> entry : uriNames.entrySet()) {
                try {
                    File dest = new File(currentDir, entry.getValue());
                    java.io.InputStream in = getContentResolver().openInputStream(entry.getKey());
                    java.io.OutputStream out = new java.io.FileOutputStream(dest);
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                    in.close();
                    out.close();
                    success++;
                } catch (Exception e) {
                    failed++;
                }
            }
            final int s = success, f = failed;
            runOnUiThread(() -> {
                String msg = "Imported " + s + " file" + (s != 1 ? "s" : "");
                if (f > 0) msg += " (" + f + " failed)";
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                refreshFiles();
            });
        }).start();
    }

    private void importFolderToCurrentDir(android.net.Uri treeUri) {
        androidx.documentfile.provider.DocumentFile rootDoc = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, treeUri);
        if (rootDoc == null || !rootDoc.isDirectory()) return;

        File destDir = new File(currentDir, rootDoc.getName() != null ? rootDoc.getName() : "ImportedFolder");
        if (!destDir.exists()) destDir.mkdirs();

        Toast.makeText(this, getString(R.string.sd_toast_importing_folder), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int[] counts = new int[]{0, 0};
            copyDocumentFileRecursive(rootDoc, destDir, counts);
            runOnUiThread(() -> {
                String msg = "Imported " + counts[0] + " file(s) into " + destDir.getName();
                if (counts[1] > 0) msg += " (" + counts[1] + " failed)";
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                refreshFiles();
            });
        }).start();
    }

    private void copyDocumentFileRecursive(androidx.documentfile.provider.DocumentFile doc, File destDir, int[] counts) {
        if (!destDir.exists()) destDir.mkdirs();
        for (androidx.documentfile.provider.DocumentFile file : doc.listFiles()) {
            if (file.isDirectory()) {
                File subDir = new File(destDir, file.getName());
                copyDocumentFileRecursive(file, subDir, counts);
            } else {
                try {
                    File dest = new File(destDir, file.getName());
                    java.io.InputStream in = getContentResolver().openInputStream(file.getUri());
                    java.io.OutputStream out = new java.io.FileOutputStream(dest);
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                    in.close();
                    out.close();
                    counts[0]++;
                } catch (Exception e) {
                    counts[1]++;
                }
            }
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (consoleCompleter != null) consoleCompleter.cancel();
        if (consoleCompletionPopup != null) consoleCompletionPopup.dismiss();
        h.removeCallbacks(ticker);
        h.removeCallbacks(autoCloseRunnable);
        io.shutdownNow();
        for (eu.kodanetwork.mchost.extension.ExtensionWebHost extensionHost : extensionTabHosts) {
            try { extensionHost.destroy(); } catch (Throwable ignored) {}
        }
        extensionTabHosts.clear();
        if (bound) {
            if (svc != null) {
                if (stateCb != null) svc.removeStateCb(stateCb);
                if (logCb != null) svc.removeLogCb(logCb);
            }
            unbindService(conn);
            bound = false;
        }
    }

    private void showNameEditDialog() {
        if (isServerBannedCached()) return; // banned servers have a frozen name
        final com.google.android.material.bottomsheet.BottomSheetDialog dialog =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(dialog.getWindow());
        dialog.setContentView(R.layout.sheet_praetor_input);
        final float nameDensity = getResources().getDisplayMetrics().density;
        android.view.View inputRoot = dialog.findViewById(R.id.sheet_input_root);
        if (inputRoot != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(inputRoot, (sheetView, insets) -> {
                int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
                sheetView.setPadding(sheetView.getPaddingLeft(), sheetView.getPaddingTop(),
                        sheetView.getPaddingRight(), (int) (24 * nameDensity) + bottom);
                return insets;
            });
        }

        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A.E.T.</font><font color=\"#FFFFFF\">O.R.</font>";
        ((android.widget.TextView) dialog.findViewById(R.id.tv_dialog_title)).setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));
        
        android.widget.EditText input = dialog.findViewById(R.id.et_dialog_input);
        input.setText(server.getName());
        input.setHint(R.string.praetor_hint_change_name);
        
        dialog.findViewById(R.id.btn_dialog_cancel).setOnClickListener(view -> dialog.dismiss());
        dialog.findViewById(R.id.btn_dialog_confirm).setOnClickListener(view -> {
            String newName = input.getText().toString().trim();
            if (!newName.isEmpty()) {
                // the rename itself is harmless; the support screen just opens after it so the
                // person still gets the help (once per activity instance, in memory only)
                if (!crisisShown && eu.kodanetwork.mchost.util.CrisisTextDetector.matches(newName)) {
                    crisisShown = true;
                    startActivity(new android.content.Intent(this,
                            eu.kodanetwork.mchost.ui.CrisisSupportActivity.class));
                }
                final String previousName = server.getName();
                server.setName(newName);
                repo.update(server);
                TextView tvTitle = findViewById(R.id.tv_title);
                if (tvTitle != null) tvTitle.setText(newName);
                android.widget.Toast.makeText(this, getString(R.string.praetor_change_name_success), android.widget.Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                // the rename is reversible, so offer the way back instead of a dead end
                eu.kodanetwork.mchost.util.KodaUndo.show(findViewById(android.R.id.content),
                        getString(R.string.undo_rename, newName),
                        () -> {
                            server.setName(previousName);
                            repo.update(server);
                            TextView tv = findViewById(R.id.tv_title);
                            if (tv != null) tv.setText(previousName);
                            updateDash();
                        });
            } else {
                android.widget.Toast.makeText(this, getString(R.string.praetor_change_name_error), android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                dialog.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(dialog.findViewById(R.id.sheet_input_root));
    }

    private void copyToClipboard(String label, String text) {
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        android.content.ClipData clip = android.content.ClipData.newPlainText(label, text);
        clipboard.setPrimaryClip(clip);
        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
        android.widget.Toast.makeText(this, label + getString(R.string.sd_toast_copied_suffix), android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * takes one of the old dialog layouts, pulls its card out of the dim wrapper and
     * shows it as a real Koda bottom sheet. the old view ids stay valid.
     */
    private com.google.android.material.bottomsheet.BottomSheetDialog inflateSheet(int layoutRes, boolean extractFirstChild) {
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.KodaBottomSheetDialog);
        setupWindowDecor(sheet.getWindow());

        android.view.View content = getLayoutInflater().inflate(layoutRes, null);
        android.view.View card = content;
        if (extractFirstChild && content instanceof android.view.ViewGroup
                && ((android.view.ViewGroup) content).getChildCount() > 0) {
            card = ((android.view.ViewGroup) content).getChildAt(0);
            ((android.view.ViewGroup) content).removeView(card);
        }
        card.setBackgroundColor(android.graphics.Color.TRANSPARENT);

        final float density = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout wrapper = new android.widget.LinearLayout(this);
        wrapper.setOrientation(android.widget.LinearLayout.VERTICAL);
        wrapper.setBackgroundResource(R.drawable.bg_koda_sheet);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(wrapper, (v, insets) -> {
            int bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
            return insets;
        });

        android.view.View handle = new android.view.View(this);
        android.graphics.drawable.GradientDrawable handleBg = new android.graphics.drawable.GradientDrawable();
        handleBg.setColor(0xFF3A3A44);
        handleBg.setCornerRadius(2 * density);
        handle.setBackground(handleBg);
        android.widget.LinearLayout.LayoutParams handleLp = new android.widget.LinearLayout.LayoutParams(
                (int) (32 * density), (int) (4 * density));
        handleLp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        handleLp.topMargin = (int) (12 * density);
        handleLp.bottomMargin = (int) (8 * density);
        wrapper.addView(handle, handleLp);
        wrapper.addView(card, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        sheet.setContentView(wrapper);
        sheet.setCancelable(true);
        final android.view.View sheetCard = card;
        sheet.setOnShowListener(d -> eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(sheetCard));
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        return sheet;
    }

    private void setupWindowDecor(android.view.Window w) {
        if (w == null) return;
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
            w.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false);
            
            boolean isLight = eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(this);
            int flags = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (isLight) {
                flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            w.getDecorView().setSystemUiVisibility(flags);
            
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
            }
        }
    }


    // ── sleek server detail: tab wiring + press animations ──
    private void setupSleekDetail() {
        if (!eu.kodanetwork.mchost.util.SleekThemeHelper.isSleekEnabled(this)) return;

        // the tab views and their panels
        TextView[] tabs = {
            findViewById(R.id.tab_dash), findViewById(R.id.tab_console),
            findViewById(R.id.tab_files), findViewById(R.id.tab_mods), findViewById(R.id.tab_settings)};
        View[] panels = {
            findViewById(R.id.panel_dashboard), findViewById(R.id.panel_console),
            findViewById(R.id.panel_files), findViewById(R.id.panel_mods), findViewById(R.id.panel_settings)};

        java.util.function.BiConsumer<Integer, Runnable>[] switchTab = new java.util.function.BiConsumer[1];
        switchTab[0] = (idx, after) -> {
            for (int i = 0; i < tabs.length; i++) {
                if (tabs[i] == null || panels[i] == null) continue;
                boolean active = i == idx;
                panels[i].setVisibility(active ? View.VISIBLE : View.GONE);
                tabs[i].setTextColor(active ? 0xFFFFFFFF : 0xFF9C968F);
                if (active) tabs[i].setBackgroundResource(R.drawable.sleek_pill_accent); else tabs[i].setBackground(null);
                if (active) tabs[i].setPadding((int)(20 * getResources().getDisplayMetrics().density), 0, (int)(20 * getResources().getDisplayMetrics().density), 0);
            }
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
            if (after != null) after.run();
        };

        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            if (tabs[i] != null) {
                eu.kodanetwork.mchost.util.SleekTouch.apply(tabs[i], () -> switchTab[0].accept(idx, null), 40);
            }
        }

        // deep link from the sleek files nav: open straight on the files tab (index 2)
        String openTab = getIntent() != null ? getIntent().getStringExtra("OPEN_TAB") : null;
        if ("files".equals(openTab)) {
            switchTab[0].accept(2, null);
        } else if ("console".equals(openTab)) {
            switchTab[0].accept(1, null);
        }

        // back button
        View back = findViewById(R.id.btn_back);
        if (back != null) {
            back.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                finish();
            });
        }

        // fill the header with the server data
        TextView tvName = findViewById(R.id.tv_server_name);
        if (tvName != null && server != null) tvName.setText(server.getName());

        // power FAB: start/stop toggle (mirrors the legacy btnStart logic incl. EULA check)
        View fabPower = findViewById(R.id.fab_power);
        if (fabPower != null) {
            eu.kodanetwork.mchost.util.SleekTouch.apply(fabPower, () -> {
                if (server.isRunning()) {
                    sendAction(KodaServerService.ACTION_STOP);
                    return;
                }
                java.io.File serverDir = new java.io.File(server.getServerDir());
                if (!serverDir.exists()) serverDir.mkdirs();
                if (!server.isDatabase()) {
                    if (server.getType() == eu.kodanetwork.mchost.model.ServerInstance.Type.PUMPKIN) {
                        // native Rust binary, no jar to check
                        checkEulaAndStart();
                        return;
                    }
                    java.io.File[] jars = serverDir.listFiles((d, name) -> name.endsWith(".jar"));
                    if (jars == null || jars.length == 0) {
                        Toast.makeText(this, "Bitte zuerst die Server .jar herunterladen (Settings-Tab)", Toast.LENGTH_LONG).show();
                        switchTab[0].accept(4, null);
                        return;
                    }
                    checkEulaAndStart();
                } else {
                    checkQueueAndStart();
                }
            }, 60);
        }

        // restart (dashboard) + delete
        if (btnRestart != null) {
            eu.kodanetwork.mchost.util.SleekTouch.apply(btnRestart,
                    () -> sendAction(KodaServerService.ACTION_RESTART), 50);
        }
        View btnDelete = findViewById(R.id.btn_delete);
        if (btnDelete != null) {
            eu.kodanetwork.mchost.util.SleekTouch.apply(btnDelete, () -> {
                android.content.Intent i = new android.content.Intent(ServerDetailActivity.this, DeleteServerActivity.class);
                i.putExtra("SERVER_ID", server.getId());
                startActivity(i);
            }, 50);
        }

        // console: replay the log the service already captured (tvLog/etCmd aliased in bindViews)
        if (bound && svc != null && tvLog != null) {
            for (String l : svc.getLog(server.getId())) appendLog(l);
        }

        // copy address
        View btnCopy = findViewById(R.id.btn_copy_address);
        if (btnCopy != null) {
            btnCopy.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 40);
                TextView tvAddr = findViewById(R.id.tv_join_address);
                if (tvAddr != null) {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("address", tvAddr.getText().toString()));
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                }
            });
            TextView tvAddr = findViewById(R.id.tv_join_address);
            if (tvAddr != null && server != null) tvAddr.setText(OnlineFeatures.address(this, server));
        }

        updateSleekDash(server != null ? server.state : ServerInstance.State.OFFLINE, null, 0, 0);
    }

    /**
     * sleek-only dashboard refresh: status text + dot, power FAB icon/tint,
     * RAM usage bar and player count. called from updateDash().
     */
    private void updateSleekDash(ServerInstance.State st, String label, int col, int playerCount) {
        TextView tvStatus = findViewById(R.id.tv_status);
        View dotStatus = findViewById(R.id.dot_status);
        if (tvStatus == null && dotStatus == null) return;

        // the ban beats every other state here as well
        if (server != null && isServerBannedCached()) {
            label = getString(R.string.status_banned);
            col = 0xFFFF3333;
        }

        if (label == null) {
            switch (st) {
                case ONLINE:     label = "ONLINE";     col = 0xFF69781D; break;
                case STARTING:   label = "STARTING…";  col = 0xFFFFCC00; break;
                case STOPPING:   label = "STOPPING…";  col = 0xFFFF8800; break;
                case RESTARTING: label = "RESTARTING…";col = 0xFFFF8800; break;
                case CRASHED:    label = "CRASHED";    col = 0xFFE8442E; break;
                case INSTALLING: label = "LOADING…";   col = 0xFF44AAFF; break;
                case SETTING_UP: label = "SETTING UP…";col = 0xFFB388FF; break;
                case HIBERNATED: label = "HIBERNATED"; col = 0xFF44AAFF; break;
                default:         label = "OFFLINE";    col = 0xFF9C968F; break;
            }
        }
        if (tvStatus != null) {
            tvStatus.setText(label);
            tvStatus.setTextColor(col);
        }
        if (dotStatus != null) {
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            gd.setColor(col);
            dotStatus.setBackground(gd);
        }

        // the power FAB reflects the state: play/green when off, pause/red when running
        com.google.android.material.floatingactionbutton.FloatingActionButton fabPower = findViewById(R.id.fab_power);
        if (fabPower != null && server != null) {
            boolean running = server.isRunning() || st == ServerInstance.State.STARTING;
            fabPower.setImageResource(running
                    ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
            fabPower.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    running ? 0xFFE8442E : 0xFF69781D));
        }

        // RAM: live usage against what is allocated
        TextView tvRam = findViewById(R.id.tv_ram_usage);
        android.widget.ProgressBar pbRam = findViewById(R.id.pb_ram);
        if (tvRam != null && server != null) {
            int used = Math.max(0, server.ramUsageMB);
            int max = server.getRamMB();
            tvRam.setText(used + " / " + max + " MB");
            if (pbRam != null && max > 0) {
                pbRam.setMax(max);
                pbRam.setProgress(Math.min(used, max));
            }
        }
    }

    /** bottom sheet: list, edit and delete the network budget rules of this server. */
    /** network rules in the shared sheet chrome: the tile position and one row per rule. */
    private void showNetworkRulesSheet() {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.net_rules_title));

        // where the tile goes: sliding pill (Top | Dashboard), like on the join-address wall
        sheet.label(getString(R.string.net_rules_tile_label));
        int selPos = "dash".equals(eu.kodanetwork.mchost.App.getPrefs(this).getString("net_usage_pos", "top")) ? 1 : 0;
        android.widget.FrameLayout pillPos = makePillSwitch(
                new String[]{getString(R.string.net_rules_tile_top), "Dashboard"}, selPos, sel -> {
                    eu.kodanetwork.mchost.App.getPrefs(this).edit()
                            .putString("net_usage_pos", sel == 1 ? "dash" : "top").apply();
                    relocateNetUsageTile();
                });
        sheet.add(pillPos, 44);

        final Runnable refresh = () -> {
            if (sheet.sheet.isShowing()) sheet.sheet.dismiss();
            showNetworkRulesSheet();
        };

        java.util.List<eu.kodanetwork.mchost.util.NetworkPolicy.Rule> rules =
                eu.kodanetwork.mchost.util.NetworkPolicy.getRules(this, server.getId());
        if (rules.isEmpty()) {
            sheet.text(getString(R.string.net_rules_empty), 0xFF8A8A9A);
        }
        for (int i = 0; i < rules.size(); i++) {
            final eu.kodanetwork.mchost.util.NetworkPolicy.Rule rule = rules.get(i);
            if (i > 0) sheet.divider();
            String title = getString(R.string.net_rules_summary,
                    eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(rule.limitBytes),
                    rule.periodDays, netTypes(rule));
            String desc = netActionLabel(rule.action)
                    + (rule.paused ? " \u00b7 " + getString(R.string.schedule_paused) : "");
            sheet.row(title, desc, false, v -> showRuleActions(rule, refresh));
        }

        sheet.primary(getString(R.string.net_rules_add), v -> {
            sheet.sheet.dismiss();
            editNetworkRule(null, refresh);
        });
        sheet.show();
    }

    /** the connection types a rule applies to, joined for display. */
    private String netTypes(eu.kodanetwork.mchost.util.NetworkPolicy.Rule rule) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (rule.mobile) parts.add(getString(R.string.net_rule_mobile));
        if (rule.wifi) parts.add(getString(R.string.net_rule_wifi));
        return java.util.Arrays.toString(parts.toArray()).replaceAll("[\\[\\]]", "");
    }

    /** readable name of the action a rule runs when the limit is reached. */
    private String netActionLabel(String action) {
        if (eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_STOP.equals(action)) {
            return getString(R.string.net_rule_stop);
        }
        if (eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_BLOCK.equals(action)) {
            return getString(R.string.net_rule_block);
        }
        return getString(R.string.net_rule_warn);
    }

    /** fullscreen slide-up sheet (the Modrinth-search pattern) with the app-warm background. */
    private void styleSheetFullscreen(com.google.android.material.bottomsheet.BottomSheetDialog sheet) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        // the gray line at the bottom is the dialog WINDOW background showing through
        if (sheet.getWindow() != null) {
            sheet.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            sheet.getWindow().setNavigationBarColor(eu.kodanetwork.mchost.util.MonoSkinHelper.sheetNavBarColor(this, 0xFF241C18));
        }
        sheet.getBehavior().setPeekHeight((int)(screenH * 0.9f));
        sheet.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        sheet.getBehavior().setSkipCollapsed(true);
        android.view.View sheetBg = sheet.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheetBg != null) {
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xFF1D1714);
            bg.setCornerRadius(24f * getResources().getDisplayMetrics().density);
            sheetBg.setBackground(bg);
        }
    }

    /** tap on a rule: edit, pause or delete, all as rows in the shared chrome. */
    private void showRuleActions(final eu.kodanetwork.mchost.util.NetworkPolicy.Rule r, final Runnable done) {
        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.net_rules_summary,
                        eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(r.limitBytes),
                        r.periodDays, netTypes(r)));

        sheet.row(getString(R.string.net_rule_edit), null, false, v -> {
            sheet.sheet.dismiss();
            editNetworkRule(r, done);
        });
        sheet.divider();
        sheet.row(r.paused ? getString(R.string.net_rule_resume) : getString(R.string.net_rule_pause),
                null, false, v -> {
                    java.util.List<eu.kodanetwork.mchost.util.NetworkPolicy.Rule> rules =
                            eu.kodanetwork.mchost.util.NetworkPolicy.getRules(this, server.getId());
                    for (eu.kodanetwork.mchost.util.NetworkPolicy.Rule x : rules) {
                        if (x.id.equals(r.id)) x.paused = !x.paused;
                    }
                    eu.kodanetwork.mchost.util.NetworkPolicy.saveRules(this, server.getId(), rules);
                    sheet.sheet.dismiss();
                    done.run();
                });
        sheet.divider();
        sheet.row(getString(R.string.net_rule_delete), null, true, v -> {
            java.util.List<eu.kodanetwork.mchost.util.NetworkPolicy.Rule> rules =
                    eu.kodanetwork.mchost.util.NetworkPolicy.getRules(this, server.getId());
            rules.removeIf(x -> x.id.equals(r.id));
            eu.kodanetwork.mchost.util.NetworkPolicy.saveRules(this, server.getId(), rules);
            sheet.sheet.dismiss();
            done.run();
        });
        sheet.show();
    }

    /** create or edit one rule, in the shared sheet chrome with pills for the values. */
    private void editNetworkRule(final eu.kodanetwork.mchost.util.NetworkPolicy.Rule existing, final Runnable done) {
        final eu.kodanetwork.mchost.util.NetworkPolicy.Rule r = existing != null
                ? existing : new eu.kodanetwork.mchost.util.NetworkPolicy.Rule();
        if (r.id == null) {
            r.id = java.util.UUID.randomUUID().toString();
            r.periodDays = 7;
            r.mobile = true;
            r.wifi = true;
            r.action = eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_WARN;
        }

        final eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(existing == null ? R.string.net_rules_new_title : R.string.net_rules_edit_title));

        final TextView preview = sheet.text(getString(R.string.net_rule_preview,
                eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(r.limitBytes), r.periodDays), 0xFF8A8A9A);

        sheet.label(getString(R.string.net_rule_data_label));
        final long[] limits = {500L * 1048576, 1073741824L, 5L * 1073741824, 20L * 1073741824, -1};
        final String[] limitNames = {"500 MB", "1 GB", "5 GB", "20 GB", getString(R.string.net_rule_custom)};
        final int[] pickedLimit = {1};
        for (int i = 0; i < limits.length - 1; i++) {
            if (limits[i] == r.limitBytes) pickedLimit[0] = i;
        }

        final android.widget.EditText etCustom = sheet.field("",
                getString(R.string.net_rule_limit_gb), false);
        etCustom.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etCustom.setVisibility(android.view.View.GONE);

        android.widget.FrameLayout pillLimit = makePillSwitch(limitNames, pickedLimit[0], sel -> {
            pickedLimit[0] = sel;
            etCustom.setVisibility(sel == limits.length - 1 ? android.view.View.VISIBLE : android.view.View.GONE);
            preview.setText(getString(R.string.net_rule_preview,
                    eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(
                            sel == limits.length - 1 ? r.limitBytes : limits[sel]),
                    r.periodDays));
        });
        sheet.add(pillLimit, 44);
        sheet.add(etCustom, 44);

        final com.google.android.material.switchmaterial.SwitchMaterial swMobile =
                sheet.toggle(getString(R.string.net_rule_mobile), r.mobile);
        final com.google.android.material.switchmaterial.SwitchMaterial swWifi =
                sheet.toggle(getString(R.string.net_rule_wifi), r.wifi);

        sheet.label(getString(R.string.net_rule_period_label));
        final int[] periods = {1, 7, 30, -1};
        final String[] periodNames = {getString(R.string.net_rule_period_day),
                getString(R.string.net_rule_period_week), getString(R.string.net_rule_period_month),
                getString(R.string.net_rule_custom)};
        int pickedPeriod = r.periodDays == 1 ? 0 : (r.periodDays == 30 ? 2 : 1);
        if (pickedPeriod == 1 && r.periodDays != 7) pickedPeriod = 3;
        final int[] selPeriod = {pickedPeriod};
        final android.widget.EditText etDays = sheet.field(
                r.periodDays == 7 || pickedPeriod != 3 ? "" : String.valueOf(r.periodDays),
                getString(R.string.net_rule_days), true);
        etDays.setVisibility(periods[pickedPeriod] == -1 ? android.view.View.VISIBLE : android.view.View.GONE);
        android.widget.FrameLayout pillPeriod = makePillSwitch(periodNames, selPeriod[0], sel -> {
            selPeriod[0] = sel;
            etDays.setVisibility(periods[sel] == -1 ? android.view.View.VISIBLE : android.view.View.GONE);
            preview.setText(getString(R.string.net_rule_preview,
                    eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(
                            pickedLimit[0] == limits.length - 1 ? r.limitBytes : limits[pickedLimit[0]]),
                    periods[sel] == -1 ? r.periodDays : periods[sel]));
        });
        sheet.add(pillPeriod, 44);
        sheet.add(etDays, 44);

        sheet.label(getString(R.string.net_rule_reached_label));
        final String[] actions = {eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_WARN,
                eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_STOP,
                eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_BLOCK};
        final String[] actionNames = {getString(R.string.net_rule_warn),
                getString(R.string.net_rule_stop), getString(R.string.net_rule_block)};
        final String[] actionDesc = {getString(R.string.net_rule_warn_desc),
                getString(R.string.net_rule_stop_desc), getString(R.string.net_rule_block_desc)};
        int actIdx = java.util.Arrays.asList(actions).indexOf(r.action);
        if (actIdx < 0) actIdx = 0;
        final int[] selAct = {actIdx};
        final TextView actDesc = new TextView(this);
        actDesc.setText(actionDesc[actIdx]);
        actDesc.setTextColor(0xFF8A8A9A);
        actDesc.setTextSize(12.5f);
        actDesc.setPadding(0, (int) (8 * getResources().getDisplayMetrics().density), 0, 0);
        android.widget.FrameLayout pillAct = makePillSwitch(actionNames, selAct[0], sel -> {
            selAct[0] = sel;
            actDesc.setText(actionDesc[sel]);
        });
        sheet.add(pillAct, 44);
        sheet.add(actDesc);

        sheet.primary(getString(R.string.net_rule_save), v -> {
            try {
                if (pickedLimit[0] == limits.length - 1) {
                    r.limitBytes = (long) (Float.parseFloat(etCustom.getText().toString()) * 1073741824f);
                } else {
                    r.limitBytes = limits[pickedLimit[0]];
                }
                r.periodDays = periods[selPeriod[0]] == -1
                        ? Math.max(1, Integer.parseInt(etDays.getText().toString().isEmpty()
                        ? "7" : etDays.getText().toString()))
                        : periods[selPeriod[0]];
                r.mobile = swMobile.isChecked();
                r.wifi = swWifi.isChecked();
                r.action = actions[selAct[0]];
                java.util.List<eu.kodanetwork.mchost.util.NetworkPolicy.Rule> rules =
                        eu.kodanetwork.mchost.util.NetworkPolicy.getRules(this, server.getId());
                rules.removeIf(x -> x.id.equals(r.id)); // same rule = replace, never duplicate
                rules.add(r);
                eu.kodanetwork.mchost.util.NetworkPolicy.saveRules(this, server.getId(), rules);
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 50);
                sheet.sheet.dismiss();
                if (done != null) done.run();
            } catch (Exception e) {
                toast(getString(R.string.net_rule_invalid));
            }
        });
        sheet.show();
    }

    /** the segmented sliding-pill switch (like the theme dark/light/auto picker). */
    private android.widget.FrameLayout makePillSwitch(String[] options, int selected, java.util.function.IntConsumer onPick) {
        float d = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        final android.view.View[] pill = new android.view.View[1];
        pill[0] = new android.view.View(this);
        android.graphics.drawable.GradientDrawable pillBg = new android.graphics.drawable.GradientDrawable();
        pillBg.setCornerRadius(getResources().getDimension(R.dimen.koda_control_radius)); pillBg.setColor(0xFFFF6B00);
        pill[0].setBackground(pillBg);
        TextView[] items = new TextView[options.length];
        for (int i = 0; i < options.length; i++) {
            final int fi = i;
            TextView tv = new TextView(this);
            tv.setText(options[i]); tv.setTextSize(11); tv.setGravity(android.view.Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setPadding((int)(6*d), (int)(12*d), (int)(6*d), (int)(12*d));
            tv.setOnClickListener(v -> {
                eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 30);
                onPick.accept(fi);
                android.view.View sv = (android.view.View) tv.getParent();
                int left = tv.getLeft();
                pill[0].animate().translationX(left).setDuration(200)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                for (int k = 0; k < items.length; k++)
                    items[k].setTextColor(k == fi ? 0xFF1D1714 : 0xFFE8E2D6);
            });
            items[i] = tv; row.addView(tv, new android.widget.LinearLayout.LayoutParams(0,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        android.view.View track = new android.view.View(this);
        android.graphics.drawable.GradientDrawable trackBg = new android.graphics.drawable.GradientDrawable();
        trackBg.setCornerRadius(getResources().getDimension(R.dimen.koda_control_radius)); trackBg.setColor(0xFF26221E);
        track.setBackground(trackBg);
        frame.addView(track, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(pill[0], new android.widget.FrameLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(row, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        // initial pill width/position, retry until the layout is measured
        final int[] tries = {0};
        Runnable[] init = new Runnable[1];
        init[0] = () -> {
            TextView selTv = items[Math.max(0, Math.min(selected, items.length - 1))];
            if (selTv.getWidth() == 0 && tries[0]++ < 10) { frame.post(init[0]); return; }
            android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams) pill[0].getLayoutParams();
            lp.width = selTv.getWidth(); lp.leftMargin = 0;
            pill[0].setLayoutParams(lp);
            pill[0].setTranslationX(selTv.getLeft());
            for (int k = 0; k < items.length; k++)
                items[k].setTextColor(k == selected ? 0xFF1D1714 : 0xFFE8E2D6);
        };
        frame.post(init[0]);
        int h = (int)(44 * d);
        android.widget.LinearLayout.LayoutParams flp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, h);
        flp.topMargin = (int)(6 * d);
        frame.setLayoutParams(flp);
        return frame;
    }

    private void etCustom2Sel(View v, boolean show) {
        v.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private TextView netLabel(String txt, float d) {
        TextView tv = new TextView(this);
        tv.setText(txt); tv.setTextColor(0xFFB7AE9F); tv.setTextSize(11);
        tv.setPadding(0,(int)(14*d),0,(int)(4*d));
        return tv;
    }

    /** consent-gated start of the AI crash analysis (uses the live service buffer). */
    private void requestAiAnalysis() {
        if (!OnlineFeatures.available(this)) return;
        if (!eu.kodanetwork.mchost.util.AiHelper.hasConsent(this)) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.ai_consent_title))
                    .setMessage(getString(R.string.ai_consent_message))
                    .setPositiveButton(getString(R.string.ai_consent_agree), (d, w) -> {
                        eu.kodanetwork.mchost.util.AiHelper.setConsent(this, true);
                        requestAiAnalysis();
                    })
                    .setNegativeButton(getString(R.string.sd_action_cancel), null)
                    .show();
            return;
        }
        new Thread(() -> {
            java.util.List<String> buffer = (bound && svc != null) ? svc.getLog(server.getId()) : null;
            final String tail = eu.kodanetwork.mchost.util.AiHelper.gatherLog(this, server, buffer);
            runOnUiThread(() -> {
                // the crash screen renders the AI analysis inline below the log
                android.content.Intent ai = new android.content.Intent(this, CrashAlertActivity.class);
                ai.putExtra("id", server.getId());
                ai.putExtra("start_ai", true);
                ai.putExtra("crashCategory", server.crashCategory);
                ai.putExtra("crashReason", server.crashReason);
                startActivity(ai);
            });
        }).start();
    }

    /** true when a hibernated server has neither files nor a hibernate zip (cloud placeholder). */
    private boolean isFilesHibernatedPlaceholder() {
        if (server.state != ServerInstance.State.HIBERNATED) return false;
        java.io.File dir = server.getServerDir() == null ? null : new java.io.File(server.getServerDir());
        if (dir != null && dir.exists() && dir.isDirectory()) {
            java.io.File[] children = dir.listFiles();
            if (children != null && children.length > 0) return false;
        }
        if (dir != null && dir.getParentFile() != null) {
            java.io.File zip = new java.io.File(dir.getParentFile(), server.getId() + "_hibernated.zip");
            if (zip.exists()) return false;
        }
        return true;
    }

    /**
     * the P.R.A.E.T.O.R. question screen for hibernated servers without files:
     * "files still there?" -> import the backup ZIP (then wake) or delete the server.
     */
    private void showFilesRecoveryDialog() {
        if (!OnlineFeatures.available(this)) return;
        eu.kodanetwork.mchost.util.PraetorSheet.Shell sheetShell =
                eu.kodanetwork.mchost.util.PraetorSheet.create(this, R.layout.activity_praetor_warning);
        android.app.Dialog dialog = sheetShell.sheet;
        dialog.setCancelable(true);

        TextView tvTitle = dialog.findViewById(R.id.tv_praetor_title);
        String praetorHtml = "<font color=\"#555555\">P.R.</font><font color=\"#AAAAAA\">A</font><font color=\"#555555\">.</font><font color=\"#AAAAAA\">E</font><font color=\"#555555\">.</font><font color=\"#FFFFFF\">T</font><font color=\"#555555\">.</font><font color=\"#FFFFFF\">O</font><font color=\"#555555\">.</font><font color=\"#FFFFFF\">R.</font>";
        tvTitle.setText(android.text.Html.fromHtml(praetorHtml, android.text.Html.FROM_HTML_MODE_LEGACY));

        TextView tvIcon = dialog.findViewById(R.id.tv_warning_icon);
        tvIcon.setText("\u2744");
        tvIcon.setTextColor(0xFF44AAFF);
        android.view.animation.AlphaAnimation blink = new android.view.animation.AlphaAnimation(1f, 0.2f);
        blink.setDuration(300);
        blink.setRepeatMode(android.view.animation.Animation.REVERSE);
        blink.setRepeatCount(android.view.animation.Animation.INFINITE);
        tvIcon.startAnimation(blink);

        TextView tvReason = dialog.findViewById(R.id.tv_praetor_reason);
        tvReason.setText(getString(R.string.pr_files_missing_msg, server.getName()));

        dialog.findViewById(R.id.et_math_answer).setVisibility(android.view.View.GONE);
        dialog.findViewById(R.id.tv_praetor_countdown).setVisibility(android.view.View.GONE);
        dialog.findViewById(R.id.btn_praetor_action).setVisibility(android.view.View.GONE);
        dialog.findViewById(R.id.layout_ram_buttons).setVisibility(android.view.View.VISIBLE);

        eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 200);

        android.widget.Button btnImport = dialog.findViewById(R.id.btn_praetor_fix_ram);
        btnImport.setText(getString(R.string.pr_files_import));
        android.widget.Button btnDelete = dialog.findViewById(R.id.btn_praetor_proceed);
        btnDelete.setText(getString(R.string.pr_files_delete));
        android.widget.Button btnCancel = dialog.findViewById(R.id.btn_praetor_cancel);
        btnCancel.setText(getString(R.string.pr_files_cancel));

        btnImport.setOnClickListener(v -> {
            dialog.dismiss();
            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            startActivityForResult(intent, REQ_FILES_RECOVERY_ZIP);
        });
        btnDelete.setOnClickListener(v -> {
            dialog.dismiss();
            deleteCloudEntryAndClose();
        });
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        eu.kodanetwork.mchost.util.PraetorSheet.show(this, sheetShell);
    }

    private static final int REQ_FILES_RECOVERY_ZIP = 9107;
    private android.net.Uri filesRecoveryUri = null;

    private void handleFilesRecoveryZip(int resultCode, android.content.Intent data) {
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        filesRecoveryUri = data.getData();
        new Thread(() -> {
            try {
                java.io.File dir = server.getServerDir() == null
                        ? new java.io.File(new java.io.File(getFilesDir(), "servers"), server.getId())
                        : new java.io.File(server.getServerDir());
                dir.mkdirs();
                java.io.File temp = null;
                try {
                    temp = eu.kodanetwork.mchost.util.ZipExtract.copyToCache(
                            ServerDetailActivity.this, filesRecoveryUri, "files_recovery");
                    eu.kodanetwork.mchost.util.ZipExtract.extractTolerant(temp, dir);
                } finally {
                    if (temp != null) temp.delete();
                }
                eu.kodanetwork.mchost.utils.HibernationManager.wakeUpServer(ServerDetailActivity.this, server, repo);
                runOnUiThread(() -> {
                    updateDash();
                    android.widget.Toast.makeText(ServerDetailActivity.this, getString(R.string.sd_toast_server_woken), android.widget.Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> android.widget.Toast.makeText(ServerDetailActivity.this,
                        getString(R.string.pr_files_zip_failed) + e.getMessage(), android.widget.Toast.LENGTH_LONG).show());
            }
        }).start();
    }


    /**
     * deletes ONLY the cloud entry of this server (DNS link + DB tombstone +
     * the local repo row). no file-deleting ceremony, the files are gone
     * anyway according to the user.
     */
    private void deleteCloudEntryAndClose() {
        if (!OnlineFeatures.available(this)) return;
        final android.app.Dialog progress = android.app.ProgressDialog.show(this, "", getString(R.string.pr_files_deleting), true);
        new Thread(() -> {
            String appUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "");
            String deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
            String host = server.getSubdomain();
            try {
                new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(ServerDetailActivity.this)
                        .deleteDnsLink("", host, server.getBaseDomain());
            } catch (Exception ignored) {}
            try {
                org.json.JSONObject payload = new org.json.JSONObject()
                        .put("host", "deleted_" + host)
                        .put("server_version", "DELETED");
                String body = "{\"p_app_uuid\":\"" + appUuid + "\",\"p_device_token\":\"" + deviceToken
                        + "\",\"p_host\":\"" + host + "\",\"p_payload\":" + payload.toString() + "}";
                java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_server");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setDoOutput(true);
                c.getOutputStream().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                c.getResponseCode();
                c.disconnect();
            } catch (Exception ignored) {}
            repo.delete(server.getId());
            runOnUiThread(() -> {
                try { progress.dismiss(); } catch (Exception ignored) {}
                android.widget.Toast.makeText(ServerDetailActivity.this,
                        getString(R.string.pr_files_deleted), android.widget.Toast.LENGTH_SHORT).show();
                finish();
            });
        }).start();
    }


    /** persists the bedrock/voicechat port + base_domain to the cloud. */
    /** the join domain plus the allocated bedrock port, that is what a bedrock client types in. */
    private String bedrockDomain() {
        if (!OnlineFeatures.available(this)) return "localhost";
        String base = server.getJoinAddress() != null ? server.getJoinAddress() : "";
        int colon = base.indexOf(':');
        if (colon > 0) base = base.substring(0, colon);
        if (base.isEmpty()) base = server.getSubdomain() + "." + server.getBaseDomain();
        return base;
    }

    /** bedrock clients ask for address and port in two fields, so both stand on their own line. */
    private void updateBedrockDisplay() {
        View layoutBedrockPort = findViewById(R.id.layout_bedrock_port);
        if (layoutBedrockPort == null) return;
        boolean on = server.isBedrockSupport() && server.getBedrockPort() > 0;
        layoutBedrockPort.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) return;
        android.widget.TextView addr = findViewById(R.id.tv_bedrock_address);
        if (addr != null) addr.setText(bedrockDomain());
        if (tvBedrockPortDash != null) tvBedrockPortDash.setText(String.valueOf(server.getBedrockPort()));
    }

    private void patchServerPorts() {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            try {
                String appUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "");
                String deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
                if (appUuid.isEmpty() || deviceToken.isEmpty()) return;
                org.json.JSONObject payload = new org.json.JSONObject()
                        .put("bedrock_port", server.getBedrockPort())
                        .put("voicechat_port", server.getVoicechatPort());
                String body = "{\"p_app_uuid\":\"" + appUuid + "\",\"p_device_token\":\"" + deviceToken
                        + "\",\"p_host\":\"" + server.getSubdomain() + "\",\"p_payload\":" + payload.toString() + "}";
                java.net.URL url = new java.net.URL(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_patch_server");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("apikey", eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setRequestProperty("Authorization", "Bearer " + eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey());
                c.setDoOutput(true);
                c.getOutputStream().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                c.getResponseCode();
                c.disconnect();
            } catch (Exception ignored) {}
        }).start();
    }

}
