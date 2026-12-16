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
package eu.kodanetwork.mchost.service;

import eu.kodanetwork.mchost.util.KodaDashRuntime;
import eu.kodanetwork.mchost.util.RamBudget;
import eu.kodanetwork.mchost.util.PerformanceBoost;
import eu.kodanetwork.mchost.util.ServerHealth;
import eu.kodanetwork.mchost.util.ServerFiles;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.NetworkMonitorManager;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient;
import eu.kodanetwork.mchost.ui.MainActivity;
import eu.kodanetwork.mchost.util.JavaFinder;

/**
 * the lifecycle of the Minecraft servers running on the device. the two old
 * execution paths are still in here (Termux based and native over PRoot), but the
 * embedded JVM is what actually runs by default.
 */
public class KodaServerService extends Service {
    private static final String TAG = "KodaSvc";
    private static final String CHANNEL = "server_svc";
    private static final int NOTIF_ID = 101;
    private static final String BORE_HOST = eu.kodanetwork.mchost.security.PraetorSecurity.getBoreHost();

    public static final String BCAST_STATE    = "eu.kodanetwork.mchost.STATE_CHANGE";
    public static final String BCAST_LOG      = "eu.kodanetwork.mchost.LOG_LINE";
    public static final String EXTRA_ID       = "srv_id";
    public static final String EXTRA_LOG      = "log_msg";

    public static boolean embeddedJvmStopped = false;
    public static boolean appIsForeground = false;

    public static final String ACTION_START   = "START";
    public static final String ACTION_STOP    = "STOP";
    public static final String ACTION_RESTART = "RESTART";
    public static final String ACTION_KILL    = "KILL";
    public static final String ACTION_INSTALL_PLUGIN_FLOW = "INSTALL_PLUGIN_FLOW";
    /** re-applies or drops Ultra Performance Mode right after the switch is toggled. */
    public static final String ACTION_ULTRA_REFRESH = "ULTRA_REFRESH";

    private final IBinder binder = new LocalBinder();
    private volatile boolean shuttingDown;
    private final Map<String, Object> starts = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean registerRuntime(String id, Object attempt, RT rt) {
        synchronized (runtimes) {
            if (starts.get(id) != attempt || runtimes.containsKey(id)) {
                if (rt.proc != null) rt.proc.destroyForcibly();
                if (rt.process != null) rt.process.destroyForcibly();
                return false;
            }
            runtimes.put(id, rt);
            ServerInstance server = ServerRepo.get(this).byId(id);
            if (server != null) server.health.progress(25);
            return true;
        }
    }

    private final Map<String, RT> runtimes = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, PerformanceBoost> boosts = new java.util.concurrent.ConcurrentHashMap<>();
    /** last time the fml confirmation prompt was answered for a server. */
    private final Map<String, Long> fmlConfirmAt = new java.util.concurrent.ConcurrentHashMap<>();
    private android.net.wifi.WifiManager.WifiLock wifiLock;
    private final Map<String, Integer> setupPhase = new HashMap<>();
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final java.util.concurrent.ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
    private static final String CARE_CHANNEL = "koda_server_care";
    private static final int CARE_NOTIF_ID = 4402;
    private long lastBatteryWarning = 0L;
    /** "jobId@nextRun" of the jobs whose advance warning was already sent. */
    private final java.util.Set<String> warnedJobs =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    /** servers whose pre-generation is already running, memory only, per app run. */
    private final java.util.Map<String, Long> onlineSince = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> pregenerationStarted =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private long lastThermalWarning = 0L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    // the endpoint comes from the local build config (secrets_local.h), so no
    // instance data sits in the public source
    private static final String SUPABASE_REST = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1";

    /** device bearer token, authorizes all writing Supabase RPCs (security fix 2026-09-12). */
    private String getDeviceToken() {
        return eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
    }

    /**
     * since the security fix of 2026-09-15 the frp token does NOT come out of the
     * APK any more but from the get-tunnel-config edge function (only reachable
     * with a device token). cached in memory plus the encrypted prefs.
     */
    private static String cachedFrpcToken;
    private static long cachedFrpcTokenAt;
    private static final long FRPC_TOKEN_TTL_MS = 6 * 60 * 60 * 1000L;
    private void warmFrpcTokenCache() {
        String t = eu.kodanetwork.mchost.App.getPrefs(this).getString("frpc_token_cache", "");
        if (!t.isEmpty()) cachedFrpcToken = t;
    }

    private String getFrpcTokenFromServer() throws IOException {
        if (cachedFrpcToken != null
                && System.currentTimeMillis() - cachedFrpcTokenAt < FRPC_TOKEN_TTL_MS) {
            return cachedFrpcToken;
        }
        String appUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "");
        String deviceToken = getDeviceToken();
        if (appUuid.isEmpty() || deviceToken.isEmpty()) {
            throw new IOException("device_token fehlt (App-Neustart / Ban-Check abwarten)");
        }
        try {
            org.json.JSONObject body = new org.json.JSONObject()
                    .put("app_uuid", appUuid)
                    .put("device_token", deviceToken);
            okhttp3.Request req = new okhttp3.Request.Builder()
                    .url(eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/functions/v1/get-tunnel-config")
                    .post(okhttp3.RequestBody.create(body.toString(), okhttp3.MediaType.parse("application/json")))
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();
            try (okhttp3.Response res = httpClient.newCall(req).execute()) {
                if (res.isSuccessful() && res.body() != null) {
                    String t = new org.json.JSONObject(res.body().string()).optString("token", "");
                    if (!t.isEmpty()) {
                        cachedFrpcToken = t;
                        cachedFrpcTokenAt = System.currentTimeMillis();
                        eu.kodanetwork.mchost.App.getPrefs(this).edit().putString("frpc_token_cache", t).apply();
                        return t;
                    }
                }
                throw new IOException("get-tunnel-config HTTP " + res.code());
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("get-tunnel-config: " + e.getMessage());
        }
    }
    private static final String SUPABASE_KEY = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
    private final List<StateCallback> stateCbs = new ArrayList<>();
    private final List<LogCallback> logCbs = new ArrayList<>();
    private PowerManager.WakeLock wakeLock;

    // the old startEmbeddedJvmNative native hook is gone

    static {
        try {
            System.loadLibrary("embeddedjvm");
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "Failed to load embeddedjvm native library: " + e.getMessage());
        }
    }
    private final okhttp3.OkHttpClient httpClient = new okhttp3.OkHttpClient.Builder()
        .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .build();

    public void addStateCb(StateCallback cb) { stateCbs.add(cb); }
    public void addLogCb(LogCallback cb) { logCbs.add(cb); }
    public void removeStateCb(StateCallback cb) { stateCbs.remove(cb); }
    public void removeLogCb(LogCallback cb) { logCbs.remove(cb); }

    public interface StateCallback { void onStateChanged(String id, ServerInstance.State st); }
    public interface LogCallback   { void onLogLine(String id, String msg); }

    public class LocalBinder extends Binder { public KodaServerService get() { return KodaServerService.this; } }

    private boolean hasInternet() {
        return NetworkMonitorManager.isInternetAvailable(this);
    }

    private boolean wasOffline;
    private final java.util.function.Consumer<Boolean> connectivity = online -> {
        boolean reconnect = wasOffline && online;
        wasOffline = !online;
        if (!reconnect || exec.isShutdown()) return;
        for (ServerInstance server : ServerRepo.get(this).all()) {
            if (server.isDatabase() || server.state != ServerInstance.State.ONLINE) continue;
            exec.submit(() -> {
                checkRemoteCommands(server);
                if (server.banned || !hasInternet() || server.state != ServerInstance.State.ONLINE) return;
                ensureTunnelAlive(server.getId(), server);
                startBoreMonitor(server.getId(), server, new File(server.getServerDir()));
            });
        }
    };

    private static class RT {
        Process proc;
        Process frpcProc;
        /** when frpc was last (re)started, the watchdog uses it to avoid double starts. */
        long lastTunnelStart = 0L;
        java.io.PrintStream stdin;
        String fifoPath;
        boolean isNative;
        Process process;
        Thread loggerThread;
        Thread boreThread;
        java.io.FileOutputStream dummyWriter;
        eu.kodanetwork.mchost.IJvmService jvmService;
        String jvmClassName;
        final List<String> logs = new ArrayList<>();
    }

