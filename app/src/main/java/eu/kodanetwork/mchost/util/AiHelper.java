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
package eu.kodanetwork.mchost.util;

import android.content.Context;
import eu.kodanetwork.mchost.App;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedList;
import java.util.List;
import java.util.Scanner;

/**
 * "ask ai" crash assistant. sends the last 1000 log lines, the device specs and
 * the server config to openrouter (free tier) and gets back a short analysis:
 * cause, manual fix (ALWAYS there), confidence, and — only when the model is
 * sure and the fix is an app setting — an auto_fix order
 * (whitelist: set_ram, set_java; the port belongs to the app, never exposed).
 *
 * guards: user consent (prefs), max 10 requests per day.
 */
public class AiHelper {

    public static final String MODEL = "google/gemma-4-31b-it:free";
    // the free pools are throttled upstream, 429 "upstream_provider_shared_pool",
    // seen live: both gemma free variants and a few more saturate all the time.
    // chain order: the preferred model first, then live-tested ones from other pools.
    private static okhttp3.OkHttpClient httpClient;

    // the pools saturate on their own, so the chain goes by strength, every entry
    // live-tested on 2026-09-06 (gemma 431b/26b are 429-throttled upstream).
    private static final String[] MODELS = {
            "nvidia/nemotron-3-super-120b-a12b:free",   // 120B, the strongest one that works
            "minimax/minimax-m3:free",                   // 1M context, still strong
            "nvidia/nemotron-3.5-lightning:free",        // fast one
            "dots-studio/dots-3-note-preview:free",
            "inclusionai/ling-3.0-flash-sante:free",
            "google/gemma-4-31b-it:free",                // the user's pick, kept for when the pool recovers
    };
    private static final int MAX_LOG_CHARS = 60000;
    private static final int DAILY_LIMIT = 10;

    public interface Callback {
        void onResult(AiResult result);
        void onError(String message);
    }

    public static class AiResult {
        public String cause;        // why it crashed, kept short
        public String fix;          // steps to do by hand, never empty
        public String confidence;   // NOT_CONFIDENT | CONFIDENT | HIGH_CONFIDENCE | CERTAIN
        public String autoFixAction;  // set_ram | set_java | null
        public long autoFixValue;     // MB for set_ram, a java version for set_java
        public String appRecommendation; // our own line, sits above the ai text, never invented
        public String raw;            // the whole model text, used when parsing fails
    }

    public static class ConsentException extends Exception {}

    public static class RateLimitException extends Exception {
        public final int used;
        public RateLimitException(int used) { this.used = used; }
    }

    // ── guards ──────────────────────────────────────────────────────

    public static boolean hasConsent(Context ctx) {
        return App.getPrefs(ctx).getBoolean("ai_consent", false);
    }

    public static void setConsent(Context ctx, boolean granted) {
        App.getPrefs(ctx).edit().putBoolean("ai_consent", granted).apply();
    }

