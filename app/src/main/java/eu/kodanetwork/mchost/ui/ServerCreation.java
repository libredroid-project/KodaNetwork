// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient;

/** New servers and imported servers have the same limits, ownership and DNS registration. */
final class ServerCreation {
    private ServerCreation() {}

    static boolean allowed(Activity context) {
        if (!OnlineFeatures.available(context)) return false;
        android.content.SharedPreferences prefs = App.getPrefs(context);
        long lastCreateTime = prefs.getLong("last_server_create_time", 0);
        if (System.currentTimeMillis() - lastCreateTime < 120000) {
            long remaining = 120 - ((System.currentTimeMillis() - lastCreateTime) / 1000);
            Toast.makeText(context, context.getString(R.string.err_server_create_cooldown, remaining), Toast.LENGTH_LONG).show();
            return false;
        }

        int maxServers = prefs.getInt("max_servers_limit", 5);
        int activeCount = 0;
        for (ServerInstance srv : ServerRepo.get(context).all()) {
            if (srv.state != ServerInstance.State.HIBERNATED) {
                activeCount++;
            }
        }
        if (activeCount >= maxServers) {
            Toast.makeText(context, context.getString(R.string.err_server_limit_reached, maxServers), Toast.LENGTH_LONG).show();
            return false;
        }

        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkNetwork(context)) return false;
        if (!eu.kodanetwork.mchost.security.PraetorSystem.checkConcurrentServer(context)) return false;

        return true;
    }

    /** Use the repository so the in-memory list, its stored signature and the widgets stay in sync. */
    static ServerInstance recoveryTarget(Context context, org.json.JSONObject row) {
        String host = row.optString("host", "").trim();
        if (host.isEmpty()) return null;
        String id = row.optString("id", "");
        if (!id.matches("[A-Za-z0-9_-]+")) id = java.util.UUID.randomUUID().toString();
        ServerRepo repo = ServerRepo.get(context);
        String domain = row.optString("base_domain", "kodanetwork.eu");
        for (ServerInstance other : repo.all()) {
            if (id.equals(other.getId()) || (host.equals(other.getSubdomain())
                    && domain.equals(other.getBaseDomain()))) return other;
        }
        String version = row.optString("server_version", "").replaceFirst("^OFFLINE[|]", "").split(" [|] ", 2)[0];
        if (version.equals("HIBERNATED")) version = "";
        boolean database = host.startsWith("db_");
        ServerInstance s = new ServerInstance(id, database ? host.substring(3) : host,
                database ? ServerInstance.Type.MARIADB : ServerInstance.Type.VANILLA,
                version, row.optInt("ram_mb", 1024), row.optInt("port", 30000 + new java.util.Random().nextInt(10000)),
                new java.io.File(context.getFilesDir(), "servers/" + id).getAbsolutePath());
        s.setSubdomain(host);
        s.setUseNative(true);
        s.setBaseDomain(domain);
        s.state = ServerInstance.State.HIBERNATED;
        repo.add(s);
        return s;
    }

    static void publish(Context owner, ServerInstance s) {
        Context context = owner.getApplicationContext();
        Handler mainHandler = new Handler(Looper.getMainLooper());
        ServerRepo.get(context).add(s);
        // the server row MUST exist before the DNS link: create-dns-link
        // checks the host owner against the DB row since the security fix
        new Thread(() -> {
            boolean inserted = false;
            try {
                String appUuid = App.getPrefs(context).getString("app_uuid", "unknown");
                String anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
                String deviceToken = App.getPrefs(context).getString("device_token", "");
                org.json.JSONObject json = new org.json.JSONObject()
                        .put("p_app_uuid", appUuid)
                        .put("p_device_token", deviceToken)
                        .put("p_host", s.getSubdomain())
                        .put("p_base_domain", s.getBaseDomain() != null ? s.getBaseDomain() : "kodanetwork.eu");
                for (int attempt = 0; attempt < 3 && !inserted; attempt++) {
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                            eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl() + "/rest/v1/rpc/rpc_create_server").openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setRequestProperty("apikey", anonKey);
                    conn.setRequestProperty("Authorization", "Bearer " + anonKey);
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    conn.setDoOutput(true);
                    java.io.OutputStream os = conn.getOutputStream();
                    os.write(json.toString().getBytes());
                    os.flush(); os.close();
                    int code = conn.getResponseCode();
                    conn.disconnect();
                    if (code >= 200 && code < 300) { inserted = true; break; }
                    android.util.Log.w("CreateServer", "rpc_create_server HTTP " + code + " (attempt " + (attempt + 1) + ")");
                    Thread.sleep(1000L * (attempt + 1));
                }
            } catch (Exception e) {
                android.util.Log.e("CreateServer", "rpc_create_server failed", e);
            }

            if (inserted) {
                try {
                    new SupabaseFunctionsClient(context).createDnsLink("", s.getSubdomain(), s.getBaseDomain(), vpsIp(), s.getPort(), "tcp");
                } catch (Exception ignored) {}
            } else {
                // row missing, so status reports and delete would 400 later.
                // flag it for self-heal through the Settings sync / heartbeat.
                App.getPrefs(context).edit().putBoolean("pending_row_sync", true).apply();
                mainHandler.post(() -> Toast.makeText(context,
                        context.getString(R.string.server_row_sync_failed), Toast.LENGTH_LONG).show());
            }
        }).start();
        App.getPrefs(context).edit().putLong("last_server_create_time", System.currentTimeMillis()).apply();
    }

    /** resolves the VPS ip at runtime from the build config, no hardcoded ip in the source. */
    private static String vpsIp() {
        try {
            return java.net.InetAddress.getByName(
                    eu.kodanetwork.mchost.security.PraetorSecurity.getBoreHost()).getHostAddress();
        } catch (Exception e) {
            return eu.kodanetwork.mchost.security.PraetorSecurity.getBoreHost();
        }
    }
}