    @Override
    public void onCreate() {
        warmFrpcTokenCache();
        super.onCreate();
        eu.kodanetwork.mchost.util.NetworkMonitorManager.init(this);
        createChannel();
        
        android.app.Notification n = new android.app.Notification.Builder(this, CHANNEL)
            .setContentTitle("KodaHosting Service")
            .setContentText("Hintergrunddienst initialisiert")
            .setSmallIcon(R.mipmap.ic_launcher)
            .build();
        startForeground(NOTIF_ID, n);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "KodaNetwork:ServerLock");
            wakeLock.setReferenceCounted(false);
        }
        
        NetworkMonitorManager.observe(this, connectivity);
        scheduler.scheduleAtFixedRate(() -> {
            for (ServerInstance server:ServerRepo.get(this).all()) {
                if (!server.health.label(this,server).isEmpty()) { updateNotif(); break; }
            }
        },1,1,java.util.concurrent.TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(() -> {
            ServerInstance activeWidgetServer = null;
            for (ServerInstance srv : ServerRepo.get(this).all()) {
                srv.health.sample(srv,System.currentTimeMillis());
                syncJoinRequests(srv);
                if (srv.testTimeElapsed(android.os.SystemClock.elapsedRealtime())) {
                    mainHandler.post(() -> {
                        if (srv.testTimeElapsed(android.os.SystemClock.elapsedRealtime())) {
                            log(srv.getId(), getString(R.string.test_finished));
                            stopServer(srv,false);
                        }
                    });
                }
                if (srv.isRunning() || srv.state == ServerInstance.State.SETTING_UP ||
                        srv.state == ServerInstance.State.INSTALLING || srv.state == ServerInstance.State.RESTARTING ||
                        srv.state == ServerInstance.State.STOPPING) activeWidgetServer = srv;
                if (srv.state == ServerInstance.State.ONLINE) {
                    reportSupabaseStatus(srv, true);
                }
                checkRemoteCommands(srv);
                maybeStartPregeneration(srv);
            }
            if (activeWidgetServer != null) ServerWidgets.update(this,activeWidgetServer);
            if (hasInternet()) selfHealPendingRows();
            // the first pass runs quickly so a freshly started service already knows
            // about bans and domain switches before anyone taps start
        }, 2, 10, java.util.concurrent.TimeUnit.SECONDS);
        
        // capacity watchdog: every 30s, in case the queue got skipped while offline
        scheduler.scheduleAtFixedRate(this::checkCapacityWatchdog, 30, 30, java.util.concurrent.TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::checkSetupWatchdog, 30, 30, java.util.concurrent.TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::checkInfraLimits, 90, 60, java.util.concurrent.TimeUnit.SECONDS);
        
        scheduler.scheduleAtFixedRate(this::pollNewRemoteServers, 15, 15, java.util.concurrent.TimeUnit.SECONDS);
        
        scheduler.scheduleAtFixedRate(this::pingAppStatus, 15, 15, java.util.concurrent.TimeUnit.SECONDS);

        // a fresh service process has no runtimes yet, so leftover STARTING/SETTING_UP
        // state from a previous (killed) process is stale. an ACTION_START arriving next
        // sets the state again on its own.
        try {
            for (ServerInstance srv : ServerRepo.get(this).all()) {
                if ((srv.state == ServerInstance.State.STARTING
                        || srv.state == ServerInstance.State.SETTING_UP
                        || srv.state == ServerInstance.State.STOPPING
                        || srv.state == ServerInstance.State.RESTARTING)
                        && !runtimes.containsKey(srv.getId())
                        && !setupPhase.containsKey(srv.getId())) {
                    srv.state = ServerInstance.State.OFFLINE;
                    ServerRepo.get(this).update(srv);
                }
            }
        } catch (Exception ignored) {
        }

        // network budget: meter app traffic every 5s and enforce the per-server rules.
        // an acted rule rearms once it is no longer violated, when the user moved
        // from exhausted mobile data to wifi for example.
        scheduler.scheduleAtFixedRate(this::networkBudgetTick, 5, 5, java.util.concurrent.TimeUnit.SECONDS);

        // backups: once an hour we check whether a server is due for its daily backup,
        // and while one runs we keep an eye on the phone's battery and temperature.
        scheduler.scheduleAtFixedRate(this::backupMaintenanceTick, 120, 600, java.util.concurrent.TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::ticketReplyTick, 20, 30, java.util.concurrent.TimeUnit.SECONDS);

        // automation: the schedules come from the app and run here, KodaDash only shows them
        scheduler.scheduleAtFixedRate(this::automationTick, 60, 30, java.util.concurrent.TimeUnit.SECONDS);

        Log.d(TAG, "Service Created.");
    }

    private final java.util.Set<String> netRulesActed = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private void networkBudgetTick() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            boolean onMobile = cm != null && cm.isActiveNetworkMetered();
            eu.kodanetwork.mchost.util.NetworkPolicy.meterTick(this, onMobile);

            for (ServerInstance srv : ServerRepo.get(this).all()) {
                if (!runtimes.containsKey(srv.getId())) continue;
                eu.kodanetwork.mchost.util.NetworkPolicy.Rule r =
                        eu.kodanetwork.mchost.util.NetworkPolicy.violatedRule(this, srv.getId(), onMobile);
                String key = srv.getId() + ":" + (r == null ? "-" : r.id);
                if (r == null) {
                    // rule is fine again (wifi now), so the enforcement rearms for next time
                    netRulesActed.removeIf(k -> k.startsWith(srv.getId() + ":"));
                    continue;
                }
                if (netRulesActed.contains(key)) continue; // already enforced
                netRulesActed.add(key);
                String ruleTxt = eu.kodanetwork.mchost.util.NetworkPolicy.humanBytes(r.limitBytes)
                        + " / " + r.periodDays + "d "
                        + (onMobile ? "Mobile" : "WLAN");
                log(srv.getId(), getString(R.string.con_net_limit, ruleTxt, r.action));
                if (eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_STOP.equals(r.action)
                        || eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_BLOCK.equals(r.action)) {
                    stopServer(srv, false);
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "netBudget tick failed", e);
        }
    }
    
    private void pingAppStatus() {
        if (!hasInternet()) return;
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        String uuid = prefs.getString("app_uuid", "");
        if (uuid.isEmpty()) return;

        exec.submit(() -> {
            try {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                android.app.ActivityManager activityManager = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                activityManager.getMemoryInfo(mi);
                long freeMegs = mi.availMem / 1048576L;
                long totalMegs = mi.totalMem / 1048576L;

                android.content.IntentFilter ifilter = new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED);
                android.content.Intent batteryStatus = registerReceiver(null, ifilter);
                int level = batteryStatus != null ? batteryStatus.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) : -1;
                int scale = batteryStatus != null ? batteryStatus.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) : -1;
                float batteryPct = level * 100 / (float)scale;
                int status = batteryStatus != null ? batteryStatus.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) : -1;
                boolean isCharging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL;

                android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
                String resolution = metrics.widthPixels + "x" + metrics.heightPixels;

                String networkType = "UNKNOWN";
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    android.net.NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
                    if (activeNetwork != null) {
                        networkType = activeNetwork.getTypeName();
                    }
                }

                String appVersion = "Unknown";
                try {
                    android.content.pm.PackageInfo pInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
                    appVersion = pInfo.versionName;
                } catch (Exception ignored) {}

                String state = appIsForeground ? "FOREGROUND" : "BACKGROUND";
                boolean isCyber = "cyber".equals(prefs.getString("app_theme", "modern"));
                
                org.json.JSONObject payload = new org.json.JSONObject();
                payload.put("app_state", state);
                payload.put("app_last_ping", "now()");
                payload.put("device_ram_mb", freeMegs);
                payload.put("device_model", android.os.Build.MODEL);
                payload.put("os_version", "Android " + android.os.Build.VERSION.RELEASE);
                payload.put("app_version", appVersion);
                payload.put("total_ram_mb", totalMegs);
                payload.put("free_ram_mb", freeMegs);
                payload.put("cpu_cores", Runtime.getRuntime().availableProcessors());
                payload.put("screen_resolution", resolution);
                payload.put("battery_level", (int) batteryPct);

                // KodaDash shows these values in its "Device & host" panel
                maybeWriteKodaDashDeviceInfo(totalMegs, freeMegs, (int) batteryPct, isCharging);
                payload.put("is_charging", isCharging);
                payload.put("network_type", networkType);

                org.json.JSONObject rpcBody = new org.json.JSONObject();
                rpcBody.put("p_app_uuid", uuid);
                rpcBody.put("p_device_token", getDeviceToken());
                rpcBody.put("p_payload", payload);

                okhttp3.Request requestRpc = new okhttp3.Request.Builder()
                    .url(SUPABASE_REST + "/rpc/rpc_patch_user")
                    .post(okhttp3.RequestBody.create(rpcBody.toString(), okhttp3.MediaType.parse("application/json; charset=utf-8")))
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();
                httpClient.newCall(requestRpc).execute().close();
            } catch (Exception e) {
                // the table may not exist yet, not worth a warning
            }
        });
    }

    /** re-inserts missing koda_servers rows after a failed creation INSERT (pending_row_sync flag). */
    private void selfHealPendingRows() {
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        if (!prefs.getBoolean("pending_row_sync", false)) return;
        String appUuid = prefs.getString("app_uuid", "");
        if (appUuid.isEmpty()) return;
        exec.submit(() -> {
            try {
                boolean allOk = true;
                String deviceToken = getDeviceToken();
                if (deviceToken.isEmpty()) return;
                for (ServerInstance srv : ServerRepo.get(this).all()) {
                    if (srv.localTest || srv.getSubdomain() == null || srv.getSubdomain().isEmpty()) continue;
                    // since the security fix server rows are created through the token RPC
                    org.json.JSONObject row = new org.json.JSONObject()
                            .put("p_app_uuid", appUuid)
                            .put("p_device_token", deviceToken)
                            .put("p_host", srv.getSubdomain());
                    okhttp3.RequestBody body = okhttp3.RequestBody.create(
                            row.toString(), okhttp3.MediaType.parse("application/json"));
                    okhttp3.Request req = new okhttp3.Request.Builder()
                            .url(SUPABASE_REST + "/rpc/rpc_create_server")
                            .post(body)
                            .addHeader("Content-Type", "application/json")
                            .addHeader("apikey", SUPABASE_KEY)
                            .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                            .build();
                    try (okhttp3.Response resp = httpClient.newCall(req).execute()) {
                        if (!resp.isSuccessful()) allOk = false;
                    }
                }
                if (allOk) {
                    prefs.edit().putBoolean("pending_row_sync", false).apply();
                    Log.i(TAG, "Self-heal: missing server rows re-synced");
                }
            } catch (Exception e) {
                Log.w(TAG, "Self-heal row sync failed: " + e.getMessage());
            }
        });
    }

    private void pollNewRemoteServers() {
        if (!hasInternet()) return;
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        String uuid = prefs.getString("app_uuid", "");
        if (uuid.isEmpty()) return;

        exec.submit(() -> {
            try {
                // own servers go through the token RPC since the security fix
                // (koda_servers is not readable anonymously any more)
                String deviceToken = getDeviceToken();
                if (deviceToken.isEmpty()) return;
                org.json.JSONObject rpcBody = new org.json.JSONObject()
                        .put("p_app_uuid", uuid)
                        .put("p_device_token", deviceToken);
                okhttp3.Request request = new okhttp3.Request.Builder()
                    .url(SUPABASE_REST + "/rpc/rpc_get_my_servers")
                    .post(okhttp3.RequestBody.create(rpcBody.toString(), okhttp3.MediaType.parse("application/json")))
                    .addHeader("Content-Type", "application/json")
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();
                okhttp3.Response response = httpClient.newCall(request).execute();
                if (response.isSuccessful() && response.body() != null) {
                    String json = response.body().string();
                    org.json.JSONArray arr = new org.json.JSONArray(json);
                    // empty local repo means a fresh install, restore the cloud rows as placeholders
                    boolean freshInstall = ServerRepo.get(this).all().isEmpty();
                    int restored = 0;
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject obj = arr.getJSONObject(i);
                        String remoteId = obj.optString("id");
                        String host = obj.optString("host");
                        int ram = obj.optInt("ram_mb", 1024);
                        String ver = obj.optString("server_version", "");

                        if (host.startsWith("deleted_")) continue;

                        boolean exists = false;
                        for (ServerInstance srv : ServerRepo.get(this).all()) {
                            if (srv.localTest) continue;
                            if (remoteId.equals(srv.getId()) || host.equals(srv.getSubdomain())) {
                                exists = true;
                                // take the ports from the cloud, they may have been changed
                                // there (firewall tweak), otherwise frpc dials the old port
                                int remoteBedrock = obj.optInt("bedrock_port", 0);
                                int remoteVc = obj.optInt("voicechat_port", 0);
                                boolean portChanged = false;
                                if (remoteBedrock > 0 && remoteBedrock != srv.getBedrockPort()) {
                                    srv.setBedrockPort(remoteBedrock);
                                    portChanged = true;
                                }
                                if (remoteVc > 0 && remoteVc != srv.getVoicechatPort()) {
                                    srv.setVoicechatPort(remoteVc);
                                    portChanged = true;
                                }
                                if (portChanged) {
                                    Log.i(TAG, "Ports aus Cloud aktualisiert fuer " + host
                                            + " (bedrock=" + remoteBedrock + ", vc=" + remoteVc + ")");
                                    ServerRepo.get(this).update(srv);
                                }
                                break;
                            }
                        }

                        if (!exists && ver.startsWith("CMD:INSTALL_")) {
                            Log.i(TAG, "Found new remote server request: " + host);
                            ServerInstance s = new ServerInstance();
                            s.setId(remoteId);
                            if (host.startsWith("db_")) {
                                s.setName(host.substring(3));
                                s.setSubdomain(host);
                                s.setType(eu.kodanetwork.mchost.model.ServerInstance.Type.MARIADB);
                                s.setUseNative(true);
                            } else {
                                s.setName(host);
                                s.setSubdomain(host);
                                
                                // Parse CMD:INSTALL_{ENGINE}_{VERSION}[_SETUP_{COLOR}]
                                String[] parts = ver.split("_");
                                if (parts.length >= 2) {
                                    String engineStr = parts[1]; // PAPER, PURPUR, FABRIC...
                                    try {
                                        s.setType(eu.kodanetwork.mchost.model.ServerInstance.Type.valueOf(engineStr));
                                    } catch (Exception e) {
                                        s.setType(eu.kodanetwork.mchost.model.ServerInstance.Type.VANILLA);
                                    }
                                } else {
                                    s.setType(eu.kodanetwork.mchost.model.ServerInstance.Type.VANILLA);
                                }
                                
                                if (parts.length >= 3 && !parts[2].equals("SETUP")) {
                                    s.setVersion(parts[2]);
                                } else {
                                    s.setVersion("1.21.4");
                                }
                                
                                // SETUP color, the dashboard picked one
                                if (ver.contains("_SETUP_")) {
                                    int setupIdx = ver.indexOf("_SETUP_") + 7;
                                    if (setupIdx < ver.length()) {
                                        String colorHex = "#" + ver.substring(setupIdx);
                                        // minimal setup.json, so the orchestrator runs the auto design
                                        java.io.File serverDir = new java.io.File(getFilesDir(), "servers/" + s.getId());
                                        serverDir.mkdirs();
                                        try {
                                            java.io.File setupFile = new java.io.File(serverDir, "setup.json");
                                            String setupJson = "{\"current_phase\": 2, \"theme_color\": \"" + colorHex + "\", \"plugins\": []}";
                                            java.io.FileOutputStream fos = new java.io.FileOutputStream(setupFile);
                                            fos.write(setupJson.getBytes());
                                            fos.close();
                                        } catch (Exception e) {
                                            Log.e(TAG, "Failed to create remote setup.json", e);
                                        }
                                    }
                                }
                            }
                            s.setRamMB(ram);
                            ServerRepo.get(this).add(s);

                            // start it right away, that is what runs the install
                            mainHandler.post(() -> startServer(s));
                        } else if (freshInstall && !ver.equals("DELETED") && !ver.startsWith("CMD:")) {
                            // reinstall recovery: the local repo is empty but the cloud still has
                            // the rows. they come back as HIBERNATED placeholders, so name,
                            // settings and dashboard stay consistent.
                            Log.i(TAG, "Restoring server from cloud (hibernated): " + host);
                            ServerInstance s = new ServerInstance();
                            s.setId(remoteId);
                            if (host.startsWith("db_")) {
                                s.setName(host.substring(3));
                                s.setType(eu.kodanetwork.mchost.model.ServerInstance.Type.MARIADB);
                                s.setUseNative(true);
                            } else {
                                s.setName(host);
                                s.setType(eu.kodanetwork.mchost.model.ServerInstance.Type.VANILLA);
                            }
                            s.setSubdomain(host);
                            // serverDir has to be set, wakeUpServer NPEs without it
                            java.io.File rdir = new java.io.File(new java.io.File(getFilesDir(), "servers"), remoteId);
                            s.setServerDir(rdir.getAbsolutePath());
                            String baseDomain = obj.optString("base_domain", "");
                            if (!baseDomain.isEmpty()) s.setBaseDomain(baseDomain);
                            String realVer = ver;
                            if (realVer.startsWith("OFFLINE|")) realVer = realVer.substring("OFFLINE|".length());
                            if (realVer.contains(" | ")) realVer = realVer.substring(0, realVer.indexOf(" | "));
                            if (realVer.isEmpty() || realVer.equals("HIBERNATED")) realVer = "1.21.11";
                            s.setVersion(realVer);
                            s.setRamMB(ram);
                            s.state = ServerInstance.State.HIBERNATED;
                            ServerRepo.get(this).add(s);
                            restored++;
                        }
                    }
                    if (restored > 0) {
                        final int count = restored;
                        mainHandler.post(() -> android.widget.Toast.makeText(this,
                                getString(R.string.cloud_servers_restored, count),
                                android.widget.Toast.LENGTH_LONG).show());
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Error polling remote servers", e);
            }
        });
    }
    
    /**
     * clears a consumed remote command (CMD:START and friends) by writing the real
     * state back, so the next poll does not execute the same command again.
     */
    /** what the panel reads back: version = online, OFFLINE|version = stopped, HIBERNATED = asleep. */
    private String stateValue(ServerInstance srv) {
        String ver = srv.getVersion() == null ? "1.21.11" : srv.getVersion();
        if (srv.state == ServerInstance.State.ONLINE) return ver;
        if (srv.state == ServerInstance.State.HIBERNATED) return "HIBERNATED";
        return "OFFLINE|" + ver;
    }

    /**
     * tells the network that a command was consumed and what state the server is in now.
     * own rpc on purpose: rpc_patch_server keeps a pending CMD: against the periodic
     * status report, so a normal state write bounces off it - and a command that is never
     * cleared is executed again on every 10 s poll (endless restart/stop loops).
     */
    private void ackRemoteCommand(ServerInstance srv) {
        if (srv.localTest) return;
        try {
            String rpcJson = "{\"p_app_uuid\":\"" + eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", "")
                    + "\", \"p_device_token\":\"" + getDeviceToken()
                    + "\", \"p_host\":\"" + srv.getSubdomain()
                    + "\", \"p_server_version\": " + org.json.JSONObject.quote(stateValue(srv)) + "}";
            okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
            okhttp3.Request ackReq = new okhttp3.Request.Builder()
                .url(SUPABASE_REST + "/rpc/rpc_ack_server_command")
                .post(body)
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .addHeader("apikey", SUPABASE_KEY)
                .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                .build();
            // runs inside the command poller thread already, a short blocking call is fine
            httpClient.newCall(ackReq).execute().close();
        } catch (Exception ignored) { /* the 120 s valve in rpc_patch_server releases it then */ }
    }

    private void checkCapacityWatchdog() {
        boolean hasRunningServer = false;
        for (ServerInstance srv : ServerRepo.get(this).all()) {
            if (srv.state == ServerInstance.State.ONLINE || srv.state == ServerInstance.State.SETTING_UP || srv.state == ServerInstance.State.STARTING) {
                hasRunningServer = true;
                break;
            }
        }
        if (!hasRunningServer || !eu.kodanetwork.mchost.util.NetworkMonitorManager.isInternetAvailable(this)) return;

        try {
            // the global server count comes from the RPC since the security fix, the table is locked
            okhttp3.Request request = new okhttp3.Request.Builder()
                .url(SUPABASE_REST + "/rpc/rpc_get_global_server_count")
                .post(okhttp3.RequestBody.create("{}", okhttp3.MediaType.parse("application/json")))
                .addHeader("apikey", SUPABASE_KEY)
                .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                .build();

            try (okhttp3.Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String bodyStr = response.body().string().trim();
                    int currentCount = Integer.parseInt(bodyStr);
                    if (currentCount >= eu.kodanetwork.mchost.ui.ServerDetailActivity.MAX_GLOBAL_SERVERS) {
                        Log.w(TAG, "Watchdog triggered: Capacity reached (" + currentCount + " >= " + eu.kodanetwork.mchost.ui.ServerDetailActivity.MAX_GLOBAL_SERVERS + "). Stopping servers...");
                        for (ServerInstance srv : ServerRepo.get(this).all()) {
                            if (srv.state == ServerInstance.State.ONLINE || srv.state == ServerInstance.State.SETTING_UP || srv.state == ServerInstance.State.STARTING) {
                                log(srv.getId(), "🚨 " + getString(R.string.praetor_security_violation));
                                log(srv.getId(), getString(R.string.watchdog_limit_reached, eu.kodanetwork.mchost.ui.ServerDetailActivity.MAX_GLOBAL_SERVERS));
                                stopServer(srv, true);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Watchdog error", e);
        }
    }
    
    private void acquireWakeLock() {
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire();
            Log.d(TAG, "WakeLock acquired.");
        }
    }
    
    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
            Log.d(TAG, "WakeLock released.");
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        android.app.Notification n = new android.app.Notification.Builder(this, CHANNEL)
            .setContentTitle("KodaHosting Service")
            .setContentText("Hintergrunddienst aktiv")
            .setSmallIcon(R.mipmap.ic_launcher)
            .build();
        startForeground(NOTIF_ID, n);
        if (intent != null && intent.hasExtra(EXTRA_ID)) {
            String id = intent.getStringExtra(EXTRA_ID);
            ServerInstance srv = ServerRepo.get(this).byId(id);
            if (srv != null) {
                String action = intent.getAction();
                Log.d(TAG, "Action: " + action + " for Server: " + id);
                if (intent.hasExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID)) {
                    exec.submit(() -> {
                        if (!ServerWidgets.accepts(this,intent,srv)) {
                            ServerWidgets.update(this,null);
                            return;
                        }
                        if (ACTION_STOP.equals(action)) stopServer(srv,false);
                        else startServer(srv);
                    });
                } else if (ACTION_JOIN.equals(action)) {
                    answerJoin(srv,intent.getStringExtra("player"),intent.getLongExtra("requested",0),
                            intent.getBooleanExtra("allow",false));
                    lastNotifCount=-1;
                    updateNotif();
                } else if (ACTION_STOP.equals(action)) {
                    exec.submit(() -> stopServer(srv, false));
                } else if (ACTION_KILL.equals(action)) {
                    exec.submit(() -> stopServer(srv, true));
                } else if (ACTION_RESTART.equals(action)) {
                    exec.submit(() -> {
                        stopServer(srv, false);
                        setState(srv, ServerInstance.State.RESTARTING);
                        scheduleRestart(srv,30000);
                    });
                } else if (ACTION_INSTALL_PLUGIN_FLOW.equals(action)) {
                    startPluginInstallFlow(srv);
                } else if (ACTION_ULTRA_REFRESH.equals(action)) {
                    exec.submit(() -> syncUltraBoost(id, srv));
                } else {
                    exec.submit(() -> startServer(srv));
                }
            }
        }
        return START_STICKY;
    }

    public void startServer(ServerInstance srv) {
        startServer(srv, 0);
    }

    private void startServer(ServerInstance srv, long expectedRecovery) {
        if (shuttingDown) return;
        // a banned server never starts, no matter where the start came from
        if (srv.banned) {
            final String reason = srv.banReason == null || srv.banReason.trim().isEmpty()
                    ? getString(R.string.server_banned_generic) : srv.banReason;
            mainHandler.post(() -> android.widget.Toast.makeText(this,
                    getString(R.string.server_banned_start_blocked, reason), android.widget.Toast.LENGTH_LONG).show());
            log(srv.getId(), getString(R.string.con_server_banned_stopped));
            return;
        }
        // a suspended account cannot start anything. after an unban the flag is cleared
        // and the normal wake-up path works again.
        if (eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("is_banned_user", false)) {
            log(srv.getId(), getString(R.string.ban_server_start_blocked));
            return;
        }
        // safety net: while the tunnel server is overloaded nothing new starts
        if (hasInternet() && eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("infra_overload", false)) {
            log(srv.getId(), getString(R.string.con_not_starting_overloaded));
            return;
        }
        String ultraBlock;
        final Object attempt = new Object();
        synchronized (runtimes) {
            if (runtimes.containsKey(srv.getId())) return;
            ultraBlock = ultraStartBlockReason(srv);
            if (ultraBlock == null) {
                synchronized (srv) {
                    if (shuttingDown || starts.containsKey(srv.getId())) return;
                    if (expectedRecovery != 0 && (srv.health.restartAt != expectedRecovery || !srv.recoverCrashes
                            || srv.state != ServerInstance.State.CRASHED || !srv.canRetryCrash())) return;
                    if (!srv.reserveStart()) return;
                    starts.put(srv.getId(), attempt);
                    srv.health.begin(this,srv);
                }
            }
        }
        if (ultraBlock != null) {
            log(srv.getId(), ultraBlock);
            if (srv.state != ServerInstance.State.OFFLINE) {
                setState(srv, ServerInstance.State.OFFLINE);
                ServerRepo.get(this).update(srv);
            }
            mainHandler.post(() -> android.widget.Toast.makeText(this, ultraBlock, android.widget.Toast.LENGTH_LONG).show());
            return;
        }
        // reserveStart already moved the server to STARTING, so setState may see no transition.
        ServerWidgets.update(this,srv);
        // mods with desktop-only native libraries crash while loading the world, so the
        // start is refused with the crash screen instead of a 30 second quiet failure
        java.util.List<File> unsupported = eu.kodanetwork.mchost.util.ModCompat.findUnsupportedMods(srv);
        if (starts.get(srv.getId()) != attempt) return;
        if (!unsupported.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (File jar : unsupported) {
                if (names.length() > 0) names.append(", ");
                names.append(eu.kodanetwork.mchost.util.ModCompat.displayName(jar));
            }
            srv.crashExitCode = 0;
            srv.crashCategory = "MOD_UNSUPPORTED";
            srv.crashReason = getString(R.string.mod_unsupported_reason, names.toString());
            srv.crashFixAction = "REMOVE_UNSUPPORTED_MOD";
            srv.crashFix = getString(R.string.mod_unsupported_fix);
            srv.crashStackTrace = names.toString();
            log(srv.getId(), getString(R.string.con_mod_unsupported, names.toString()));
            setState(srv, ServerInstance.State.CRASHED);
            return;
        }
        startServerInternal(srv, true, attempt);
    }

    private void startPluginInstallFlow(ServerInstance srv) {
        if (!hasInternet()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("koda_prefs", MODE_PRIVATE);
        boolean useEmbeddedJvm = prefs.getBoolean("use_embedded_jvm", false);
        
        exec.submit(() -> {
            String id = srv.getId();
            log(id, getString(R.string.con_plugin_setup_initiated));
            
            if (runtimes.containsKey(id)) {
                stopServer(srv, false);
            }

            File dir = new File(srv.getServerDir());
            boolean usesPlugins = (srv.getType() == ServerInstance.Type.PAPER || srv.getType() == ServerInstance.Type.PURPUR || srv.getType() == ServerInstance.Type.FOLIA || srv.getType() == ServerInstance.Type.VELOCITY);

            if (usesPlugins) {
                File pDir = new File(dir, "plugins");
                pDir.mkdirs();

                if (srv.isBedrockSupport()) {
                    File geyserTarget = new File(pDir, "Geyser.jar");
                    if (!downloadFromGeyserCdn(id, "geyser", geyserTarget, srv)) {
                        downloadFromModrinth(id, "geyser", srv, geyserTarget);
                    }
                    File floodgateTarget = new File(pDir, "Floodgate.jar");
                    if (!downloadFromGeyserCdn(id, "floodgate", floodgateTarget, srv)) {
                        downloadFromModrinth(id, "floodgate", srv, floodgateTarget);
                    }
                } else {
                    new File(pDir, "Geyser.jar").delete();
                    new File(pDir, "Geyser-Spigot.jar").delete();
                    new File(pDir, "Floodgate.jar").delete();
                    new File(pDir, "floodgate-bukkit.jar").delete();
                    deleteRecursive(new File(pDir, "Geyser-Spigot"), true);
                    deleteRecursive(new File(pDir, "floodgate"), true);
                }
                if (srv.isVoicechat()) {
                    downloadFromModrinth(id, "simple-voice-chat", srv, new File(pDir, "Voicechat.jar"));
                } else {
                    new File(pDir, "Voicechat.jar").delete();
                    new File(pDir, "voicechat-bukkit.jar").delete();
                    deleteRecursive(new File(pDir, "voicechat"), true);
                }

                writeDynamicPluginConfigs(srv, dir);
            }
            
            mainHandler.post(() -> startServer(srv));
        });
    }

    private void downloadPluginSync(String id, String urlStr, File target) {
        try {
            java.net.URL url = new java.net.URL(urlStr);
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false); // redirects go by hand, the hops are cross domain
            
            int status = c.getResponseCode();
            if (status == java.net.HttpURLConnection.HTTP_MOVED_TEMP || 
                status == java.net.HttpURLConnection.HTTP_MOVED_PERM || 
                status == java.net.HttpURLConnection.HTTP_SEE_OTHER) {
                String newUrl = c.getHeaderField("Location");
                c = (java.net.HttpURLConnection) new java.net.URL(newUrl).openConnection();
            }

            try (java.io.InputStream is = c.getInputStream();
                 java.io.FileOutputStream os = new java.io.FileOutputStream(target)) {
                byte[] b = new byte[8192];
                int r;
                while ((r = is.read(b)) != -1) os.write(b, 0, r);
            }
        } catch (Exception e) {
            log(id, getString(R.string.con_download_failed, target.getName(), e.getMessage()));
        }
    }

    private void startServerInternal(ServerInstance srv, boolean writePluginConfigs, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        String id = srv.getId();
        // blocked-by-budget start attempts are refused until the rule is edited or wifi is used
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            eu.kodanetwork.mchost.util.NetworkPolicy.Rule blocked =
                    eu.kodanetwork.mchost.util.NetworkPolicy.violatedRule(this, id, cm != null && cm.isActiveNetworkMetered());
            if (blocked != null && eu.kodanetwork.mchost.util.NetworkPolicy.ACTION_BLOCK.equals(blocked.action)) {
                log(id, getString(R.string.con_start_blocked_net_limit));
                setState(srv, ServerInstance.State.OFFLINE);
                return;
            }
        } catch (Exception ignored) {}
        RT existing = runtimes.get(id);
        if (existing != null && existing.proc != null && existing.proc.isAlive()) {
            Log.w(TAG, "Server already running: " + id);
            return;
        }
        if (existing != null) {
            // stale entry: the process died without the reader cleaning up (e.g. killed
            // externally) — every start would silently no-op on the map check above
            Log.w(TAG, "Clearing dead runtime entry for " + id);
            runtimes.remove(id);
        }

        if (srv.isDatabase()) {
            startDatabaseFlow(srv, attempt);
            return;
        }

        // A stopped process may never log leave events for its last players.
        srv.onlinePlayerNames.clear();
        srv.onlinePlayers = 0;

        // PumpkinMC: native Rust binary, no Java jar involved
        if (srv.getType() == ServerInstance.Type.PUMPKIN) {
            startPumpkin(srv, attempt);
            return;
        }

        if (starts.get(id) != attempt) return;
        srv.startTime = System.currentTimeMillis();
        setState(srv, srv.isAutoSetup() ? ServerInstance.State.SETTING_UP : ServerInstance.State.STARTING);
        log(id, getString(R.string.con_launching, srv.getName()));
        
        File dir = new File(srv.getServerDir());
        if (!dir.exists()) dir.mkdirs();
        repairMisdetectedType(srv, dir);

        if (!srv.localTest && srv.getType() == ServerInstance.Type.PAPER && hasInternet()) {
            String version = srv.getVersion();
            if (version == null || version.isEmpty()) version = "1.21.1";
            eu.kodanetwork.mchost.util.PaperMCDownloader.downloadLatestPaperMC(this, version, dir, new eu.kodanetwork.mchost.util.PaperMCDownloader.DownloadCallback() {
                @Override
                public void onProgress(String message) {
                    if (starts.get(id) != attempt) return;
                    log(id, "  ⬇️ " + message);
                }

                @Override
                public void onSuccess(File jarFile) {
                    continueStartWithJar(srv, writePluginConfigs, jarFile, dir, attempt);
                }

                @Override
                public void onError(String error) {
                    if (starts.get(id) != attempt) return;
                    log(id, "  ✗ " + error);
                    fallbackToLocalJar(srv, writePluginConfigs, dir, id, attempt);
                }
            }, () -> starts.get(id)==attempt);
        } else {
            fallbackToLocalJar(srv, writePluginConfigs, dir, id, attempt);
        }
    }

    private void fallbackToLocalJar(ServerInstance srv, boolean writePluginConfigs, File dir, String id, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        File jar = findServerJar(srv, dir);
        if (jar == null) {
            log(id, getString(R.string.con_no_jar_found, dir.getAbsolutePath()));
            setState(srv, ServerInstance.State.CRASHED);
            return;
        }
        continueStartWithJar(srv, writePluginConfigs, jar, dir, attempt);
    }

    private void setExecutableRecursive(File dir) {
        if (dir == null || !dir.exists()) return;
        dir.setExecutable(true, false);
        dir.setReadable(true, false);
        dir.setWritable(true, false);
        if (dir.isDirectory()) {
            File[] children = dir.listFiles();
            if (children != null) {
                for (File child : children) {
                    setExecutableRecursive(child);
                }
            }
        }
    }

    private void linkNativeBinaries(File binDir) {
        if (!binDir.exists()) binDir.mkdirs();
        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        File[] libs = nativeDir.listFiles();
        if (libs != null) {
            for (File lib : libs) {
                String name = lib.getName();
                if (name.startsWith("lib") && name.endsWith(".so")) {
                    String originalName = name.substring(3, name.length() - 3);
                    File symlink = new File(binDir, originalName);
                    if (symlink.exists() || java.nio.file.Files.isSymbolicLink(symlink.toPath())) {
                        symlink.delete();
                    }
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                            android.system.Os.symlink(lib.getAbsolutePath(), symlink.getAbsolutePath());
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    
                    // mariadb and mysql were deduplicated, so mysql gets its own symlink
                    if (originalName.startsWith("mariadb")) {
                        String mysqlName = originalName.replace("mariadb", "mysql");
                        File mysqlSymlink = new File(binDir, mysqlName);
                        if (mysqlSymlink.exists() || java.nio.file.Files.isSymbolicLink(mysqlSymlink.toPath())) {
                            mysqlSymlink.delete();
                        }
                        try {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                                android.system.Os.symlink(lib.getAbsolutePath(), mysqlSymlink.getAbsolutePath());
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                }
            }
        }
    }

    private void startDatabaseFlow(ServerInstance srv, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        String id = srv.getId();
        File dir = new File(srv.getServerDir());
        if (!dir.exists()) dir.mkdirs();

        log(id, getString(R.string.con_launching_db, srv.getName()));
        
        exec.submit(() -> {
            try {
                boolean isRedis = srv.getType() == ServerInstance.Type.REDIS;
                String dbEngine = isRedis ? "redis" : "mariadb";
                File engineDir = new File(getFilesDir(), dbEngine);
                File usrDir = new File(engineDir, "usr");
                
                if (!new File(usrDir, "bin").exists()) {
                    log(id, getString(R.string.con_db_engine_missing));
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }
                
                // make everything in usrDir executable again, tar extraction loses permissions
                setExecutableRecursive(usrDir);
                
                // link the native libs into bin, targetSdk 35 W^X blocks running them in place
                linkNativeBinaries(new File(usrDir, "bin"));
                linkNativeBinaries(new File(usrDir, "libexec"));
                
                // the native libs also go into usr/lib, the Termux binaries want them there
                File usrLibDir = new File(usrDir, "lib");
                if (!usrLibDir.exists()) usrLibDir.mkdirs();
                File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
                File[] nativeLibs = nativeDir.listFiles();
                if (nativeLibs != null) {
                    for (File lib : nativeLibs) {
                        if (lib.getName().endsWith(".so")) {
                            File targetLib = new File(usrLibDir, lib.getName());
                            File targetLib1 = new File(usrLibDir, lib.getName() + ".1");
                            File targetLib2 = new File(usrLibDir, lib.getName() + ".2");
                            File targetLib3 = new File(usrLibDir, lib.getName() + ".3");
                            
                            File[] targets = {targetLib, targetLib1, targetLib2, targetLib3};
                            for (File t : targets) {
                                if (t.exists() || java.nio.file.Files.isSymbolicLink(t.toPath())) {
                                    t.delete();
                                }
                                try {
                                    java.nio.file.Files.createSymbolicLink(t.toPath(), lib.toPath());
                                } catch (Exception ignored) {
                                    try { java.nio.file.Files.copy(lib.toPath(), t.toPath()); } catch (Exception ignored2) {}
                                }
                            }
                        }
                    }
                }
                
                String ldPath = usrDir.getAbsolutePath() + "/lib:" + getApplicationInfo().nativeLibraryDir + ":/system/lib64:/system/lib:/vendor/lib64";
                String inFifo = new File(dir, "in.fifo").getAbsolutePath();
                File startSh = new File(dir, "start_native.sh");
                String dp = dir.getAbsolutePath();
                
                String script = "#!/system/bin/sh\n" +
                    "exec > server.log 2>&1\n" +
                    "export LD_LIBRARY_PATH=\"" + ldPath + "\"\n" +
                    "export PATH=\"" + usrDir.getAbsolutePath() + "/bin:$PATH\"\n" +
                    "export HOME=\"" + dp + "\"\n" +
                    "cd \"" + dp + "\"\n" +
                    "rm -f " + inFifo + "\n" +
                    "mkfifo " + inFifo + "\n";
                
                if (isRedis) {
                    File confFile = new File(dir, "redis.conf");
                    if (!confFile.exists()) {
                        log(id, getString(R.string.con_db_redis_conf));
                        java.io.FileWriter fw = new java.io.FileWriter(confFile);
                        fw.write("port " + srv.getPort() + "\n");
                        fw.write("requirepass " + srv.getDbPassword() + "\n");
                        fw.write("dir " + dp + "\n");
                        fw.write("daemonize no\n");
                        fw.close();
                    }
                    script += "echo \"Starting Redis on port " + srv.getPort() + "...\"\n";
                    script += "exec redis-server redis.conf < " + inFifo + "\n";
                } else {
                    File dataDir = new File(dir, "data");
                    if (!dataDir.exists()) {
                        log(id, getString(R.string.con_db_patch_termux));
                        log(id, getString(R.string.con_db_patch_termux_safe));
                        script += "sed -e 's|\\$dirname0//data/data/com.termux/files/usr|\\$basedir|g' " +
                                       "-e 's|\\$basedir//data/data/com.termux/files/usr|\\$basedir|g' " +
                                       "-e 's|/data/data/com.termux/files/usr|" + usrDir.getAbsolutePath() + "|g' " +
                                       "\"" + usrDir.getAbsolutePath() + "/bin/mariadb-install-db\" > \"" + dir.getAbsolutePath() + "/mariadb-install-db.sh\"\n";
                        script += "chmod +x \"" + dir.getAbsolutePath() + "/mariadb-install-db.sh\"\n";

                        log(id, getString(R.string.con_db_init_data_dir));
                        script += "chmod -R +x \"" + usrDir.getAbsolutePath() + "/bin\"\n";
                        if (new File(usrDir, "libexec").exists()) {
                            script += "chmod -R +x \"" + usrDir.getAbsolutePath() + "/libexec\"\n";
                        }
                        script += "sh \"" + dir.getAbsolutePath() + "/mariadb-install-db.sh\" --datadir=\"" + dataDir.getAbsolutePath() + "\" --basedir=\"" + usrDir.getAbsolutePath() + "\" --auth-root-authentication-method=normal\n";
                        script += "echo \"CREATE USER IF NOT EXISTS '" + srv.getDbUsername() + "'@'%' IDENTIFIED BY '" + srv.getDbPassword() + "';\" > init.sql\n";
                        script += "echo \"GRANT ALL PRIVILEGES ON *.* TO '" + srv.getDbUsername() + "'@'%';\" >> init.sql\n";
                        script += "echo \"FLUSH PRIVILEGES;\" >> init.sql\n";
                    }

                    log(id, getString(R.string.con_db_fix_permissions));
                    makeExecutable(new File(usrDir, "bin"));
                    if (new File(usrDir, "libexec").exists()) {
                        makeExecutable(new File(usrDir, "libexec"));
                    }

                    script += "echo \"Starting MariaDB on port " + srv.getPort() + "...\"\n";
                    script += "chmod -R +x \"" + usrDir.getAbsolutePath() + "/bin\"\n";
                    if (new File(usrDir, "libexec").exists()) {
                        script += "chmod -R +x \"" + usrDir.getAbsolutePath() + "/libexec\"\n";
                    }
                    script += "exec mariadbd --datadir=\"" + dataDir.getAbsolutePath() + "\" " +
                              "--basedir=\"" + usrDir.getAbsolutePath() + "\" " +
                              "--lc-messages-dir=\"" + usrDir.getAbsolutePath() + "/share/mariadb\" " +
                              "--plugin-dir=\"" + getApplicationInfo().nativeLibraryDir + "\" " +
                              "--tmpdir=\"" + dp + "\" " +
                              "--socket=\"" + dp + "/mysqld.sock\" " +
                              "--pid-file=\"" + dp + "/mariadbd.pid\" " +
                              "--port=" + srv.getPort() + " " +
                              "--bind-address=0.0.0.0 " +
                              "--console " +
                              (dataDir.exists() ? "" : "--init-file=\"" + dp + "/init.sql\" ") +
                              "< " + inFifo + "\n";
                }
                
                java.io.FileWriter fw = new java.io.FileWriter(startSh);
                fw.write(script);
                fw.close();
                startSh.setExecutable(true, false);

                ProcessBuilder pb = new ProcessBuilder("sh", startSh.getAbsolutePath());
                pb.directory(dir);
                pb.environment().put("LD_LIBRARY_PATH", ldPath);
                
                RT rt = new RT();
                rt.process = pb.start();
                rt.dummyWriter = new java.io.FileOutputStream(inFifo);
                
                if (!registerRuntime(id, attempt, rt)) return;
                setState(srv, ServerInstance.State.ONLINE);
                
                startLogMonitor(id, srv, new File(dir, "server.log"));
                startPeriodicTasks(id, srv);
                
                int exitCode = rt.process.waitFor();
                log(id, getString(R.string.con_db_exited, exitCode));
            } catch (Exception e) {
                log(id, getString(R.string.con_db_crashed, e.getMessage()));
                e.printStackTrace();
            } finally {
                if (starts.get(id)!=attempt) return;
                RT r = runtimes.remove(id);
                if (r != null) {
                    try { if (r.dummyWriter != null) r.dummyWriter.close(); } catch(Exception ignored){}
                    try { if (r.process != null) r.process.destroy(); } catch(Exception ignored){}
                }
                setState(srv, ServerInstance.State.OFFLINE);
            }
        });
    }

    /**
     * An old import scan could save a Forge/Fabric/Paper folder as vanilla (a 1.12.2 folder
     * holds minecraft_server.jar next to the forge jar). Repairs that once on start, the
     * software and launcher are kept if they already fit.
     */
    private void repairMisdetectedType(ServerInstance srv, File dir) {
        if (srv.getType() != ServerInstance.Type.VANILLA) return;
        try {
            eu.kodanetwork.mchost.util.ServerImportInspector.Inspection ins =
                    eu.kodanetwork.mchost.util.ServerImportInspector.inspect(dir);
            ServerInstance.Type detected = ins.detectedType;
            if (detected == null || detected == ServerInstance.Type.VANILLA) return;
            if (detected == ServerInstance.Type.MARIADB || detected == ServerInstance.Type.REDIS
                    || detected == ServerInstance.Type.MONGODB || detected == ServerInstance.Type.POSTGRESQL) return;
            // only strong signals count: loader libraries or a matching loader jar
            boolean strong = ins.hasForgeLibraries || ins.hasFabricLauncher;
            if (!strong && eu.kodanetwork.mchost.util.ServerImportInspector.bestForType(ins, detected) == null) {
                return;
            }
            srv.setType(detected);
            String launcher = srv.getLauncherJar();
            if (!launcher.isEmpty()
                    && eu.kodanetwork.mchost.util.ServerImportInspector.typeForJarName(launcher) != detected) {
                srv.setLauncherJar("");
            }
            eu.kodanetwork.mchost.util.ServerImportInspector.apply(srv, ins, null);
            ServerRepo.get(this).update(srv);
            Log.i(TAG, "Repaired software for " + srv.getId() + ": VANILLA -> " + detected);
            String repairedVersion = srv.getVersion();
            log(srv.getId(), "Import had the wrong software, using " + detected
                    + (repairedVersion == null || repairedVersion.isEmpty() ? "" : " " + repairedVersion));
        } catch (Exception e) {
            Log.w(TAG, "Could not repair server software for " + srv.getId(), e);
        }
    }

    private File findServerJar(ServerInstance srv, File dir) {
        if (dir == null || !dir.exists()) return null;

        // the launcher the user picked for this server wins over every guess
        String chosen = srv.getLauncherJar();
        if (!chosen.isEmpty()) {
            File picked = new File(dir, chosen);
            if (picked.exists()) return picked;
            File nested = findFileByName(dir, chosen, 0);   // imported folders nest the jar sometimes
            if (nested != null) return nested;
            log(srv.getId(), getString(R.string.con_jar_gone, chosen));
        }
        // root dir first
        File[] rootJars = dir.listFiles((d, name) -> name.endsWith(".jar") && !name.toLowerCase().contains("paperclip"));
        if (rootJars != null && rootJars.length > 0) {
            if (srv.getType() == ServerInstance.Type.FABRIC) {
                for (File j : rootJars) if (j.getName().toLowerCase().contains("fabric")) return j;
            }
            if (srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE) {
                for (File j : rootJars) if (j.getName().toLowerCase().contains("forge") && !j.getName().toLowerCase().contains("installer")) return j;
            }
            return rootJars[0];
        }
        
        // then the versions/ folder
        File versionsDir = new File(dir, "versions");
        if (versionsDir.exists() && versionsDir.isDirectory()) {
            File[] versions = versionsDir.listFiles(File::isDirectory);
            if (versions != null) {
                for (File v : versions) {
                    File[] vJars = v.listFiles((d, name) -> name.endsWith(".jar"));
                    if (vJars != null && vJars.length > 0) {
                        for (File j : vJars) {
                            if (j.getName().toLowerCase().contains("paper") || j.getName().toLowerCase().contains("purpur")) {
                                return j;
                            }
                        }
                        return vJars[0];
                    }
                }
            }
        }
        
        // the imported folder can hold the server in a subfolder of its own
        File[] subDirs = dir.listFiles(File::isDirectory);
        if (subDirs != null) {
            for (File sub : subDirs) {
                String n = sub.getName().toLowerCase();
                if (n.equals("plugins") || n.equals("mods") || n.equals("libraries") || n.equals("logs")
                        || n.equals("cache") || n.equals("world") || n.startsWith("world_") || n.equals(".sys")) {
                    continue;
                }
                File[] subJars = sub.listFiles((d, name) -> name.endsWith(".jar"));
                if (subJars != null && subJars.length > 0) return subJars[0];
            }
        }

        // and as a last resort any jar in the root
        File[] anyJars = dir.listFiles((d, name) -> name.endsWith(".jar"));
        return (anyJars != null && anyJars.length > 0) ? anyJars[0] : null;
    }

    /** searches a folder tree for one file name, four levels deep is plenty. */
    private File findFileByName(File dir, String name, int depth) {
        if (dir == null || depth > 4) return null;
        File direct = new File(dir, name);
        if (direct.isFile()) return direct;
        File[] children = dir.listFiles(File::isDirectory);
        if (children == null) return null;
        for (File child : children) {
            File hit = findFileByName(child, name, depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    private void continueStartWithJar(ServerInstance srv, boolean writePluginConfigs, File jar, File dir, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        String id = srv.getId();
        try { 
            if (!srv.localTest && writePluginConfigs && hasInternet()) {
                if (srv.isBedrockSupport() && srv.getBedrockPort() == 0) {
                    srv.setBedrockPort(allocatePortSync(srv, "bedrock", 40000, 50000));
                    ServerRepo.get(this).update(srv);
                }
                if (srv.isVoicechat() && srv.getVoicechatPort() == 0) {
                    srv.setVoicechatPort(allocatePortSync(srv, "voicechat", 55000, 65000));
                    ServerRepo.get(this).update(srv);
                }
            }
            
            if (srv.isKodadashSupport() && srv.getKodadashPort() <= 0 && hasInternet()) {
                try {
                    int port = new SupabaseFunctionsClient(this).allocatePort("", srv.getSubdomain(), "kodadash");
                    if (port > 0) {
                        srv.setKodadashPort(port);
                        ServerRepo.get(this).update(srv);
                    }
                } catch (Exception error) {
                    log(id, getString(R.string.con_port_allocation_failed, error.getMessage()));
                }
            }
            boolean isModded = srv.getType() == ServerInstance.Type.FABRIC || srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE;
            File pDir = new File(dir, isModded ? "mods" : "plugins");
            pDir.mkdirs();
            if (starts.get(id) != attempt) return;
            srv.health.progress(14);
            if (!srv.localTest) {
                ensurePluginsInstalled(srv, pDir);
                KodaDashRuntime.prepare(srv, getAssets()::open);
                if (KodaDashRuntime.importSettings(srv)) ServerRepo.get(this).update(srv);
            }
            if (starts.get(id) != attempt) return;
            RamBudget.refreshHeap(this, srv);
            if (srv.isKodadashSupport()) {
                lastDeviceInfoWrite = 0L;
                log(id, "KodaDash · 127.0.0.1:" + KodaDashRuntime.port(srv)
                        + (KodaDashRuntime.portable(srv) ? " · portable" : ""));
            }

            writeEula(dir); 
            ensureRconConfig(srv);
            writeProps(srv, dir);
            // Public forwarding must never prevent an installed world from starting locally.
            File tunnel = new File(dir, ".frpc.toml");
            if (!srv.localTest && hasInternet()) {
                try {
                    writeFrpcConfig(srv, dir);
                } catch (IOException unavailable) {
                    tunnel.delete();
                    Log.w(TAG, "Public tunnel unavailable, continuing locally");
                }
            } else {
                tunnel.delete();
            }
            if (!srv.localTest && writePluginConfigs) writeDynamicPluginConfigs(srv, dir);

            Log.d(TAG, "Configs written for " + id);
        } catch (IOException e) {
            log(id, getString(R.string.con_config_error, e.getMessage()));
            setState(srv, ServerInstance.State.CRASHED);
            return;
        }

        File logFile = new File(dir, "server.log"); 
        if (logFile.exists()) logFile.delete();
        
        // a custom run script needs the shell path, otherwise the embedded JVM would ignore it
        File customStart = new File(dir, "start_custom.sh");
        boolean hasCustomStart = customStart.isFile() && customStart.length() > 0;
        boolean useBetaJni = eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("beta_jni_embedded", true)
                && !hasCustomStart;
        if (useBetaJni) {
            startEmbeddedJvmFlow(srv, jar, logFile, attempt);
        } else if (srv.isUseNative()) {
            startNativeFlow(srv, jar, logFile, attempt);
        } else {
            startTermuxFlow(srv, jar, logFile, attempt);
        }
    }

    /**
     * the server jar a forge installer leaves behind, named forge-<mc>-<version>.jar (or
     * neoforge-...), while the installer itself ends in -installer.jar. null means the
     * folder only holds the installer, so nothing can be started yet.
     */
    private File findForgeServerJar(File serverDir) {
        File[] files = serverDir.listFiles();
        File best = null;
        if (files != null) {
            for (File f : files) {
                String n = f.getName().toLowerCase();
                if (!n.endsWith(".jar") || n.contains("installer")) continue;
                if (n.startsWith("minecraft_server") || n.startsWith("server") || n.startsWith("paper")) continue;
                if (!n.startsWith("forge") && !n.startsWith("neoforge")) continue;
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
        }
        return best;
    }

    /**
     * modern forge (1.17+) has no server jar in the root, the installer only writes the
     * launcher args under libraries/. that file is the "installation complete" signal.
     */
    private File findForgeArgs(File serverDir, ServerInstance.Type type) {
        File dir = new File(serverDir, type == ServerInstance.Type.NEOFORGE
                ? "libraries/net/neoforged/neoforge"
                : "libraries/net/minecraftforge/forge");
        File[] versions = dir.listFiles(File::isDirectory);
        File latest = null;
        if (versions != null) {
            for (File version : versions) {
                File args = new File(version, "unix_args.txt");
                if (args.isFile() && (latest == null || args.lastModified() > latest.lastModified())) latest = args;
            }
        }
        return latest;
    }

    /**
     * minecraft catches a crash in its main loop, writes crash-reports/ and then ends
     * with exit code 0. a report written in the last three minutes is the reliable
     * signal that the server did not stop on purpose.
     */
    private File findFreshCrashReport(File serverDir) {
        File dir = new File(serverDir, "crash-reports");
        File[] files = dir.listFiles((d, name) -> name.endsWith(".txt"));
        if (files == null) return null;
        File best = null;
        long now = System.currentTimeMillis();
        for (File f : files) {
            if (!f.isFile()) continue;
            if (now - f.lastModified() > 3 * 60_000L) continue;
            if (best == null || f.lastModified() > best.lastModified()) best = f;
        }
        return best;
    }

    private void startEmbeddedJvmFlow(ServerInstance srv, File jar, File logFile, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        new Thread(() -> {
            String id = srv.getId();
            log(id, getString(R.string.con_jni_deployment));
            
            // which ABI are we on
            String[] abis = android.os.Build.SUPPORTED_ABIS;
            boolean isX86_64 = false;
            boolean isArm64 = false;
            for (String abi : abis) {
                if (abi.equals("x86_64")) isX86_64 = true;
                if (abi.equals("arm64-v8a")) isArm64 = true;
            }
            
            if (!isArm64 && !isX86_64) {
                log(id, getString(R.string.con_unsupported_arch));
                setState(srv, ServerInstance.State.CRASHED);
                return;
            }

            // the arm64 JREs are not affected by Java4Shell, only the x86_64
            // emulator JRE is old enough to need the Base64 intrinsic disabled.
            final boolean usingX86Jre = !isArm64;
            
            File jvmDir;
            if (isArm64) {
                // per-server Java runtime: the explicit setting wins, otherwise it is picked
                int javaVersion = srv.getJavaRuntime() != 0
                        ? srv.getJavaRuntime()
                        : eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(srv);
                
                if (javaVersion != 25) {
                    // not the default version, so make sure it is installed
                    final int dlVer = javaVersion;
                    if (!eu.kodanetwork.mchost.util.RuntimeManager.isRuntimeInstalled(this, javaVersion)) {
                        if (!hasInternet()) {
                            log(id, getString(R.string.offline_install_required));
                            setState(srv, ServerInstance.State.OFFLINE);
                            return;
                        }
                        log(id, getString(R.string.con_java_downloading, javaVersion));
                        eu.kodanetwork.mchost.util.RuntimeManager.Result res = 
                            eu.kodanetwork.mchost.util.RuntimeManager.ensureRuntimeSync(this, javaVersion,
                                (pct, msg) -> log(id, getString(R.string.con_java_progress, dlVer, pct, msg)));
                        if (!res.success) {
                            log(id, getString(R.string.con_java_download_failed, javaVersion, res.failReason));
                            javaVersion = 25;
                        }
                    }
                }
                
                jvmDir = new File(getFilesDir(), "jre" + javaVersion);
                if (!jvmDir.exists()) {
                    log(id, getString(R.string.con_jre_not_found, javaVersion));
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }
                log(id, getString(R.string.con_using_jdk, javaVersion));
            } else {
                // x86_64 means an emulator, that one gets the NDK build
                jvmDir = new File(getFilesDir(), "jre21-ndk-x86_64");
                if (!jvmDir.exists()) {
                    if (!hasInternet()) {
                        log(id, getString(R.string.offline_install_required));
                        setState(srv, ServerInstance.State.OFFLINE);
                        return;
                    }
                    log(id, getString(R.string.con_jdk21_downloading));
                    jvmDir.mkdirs();
                    
                    String downloadUrl = "https://github.com/PojavLauncherTeam/android-openjdk-build-multiarch/releases/download/jre21-20231011/jre21-x86_64-20231011.tar.xz";
                    File tarFile = new File(jvmDir, "jre21.tar.xz");
                    downloadPluginSync(id, downloadUrl, tarFile);
                    
                    if (tarFile.exists() && tarFile.length() > 0) {
                        log(id, getString(R.string.con_jdk21_extracting));
                        try {
                            eu.kodanetwork.mchost.util.TarXzUtil.extract(tarFile.getAbsolutePath(), jvmDir.getAbsolutePath());
                            tarFile.delete(); // the tar is huge, drop it
                        } catch (Exception e) {
                            log(id, getString(R.string.con_extraction_failed, e.getMessage()));
                            setState(srv, ServerInstance.State.CRASHED);
                            return;
                        }
                    } else {
                        log(id, getString(R.string.con_download_failed_empty));
                        setState(srv, ServerInstance.State.CRASHED);
                        return;
                    }
                    log(id, getString(R.string.con_jdk21_setup_complete));
                }
            }
            
            File libJvm = findLibJvm(jvmDir);

            if (libJvm == null) {
                log(id, getString(R.string.con_libjvm_missing, jvmDir.getAbsolutePath()));
                setState(srv, ServerInstance.State.CRASHED);
                return;
            }

            File serverDir = logFile.getParentFile();
            File jvmArgsFile = new File(serverDir, "koda_jvm_args.txt");
            File progArgsFile = new File(serverDir, "koda_program_args.txt");
            jvmArgsFile.delete();
            progArgsFile.delete();

            boolean isForgeFamily = srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE;

            // the forge installer is not a server: it only drops the real server jar next to
            // itself when run with --installServer. so the installer runs when that server jar
            // is still missing, and afterwards the server jar is what gets launched.
            File manualJar = null;
            if (isForgeFamily) {
                String chosen = srv.getLauncherJar();
                if (!chosen.isEmpty()) {
                    File candidate = new File(serverDir, chosen);
                    if (candidate.isFile()) manualJar = candidate;
                    else log(id, getString(R.string.con_jar_gone, chosen));
                }
            }
            File forgeJar = isForgeFamily ? findForgeServerJar(serverDir) : null;
            // a forge folder without the real server jar gets --installServer, no matter
            // what the downloaded file is called (1.12.2 installers are often server.jar).
            // 1.17+ never writes a root jar, so unix_args.txt also counts as installed.
            boolean needsInstall = manualJar == null && isForgeFamily && forgeJar == null
                    && findForgeArgs(serverDir, srv.getType()) == null;
            final boolean installing = needsInstall;

            final File launchJar;
            if (manualJar != null) {
                log(id, "Using the server file from settings: " + manualJar.getName());
                launchJar = manualJar;
            } else if (isForgeFamily && !installing) {
                File target = forgeJar != null ? forgeJar : jar;
                if (target == null) {
                    log(id, getString(R.string.con_forge_jar_missing));
                    srv.crashExitCode = -1;
                    srv.crashCategory = "MISSING_JAR";
                    srv.crashReason = "The Forge server jar is missing";
                    srv.crashFixAction = "REDOWNLOAD_JAR";
                    srv.crashFix = "Download the server jar again";
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }
                if (!target.getAbsolutePath().equals(jar.getAbsolutePath())) {
                    log(id, getString(R.string.con_launching_forge_server, target.getName()));
                }
                launchJar = target;
            } else {
                launchJar = jar;
            }

            String mainClassName = "org/bukkit/craftbukkit/Main";
            
            if (installing) {
                log(id, getString(R.string.con_running_headless_installer, srv.getType().name()));
                try {
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(progArgsFile);
                    fos.write("--installServer\n".getBytes());
                    fos.close();
                    
                    java.io.FileOutputStream fosJvm = new java.io.FileOutputStream(jvmArgsFile, true);
                    fosJvm.write("-Dsun.net.client.defaultReadTimeout=120000\n".getBytes());
                    fosJvm.write("-Dsun.net.client.defaultConnectTimeout=30000\n".getBytes());
                    fosJvm.close();
                } catch (Exception e) {}
            }
            
            try {
                java.util.jar.JarFile jarFile = new java.util.jar.JarFile(launchJar);
                java.util.jar.Manifest manifest = jarFile.getManifest();
                if (manifest != null) {
                    String mc = manifest.getMainAttributes().getValue("Main-Class");
                    if (mc != null && !mc.isEmpty()) {
                        mc = mc.trim();
                        mainClassName = mc.replace(".", "/");
                        log(id, getString(R.string.con_found_main_class, mc));
                    }
                }
                jarFile.close();
            } catch (Exception e) {
                log(id, getString(R.string.con_manifest_read_failed, e.getMessage()));
            }

            if (isForgeFamily && !installing) {
                File unixArgs = findForgeArgs(serverDir, srv.getType());
                if (unixArgs != null && unixArgs.exists()) {
                    log(id, getString(R.string.con_parsing_unix_args, unixArgs.getName()));
                    try {
                        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(unixArgs));
                        java.io.FileWriter jvmOut = new java.io.FileWriter(jvmArgsFile);
                        java.io.FileWriter progOut = new java.io.FileWriter(progArgsFile);
                        
                        String line;
                        boolean foundMain = false;
                        while ((line = br.readLine()) != null) {
                            line = line.trim();
                            if (line.isEmpty()) continue;
                            
                            if (!foundMain) {
                                // modern forge writes "-p <paths>" and "--add-modules X" as one
                                // line, older files put the value on the next line. every line
                                // becomes ONE jvm option here, so it has to be in "=" form or
                                // the JVM ignores it and the bootstrapper class is not found.
                                String key = line;
                                String value = null;
                                int space = line.indexOf(' ');
                                if (space > 0) {
                                    key = line.substring(0, space);
                                    value = line.substring(space + 1).trim();
                                }
                                if (key.equals("-p") || key.equals("--module-path")) {
                                    if (value == null) value = br.readLine().trim();
                                    jvmOut.write("--module-path=" + value + "\n");
                                } else if (key.equals("--add-modules") || key.equals("--add-opens")
                                        || key.equals("--add-exports") || key.equals("--patch-module")) {
                                    if (value == null) value = br.readLine().trim();
                                    jvmOut.write(key + "=" + value + "\n");
                                } else if (key.equals("-cp") || key.equals("-classpath")) {
                                    if (value == null) value = br.readLine().trim();
                                    jvmOut.write("-Djava.class.path=" + value + "\n");
                                } else if (!line.startsWith("-")) {
                                    mainClassName = line.replace(".", "/");
                                    foundMain = true;
                                    log(id, getString(R.string.con_bootstrapper, mainClassName));
                                } else {
                                    // any other jvm flag just goes through
                                    jvmOut.write(line + "\n");
                                }
                            } else {
                                // everything after the main class is a program arg. forge
                                // writes "--launchTarget forgeserver" as one line, and the
                                // jvm hands every line over as ONE argument, so flag and
                                // value have to be split or modlauncher never sees them
                                int argSpace = line.startsWith("--") ? line.indexOf(' ') : -1;
                                if (argSpace > 0) {
                                    progOut.write(line.substring(0, argSpace) + "\n");
                                    progOut.write(line.substring(argSpace + 1).trim() + "\n");
                                } else {
                                    progOut.write(line + "\n");
                                }
                            }
                        }
                        
                        progOut.write("--nogui\n"); // the console is ours, so nogui always goes on
                        
                        br.close();
                        jvmOut.close();
                        progOut.close();
                    } catch (Exception e) {
                        log(id, getString(R.string.con_unix_args_parse_failed, e.getMessage()));
                    }
                } else {
                    log(id, getString(R.string.con_unix_args_missing));
                }
            }

            // the embedded JVM reads this file as the full program arguments. Paper-like
            // servers need the Koda core plugin, Forge and Vanilla reject that option.
            boolean pluginServer = srv.getType() == ServerInstance.Type.PAPER
                    || srv.getType() == ServerInstance.Type.PURPUR
                    || srv.getType() == ServerInstance.Type.FOLIA;
            if (progArgsFile.length() == 0) {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(progArgsFile)) {
                    fos.write("--nogui\n".getBytes());
                    if (pluginServer) {
                        fos.write("--add-plugin\n".getBytes());
                        fos.write(".sys/koda_core.jar\n".getBytes());
                    }
                } catch (Exception ignored) {}
            }

            if (!installing && (srv.isKodadashSupport() || srv.isUltraPerformance())) {
                try (FileWriter args = new FileWriter(jvmArgsFile, true)) {
                    args.write(KodaDashRuntime.options(srv, true));
                    if (srv.isUltraPerformance()) {
                        int cores = Runtime.getRuntime().availableProcessors();
                        args.write("-XX:ActiveProcessorCount=" + cores + "\n");
                        log(id, "Ultra · JVM heap limit " + RamBudget.format(srv.getRamMB()) + " · " + cores + " CPUs");
                    }
                } catch (IOException error) {
                    log(id, getString(R.string.con_config_error, error.getMessage()));
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }
            }

            if (usingX86Jre) {
                // Java4Shell (CVE-2026-114938): the NDK x86_64 JRE is Java 21
                // from 2023 and predates the fix. ARM64 is not affected.
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(jvmArgsFile, true)) {
                    fos.write("-XX:-UseBASE64Intrinsics\n".getBytes());
                } catch (Exception ignored) {}
            }

            // the embedded JVM reads koda_jvm_args.txt itself (EmbeddedJvm.cpp), so the
            // NetherNet path has to be written here as one option per line, after the
            // Forge unix_args block truncated the file.
            if (srv.isBedrockSupport()) {
                String netherArgs = netherNetJvmArgs(srv, id);
                if (!netherArgs.isEmpty()) {
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(jvmArgsFile, true)) {
                        for (String arg : netherArgs.trim().split("\\s+")) {
                            if (!arg.isEmpty()) fos.write((arg + "\n").getBytes());
                        }
                    } catch (Exception ignored) {}
                }
            }

            RT rt = new RT();
            rt.isNative = false;
            if (!registerRuntime(id, attempt, rt)) return;
            updateNotif();

            startNativeTunnel(id, srv, new File(logFile.getParent()), rt);
            startBoreMonitor(id, srv, new File(logFile.getParent()));
            startLogMonitor(id, srv, logFile);
            startPeriodicTasks(id, srv);

            File inFifo = new File(logFile.getParentFile(), "in.fifo");
            inFifo.delete();
            try {
                android.system.Os.mkfifo(inFifo.getAbsolutePath(), 0600);
                
                java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                new Thread(() -> {
                    try {
                        rt.dummyWriter = new java.io.FileOutputStream(inFifo, true);
                        latch.countDown();
                    } catch (Exception e) { e.printStackTrace(); }
                }).start();
                latch.await(3, java.util.concurrent.TimeUnit.SECONDS);
                rt.fifoPath = inFifo.getAbsolutePath();
            } catch (Exception e) {
                Log.e(TAG, "mkfifo failed", e);
            }

            final android.content.ServiceConnection[] jvmConnRef = new android.content.ServiceConnection[1];
            try {
                java.util.concurrent.CountDownLatch bindLatch = new java.util.concurrent.CountDownLatch(1);
                final eu.kodanetwork.mchost.IJvmService[] jvmSvc = new eu.kodanetwork.mchost.IJvmService[1];
                android.content.ServiceConnection jvmConn = new android.content.ServiceConnection() {
                    @Override
                    public void onServiceConnected(android.content.ComponentName name, android.os.IBinder service) {
                        log(id, "  ℹ ServiceConnection: onServiceConnected");
                        jvmSvc[0] = eu.kodanetwork.mchost.IJvmService.Stub.asInterface(service);
                        bindLatch.countDown();
                    }
                    @Override
                    public void onServiceDisconnected(android.content.ComponentName name) {
                        log(id, "  ✗ ServiceConnection: onServiceDisconnected");
                        jvmSvc[0] = null;
                        bindLatch.countDown();
                    }
                    @Override
                    public void onBindingDied(android.content.ComponentName name) {
                        log(id, "  ✗ ServiceConnection: onBindingDied");
                        bindLatch.countDown();
                    }
                    @Override
                    public void onNullBinding(android.content.ComponentName name) {
                        log(id, "  ✗ ServiceConnection: onNullBinding");
                        bindLatch.countDown();
                    }
                };
                jvmConnRef[0] = jvmConn;
                
                Class<?>[] availableServices = new Class<?>[]{
                    IsolatedJvmService1.class, IsolatedJvmService2.class, IsolatedJvmService3.class
                };
                java.util.Set<String> usedServiceNames = new java.util.HashSet<>();
                for (RT r : runtimes.values()) {
                    if (r.jvmClassName != null) usedServiceNames.add(r.jvmClassName);
                }
                Class<?> targetService = null;
                for (Class<?> svc : availableServices) {
                    if (!usedServiceNames.contains(svc.getName())) {
                        targetService = svc;
                        break;
                    }
                }
                if (targetService == null) {
                    log(id, getString(R.string.con_no_free_jvm));
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }
                rt.jvmClassName = targetService.getName();
                
                android.content.Intent jvmIntent = new android.content.Intent(KodaServerService.this, targetService);
                jvmIntent.setAction(java.util.UUID.randomUUID().toString());
                
                // bindService from the main thread, otherwise the callbacks land on the wrong one
                final boolean[] boundResult = new boolean[1];
                java.util.concurrent.CountDownLatch bindCallLatch = new java.util.concurrent.CountDownLatch(1);
                
                mainHandler.post(() -> {
                    try {
                        if (runtimes.get(id) != rt) { bindCallLatch.countDown(); return; }
                        boundResult[0] = bindService(jvmIntent, jvmConn, android.content.Context.BIND_AUTO_CREATE | android.content.Context.BIND_IMPORTANT);
                    } catch (Exception e) {
                        Log.e(TAG, "Error binding service: " + e.getMessage());
                        boundResult[0] = false;
                    }
                    bindCallLatch.countDown();
                });
                
                bindCallLatch.await(5, java.util.concurrent.TimeUnit.SECONDS);
                boolean bound = boundResult[0];
                
                if (runtimes.get(id) != rt) {
                    if (bound) unbindService(jvmConn);
                    return;
                }
                if (!bound) {
                    log(id, getString(R.string.con_bind_service_failed));
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }

                    if (bindLatch.await(30, java.util.concurrent.TimeUnit.SECONDS) && jvmSvc[0] != null) {
                    if (runtimes.get(id) != rt || starts.get(id) != attempt) {
                        try { unbindService(jvmConn); } catch (Exception ignored) {}
                        return;
                    }
                    rt.jvmService = jvmSvc[0];
                    log(id, getString(R.string.con_jvm_connected_isolated));
                    

                    
                    int result = jvmSvc[0].startJvm(libJvm.getAbsolutePath(), launchJar.getAbsolutePath(), srv.getRamMB(), mainClassName, logFile.getParent(), srv.isUltraPerformance());
                    log(id, getString(R.string.con_jvm_engine_exited, result));
                    
                    try { if (rt.dummyWriter != null) rt.dummyWriter.close(); } catch (Exception ignored) {}
                    if (rt.frpcProc != null) {
                        try { rt.frpcProc.destroyForcibly(); } catch (Exception ignored) {}
                    }
                    if (runtimes.get(id) == rt) inFifo.delete();
                    
                    // the isolated process has to die, JNI_CreateJavaVM only works once per process
                    try { jvmSvc[0].killJvm(); } catch (Exception ignored) {}
                    
                    runtimes.remove(id, rt);
                    updateNotif();
                    try { unbindService(jvmConn); } catch (Exception ignored) {}
                    
                    if (starts.get(id) != attempt) return;
                    if (installing) {
                        // the installer is a one-shot job: it exits when it is done, and that
                        // exit is never a server crash. either the server starts now or the
                        // installation did not get far enough.
                        File installedJar = findForgeServerJar(serverDir);
                        // 1.12.2 leaves a forge-<mc>-<ver>.jar in the root, 1.17+ leaves no
                        // root jar at all, only libraries/.../unix_args.txt. both mean done.
                        boolean installed = installedJar != null
                                || findForgeArgs(serverDir, srv.getType()) != null;
                        if (installed) {
                            log(id, getString(R.string.con_install_complete_reboot));
                            final File nextJar = installedJar != null ? installedJar : jar;
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                startEmbeddedJvmFlow(srv, nextJar, logFile, attempt);
                            }, 2000);
                        } else {
                            log(id, getString(R.string.con_installer_stopped_exit, result));
                            srv.crashExitCode = result;
                            srv.crashCategory = "MISSING_JAR";
                            srv.crashReason = "The Forge installer did not finish (exit code " + result + ")";
                            srv.crashFixAction = "REDOWNLOAD_JAR";
                            srv.crashFix = "Download the installer again and retry";
                            setState(srv, ServerInstance.State.CRASHED);
                        }
                        return;
                    }
                    
                    if (result == -99 || result == -98 || (jvmSvc[0] == null)) {
                        String errMsg = "Isolated JVM process crashed unexpectedly";
                        try {
                            if (jvmSvc[0] != null) errMsg = jvmSvc[0].getInitError();
                            log(id, getString(R.string.con_native_error, errMsg));
                        } catch (Exception e) {
                            log(id, getString(R.string.con_native_error_code, result));
                        }
                        srv.crashExitCode = result;
                        srv.crashCategory = "NATIVE_LIB";
                        
                        if (errMsg.contains("libjvm.so") || errMsg.contains("crashed")) {
                            srv.crashReason = "Missing Java Library (libjvm.so)";
                            srv.crashFixAction = "REDOWNLOAD_JRE";
                            srv.crashFix = "The selected Java version is incomplete or unsupported. Try re-downloading it or use another Java version.";
                        } else {
                            srv.crashReason = "Native library error (code " + result + ")";
                            srv.crashFixAction = "REDOWNLOAD_JRE";
                            srv.crashFix = "Re-download Java Runtime";
                        }
                        
                        srv.crashStackTrace = errMsg;
                        setState(srv, ServerInstance.State.CRASHED);
                    } else if (result != 0) {
                        log(id, getString(R.string.con_native_error_code, result));
                        srv.crashExitCode = result;
                        eu.kodanetwork.mchost.util.CrashAnalyzer.Result cr = eu.kodanetwork.mchost.util.CrashAnalyzer.analyze(srv, result);
                        if (cr != null) {
                            srv.crashCategory = cr.category;
                            srv.crashReason = cr.reason;
                            srv.crashFix = cr.fixDescription;
                            srv.crashFixAction = cr.fixAction;
                            srv.crashStackTrace = cr.stackTrace;
                        }
                        setState(srv, ServerInstance.State.CRASHED);
                    } else {
                        // minecraft catches a crash in its own main loop, writes a report into
                        // crash-reports/ and returns from main, so the process exit code is 0
                        // and the app used to show OFFLINE instead of the crash screen
                        File freshReport = findFreshCrashReport(serverDir);
                        if (freshReport != null) {
                            eu.kodanetwork.mchost.util.CrashAnalyzer.Result cr =
                                    eu.kodanetwork.mchost.util.CrashAnalyzer.analyze(srv, 0);
                            srv.crashExitCode = 0;
                            srv.crashCategory = cr != null && cr.isCrash ? cr.category : "MOD_CRASH";
                            srv.crashReason = cr != null && cr.reason != null
                                    ? cr.reason
                                    : "The server crashed while starting, see crash-reports/" + freshReport.getName();
                            srv.crashFix = cr != null ? cr.fixDescription : null;
                            srv.crashFixAction = cr != null ? cr.fixAction : null;
                            srv.crashStackTrace = cr != null ? cr.stackTrace : null;
                            log(id, getString(R.string.con_crash_report_found, freshReport.getName()));
                            setState(srv, ServerInstance.State.CRASHED);
                        } else {
                            setState(srv, ServerInstance.State.OFFLINE);
                        }
                    }
                } else {
                    if (starts.get(id)!=attempt) return;
                    log(id, getString(R.string.con_jvm_connect_failed));
                    setState(srv, ServerInstance.State.CRASHED);
                    runtimes.remove(id, rt);
                    updateNotif();
                }
            } catch (Exception e) {
                // a server that was stopping or already offline is NOT a crash here.
                // stopServer() kills the JVM process, and the blocking startJvm() call then
                // throws DeadObjectException, that is expected.
                if (starts.get(id)!=attempt || srv.state == ServerInstance.State.STOPPING || srv.state == ServerInstance.State.OFFLINE) {
                    log(id, getString(R.string.con_jvm_stopped_normally));
                    // leave the state alone, stopServer() already set OFFLINE
                } else if (installing) {
                    // same rule as above, just without an exit code to look at
                    File installedJar = findForgeServerJar(new File(srv.getServerDir()));
                    boolean installed = installedJar != null
                            || findForgeArgs(new File(srv.getServerDir()), srv.getType()) != null;
                    if (installed) {
                        log(id, getString(R.string.con_install_complete_reboot));
                        if (rt.frpcProc != null) {
                            try { rt.frpcProc.destroyForcibly(); } catch (Exception ignored) {}
                        }
                        runtimes.remove(id, rt);
                        updateNotif();
                        if (jvmConnRef[0] != null) {
                            try { unbindService(jvmConnRef[0]); } catch (Exception ignored) {}
                        }
                        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                            startEmbeddedJvmFlow(srv, installedJar != null ? installedJar : jar, logFile, attempt);
                        }, 2000);
                    } else {
                        log(id, getString(R.string.con_installer_stopped));
                        srv.crashExitCode = -1;
                        srv.crashCategory = "MISSING_JAR";
                        srv.crashReason = "The Forge installer did not finish";
                        srv.crashFixAction = "REDOWNLOAD_JAR";
                        srv.crashFix = "Download the installer again and retry";
                        setState(srv, ServerInstance.State.CRASHED);
                    }
                    return;
                } else {
                    log(id, getString(R.string.con_jvm_terminated, (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName())));
                    eu.kodanetwork.mchost.util.CrashAnalyzer.Result cr = eu.kodanetwork.mchost.util.CrashAnalyzer.analyze(srv, -1);
                    if (cr != null && cr.isCrash) {
                        srv.crashExitCode = -1;
                        srv.crashCategory = cr.category;
                        srv.crashReason = cr.reason;
                        srv.crashFix = cr.fixDescription;
                        srv.crashFixAction = cr.fixAction;
                        srv.crashStackTrace = cr.stackTrace;
                        setState(srv, ServerInstance.State.CRASHED);
                    } else if (e instanceof android.os.DeadObjectException) {
                        // a DeadObjectException with no crash pattern behind it is a normal stop
                        if (installing) {
                            log(id, getString(R.string.con_install_complete_reboot));
                            if (rt.frpcProc != null) {
                                try { rt.frpcProc.destroyForcibly(); } catch (Exception ignored) {}
                            }
                            runtimes.remove(id, rt);
                            updateNotif();
                            if (jvmConnRef[0] != null) {
                                try { unbindService(jvmConnRef[0]); } catch (Exception ignored) {}
                            }
                            File installedJar = findForgeServerJar(new File(srv.getServerDir()));
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                startEmbeddedJvmFlow(srv, installedJar != null ? installedJar : jar, logFile, attempt);
                            }, 2000);
                            return;
                        } else {
                            setState(srv, ServerInstance.State.OFFLINE);
                        }
                    } else {
                        setState(srv, ServerInstance.State.CRASHED);
                    }
                }
                if (rt.frpcProc != null) {
                    try { rt.frpcProc.destroyForcibly(); } catch (Exception ignored) {}
                }
                runtimes.remove(id, rt);
                updateNotif();
                if (jvmConnRef[0] != null) {
                    try { unbindService(jvmConnRef[0]); } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private void startNativeFlow(ServerInstance srv, File jar, File logFile, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        new Thread(() -> {
            String[] abis = android.os.Build.SUPPORTED_ABIS;
            boolean is64 = false;
            for (String abi : abis) {
                if (abi.equals("arm64-v8a") || abi.equals("x86_64")) { is64 = true; break; }
            }
            if (!is64) {
                log(srv.getId(), getString(R.string.con_32bit_only));
                log(srv.getId(), getString(R.string.con_32bit_use_newer));
                setState(srv, ServerInstance.State.CRASHED);
                return;
            }

            // per-server Java runtime: the explicit setting wins, otherwise it is picked
            // (Fabric gets 21 since many mods break on newer Java, everything else 25)
            int javaVersion = srv.getJavaRuntime() != 0
                    ? srv.getJavaRuntime()
                    : eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(srv);
            String javaBinPath = null;
            if (javaVersion != 25) {
                if (!eu.kodanetwork.mchost.util.RuntimeManager.isRuntimeInstalled(this, javaVersion)) {
                    log(srv.getId(), getString(R.string.con_java_downloading_mb, javaVersion));
                    eu.kodanetwork.mchost.util.RuntimeManager.Result res = eu.kodanetwork.mchost.util.RuntimeManager.ensureRuntimeSync(this, javaVersion,
                            (pct, msg) -> log(srv.getId(), getString(R.string.con_java_progress, javaVersion, pct, msg)));
                    if (res.success) {
                        javaBinPath = eu.kodanetwork.mchost.util.RuntimeManager.getJavaBin(this, javaVersion);
                    } else {
                        log(srv.getId(), getString(R.string.con_java_download_error, res.failReason));
                    }
                } else {
                    javaBinPath = eu.kodanetwork.mchost.util.RuntimeManager.getJavaBin(this, javaVersion);
                }
            }
            if (javaBinPath != null) {
                log(srv.getId(), getString(R.string.con_java_runtime_active, javaVersion, javaBinPath));
            } else {
                if (javaVersion != 25) {
                    log(srv.getId(), getString(R.string.con_java_unavailable_fallback, javaVersion));
                }
                javaBinPath = eu.kodanetwork.mchost.util.JavaFinder.find(this, 25);
            }
            if (javaBinPath == null) {
                log(srv.getId(), getString(R.string.con_java_env_failed));
                setState(srv, ServerInstance.State.CRASHED);
                return;
            }
            
            File javaBin = new File(javaBinPath);
            File usrDir = javaBin.getParentFile().getParentFile(); // native_root/usr
            
            log(srv.getId(), getString(R.string.con_native_flow_java_binary, javaBin.exists(), javaBin.canExecute()));
            log(srv.getId(), getString(R.string.con_native_flow_jar, jar.getAbsolutePath(), jar.exists(), jar.length()));
            log(srv.getId(), getString(R.string.con_native_flow_server_dir, srv.getServerDir()));
            try {
                String id = srv.getId(); 
                File dir = new File(srv.getServerDir());
                String inFifo = new File(dir, "in.fifo").getAbsolutePath();

                // a custom script from the settings tab wins, so the user can change or
                // repair the launch command without the next start overwriting it
                File customSh = new File(dir, "start_custom.sh");
                boolean useCustomScript = customSh.isFile() && customSh.length() > 0;
                File startSh = useCustomScript ? customSh : new File(dir, "start_native.sh");
                if (useCustomScript) log(id, "Using the custom run script");
                String dp = dir.getAbsolutePath();
                
                // pull libc++_shared.so out of the assets when it is missing
                File libCxx = new File(usrDir, "lib/libc++_shared.so");
                File libCxxBin = new File(usrDir, "bin/libc++_shared.so");
                log(srv.getId(), getString(R.string.con_native_libcxx_check, libCxx.exists(), libCxxBin.exists()));
                if (!libCxx.exists() || !libCxxBin.exists()) {
                    try {
                        log(srv.getId(), getString(R.string.con_libcxx_extracting));
                        java.io.InputStream is = getAssets().open("libc++_shared.so");
                        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = is.read(buffer)) != -1) {
                            baos.write(buffer, 0, read);
                        }
                        is.close();
                        byte[] data = baos.toByteArray();
                        
                        libCxx.getParentFile().mkdirs();
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(libCxx);
                        fos.write(data); fos.flush(); fos.close();
                        
                        libCxxBin.getParentFile().mkdirs();
                        java.io.FileOutputStream fos2 = new java.io.FileOutputStream(libCxxBin);
                        fos2.write(data); fos2.flush(); fos2.close();
                        
                        log(srv.getId(), getString(R.string.con_libcxx_extracted));
                    } catch (Exception e) {
                        log(srv.getId(), getString(R.string.con_libcxx_extract_failed, e.getMessage()));
                    }
                }
                
                String ldPath = usrDir.getAbsolutePath() + "/lib:" + usrDir.getAbsolutePath() + "/bin:" + usrDir.getAbsolutePath() + "/lib/server:" + getApplicationInfo().nativeLibraryDir + ":/system/lib64:/system/lib:/vendor/lib64";
                String javaHome = usrDir.getAbsolutePath();
                String pathEnv = usrDir.getAbsolutePath() + "/bin:$PATH";
                
                String script = "#!/system/bin/sh\n" +
                    "exec > server.log 2>&1\n" + 
                    "export LD_LIBRARY_PATH=\"" + ldPath + "\"\n" +
                    "export PATH=\"" + pathEnv + "\"\n" +
                    "export HOME=\"" + dp + "\"\n" +
                    "export JAVA_HOME=\"" + javaHome + "\"\n" +
                    "export PATH=\"$JAVA_HOME/bin:$PATH\"\n" +
                    "cd \"" + dp + "\"\n" +
                    "mkdir -p tmp\n" +
                    "rm -f " + inFifo + "\n" +
                    "mkfifo " + inFifo + "\n";
                    
                String aikarNative = "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=100 -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 -XX:G1RSetUpdatingPauseTimePercent=5 -XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 -Dusing.aikars.flags=https://mcflags.emc.gs -Daikars.new.flags=true";
                String netherNetArgs = netherNetJvmArgs(srv, id);
                String baseCmd = javaBin.getAbsolutePath() + 
                    " -Djava.awt.headless=true -Djava.io.tmpdir=\"" + dp + "/tmp\" -DPaper.IgnoreJavaVersion=true -Dfml.queryResult=confirm " + RamBudget.heapArgs(srv) + " " + KodaDashRuntime.options(srv, false) + aikarNative + " " +
                    "-Dorg.jline.terminal.dumb.color=true -Dpaper.console.color=true " + netherNetArgs;
                    
                if (srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE) {
                    script += "if [ ! -f \"run.sh\" ] && ! ls *forge-*.jar 1> /dev/null 2>&1; then\n" +
                              "  echo \"Running Installer...\"\n" +
                              "  " + javaBin.getAbsolutePath() + " -Djava.awt.headless=true -jar \"" + jar.getAbsolutePath() + "\" --installServer\n" +
                              "fi\n" +
                              "if [ -f \"run.sh\" ]; then\n" +
                              "  echo \"-Djava.awt.headless=true -Djava.io.tmpdir=" + dp + "/tmp -Dfml.queryResult=confirm -Dorg.jline.terminal.dumb.color=true " + RamBudget.heapArgs(srv) + " " + KodaDashRuntime.options(srv, false) + aikarNative + " " + netherNetArgs + "\" > user_jvm_args.txt\n" +
                              "  tail -f " + inFifo + " | sh -c 'echo $$ > server.pid; exec sh run.sh nogui' &\n" +
                              "  wait\n" +
                              "else\n" +
                              "  export REAL_JAR=$(ls *forge-*.jar 2>/dev/null | grep -v installer | head -n 1)\n" +
                              "  if [ -z \"$REAL_JAR\" ]; then export REAL_JAR=\"" + jar.getAbsolutePath() + "\"; fi\n" +
                              "  tail -f " + inFifo + " | sh -c 'echo $$ > server.pid; exec " + baseCmd + "-jar \"$REAL_JAR\" nogui' &\n" +
                              "  wait\n" +
                              "fi\n";
                } else if (srv.getType() == ServerInstance.Type.PAPER
                        || srv.getType() == ServerInstance.Type.PURPUR
                        || srv.getType() == ServerInstance.Type.FOLIA) {
                    script += "tail -f " + inFifo + " | sh -c 'echo $$ > server.pid; exec " + baseCmd + "-jar \"" + jar.getAbsolutePath() + "\" nogui --add-plugin=.sys/koda_core.jar' &\nwait\n";
                } else {
                    script += "tail -f " + inFifo + " | sh -c 'echo $$ > server.pid; exec " + baseCmd + "-jar \"" + jar.getAbsolutePath() + "\" nogui' &\nwait\n";
                }
                
                if (!useCustomScript) {
                    write(startSh, script);
                }
                startSh.setExecutable(true, false);
                
                log(id, getString(R.string.con_native_script, startSh.getAbsolutePath()));
                
                boolean isRooted = new File("/system/xbin/su").exists() || new File("/system/bin/su").exists() || new File("/sbin/su").exists();
                ProcessBuilder pb;
                if (isRooted) {
                    pb = new ProcessBuilder("su", "-c", "sh " + startSh.getAbsolutePath());
                } else {
                    pb = new ProcessBuilder("/system/bin/sh", startSh.getAbsolutePath());
                }
                pb.directory(dir);
                if (useCustomScript && (srv.isKodadashSupport() || srv.isUltraPerformance())) {
                    // Preserve custom script contents and any explicit JVM overrides.
                    String inherited = pb.environment().getOrDefault("JAVA_TOOL_OPTIONS", "");
                    String heap = srv.isUltraPerformance() ? RamBudget.heapArgs(srv) : "";
                    pb.environment().put("JAVA_TOOL_OPTIONS",
                            (inherited + " " + KodaDashRuntime.options(srv, false) + heap).trim());
                }

                log(id, getString(R.string.con_native_deployment));
                if (starts.get(id) != attempt) return;
                Process p = pb.start();
                
                RT rt = new RT(); 
                rt.proc = p; 
                rt.fifoPath = inFifo;
                rt.isNative = true;
                if (!registerRuntime(id, attempt, rt)) return;
                updateNotif();
                
                log(id, getString(R.string.con_process_started));
                
                startNativeTunnel(id, srv, dir, rt);
                startBoreMonitor(id, srv, dir);
                startPeriodicTasks(id, srv);
                
                startLogMonitor(id, srv, logFile); 
                
                int exitCode = p.waitFor();
                log(id, getString(R.string.con_native_process_terminated, exitCode));
                if (exitCode != 0) {
                    log(id, getString(R.string.con_nonzero_exit));
                }
                if (rt.frpcProc != null) {
                    try { rt.frpcProc.destroyForcibly(); } catch (Exception ignored) {}
                }
                runtimes.remove(id, rt);
                updateNotif();
                if (starts.get(id)!=attempt) return;
                if (srv.state != ServerInstance.State.STOPPING && srv.state != ServerInstance.State.OFFLINE) {
                    if (exitCode != 0) {
                        srv.crashExitCode = exitCode;
                        eu.kodanetwork.mchost.util.CrashAnalyzer.Result cr = eu.kodanetwork.mchost.util.CrashAnalyzer.analyze(srv, exitCode);
                        if (cr != null) {
                            srv.crashCategory = cr.category;
                            srv.crashReason = cr.reason;
                            srv.crashFix = cr.fixDescription;
                            srv.crashFixAction = cr.fixAction;
                            srv.crashStackTrace = cr.stackTrace;
                        }
                        setState(srv, ServerInstance.State.CRASHED);
                    } else {
                        setState(srv, ServerInstance.State.OFFLINE);
                    }
                }
            } catch (Exception e) { 
                if (starts.get(srv.getId())!=attempt) return;
                log(srv.getId(), getString(R.string.con_native_error, e.getClass().getSimpleName() + ": " + e.getMessage())); 
                if (e.getCause() != null) {
                    log(srv.getId(), getString(R.string.con_caused_by, e.getCause().getMessage()));
                }
                setState(srv, ServerInstance.State.CRASHED); 
            }
        });
    }

    private void startNativeTunnel(String id, ServerInstance srv, File dir, RT rt) {
        if (srv.localTest) return;
        if (!hasInternet() || !new File(dir, ".frpc.toml").isFile()) return;
        String frpcPath = new File(getApplicationInfo().nativeLibraryDir, "libfrpc.so").getAbsolutePath();
        File frpcBin = new File(frpcPath);
        if (frpcBin.exists()) {
            try {
                ProcessBuilder pb = new ProcessBuilder(frpcPath, "-c", new File(dir, ".frpc.toml").getAbsolutePath());
                pb.directory(dir);
                pb.redirectErrorStream(true);
                synchronized (runtimes) {
                    if (runtimes.get(id) != rt || !starts.containsKey(id)) return;
                    rt.frpcProc = pb.start();
                }
                rt.lastTunnelStart = System.currentTimeMillis();
                // the config carries the tunnel token, so it gets dropped as soon as frpc has
                // read it. a fixed 1 s delay was a race on busy starts: the file could be gone
                // before frpc opened it and the tunnel stayed dead without anyone noticing
                final File frpcConfig = new File(dir, ".frpc.toml");
                final java.util.concurrent.atomic.AtomicBoolean configGone =
                        new java.util.concurrent.atomic.AtomicBoolean(false);
                final Runnable dropConfig = () -> {
                    if (configGone.compareAndSet(false, true) && frpcConfig.exists()) {
                        frpcConfig.delete();
                        Log.d(TAG, "Ghost-File: deleted .frpc.toml for " + srv.getId());
                    }
                };
                // tunnel log -> console: disconnect causes become visible with timestamps
                Thread frpcReader = new Thread(() -> {
                        String reason = "";
                    try (java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(rt.frpcProc.getInputStream()))) {
                        String line;
                        java.text.SimpleDateFormat ts = new java.text.SimpleDateFormat("HH:mm:ss");
                        boolean devMode = eu.kodanetwork.mchost.App.getPrefs(KodaServerService.this)
                                .getBoolean("dev_mode_unlocked", false);
                        String lastLine = "";
                        while ((line = br.readLine()) != null) {
                            final String l = line;
                            if (!l.trim().isEmpty()) { lastLine = l; dropConfig.run(); }
                            // the server token got rotated, so drop the cache. the next start
                            // fetches the new one automatically
                            if (l.contains("token") && (l.contains("doesn't match") || l.contains("mismatch"))) {
                                cachedFrpcToken = null;
                                Log.w(TAG, "Tunnel-Token ungueltig (rotiert?) - Cache geleert");
                            }
                            if (devMode) {
                                mainHandler.post(() -> log(id, getString(R.string.con_tunnel_log, ts.format(new java.util.Date()), l)));
                            }
                        }
                        reason = lastLine.length() > 160 ? lastLine.substring(0, 160) + "..." : lastLine;
                    } catch (Exception ignored) {}
                    String reasonTxt = reason.isEmpty() ? getString(R.string.con_tunnel_reason_unknown)
                            : reason.replaceAll("\\u001B\\[[;\\d]*[ -/]*[@-~]", "");
                    mainHandler.post(() -> log(id, getString(R.string.con_tunnel_crash, new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()), reasonTxt)));
                });
                frpcReader.setDaemon(true);
                frpcReader.start();
                
                // root protection: drop the config from disk once frpc has read it
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(dropConfig, 30000);
            } catch (Exception e) {
                Log.e(TAG, "Failed to start native tunnel", e);
            }
        } else {
            log(id, getString(R.string.con_frpc_missing, frpcPath));
        }
    }

    private void startTermuxFlow(ServerInstance srv, File jar, File logFile, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        String id = srv.getId();
        File dir = new File(srv.getServerDir());
        String inFifo = "/data/data/com.termux/files/home/in_" + id.substring(0, 8) + ".fifo";
        
        File nativeFrpc = new File(getApplicationInfo().nativeLibraryDir, "libfrpc.so");
        File termuxFrpc = new File(dir, ".frpc");
        if (nativeFrpc.exists()) {
            try {
                java.nio.file.Files.copy(nativeFrpc.toPath(), termuxFrpc.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                termuxFrpc.setExecutable(true, false);
            } catch (IOException ignored) {}
        }
        
        RT rt = new RT();
        rt.fifoPath = inFifo;
        if (!registerRuntime(id, attempt, rt)) return;
        updateNotif();
        
        String dp = dir.getAbsolutePath();
        File startSh = new File(dir, "start.sh");
        
        String script = "#!/data/data/com.termux/files/usr/bin/bash\n" +
            "export PATH=/data/data/com.termux/files/usr/bin:$PATH\n" +
            "cd \"" + dp + "\"\n" +
            "fuser -k " + srv.getPort() + "/tcp || true\n" +
            "if [ -f frpc.pid ]; then kill -9 $(cat frpc.pid) || true; rm -f frpc.pid; fi\n" +
            "if [ -f .frpc.toml ]; then\n" +
            "nohup ./.frpc -c .frpc.toml > bore.log 2>&1 & echo $! > frpc.pid\n" +
            "(sleep 1 && rm -f .frpc.toml) &\nfi\n" +
            "rm -f world/session.lock\n" +
            "rm -f " + inFifo + "\n" +
            "mkfifo " + inFifo + "\n";
            
        String aikar = "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 -XX:G1RSetUpdatingPauseTimePercent=5 -XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 -Dusing.aikars.flags=https://mcflags.emc.gs -Daikars.new.flags=true";
        String extraArgs = "";
        if (srv.getType() == ServerInstance.Type.FABRIC) {
            extraArgs = "-Djna.nosys=true -Djna.nounpack=true -Dterminal.jline=false -Dterminal.ansi=true ";
        }
        String launch = "-jar \"" + jar.getAbsolutePath() + "\"";
        if (srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE) {
            File argsFile = findForgeArgs(dir, srv.getType());
            if (argsFile != null) launch = "@\"" + argsFile.getAbsolutePath() + "\"";
        }
        script += "tail -f " + inFifo + " | java " + extraArgs + "-Dfml.queryResult=confirm -DPaper.IgnoreJavaVersion=true -Dkoda.dir=\"" + dp + "\" " + RamBudget.heapArgs(srv) + " " + KodaDashRuntime.options(srv, false) + aikar + " " + launch + " nogui > server.log 2>&1 &\n";
        script += "echo $! > server.pid\n";
        script += "wait $!\n";
            
        try {
            write(startSh, script);
            startSh.setExecutable(true, false);
        } catch (IOException e) {
            log(id, getString(R.string.con_start_script_failed));
            setState(srv, ServerInstance.State.CRASHED);
            return;
        }

        if (starts.get(id)!=attempt || runtimes.get(id)!=rt) return;
        if (eu.kodanetwork.mchost.integration.TermuxBridge.runBashCommand(this, "bash \"" + startSh.getAbsolutePath() + "\"", true)) {
            updateNotif();
            startBoreMonitor(id, srv, dir);
            startLogMonitor(id, srv, new File(dir, "server.log"));
            startPeriodicTasks(id, srv);
        } else {
            log(id, getString(R.string.con_termux_bridge_error));
            setState(srv, ServerInstance.State.CRASHED);
        }
    }

    private void startPeriodicTasks(String id, ServerInstance srv) {
        RT owner=runtimes.get(id);
        if (owner==null) return;
        if (srv.isUltraPerformance()) {
            syncUltraBoost(id, srv);
            // Once the launcher has spawned the actual Minecraft tick thread.
            mainHandler.postDelayed(() -> {
                if (runtimes.containsKey(id)) exec.submit(() -> syncUltraBoost(id, srv));
            }, 2500);
        }
        exec.submit(() -> {
            while (runtimes.get(id)==owner) {
                sleep(10000);
                if (runtimes.get(id)!=owner) return;
                updateStatsLocally(id, srv);
                ensureTunnelAlive(id, srv);
                if (srv.isUltraPerformance() || boosts.containsKey(id)) syncUltraBoost(id, srv);
            }
        });
        // RAM and TPS are the numbers the cards animate; polling them every 2 s keeps
        // the memory line alive instead of stepping once every ten seconds
        exec.submit(() -> {
            while (runtimes.get(id)==owner) {
                sleep(2000);
                if (runtimes.get(id)!=owner) return;
                updateRamUsage(id, srv);
            }
        });
    }

    /** pid of a running server: the isolated JVM process or the native child process. */
    private int runningServerPid(String id) {
        RT rt = runtimes.get(id);
        if (rt == null) return -1;
        if (rt.jvmService != null) {
            try {
                int pid = rt.jvmService.getPid();
                if (pid > 0) return pid;
            } catch (Exception ignored) {
            }
        }
        if (rt.proc != null) {
            try {
                return getPid(rt.proc);
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    /** Never narrow the set of CPUs available for parallel chunk generation and GC. */
    private synchronized void syncUltraBoost(String id, ServerInstance srv) {
        if (srv != null && srv.isUltraPerformance() && runtimes.containsKey(id)) {
            int pid = runningServerPid(id);
            if (pid > 0) boosts.computeIfAbsent(id, key -> new PerformanceBoost()).apply(pid);
        } else {
            PerformanceBoost old = boosts.remove(id);
            if (old != null) old.restore();
        }
        syncUltraWifiLock();
    }

    private void cleanupBoosts() {
        for (String id : boosts.keySet()) {
            if (!runtimes.containsKey(id)) {
                PerformanceBoost old = boosts.remove(id);
                if (old != null) old.restore();
            }
        }
    }

    private synchronized void syncUltraWifiLock() {
        boolean want = false;
        for (ServerInstance s : ServerRepo.get(this).all()) {
            if (s.isUltraPerformance() && runtimes.containsKey(s.getId())) {
                want = true;
                break;
            }
        }
        try {
            if (want) {
                if (wifiLock == null) {
                    android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                            getApplicationContext().getSystemService(WIFI_SERVICE);
                    if (wm != null) {
                        wifiLock = wm.createWifiLock(
                                android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                                "KodaNetwork:UltraWifi");
                        wifiLock.setReferenceCounted(false);
                    }
                }
                if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
            } else if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Throwable error) {
            Log.d(TAG, "Wi-Fi high performance lock unavailable: " + error.getMessage());
        }
    }

    /** why a server may not start because of Ultra Performance Mode, null when it may. */
    private String ultraStartBlockReason(ServerInstance target) {
        ServerInstance ultraRunning = null;
        boolean otherRunning = false;
        for (ServerInstance other : ServerRepo.get(this).all()) {
            if (other.getId().equals(target.getId())) continue;
            boolean running = RamBudget.occupiesDevice(other) || runtimes.containsKey(other.getId());
            if (!running) continue;
            if (other.isUltraPerformance()) ultraRunning = other;
            otherRunning = true;
        }
        if (ultraRunning != null) {
            return getString(R.string.praetor_ultra_busy, ultraRunning.getName());
        }
        if (target.isUltraPerformance() && otherRunning) {
            return getString(R.string.praetor_ultra_needs_all);
        }
        return null;
    }

    /**
     * the tunnel is a separate process and dies on its own sometimes: the phone kills it
     * under memory pressure, a reconnect gives up, or an older build removed it while
     * shutting another server down. a server that still shows ONLINE with a dead tunnel
     * has a join address that leads nowhere, so the tunnel is brought back here instead
     * of waiting for a manual restart.
     */
    private void ensureTunnelAlive(String id, ServerInstance srv) {
        if (srv.localTest) return;
        if (srv.isDatabase() || srv.banned || srv.state != ServerInstance.State.ONLINE || !hasInternet()) return;
        if (eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("is_banned_user", false)) return;
        RT rt = runtimes.get(id);
        if (rt == null) return;
        synchronized (rt) {
            if (rt.frpcProc != null && rt.frpcProc.isAlive()) return;
            long now = System.currentTimeMillis();
            if (now - rt.lastTunnelStart < 30000L) return;
            rt.lastTunnelStart = now;
        }
        File dir = new File(srv.getServerDir());
        try {
            writeFrpcConfig(srv, dir);
            if (runtimes.get(id) != rt || srv.state != ServerInstance.State.ONLINE) return;
            log(id, getString(R.string.con_tunnel_reconnect));
            startNativeTunnel(id, srv, dir, rt);
        } catch (Exception e) {
            Log.w(TAG, "Tunnel restart failed for " + srv.getSubdomain() + ": " + e.getMessage());
        }
    }

    private void updateRamUsage(String id, ServerInstance srv) {
        RT rt = runtimes.get(id);
        if (rt == null || srv.state != ServerInstance.State.ONLINE) {
            srv.ramUsageMB = 0;
            srv.currentTps = 20.0f;
            srv.ramMeasured = false;
            srv.lastTpsSampleAt = 0L;
            return;
        }

        try {
            if (KodaDashRuntime.importSettings(srv)) ServerRepo.get(this).update(srv);
        } catch (IOException | IllegalArgumentException e) {
            Log.w(TAG, "Cannot read dashboard settings");
        }
        srv.ramMeasured = false;
        srv.ramUsageMB = 0;
        // The isolated process belongs to this app. PSS is useful when JVM stats are unavailable.
        try {
            int pid = -1;
            if (rt.jvmService != null) pid = rt.jvmService.getPid();
            else if (srv.isUseNative()) {
                File pidFile = new File(srv.getServerDir(), "server.pid");
                if (pidFile.isFile() && pidFile.length() <= 16)
                    pid = Integer.parseInt(new String(java.nio.file.Files.readAllBytes(pidFile.toPath())).trim());
            }
            if (pid > 0) {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    android.os.Debug.MemoryInfo[] info = am.getProcessMemoryInfo(new int[]{pid});
                    if (info != null && info.length > 0 && info[0].getTotalPss() > 0) {
                        srv.ramUsageMB = info[0].getTotalPss() / 1024;
                        srv.ramMeasured = true;
                    }
                }
            }
        } catch (Exception unavailable) { /* process exited or Android restricted sampling */ }
        // Prefer live JVM stats for all dashboard implementations. Only Bukkit has a TPS command.
        if (!readTpsFromKodadash(srv) && (srv.getType() == ServerInstance.Type.PAPER
                || srv.getType() == ServerInstance.Type.PURPUR || srv.getType() == ServerInstance.Type.FOLIA)) {
            long now = System.currentTimeMillis();
            if (now - srv.lastTpsCommand > 60000L) {
                srv.lastTpsCommand = now;
                sendCmd(id, "tps");
            }
        }
    }

    private int getPid(Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            int res = f.getInt(p);
            f.setAccessible(false);
            return res;
        } catch (Exception ignored) {}
        return -1;
    }

    public void stopServer(ServerInstance srv, boolean force) {
        String id = srv.getId();
        synchronized (runtimes) {
            starts.remove(id);
            srv.health.restartAt=0;
            setState(srv, ServerInstance.State.STOPPING);
        }

        if (!force && runtimes.containsKey(id) && srv.health.reachedOnline) {
            sendCmd(id, "stop");
            for (int i = 0; i < 120; i++) {
                sleep(500);
                if (!runtimes.containsKey(id)) break;
            }
        }
        
        // only this server's port is touched here: a global "pkill -f .frpc" killed
        // the tunnels of every OTHER running server as well, their join addresses
        // stayed dead until someone restarted them
        String killCmd = "if [ -f '" + srv.getServerDir() + "/server.pid' ]; then kill -9 `cat '" + srv.getServerDir() + "/server.pid'` || true; fi; if [ -f '" + srv.getServerDir() + "/frpc.pid' ]; then kill -9 `cat '" + srv.getServerDir() + "/frpc.pid'` || true; fi; fuser -k -9 " + srv.getPort() + "/tcp || true";
        RT rt = runtimes.get(id);
        
        if (rt != null && rt.frpcProc != null) {
            try { rt.frpcProc.destroyForcibly(); } catch (Exception ignored) {}
        }

        if (rt != null && rt.process != null) {
            rt.process.destroyForcibly();
            runtimes.remove(id,rt);
        } else if (rt != null && rt.proc != null) {
            if (rt.proc != null) rt.proc.destroyForcibly();
            try { Runtime.getRuntime().exec(new String[]{"sh", "-c", killCmd}); } catch (Exception ignored) {}
            runtimes.remove(id);
        } else if (rt != null && rt.fifoPath != null && rt.fifoPath.contains("com.termux")) {
            eu.kodanetwork.mchost.integration.TermuxBridge.runBashCommand(this, killCmd, true);
            runtimes.remove(id);
        } else {
            if ((force || !srv.health.reachedOnline) && rt != null && rt.jvmService != null) {
                try {
                    log(id, getString(R.string.con_force_kill_jvm));
                    rt.jvmService.killJvm();
                } catch (Exception e) {}
                runtimes.remove(id);
            } else if (runtimes.containsKey(id)) {
                log(id, getString(R.string.con_jvm_exit_timeout));
                if (rt != null && rt.jvmService != null) {
                    try { rt.jvmService.killJvm(); } catch (Exception e) {}
                }
                runtimes.remove(id);
            }
        }
        
        setState(srv, ServerInstance.State.OFFLINE);

        // backup after a regular stop. forced stops (overload, crash) skip it on purpose
        if (!force && srv.health.reachedOnline) {
            maybeBackupOnStop(srv);
        }
    }

    /**
     * makes a backup after the stop, when the owner picked "when the server stops".
     * runs on the service thread, so the UI is never blocked.
     */
    private void maybeBackupOnStop(ServerInstance srv) {
        try {
            if (!"on_stop".equals(srv.getBackupMode())) return;
            if (eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("infra_overload", false)) return;
            log(srv.getId(), getString(R.string.con_backup_creating));
            java.io.File file = eu.kodanetwork.mchost.util.BackupManager.createBackup(this, srv, "stop");
            if (file == null) {
                log(srv.getId(), getString(R.string.con_backup_failed));
                return;
            }
            eu.kodanetwork.mchost.util.BackupManager.rotate(this, srv.getId(), srv.getBackupKeep());
            srv.setLastBackupAt(System.currentTimeMillis());
            eu.kodanetwork.mchost.model.ServerRepo.get(this).update(srv);
            log(srv.getId(), getString(R.string.con_backup_saved, file.getName(), eu.kodanetwork.mchost.util.BackupManager.humanSize(file.length())));
        } catch (Exception e) {
            android.util.Log.w("KodaBackup", "Backup after stop failed: " + e.getMessage());
        }
    }

    /**
     * hourly maintenance: the daily backups, plus a warning when the phone gets hot
     * or the battery runs low while a server is hosting.
     */
    private void backupMaintenanceTick() {
        try {
            for (ServerInstance srv : eu.kodanetwork.mchost.model.ServerRepo.get(this).all()) {
                if (srv.state != ServerInstance.State.ONLINE) continue;
                if ("daily".equals(srv.getBackupMode())) {
                    long last = srv.getLastBackupAt();
                    if (System.currentTimeMillis() - last >= 24L * 60L * 60L * 1000L) {
                        log(srv.getId(), getString(R.string.con_backup_daily_start));
                        sendCmd(srv.getId(), "save-all");
                        sleep(8000);
                        java.io.File file = eu.kodanetwork.mchost.util.BackupManager.createBackup(this, srv, "daily");
                        if (file != null) {
                            eu.kodanetwork.mchost.util.BackupManager.rotate(this, srv.getId(), srv.getBackupKeep());
                            srv.setLastBackupAt(System.currentTimeMillis());
                            eu.kodanetwork.mchost.model.ServerRepo.get(this).update(srv);
                            log(srv.getId(), getString(R.string.con_backup_daily_saved, file.getName()));
                        }
                    }
                }
                notifyDeviceWarnings(srv);
            }
        } catch (Exception e) {
            android.util.Log.w("KodaBackup", "Maintenance tick failed: " + e.getMessage());
        }
    }

    /**
     * warns the owner (and the players in chat) when the phone is hot or the battery low.
     * this was one of the most common support cases over on the competitor: servers
     * dying because Android throttled a hot device.
     */
    private void notifyDeviceWarnings(ServerInstance srv) {
        try {
            android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
            if (!prefs.getBoolean("notify_device_warnings", true)) return;

            android.content.IntentFilter batteryFilter = new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED);
            android.content.Intent battery = registerReceiver(null, batteryFilter);
            if (battery != null) {
                int level = battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                int status = battery.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
                boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                        || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
                int percent = scale > 0 ? (int) (level * 100f / scale) : -1;
                if (!charging && percent >= 0 && percent <= 20) {
                    long now = System.currentTimeMillis();
                    if (now - lastBatteryWarning > 60L * 60L * 1000L) {
                        lastBatteryWarning = now;
                        showCareNotification("Battery low (" + percent + "%)",
                                srv.getName() + " is still hosting. Charge the phone or stop the server.");
                        sendCmd(srv.getId(), "say [Koda] Phone battery at " + percent + "% - the server may shut down soon.");
                    }
                }
            }

            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            // getCurrentThermalStatus is android 10+, an unguarded call would NoSuchMethodError on older devices
            if (pm != null && android.os.Build.VERSION.SDK_INT >= 29 && pm.getCurrentThermalStatus() >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
                long now = System.currentTimeMillis();
                if (now - lastThermalWarning > 60L * 60L * 1000L) {
                    lastThermalWarning = now;
                    showCareNotification("Phone is getting hot",
                            srv.getName() + " is hosting while the device throttles. Reduce the load or take the phone out of its case.");
                    sendCmd(srv.getId(), "say [Koda] Phone is getting hot - expect lag until it cools down.");
                }
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * runs Chunky once for every server whose owner asked for pre-generation.
     *
     * pre-generating the spawn area kills the biggest source of lag on a phone hosted
     * server: every player walking into ungenerated terrain makes the CPU build chunks
     * mid-play. the job starts 60 seconds after the server came online, once per server.
     */
    /** per server: when the next chunky install attempt may run after a failure. */
    private final java.util.Map<String, Long> pregenerationNextTry = new java.util.concurrent.ConcurrentHashMap<>();

    private void maybeStartPregeneration(ServerInstance srv) {
        try {
            if (!srv.isPregenerate() || srv.isPregenerateDone()) return;
            String state = srv.state == ServerInstance.State.ONLINE ? "online" : "offline";
            if (!"online".equals(state)) {
                onlineSince.remove(srv.getId());
                return;
            }
            long since = onlineSince.computeIfAbsent(srv.getId(), k -> System.currentTimeMillis());
            // chunky is installed before the boot, so it only needs a moment for the
            // world to be loaded before the task can start
            if (System.currentTimeMillis() - since < 20000L) return;
            if (!pregenerationStarted.add(srv.getId())) return;
            Long retryAt = pregenerationNextTry.get(srv.getId());
            if (retryAt != null) {
                if (System.currentTimeMillis() < retryAt) {
                    pregenerationStarted.remove(srv.getId());
                    return;
                }
                pregenerationNextTry.remove(srv.getId());
            }

            int radius = eu.kodanetwork.mchost.App.getPrefs(this).getInt("pregenerate_radius", 1000);

            // chunky ships as a plugin for the bukkit family and as a mod for fabric/forge, so
            // look in both folders before downloading anything
            boolean installed = hasChunky(new java.io.File(srv.getServerDir(), "plugins"))
                    || hasChunky(new java.io.File(srv.getServerDir(), "mods"));
            if (!installed) {
                log(srv.getId(), getString(R.string.con_pregen_installing_chunky, srv.getType().name()));
                java.io.File downloaded = eu.kodanetwork.mchost.util.ModrinthHelper.autoDownloadSync("chunky", srv);
                if (downloaded == null) {
                    // do not mark it done: a flaky download or a missing build must be retried,
                    // otherwise the feature looks dead after the first failure
                    log(srv.getId(), getString(R.string.con_chunky_install_retry));
                    pregenerationStarted.remove(srv.getId());
                    pregenerationNextTry.put(srv.getId(), System.currentTimeMillis() + 5 * 60_000L);
                    return;
                }
                log(srv.getId(), getString(R.string.con_chunky_installed, downloaded.getName()));
            }

            log(srv.getId(), getString(R.string.con_pregen_started, radius));
            sendCmd(srv.getId(), "chunky radius " + radius);
            sleep(1000);
            sendCmd(srv.getId(), "chunky start");
            sendCmd(srv.getId(), "say [Koda] Pre-generating the world in the background - small lag is normal.");

            srv.setPregenerateDone(true);
            eu.kodanetwork.mchost.model.ServerRepo.get(this).update(srv);
        } catch (Exception e) {
            android.util.Log.w("KodaChunky", "Pre-generation failed: " + e.getMessage());
        }
    }

    /**
     * true once the service handed the pre-generation over to chunky for this server.
     * the live screen only trusts progress numbers after this turned true, otherwise a
     * stray 100% during the boot looks like a finished job.
     */
    public boolean isPregenerationStarted(String id) {
        return id != null && pregenerationStarted.contains(id);
    }

    /**
     * drops the right KodaTransfer build into mods/ for fabric, forge or neoforge.
     *
     * the mods are compiled against one minecraft line each, so this only installs where
     * a build exists and says so in the log when it does not. nothing here for paper and
     * friends, they get the bukkit plugin a few lines further down.
     */
    private void installTransferMod(ServerInstance srv) {
        String asset = null;
        String version = srv.getVersion() == null ? "" : srv.getVersion();
        switch (srv.getType()) {
            case FABRIC:
                // KodaTransfer requires Fabric API. A bare loader can run portable KodaDash without it.
                if (version.startsWith("1.21") && KodaDashRuntime.hasFabricApi(new File(srv.getServerDir(), "mods")))
                    asset = "koda_transfer_fabric.jar";
                break;
            case NEOFORGE:
                if (version.startsWith("1.21")) asset = "koda_transfer_neoforge.jar";
                break;
            case FORGE:
                if ("1.20.1".equals(version)) asset = "koda_transfer_forge.jar";
                break;
            default:
                return;
        }
        File modsDir = new File(srv.getServerDir(), "mods");
        modsDir.mkdirs();
        File target = new File(modsDir, "koda_transfer.jar");
        if (asset == null) {
            if (target.isFile()) {
                try (java.util.zip.ZipFile jar = new java.util.zip.ZipFile(target)) {
                    // Only retire a previously installed KodaTransfer build.
                    if (jar.stream().anyMatch(e -> e.getName().endsWith("/KodaTransferFabric.class")
                            || e.getName().endsWith("/KodaTransferNeoForge.class")
                            || e.getName().endsWith("/KodaTransferForge.class"))) target.delete();
                } catch (IOException ignored) {}
            }
            log(srv.getId(), getString(R.string.con_transfer_no_build, srv.getType().name(), version));
            return;
        }
        try (InputStream is = getAssets().open(asset);
             java.io.FileOutputStream os = new java.io.FileOutputStream(target)) {
            byte[] b = new byte[8192];
            int r;
            while ((r = is.read(b)) != -1) os.write(b, 0, r);
            log(srv.getId(), getString(R.string.con_transfer_mod_installed, srv.getType().name(), version));
        } catch (Exception e) {
            Log.e(TAG, "Failed to extract " + asset, e);
        }
    }

    /** true when a chunky jar sits in that folder. */
    private boolean hasChunky(java.io.File dir) {
        java.io.File[] files = dir.listFiles();
        if (files == null) return false;
        for (java.io.File f : files) {
            if (f.getName().toLowerCase().startsWith("chunky")) return true;
        }
        return false;
    }

    /**
     * runs the schedules the owner created in the app.
     *
     * restarts and stops warn the players five minutes and one minute ahead, "only when
     * empty" jobs wait instead of interrupting. the list is mirrored into the server
     * folder for the dashboard.
     */
    private void automationTick() {
        try {
            for (ServerInstance srv : eu.kodanetwork.mchost.model.ServerRepo.get(this).all()) {
                if (srv.state != ServerInstance.State.ONLINE) continue;
                java.util.List<eu.kodanetwork.mchost.util.ScheduleStore.Job> jobs =
                        eu.kodanetwork.mchost.util.ScheduleStore.list(this, srv.getId());
                if (jobs.isEmpty()) continue;

                long now = System.currentTimeMillis();
                boolean dirty = false;
                for (eu.kodanetwork.mchost.util.ScheduleStore.Job job : jobs) {
                    if (!job.enabled) continue;
                    if (job.nextRun <= 0L) {
                        job.nextRun = eu.kodanetwork.mchost.util.ScheduleStore.computeNextRun(job);
                        dirty = true;
                        continue;
                    }
                    long secondsLeft = (job.nextRun - now) / 1000L;

                    // the heads-up for restarts and stops
                    if (("restart".equals(job.type) || "stop".equals(job.type)) && secondsLeft > 0) {
                        String key5 = job.id + "@" + job.nextRun + ":5";
                        String key1 = job.id + "@" + job.nextRun + ":1";
                        if (secondsLeft <= 300 && !warnedJobs.contains(key5)) {
                            warnedJobs.add(key5);
                            sendCmd(srv.getId(), "say [Koda] Planned " + job.type + " in 5 minutes");
                            log(srv.getId(), getString(R.string.con_job_planned_5min, job.type));
                        }
                        if (secondsLeft <= 60 && !warnedJobs.contains(key1)) {
                            warnedJobs.add(key1);
                            sendCmd(srv.getId(), "say [Koda] Planned " + job.type + " in 1 minute");
                        }
                    }

                    if (secondsLeft > 0) continue;

                    if (job.onlyWhenEmpty && srv.onlinePlayers > 0) {
                        job.nextRun = now + 5L * 60L * 1000L;
                        dirty = true;
                        log(srv.getId(), getString(R.string.con_job_skipped_players, job.type));
                        continue;
                    }

                    runScheduledJob(srv, job);
                    job.lastRun = now;
                    job.nextRun = eu.kodanetwork.mchost.util.ScheduleStore.computeNextRun(job);
                    dirty = true;
                    warnedJobs.remove(job.id + "@" + job.nextRun + ":5");
                    warnedJobs.remove(job.id + "@" + job.nextRun + ":1");
                }
                if (dirty) {
                    eu.kodanetwork.mchost.util.ScheduleStore.save(this, srv.getId(), jobs, srv);
                }
            }
        } catch (Exception e) {
            android.util.Log.w("KodaSchedule", "Automation tick failed: " + e.getMessage());
        }
    }

    /** runs one job, every type through the console and server control paths that exist. */
    private void runScheduledJob(ServerInstance srv, eu.kodanetwork.mchost.util.ScheduleStore.Job job) {
        String type = job.type == null ? "" : job.type.toLowerCase();
        switch (type) {
            case "restart":
                log(srv.getId(), getString(R.string.con_scheduled_restart));
                sendCmd(srv.getId(), "say [Koda] Scheduled restart - see you in a moment!");
                exec.submit(() -> {
                    stopServer(srv, false);
                    setState(srv, ServerInstance.State.RESTARTING);
                    scheduleRestart(srv,30000);
                });
                break;
            case "stop":
                log(srv.getId(), getString(R.string.con_scheduled_stop));
                sendCmd(srv.getId(), "say [Koda] Scheduled shutdown - see you soon!");
                exec.submit(() -> stopServer(srv, false));
                break;
            case "announce":
                if (job.value != null && !job.value.trim().isEmpty()) {
                    sendCmd(srv.getId(), "say " + job.value.replace("\n", " ").trim());
                    log(srv.getId(), getString(R.string.con_announcement, job.value));
                }
                break;
            case "command":
                if (job.value != null && !job.value.trim().isEmpty()) {
                    String command = job.value.trim();
                    while (command.startsWith("/")) command = command.substring(1).trim();
                    sendCmd(srv.getId(), command);
                    log(srv.getId(), getString(R.string.con_scheduled_command, command));
                }
                break;
            case "save":
            default:
                sendCmd(srv.getId(), "save-all");
                log(srv.getId(), getString(R.string.con_scheduled_save));
                break;
        }
    }

    /** a small heads-up notification, it never replaces the running-server one. */
    private void showCareNotification(String title, String text) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                android.app.NotificationChannel channel = new android.app.NotificationChannel(
                        CARE_CHANNEL, "Server warnings", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(channel);
            }
            android.app.Notification notification = new android.app.Notification.Builder(this, CARE_CHANNEL)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setAutoCancel(true)
                    .build();
            nm.notify(CARE_NOTIF_ID, notification);
        } catch (Exception ignored) {
        }
    }

    public void sendCmd(String id, String cmd) {
        RT rt = runtimes.get(id);
        if (rt == null) return;
        ServerInstance srv = eu.kodanetwork.mchost.model.ServerRepo.get(this).byId(id);
        final String clean = normalizeConsoleCommand(cmd, srv);
        if (clean.isEmpty()) return;
        // native processes read their console from the fifo directly. that also works
        // while forge waits for an fml confirmation, before rcon is listening.
        if (rt.isNative && rt.fifoPath != null) {
            final String fifo = rt.fifoPath;
            exec.submit(() -> writeFifo(fifo, clean));
            return;
        }
        // the embedded JVM has no readable stdin, so forge/neoforge commands go over
        // the local rcon and their response is echoed into the app console.
        if (srv != null && usesRcon(srv)) {
            final String password = srv.getRconPassword();
            final int port = srv.getRconPort();
            final String fifo = rt.fifoPath;
            final String targetId = id;
            exec.submit(() -> {
                String response = eu.kodanetwork.mchost.util.RconClient.runCommandForOutput(
                        "127.0.0.1", port, password, clean);
                if (response != null) {
                    String trimmed = response.replaceAll("§.", "").trim();
                    if (!trimmed.isEmpty()) {
                        log(targetId, "> " + clean);
                        log(targetId, trimmed);
                    }
                    return;
                }
                if (fifo != null) writeFifo(fifo, clean);
                if (!isInternalConsoleCommand(clean)) {
                    log(targetId, "Console command could not be delivered (server not reachable): " + clean);
                }
            });
            return;
        }
        if (rt.stdin != null) {
            rt.stdin.println(clean);
            rt.stdin.flush();
        } else if (rt.fifoPath != null) {
            final String fifo = rt.fifoPath;
            if (fifo.contains("com.termux")) {
                String c = "echo '" + clean.replace("'", "'\\''") + "' >> \"" + fifo + "\"";
                eu.kodanetwork.mchost.integration.TermuxBridge.runBashCommand(this, c, true);
            } else {
                exec.submit(() -> writeFifo(fifo, clean));
            }
        }
    }

    private static boolean isLegacyForge(ServerInstance srv) {
        return srv != null && srv.getType() == ServerInstance.Type.FORGE
                && srv.getVersion() != null && srv.getVersion().startsWith("1.12");
    }

    private static boolean isInternalConsoleCommand(String cmd) {
        if (cmd == null) return false;
        String c = cmd.toLowerCase(java.util.Locale.ROOT);
        return c.equals("tps") || c.equals("save-all") || c.equals("save-on") || c.equals("save-off")
                || c.startsWith("say ") || c.startsWith("papi ") || c.startsWith("tab ")
                || c.startsWith("chunky ");
    }

    /**
     * console commands never carry the chat slash; players type it, the console rejects it.
     * Forge 1.12.2 is the one exception: its startup confirmation polls the pending console
     * list for the literal string "/fml confirm" INCLUDING the slash, so that one is kept.
     */
    static String normalizeConsoleCommand(String cmd) {
        if (cmd == null) return "";
        String clean = cmd.trim();
        while (clean.startsWith("/")) clean = clean.substring(1).trim();
        return clean;
    }

    private static String normalizeConsoleCommand(String cmd, ServerInstance srv) {
        String clean = cmd == null ? "" : cmd.trim();
        String lower = clean.toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("/fml confirm") || lower.equals("fml confirm")) {
            return isLegacyForge(srv) ? "/fml confirm" : "fml confirm";
        }
        if (lower.equals("/fml cancel") || lower.equals("fml cancel")) {
            return isLegacyForge(srv) ? "/fml cancel" : "fml cancel";
        }
        return normalizeConsoleCommand(clean);
    }

    private boolean writeFifo(String fifoPath, String cmd) {
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(new File(fifoPath), true)) {
            fos.write((cmd + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            fos.flush();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * FML stops world loading until someone types /fml confirm after a registry change.
     * Forge 1.12.2 polls its pending console commands for "/fml confirm" (with slash).
     * read the prompt in the log and answer it for the owner.
     */
    private void maybeAutoConfirmFml(String id, ServerInstance srv, String line) {
        if (srv.getType() != ServerInstance.Type.FORGE && srv.getType() != ServerInstance.Type.NEOFORGE) return;
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        if (!lower.contains("fml confirm")) return;
        if (!(lower.contains("type") || lower.contains("run ") || lower.contains("command") || lower.contains("please"))) return;
        long now = System.currentTimeMillis();
        Long last = fmlConfirmAt.get(id);
        if (last != null && now - last < 8000L) return;
        fmlConfirmAt.put(id, now);
        log(id, "FML world confirmation detected - accepting automatically");
        final ServerInstance target = srv;
        exec.submit(() -> sendFmlConfirmOnce(id, target));
    }

    private void sendFmlConfirmOnce(String id, ServerInstance srv) {
        RT rt = runtimes.get(id);
        if (rt == null) return;
        final String confirm = isLegacyForge(srv) ? "/fml confirm" : "fml confirm";
        if (rt.stdin != null) {
            try {
                rt.stdin.println(confirm);
                rt.stdin.flush();
            } catch (Exception ignored) {
            }
        }
        if (rt.fifoPath != null) {
            final String fifo = rt.fifoPath;
            exec.submit(() -> writeFifo(fifo, confirm));
        }
        if (usesRcon(srv) && !isLegacyForge(srv)) {
            exec.submit(() -> eu.kodanetwork.mchost.util.RconClient.runCommand(
                    "127.0.0.1", srv.getRconPort(), srv.getRconPassword(), confirm));
        }
    }

    /**
     * reads the TPS that KodaDash writes into the dashboard stats.json file.
     *
     * @return true when the value was fresh (then no console command is needed)
     */
    private boolean readTpsFromKodadash(ServerInstance srv) {
        if (!srv.isKodadashSupport()) return false;
        try {
            File file = new File(KodaDashRuntime.data(srv), "stats.json");
            if (!file.isFile() || System.currentTimeMillis() - file.lastModified() > 60000L) return false;

            StringBuilder sb = new StringBuilder();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(file))) {
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
            }
            org.json.JSONObject json = new org.json.JSONObject(sb.toString());
            double tps = json.optDouble("tps", -1);
            if (tps >= 0) {
                srv.currentTps = (float) Math.min(20.0, tps);
                srv.lastTpsSampleAt = file.lastModified();
            }
            if (json.has("players")) srv.onlinePlayers = json.optInt("players", srv.onlinePlayers);
            int ram = json.optInt("ramUsedMb", -1);
            if (ram >= 0) {
                srv.ramUsageMB = ram;
                srv.ramMeasured = true;
            }
            return tps >= 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static org.json.JSONObject localStatus(ServerInstance srv) throws Exception {
        try (java.net.Socket s = new java.net.Socket()) {
            s.setSoTimeout(2000);
            s.connect(new java.net.InetSocketAddress("127.0.0.1", srv.getPort()), 2000);
            java.io.DataOutputStream out = new java.io.DataOutputStream(s.getOutputStream());
            java.io.DataInputStream in = new java.io.DataInputStream(s.getInputStream());
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream handshake = new java.io.DataOutputStream(b);
            handshake.writeByte(0x00);
            eu.kodanetwork.mchost.util.VarIntHelper.writeVarInt(handshake, 47);
            eu.kodanetwork.mchost.util.VarIntHelper.writeString(handshake, "127.0.0.1");
            handshake.writeShort(srv.getPort());
            eu.kodanetwork.mchost.util.VarIntHelper.writeVarInt(handshake, 1);
            eu.kodanetwork.mchost.util.VarIntHelper.writeVarInt(out, b.size());
            out.write(b.toByteArray());
            out.writeByte(0x01); out.writeByte(0x00);
            eu.kodanetwork.mchost.util.VarIntHelper.readVarInt(in);
            int id = eu.kodanetwork.mchost.util.VarIntHelper.readVarInt(in);
            if (id != 0) throw new IOException("Unexpected status packet");
            int len = eu.kodanetwork.mchost.util.VarIntHelper.readVarInt(in);
            if (len <= 0 || len > 1024 * 1024) throw new IOException("Invalid status length");
            byte[] data = new byte[len];
            in.readFully(data);
            String json = new String(data, "UTF-8");
            return new org.json.JSONObject(json);
        }
    }

    private void updateStatsLocally(String id, ServerInstance srv) {
        RT owner = runtimes.get(id);
        if (owner == null || srv.state != ServerInstance.State.STARTING) return;
        exec.submit(() -> {
            try {
                // A TCP listener alone can be up long before the world is ready.
                org.json.JSONObject status = localStatus(srv);
                if (status.has("version") && status.has("description") && runtimes.get(id) == owner
                        && srv.state == ServerInstance.State.STARTING && starts.containsKey(id)) {
                    setState(srv, ServerInstance.State.ONLINE);
                }
            } catch (Exception ignored) {
                // Keep waiting for the launcher's Done line or a valid status response.
            }
        });
    }

    private void startBoreMonitor(String id, ServerInstance srv, File dir) {
        if (srv.localTest) return;
        if (!hasInternet()) return;
        exec.submit(() -> {
            // only ONE DNS record set per server: the A record plus _minecraft._tcp SRV.
            // voicechat, bedrock and KodaDash need NO records of their own:
            // - voicechat: the plugin writes voice_host=VPS_IP straight into the config,
            //   the client talks UDP to IP:port, so no DNS is involved
            // - bedrock: the client uses subdomain:port, the A record is there, no SRV
            // - KodaDash: the web console uses subdomain:port, the A record is there
            sleep(5000);
            if (!hasInternet() || !runtimes.containsKey(id)) return;
            try {
                String vpsIp = BORE_HOST;
                try {
                    vpsIp = java.net.InetAddress.getByName(BORE_HOST).getHostAddress();
                } catch (Exception e) {
                    Log.w(TAG, "IP resolution failed, using hostname: " + BORE_HOST);
                }

                new SupabaseFunctionsClient(KodaServerService.this)
                        .createDnsLink("", srv.getSubdomain(), srv.getBaseDomain(), vpsIp, srv.getPort(), "tcp");

                log(id, getString(R.string.con_dns_join, srv.getJoinAddress()));
            } catch (Exception e) {
                Log.e(TAG, "DNS update failed", e);
                log(id, getString(R.string.con_dns_error, e.getMessage()));
            }
        });
    }

    private void startLogMonitor(String id, ServerInstance srv, File logFile) {
        RT owner=runtimes.get(id);
        if (owner==null) return;
        exec.submit(() -> {
            long lastPos = 0;
            while (runtimes.get(id)==owner) {
                if (logFile.exists()) {
                    try (RandomAccessFile raf = new RandomAccessFile(logFile, "r")) {
                        raf.seek(lastPos);
                        String line;
                        while ((line = raf.readLine()) != null) {
                            // ANSI is stripped for the matching only, the raw line keeps its colours
                            String cl = line.replaceAll("(?i)(?:\\x1B|\\u001B)?\\[[;\\d]*[mK]", "").replaceAll("(?i)§[0-9a-fk-or]", "");

                            if (runtimes.get(id)!=owner || srv.state==ServerInstance.State.STOPPING) return;
                            srv.health.line(cl);
                            if (srv.isWhitelist() && srv.state==ServerInstance.State.ONLINE) {
                                String player=ServerHealth.deniedPlayer(cl);
                                if (player!=null) requestJoin(srv,player);
                            }
                            if (cl.contains("TPS from last 1m, 5m, 15m:")) {
                                try {
                                    String[] parts = cl.split(":");
                                    String tpsStr = parts[parts.length - 1].split(",")[0].replace("*", "").trim();
                                    float realTps = Float.parseFloat(tpsStr);
                                    if (realTps > 0) {
                                        srv.currentTps = realTps;
                                        srv.lastTpsSampleAt = System.currentTimeMillis();
                                        setState(srv, srv.state);
                                    }
                                } catch (Exception ignored) {}
                                continue;
                            }

                            maybeAutoConfirmFml(id, srv, cl);

                            if (cl.contains("joined the game") || cl.contains("logged in with entity id")) {
                                parseJoin(id, srv, cl);
                            } else if (cl.contains("left the game") || cl.contains("lost connection:")) {
                                parseLeave(id, srv, cl);
                            }

                            // the raw line goes to the UI, its ANSI codes are what colours it
                            log(id, line);

                            if ((cl.contains("Done (") && cl.contains("For help")) || (srv.getType() == ServerInstance.Type.VELOCITY && cl.contains("Done ("))) {
                                handleSetupCompletion(id, srv);
                            }
                        }
                        lastPos = raf.getFilePointer();
                    } catch (IOException e) {
                        Log.e(TAG, "Log read error", e);
                    }
                }
                sleep(500);
            }
        });
    }

    private void parseJoin(String id, ServerInstance srv, String cl) {
        try {
            String name = null;
            if (cl.contains("joined the game")) {
                int end = cl.indexOf(" joined");
                int start = cl.lastIndexOf("]: ", end);
                if (start == -1) start = cl.lastIndexOf(": ", end);
                if (start != -1) {
                    start += (cl.substring(start).startsWith("]: ") ? 3 : 2);
                    name = cl.substring(start, end).trim();
                }
            } else {
                int end = cl.indexOf("[/");
                if (end != -1) {
                    int start = cl.lastIndexOf(": ", end);
                    if (start != -1) name = cl.substring(start + 2, end).trim();
                    else name = cl.substring(0, end).trim();
                }
            }

            if (name != null) {
                name = name.replaceAll("^[^a-zA-Z0-9_]+|[^a-zA-Z0-9_]+$", "");
                if (!name.isEmpty() && name.length() <= 16) {
                    if (!srv.onlinePlayerNames.contains(name)) {
                        srv.onlinePlayerNames.add(name);
                        log(id, getString(R.string.con_player_join, name));
                    }
                    if (!srv.knownPlayers.contains(name)) {
                        srv.knownPlayers.add(name);
                        int count=srv.knownPlayers.size();
                        if ((count==1 || count==10 || count==25 || count==50 || count%100==0) &&
                                eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("dev_playful_motion",false))
                            mainHandler.post(() -> android.widget.Toast.makeText(this,
                                    getString(R.string.tool_milestone,srv.getName(),count),android.widget.Toast.LENGTH_LONG).show());
                        ServerRepo.get(this).update(srv);
                    }
                    setState(srv, srv.state);
                }
            }
        } catch (Exception e) { Log.e(TAG, "Join parse error", e); }
    }

    private void parseLeave(String id, ServerInstance srv, String cl) {
        try {
            String name = null;
            if (cl.contains("left the game")) {
                int end = cl.indexOf(" left");
                int start = cl.lastIndexOf("]: ", end);
                if (start == -1) start = cl.lastIndexOf(": ", end);
                if (start != -1) {
                    start += (cl.substring(start).startsWith("]: ") ? 3 : 2);
                    name = cl.substring(start, end).trim();
                }
            } else {
                int end = cl.indexOf(" lost connection");
                int start = cl.lastIndexOf("]: ", end);
                if (start == -1) start = cl.lastIndexOf(": ", end);
                if (start != -1) {
                    name = cl.substring(start + (cl.substring(start).startsWith("]: ") ? 3 : 2), end).trim();
                }
            }
            if (name != null) {
                name = name.replaceAll("^[^a-zA-Z0-9_]+|[^a-zA-Z0-9_]+$", "");
                if (srv.onlinePlayerNames.remove(name)) {
                    log(id, getString(R.string.con_player_left, name));
                    setState(srv, srv.state);
                }
            }
        } catch (Exception e) { Log.e(TAG, "Leave parse error", e); }
    }

    private void handleSetupCompletion(String id, ServerInstance srv) {
        setState(srv, ServerInstance.State.ONLINE);
        if (srv.isAutoSetup() && hasInternet()) {
            boolean useBetaJni = eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("beta_jni_embedded", true);
            int phase = setupPhase.getOrDefault(id, 0);
            if (phase == 0) {
                if (useBetaJni && (srv.getAiPrompt() == null || srv.getAiPrompt().trim().isEmpty() || srv.getAiPrompt().equals("null") || srv.getAiPrompt().equals("[]"))) {
                    log(id, getString(R.string.con_phase1_boot_jni));
                    try { writePaperOptimizationConfigs(srv, new File(srv.getServerDir())); } catch (Exception e) { Log.e(TAG, "Paper config error", e); }
                    
                    log(id, getString(R.string.con_applying_custom_design));
                    try { writeTabConfig(srv, new File(srv.getServerDir())); } catch (IOException e) { Log.e(TAG, "Tab config error", e); }
                    
                    log(id, getString(R.string.con_setup_complete_papi));
                    setupPhase.put(id, 3);
                    exec.submit(() -> {
                        sleep(5000);
                        sendCmd(id, "papi ecloud download Server");
                        sleep(2000);
                        sendCmd(id, "papi ecloud download Statistic");
                        sleep(2000);
                        sendCmd(id, "papi ecloud download LuckPerms");
                        sleep(2000);
                        sendCmd(id, "papi ecloud download Player");
                        sleep(2000);
                        sendCmd(id, "papi reload");
                        sleep(1000);
                        sendCmd(id, "tab reload");
                        srv.setAutoSetup(false);
                        ServerRepo.get(KodaServerService.this).update(srv);
                        log(id, getString(R.string.con_server_ready));
                    });
                } else {
                    log(id, getString(R.string.con_phase1_boot_stop));
                    setupPhase.put(id, 1);
                    exec.submit(() -> {
                        sleep(5000);
                        stopServer(srv, false);
                        while (runtimes.containsKey(id)) { sleep(1000); }
                        setState(srv, ServerInstance.State.SETTING_UP);
                        
                        boolean isModded = srv.getType() == ServerInstance.Type.FABRIC || srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE;
                        File pDir = new File(srv.getServerDir(), isModded ? "mods" : "plugins");
                        pDir.mkdirs();
                        
                        if (!srv.getAiPrompt().isEmpty()) {
                            log(id, getString(R.string.con_ai_downloading_plugins));
                            try {
                                org.json.JSONArray plugs = new org.json.JSONArray(srv.getAiPrompt());
                                for (int i = 0; i < plugs.length(); i++) {
                                    String pid = plugs.getString(i);
                                    String pidLower = pid.toLowerCase();
                                    
                                    if (pidLower.contains("protocollib")) {
                                        log(id, getString(R.string.con_intercepted_protocollib));
                                        downloadFromModrinth(id, "protocollib", srv, new File(pDir, "ProtocolLib.jar"));
                                        continue;
                                    }
                                    
                                    if (pidLower.contains("geyser") || pidLower.contains("floodgate")) {
                                        log(id, getString(R.string.con_intercepted_bedrock, pid));
                                        srv.setBedrockSupport(true);
                                        if (srv.getBedrockPort() == 0) srv.setBedrockPort(allocatePortSync(srv, "bedrock", 40000, 50000));
                                        eu.kodanetwork.mchost.model.ServerRepo.get(KodaServerService.this).update(srv);
                                        continue;
                                    }
                                    if (pidLower.contains("voicechat") || pidLower.contains("simple-voice-chat")) {
                                        log(id, getString(R.string.con_intercepted_voicechat, pid));
                                        srv.setVoicechat(true);
                                        if (srv.getVoicechatPort() == 0) srv.setVoicechatPort(allocatePortSync(srv, "voicechat", 55000, 65000));
                                        eu.kodanetwork.mchost.model.ServerRepo.get(KodaServerService.this).update(srv);
                                        continue;
                                    }
                                    
                                    log(id, getString(R.string.con_ai_installing_plugin, pid));
                                    File pluginFile = eu.kodanetwork.mchost.util.ModrinthHelper.autoDownloadSync(pid, srv);
                                    if (pluginFile != null) {
                                        log(id, getString(R.string.con_plugin_installed, pluginFile.getName()));
                                    } else {
                                        log(id, getString(R.string.con_plugin_install_failed, pid));
                                    }
                                    sleep(500); // a small breather between downloads
                                }
                            } catch (Exception e) {
                                log(id, getString(R.string.con_ai_parse_plugins_failed, e.getMessage()));
                            }
                        }

                        log(id, getString(R.string.con_injecting_enforcement));
                        ensurePluginsInstalled(srv, pDir);

                        log(id, getString(R.string.con_restarting_default_configs));
                        mainHandler.post(() -> startServer(srv));
                    });
                }
            } else if (phase == 1) {
                log(id, getString(R.string.con_phase2_boot));
                setupPhase.put(id, 2);
                exec.submit(() -> {
                    sleep(10000); // plugins need a moment to write their configs
                    stopServer(srv, false);
                    while (runtimes.containsKey(id)) { sleep(1000); }
                    setState(srv, ServerInstance.State.SETTING_UP);
                    
                    log(id, getString(R.string.con_writing_paper_configs));
                    try { writePaperOptimizationConfigs(srv, new File(srv.getServerDir())); } catch (Exception e) { Log.e(TAG, "Paper config error", e); }
                    
                    if (srv.getAiPrompt() != null && srv.getAiPrompt().trim().length() > 0 && !srv.getAiPrompt().equals("null") && !srv.getAiPrompt().equals("[]")) {
                        log(id, getString(R.string.con_ai_generating_configs));
                        generateAiConfigs(srv);
                    } else {
                        log(id, getString(R.string.con_applying_custom_design));
                        try { writeTabConfig(srv, new File(srv.getServerDir())); } catch (IOException e) { Log.e(TAG, "Tab config error", e); }
                    }
                    
                    log(id, getString(R.string.con_phase3_final_start));
                    mainHandler.post(() -> startServer(srv));
                });
            } else if (phase == 2) {
                log(id, getString(R.string.con_setup_complete_papi));
                setupPhase.put(id, 3);
                exec.submit(() -> {
                    sleep(10000);
                    sendCmd(id, "papi ecloud download Server");
                    sleep(2000);
                    sendCmd(id, "papi ecloud download Statistic");
                    sleep(2000);
                    sendCmd(id, "papi ecloud download LuckPerms");
                    sleep(2000);
                    sendCmd(id, "papi ecloud download Player");
                    sleep(2000);
                    sendCmd(id, "papi reload");
                    sleep(1000);
                    sendCmd(id, "tab reload");
                    srv.setAutoSetup(false);
                    ServerRepo.get(this).update(srv);
                    log(id, "✓ SETUP_COMPLETE_SUCCESS");
                    setState(srv, ServerInstance.State.ONLINE);
                });
            }
        } else {
            log(id, getString(R.string.con_server_ready));
        }
    }

    private final java.util.Map<String, List<String>> logQueue = new java.util.HashMap<>();
    private boolean logFlushPending = false;

    private void makeExecutable(File file) {
        if (!file.exists()) return;
        if (file.isDirectory()) {
            file.setExecutable(true, false);
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    makeExecutable(child);
                }
            }
        } else {
            file.setExecutable(true, false);
        }
    }

    // process wide console history (including app lines like "Using JDK 8 for ARM64"),
    // so screens that are not bound to the service (CrashAlertActivity, AI analysis)
    // can still read the whole log.
    private static final java.util.Map<String, java.util.ArrayDeque<String>> STATIC_LOGS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Recent console lines for a server (oldest first, last ~1200 lines). */
    public static java.util.List<String> getRecentLog(String id) {
        java.util.ArrayDeque<String> q = STATIC_LOGS.get(id);
        return q != null ? new java.util.ArrayList<>(q) : new java.util.ArrayList<>();
    }

    private void log(String id, String msg) {
        java.util.ArrayDeque<String> sq = STATIC_LOGS.computeIfAbsent(id, k -> new java.util.ArrayDeque<>());
        synchronized (sq) {
            sq.addLast(msg);
            while (sq.size() > 1200) sq.pollFirst();
        }
        RT rt = runtimes.get(id);
        if (rt != null) {
            rt.logs.add(msg);
            if (rt.logs.size() > 3000) {
                rt.logs.subList(0, 500).clear();
            }
        }
        
        synchronized (logQueue) {
            logQueue.computeIfAbsent(id, k -> new ArrayList<>()).add(msg);
            if (!logFlushPending) {
                logFlushPending = true;
                mainHandler.postDelayed(this::flushLogs, 250);
            }
        }
    }

    private void flushLogs() {
        java.util.Map<String, List<String>> toFlush = new java.util.HashMap<>();
        synchronized (logQueue) {
            for (java.util.Map.Entry<String, List<String>> entry : logQueue.entrySet()) {
                toFlush.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
            logQueue.clear();
            logFlushPending = false;
        }
        
        for (java.util.Map.Entry<String, List<String>> entry : toFlush.entrySet()) {
            String id = entry.getKey();
            List<String> msgs = entry.getValue();
            StringBuilder sb = new StringBuilder();
            for (String msg : msgs) {
                sb.append(msg).append("\n");
            }
            String combined = sb.toString();
            for (LogCallback cb : logCbs) {
                cb.onLogLine(id, combined);
            }
        }
    }

    // ------------------------------------------------------------------ infrastructure limits
    //
    // the tunnel server is shared: when it runs out of memory or connections, every hosted
    // server suffers. this check lives in the service (so it still runs with the app closed),
    // stops every server gracefully when a limit is hit and hands the state to the blocking
    // screen. the thresholds come from app_settings.vps_limits, so they can be tuned without
    // a new release:
    //
    //   {"ram_pct": 80, "connections": 300, "tunnels": 200, "load_per_core": 1.2, "enabled": true}

    private org.json.JSONObject cachedLimits = null;
    private long limitsFetchedAt = 0L;
    private int infraOkStreak = 0;

    private org.json.JSONObject loadLimits() {
        long now = System.currentTimeMillis();
        // short TTL: a changed threshold has to bite on the very next check, otherwise the app
        // keeps enforcing an outdated value for minutes (that gave us a flapping overload state)
        if (cachedLimits != null && now - limitsFetchedAt < 60 * 1000L) return cachedLimits;
        limitsFetchedAt = now;
        try {
            okhttp3.Request request = new okhttp3.Request.Builder()
                    .url(SUPABASE_REST + "/app_settings?key=eq.vps_limits&select=value")
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();
            try (okhttp3.Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    org.json.JSONArray rows = new org.json.JSONArray(response.body().string());
                    if (rows.length() > 0) {
                        cachedLimits = rows.getJSONObject(0).optJSONObject("value");
                    }
                }
            }
        } catch (Exception ignored) {}
        return cachedLimits;
    }

    private void checkInfraLimits() {
        if (!hasInternet()) return;
        try {
            org.json.JSONObject limits = loadLimits();
            if (limits == null) { Log.i("KodaInfra", "no limits configured (app_settings.vps_limits) - nothing to enforce"); return; }
            if (!limits.optBoolean("enabled", true)) return;

            okhttp3.RequestBody body = okhttp3.RequestBody.create("{}",
                    okhttp3.MediaType.parse("application/json; charset=utf-8"));
            okhttp3.Request request = new okhttp3.Request.Builder()
                    .url(SUPABASE_REST + "/rpc/rpc_get_vps_stats")
                    .post(body)
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();

            org.json.JSONObject stats = null;
            try (okhttp3.Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) return;
                org.json.JSONArray rows = new org.json.JSONArray(response.body().string());
                if (rows.length() == 0) return;
                stats = rows.getJSONObject(0);
            }
            if (stats == null) return;

            // a stale measurement must not trigger anything
            if (!measurementIsFresh(stats.optString("measured_at", ""), 5 * 60 * 1000L)) return;

            int cores = Math.max(1, stats.optInt("cpu_cores", 1));
            long ramTotal = stats.optLong("ram_total_mb", 0);
            long ramUsed = stats.optLong("ram_used_mb", 0);
            double ramPct = ramTotal > 0 ? ramUsed * 100.0 / ramTotal : 0;
            double loadPerCore = stats.optDouble("load1", 0) / cores;
            int connections = stats.optInt("players_connected", 0);
            int tunnels = stats.optInt("open_tunnels", 0);

            double maxRam = limits.optDouble("ram_pct", 80);
            int maxConnections = limits.optInt("connections", 300);
            int maxTunnels = limits.optInt("tunnels", 200);
            double maxLoadPerCore = limits.optDouble("load_per_core", 1.2);

            StringBuilder reason = new StringBuilder();
            if (ramPct >= maxRam) reason.append("memory at ").append(Math.round(ramPct)).append("% (limit ").append((int) maxRam).append("%)");
            if (loadPerCore >= maxLoadPerCore) {
                if (reason.length() > 0) reason.append(", ");
                reason.append("load ").append(String.format(java.util.Locale.US, "%.2f", loadPerCore)).append(" per core (limit ").append(maxLoadPerCore).append(")");
            }
            if (connections >= maxConnections) {
                if (reason.length() > 0) reason.append(", ");
                reason.append(connections).append(" connections (limit ").append(maxConnections).append(")");
            }
            if (tunnels >= maxTunnels) {
                if (reason.length() > 0) reason.append(", ");
                reason.append(tunnels).append(" open tunnels (limit ").append(maxTunnels).append(")");
            }

            boolean overloaded = reason.length() > 0;
            boolean wasOverloaded = eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("infra_overload", false);

            // short, filterable diagnostics for the safety feature (adb logcat -s KodaInfra)
            Log.i("KodaInfra", "ram " + Math.round(ramPct) + "% load/core " + String.format(java.util.Locale.US, "%.2f", loadPerCore)
                    + " connections " + connections + " tunnels " + tunnels
                    + " -> " + (overloaded ? "OVERLOADED (" + reason + ")" : "ok"));

            if (overloaded) {
                infraOkStreak = 0;
                if (!wasOverloaded) {
                    Log.i("KodaInfra", "stopping all servers: " + reason);
                    log("infra", getString(R.string.con_infra_overloaded, reason));
                    stopAllServersForOverload();
                    eu.kodanetwork.mchost.App.getPrefs(this).edit()
                            .putBoolean("infra_overload", true)
                            .putString("infra_overload_reason", reason.toString())
                            .putLong("infra_overload_since", System.currentTimeMillis())
                            .apply();
                    Intent overloadIntent = new Intent("eu.kodanetwork.mchost.INFRA_OVERLOAD");
                    overloadIntent.setPackage(getPackageName());
                    sendBroadcast(overloadIntent);
                } else {
                    eu.kodanetwork.mchost.App.getPrefs(this).edit()
                            .putString("infra_overload_reason", reason.toString())
                            .apply();
                }
            } else if (wasOverloaded) {
                // release only after two clean readings in a row
                infraOkStreak++;
                if (infraOkStreak >= 2) {
                    log("infra", getString(R.string.con_infra_normal));
                    eu.kodanetwork.mchost.App.getPrefs(this).edit()
                            .putBoolean("infra_overload", false)
                            .remove("infra_overload_reason")
                            .apply();
                    Intent okIntent = new Intent("eu.kodanetwork.mchost.INFRA_OK");
                    okIntent.setPackage(getPackageName());
                    sendBroadcast(okIntent);
                }
            }
        } catch (Exception e) {
            Log.w("KodaInfra", "check failed: " + e);
        }
    }

    /** graceful stop of every running server, the worlds are saved by the server itself. */
    private void stopAllServersForOverload() {
        for (ServerInstance srv : ServerRepo.get(this).all()) {
            try {
                if (srv.isRunning() || srv.state == ServerInstance.State.STARTING || srv.state == ServerInstance.State.SETTING_UP) {
                    log(srv.getId(), getString(R.string.con_stopping_overloaded));
                    stopServer(srv, false);
                }
            } catch (Exception e) {
                Log.w(TAG, "could not stop " + srv.getId(), e);
            }
        }
    }

    /** true when a measurement timestamp (ISO, UTC) is not older than maxAgeMs. */
    private boolean measurementIsFresh(String stamp, long maxAgeMs) {
        try {
            if (stamp == null || stamp.length() < 19) return false;
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return System.currentTimeMillis() - format.parse(stamp.substring(0, 19)).getTime() <= maxAgeMs;
        } catch (Exception e) {
            return false;
        }
    }

    /** when a server entered SETTING_UP, the setup watchdog times out on this. */
    private final java.util.Map<String, Long> setupStartedAt = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long SETUP_TIMEOUT_MS = 5 * 60 * 1000L;

    /**
     * auto-setup (plugin install, config writing) ends on log markers from the server. when
     * a step fails without them, the server used to sit in SETTING_UP forever, with the
     * hidden "Check for Updates" button as the only way out. this ends it on a timeout.
     */
    private void checkSetupWatchdog() {
        long now = System.currentTimeMillis();
        try {
            for (ServerInstance srv : ServerRepo.get(this).all()) {
                if (srv.state != ServerInstance.State.SETTING_UP) {
                    setupStartedAt.remove(srv.getId());
                    continue;
                }
                Long started = setupStartedAt.get(srv.getId());
                if (started == null) {
                    setupStartedAt.put(srv.getId(), now);
                    continue;
                }
                if (now - started < SETUP_TIMEOUT_MS) continue;

                setupStartedAt.remove(srv.getId());
                boolean running = runtimes.containsKey(srv.getId());
                log(srv.getId(), getString(R.string.con_setup_timeout, (running ? getString(R.string.con_setup_timeout_running) : getString(R.string.con_setup_timeout_stopped))));
                setState(srv, running ? ServerInstance.State.ONLINE : ServerInstance.State.OFFLINE);
            }
        } catch (Exception e) {
            Log.w(TAG, "Setup watchdog failed", e);
        }
    }

    private static final String ACTION_JOIN="eu.kodanetwork.mchost.JOIN_REQUEST";

    private void scheduleRestart(ServerInstance s,long delay) {
        long at=System.currentTimeMillis()+delay;
        s.health.restartAt=at;
        mainHandler.postDelayed(() -> {
            if (!shuttingDown && s.health.restartAt==at && ServerRepo.get(this).byId(s.getId())==s &&
                    (s.state==ServerInstance.State.RESTARTING || s.state==ServerInstance.State.OFFLINE))
                exec.submit(() -> startServer(s));
        },delay);
    }

    private void scheduleRecovery(ServerInstance s) {
        long now = System.currentTimeMillis();
        if (shuttingDown || !ServerHealth.canRestart(this,s,now)) return;
        long at = now + 30000;
        synchronized (s) {
            if (!s.recoverCrashes || s.state != ServerInstance.State.CRASHED || !s.canRetryCrash()) return;
            s.health.restartAt = at;
        }
        scheduler.schedule(() -> {
            try {
                if (!shuttingDown && s.health.restartAt == at && s.recoverCrashes
                        && ServerRepo.get(this).byId(s.getId()) == s && s.state == ServerInstance.State.CRASHED
                        && s.canRetryCrash() && !runtimes.containsKey(s.getId())
                        && ServerHealth.takeRestart(this,s,System.currentTimeMillis())) startServer(s,at);
            } finally {
                synchronized (s) {
                    if (s.health.restartAt == at) s.health.restartAt = 0;
                }
                if (!shuttingDown) updateNotif();
            }
        },30,java.util.concurrent.TimeUnit.SECONDS);
    }

    public static Intent joinIntent(android.content.Context ctx,ServerInstance s,String player,long stamp,boolean allow) {
        return new Intent(ctx,KodaServerService.class).setAction(ACTION_JOIN)
                .setData(new android.net.Uri.Builder().scheme("koda").authority("whitelist")
                        .appendPath(s.getId()).appendPath(player).appendPath(String.valueOf(stamp))
                        .appendPath(String.valueOf(allow)).build())
                .putExtra(EXTRA_ID,s.getId()).putExtra("player",player).putExtra("requested",stamp)
                .putExtra("allow",allow);
    }

    private void syncJoinRequests(ServerInstance s) {
        if (!s.isKodadashSupport() || !s.isWhitelist() || s.state!=ServerInstance.State.ONLINE) return;
        File data=KodaDashRuntime.data(s);
        File file=new File(data,"join-requests.json");
        try {
            if (KodaDashRuntime.modded(s)) {
                org.json.JSONArray items=new org.json.JSONArray();
                for (Map.Entry<String,Long> entry:s.health.requests.entrySet()) {
                    String player=entry.getKey();
                    File handled=new File(data,"handled-"+player);
                    if (handled.isFile() && handled.length()<40 && !java.nio.file.Files.isSymbolicLink(handled.toPath())) {
                        boolean done=String.valueOf(entry.getValue()).equals(readFullFile(handled).trim());
                        handled.delete();
                        if (done) {
                            s.health.requests.remove(player,entry.getValue());
                            cancelJoin(s,player);
                            continue;
                        }
                    }
                    items.put(new org.json.JSONObject().put("name",player).put("at",entry.getValue()));
                }
                if (items.length()==0 && !file.exists()) return;
                String body=new org.json.JSONObject().put("items",items).toString();
                if (file.isFile() && file.length()<8192 && body.equals(readFullFile(file).trim())) return;
                File tmp=File.createTempFile(".requests-",".tmp",data);
                try {
                    java.nio.file.Files.write(tmp.toPath(),body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    java.nio.file.Files.move(tmp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } finally { tmp.delete(); }
            } else if (file.isFile() && file.length()<8192 && !java.nio.file.Files.isSymbolicLink(file.toPath())) {
                org.json.JSONArray items=new org.json.JSONArray(readFullFile(file));
                java.util.Set<String> current=new java.util.HashSet<>();
                for (int i=0;i<items.length();i++) {
                    org.json.JSONObject item=items.getJSONObject(i);
                    String name=item.getString("name");
                    long age=System.currentTimeMillis()-item.optLong("at");
                    if (name.matches("[a-zA-Z0-9_]{1,16}") && age>=0 && age<600000) {
                        current.add(name);
                        requestJoin(s,name);
                    }
                }
                for (String name:s.health.requests.keySet()) if (!current.contains(name)) {
                    s.health.requests.remove(name);
                    cancelJoin(s,name);
                }
            }
        } catch(Exception e) { Log.w(TAG,"Could not sync join requests",e); }
    }

    private void requestJoin(ServerInstance s,String player) {
        long now=System.currentTimeMillis();
        if (s.health.requests.size()>=32 || s.health.requests.putIfAbsent(player,now)!=null) return;
        scheduler.schedule(() -> {
            if (s.health.requests.remove(player,now)) cancelJoin(s,player);
        },10,java.util.concurrent.TimeUnit.MINUTES);
        try {
            android.app.NotificationManager nm=getSystemService(android.app.NotificationManager.class);
            String channel="koda_whitelist";
            nm.createNotificationChannel(new android.app.NotificationChannel(channel,getString(R.string.tool_requests),
                    android.app.NotificationManager.IMPORTANCE_DEFAULT));
            Notification.Builder note=new Notification.Builder(this,channel)
                    .setSmallIcon(R.mipmap.ic_launcher).setContentTitle(s.getName())
                    .setContentText(getString(R.string.tool_request,player))
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(600000);
            for (boolean allow:new boolean[]{true,false}) {
                android.app.PendingIntent pending=android.app.PendingIntent.getService(this,0,
                        joinIntent(this,s,player,now,allow),android.app.PendingIntent.FLAG_IMMUTABLE);
                note.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,
                        getString(allow?R.string.tool_allow:R.string.tool_reject),pending).build());
            }
            nm.notify(s.getId()+"/"+player,73,note.build());
        } catch (SecurityException ignored) { /* still accessible from the dashboard */ }
    }

    private void cancelJoin(ServerInstance s,String player) {
        getSystemService(android.app.NotificationManager.class).cancel(s.getId()+"/"+player,73);
    }

    private void answerJoin(ServerInstance s,String player,long stamp,boolean allow) {
        if (player==null || !player.matches("[A-Za-z0-9_]{1,16}") || !s.health.requests.remove(player,stamp)) return;
        cancelJoin(s,player);
        if (!s.isWhitelist() || s.banned || s.state!=ServerInstance.State.ONLINE
                || System.currentTimeMillis()-stamp>=600000 || !runtimes.containsKey(s.getId())) return;
        if (s.isKodadashSupport() && !KodaDashRuntime.modded(s)
                && new File(KodaDashRuntime.data(s),"join-requests.json").exists())
            sendCmd(s.getId(),"kodadash joinrequests "+(allow?"allow ":"reject ")+player);
        else if (allow) sendCmd(s.getId(),"whitelist add "+player);
        if (KodaDashRuntime.modded(s)) exec.submit(() -> syncJoinRequests(s));
    }

    private void setState(ServerInstance s, ServerInstance.State st) {
        ServerInstance.State previous=s.state;
        s.state = st;
        if (s.localTest && previous!=st)
            s.testOnlineSince = st==ServerInstance.State.ONLINE ? android.os.SystemClock.elapsedRealtime() : 0;
        if (st==ServerInstance.State.ONLINE && !s.health.reachedOnline) {
            s.health.online(this,s);
            exec.submit(() -> ServerFiles.record(this,s));
        }
        if (st==ServerInstance.State.CRASHED && previous!=st && previous!=ServerInstance.State.STOPPING) {
            s.health.event(ServerHealth.CRASH);
            if (s.recoverCrashes && ServerHealth.retryable(s.crashCategory,s.health.reachedOnline)) {
                scheduleRecovery(s);
            }
        }
        if (st==ServerInstance.State.STOPPING || st==ServerInstance.State.OFFLINE || st==ServerInstance.State.CRASHED) {
            for (String player:s.health.requests.keySet()) cancelJoin(s,player);
            s.health.requests.clear();
        }
        if (previous!=st || st==ServerInstance.State.ONLINE) ServerWidgets.update(this,s);
        if (st == ServerInstance.State.OFFLINE || st == ServerInstance.State.CRASHED
                || st == ServerInstance.State.HIBERNATED) {
            starts.remove(s.getId());
            KodaDashRuntime.release(s.getId());
        }
        if (st != ServerInstance.State.ONLINE) {
            s.ramMeasured = false;
            s.lastTpsSampleAt = 0L;
        }
        if (st == ServerInstance.State.SETTING_UP) setupStartedAt.put(s.getId(), System.currentTimeMillis());
        else if (st == ServerInstance.State.ONLINE) setupStartedAt.remove(s.getId());
        if (st == ServerInstance.State.ONLINE || st == ServerInstance.State.OFFLINE || st == ServerInstance.State.CRASHED) {
            reportSupabaseStatus(s, st == ServerInstance.State.ONLINE);
        }
        mainHandler.post(() -> { for (StateCallback cb : stateCbs) cb.onStateChanged(s.getId(), st); });
        Intent i = new Intent(BCAST_STATE);
        i.putExtra(EXTRA_ID, s.getId());
        sendBroadcast(i);
        updateNotif();
        if (st == ServerInstance.State.CRASHED) {
            // keep the console of the failed run (app lines + server output). server.log
            // and latest.log get truncated by the NEXT successful start, which would wipe
            // the crash evidence.
            exec.submit(() -> dumpCrashConsole(s));
            Intent alertIntent = new Intent(this, eu.kodanetwork.mchost.ui.CrashAlertActivity.class);
            alertIntent.putExtra("id", s.getId());
            alertIntent.putExtra("name", s.getName());
            alertIntent.putExtra("crashCategory", s.crashCategory);
            alertIntent.putExtra("crashReason", s.crashReason);
            alertIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(alertIntent);
            // die in-app Ansicht erreicht nur den Vordergrund, die Meldung holt den Nutzer auch zurueck
            notifyCrash(s, s.crashReason);
        }
    }

    /** writes the failed run's console plus the analyzer result to logs/koda_console.log. */
    private void dumpCrashConsole(ServerInstance s) {
        try {
            File dir = new File(s.getServerDir());
            if (!dir.exists()) return;
            new File(dir, "logs").mkdirs();
            StringBuilder sb = new StringBuilder();
            sb.append("# KodaHosting console dump — crash of ").append(new java.util.Date()).append("\n");
            sb.append("# exit code: ").append(s.crashExitCode).append("\n");
            if (s.crashCategory != null) {
                sb.append("# analyzer: ").append(s.crashCategory).append(" - ").append(s.crashReason).append("\n");
            }
            sb.append("\n");
            for (String l : getRecentLog(s.getId())) sb.append(l).append("\n");
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(
                    new File(dir, "logs/koda_console.log"), false)) {
                fos.write(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.w(TAG, "crash console dump failed", e);
        }
    }

    public List<String> getLog(String id) { RT rt = runtimes.get(id); return rt != null ? new ArrayList<>(rt.logs) : new ArrayList<>(); }
    
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CHANNEL, "KodaHosting", NotificationManager.IMPORTANCE_LOW);
            c.setSound(null, null);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(c);
        }
    }

    private int lastNotifCount = -1;
    
    private boolean isAnyServerSettingUp() {
        for (Integer phase : setupPhase.values()) {
            if (phase == 1 || phase == 2) return true;
        }
        return false;
    }

    private void updateNotif() {
        int count = runtimes.size();
        boolean settingUp = isAnyServerSettingUp();
        cleanupBoosts();
        syncUltraWifiLock();
        
        String progress=null;
        for (ServerInstance server:ServerRepo.get(this).all()) {
            String label=server.health.label(this,server);
            if (!label.isEmpty()) { progress=server.getName()+" · "+label; break; }
        }
        if (count == 0 && !settingUp && progress==null) {
            lastNotifCount = -1;
            releaseWakeLock();
            stopForeground(true);
            return;
        }
        
        // -2 is the marker for "0 servers but setting up", so the notification still updates
        int virtualCount = count == 0 && settingUp ? -2 : count;
        if (progress!=null) virtualCount=progress.hashCode();
        if (virtualCount == lastNotifCount) return;
        lastNotifCount = virtualCount;
        
        acquireWakeLock();
        Notification n = new Notification.Builder(this, CHANNEL)
            .setContentTitle("KodaHosting")
            .setContentText(progress!=null ? progress : getString(R.string.tool_active,count))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOnlyAlertOnce(true)
            .setContentIntent(android.app.PendingIntent.getActivity(this, 0,
                    new android.content.Intent(this, eu.kodanetwork.mchost.ui.MainActivity.class)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE))
            .build();
        startForeground(NOTIF_ID, n);
    }

    private long lastTicketCheck;
    private long lastUpdateCheck;
    private static final String TICKET_CHANNEL = "koda_tickets";
    private static final String UPDATE_CHANNEL = "koda_updates";

    /** looks for a newer app version every ten minutes and tells the user once per version. */
    private void checkForAppUpdate(long now) {
        if (now - lastUpdateCheck < 10 * 60_000L) return;
        lastUpdateCheck = now;
        try {
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                    eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                            + "/rest/v1/app_settings?key=eq.latest_app_version&select=value").openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("apikey", SUPABASE_KEY);
            conn.setRequestProperty("Authorization", "Bearer " + SUPABASE_KEY);
            java.io.InputStream in = conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            try (java.util.Scanner sc = new java.util.Scanner(in).useDelimiter("\\A")) {
                if (sc.hasNext()) sb.append(sc.next());
            }
            org.json.JSONArray arr = new org.json.JSONArray(sb.toString());
            if (arr.length() == 0) return;
            Object value = arr.getJSONObject(0).opt("value");
            long latest = value instanceof Number ? ((Number) value).longValue() : 0L;
            if (value instanceof org.json.JSONObject) {
                latest = ((org.json.JSONObject) value).optLong("ts", 0L);
            }
            if (latest <= eu.kodanetwork.mchost.BuildConfig.VERSION_CODE) return;
            android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
            if (prefs.getLong("update_notified_version", 0L) >= latest) return;
            prefs.edit().putLong("update_notified_version", latest).apply();
            notifyUpdate(latest);
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaUpdates", "update check failed: " + e.getMessage());
        }
    }

    private void notifyUpdate(long versionCode) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        UPDATE_CHANNEL, "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.content.Intent open = new android.content.Intent(
                    this, eu.kodanetwork.mchost.ui.MainActivity.class);
            open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 42, open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification n = new android.app.Notification.Builder(this, UPDATE_CHANNEL)
                    .setContentTitle(getString(R.string.update_notification_title))
                    .setContentText(getString(R.string.update_notification_text))
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(42, n);
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaUpdates", "notify failed: " + e.getMessage());
        }
    }

    /** tells the user that a server died, the tap lands in the console of that server. */
    private void notifyCrash(eu.kodanetwork.mchost.model.ServerInstance srv, String reason) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null || srv == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        CARE_CHANNEL, "Server warnings", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.content.Intent open = new android.content.Intent(
                    this, eu.kodanetwork.mchost.ui.ServerDetailActivity.class);
            open.putExtra("id", srv.getId());
            open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this,
                    srv.getId().hashCode(), open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification n = new android.app.Notification.Builder(this, CARE_CHANNEL)
                    .setContentTitle(srv.getName() + " " + getString(R.string.crash_notification_title))
                    .setContentText(reason == null ? getString(R.string.crash_notification_text) : reason)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(("crash_" + srv.getId()).hashCode(), n);
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaCrash", "notify failed: " + e.getMessage());
        }
    }


    /**
     * looks for fresh answers from the team and posts a notification for them, at most
     * every five minutes. an open chat marks its ticket as read, so reading in the app
     * never notifies twice.
     */
    private void ticketReplyTick() {
        if (!hasInternet()) return;
        long now = System.currentTimeMillis();
        if (now - lastTicketCheck < 25_000L) return;
        lastTicketCheck = now;
        checkForAppUpdate(now);
        android.content.SharedPreferences prefs = eu.kodanetwork.mchost.App.getPrefs(this);
        String appUuid = prefs.getString("app_uuid", "");
        String deviceToken = prefs.getString("device_token", "");
        if (appUuid.isEmpty() || deviceToken.isEmpty()) return;
        // the in app inbox rides on the same 30 second tick, no push service involved
        notificationInboxTick(prefs);
        try {
            org.json.JSONObject listBody = new org.json.JSONObject();
            listBody.put("p_reporter_uuid", appUuid);
            listBody.put("p_device_token", deviceToken);
            org.json.JSONArray tickets = new org.json.JSONArray(postRpc("rpc_get_tickets", listBody));
            for (int i = 0; i < tickets.length(); i++) {
                org.json.JSONObject ticket = tickets.getJSONObject(i);
                String status = ticket.optString("status", "");
                if (!"OPEN".equals(status) && !"CLOSE_REQUESTED".equals(status)) continue;
                String ticketId = ticket.optString("id", "");
                if (ticketId.isEmpty()) continue;
                org.json.JSONObject msgBody = new org.json.JSONObject();
                msgBody.put("p_ticket_id", ticketId);
                msgBody.put("p_reporter_uuid", appUuid);
                msgBody.put("p_device_token", deviceToken);
                org.json.JSONArray msgs = new org.json.JSONArray(postRpc("rpc_get_ticket_messages", msgBody));
                long newestAdmin = -1L;
                for (int m = 0; m < msgs.length(); m++) {
                    org.json.JSONObject msg = msgs.getJSONObject(m);
                    if (!msg.optBoolean("is_admin", false)) continue;
                    long ts = parseIsoTime(msg.optString("created_at", ""));
                    if (ts > newestAdmin) newestAdmin = ts;
                }
                if (newestAdmin <= 0) continue;
                String seenKey = "ticket_seen_" + ticketId;
                long seen = prefs.getLong(seenKey, -1L);
                if (seen < 0) {
                    // erster Durchlauf: nur merken, nichts nachtraeglich melden
                    prefs.edit().putLong(seenKey, newestAdmin).apply();
                } else if (newestAdmin > seen) {
                    prefs.edit().putLong(seenKey, newestAdmin).apply();
                    notifyTicketAnswer(ticket.optString("title", "Support"), ticketId,
                            ticket.optString("ticket_type", ""), status);
                }
            }
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaTickets", "ticket check failed: " + e.getMessage());
        }
    }

    /**
     * polls the notification inbox, updates the badge and posts one local notification
     * per new entry (except for muted categories). the first pass only remembers the
     * newest id, so a fresh install does not fire a burst of old messages.
     */
    private void notificationInboxTick(android.content.SharedPreferences prefs) {
        try {
            java.util.List<eu.kodanetwork.mchost.util.NotificationCenter.Item> items =
                    eu.kodanetwork.mchost.util.NotificationCenter.refresh(this);
            if (items == null || items.isEmpty()) return;

            String lastSeen = eu.kodanetwork.mchost.util.NotificationCenter.lastSeenId(this);
            String newestId = items.get(0).id;
            if (lastSeen.isEmpty()) {
                eu.kodanetwork.mchost.util.NotificationCenter.rememberLastId(this, newestId);
                return;
            }
            if (newestId.equals(lastSeen)) return;

            java.util.Set<String> muted = eu.kodanetwork.mchost.util.NotificationCenter.mutedKinds(this);
            java.util.List<eu.kodanetwork.mchost.util.NotificationCenter.Item> fresh =
                    new java.util.ArrayList<>();
            for (eu.kodanetwork.mchost.util.NotificationCenter.Item item : items) {
                if (item.id == null || item.id.equals(lastSeen)) break;
                if (!item.read) fresh.add(item);
            }

            // newest first, at most three at once so a broadcast cannot flood the shade
            int posted = 0;
            for (int i = fresh.size() - 1; i >= 0 && posted < 3; i--) {
                eu.kodanetwork.mchost.util.NotificationCenter.Item item = fresh.get(i);
                if (muted.contains(item.kind.toUpperCase(java.util.Locale.ROOT))) continue;
                notifyInbox(item);
                posted++;
            }
            eu.kodanetwork.mchost.util.NotificationCenter.rememberLastId(this, newestId);
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaNotifications",
                    "inbox check failed: " + e.getMessage());
        }
    }

    /** one local notification, the tap opens the inbox (the row then follows its deep link). */
    private void notifyInbox(eu.kodanetwork.mchost.util.NotificationCenter.Item item) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            String channel = item.isImportant() ? "koda_notifications_important" : "koda_notifications";
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        "koda_notifications", getString(R.string.notif_new_channel),
                        android.app.NotificationManager.IMPORTANCE_DEFAULT));
                android.app.NotificationChannel important = new android.app.NotificationChannel(
                        "koda_notifications_important", getString(R.string.notif_new_channel),
                        android.app.NotificationManager.IMPORTANCE_HIGH);
                important.enableVibration(true);
                nm.createNotificationChannel(important);
            }

            android.content.Intent open = new android.content.Intent(
                    this, eu.kodanetwork.mchost.ui.NotificationsActivity.class);
            open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this,
                    item.id.hashCode(), open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);

            android.app.Notification.Builder builder = new android.app.Notification.Builder(this, channel)
                    .setContentTitle(item.title)
                    .setContentText(item.body)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(item.body));
            if (item.isImportant()) {
                builder.setPriority(android.app.Notification.PRIORITY_HIGH);
            }
            nm.notify(item.id.hashCode(), builder.build());
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaNotifications",
                    "notify failed: " + e.getMessage());
        }
    }

    private String postRpc(String rpc, org.json.JSONObject body) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/" + rpc).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("apikey", SUPABASE_KEY);
        conn.setRequestProperty("Authorization", "Bearer " + SUPABASE_KEY);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setDoOutput(true);
        conn.getOutputStream().write(body.toString().getBytes("UTF-8"));
        int code = conn.getResponseCode();
        try (java.util.Scanner sc = new java.util.Scanner(
                code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream()).useDelimiter("\\A")) {
            return sc.hasNext() ? sc.next() : "";
        }
    }

    private long parseIsoTime(String iso) {
        if (iso == null || iso.isEmpty()) return -1L;
        try {
            return java.time.Instant.parse(iso).toEpochMilli();
        } catch (Exception e) {
            try {
                return java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli();
            } catch (Exception e2) {
                return -1L;
            }
        }
    }

    /** the tap opens the ticket right away, no hunting through the list. */
    private void notifyTicketAnswer(String title, String ticketId, String type, String status) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        TICKET_CHANNEL, "Support answers", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.content.Intent open = new android.content.Intent(
                    this, eu.kodanetwork.mchost.ui.SupportChatActivity.class);
            open.putExtra("TICKET_ID", ticketId);
            open.putExtra("TICKET_TITLE", title);
            open.putExtra("TICKET_STATUS", status);
            open.putExtra("TICKET_TYPE", type);
            open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this,
                    ticketId.hashCode(), open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification n = new android.app.Notification.Builder(this, TICKET_CHANNEL)
                    .setContentTitle(getString(R.string.ticket_reply_title))
                    .setContentText(title)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(ticketId.hashCode(), n);
        } catch (Exception e) {
            eu.kodanetwork.mchost.util.AppLogger.log("KodaTickets", "notify failed: " + e.getMessage());
        }
    }

    /**
     * deletes every TAB jar except the one that was just installed. a server that once
     * used the bundled TAB.jar otherwise keeps both files after an update, and Bukkit
     * refuses to load the same plugin twice.
     */
    private void removeOtherTabJars(ServerInstance srv, File pDir, File keep) {
        boolean pluginServer = eu.kodanetwork.mchost.util.ModrinthHelper.isPluginServer(srv);
        File[] dirs = { new File(srv.getServerDir(), pluginServer ? "plugins" : "mods"), pDir };
        for (File dir : dirs) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName().toLowerCase();
                // the bundled name and the ones Modrinth ships ("TAB v6.2.0 - ...").
                // anything else, TAB-Bridge for example, is a different plugin and stays.
                boolean isTab = n.equals("tab.jar") || n.startsWith("tab v");
                if (!isTab) continue;
                if (keep != null && f.getAbsolutePath().equals(keep.getAbsolutePath())) continue;
                f.delete();
            }
        }
    }

    /**
     * Finds libjvm.so inside an extracted runtime. Every build lays it out differently:
     * the newer ones keep it flat in lib/server, the java 8 build for android puts it
     * under lib/aarch64/server, and some dailies nest the whole jdk one level deeper.
     */
    private File findLibJvm(File jvmDir) {
        File[] flat = {
            new File(jvmDir, "lib/server/libjvm.so"),
            new File(jvmDir, "jre/lib/server/libjvm.so"),
            new File(jvmDir, "lib/aarch64/server/libjvm.so"),
            new File(jvmDir, "lib/arm64/server/libjvm.so"),
            new File(jvmDir, "jre21-x86_64-20231011/lib/server/libjvm.so"),
        };
        for (File f : flat) {
            if (f.exists()) return f;
        }
        File[] children = jvmDir.listFiles();
        if (children == null) return null;
        for (File child : children) {
            if (!child.isDirectory()) continue;
            File nested = findLibJvmFlat(child);
            if (nested != null) return nested;
        }
        return null;
    }

    private File findLibJvmFlat(File root) {
        File[] direct = {
            new File(root, "lib/server/libjvm.so"),
            new File(root, "jre/lib/server/libjvm.so"),
        };
        for (File f : direct) {
            if (f.exists()) return f;
        }
        // the java 8 layout: lib/<arch>/server/libjvm.so
        File lib = new File(root, "lib");
        File[] archDirs = lib.listFiles();
        if (archDirs != null) {
            for (File arch : archDirs) {
                if (!arch.isDirectory()) continue;
                File cand = new File(arch, "server/libjvm.so");
                if (cand.exists()) return cand;
            }
        }
        return null;
    }

    private void ensurePluginsInstalled(ServerInstance srv, File pDir) {
        if (srv.getType() == ServerInstance.Type.PAPER || srv.getType() == ServerInstance.Type.PURPUR || srv.getType() == ServerInstance.Type.FOLIA) {
            log(srv.getId(), getString(R.string.con_installing_plugin, "KodaTransferPlugin"));
            File sysDir = new File(srv.getServerDir(), ".sys");
            sysDir.mkdirs();
            extractPlugin(sysDir, "koda_transfer.jar", "koda_core.jar");
            // the old name from earlier installs has to go
            new File(pDir, "KodaTransferPlugin.jar").delete();
        }

        // modded servers cannot load a bukkit plugin, so they get the mod twin of
        // koda transfer: same jobs, same map file, one build per loader
        installTransferMod(srv);


        if (!hasInternet()) return; // the remaining add-ons are fetched from remote catalogs

        // chunky has to be in the folder before the server boots: a plugin that arrives while
        // it runs is never loaded, which is exactly why "chunky start" did nothing
        if (srv.isPregenerate() && !srv.isPregenerateDone()) {
            boolean chunkyThere = hasChunky(new File(srv.getServerDir(), "plugins"))
                    || hasChunky(new File(srv.getServerDir(), "mods"));
            if (!chunkyThere) {
                log(srv.getId(), getString(R.string.con_installing_chunky_pregen));
                File chunky = eu.kodanetwork.mchost.util.ModrinthHelper.autoDownloadSync("chunky", srv);
                if (chunky != null) {
                    log(srv.getId(), getString(R.string.con_chunky_ready, chunky.getName()));
                } else {
                    log(srv.getId(), getString(R.string.con_chunky_not_installed));
                }
            }
        }

        if (srv.isAutoSetup() && srv.getAiPrompt().isEmpty()) {
            log(srv.getId(), getString(R.string.con_installing_plugin, "TAB"));
            // live from Modrinth, picked for the server's Minecraft version and loader.
            // the bundled jar below is only the offline fallback.
            File tabJar = eu.kodanetwork.mchost.util.ModrinthHelper.autoDownloadSync("gG7VFbG0", srv);
            if (tabJar != null && tabJar.exists()) {
                log(srv.getId(), getString(R.string.con_tab_file, tabJar.getName()));
            } else {
                boolean modded = srv.getType() == ServerInstance.Type.FABRIC
                        || srv.getType() == ServerInstance.Type.FORGE
                        || srv.getType() == ServerInstance.Type.NEOFORGE;
                String an = modded ? "tab_forge.jar" : "tab_paper.jar";
                try (InputStream is = getAssets().open(an);
                     java.io.FileOutputStream os = new java.io.FileOutputStream(new File(pDir, "TAB.jar"))) {
                    byte[] b = new byte[8192];
                    int r;
                    while ((r = is.read(b)) != -1) os.write(b, 0, r);
                } catch (IOException e) { Log.e(TAG, "Failed to extract TAB", e); }
                log(srv.getId(), getString(R.string.con_tab_bundled));
            }
            // exactly one TAB jar may sit in that folder or the server refuses to load it.
            removeOtherTabJars(srv, pDir, tabJar);
            
            if (srv.getType() == ServerInstance.Type.PAPER || srv.getType() == ServerInstance.Type.PURPUR || srv.getType() == ServerInstance.Type.FOLIA) {
                log(srv.getId(), getString(R.string.con_installing_plugin, "LuckPerms + PlaceholderAPI"));
                extractPlugin(pDir, "luckperms.jar", "LuckPerms.jar");
                extractPlugin(pDir, "papi.jar", "PlaceholderAPI.jar");
            }
        }

        boolean isModded = srv.getType() == ServerInstance.Type.FABRIC || srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE;

        if (!isModded) {
            if (srv.isBedrockSupport()) {
                File geyserJar = new File(pDir, "Geyser.jar");
                File floodgateJar = new File(pDir, "Floodgate.jar");
                // existing installs may still carry a pre-NetherNet Geyser jar. the marker
                // records the build our Android native was generated against, so those
                // servers get a fresh download instead of failing silently.
                File marker = new File(srv.getServerDir(), "plugins/KodaDash/geyser-native.txt");
                String pinned = "2.12.1/1317";
                boolean currentNative = false;
                if (marker.isFile()) {
                    try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(marker))) {
                        String line = reader.readLine();
                        currentNative = line != null && pinned.equals(line.trim());
                    } catch (Exception ignored) {}
                }
                if (!geyserJar.exists() || !floodgateJar.exists() || !currentNative) {
                    log(srv.getId(), getString(R.string.con_bedrock_download));
                    if (!downloadFromGeyserCdn(srv.getId(), "geyser", geyserJar, srv)) {
                        downloadFromModrinth(srv.getId(), "geyser", srv, geyserJar);
                    }
                    stripNativeLibsFromJar(geyserJar);
                    if (!downloadFromGeyserCdn(srv.getId(), "floodgate", floodgateJar, srv)) {
                        downloadFromModrinth(srv.getId(), "floodgate", srv, floodgateJar);
                    }
                    stripNativeLibsFromJar(floodgateJar);
                    if (geyserJar.isFile() && floodgateJar.isFile()) {
                        try {
                            marker.getParentFile().mkdirs();
                            write(marker, pinned + "\n");
                        } catch (Exception ignored) {}
                    }
                    log(srv.getId(), getString(R.string.con_bedrock_download_done));
                }
            }

        }

        // voice chat is a plugin on Paper and a mod on Fabric/Forge, so it is installed
        // for both; Modrinth serves the matching loader for this server type.
        if (srv.isVoicechat()) {
            File vcJar = new File(pDir, "Voicechat.jar");
            if (!vcJar.exists()) {
                log(srv.getId(), getString(R.string.con_voicechat_download));
                downloadFromModrinth(srv.getId(), "simple-voice-chat", srv, vcJar);
                stripNativeLibsFromJar(vcJar);
                log(srv.getId(), getString(R.string.con_voicechat_download_done));
            }
        }
    }

    private void extractPlugin(File pDir, String assetName, String targetName) {
        try (InputStream is = getAssets().open(assetName);
             java.io.FileOutputStream os = new java.io.FileOutputStream(new File(pDir, targetName))) {
            byte[] b = new byte[8192];
            int r;
            while ((r = is.read(b)) != -1) os.write(b, 0, r);
        } catch (IOException e) { Log.e(TAG, "Failed to extract " + assetName, e); }
    }

    /**
     * geyser and floodgate only pair up when both carry the same 16 byte key, so keep one
     * copy in the floodgate folder and hand the same bytes to both. a fresh install gets
     * random bytes instead of the fixed apk asset, an install with an existing key keeps it.
     */
    private byte[] ensureBedrockKey(File pluginsDir) {
        File keyFile = new File(new File(pluginsDir, "floodgate"), "key.pem");
        if (keyFile.isFile() && keyFile.length() > 0) {
            byte[] existing = new byte[(int) keyFile.length()];
            try (java.io.FileInputStream in = new java.io.FileInputStream(keyFile)) {
                int off = 0;
                while (off < existing.length) {
                    int r = in.read(existing, off, existing.length - off);
                    if (r < 0) break;
                    off += r;
                }
                if (off == existing.length) return existing;
            } catch (Exception e) {
                Log.w(TAG, "Could not read the existing bedrock key, generating a new one", e);
            }
        }
        byte[] key = new byte[16];
        new java.security.SecureRandom().nextBytes(key);
        try {
            keyFile.getParentFile().mkdirs();
            try (java.io.FileOutputStream os = new java.io.FileOutputStream(keyFile)) {
                os.write(key);
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not store the bedrock key", e);
        }
        return key;
    }

    /**
     * Geyser's NetherNet transport needs a native libdatachannel build for the phone.
     * The jar only carries desktop natives, so we ship our own arm64 build in the assets
     * and extract it once per app version. The path is handed to the JVM through
     * libdatachannel.native.datachannel-java.path, which the library loads before it
     * tries System.loadLibrary.
     */
    private File ensureNetherNetNative() {
        try {
            File dir = new File(getFilesDir(), "nethernet");
            File out = new File(dir, "libdatachannel-java.so");
            int version = eu.kodanetwork.mchost.BuildConfig.VERSION_CODE;
            boolean stale = getSharedPreferences("koda_prefs", MODE_PRIVATE)
                    .getInt("nethernet_native_version", 0) != version;
            if (!out.isFile() || out.length() < 1024 * 1024 || stale) {
                dir.mkdirs();
                try (java.io.InputStream in = getAssets().open("nethernet/arm64-v8a/libdatachannel-java.so");
                     java.io.FileOutputStream os = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
                out.setReadable(true, false);
                out.setExecutable(true, false);
                getSharedPreferences("koda_prefs", MODE_PRIVATE).edit()
                        .putInt("nethernet_native_version", version).apply();
            }
            return out;
        } catch (Exception e) {
            Log.e(TAG, "Could not install the NetherNet native", e);
            return null;
        }
    }

    /**
     * the JVM flags that make Geyser use our Android libdatachannel build. libc=glibc is
     * only the selector name for the linux-aarch64 slot; the actual file is the Android
     * build above. geyserTransport pins the transport even on older config files.
     */
    private String netherNetJvmArgs(ServerInstance srv, String id) {
        if (!srv.isBedrockSupport()) return "";
        File nativeLib = ensureNetherNetNative();
        if (nativeLib == null) {
            log(id, getString(R.string.con_nethernet_native_missing));
            return "";
        }
        return "-Dlibdatachannel.libc=glibc -Dlibdatachannel.native.datachannel-java.path="
                + nativeLib.getAbsolutePath() + " -DgeyserTransport=nethernet ";
    }

    private void stripNativeLibsFromJar(File jarFile) {
        if (!jarFile.exists()) return;
        File tempFile = new File(jarFile.getAbsolutePath() + ".tmp");
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.FileInputStream(jarFile));
             java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(tempFile))) {
            
            java.util.zip.ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().endsWith(".so") || entry.getName().endsWith(".dll") || entry.getName().endsWith(".dylib")) {
                    zis.closeEntry();
                    continue; // native libs out, they cannot load on Android
                }
                zos.putNextEntry(new java.util.zip.ZipEntry(entry.getName()));
                int len;
                while ((len = zis.read(buffer)) > 0) {
                    zos.write(buffer, 0, len);
                }
                zos.closeEntry();
                zis.closeEntry();
            }
        } catch (Exception e) {
            android.util.Log.e("KodaServerService", "Failed to strip native libs from " + jarFile.getName(), e);
            tempFile.delete();
            return;
        }
        if (tempFile.exists()) {
            jarFile.delete();
            tempFile.renameTo(jarFile);
        }
    }

    private void downloadPlugin(String id, String url, File target) {
        exec.submit(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                try (InputStream is = c.getInputStream();
                     java.io.FileOutputStream os = new java.io.FileOutputStream(target)) {
                    byte[] b = new byte[8192];
                    int r;
                    while ((r = is.read(b)) != -1) os.write(b, 0, r);
                }
            } catch (Exception e) {
                log(id, getString(R.string.con_plugin_download_failed, target.getName()));
            }
        });
    }

    private void writeTabConfig(ServerInstance srv, File dir) throws IOException {
        File tabDir = new File(new File(dir, "plugins"), "TAB");
        tabDir.mkdirs();
        String theme = srv.getThemeColor();
        if (theme == null || theme.isEmpty()) theme = "#FF6B00";
        String domain = srv.getSubdomain() + "." + srv.getBaseDomain();
        String sName = srv.getName().toUpperCase();

        String config =
            "header-footer:\n" +
            "  enabled: true\n" +
            "  designs:\n" +
            "    default:\n" +
            "      header:\n" +
            "        - ' '\n" +
            "        - '<" + theme + "><bold>" + sName + "</bold></#FFFFFF>'\n" +
            "        - '&8  \u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500  '\n" +
            "        - '&7Welcome, &f%player%&7! (&f%online%&7 online)'\n" +
            "        - ' '\n" +
            "      footer:\n" +
            "        - ' '\n" +
            "        - '<" + theme + ">&l" + domain + "</" + theme + ">'\n" +
            "        - '&7Ping: &f%ping%ms &8| &7TPS: &f%tps%'\n" +
            "        - ' '\n" +
            "tablist-name-formatting:\n" +
            "  enabled: true\n" +
            "  disable-condition: '%world%=disabledworld'\n" +
            "scoreboard-teams:\n" +
            "  enabled: true\n" +
            "  enable-collision: true\n" +
            "  invisible-nametags: false\n" +
            "  sorting-types:\n" +
            "    - 'GROUPS:owner,admin,mod,helper,builder,vip,default'\n" +
            "    - 'PLACEHOLDER_A_TO_Z:%player%'\n" +
            "  case-sensitive-sorting: true\n" +
            "  can-see-friendly-invisibles: false\n" +
            "  disable-condition: '%world%=disabledworld'\n" +
            "playerlist-objective:\n" +
            "  enabled: true\n" +
            "  value: '%ping%'\n" +
            "  fancy-value: '&7Ping: &f%ping%'\n" +
            "  title: 'TAB'\n" +
            "  render-type: INTEGER\n" +
            "  disable-condition: '%world%=disabledworld'\n" +
            "belowname-objective:\n" +
            "  enabled: false\n" +
            "prevent-spectator-effect:\n" +
            "  enabled: false\n" +
            "bossbar:\n" +
            "  enabled: false\n" +
            "scoreboard:\n" +
            "  enabled: true\n" +
            "  toggle-command: /sb\n" +
            "  remember-toggle-choice: false\n" +
            "  hidden-by-default: false\n" +
            "  delay-on-join-milliseconds: 0\n" +
            "  scoreboards:\n" +
            "    main:\n" +
            "      title: '<" + theme + ">&l" + sName + "</" + theme + ">'\n" +
            "      lines:\n" +
            "        - '  &7%statistic_hours_played%h playtime'\n" +
            "        - ''\n" +
            "        - ' <" + theme + ">● &f%player% &7(❤ %player_health%)</" + theme + ">'\n" +
            "        - ' &f\u25cf Rank: %luckperms_prefix%'\n" +
            "        - ''\n" +
            "        - '      &8\u25ac \u25ad \u25ac \u25ad \u25ac \u25ad \u25ac'\n" +
            "        - '    <" + theme + ">\u00bb &7Ping: &f%ping%ms</" + theme + ">'\n" +
            "        - '    <" + theme + ">\u00bb &7Memory: &f%memory-used%MB</" + theme + ">'\n" +
            "        - ''\n" +
            "        - ' <" + theme + ">\u25cf &fPlayers: &7%online%</" + theme + ">'\n" +
            "        - ' &f\u25cf Server: &aOnline'\n" +
            "        - ''\n" +
            "        - '<" + theme + ">" + domain + "</" + theme + ">'\n" +
            "layout:\n" +
            "  enabled: false\n" +
            "ping-spoof:\n" +
            "  enabled: false\n" +
            "global-playerlist:\n" +
            "  enabled: false\n" +
            "placeholders:\n" +
            "  date-format: dd.MM.yyyy\n" +
            "  time-format: '[HH:mm:ss]'\n" +
            "  time-offset: 0\n" +
            "  register-tab-expansion: false\n" +
            "placeholder-refresh-intervals:\n" +
            "  default-refresh-interval: 500\n" +
            "  '%ping%': 500\n" +
            "  '%player_health%': 200\n" +
            "  '%luckperms_prefix%': 1000\n" +
            "  '%statistic_hours_played%': 5000\n" +
            "  '%memory-used%': 1000\n" +
            "assign-groups-by-permissions: false\n" +
            "primary-group-finding-list:\n" +
            "  - Owner\n" +
            "  - Admin\n" +
            "  - Mod\n" +
            "  - Helper\n" +
            "  - default\n" +
            "permission-refresh-interval: 1000\n" +
            "debug: false\n" +
            "per-world-playerlist:\n" +
            "  enabled: false\n" +
            "use-online-uuid-in-tablist: true\n" +
            "components:\n" +
            "  minimessage-support: true\n" +
            "  disable-shadow-for-heads: true\n" +
            "config-version: 6\n";

        write(new File(tabDir, "config.yml"), config);
    }


    /**
     * pulls a plugin or mod from Modrinth (the right version for the server type,
     * Paper vs Fabric) and renames it to the name the rest of the code expects
     * (writeDynamicPluginConfigs and friends). true on success.
     */
    /**
     * geyser and floodgate come from the geysermc cdn: modrinth only carries their mod builds,
     * the spigot jars a paper server needs live on download.geysermc.org. the newest version
     * plus the spigot artifact works across server versions.
     */
    private boolean downloadFromGeyserCdn(String id, String project, File target, ServerInstance srv) {
        try {
            java.net.HttpURLConnection list = (java.net.HttpURLConnection)
                    new java.net.URL("https://download.geysermc.org/v2/projects/" + project).openConnection();
            list.setRequestProperty("User-Agent", "KodaNetwork/3.0");
            if (list.getResponseCode() != 200) return false;
            String body = new java.util.Scanner(list.getInputStream()).useDelimiter("\\A").next();
            org.json.JSONArray versions = new org.json.JSONObject(body).optJSONArray("versions");
            if (versions == null || versions.length() == 0) return false;
            String newest = versions.getString(versions.length() - 1);
            // our shipped NetherNet native matches the 2.12.1 JNI interface. a newer Geyser
            // can change those methods, so stay on the pinned version until the native is rebuilt.
            if ("geyser".equals(project)) {
                for (int i = versions.length() - 1; i >= 0; i--) {
                    if ("2.12.1".equals(versions.getString(i))) {
                        newest = "2.12.1";
                        break;
                    }
                }
            }

            // the newest build number, its metadata carries the sha256 of the artifact
            String base = "https://download.geysermc.org/v2/projects/" + project + "/versions/" + newest;
            org.json.JSONArray builds = new org.json.JSONObject(fetchText(base + "/builds")).optJSONArray("builds");
            if (builds == null || builds.length() == 0) return false;
            int buildNumber = builds.getJSONObject(builds.length() - 1).getInt("build");
            // build 1317 is the one our Android libdatachannel interface was generated
            // against; a later build may rename or add JNI methods and break NetherNet.
            if ("geyser".equals(project)) {
                boolean pinnedFound = false;
                for (int i = builds.length() - 1; i >= 0; i--) {
                    if (builds.getJSONObject(i).optInt("build", 0) == 1317) {
                        buildNumber = 1317;
                        pinnedFound = true;
                        break;
                    }
                }
                if (!pinnedFound) {
                    log(id, "Geyser 2.12.1 build 1317 is not available, keeping the installed jar");
                    return false;
                }
            }
            String sha256 = "";
            try {
                org.json.JSONObject meta = new org.json.JSONObject(fetchText(base + "/builds/" + buildNumber));
                org.json.JSONObject spigot = meta.optJSONObject("downloads") != null
                        ? meta.getJSONObject("downloads").optJSONObject("spigot") : null;
                if (spigot != null) {
                    String sha = spigot.optString("sha256", "");
                    if (sha.matches("[0-9a-fA-F]{64}")) sha256 = sha;
                }
            } catch (Exception ignored) { /* download still runs, just unverified */ }

            String url = base + "/builds/" + buildNumber + "/downloads/spigot";
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setRequestProperty("User-Agent", "KodaNetwork/3.0");
            if (c.getResponseCode() != 200) return false;
            target.getParentFile().mkdirs();
            try (java.io.InputStream in = c.getInputStream();
                 java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            if (target.length() > 100000) {
                if (!sha256.isEmpty()) {
                    String actual = eu.kodanetwork.mchost.util.DownloadVerifier.hashHex(target, "SHA-256");
                    if (!eu.kodanetwork.mchost.util.DownloadVerifier.matches(sha256, actual)) {
                        //noinspection ResultOfMethodCallIgnored
                        target.delete();
                        log(id, getString(R.string.con_checksum_mismatch));
                        return false;
                    }
                    log(id, getString(R.string.con_checksum_verified, "SHA-256"));
                }
                srv.pluginSources.put(target.getName(), "download.geysermc.org");
                log(id, getString(R.string.con_downloaded_from_geyser, target.getName()));
                return true;
            }
        } catch (Exception e) {
            Log.w(TAG, "GeyserMC download failed for " + project + ": " + e.getMessage());
        }
        return false;
    }

    /** small text fetch for the geyser cdn metadata. */
    private static String fetchText(String url) throws IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setRequestProperty("User-Agent", "KodaNetwork/3.0");
        try (java.io.InputStream is = c.getInputStream()) {
            return new java.util.Scanner(is).useDelimiter("\\A").next();
        } finally {
            c.disconnect();
        }
    }

    private boolean downloadFromModrinth(String id, String slug, ServerInstance srv, File target) {
        try {
            File downloaded = eu.kodanetwork.mchost.util.ModrinthHelper.autoDownloadSync(slug, srv);
            if (downloaded != null && downloaded.exists()) {
                if (!downloaded.getAbsolutePath().equals(target.getAbsolutePath())) {
                    target.delete();
                    downloaded.renameTo(target);
                }
                srv.pluginSources.put(target.getName(), "Modrinth \u00b7 " + slug);
                log(id, getString(R.string.con_downloaded_from_modrinth, target.getName()));
                return true;
            }
        } catch (Exception e) {
            Log.w(TAG, "Modrinth download failed for " + slug + ": " + e.getMessage());
        }
        return false;
    }

    private void writeFrpcConfig(ServerInstance s, File dir) throws IOException {
        if (s.localTest) return;
        String resolvedHost = BORE_HOST;
        try {
            resolvedHost = java.net.InetAddress.getByName(BORE_HOST).getHostAddress();
        } catch (Exception e) {}

        String randSuffix = Integer.toHexString((int)(Math.random() * 0xFFFFF));
        String toml = "serverAddr = \"" + resolvedHost + "\"\n" +
            "serverPort = 7000\n" +
            "loginFailExit = false\n" +
            // an aggressive heartbeat: idle NAT and relay kills are prevented, or at
            // least spotted within seconds instead of silently dropping the tunnel
            "transport.heartbeatInterval = 10\n" +
            "transport.heartbeatTimeout = 30\n" +
            // pre-warmed connections, so a join right after a blip does not wait for a fresh one
            "transport.poolCount = 2\n" +
            "auth.method = \"token\"\n" +
            "auth.token = \"" + getFrpcTokenFromServer() + "\"\n\n" +
            "[[proxies]]\n" +
            "name = \"mc-java-" + s.getId().substring(0, 4) + "-" + randSuffix + "\"\n" +
            "type = \"tcp\"\n" +
            "localIP = \"127.0.0.1\"\n" +
            "localPort = " + s.getPort() + "\n" +
            "remotePort = " + s.getPort() + "\n";

        if (s.isBedrockSupport() && s.getBedrockPort() > 0) {
            // NetherNet needs both: TCP for signaling and UDP for the WebRTC gameplay stream
            toml += "\n[[proxies]]\n" +
                "name = \"mc-bedrock-signal-" + s.getId().substring(0, 4) + "-" + randSuffix + "\"\n" +
                "type = \"tcp\"\n" +
                "localIP = \"127.0.0.1\"\n" +
                "localPort = " + s.getBedrockPort() + "\n" +
                "remotePort = " + s.getBedrockPort() + "\n";
            toml += "\n[[proxies]]\n" +
                "name = \"mc-bedrock-" + s.getId().substring(0, 4) + "-" + randSuffix + "\"\n" +
                "type = \"udp\"\n" +
                "localIP = \"127.0.0.1\"\n" +
                "localPort = " + s.getBedrockPort() + "\n" +
                "remotePort = " + s.getBedrockPort() + "\n";
        }
        
        if (s.isVoicechat() && s.getVoicechatPort() > 0) {
            // UDP for normal players plus TCP as a fallback (Simple Voice Chat falls back
            // to TCP when UDP fails, NAT loopback on the same device for example)
            toml += "\n[[proxies]]\n" +
                "name = \"mc-vc-" + s.getId().substring(0, 4) + "-" + randSuffix + "\"\n" +
                "type = \"udp\"\n" +
                "localIP = \"127.0.0.1\"\n" +
                "localPort = " + s.getVoicechatPort() + "\n" +
                "remotePort = " + s.getVoicechatPort() + "\n";
        }

        if (s.isKodadashSupport() && s.getKodadashPort() > 0) {
            toml += "\n[[proxies]]\n" +
                "name = \"mc-dash-" + s.getId().substring(0, 4) + "-" + randSuffix + "\"\n" +
                "type = \"tcp\"\n" +
                "localIP = \"127.0.0.1\"\n" +
                "localPort = " + KodaDashRuntime.port(s) + "\n" +
                "remotePort = " + s.getKodadashPort() + "\n";
        }

        write(new File(dir, ".frpc.toml"), toml);
    }


    /** finds the device's LAN ip, needed for the voicechat host and local players. */
    private String getDeviceLanIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> interfaces = java.net.NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                java.net.NetworkInterface ni = interfaces.nextElement();
                if (ni.isLoopback() || !ni.isUp()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress addr = addrs.nextElement();
                    if (addr instanceof java.net.Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "LAN IP lookup failed", e);
        }
        return "127.0.0.1"; // no usable interface, loopback it is
    }

    private void writeDynamicPluginConfigs(ServerInstance srv, File serverDir) {
        File pluginsDir = new File(serverDir, "plugins");
        pluginsDir.mkdirs();

        boolean hasGeyser = srv.isBedrockSupport() || new File(pluginsDir, "Geyser.jar").exists() || new File(pluginsDir, "Geyser-Spigot.jar").exists();
        boolean hasFloodgate = srv.isBedrockSupport() || new File(pluginsDir, "Floodgate.jar").exists() || new File(pluginsDir, "floodgate-bukkit.jar").exists();

        if (hasGeyser && srv.getBedrockPort() > 0) {
            File geyserDir = new File(pluginsDir, "Geyser-Spigot");
            if (!new File(geyserDir, ".manual_override").exists()) {
                try {
                    geyserDir.mkdirs();
                    String bedrockHost = srv.getJoinAddress();
                    int hostColon = bedrockHost == null ? -1 : bedrockHost.indexOf(':');
                    if (hostColon > 0) bedrockHost = bedrockHost.substring(0, hostColon);
                    if (bedrockHost == null || bedrockHost.isEmpty()) {
                        bedrockHost = srv.getSubdomain() + "." + srv.getBaseDomain();
                    }
                    String advertise = bedrockHost + ":" + srv.getBedrockPort();
                    String geyserConfig = readAsset("geyser_config.yml")
                        .replace("{GEYSER_PORT}", String.valueOf(srv.getBedrockPort()))
                        .replace("{SERVER_PORT}", String.valueOf(srv.getPort()))
                        .replace("{BEDROCK_ADVERTISE}", advertise)
                        .replace("{VPS_IP}", eu.kodanetwork.mchost.security.PraetorSecurity.getBoreIp());
                    write(new File(geyserDir, "config.yml"), geyserConfig);
                    write(new File(geyserDir, "key.pem"), ensureBedrockKey(pluginsDir));
                } catch (Exception e) { Log.e(TAG, "Failed to write Geyser config", e); }
            }
        }

        if (hasFloodgate) {
            File floodgateDir = new File(pluginsDir, "floodgate");
            if (!new File(floodgateDir, ".manual_override").exists()) {
                try {
                    floodgateDir.mkdirs();
                    String floodgateConfig = readAsset("floodgate_config.yml");
                    write(new File(floodgateDir, "config.yml"), floodgateConfig);
                    write(new File(floodgateDir, "key.pem"), ensureBedrockKey(pluginsDir));
                } catch (Exception e) { Log.e(TAG, "Failed to write Floodgate config", e); }
            }
        }

        boolean hasVc = srv.isVoicechat() || new File(pluginsDir, "Voicechat.jar").exists() || new File(pluginsDir, "voicechat-bukkit.jar").exists();
        if (hasVc && srv.getVoicechatPort() > 0) {
            File vcDir = KodaDashRuntime.modded(srv) ? new File(serverDir, "config/voicechat")
                    : new File(pluginsDir, "voicechat");
            if (!new File(vcDir, ".manual_override").exists()) {
                try {
                    vcDir.mkdirs();
                    File vcFile = new File(vcDir, "voicechat-server.properties");
                    String relay = eu.kodanetwork.mchost.security.PraetorSecurity.getBoreIp();
                    String host = srv.getVoiceHost().isEmpty() ? relay : srv.getVoiceHost();
                    String config = vcFile.isFile()
                            ? new String(java.nio.file.Files.readAllBytes(vcFile.toPath()), java.nio.charset.StandardCharsets.UTF_8)
                            : readAsset("voicechat-server.properties").replace("{VPS_IP}", relay);
                    // Preserve existing distances, recording preferences and comments on both loaders.
                    StringBuilder next = new StringBuilder();
                    for (String line : config.split("\\r?\\n")) {
                        if (!line.matches("\\s*(port|voice_host)\\s*[:=].*")) next.append(line).append('\n');
                    }
                    next.append("port=").append(srv.getVoicechatPort()).append('\n');
                    next.append("voice_host=").append(host).append('\n');
                    write(vcFile, next.toString());
                } catch (Exception e) { Log.e(TAG, "Failed to write Voicechat config", e); }
            }
        }

    }

    private volatile long lastDeviceInfoWrite = 0L;

    /**
     * Writes the device details that the KodaDash dashboard shows under "Device & host" into
     * plugins/KodaDash/device-info.json. At most once every five minutes - it is the same data
     * on every heartbeat and the file lives on the device's flash storage.
     */
    private void maybeWriteKodaDashDeviceInfo(long totalRamMb, long freeRamMb, int batteryPct, boolean myIsCharging) {
        long now = System.currentTimeMillis();
        if (now - lastDeviceInfoWrite < 5 * 60 * 1000L) return;
        lastDeviceInfoWrite = now;
        try {
            org.json.JSONObject info = new org.json.JSONObject();
            info.put("model", android.os.Build.MODEL);
            info.put("manufacturer", android.os.Build.MANUFACTURER);
            info.put("brand", android.os.Build.BRAND);
            info.put("device", android.os.Build.DEVICE);
            info.put("android", android.os.Build.VERSION.RELEASE);
            info.put("sdk", android.os.Build.VERSION.SDK_INT);
            info.put("totalRamMb", totalRamMb);
            info.put("freeRamMb", freeRamMb);
            info.put("cpuCores", Runtime.getRuntime().availableProcessors());
            info.put("hardware", android.os.Build.HARDWARE);
            info.put("board", android.os.Build.BOARD);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                info.put("soc", android.os.Build.SOC_MODEL + " " + android.os.Build.SOC_MANUFACTURER);
            }
            info.put("batteryPct", batteryPct);
            info.put("charging", myIsCharging);

            // Storage of the volume the servers live on
            try {
                java.io.File dir = android.os.Environment.getDataDirectory();
                long gb = 1024L * 1024L * 1024L;
                info.put("storageTotalGb", Math.round(dir.getTotalSpace() / (double) gb * 10) / 10.0);
                info.put("storageFreeGb", Math.round(dir.getUsableSpace() / (double) gb * 10) / 10.0);
            } catch (Exception ignored) {}

            // Thermal state (Android 10+) - shows whether the phone is throttling
            try {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                    if (pm != null) info.put("thermalStatus", pm.getCurrentThermalStatus());
                }
            } catch (Exception ignored) {}

            info.put("updatedAt", now);

            for (ServerInstance srv : ServerRepo.get(this).all()) {
                boolean forgeMod = KodaDashRuntime.modded(srv);
                if (!srv.isKodadashSupport()) continue;
                java.io.File folder = KodaDashRuntime.data(srv);
                if (!folder.exists() && !folder.mkdirs()) continue;
                write(new java.io.File(folder, "device-info.json"), info.toString());

                // the mod dashboard browses Modrinth and CurseForge itself, so it needs the
                // same API key the app uses. the file is blocked in the dashboard's file API.
                if (forgeMod && !eu.kodanetwork.mchost.BuildConfig.CURSEFORGE_API_KEY.isEmpty()) {
                    write(new java.io.File(folder, "curseforge.key"),
                            eu.kodanetwork.mchost.BuildConfig.CURSEFORGE_API_KEY);
                }

                // the MCP prompt needs to know the public address and the app version.
                // local Bukkit values stay authoritative in the plugin; this file is
                // the app/cloud mirror and is labelled as such.
                try {
                    org.json.JSONObject serverInfo = new org.json.JSONObject();
                    serverInfo.put("host", srv.getSubdomain());
                    serverInfo.put("baseDomain", srv.getBaseDomain());
                    serverInfo.put("joinAddress", srv.getJoinAddress());
                    serverInfo.put("kodadashPort", srv.getKodadashPort());
                    serverInfo.put("kodadashHttps",
                            eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("kodadash_https", false));
                    serverInfo.put("appVersion", eu.kodanetwork.mchost.BuildConfig.VERSION_NAME);
                    serverInfo.put("updatedAt", now);
                    write(new java.io.File(folder, "server-info.json"), serverInfo.toString());
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not write device info", e);
        }
    }

    private int allocatePortSync(ServerInstance srv, String type, int min, int max) {
        try {
            return new SupabaseFunctionsClient(this).allocatePort("", srv.getSubdomain(), type);
        } catch (Exception e) {
            log(srv.getId(), getString(R.string.con_port_allocation_failed, e.getMessage()));
            return getFreePort(min, max);
        }
    }

    private int getFreePort(int min, int max) {
        for (int i = 0; i < 50; i++) {
            int p = (int)(Math.random() * (max - min)) + min;
            try (java.net.ServerSocket s = new java.net.ServerSocket(p);
                 java.net.DatagramSocket d = new java.net.DatagramSocket(p)) {
                return p;
            } catch (Exception ignored) {}
        }
        return min + (int)(Math.random() * 1000);
    }

    private String readAsset(String assetName) {
        try (InputStream is = getAssets().open(assetName);
             BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append("\n");
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void writeEula(File dir) throws IOException {
        write(new File(dir, "eula.txt"), "eula=true");
    }

    private void deleteRecursive(File fileOrDirectory, boolean deleteRoot) {
        if (fileOrDirectory.isDirectory()) {
            File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child, true);
                }
            }
        }
        if (deleteRoot) fileOrDirectory.delete();
    }

    private void writePaperOptimizationConfigs(ServerInstance srv, File dir) {
        // Paper and friends only, the others never read these files
        if (srv.getType() != ServerInstance.Type.PAPER && srv.getType() != ServerInstance.Type.PURPUR && srv.getType() != ServerInstance.Type.FOLIA) return;
        
        try {
            // the Paper global config
            File configDir = new File(dir, "config");
            configDir.mkdirs();
            File paperGlobal = new File(configDir, "paper-global.yml");
            if (!paperGlobal.exists()) {
                String config = 
                    "# Paper Global Configuration - Optimized for Mobile\n" +
                    "_version: 29\n" +
                    "chunk-system:\n" +
                    "  gen-parallelism: default\n" +
                    "  io-threads: 2\n" +
                    "  worker-threads: 2\n" +
                    "misc:\n" +
                    "  max-joins-per-tick: 3\n" +
                    "  fix-entity-position-desync: true\n" +
                    "  use-alternative-luck-formula: true\n" +
                    "packet-limiter:\n" +
                    "  kick-message: '<red>Too many packets!'\n" +
                    "  limits:\n" +
                    "    all:\n" +
                    "      interval: 7.0\n" +
                    "      max-packet-rate: 500.0\n" +
                    "watchdog:\n" +
                    "  early-warning-delay: 180000\n" +
                    "  early-warning-every: 120000\n";
                write(paperGlobal, config);
            }
            
            // the Paper world defaults
            File paperWorld = new File(configDir, "paper-world-defaults.yml");
            if (!paperWorld.exists()) {
                String worldConfig =
                    "# Paper World Defaults - Mobile Optimized\n" +
                    "_version: 31\n" +
                    "chunks:\n" +
                    "  auto-save-interval: 6000\n" +
                    "  delay-chunk-unloads-by: 10s\n" +
                    "  max-auto-save-chunks-per-tick: 8\n" +
                    "  prevent-moving-into-unloaded-chunks: true\n" +
                    "entities:\n" +
                    "  armor-stands:\n" +
                    "    do-collision-entity-lookups: false\n" +
                    "  spawning:\n" +
                    "    per-player-mob-spawns: true\n" +
                    "    despawn-ranges:\n" +
                    "      monster:\n" +
                    "        hard: 96\n" +
                    "        soft: 28\n" +
                    "      creature:\n" +
                    "        hard: 96\n" +
                    "        soft: 28\n" +
                    "      ambient:\n" +
                    "        hard: 72\n" +
                    "        soft: 28\n" +
                    "      misc:\n" +
                    "        hard: 96\n" +
                    "        soft: 28\n" +
                    "environment:\n" +
                    "  optimize-explosions: true\n" +
                    "  treasure-maps:\n" +
                    "    enabled: true\n" +
                    "    find-already-discovered:\n" +
                    "      loot-tables: true\n" +
                    "      villager-trade: true\n" +
                    "  water-over-lava-flow-speed: 5\n" +
                    "hopper:\n" +
                    "  cooldown-when-full: true\n" +
                    "  disable-move-event: false\n" +
                    "misc:\n" +
                    "  redstone-implementation: ALTERNATE_CURRENT\n" +
                    "  update-pathfinding-on-block-update: false\n" +
                    "tick-rates:\n" +
                    "  behavior:\n" +
                    "    villager:\n" +
                    "      validatenearbypoi: 60\n" +
                    "  container-update: 1\n" +
                    "  grass-spread: 4\n" +
                    "  mob-spawner: 2\n" +
                    "  sensor:\n" +
                    "    villager:\n" +
                    "      secondarypoisensor: 80\n";
                write(paperWorld, worldConfig);
            }
            
            // the spigot config
            File spigotConfig = new File(dir, "spigot.yml");
            if (!spigotConfig.exists()) {
                String spigotYml =
                    "# Spigot Configuration - Mobile Optimized\n" +
                    "world-settings:\n" +
                    "  default:\n" +
                    "    merge-radius:\n" +
                    "      item: 4.0\n" +
                    "      exp: 6.0\n" +
                    "    mob-spawn-range: 6\n" +
                    "    entity-activation-range:\n" +
                    "      animals: 16\n" +
                    "      monsters: 24\n" +
                    "      raiders: 48\n" +
                    "      misc: 8\n" +
                    "      water: 8\n" +
                    "      villagers: 16\n" +
                    "      flying-monsters: 48\n" +
                    "    tick-inactive-villagers: false\n" +
                    "    nerf-spawner-mobs: false\n";
                write(spigotConfig, spigotYml);
            }
            // a default server icon, the app icon scaled to 64x64
            File iconFile = new File(dir, "server-icon.png");
            if (!iconFile.exists()) {
                try {
                    android.graphics.drawable.Drawable d = getPackageManager().getApplicationIcon(getPackageName());
                    android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
                    d.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                    d.draw(canvas);
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(iconFile)) {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Failed to create server-icon.png", e);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to write Paper optimization configs", e);
        }
    }

    private void writeProps(ServerInstance s, File dir) throws IOException { 
        File f = new File(dir, "server.properties");
        java.util.Properties existing = new java.util.Properties();
        if (f.isFile()) try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            existing.load(in);
        }
        java.util.Map<String, String> updates = new java.util.LinkedHashMap<>();
        updates.put("server-port", String.valueOf(s.getPort()));
        updates.put("server-ip", "127.0.0.1");
        // the model keeps what the user typed (ampersands), the file gets the server form
        boolean hexOk = eu.kodanetwork.mchost.util.MinecraftColors.supportsHex(s.getVersion());
        updates.put("motd", eu.kodanetwork.mchost.util.MinecraftColors.toServerMotd(
                s.getMotd() != null ? s.getMotd() : "", hexOk));
        updates.put("accepts-transfers", "true");
        updates.put("gamemode", s.getGamemodePropValue());
        updates.put("difficulty", s.getDifficultyPropValue());
        // forge and neoforge do not act on stdin when the JVM is embedded, so the
        // console talks to them over a local rcon instead
        if (needsRcon(s)) {
            updates.put("enable-rcon", "true");
            updates.put("rcon.port", String.valueOf(s.getRconPort()));
            updates.put("rcon.password", s.getRconPassword());
            updates.put("broadcast-rcon-to-ops", "false");
        } else if (s.getType() == ServerInstance.Type.FABRIC && !s.getRconPassword().isEmpty()) {
            updates.put("enable-rcon", "false");
            updates.put("rcon.password", "");
        }
        updates.put("pvp", String.valueOf(s.isPvp()));
        updates.put("white-list", String.valueOf(s.isWhitelist()));
        updates.put("max-players", String.valueOf(s.getMaxPlayers()));
        // only written when the wizard asked for them, so existing servers keep their values
        if (s.getLevelType() != null && !s.getLevelType().isEmpty()) {
            updates.put("level-type", s.getLevelType());
        }
        if (s.getLevelSeed() != null && !s.getLevelSeed().isEmpty()) {
            updates.put("level-seed", s.getLevelSeed());
        }
        // security and reach from the wizard, only written when it asked for them
        if (s.getOnlineMode() != null && !s.getOnlineMode().isEmpty()) {
            updates.put("online-mode", s.getOnlineMode());
        }
        if (s.getViewDistance() != null && !s.getViewDistance().isEmpty()) {
            updates.put("view-distance", s.getViewDistance());
        }
        
        java.util.Map<String, String> defaults = new java.util.HashMap<>();
        defaults.put("online-mode", "false");
        defaults.put("sync-chunk-writes", "false");
        defaults.put("view-distance", "8");
        defaults.put("simulation-distance", "6");
        defaults.put("spawn-protection", "0");
        defaults.put("max-tick-time", "120000");
        defaults.put("network-compression-threshold", "256");

        for (var entry : defaults.entrySet()) {
            if (!existing.containsKey(entry.getKey())) updates.putIfAbsent(entry.getKey(),entry.getValue());
        }
        s.addTestProperties(updates);
        eu.kodanetwork.mchost.util.PropertyEdits.write(f, updates);
    }

    private void write(File f, String c) throws IOException {
        try (FileWriter fw = new FileWriter(f)) {
            fw.write(c);
        }
    }

    private boolean usesRcon(ServerInstance srv) {
        return needsRcon(srv) && srv.getRconPort() > 0;
    }

    private static boolean needsRcon(ServerInstance srv) {
        return srv.getType() == ServerInstance.Type.FORGE || srv.getType() == ServerInstance.Type.NEOFORGE
                || KodaDashRuntime.portable(srv);
    }

    /**
     * forge and neoforge never see console commands that are written into stdin when the
     * JVM runs embedded, so every one of them gets a local rcon with a random password.
     * only localhost can reach it; the game port is the only one that leaves the phone.
     */
    private void ensureRconConfig(ServerInstance srv) {
        if (!needsRcon(srv)) return;
        boolean changed = false;
        if (srv.getRconPassword().isEmpty()) {
            srv.setRconPassword(java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 20));
            changed = true;
        }
        if (srv.getRconPort() <= 0) {
            int port = allocateRconPort(srv);
            if (port > 0) {
                srv.setRconPort(port);
                changed = true;
            }
        }
        if (changed) eu.kodanetwork.mchost.model.ServerRepo.get(this).update(srv);
    }

    private int allocateRconPort(ServerInstance srv) {
        for (int port = 25575; port < 26000; port++) {
            boolean taken = false;
            for (ServerInstance other : eu.kodanetwork.mchost.model.ServerRepo.get(this).all()) {
                if (other != srv && other.getRconPort() == port) {
                    taken = true;
                    break;
                }
            }
            if (taken) continue;
            try (java.net.ServerSocket probe = new java.net.ServerSocket()) {
                probe.bind(new java.net.InetSocketAddress("127.0.0.1", port));
                return port;
            } catch (Exception ignored) {
                // busy right now, try the next one
            }
        }
        return 0;
    }

    private void write(File f, byte[] b) throws IOException {
        try (java.io.FileOutputStream os = new java.io.FileOutputStream(f)) {
            os.write(b);
        }
    }

    private String readFullFile(File f) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String l;
            while ((l = br.readLine()) != null) sb.append(l).append("\n");
        } catch (Exception ignored) {}
        return sb.toString();
    }

    private void sleep(int ms) {
        try { Thread.sleep(ms); } catch (Exception ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        cancelPendingStarts();
        Log.d(TAG, "App swiped away, stopping all servers...");
        for (ServerInstance srv : ServerRepo.get(this).all()) {
            if (runtimes.containsKey(srv.getId())) {
                stopServer(srv, false);
            }
        }
        // a hard stop follows shortly after, in case they do not go down quietly
        mainHandler.postDelayed(() -> {
            for (ServerInstance srv : ServerRepo.get(this).all()) {
                if (runtimes.containsKey(srv.getId())) {
                    stopServer(srv, true);
                }
            }
            stopSelf();
        }, 3000);
    }

    private void reportSupabaseStatus(ServerInstance srv, boolean isOnline) {
        if (srv.localTest) return;
        exec.submit(() -> {
            try {
                String domain = srv.getSubdomain(); // the DB keeps the subdomain only, no full domain
                
                String version = isOnline ? (srv.getVersion() == null ? "1.21.11" : srv.getVersion()) : "";
                int players = 0;
                String playersStr = "";
                // when online, a local server ping gives the real player count
                if (isOnline) {
                    try {
                        org.json.JSONObject root = localStatus(srv);
                        if (root.has("players")) {
                            org.json.JSONObject pObj = root.getJSONObject("players");
                            players = pObj.getInt("online");
                            if (pObj.has("sample")) {
                                org.json.JSONArray sArr = pObj.getJSONArray("sample");
                                java.util.List<String> pNames = new java.util.ArrayList<>();
                                for(int i=0; i<sArr.length(); i++) pNames.add(sArr.getJSONObject(i).getString("name"));
                                playersStr = String.join(",", pNames);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
                
                if (!hasInternet() || isOnline != (srv.state == ServerInstance.State.ONLINE)) return;
                String verStr = version;
                if (!playersStr.isEmpty()) verStr = version + " | " + playersStr;
                
                java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US);
                sdf.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                String nowStr = sdf.format(new java.util.Date());
                
                String jsonBody;
                try {
                    org.json.JSONObject jObj = new org.json.JSONObject();
                    jObj.put("online_players", isOnline ? players : 0);
                    jObj.put("server_version", isOnline ? verStr : ("OFFLINE|" + verStr));
                    if (isOnline) {
                        jObj.put("last_online", nowStr);
                    }
                    jObj.put("gamemode", srv.getGamemode() != null ? srv.getGamemode().name() : "survival");
                    jObj.put("difficulty", srv.getDifficulty() != null ? srv.getDifficulty().name() : "normal");
                    jObj.put("pvp", srv.isPvp());
                    jObj.put("whitelist", srv.isWhitelist());
                    jObj.put("motd", srv.getMotd() != null ? srv.getMotd() : "");
                    jObj.put("max_players", srv.getMaxPlayers());

                    KodaDashRuntime.addAccountAccess(srv, jObj);

                    jsonBody = jObj.toString();
                } catch (Exception e) {
                    if (isOnline) {
                        jsonBody = "{\"online_players\": " + players + ", \"server_version\": \"" + verStr + "\", \"last_online\": \"" + nowStr + "\"}";
                    } else {
                        jsonBody = "{\"online_players\": 0, \"server_version\": \"OFFLINE|" + verStr + "\"}";
                    }
                }                
                String appUuid = eu.kodanetwork.mchost.App.getPrefs(KodaServerService.this).getString("app_uuid", "");
                String rpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + getDeviceToken() + "\", \"p_host\":\"" + domain + "\", \"p_payload\": " + jsonBody + "}";
                okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
                okhttp3.Request request = new okhttp3.Request.Builder()
                    .url(SUPABASE_REST + "/rpc/rpc_patch_server")
                    .post(body)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Prefer", "return=minimal")
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();
                
                okhttp3.Response response = httpClient.newCall(request).execute();
                if (!response.isSuccessful()) {
                    Log.w(TAG, "Supabase report failed HTTP " + response.code() + " " + response.body().string());
                }
                response.close();
            } catch (Exception e) {
                Log.w(TAG, "Supabase report exception: " + e.getMessage());
            }
        });
    }

    private void checkRemoteCommands(ServerInstance srv) {
        if (srv.localTest) return;
        if (!hasInternet()) return;
        android.content.SharedPreferences rPrefs = eu.kodanetwork.mchost.App.getPrefs(this);
        exec.submit(() -> {
            try {
                okhttp3.Request request = new okhttp3.Request.Builder()
                    .url(SUPABASE_REST + "/v_servers_public?host=eq." + srv.getSubdomain() + "&select=server_version,is_banned,ban_reason,host,base_domain,domain_switched_from")
                    .get()
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                    .build();
                okhttp3.Response response = httpClient.newCall(request).execute();
                if (response.isSuccessful() && response.body() != null) {
                    String json = response.body().string();
                    org.json.JSONArray arr = new org.json.JSONArray(json);
                    if (arr.length() > 0) {
                        org.json.JSONObject obj = arr.getJSONObject(0);
                        String ver = obj.optString("server_version", "");
                        boolean isBanned = obj.optBoolean("is_banned", false);
                        String banReason = obj.optString("ban_reason", "");
                        String host = obj.optString("host", "");
                        String switchedFromDb = obj.optString("domain_switched_from", "");
                        String baseDomainDb = obj.optString("base_domain", "");

                        // the ban check runs regardless of the remote-control pref: a
                        // banned server must never keep running or restart
                        if (srv.banned != isBanned || !java.util.Objects.equals(srv.banReason, banReason)) {
                            srv.banned = isBanned;
                            srv.banReason = banReason;
                            ServerRepo.get(KodaServerService.this).update(srv);
                        }
                        if (isBanned || host.startsWith("deleted_")) {
                            Log.w(TAG, "Server has been banned or deleted by Admin! Terminating...");
                            try { stopServer(srv, true); } catch (Exception e) {}
                            if (host.startsWith("deleted_")) {
                                ServerRepo.get(KodaServerService.this).delete(srv.getId());
                                return; // deleted means stop here, a ban on its own keeps going
                            }
                        }

                        // domain switch bookkeeping: the network row is the truth in BOTH
                        // directions. pick a switch up (covers a reinstall), drop a stale
                        // mark when the row is back on its own domain (another device or a
                        // test may have moved/restored it) and follow base_domain, so the
                        // device can never stay stuck thinking it is on a temp domain -
                        // that used to suppress the move offer forever.
                        boolean domainChanged = false;
                        if (!switchedFromDb.isEmpty()) {
                            if (!switchedFromDb.equals(srv.domainSwitchedFrom)) {
                                srv.domainSwitchedFrom = switchedFromDb;
                                domainChanged = true;
                            }
                        } else if (srv.domainSwitchedFrom != null) {
                            srv.domainSwitchedFrom = null;
                            domainChanged = true;
                        }
                        if (!baseDomainDb.isEmpty() && !baseDomainDb.equalsIgnoreCase(srv.getBaseDomain())) {
                            srv.setBaseDomain(baseDomainDb);
                            domainChanged = true;
                        }
                        if (domainChanged) ServerRepo.get(KodaServerService.this).update(srv);
                        if (srv.domainSwitchedFrom != null
                                && !eu.kodanetwork.mchost.util.DomainStates.isOff(
                                        eu.kodanetwork.mchost.util.DomainStates.modeOf(this, srv.domainSwitchedFrom))) {
                            try {
                                new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(this)
                                        .restoreDomain(srv.getSubdomain());
                                srv.setBaseDomain(srv.domainSwitchedFrom);
                                srv.domainSwitchedFrom = null;
                                ServerRepo.get(KodaServerService.this).update(srv);
                                Log.i(TAG, "domain restored for " + srv.getSubdomain());
                            } catch (Exception e) {
                                Log.w(TAG, "domain restore failed: " + e.getMessage());
                            }
                        }

                        // remote commands stay optional, bans do not
                        if (!rPrefs.getBoolean("lobby_remote_control", true)) return;

                        if (ver.equals("HIBERNATED") || ver.equals("CMD:HIBERNATE")) {
                            if (srv.state != ServerInstance.State.HIBERNATED) {
                                try {
                                    stopServer(srv, true);
                                    eu.kodanetwork.mchost.utils.HibernationManager.hibernateServer(KodaServerService.this, srv, ServerRepo.get(KodaServerService.this));
                                    setState(srv, ServerInstance.State.HIBERNATED);
                                    Log.d(TAG, "Server remotely hibernated due to inactivity.");
                                } catch(Exception e) {
                                    Log.e(TAG, "Remote hibernate failed", e);
                                }
                            }
                            // CMD:HIBERNATE ends here, not in the command chain - acknowledge it
                            if (ver.startsWith("CMD:")) ackRemoteCommand(srv);
                        } else if (ver.startsWith("CMD:")) {
                            String cmd = ver.substring(4);
                            Log.d(TAG, "Received Remote Command: " + cmd);
                            
                            if (cmd.startsWith("SETPROP_")) {
                                String[] propParts = cmd.substring(8).split("_", 2);
                                if (propParts.length == 2) {
                                    String key = propParts[0];
                                    String val = propParts[1];
                                    if (key.equals("gamemode")) {
                                        try { srv.setGamemode(eu.kodanetwork.mchost.model.ServerInstance.Gamemode.valueOf(val)); } catch (Exception e){}
                                    } else if (key.equals("difficulty")) {
                                        try { srv.setDifficulty(eu.kodanetwork.mchost.model.ServerInstance.Difficulty.valueOf(val)); } catch (Exception e){}
                                    } else if (key.equals("pvp")) {
                                        srv.setPvp(Boolean.parseBoolean(val));
                                    } else if (key.equals("whitelist")) {
                                        srv.setWhitelist(Boolean.parseBoolean(val));
                                    } else if (key.equals("maxPlayers")) {
                                        try { srv.setMaxPlayers(Integer.parseInt(val)); } catch (Exception e){}
                                    } else if (key.equals("motd")) {
                                        srv.setMotd(new String(android.util.Base64.decode(val, android.util.Base64.DEFAULT)));
                                    } else if (key.equals("ram")) {
                                        try { srv.setRamMB(Integer.parseInt(val)); } catch (Exception e){}
                                    }
                                    ServerRepo.get(KodaServerService.this).update(srv);
                                }
                            } else if (cmd.equals("DELETE")) {
                                // acknowledge first: the tombstone write below renames the row to
                                // deleted_<host>, after that no ack could find it any more
                                ackRemoteCommand(srv);
                                try { stopServer(srv, true); } catch (Exception e) {}
                                ServerRepo.get(KodaServerService.this).delete(srv.getId());
                                // tombstone through the RPC, a direct DELETE is blocked by RLS
                                try {
                                    org.json.JSONObject delPayload = new org.json.JSONObject()
                                            .put("host", "deleted_" + srv.getSubdomain())
                                            .put("server_version", "DELETED");
                                    org.json.JSONObject delBody = new org.json.JSONObject()
                                            .put("p_app_uuid", eu.kodanetwork.mchost.App.getPrefs(KodaServerService.this).getString("app_uuid", ""))
                                            .put("p_device_token", getDeviceToken())
                                            .put("p_host", srv.getSubdomain())
                                            .put("p_payload", delPayload);
                                    okhttp3.RequestBody delReqBody = okhttp3.RequestBody.create(
                                            delBody.toString(), okhttp3.MediaType.parse("application/json"));
                                    okhttp3.Request delReq = new okhttp3.Request.Builder()
                                        .url(SUPABASE_REST + "/rpc/rpc_patch_server")
                                        .post(delReqBody)
                                        .addHeader("Content-Type", "application/json")
                                        .addHeader("apikey", SUPABASE_KEY)
                                        .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                                        .build();
                                    httpClient.newCall(delReq).execute().close();
                                } catch (Exception e) {}
                                return;
                            } else if (cmd.equals("WIPE")) {
                                try { stopServer(srv, true); } catch (Exception e) {}
                                java.io.File dir = new java.io.File(srv.getServerDir());
                                if (dir.exists()) {
                                    deleteRecursively(dir);
                                    dir.mkdirs();
                                }
                            } else if (cmd.equals("INSTALL_KODADASH")) {
                                ackRemoteCommand(srv);
                                if (srv.getKodadashPort() <= 0) {
                                    int dPort = new SupabaseFunctionsClient(this).allocatePort("", srv.getSubdomain(), "kodadash");
                                    if (dPort <= 0) throw new IOException("KodaDash port unavailable");
                                    srv.setKodadashPort(dPort);
                                }
                                srv.setKodadashSupport(true);
                                ServerRepo.get(KodaServerService.this).update(srv);
                                

                                String appUuid = eu.kodanetwork.mchost.App.getPrefs(KodaServerService.this).getString("app_uuid", "");
                                String patchPayload = KodaDashRuntime.activationPatch(srv)
                                        .put("server_version", srv.getVersion() == null ? "1.21.11" : srv.getVersion()).toString();

                                String rpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + getDeviceToken() + "\", \"p_host\":\"" + srv.getSubdomain() + "\", \"p_payload\": " + patchPayload + "}";
                                okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
                                okhttp3.Request patchReq = new okhttp3.Request.Builder()
                                    .url(SUPABASE_REST + "/rpc/rpc_patch_server")
                                    .post(body)
                                    .addHeader("Content-Type", "application/json")
                                    .addHeader("Prefer", "return=minimal")
                                    .addHeader("apikey", SUPABASE_KEY)
                                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                                    .build();
                                try { httpClient.newCall(patchReq).execute().close(); } catch(Exception e){}

                                if (srv.isRunning()) {
                                    stopServer(srv, false);
                                    scheduleRestart(srv,4000);
                                }
                                return;
                            } else if (cmd.equals("DISABLE_KODADASH")) {
                                ackRemoteCommand(srv);
                                srv.setKodadashSupport(false);
                                ServerRepo.get(KodaServerService.this).update(srv);


                                String appUuid = eu.kodanetwork.mchost.App.getPrefs(KodaServerService.this).getString("app_uuid", "");
                                String patchPayload = "{\"kodadash_port\": null, \"kodadash_token\": null, \"server_version\": \"" + (srv.getVersion() == null ? "1.21.11" : srv.getVersion()) + "\"}";

                                String rpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + getDeviceToken() + "\", \"p_host\":\"" + srv.getSubdomain() + "\", \"p_payload\": " + patchPayload + "}";
                                okhttp3.RequestBody body = okhttp3.RequestBody.create(rpcJson, okhttp3.MediaType.parse("application/json"));
                                okhttp3.Request patchReq = new okhttp3.Request.Builder()
                                    .url(SUPABASE_REST + "/rpc/rpc_patch_server")
                                    .post(body)
                                    .addHeader("Content-Type", "application/json")
                                    .addHeader("Prefer", "return=minimal")
                                    .addHeader("apikey", SUPABASE_KEY)
                                    .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                                    .build();
                                try { httpClient.newCall(patchReq).execute().close(); } catch(Exception e){}

                                if (srv.isRunning()) {
                                    stopServer(srv, false);
                                    scheduleRestart(srv,4000);
                                }
                                return;
                            }
                            // clear the command right away, otherwise it fires again. this is the
                            // acknowledgement rpc, the one write that passes the CMD guard in
                            // rpc_patch_server - a normal state write here bounces off the guard
                            // while a command is pending, which made START/STOP loop forever.
                            String appUuid = eu.kodanetwork.mchost.App.getPrefs(KodaServerService.this).getString("app_uuid", "");
                            ackRemoteCommand(srv);

                            // now run the command we just cleared
                            if (cmd.equals("START")) {
                                if (srv.state != ServerInstance.State.ONLINE && srv.state != ServerInstance.State.STARTING) {
                                    startServer(srv);
                                }
                            } else if (cmd.equals("STOP")) {
                                stopServer(srv, false);
                            } else if (cmd.equals("RESTART")) {
                                stopServer(srv, false);
                                scheduleRestart(srv,4000);
                            } else if (cmd.equals("HIBERNATE")) {
                                if (srv.state != ServerInstance.State.HIBERNATED) {
                                    try {
                                        stopServer(srv, true);
                                        eu.kodanetwork.mchost.utils.HibernationManager.hibernateServer(KodaServerService.this, srv, ServerRepo.get(KodaServerService.this));
                                        setState(srv, ServerInstance.State.HIBERNATED);
                                        Log.d(TAG, "Server remotely hibernated via Admin Command.");
                                    } catch(Exception e) {
                                        Log.e(TAG, "Remote hibernate failed", e);
                                    }
                                }
                            } else if (cmd.equals("DELETE")) {
                                Log.w(TAG, "Server remotely deleted via Admin Command.");
                                try { stopServer(srv, true); } catch (Exception e) {}
                                try { deleteRecursively(new java.io.File(srv.getServerDir())); } catch (Exception e) {}
                                ServerRepo.get(KodaServerService.this).delete(srv.getId());
                                
                                // mark the row as deleted_ in the database too
                                try {
                                    String delJson = "{\"host\": \"deleted_" + srv.getSubdomain() + "\", \"server_version\": \"DELETED\"}";
                                    String delRpcJson = "{\"p_app_uuid\":\"" + appUuid + "\", \"p_device_token\":\"" + getDeviceToken() + "\", \"p_host\":\"" + srv.getSubdomain() + "\", \"p_payload\": " + delJson + "}";
                                    okhttp3.RequestBody delBody = okhttp3.RequestBody.create(delRpcJson, okhttp3.MediaType.parse("application/json"));
                                    okhttp3.Request delReq = new okhttp3.Request.Builder()
                                        .url(SUPABASE_REST + "/rpc/rpc_patch_server")
                                        .post(delBody)
                                        .addHeader("Content-Type", "application/json")
                                        .addHeader("apikey", SUPABASE_KEY)
                                        .addHeader("Authorization", "Bearer " + SUPABASE_KEY)
                                        .build();
                                    httpClient.newCall(delReq).execute().close();
                                } catch (Exception e) {}
                            } else if (cmd.equals("WHITELIST_ON")) {
                                sendCmd(srv.getId(), "whitelist on");
                            } else if (cmd.equals("WHITELIST_OFF")) {
                                sendCmd(srv.getId(), "whitelist off");
                            } else if (cmd.startsWith("INSTALL_PLUGIN_")) {
                                String projectId = cmd.substring("INSTALL_PLUGIN_".length());
                                log(srv.getId(), getString(R.string.con_modrinth_installing_plugin, projectId));
                                File pluginFile = eu.kodanetwork.mchost.util.ModrinthHelper.autoDownloadSync(projectId, srv);
                                if (pluginFile != null) {
                                    log(srv.getId(), getString(R.string.con_plugin_installed, pluginFile.getName()));
                                    log(srv.getId(), getString(R.string.con_restart_to_activate));
                                } else {
                                    log(srv.getId(), getString(R.string.con_plugin_install_failed, projectId));
                                }
                            } else if (cmd.startsWith("EXEC_")) {
                                sendCmd(srv.getId(), cmd.substring(5));
                            }
                        }
                    }
                }
                response.close();
            } catch (Exception e) {
                Log.w(TAG, "Remote command check failed: " + e.getMessage());
            }
        });
    }

    private void generateAiConfigs(ServerInstance srv) {
        String apiKey = eu.kodanetwork.mchost.App.getPrefs(this).getString("gemini_api_key", "");
        if (apiKey.isEmpty()) {
            log(srv.getId(), getString(R.string.con_ai_no_api_key));
            return;
        }

        try {
            try {
                java.io.File iconFile = new java.io.File(srv.getServerDir(), "server-icon.png");
                if (!iconFile.exists()) {
                    log(srv.getId(), getString(R.string.con_ai_generating_icon));
                    android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
                    int color = android.graphics.Color.parseColor(srv.getThemeColor() != null ? srv.getThemeColor() : "#4CAF50");
                    canvas.drawColor(color);
                    android.graphics.Paint paint = new android.graphics.Paint();
                    paint.setColor(android.graphics.Color.WHITE);
                    paint.setTextSize(40f);
                    paint.setTextAlign(android.graphics.Paint.Align.CENTER);
                    String initial = srv.getName().length() > 0 ? srv.getName().substring(0, 1).toUpperCase() : "S";
                    canvas.drawText(initial, 32f, 46f, paint);
                    java.io.FileOutputStream out = new java.io.FileOutputStream(iconFile);
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                    out.close();
                    log(srv.getId(), getString(R.string.con_ai_icon_done));
                }
            } catch (Exception e) {
                android.util.Log.e(TAG, "Failed to create server icon", e);
            }

            File pluginsDir = new File(srv.getServerDir(), "plugins");
            if (!pluginsDir.exists() || !pluginsDir.isDirectory()) {
                return;
            }

            File[] pluginFolders = pluginsDir.listFiles(File::isDirectory);
            if (pluginFolders == null || pluginFolders.length == 0) {
                return;
            }

            String[] targetNames = {"config.yml", "messages.yml", "messages_en.yml", "lang.yml", "motd.txt"};
            int total = pluginFolders.length;
            int current = 1;

            for (File pFolder : pluginFolders) {
                String pName = pFolder.getName();
                if (pName.equalsIgnoreCase("bStats") || pName.equalsIgnoreCase("PluginMetrics") || pName.equalsIgnoreCase("spark")) {
                    current++;
                    continue;
                }

                StringBuilder existingConfigs = new StringBuilder("Here are the default config files for plugin " + pName + ":\n\n");
                boolean hasFiles = false;

                for (String tName : targetNames) {
                    File f = new File(pFolder, tName);
                    if (f.exists() && f.length() < 50000) {
                        hasFiles = true;
                        existingConfigs.append("=== plugins/").append(pName).append("/").append(tName).append(" ===\n");
                        try { existingConfigs.append(new String(java.nio.file.Files.readAllBytes(f.toPath()))); } catch (Exception ignored) {}
                        existingConfigs.append("\n\n");
                    }
                }

                if (!hasFiles) {
                    current++;
                    continue;
                }

                log(srv.getId(), getString(R.string.con_ai_configuring_plugin, pName, current, total));

                try {
                    String urlStr = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent?key=" + apiKey;
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setDoOutput(true);

                    org.json.JSONObject payload = new org.json.JSONObject();
                    org.json.JSONObject sysInst = new org.json.JSONObject();
                    String promptText = "You are a Minecraft server configuration expert. The server theme color is: " + srv.getThemeColor() + 
                        ". Your task is to EDIT the provided default configs to match the theme color. " +
                        "CRITICAL YAML RULES: 1. Your configs MUST be 100% valid YAML. 2. Keep the configuration extremely simple. " +
                        "3. Do NOT rewrite complex nested structures, only modify prefixes/suffixes/colors. 4. Use double quotes around strings with special characters like '&'. " +
                        "5. NEVER use HEX/RGB color codes like &#FF4500 or <#FF0000>. YOU MUST ONLY use standard Minecraft legacy color codes (e.g. &a, &b, &c, &l, &f). " +
                        "6. REWRITE ALL chat messages, prefixes, join/quit messages, and feedback messages to be completely CUSTOM, unique, and stylized for an AI server. Do NOT leave them as default. " +
                        "You MUST return ONLY valid JSON matching this schema: {\"configs\": [{\"path\": \"plugins/" + pName + "/config.yml\", \"content\": \"...\"}]}";
                    
                    sysInst.put("parts", new org.json.JSONArray().put(new org.json.JSONObject().put("text", promptText)));
                    payload.put("systemInstruction", sysInst);

                    org.json.JSONObject contents = new org.json.JSONObject();
                    contents.put("role", "user");
                    contents.put("parts", new org.json.JSONArray().put(new org.json.JSONObject().put("text", existingConfigs.toString() + "\n\nPlease generate the edited config files now.")));
                    payload.put("contents", new org.json.JSONArray().put(contents));

                    org.json.JSONObject genConfig = new org.json.JSONObject();
                    genConfig.put("responseMimeType", "application/json");
                    payload.put("generationConfig", genConfig);

                    java.io.OutputStream os = conn.getOutputStream();
                    os.write(payload.toString().getBytes());
                    os.flush(); os.close();

                    int code = conn.getResponseCode();
                    if (code == 200) {
                        java.io.InputStreamReader r = new java.io.InputStreamReader(conn.getInputStream());
                        StringBuilder sb = new StringBuilder();
                        int c; while ((c = r.read()) != -1) sb.append((char) c);
                        r.close();

                        org.json.JSONObject root = new org.json.JSONObject(sb.toString());
                        String resText = root.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                        
                        org.json.JSONObject resJson = new org.json.JSONObject(resText);
                        org.json.JSONArray configs = resJson.optJSONArray("configs");
                        if (configs != null) {
                            for (int i = 0; i < configs.length(); i++) {
                                org.json.JSONObject configObj = configs.getJSONObject(i);
                                String path = configObj.optString("path");
                                String content = configObj.optString("content");
                                if (!path.isEmpty() && !content.isEmpty()) {
                                    File targetFile = new File(srv.getServerDir(), path);
                                    targetFile.getParentFile().mkdirs();
                                    java.nio.file.Files.write(targetFile.toPath(), content.getBytes());
                                    log(srv.getId(), getString(R.string.con_config_updated, path));
                                }
                            }
                        }
                    } else {
                        log(srv.getId(), getString(R.string.con_ai_api_error, pName, code));
                    }
                    
                    Thread.sleep(3000); // the API rate limits hard, so slow down between calls
                } catch (Exception e) {
                    log(srv.getId(), getString(R.string.con_ai_exception, pName, e.getMessage()));
                }

                current++;
            }
        } catch (Exception e) {
            log(srv.getId(), getString(R.string.con_ai_setup_exception, e.getMessage()));
        }
    }

    private void cancelPendingStarts() {
        synchronized (runtimes) {
            shuttingDown = true;
            starts.clear();
            for (ServerInstance s : ServerRepo.get(this).all()) s.health.restartAt = 0;
        }
    }

    @Override
    public void onDestroy() {
        cancelPendingStarts();
        NetworkMonitorManager.removeObserver(connectivity);
        // schedulers go down FIRST, otherwise their tasks keep the service alive
        // past the FGS stop timeout and Android kills the app with
        // ForegroundServiceDidNotStopInTimeException
        if (scheduler != null) scheduler.shutdownNow();
        try {
            stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {}
        for (RT rt : runtimes.values()) {
            if (rt.process != null) rt.process.destroyForcibly();
            if (rt.proc != null) rt.proc.destroyForcibly();
            if (rt.frpcProc != null) rt.frpcProc.destroyForcibly();
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        for (PerformanceBoost boost : boosts.values()) boost.restore();
        boosts.clear();
        exec.shutdownNow();
        Log.d(TAG, "Service Destroyed. Processes killed.");
        super.onDestroy();
    }
    private void deleteRecursively(java.io.File fileOrDirectory) {
        if (fileOrDirectory.isDirectory()) {
            java.io.File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (java.io.File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        fileOrDirectory.delete();
    }

    // ── PumpkinMC (native Rust binary) ──────────────────────────────────────

    /**
     * first start only: a minimal pumpkin.toml with just the keys we manage.
     * Pumpkin merges it with its defaults and writes the full file back, so a
     * partial file is fine and edits the user makes in the Files tab survive.
     * the schema was checked against the real nightly binary (its own pumpkin.toml).
     */
    private void writePumpkinConfigIfMissing(ServerInstance srv, File dir) {
        try {
            File cfg = new File(dir, "pumpkin.toml");
            if (!cfg.exists()) {
                // leftover from the old pre-nightly schema — the binary ignores it
                File stale = new File(dir, "config/configuration.toml");
                if (stale.exists() && stale.delete()) {
                    // nothing to do, it was only in the way
                }
            }
            if (cfg.exists()) return;

            StringBuilder sb = new StringBuilder();
            sb.append("# Managed by KodaHosting — Pumpkin merges the rest with defaults\n");
            sb.append("[networking.java]\n");
            sb.append("address = \"0.0.0.0:").append(srv.getPort()).append("\"\n");
            sb.append("online_mode = false\n");
            sb.append("encryption = false\n");
            sb.append("max_players = ").append(Math.max(1, srv.getMaxPlayers())).append("\n");
            if (srv.isBedrockSupport() && srv.getBedrockPort() > 0) {
                sb.append("[networking.bedrock]\n");
                sb.append("enabled = true\n");
                sb.append("online_mode = false\n");
                // Bedrock listens on NetherNet. Without this address every server
                // would grab UDP 19132 and the per-server tunnel port would point nowhere.
                sb.append("[networking.bedrock.nethernet]\n");
                sb.append("address = \"0.0.0.0:").append(srv.getBedrockPort()).append("\"\n");
            } else {
                // two pumpkin servers would both grab UDP 19132, so bedrock stays off
                sb.append("[networking.bedrock]\n");
                sb.append("enabled = false\n");
            }

            try (java.io.FileWriter w = new java.io.FileWriter(cfg)) {
                w.write(sb.toString());
            }
        } catch (Exception e) {
            android.util.Log.e("KodaServerService", "pumpkin config write failed", e);
        }
    }

    private void startPumpkin(ServerInstance srv, Object attempt) {
        if (starts.get(srv.getId()) != attempt) return;
        String id = srv.getId();
        srv.startTime = System.currentTimeMillis();
        setState(srv, ServerInstance.State.STARTING);
        log(id, getString(R.string.con_pumpkin_launching, srv.getVersion()));

        exec.submit(() -> {
            if (!eu.kodanetwork.mchost.util.PumpkinRuntime.isInstalled(this)) {
                if (!hasInternet()) {
                    log(id, getString(R.string.offline_install_required));
                    setState(srv, ServerInstance.State.OFFLINE);
                    return;
                }
                log(id, getString(R.string.con_pumpkin_downloading));
                boolean ok = eu.kodanetwork.mchost.util.PumpkinRuntime.ensureBinarySync(this,
                        (pct, msg) -> log(id, getString(R.string.con_pumpkin_progress, pct, msg)));
                if (!ok) {
                    log(id, getString(R.string.con_pumpkin_unavailable));
                    setState(srv, ServerInstance.State.CRASHED);
                    return;
                }
            }

            File binary = eu.kodanetwork.mchost.util.PumpkinRuntime.getBinaryFile(this);
            File dir = new File(srv.getServerDir());
            if (!dir.exists()) dir.mkdirs();
            // pumpkin has no plugin installer that would allocate the bedrock port
            if (srv.isBedrockSupport() && srv.getBedrockPort() == 0) {
                srv.setBedrockPort(allocatePortSync(srv, "bedrock", 40000, 50000));
                eu.kodanetwork.mchost.model.ServerRepo.get(this).update(srv);
            }
            writePumpkinConfigIfMissing(srv, dir);

            // leftovers from an app process MIUI killed: the native child stays alive
            // as an orphan (PPID 1) and holds the server port, so every new instance
            // dies on bind instantly.
            try {
                Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", "pkill pumpkin-android"})
                        .waitFor();
                Log.d(TAG, "startPumpkin: orphan cleanup done");
            } catch (Exception e) {
                Log.w(TAG, "startPumpkin: orphan cleanup failed: " + e.getMessage());
            }

            try {
                Log.i(TAG, "startPumpkin: launching " + binary.getAbsolutePath() + " in " + dir.getAbsolutePath());
                java.io.File logFile = new java.io.File(dir, "pumpkin.log");
                RT rt = new RT();
                rt.isNative = true;

                // exec through /system/bin/sh like the Java and MariaDB flows do, a direct
                // execve of a filesDir binary from the app process gets EACCES on this
                // Android while sh-launched ones run fine. sh -c replaces itself with the
                // binary, so the stdin/stdout piping for the console still works.
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c",
                        "exec '" + binary.getAbsolutePath() + "'");
                pb.directory(dir);
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                Log.i(TAG, "startPumpkin: process started, alive=" + proc.isAlive());
                rt.proc = proc;
                rt.stdin = new java.io.PrintStream(proc.getOutputStream(), true);
                rt.logs.add(getString(R.string.con_pumpkin_started_log));

                if (!registerRuntime(id, attempt, rt)) return;

                // reader thread, from the process output into the console
                Thread reader = new Thread(() -> {
                    try (java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(proc.getInputStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            final String l = line;
                            mainHandler.post(() -> log(id, l));
                        }
                } catch (Exception ignored) {}
                Log.i(TAG, "startPumpkin: stream EOF, server exited");
                mainHandler.post(() -> {
                    if (!runtimes.remove(id,rt) || starts.get(id)!=attempt) return;
                    setState(srv, ServerInstance.State.OFFLINE);
                    log(id, getString(R.string.con_pumpkin_exited));
                });
                });
                reader.setDaemon(true);
                reader.start();
                rt.loggerThread = reader;

                setState(srv, ServerInstance.State.ONLINE);
                log(id, getString(R.string.con_pumpkin_online));
            } catch (Exception e) {
                log(id, getString(R.string.con_pumpkin_start_failed, e.getMessage()));
                setState(srv, ServerInstance.State.CRASHED);
            }
        });
    }
}