    private static int todayCount(Context ctx) {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date());
        android.content.SharedPreferences p = App.getPrefs(ctx);
        if (!today.equals(p.getString("ai_count_day", ""))) return 0;
        return p.getInt("ai_count", 0);
    }

    private static void bumpCount(Context ctx) {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date());
        App.getPrefs(ctx).edit()
                .putString("ai_count_day", today)
                .putInt("ai_count", todayCount(ctx) + 1)
                .apply();
    }

    // ── input gathering ─────────────────────────────────────────────

    /**
     * the log for the ai: console buffer first (it has the app lines like
     * "Using JDK 8 for ARM64" and the crash, even when latest.log was never
     * flushed), then the server.log and logs/latest.log tails as history.
     */
    public static String gatherLog(Context ctx, eu.kodanetwork.mchost.model.ServerInstance srv,
                                   List<String> serviceBuffer) {
        StringBuilder sb = new StringBuilder();
        if (serviceBuffer != null && !serviceBuffer.isEmpty()) {
            sb.append("=== CONSOLE (app + server, most recent) ===\n");
            for (String l : serviceBuffer) sb.append(stripAnsi(l)).append('\n');
        }
        if (srv != null && srv.getServerDir() != null) {
            File crashDump = new File(srv.getServerDir(), "logs/koda_console.log");
            if (crashDump.exists()) {
                // the live buffer already covers this crash, no dump needed
                boolean bufferCoversCrash = serviceBuffer != null && !serviceBuffer.isEmpty()
                        && System.currentTimeMillis() - crashDump.lastModified() < 10 * 60 * 1000L;
                if (!bufferCoversCrash) appendFileTail(crashDump, 400, sb);
            }
            appendFileTail(new File(srv.getServerDir(), "logs/latest.log"), 400, sb);
            appendFileTail(new File(srv.getServerDir(), "server.log"), 400, sb);
        }
        String out = sb.toString();
        if (out.length() > MAX_LOG_CHARS) out = out.substring(out.length() - MAX_LOG_CHARS);
        return out;
    }

    private static void appendFileTail(File log, int n, StringBuilder sb) {
        if (!log.exists() || log.length() == 0) return;
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(log))) {
            LinkedList<String> tail = new LinkedList<>();
            String line;
            while ((line = br.readLine()) != null) {
                tail.add(line);
                if (tail.size() > n) tail.removeFirst();
            }
            String age = "";
            long ageMs = System.currentTimeMillis() - log.lastModified();
            if (ageMs > 30 * 60 * 1000L) {
                age = " (last written " + (ageMs / 60000) + " min ago — may be from a PREVIOUS run)";
            } else if (ageMs > 60 * 1000L) {
                age = " (last written " + (ageMs / 60000) + " min ago)";
            }
            sb.append("=== ").append(log.getName()).append(age).append(" ===\n");
            for (String l : tail) sb.append(stripAnsi(l)).append('\n');
        } catch (Exception ignored) {}
    }

    private static String stripAnsi(String s) {
        return s.replaceAll("(?:\\x1B|\\u001B)\\[[;\\d]*[ -/]*[@-~]", "")
                .replaceAll("(?i)§[0-9a-fk-or]", "");
    }

    /** device and server facts for the prompt, same payload shape as pingAppStatus. */
    public static String collectSpecs(Context ctx, eu.kodanetwork.mchost.model.ServerInstance srv) {
        StringBuilder sb = new StringBuilder();
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    ctx.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            sb.append("Device: ").append(android.os.Build.MANUFACTURER).append(' ')
              .append(android.os.Build.MODEL)
              .append(", Android ").append(android.os.Build.VERSION.RELEASE)
              .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
            sb.append("RAM: device total ").append(mi.totalMem / 1048576)
              .append(" MB, free ").append(mi.availMem / 1048576)
              .append(" MB, app heap max ").append(Runtime.getRuntime().maxMemory() / 1048576).append(" MB\n");
            sb.append("CPU cores: ").append(Runtime.getRuntime().availableProcessors()).append('\n');
            if (srv != null) {
                sb.append("Server: type ").append(srv.getType().name())
                  .append(", MC version ").append(srv.getVersion())
                  .append(", allocated RAM ").append(srv.getRamMB()).append(" MB")
                  .append(", Java runtime setting ").append(srv.getJavaRuntime() == 0 ? "auto" : srv.getJavaRuntime())
                  .append(", port ").append(srv.getPort()).append("\n");
            }
        } catch (Exception ignored) {}
        return sb.toString();
    }

    // ── the call ────────────────────────────────────────────────────

    /** blocking, so call it off the main thread. consent and rate limit come first. */
    public static AiResult askAiSync(Context ctx, eu.kodanetwork.mchost.model.ServerInstance srv,
                                     String logTail, String analyzerCategory) throws Exception {
        if ((analyzerCategory == null || analyzerCategory.isEmpty()) && srv != null) {
            analyzerCategory = srv.crashCategory; // the in-memory field is the fallback
        }
        if (!hasConsent(ctx)) throw new ConsentException();
        int used = todayCount(ctx);
        if (used >= DAILY_LIMIT) throw new RateLimitException(used);

        String lang = ctx.getResources().getConfiguration().getLocales().get(0).getLanguage();
        String replyLang = lang.startsWith("de") ? "German" : (lang.startsWith("zh") ? "Simplified Chinese" : "English");

        String system = "You are the crash-diagnosis unit of the KodaHosting Android app (P.R.A.E.T.O.R. system). "
                + "The user's Minecraft server crashed. Reply AT MOST 100 words, in " + replyLang + ". "
                + "STRICT RULES: "
                + "(1) Base EVERY claim ONLY on what is actually visible in the log excerpt - never invent or assume "
                + "problems the log does not show (e.g. do NOT mention RAM, memory or storage unless the log "
                + "explicitly contains an OutOfMemoryError or memory error). "
                + "(2) In cause, QUOTE the exact log line that proves the cause, prefixed LOG:, then one sentence explaining it. "
                + "(3) In fix, give concrete steps the user can do inside this app. "
                + "(4) Respond ONLY with a JSON object (no markdown fences) with keys: "
                + "\"cause\" (LOG-quoted line + short explanation), "
                + "\"fix\" (concrete manual steps), "
                + "\"confidence\" (one of NOT_CONFIDENT, CONFIDENT, HIGH_CONFIDENCE, CERTAIN), "
                + "\"auto_fix\" (ONLY if CERTAIN the crash is caused by that app setting; null otherwise; "
                + "allowed actions ONLY: {\"action\":\"set_ram\",\"value_mb\":<1024-32768>}, "
                + "{\"action\":\"set_java\",\"value\":<8|17|21|25>}, or "
                + "{\"action\":\"remove_add_plugin\"}. "
                + "remove_add_plugin is allowed ONLY when the log contains UnrecognizedOptionException for add-plugin "
                + "and the server is Forge, NeoForge or Vanilla; never use it for Paper, Purpur or Folia. "
                + "NEVER suggest port changes - the port is managed by the app. "
                + "If the cause is a broken mod/plugin/world file, auto_fix must be null and fix must explain which file to remove and where. "
                + "FEATURE KNOWLEDGE (KodaHosting 8528+, use it when the log or specs mention these features): "
                + "Simple Voice Chat: on supported hosted servers use Server > Settings > Network & automation > Simple Voice Chat, then restart. KodaHosting assigns UDP and installs the server add-on. Players need the compatible client mod. Leave the custom relay empty for automatic setup. "
                + "First server: a guided sheet asks plugins/mods, voice chat and Bedrock, and only appears on a device without servers. "
                + "Settings -> Run script creates config/start_custom.sh; editing or resetting it is risky and must never be auto-fixed. "
                + "KodaDash: Paper/Purpur/Folia use plugins/KodaDash.jar; Forge 1.16.5/1.20.1, Fabric 1.20.1 and NeoForge 1.21.1 use mods/kodadash-*.jar. "
                + "Other Forge, Fabric and NeoForge releases use the portable dashboard and local RCON. MCP shares the dashboard listener and tunnel, with a separate token. Local port defaults to 7867. Dashboard token for mods in config/kodadash/config.json and for Paper in plugins/KodaDash/config.yml, plus stats.json and console completion. "
                + "Java: Forge 1.12.2 and 1.16.5 need Java 8, 1.17-1.20.4 needs 17, 1.20.5+/1.21 needs 21, calendar 26.x needs 25; never suggest 17 or newer for 1.12.2, and never Java 8 for 1.20.1 or newer. "
                + "Paper/Purpur/Folia get --add-plugin .sys/koda_core.jar; Forge, NeoForge and Vanilla must only get --nogui. "
                + "An UnrecognizedOptionException for add-plugin on Forge means the app or an old start script is outdated, not that Java is wrong. "
                + "Bedrock uses Geyser/Floodgate with NetherNet; the host firewall needs TCP 40000-50000 and UDP 40000-50000, Bedrock port defaults to 44559. "
                + "Console completion needs the server online and KodaDash enabled. If suggestions stay empty, check the selected local port and dashboard token. "
                + "Risky fixes (run script, mods/plugins, server.properties, firewall or ports) must always have auto_fix null and be explained as manual steps. "
                + "The only exception is remove_add_plugin, which the app still shows behind its own 3 second warning sheet.";

        String analyzerContext = "";
        int analyzerJdk = 0;
        boolean suggestJavaSwitch = false;
        if (analyzerCategory != null && !"UNKNOWN".equals(analyzerCategory)) {
            analyzerContext = "\nBUILT-IN ANALYZER SUSPICION (verify against the log; correct it if wrong): "
                    + analyzerCategory + " - " + (srv != null && srv.crashReason != null ? srv.crashReason : "") + "\n";
        }
        // runtime facts from our own database, spelled out for the model. its prose is
        // never rewritten afterwards, the app shows its own recommendation line in the
        // ui instead, so no LOG quote can end up falsified.
        int correctJdk = 0, usedJdk = 0;
        if (srv != null) {
            try { correctJdk = eu.kodanetwork.mchost.util.RuntimeManager.resolveAutoVersion(srv); } catch (Exception ignored) {}
            usedJdk = srv.getJavaRuntime() != 0 ? srv.getJavaRuntime() : correctJdk;
        }
        boolean runtimeCategory = "JAVA_VERSION".equals(analyzerCategory)
                || "NATIVE_LIB".equals(analyzerCategory)
                || "MISSING_JAR".equals(analyzerCategory)
                || "CLASS_NOT_FOUND".equals(analyzerCategory);
        if (srv != null && correctJdk > 0 && runtimeCategory) {
            if (usedJdk != correctJdk) {
                // wrong jdk configured (java 8 for MC 26.x and such), switching is the whole fix
                analyzerJdk = correctJdk;
                suggestJavaSwitch = true;
                analyzerContext += "RUNTIME FACTS (authoritative, verified): " + srv.getType().name() + " "
                        + srv.getVersion() + " REQUIRES Java " + correctJdk + ". This server was configured with Java "
                        + usedJdk + " (the log line 'Using JDK " + usedJdk + "' confirms). Java " + usedJdk
                        + " can NEVER run this server version. The only correct fix is switching to Java "
                        + correctJdk + " — never reinstall Java " + usedJdk + ", never suggest any other version.\n";
            } else {
                // right jdk, broken installation, so re-download instead of switching
                analyzerContext += "RUNTIME FACTS (authoritative, verified): the correct Java for "
                        + srv.getType().name() + " " + srv.getVersion() + " is Java " + correctJdk
                        + ", and the server is ALREADY configured with it. The installation files are broken — "
                        + "the correct fix is RE-DOWNLOADING Java " + correctJdk + ", not switching versions.\n";
            }
        }

        JSONObject body = new JSONObject();
        body.put("model", MODEL);
        // nemotron and minimax otherwise think for 30s+ before answering a single word
        body.put("reasoning", new JSONObject().put("enabled", false));
        body.put("max_tokens", 700);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", system));
        msgs.put(new JSONObject().put("role", "user").put("content",
                "DEVICE + SERVER INFO:\n" + collectSpecs(ctx, srv) + analyzerContext
                        + "\nLAST LOG LINES:\n" + logTail));
        body.put("messages", msgs);

        // the call goes through our own edge function since 2026-10-10: the key used
        // to sit obfuscated inside the APK (a 30 second unzip and xor), so it lives
        // server side now and only a verified device gets an answer
        String aiProxyUrl = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                + "/functions/v1/ai-proxy";
        String aiAnonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
        String aiAppUuid = eu.kodanetwork.mchost.App.getPrefs(ctx).getString("app_uuid", "");
        String aiDeviceToken = eu.kodanetwork.mchost.App.getPrefs(ctx).getString("device_token", "");
        long deadline = System.currentTimeMillis() + 150_000L; // hard budget for the whole chain
        java.util.List<String> failures = new java.util.ArrayList<>();
        for (String model : MODELS) {
            if (System.currentTimeMillis() > deadline) {
                failures.add("overall time budget reached");
                break;
            }
            try {
                if (httpClient == null) {
                    httpClient = new okhttp3.OkHttpClient.Builder()
                            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                            // hard cap per model, a throttled upstream that drips bytes
                            // cannot stretch the call (readTimeout only covers packet gaps)
                            .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
                            .build();
                }
                body.put("model", model); // THE model of this step. missing once, and every request went to gemma
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(aiProxyUrl)
                        .post(okhttp3.RequestBody.create(body.toString(),
                                okhttp3.MediaType.parse("application/json; charset=utf-8")))
                        .header("apikey", aiAnonKey)
                        .header("Authorization", "Bearer " + aiAnonKey)
                        .header("x-koda-app-uuid", aiAppUuid)
                        .header("x-koda-device-token", aiDeviceToken)
                        .build();
                try (okhttp3.Response r = httpClient.newCall(req).execute()) {
                    int code = r.code();
                    String resp = r.body() != null ? r.body().string() : "";
                    if (code >= 200 && code < 300) {
                        JSONArray choices = new JSONObject(resp).optJSONArray("choices");
                        String content = choices != null && choices.length() > 0
                                ? choices.getJSONObject(0).getJSONObject("message").optString("content", "")
                                : "";
                        bumpCount(ctx);
                        AiResult res = parse(content);
                        if (suggestJavaSwitch && analyzerJdk > 0) {
                            // our runtime database is the authority: the button and the
                            // recommendation line come from the app. the model's prose stays
                            // untouched, rewriting it falsified LOG quotes and produced a
                            // soup of contradictory java versions.
                            res.autoFixAction = "set_java";
                            res.autoFixValue = analyzerJdk;
                            res.appRecommendation = "→ Java " + analyzerJdk;
                        }
                        return res;
                    }
                    // show the real reason, "No allowed providers are available" and friends
                    String detail = extractErrorDetail(resp);
                    if (code == 401 || code == 403) throw new Exception("AI auth failed (" + code + ")");
                    failures.add(model.substring(model.indexOf('/') + 1) + ": " + detail + " (" + code + ")");
                }
            } catch (Exception e) {
                failures.add(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
        }
        // all models failed, so list every reason, the cause should be obvious at a glance
        String msg = "All AI models failed: " + String.join(" | ", failures);
        android.util.Log.e("AiHelper", msg);
        throw new Exception(msg);
    }

    /**
     * free-form help chat for the "I need more help" sheet. same consent and daily
     * limit as the crash diagnosis, but returns plain text instead of the JSON order.
     */
    public static String askHelpSync(Context ctx, eu.kodanetwork.mchost.model.ServerInstance srv,
                                     JSONArray history, String crashContext) throws Exception {
        if (!hasConsent(ctx)) throw new ConsentException();
        int used = todayCount(ctx);
        if (used >= DAILY_LIMIT) throw new RateLimitException(used);

        String lang = ctx.getResources().getConfiguration().getLocales().get(0).getLanguage();
        String replyLang = lang.startsWith("pl") ? "Polish" : lang.startsWith("de") ? "German" : (lang.startsWith("zh") ? "Simplified Chinese" : "English");
        String system = "You are Koda AI, the help assistant inside the KodaHosting Android app. "
                + "Answer in " + replyLang + ", clearly and in at most 130 words. "
                + "Write plain text only: no Markdown, no ** or __ emphasis, no backticks and no headings. "
                + "You know the app, its server features, Java runtimes, Bedrock, KodaDash and the legal pages. "
                + "Never claim you changed something; the user has to press the buttons. "
                + "For risky changes (run script, mods/plugins, server.properties, firewall/ports) explain the manual steps. "
                + "If you cannot solve it, say that human support can take over. "
                + helpKnowledge();

        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", system));
        if (srv != null) {
            msgs.put(new JSONObject().put("role", "user")
                    .put("content", "SERVER:\n" + collectSpecs(ctx, srv)));
        }
        if (crashContext != null && !crashContext.isEmpty()) {
            msgs.put(new JSONObject().put("role", "user")
                    .put("content", "CRASH CONTEXT:\n" + crashContext));
        }
        if (history != null) {
            for (int i = Math.max(0,history.length()-20); i < history.length(); i++) {
                JSONObject item = history.optJSONObject(i);
                if (item != null) msgs.put(new JSONObject().put("role",item.getString("role")).put("content",item.getString("content")));
            }
        }


        JSONObject body = new JSONObject();
        body.put("reasoning", new JSONObject().put("enabled", false));
        body.put("max_tokens", 700);
        body.put("messages", msgs);

        String aiProxyUrl = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl()
                + "/functions/v1/ai-proxy";
        String aiAnonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
        String aiAppUuid = eu.kodanetwork.mchost.App.getPrefs(ctx).getString("app_uuid", "");
        String aiDeviceToken = eu.kodanetwork.mchost.App.getPrefs(ctx).getString("device_token", "");
        long deadline = System.currentTimeMillis() + 120_000L;
        java.util.List<String> failures = new java.util.ArrayList<>();
        for (String model : MODELS) {
            if (System.currentTimeMillis() > deadline) break;
            try {
                if (httpClient == null) {
                    httpClient = new okhttp3.OkHttpClient.Builder()
                            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                            .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
                            .build();
                }
                body.put("model", model);
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(aiProxyUrl)
                        .post(okhttp3.RequestBody.create(body.toString(),
                                okhttp3.MediaType.parse("application/json; charset=utf-8")))
                        .header("apikey", aiAnonKey)
                        .header("Authorization", "Bearer " + aiAnonKey)
                        .header("x-koda-app-uuid", aiAppUuid)
                        .header("x-koda-device-token", aiDeviceToken)
                        .build();
                try (okhttp3.Response r = httpClient.newCall(req).execute()) {
                    int code = r.code();
                    String resp = r.body() != null ? r.body().string() : "";
                    if (code >= 200 && code < 300) {
                        JSONArray choices = new JSONObject(resp).optJSONArray("choices");
                        String content = choices != null && choices.length() > 0
                                ? choices.getJSONObject(0).getJSONObject("message").optString("content", "")
                                : "";
                        if (!content.trim().isEmpty()) {
                            bumpCount(ctx);
                            return content.trim();
                        }
                    } else if (code == 401 || code == 403) {
                        throw new Exception("AI auth failed (" + code + ")");
                    }
                    failures.add(extractErrorDetail(resp));
                }
            } catch (Exception e) {
                failures.add(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
        }
        throw new Exception("All AI models failed: " + String.join(" | ", failures));
    }

    /** the facts the help chat may rely on, kept in one place. */
    public static String helpKnowledge() {
        return "FEATURE KNOWLEDGE: "
                + "Simple Voice Chat: on supported hosted servers use Server > Settings > Network & automation > Simple Voice Chat, then restart. KodaHosting assigns UDP and installs the server add-on. Players need the compatible client mod. Leave the custom relay empty for automatic setup. "
                + "First server: a guided sheet asks plugins/mods, voice chat and Bedrock; it appears only when the device has no server. "
                + "Settings -> Run script creates config/start_custom.sh; editing or resetting it is risky. "
                + "KodaDash: Paper/Purpur/Folia use plugins/KodaDash.jar; Forge 1.16.5/1.20.1, Fabric 1.20.1 and NeoForge 1.21.1 use mods/kodadash-*.jar. "
                + "Other Forge, Fabric and NeoForge releases use the portable dashboard and local RCON. MCP shares the dashboard listener and tunnel, with a separate token. Local port defaults to 7867. Dashboard token for mods in config/kodadash/config.json and for Paper in plugins/KodaDash/config.yml, plus stats.json and console completion. "
                + "Java: Forge 1.12.2 and 1.16.5 need Java 8, 1.17-1.20.4 needs 17, 1.20.5+/1.21 needs 21, calendar 26.x needs 25; never suggest 17 or newer for 1.12.2, and never Java 8 for 1.20.1 or newer. "
                + "Paper/Purpur/Folia get --add-plugin .sys/koda_core.jar; Forge, NeoForge and Vanilla must only get --nogui. "
                + "An UnrecognizedOptionException for add-plugin on Forge means the app or an old start script is outdated, not that Java is wrong. "
                + "Bedrock uses Geyser/Floodgate with NetherNet; the host firewall needs TCP 40000-50000 and UDP 40000-50000, Bedrock port defaults to 44559. "
                + "Console completion needs the server online and KodaDash enabled. If suggestions stay empty, check the selected local port and dashboard token. "
                + "LEGAL: privacy and terms live on kodanetwork.eu (privacy, terms); account deletion is /account-deletion, data deletion is /data-deletion. "
                + "Support address is support@kodaserv.eu. Do not invent legal claims; point to those pages.";
    }

    private static String extractErrorDetail(String resp) {
        try {
            JSONObject o = new JSONObject(resp);
            JSONObject err = o.optJSONObject("error");
            if (err != null) {
                String msg = err.optString("message", "");
                // the real reason sits in metadata.raw ("temporarily rate-limited
                // upstream" vs "free-model cap reached" vs per-IP limits)
                JSONObject meta = err.optJSONObject("metadata");
                String raw = meta != null ? meta.optString("raw", "") : "";
                if (!raw.isEmpty()) return msg + " [" + raw + "]";
                if (!msg.isEmpty()) return msg;
            }
        } catch (Exception ignored) {}
        return resp != null && resp.length() > 200 ? resp.substring(0, 200) : (resp == null ? "unknown" : resp);
    }

    /** forgiving parsing, the json block first, plain text with keyword confidence as backup. */
    static AiResult parse(String content) {
        AiResult r = new AiResult();
        r.raw = content == null ? "" : content;
        String text = r.raw.trim();
        // cut out think blocks and markdown fences
        text = text.replaceAll("(?s)<think>.*?</think>", "").trim();
        text = text.replaceAll("(?s)^```(json)?", "").replaceAll("(?s)```$", "").trim();

        // grab from the first { to the last }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            try {
                JSONObject o = new JSONObject(text.substring(start, end + 1));
                r.cause = o.optString("cause", null);
                r.fix = o.optString("fix", null);
                r.confidence = o.optString("confidence", "NOT_CONFIDENT").toUpperCase().replace(' ', '_');
                JSONObject af = o.optJSONObject("auto_fix");
                if (af != null) {
                    String action = af.optString("action", "");
                    // hard whitelist, nothing else is ever honored
                    if ("set_ram".equals(action)) {
                        long v = af.optLong("value_mb", 0);
                        if (v >= 1024 && v <= 65536) { r.autoFixAction = "set_ram"; r.autoFixValue = v; }
                    } else if ("set_java".equals(action)) {
                        long v = af.optLong("value", 0);
                        if (v == 8 || v == 17 || v == 21 || v == 25) { r.autoFixAction = "set_java"; r.autoFixValue = v; }
                    } else if ("remove_add_plugin".equals(action)) {
                        r.autoFixAction = "remove_add_plugin";
                    }
                    // CERTAIN but no valid whitelisted action, so no button appears
                }
            } catch (Exception ignored) {}
        }
        if (r.cause == null || r.fix == null) {
            // no json came back, so the whole text is the answer
            r.cause = text.isEmpty() ? "(empty AI response)" : text;
            r.fix = r.fix != null ? r.fix : "";
            String upper = r.raw.toUpperCase();
            if (upper.contains("CERTAIN")) r.confidence = "CERTAIN";
            else if (upper.contains("HIGH")) r.confidence = "HIGH_CONFIDENCE";
            else if (upper.contains("CONFIDENT")) r.confidence = "CONFIDENT";
            else r.confidence = "NOT_CONFIDENT";
        }
        if ("CERTAIN".equals(r.confidence) && r.autoFixAction == null) {
            // certain but nothing the app can set, keep the label, show no button
        }
        return r;
    }
}
