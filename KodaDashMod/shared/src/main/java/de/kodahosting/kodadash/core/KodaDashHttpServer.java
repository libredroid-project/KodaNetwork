/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package de.kodahosting.kodadash.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.security.MessageDigest;
import com.sun.net.httpserver.HttpHandler;
import java.util.concurrent.ExecutorService;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loader-neutral KodaDash API and web dashboard. The host only provides server reads
 * and command dispatch, so Forge, Fabric and NeoForge share this whole file.
 */
public final class KodaDashHttpServer {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Pattern LEVEL_TOKEN = Pattern.compile("\\[[^\\]]*?/([A-Z]+)\\]");
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final int MAX_STREAM_BACKFILL = 200;
    private static final int HISTORY_SIZE = 720;
    private static final long STREAM_MAX_MILLIS = 30L * 60L * 1000L;

    private final KodaDashHost host;
    private final File configFile;
    private final Deque<JsonObject> history = new ArrayDeque<JsonObject>();
    final KodaDashHost hostAdapter() { return host; }
    private ExecutorService workers;
    private String token;
    private int port = 7867;
    private HttpServer server;
    private ScheduledExecutorService historyTimer;

    public KodaDashHttpServer(KodaDashHost host) {
        this.host = host;
        this.configFile = new File(host.dataDirectory(), "config.json");
        loadConfig();
        port = Integer.getInteger("kodadash.port", port);
    }

    private void loadConfig() {
        try {
            JsonObject json = configFile.isFile()
                    ? new JsonParser().parse(readFile(configFile)).getAsJsonObject() : new JsonObject();
            if (json.has("port")) port = json.get("port").getAsInt();
            if (port < 1 || port > 65535) port = 7867;
            if (json.has("token")) token = json.get("token").getAsString();
            if (token == null || token.trim().isEmpty()) {
                token = UUID.randomUUID().toString().replace("-", "");
                json.addProperty("port", port);
                json.addProperty("token", token);
                writeFile(configFile, GSON.toJson(json));
            }
        } catch (Exception error) {
            // Keep the original file for recovery. Never run with an inaccessible, ephemeral key.
            token = null;
            System.err.println("[KodaDash] Cannot read or save config/kodadash/config.json. Dashboard disabled.");
        }
    }

    public void start() {
        if (token == null) return;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            route("/api/auth", this::auth);
            route("/api/capabilities", this::capabilities);
            route("/api/server-action", this::serverAction);
            route("/api/server", this::server);
            route("/api/device", this::device);
            route("/api/mods", this::mods);
            route("/api/players", this::players);
            route("/api/console", this::console);
            route("/api/logs", this::logs);
            route("/api/files", this::files);
            route("/api/stats", this::stats);
            ModMcp mcp = new ModMcp(this);
            route("/api/mcp", mcp::settings);
            route("/mcp", mcp::handle);
            route("/api/settings", this::settings);
            route("/api/backups", this::mirror);
            route("/api/schedule", this::mirror);
            route("/", this::staticFile);
            java.util.concurrent.ThreadFactory factory = task -> {
                Thread thread = new Thread(task, "KodaDash-worker");
                thread.setDaemon(true);
                return thread;
            };
            workers = Executors.newFixedThreadPool(16, factory);
            server.setExecutor(workers);
            server.start();

            historyTimer = Executors.newSingleThreadScheduledExecutor(factory);
            historyTimer.scheduleAtFixedRate(this::sampleHistory, 5, 10, TimeUnit.SECONDS);
        } catch (Exception problem) {
            System.err.println("[KodaDash] Cannot start on port " + port + ": " + problem);
            stop();
        }
    }

    private void route(String path, HttpHandler handler) {
        server.createContext(path, exchange -> {
            String actual = exchange.getRequestURI().getPath();
            if (!path.equals("/") && !actual.equals(path) && !actual.startsWith(path + "/")) {
                sendError(exchange, 404, "Not found");
                return;
            }
            try {
                handler.handle(exchange);
            } catch (SecurityException denied) {
                sendError(exchange, 403, "Access denied");
            } catch (IllegalArgumentException | IllegalStateException | com.google.gson.JsonParseException bad) {
                sendError(exchange, 400, "Invalid request");
            } catch (IOException error) {
                sendError(exchange, 500, "I/O failure");
            } finally {
                exchange.close();
            }
        });
    }

    public void stop() {
        if (historyTimer != null) {
            historyTimer.shutdownNow();
            historyTimer = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (workers != null) workers.shutdownNow();
    }

    public String token() {
        return token;
    }

    /** one sample every ten seconds, the metrics charts read this ring buffer. */
    private void sampleHistory() {
        try {
            JsonObject status = host.status();
            JsonObject sample = new JsonObject();
            sample.addProperty("tps", number(status, "tps", 20.0));
            sample.addProperty("ramUsedMb", number(status, "ramUsedMb", 0));
            sample.addProperty("players", number(status, "players", 0));
            sample.addProperty("updatedAt", System.currentTimeMillis());
            synchronized (history) {
                history.addLast(sample);
                while (history.size() > HISTORY_SIZE) history.removeFirst();
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ auth

    private void auth(HttpExchange exchange) throws IOException {
        cors(exchange);
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            // browsers probe with GET before the login form posts
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            sendJson(exchange, 200, json);
            return;
        }
        JsonObject body = readJson(exchange);
        String supplied = body.has("token") ? body.get("token").getAsString() : "";
        if (same(token, supplied) || same("Bearer " + token, supplied)) {
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            sendJson(exchange, 200, json);
            return;
        }
        sendError(exchange, 401, "Wrong access token");
    }

    private void capabilities(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        JsonObject json = new JsonObject();
        json.addProperty("console", true);
        json.addProperty("files", true);
        json.addProperty("players", true);
        json.addProperty("stats", true);
        json.addProperty("serverActions", false);
        json.addProperty("settings", true);
        json.addProperty("plugins", false);
        json.addProperty("mods", true);
        json.addProperty("backups", true);
        json.addProperty("schedules", true);
        json.addProperty("mcp", true);
        json.addProperty("device", true);
        json.addProperty("efficiency", false);
        json.addProperty("inventory", false);
        json.addProperty("legacyCommands", legacyCommands());
        sendJson(exchange, 200, json);
    }

    /** the mod never restarts or stops the server, that stays with the owner in the app. */
    private void serverAction(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        JsonObject json = new JsonObject();
        json.addProperty("enabled", false);
        json.addProperty("pending", false);
        json.addProperty("allowStop", false);
        sendJson(exchange, 200, json);
    }

    // ---------------------------------------------------------------- device

    /** phone details from the app, JVM and host facts from this process. */
    private void device(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        JsonObject info = readJsonFile(new File(host.dataDirectory(), "device-info.json"));
        Runtime runtime = Runtime.getRuntime();

        JsonObject json = new JsonObject();
        json.add("device", info);

        JsonObject system = new JsonObject();
        system.addProperty("os", System.getProperty("os.name", "?"));
        system.addProperty("arch", System.getProperty("os.arch", "?"));
        system.addProperty("cores", runtime.availableProcessors());
        String kernel = System.getProperty("os.version", "");
        if (!kernel.isEmpty()) system.addProperty("kernel", kernel);
        try {
            double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
            if (load >= 0) {
                JsonArray loadAvg = new JsonArray();
                loadAvg.add(Math.round(load * 100.0) / 100.0);
                system.add("loadAvg", loadAvg);
            }
        } catch (Throwable ignored) {
        }
        json.add("system", system);

        JsonObject memory = new JsonObject();
        if (info.has("totalRamMb")) memory.addProperty("totalMb", info.get("totalRamMb").getAsLong());
        if (info.has("freeRamMb")) memory.addProperty("availableMb", info.get("freeRamMb").getAsLong());
        memory.addProperty("jvmUsedMb", (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024);
        memory.addProperty("jvmMaxMb", runtime.maxMemory() / 1024 / 1024);
        json.add("memory", memory);

        JsonObject disk = new JsonObject();
        try {
            File base = root();
            disk.addProperty("totalGb", round1(base.getTotalSpace() / 1073741824.0));
            disk.addProperty("freeGb", round1(base.getUsableSpace() / 1073741824.0));
            disk.addProperty("serverDirGb", round1(serverDirSizeGb(base)));
        } catch (Throwable ignored) {
        }
        json.add("disk", disk);

        JsonObject runtimeInfo = new JsonObject();
        runtimeInfo.addProperty("java", System.getProperty("java.version", "?"));
        runtimeInfo.addProperty("jvm", System.getProperty("java.vm.name", "?"));
        try {
            runtimeInfo.addProperty("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());
            runtimeInfo.addProperty("threads", ManagementFactory.getThreadMXBean().getThreadCount());
        } catch (Throwable ignored) {
        }
        json.add("runtime", runtimeInfo);
        sendJson(exchange, 200, json);
    }

    private long sizeCacheAt = 0L;
    private double sizeCacheGb = 0.0;

    /** folder size, cached for a minute; the walk stops after a second on huge worlds. */
    private double serverDirSizeGb(File dir) {
        long now = System.currentTimeMillis();
        if (now - sizeCacheAt < 60000L) return sizeCacheGb;
        long deadline = now + 1000L;
        long bytes = 0L;
        Deque<File> queue = new ArrayDeque<File>();
        queue.add(dir);
        while (!queue.isEmpty() && System.currentTimeMillis() < deadline) {
            File current = queue.pollFirst();
            File[] children = current.listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (child.isDirectory()) queue.addLast(child);
                else bytes += child.length();
            }
        }
        sizeCacheAt = now;
        sizeCacheGb = bytes / 1073741824.0;
        return sizeCacheGb;
    }

    // ------------------------------------------------------------------ mods

    private static final Set<String> ALLOWED_HOSTS = new HashSet<String>(java.util.Arrays.asList(
            "api.modrinth.com", "cdn.modrinth.com",
            "api.curseforge.com", "edge.forgecdn.net", "media.forgecdn.net", "files.forgecdn.net"));
    private static final long MAX_MOD_BYTES = 100L * 1024L * 1024L;

    private void mods(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();
        if ("GET".equalsIgnoreCase(method) && path.endsWith("/search")) {
            searchMods(exchange);
            return;
        }
        if ("POST".equalsIgnoreCase(method) && path.endsWith("/install")) {
            installMod(exchange);
            return;
        }
        if ("GET".equalsIgnoreCase(method)) {
            installedMods(exchange);
            return;
        }
        sendError(exchange, 405, "Method Not Allowed");
    }

    private void installedMods(HttpExchange exchange) throws IOException {
        sendJson(exchange, 200, installedMods());
    }

    JsonObject installedMods() throws IOException {
        JsonArray list = new JsonArray();
        File[] files = modsDir().listFiles();
        if (files != null) {
            List<File> jars = new ArrayList<File>();
            for (File file : files) {
                String name = file.getName().toLowerCase();
                if (name.endsWith(".jar") || name.endsWith(".jar.disabled")) jars.add(file);
            }
            jars.sort(Comparator.comparing((File file) -> file.getName().toLowerCase()));
            for (File jar : jars) {
                JsonObject entry = jarInfo(jar);
                entry.addProperty("fileName", jar.getName());
                entry.addProperty("size", jar.length());
                entry.addProperty("enabled", !jar.getName().endsWith(".disabled"));
                list.add(entry);
            }
        }
        JsonObject json = new JsonObject();
        json.add("mods", list);
        json.addProperty("loader", loaderName());
        json.addProperty("gameVersion", gameVersion());
        return json;
    }

    private void searchMods(HttpExchange exchange) throws IOException {
        String source = query(exchange, "source", "modrinth");
        String query = query(exchange, "query", "").trim();
        int limit = parseInt(query(exchange, "limit", "20"), 20);
        if (limit < 1) limit = 1;
        if (limit > 30) limit = 30;
        try {
            if ("curseforge".equals(source)) {
                String key = curseForgeKey();
                JsonObject json = new JsonObject();
                json.addProperty("source", "curseforge");
                if (key.isEmpty()) {
                    json.addProperty("needsKey", true);
                    json.add("results", new JsonArray());
                    sendJson(exchange, 200, json);
                    return;
                }
                json.add("results", searchCurseForge(query, key, limit));
                sendJson(exchange, 200, json);
                return;
            }
            JsonObject json = new JsonObject();
            json.addProperty("source", "modrinth");
            json.add("results", searchModrinth(query, limit));
            sendJson(exchange, 200, json);
        } catch (Exception error) {
            sendError(exchange, 502, "Search failed: " + shortMessage(error));
        }
    }

    /** an empty query returns the most downloaded mods, used for recommendations. */
    JsonArray searchModrinth(String query, int limit) throws IOException {
        StringBuilder facets = new StringBuilder("[[\"project_type:mod\"]");
        String loader = loaderName();
        if (!loader.isEmpty()) facets.append(",[\"categories:").append(loader).append("\"]");
        String game = gameVersion();
        if (!game.isEmpty()) facets.append(",[\"versions:").append(game).append("\"]");
        facets.append("]");
        String url = "https://api.modrinth.com/v2/search?query=" + encode(query)
                + "&limit=" + limit
                + "&index=" + (query.isEmpty() ? "downloads" : "relevance")
                + "&facets=" + encode(facets.toString());
        JsonArray hits = array(fetchJson(url, null), "hits");
        JsonArray results = new JsonArray();
        for (int i = 0; i < hits.size(); i++) {
            JsonObject hit = hits.get(i).getAsJsonObject();
            JsonObject row = new JsonObject();
            row.addProperty("source", "modrinth");
            row.addProperty("projectId", text(hit, "project_id", ""));
            row.addProperty("slug", text(hit, "slug", ""));
            row.addProperty("title", text(hit, "title", ""));
            row.addProperty("description", text(hit, "description", ""));
            row.addProperty("author", text(hit, "author", ""));
            row.addProperty("downloads", hit.has("downloads") ? hit.get("downloads").getAsLong() : 0L);
            row.addProperty("iconUrl", text(hit, "icon_url", ""));
            row.addProperty("pageUrl", "https://modrinth.com/mod/" + text(hit, "slug", ""));
            results.add(row);
        }
        return results;
    }

    private JsonArray searchCurseForge(String query, String key, int limit) throws IOException {
        String game = gameVersion();
        String url = "https://api.curseforge.com/v1/mods/search?gameId=432&classId=6"
                + (query.isEmpty() ? "" : "&searchFilter=" + encode(query))
                + "&pageSize=" + limit + "&sortField=2&sortOrder=desc"
                + (game.isEmpty() ? "" : "&gameVersion=" + encode(game))
                + "&modLoaderType=" + loaderType();
        JsonObject root = fetchJson(url, key);
        JsonArray data = array(root, "data");
        JsonArray results = new JsonArray();
        for (int i = 0; i < data.size(); i++) {
            JsonObject mod = data.get(i).getAsJsonObject();
            JsonObject row = new JsonObject();
            row.addProperty("source", "curseforge");
            row.addProperty("projectId", text(mod, "id", ""));
            row.addProperty("slug", text(mod, "slug", ""));
            row.addProperty("title", text(mod, "name", ""));
            row.addProperty("description", text(mod, "summary", ""));
            JsonArray authors = array(mod, "authors");
            row.addProperty("author", authors.size() > 0
                    ? text(authors.get(0).getAsJsonObject(), "name", "") : "");
            row.addProperty("downloads", mod.has("downloadCount") ? mod.get("downloadCount").getAsLong() : 0L);
            JsonObject logo = mod.has("logo") && mod.get("logo").isJsonObject()
                    ? mod.getAsJsonObject("logo") : new JsonObject();
            row.addProperty("iconUrl", text(logo, "url", ""));
            JsonObject links = mod.has("links") && mod.get("links").isJsonObject()
                    ? mod.getAsJsonObject("links") : new JsonObject();
            row.addProperty("pageUrl", text(links, "websiteUrl", ""));
            results.add(row);
        }
        return results;
    }

    private void installMod(HttpExchange exchange) throws IOException {
        JsonObject body = readJson(exchange);
        String source = text(body, "source", "modrinth");
        String projectId = text(body, "projectId", "");
        try {
            sendJson(exchange, 200, installMod(source, projectId));
        } catch (IOException error) {
            sendError(exchange, 502, "Install failed: " + shortMessage(error));
        }
    }

    JsonObject installMod(String source, String projectId) throws IOException {
        if (!projectId.matches("[A-Za-z0-9_-]{1,128}") || gameVersion().isEmpty())
            throw new IllegalArgumentException("Invalid mod or version");
        String downloadUrl;
        String expectedHash = null;
        String fileName;
        if ("curseforge".equals(source)) {
            String key = curseForgeKey();
            if (key.isEmpty()) {
                throw new IOException("CurseForge needs an API key");
            }
            String game = gameVersion();
            JsonObject root = fetchJson("https://api.curseforge.com/v1/mods/"
                    + encode(projectId) + "/files"
                    + (game.isEmpty() ? "" : "?gameVersion=" + encode(game))
                    + (game.isEmpty() ? "?" : "&") + "modLoaderType=" + loaderType(), key);
            JsonArray files = array(root, "data");
            if (files.size() == 0) {
                throw new IOException("No compatible file on CurseForge");
            }
            JsonObject file = files.get(0).getAsJsonObject();
            downloadUrl = text(file, "downloadUrl", "");
            fileName = text(file, "fileName", "");
        } else {
            JsonElement element = fetchJsonElement("https://api.modrinth.com/v2/project/"
                    + encode(projectId) + "/version", null);
            JsonArray versions = element != null && element.isJsonArray()
                    ? element.getAsJsonArray() : new JsonArray();
            JsonObject chosen = null;
            for (int i = 0; i < versions.size(); i++) {
                JsonObject candidate = versions.get(i).getAsJsonObject();
                if (!arrayContains(candidate, "game_versions", gameVersion())) continue;
                if (!arrayContains(candidate, "loaders", loaderName())) continue;
                chosen = candidate;
                break;
            }
            if (chosen == null) {
                throw new IOException("No compatible file on Modrinth for "
                        + loaderName() + " " + gameVersion());
            }
            JsonArray files = array(chosen, "files");
            if (files.size() == 0) {
                throw new IOException("No files in that Modrinth version");
            }
            JsonObject file = files.get(0).getAsJsonObject();
            for (int i = 0; i < files.size(); i++) {
                JsonObject candidate = files.get(i).getAsJsonObject();
                if (candidate.has("primary") && candidate.get("primary").getAsBoolean()) {
                    file = candidate;
                    break;
                }
            }
            expectedHash = text(file.getAsJsonObject("hashes"), "sha512", "");
            if (!expectedHash.matches("[A-Fa-f0-9]{128}")) throw new IOException("Missing Modrinth checksum");
            downloadUrl = text(file, "url", "");
            fileName = text(file, "filename", "");
        }
        if (downloadUrl.isEmpty()) {
            throw new IOException("That file has no download URL");
        }
        File target = new File(modsDir(), safeJarName(fileName));
        long size = downloadFile(downloadUrl, target, expectedHash);
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("file", target.getName());
        json.addProperty("size", size);
        return json;
    }

    private JsonObject jarInfo(File jar) {
        JsonObject info = new JsonObject();
        info.addProperty("name", jar.getName().replace(".disabled", "").replace(".jar", ""));
        info.addProperty("version", "");
        info.addProperty("description", "");
        try (ZipFile zip = new ZipFile(jar)) {
            String fabric = readEntry(zip, "fabric.mod.json");
            if (fabric != null) {
                JsonObject json = new JsonParser().parse(fabric).getAsJsonObject();
                info.addProperty("name", text(json, "name", info.get("name").getAsString()));
                info.addProperty("version", text(json, "version", ""));
                info.addProperty("description", text(json, "description", ""));
                return info;
            }
            String toml = readEntry(zip, "META-INF/mods.toml");
            if (toml == null) toml = readEntry(zip, "META-INF/neoforge.mods.toml");
            if (toml != null) {
                String name = tomlValue(toml, "displayName");
                if (name.isEmpty()) name = tomlValue(toml, "modId");
                info.addProperty("name", name.isEmpty() ? info.get("name").getAsString() : name);
                info.addProperty("version", tomlValue(toml, "version"));
                info.addProperty("description", tomlValue(toml, "description"));
            }
        } catch (Throwable ignored) {
        }
        return info;
    }

    private static String tomlValue(String toml, String key) {
        boolean multiline = false;
        for (String raw : toml.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.startsWith(key + "=")) {
                String value = line.substring(key.length() + 1).trim();
                if (value.startsWith("\"\"\"")) {
                    if (value.length() > 6) return value.substring(3, value.length() - 3).trim();
                    multiline = true;
                    continue;
                }
                return value.replace("\"", "").replace("'", "").trim();
            }
            if (multiline) {
                if (line.endsWith("\"\"\"")) {
                    return line.substring(0, line.length() - 3).trim();
                }
                return line;
            }
        }
        return "";
    }

    private static String readEntry(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) return null;
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private File modsDir() throws IOException {
        File dir = resolve("mods");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no mods folder");
        return dir;
    }

    private String loaderName() {
        JsonObject status = host.status();
        String software = text(status, "software", "").toLowerCase();
        if (software.contains("fabric")) return "fabric";
        if (software.contains("neo")) return "neoforge";
        return "forge";
    }

    private int loaderType() {
        String loader = loaderName();
        if ("fabric".equals(loader)) return 4;
        if ("neoforge".equals(loader)) return 6;
        return 1;
    }

    private String gameVersion() {
        return text(host.status(), "version", "");
    }

    private String curseForgeKey() {
        String key = System.getenv("CURSEFORGE_API_KEY");
        if (key == null || key.trim().isEmpty()) key = System.getProperty("curseforge.apiKey");
        if (key == null || key.trim().isEmpty()) {
            File file = new File(host.dataDirectory(), "curseforge.key");
            if (file.isFile()) {
                try {
                    key = readFile(file).trim();
                } catch (Throwable ignored) {
                }
            }
        }
        return key == null ? "" : key.trim();
    }

    // --------------------------------------------------------------- network

    private static JsonObject fetchJson(String url, String curseForgeKey) throws IOException {
        JsonElement element = fetchJsonElement(url, curseForgeKey);
        if (element == null || !element.isJsonObject()) throw new IOException("unexpected response");
        return element.getAsJsonObject();
    }

    private static JsonElement fetchJsonElement(String url, String curseForgeKey) throws IOException {
        HttpURLConnection connection = open(url, curseForgeKey, "application/json");
        StringBuilder body = new StringBuilder();
        try (InputStream in = connection.getInputStream();
             InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            char[] buffer = new char[8192];
            int read;
            int total = 0;
            while ((read = reader.read(buffer)) != -1) {
                total += read;
                if (total > 8 * 1024 * 1024) throw new IOException("response too large");
                body.append(buffer, 0, read);
            }
        } finally {
            connection.disconnect();
        }
        return new JsonParser().parse(body.toString());
    }

    private static long downloadFile(String url, File target, String expectedHash) throws IOException {
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-512"); }
        catch (java.security.NoSuchAlgorithmException unavailable) { throw new IOException(unavailable); }
        HttpURLConnection connection = open(url, null, "application/java-archive");
        File temp = File.createTempFile("download-", ".part", target.getParentFile());
        long total = 0L;
        try (InputStream in = connection.getInputStream();
             FileOutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_MOD_BYTES) throw new IOException("file too large");
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
        } catch (IOException error) {
            temp.delete();
            throw error;
        } finally {
            connection.disconnect();
        }
        try {
            if (expectedHash != null) {
                String actual = String.format(Locale.ROOT, "%0128x", new java.math.BigInteger(1, digest.digest()));
                if (!actual.equalsIgnoreCase(expectedHash)) throw new IOException("Modrinth checksum mismatch");
            }
            try (ZipFile archive = new ZipFile(temp)) {
                if (archive.size() == 0) throw new IOException("Empty mod archive");
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally { temp.delete(); }
        return total;
    }

    /** https only, known host, at most three redirects, all on the allow list. */
    private static HttpURLConnection open(String address, String curseForgeKey, String accept)
            throws IOException {
        String current = address;
        for (int hop = 0; hop < 4; hop++) {
            URL url = new URL(current);
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("https only");
            String host = url.getHost();
            if (host == null || !ALLOWED_HOSTS.contains(host.toLowerCase())) {
                throw new IOException("host not allowed: " + host);
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent",
                    "KodaDash-Mod/1.4.0 (https://host.kodanetwork.eu)");
            connection.setRequestProperty("Accept", accept);
            if (curseForgeKey != null && !curseForgeKey.isEmpty() && "api.curseforge.com".equals(host)) {
                connection.setRequestProperty("x-api-key", curseForgeKey);
            }
            int code = connection.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isEmpty()) throw new IOException("redirect without target");
                current = location;
                continue;
            }
            if (code < 200 || code >= 300) {
                connection.disconnect();
                throw new IOException("HTTP " + code + " from " + host);
            }
            return connection;
        }
        throw new IOException("too many redirects");
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Throwable ignored) {
            return value;
        }
    }

    private static JsonArray array(JsonObject json, String key) {
        if (json != null && json.has(key) && json.get(key).isJsonArray()) {
            return json.getAsJsonArray(key);
        }
        return new JsonArray();
    }

    private static boolean arrayContains(JsonObject json, String key, String value) {
        if (value == null || value.isEmpty()) return true;
        JsonArray array = array(json, key);
        for (int i = 0; i < array.size(); i++) {
            if (value.equalsIgnoreCase(array.get(i).getAsString())) return true;
        }
        return false;
    }

    private static String shortMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty()) message = error.getClass().getSimpleName();
        return message.length() > 180 ? message.substring(0, 180) + "…" : message;
    }

    private static String safeJarName(String name) {
        String base = name == null ? "" : new File(name).getName();
        base = base.replaceAll("[^A-Za-z0-9._+-]", "_");
        if (!base.toLowerCase().endsWith(".jar")) base = base + ".jar";
        return base.isEmpty() || ".jar".equals(base) ? "mod.jar" : base;
    }

    JsonObject readJsonFile(File file) {
        try {
            if (file.isFile()) {
                JsonElement element = new JsonParser().parse(readFile(file));
                if (element.isJsonObject()) return element.getAsJsonObject();
            }
        } catch (Throwable ignored) {
        }
        return new JsonObject();
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    // ---------------------------------------------------------------- server

    private void server(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        JsonObject status = host.status();
        Properties properties = serverProperties();
        String motd = properties.getProperty("motd", text(status, "motd", ""));
        JsonObject serverInfo = readJsonFile(new File(host.dataDirectory(), "server-info.json"));
        String address = text(serverInfo, "joinAddress", text(serverInfo, "host", ""));
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("software", text(status, "software", "Minecraft"));
        json.addProperty("version", text(status, "version", "unknown"));
        json.addProperty("motd", motd);
        json.addProperty("name", motd.isEmpty() ? address : motd);

        double tps = number(status, "tps", 20.0);
        JsonArray tpsArray = new JsonArray();
        tpsArray.add(Math.round(tps * 100.0) / 100.0);
        json.add("tps", tpsArray);

        int maxRam = (int) number(status, "ramMaxMb", 0);
        int usedRam = (int) number(status, "ramUsedMb", 0);
        json.addProperty("usedRam", usedRam);
        json.addProperty("maxRam", maxRam);
        JsonObject ram = new JsonObject();
        ram.addProperty("max", maxRam);
        json.add("ram", ram);

        JsonObject players = new JsonObject();
        players.addProperty("online", (int) number(status, "players", 0));
        players.addProperty("max", (int) number(status, "maxPlayers", 0));
        json.add("players", players);

        json.addProperty("uptime", number(status, "uptimeMs", 0));
        json.addProperty("worldName", properties.getProperty("level-name", "world"));
        json.addProperty("gamemode", properties.getProperty("gamemode", "survival"));
        json.addProperty("difficulty", properties.getProperty("difficulty", "easy"));
        json.addProperty("onlineMode", Boolean.parseBoolean(properties.getProperty("online-mode", "true")));
        json.addProperty("port", parseInt(properties.getProperty("server-port"), 25565));
        sendJson(exchange, 200, json);
    }

    private void players(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();

        if ("GET".equalsIgnoreCase(method) && path.endsWith("/playtime")) {
            sendJson(exchange, 200, playtime());
            return;
        }
        if ("GET".equalsIgnoreCase(method) && "/api/players".equals(path)) {
            JsonObject json = new JsonObject();
            JsonArray players = host.players();
            Set<String> ops = playerNames("ops.json");
            Set<String> whitelist = playerNames("whitelist.json");
            for (JsonElement entry : players) {
                JsonObject player = entry.getAsJsonObject();
                String name = text(player, "name", "");
                player.addProperty("isOp", ops.contains(name));
                player.addProperty("isWhitelisted", whitelist.contains(name));
            }
            JsonObject requests=readJsonFile(new File(host.dataDirectory(),"join-requests.json"));
            json.add("joinRequests",requests.has("items")?requests.get("items"):new JsonArray());
            json.addProperty("moddedRequests",true);
            json.add("players", players);
            json.addProperty("maxPlayers", (int) number(host.status(), "maxPlayers", 0));
            sendJson(exchange, 200, json);
            return;
        }
        if (!"POST".equals(method)) { sendError(exchange, 404, "Unknown player action"); return; }
        JsonObject body = readJson(exchange);
        String[] parts = path.split("/");
        if (parts.length != 4 && parts.length != 5) { sendError(exchange, 404, "Unknown player action"); return; }
        String name = parts.length == 5 ? parts[3] : text(body, "player", "");
        String action = parts[parts.length - 1];
        if ("joinrequest".equals(action)) {
            String decision=text(body,"decision","");
            long at=(long)number(body,"at",0);
            JsonObject requests=readJsonFile(new File(host.dataDirectory(),"join-requests.json"));
            boolean valid=false;
            if (requests.has("items")) for (JsonElement element:requests.getAsJsonArray("items")) {
                JsonObject item=element.getAsJsonObject();
                if (name.equals(text(item,"name","")) && at==(long)number(item,"at",0)) valid=true;
            }
            if (!valid || !name.matches("[A-Za-z0-9_]{1,16}") || !decision.matches("allow|reject")
                    || System.currentTimeMillis()-at>=600000) {
                sendError(exchange,409,"Request expired");
                return;
            }
            if ("allow".equals(decision)) {
                JsonObject result=host.execute("whitelist add "+name);
                if (!result.get("ok").getAsBoolean()) { sendJson(exchange,502,result); return; }
            }
            writeFile(new File(host.dataDirectory(),"handled-"+name),String.valueOf(at));
            JsonObject done=new JsonObject();
            done.addProperty("ok",true);
            sendJson(exchange,200,done);
            return;
        }
        String line = PlayerCommand.build(name, action, body, legacyCommands());
        JsonObject result = host.execute(line);
        sendJson(exchange, result.get("ok").getAsBoolean() ? 200 : 502, result);
    }

    private boolean legacyCommands() {
        return gameVersion().matches("1\\.([0-9]|1[0-2])(\\..*)?");
    }

    private JsonArray records(File file) {
        try {
            if (file.isFile() && file.length() < 4 * 1024 * 1024)
                return new JsonParser().parse(readFile(file)).getAsJsonArray();
        } catch (Exception ignored) {}
        return new JsonArray();
    }

    private Set<String> playerNames(String file) throws IOException {
        Set<String> result = new HashSet<>();
        for (JsonElement entry : records(new File(root(), file))) {
            if (entry.isJsonObject()) result.add(text(entry.getAsJsonObject(), "name", ""));
        }
        return result;
    }

    JsonObject playtime() throws IOException {
        List<JsonObject> rows = new ArrayList<>();
        File stats = resolve(serverProperties().getProperty("level-name", "world") + "/stats");
        for (JsonElement entry : records(new File(root(), "usercache.json"))) {
            if (!entry.isJsonObject()) continue;
            JsonObject player = entry.getAsJsonObject();
            String uuid = text(player, "uuid", "");
            if (!uuid.matches("[0-9a-fA-F-]{36}")) continue;
            File file = new File(stats, uuid + ".json");
            if (!file.isFile() || Files.isSymbolicLink(file.toPath()) || file.length() > MAX_FILE_BYTES) continue;
            JsonObject root = readJsonFile(file);
            double ticks = number(root, "stat.playOneMinute", 0);
            if (root.has("stats") && root.get("stats").isJsonObject()) {
                JsonObject values = root.getAsJsonObject("stats");
                if (values.has("minecraft:custom") && values.get("minecraft:custom").isJsonObject()) {
                    JsonObject custom = values.getAsJsonObject("minecraft:custom");
                    ticks = number(custom, "minecraft:play_time", number(custom, "minecraft:play_one_minute", 0));
                }
            }
            JsonObject row = new JsonObject();
            row.addProperty("name", text(player, "name", uuid));
            row.addProperty("seconds", (long) ticks / 20);
            rows.add(row);
        }
        rows.sort(Comparator.comparingLong((JsonObject row) -> row.get("seconds").getAsLong()).reversed());
        JsonArray items = new JsonArray();
        for (JsonObject row : rows.subList(0, Math.min(100, rows.size()))) items.add(row);
        JsonObject response = new JsonObject();
        response.add("items", items);
        return response;
    }

    // --------------------------------------------------------------- console

    private void console(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        String path = exchange.getRequestURI().getPath();

        if (path.endsWith("/stream")) {
            stream(exchange);
            return;
        }
        if (path.endsWith("/commands")) {
            JsonArray commands = new JsonArray();
            for (String suggestion : host.complete("")) {
                String cleaned = suggestion.startsWith("/") ? suggestion.substring(1) : suggestion;
                if (!cleaned.isEmpty() && !commands.contains(new com.google.gson.JsonPrimitive(cleaned))) {
                    commands.add(cleaned);
                }
            }
            JsonObject json = new JsonObject();
            json.add("commands", commands);
            JsonArray names = new JsonArray();
            for (JsonElement player : host.players()) names.add(text(player.getAsJsonObject(), "name", ""));
            json.add("players", names);
            json.add("arguments", new JsonObject());
            sendJson(exchange, 200, json);
            return;
        }
        if (path.endsWith("/complete")) {
            String input = query(exchange, "input", "");
            JsonObject json = new JsonObject();
            JsonArray suggestions = new JsonArray();
            input = input.substring(0, Math.max(0, Math.min(input.length(), parseInt(query(exchange, "cursor", ""), input.length()))));
            int limit = Math.max(1, Math.min(100, parseInt(query(exchange, "limit", "40"), 40)));
            for (String suggestion : host.complete(input.startsWith("/") ? input.substring(1) : input)) {
                if (suggestions.size() >= limit) break;
                suggestions.add(suggestion);
            }
            json.add("suggestions", suggestions);
            json.addProperty("from", Math.max(input.startsWith("/") ? 1 : 0, input.lastIndexOf(' ') + 1));
            json.addProperty("to", input.length());
            sendJson(exchange, 200, json);
            return;
        }
        if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            JsonObject body = readJson(exchange);
            String line = body.has("command") ? body.get("command").getAsString() : "";
            JsonObject result = host.execute(checkedCommand(line));
            sendJson(exchange, result.get("ok").getAsBoolean() ? 200 : 502, result);
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("content", host.readLogTail(400));
        sendJson(exchange, 200, json);
    }

    /** server-sent events with the last lines first, then new lines as they are written. */
    private void stream(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();

        int index = 1;
        String lastSeen = null;
        // the whole tail once, so the startup lines survive the binary-noise filter
        List<String> raw = tail(host.readLogTail(20000));
        List<String> backfill = new ArrayList<String>();
        for (int i = 0; i < raw.size(); i++) {
            if (!noise(raw, i)) backfill.add(raw.get(i));
        }
        if (backfill.size() > MAX_STREAM_BACKFILL) {
            backfill = backfill.subList(backfill.size() - MAX_STREAM_BACKFILL, backfill.size());
        }
        long started = System.currentTimeMillis();
        try {
            for (int i = 0; i < backfill.size(); i++) {
                writeEvent(out, index, backfill.get(i), System.currentTimeMillis());
                index++;
            }
            if (!raw.isEmpty()) lastSeen = raw.get(raw.size() - 1);
            out.flush();
            while (System.currentTimeMillis() - started < STREAM_MAX_MILLIS) {
                Thread.sleep(1000);
                List<String> current = tail(host.readLogTail(600));
                int start = 0;
                if (lastSeen != null) {
                    for (int i = current.size() - 1; i >= 0; i--) {
                        if (current.get(i).equals(lastSeen)) {
                            start = i + 1;
                            break;
                        }
                    }
                }
                for (int i = start; i < current.size(); i++) {
                    String line = current.get(i);
                    if (!noise(current, i)) {
                        writeEvent(out, index, line, System.currentTimeMillis());
                        index++;
                    }
                    lastSeen = line;
                }
                out.flush();
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException error) {
            // browser tab closed, nothing to clean up
        } finally {
            try {
                exchange.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * The app pipes some binary blobs into the console on Forge; Minecraft logs them as
     * a parse error with a ZIP listing attached. Those lines are not readable, and the
     * error text that belongs to them is noise too, so the stream drops the whole group.
     */
    private static boolean noise(List<String> lines, int index) {
        String line = lines.get(index);
        if (line.indexOf("<--[HERE]") >= 0) return true;
        if (line.indexOf("PK\u0003\u0004") >= 0 || line.indexOf("PK\u0001\u0002") >= 0) return true;
        if (!readable(line)) return true;
        if (line.indexOf("Unknown or incomplete command") >= 0) {
            for (int i = index + 1; i < lines.size() && i <= index + 2; i++) {
                if (!readable(lines.get(i)) || lines.get(i).indexOf("<--[HERE]") >= 0) return true;
            }
        }
        return false;
    }

    /** a real log line starts with "[", a stack trace line is indented. */
    private static boolean readable(String line) {
        String message = line;
        int split = line.lastIndexOf("]: ");
        if (split >= 0) message = line.substring(split + 3);
        if (message.indexOf('\ufffd') >= 0) return false;
        int bad = 0;
        for (int i = 0; i < message.length() && i < 300; i++) {
            char c = message.charAt(i);
            if (c == '\t') continue;
            if (c < 0x20 || c == 0x7f) bad++;
        }
        if (bad * 10 >= Math.max(1, Math.min(message.length(), 300))) return false;
        if (line.startsWith("[")) return true;
        String trimmed = line.trim();
        return trimmed.startsWith("at ") || trimmed.startsWith("Caused by:") || trimmed.startsWith("...")
                || trimmed.startsWith("Suppressed:");
    }

    private void writeEvent(OutputStream out, int index, String raw, long now) throws IOException {
        JsonObject event = new JsonObject();
        event.addProperty("index", index);
        event.addProperty("timestamp", now);
        String level = "INFO";
        String message = raw;
        Matcher levelMatcher = LEVEL_TOKEN.matcher(raw);
        if (levelMatcher.find()) {
            level = levelMatcher.group(1);
            String rest = raw.substring(levelMatcher.end());
            rest = rest.replaceFirst("^\\s*(?:\\[[^\\]]*\\]\\s*)*:?\\s*", "");
            if (!rest.isEmpty()) message = rest;
        }
        event.addProperty("level", level);
        event.addProperty("message", message);
        out.write(("id: " + index + "\ndata: " + GSON.toJson(event) + "\n\n").getBytes(StandardCharsets.UTF_8));
    }

    private static List<String> tail(String content) {
        List<String> lines = new ArrayList<String>();
        if (content == null || content.isEmpty()) return lines;
        for (String line : content.split("\\r?\\n", -1)) {
            if (!line.isEmpty()) lines.add(line);
        }
        return lines;
    }

    private void logs(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        if (exchange.getRequestURI().getPath().endsWith("/download")) {
            download(exchange, resolve("logs/latest.log"));
            return;
        }
        int lines = parseInt(query(exchange, "lines", query(exchange, "tail", "200")), 200);
        JsonObject json = new JsonObject();
        json.addProperty("content", host.readLogTail(Math.max(1, Math.min(2000, lines))));
        sendJson(exchange, 200, json);
    }

    // ----------------------------------------------------------------- files

    private void files(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod().toUpperCase();
        String relative = path.length() > "/api/files".length()
                ? path.substring("/api/files".length()) : "";
        while (relative.startsWith("/")) relative = relative.substring(1);


        // query based access is kept for older clients; the dashboard uses path segments
        if (relative.isEmpty() && query(exchange, "path", null) != null) {
            relative = query(exchange, "path", "");
        }

        if ("rename".equals(relative)) {
            renameEntry(exchange);
            return;
        }
        if ("download".equals(relative)) {
            downloadEntry(exchange);
            return;
        }
        if ("resourcepacks".equals(relative)) {
            JsonObject json = new JsonObject();
            json.add("entries", listEntries(resolve("resourcepacks")));
            sendJson(exchange, 200, json);
            return;
        }

        File target;
        try {
            target = resolve(relative);
        } catch (SecurityException error) {
            sendError(exchange, 403, error.getMessage());
            return;
        }

        try {
            if (!"GET".equals(method)) checkMutable(target);
            if ("GET".equals(method)) {
                if (!target.exists()) {
                    sendError(exchange, 404, "File or directory not found");
                    return;
                }
                sendJson(exchange, 200, describe(target, relative));
            } else if ("POST".equals(method)) {
                JsonObject body = readJson(exchange);
                try {
                    if (body.has("base64")) {
                        byte[] data = Base64.getDecoder().decode(body.get("base64").getAsString());
                        writeBytes(target, data, true);
                    } else {
                        String content = body.has("content") ? body.get("content").getAsString() : "";
                        writeBytes(target, content.getBytes(StandardCharsets.UTF_8), true);
                    }
                } catch (IllegalArgumentException error) {
                    sendError(exchange, 400, "Invalid base64 content");
                    return;
                }
                JsonObject json = new JsonObject();
                json.addProperty("ok", true);
                sendJson(exchange, 200, json);
            } else if ("PUT".equals(method)) {
                if (!target.isDirectory() && !target.mkdirs()) {
                    sendError(exchange, 500, "Could not create the directory");
                    return;
                }
                JsonObject json = new JsonObject();
                json.addProperty("ok", true);
                sendJson(exchange, 200, json);
            } else if ("DELETE".equals(method)) {
                if (!target.exists()) {
                    sendError(exchange, 404, "File or directory not found");
                    return;
                }
                if (target.isDirectory() && target.list() != null && target.list().length > 0) {
                    sendError(exchange, 400, "Directory is not empty");
                    return;
                }
                if (!target.delete()) {
                    sendError(exchange, 500, "Could not delete");
                    return;
                }
                JsonObject json = new JsonObject();
                json.addProperty("ok", true);
                sendJson(exchange, 200, json);
            } else {
                sendError(exchange, 405, "Method Not Allowed");
            }
        } catch (SecurityException error) {
            sendError(exchange, 403, error.getMessage());
        }
    }

    private void renameEntry(HttpExchange exchange) throws IOException {
        JsonObject body = readJson(exchange);
        String path = body.has("path") ? body.get("path").getAsString() : "";
        String newName = body.has("newName") ? body.get("newName").getAsString() : "";
        if (path.isEmpty() || newName.isEmpty() || newName.contains("/") || newName.contains("\\")) {
            sendError(exchange, 400, "Missing 'path' or 'newName' parameter");
            return;
        }
        try {
            File source = resolve(path);
            if (!source.exists()) {
                sendError(exchange, 404, "File or directory not found");
                return;
            }
            File dest = resolve(root().toPath().relativize(new File(source.getParentFile(), newName).toPath()).toString());
            checkMutable(source);
            checkMutable(dest);
            if (dest.exists() || !source.renameTo(dest)) {
                sendError(exchange, 500, "Rename failed");
                return;
            }
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            sendJson(exchange, 200, json);
        } catch (SecurityException error) {
            sendError(exchange, 403, error.getMessage());
        }
    }

    private void downloadEntry(HttpExchange exchange) throws IOException {
        String path = query(exchange, "path", "");
        try {
            download(exchange, resolve(path));
        } catch (SecurityException denied) {
            sendError(exchange, 403, "Access denied");
        }
    }

    private void download(HttpExchange exchange, File file) throws IOException {
        if (!file.isFile()) { sendError(exchange, 404, "File not found"); return; }
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\""
                + file.getName().replaceAll("[\\r\\n\"]", "_") + "\"");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) { Files.copy(file.toPath(), out); }
    }

    JsonObject describe(File target, String relative) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("path", relative.isEmpty() ? "/" : relative);
        if (target.isDirectory()) {
            json.addProperty("type", "directory");
            json.add("entries", listEntries(target));
            return json;
        }
        json.addProperty("type", "file");
        json.addProperty("size", target.length());
        if (target.length() <= MAX_FILE_BYTES) {
            try (FileInputStream in = new FileInputStream(target)) {
                String content = new String(readAll(in), StandardCharsets.UTF_8);
                json.addProperty("content", content);
                json.addProperty("tooLarge", false);
            } catch (Throwable error) {
                json.addProperty("tooLarge", true);
                json.addProperty("binary", true);
            }
        } else {
            json.addProperty("tooLarge", true);
        }
        return json;
    }

    private JsonArray listEntries(File dir) {
        JsonArray array = new JsonArray();
        File[] children = dir.isDirectory() ? dir.listFiles() : null;
        if (children == null) return array;
        List<File> list = new ArrayList<File>();
        for (File child : children) {
            if (child.getName().startsWith(".")) continue;
            list.add(child);
        }
        list.sort(Comparator.comparing((File file) -> !file.isDirectory())
                .thenComparing(file -> file.getName().toLowerCase()));
        for (File child : list) {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", child.getName());
            entry.addProperty("isDirectory", child.isDirectory());
            entry.addProperty("size", child.isDirectory() ? 0 : child.length());
            entry.addProperty("lastModified", child.lastModified());
            array.add(entry);
        }
        return array;
    }

    private File root() throws IOException {
        return host.serverDirectory().getCanonicalFile();
    }

    /** resolves a dashboard path inside the server directory and blocks secrets. */
    File resolve(String relative) throws IOException, SecurityException {
        File base = root();
        File target = new File(base, relative).getCanonicalFile();
        if (!target.getPath().equals(base.getPath())
                && !target.getPath().startsWith(base.getPath() + File.separator)) {
            throw new SecurityException("outside the server directory");
        }
        String path = base.toPath().relativize(target.toPath()).toString().replace(File.separatorChar, '/').toLowerCase(Locale.ROOT);
        if (path.matches("(.*/)?\\..*") || path.equals("server.properties")
                || path.matches("(config/kodadash|plugins/kodadash)(/.*)?")
                || path.matches(".*(\\.key|\\.pem|\\.jks|\\.keystore)$"))
            throw new SecurityException("Blocked path");
        return target;
    }

    void checkMutable(File target) throws IOException {
        if (target.equals(root()) || target.equals(resolve("config")) || target.equals(resolve("plugins")))
            throw new SecurityException("Protected directory");
    }

    static void writeBytes(File target, byte[] data, boolean overwrite) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create the parent directory");
        }
        if (!overwrite && target.exists()) throw new IOException("File already exists");
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(data);
        }
    }

    // ----------------------------------------------------------------- stats

    private void stats(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        sendJson(exchange, 200, history());
    }

    JsonObject history() {
        JsonObject json = new JsonObject();
        JsonArray samples = new JsonArray();
        synchronized (history) {
            for (JsonObject sample : history) samples.add(sample);
        }
        json.add("history", samples);
        json.addProperty("intervalSeconds", 10);
        return json;
    }

    // ---------------------------------------------------------------- static

    private void staticFile(HttpExchange exchange) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            cors(exchange);
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        String path = exchange.getRequestURI().getPath();
        if (path.startsWith("/api/") || path.startsWith("/mcp")) {
            sendError(exchange, 404, "Not found");
            return;
        }
        if (path.equals("/")) path = "/index.html";
        if (path.contains("..")) {
            exchange.sendResponseHeaders(400, -1);
            exchange.close();
            return;
        }
        byte[] data = loadResource("webui" + path);
        if (data == null && !path.startsWith("/monaco/") && path.indexOf('.') < 0) {
            data = loadResource("webui/index.html");
            path = "/index.html";
        }
        if (data == null) {
            byte[] message = "404 Not Found".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(404, message.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(message);
            }
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", mimeType(path));
        exchange.getResponseHeaders().set("Cache-Control",
                path.startsWith("/monaco/") || path.endsWith(".ttf") ? "public, max-age=86400" : "no-cache");
        exchange.sendResponseHeaders(200, data.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(data);
        }
    }

    private static byte[] loadResource(String name) {
        try (InputStream in = KodaDashHttpServer.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) return null;
            return readAll(in);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String mimeType(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html; charset=utf-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".map")) return "application/json; charset=utf-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".woff")) return "font/woff";
        return "application/octet-stream";
    }

    static String checkedCommand(String command) {
        String line = command.trim().replaceFirst("^/+", "").trim();
        if (line.isEmpty() || line.length() > 4096 || line.matches("(?s).*\\p{Cntrl}.*"))
            throw new IllegalArgumentException("Invalid command");
        String base = line.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        base = base.substring(base.lastIndexOf(':') + 1);
        if (base.matches("start|stop|end|halt|shutdown|restart|hibernate|reload|kodadash|execute|function|schedule"))
            throw new SecurityException("Lifecycle and indirect commands are blocked");
        return line;
    }

    private void mirror(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        if (!"GET".equals(exchange.getRequestMethod())) { sendError(exchange, 405, "Managed by app"); return; }
        sendJson(exchange, 200, mirror("/api/schedule".equals(exchange.getRequestURI().getPath())));
    }

    JsonObject mirror(boolean schedule) {
        JsonObject json = readJsonFile(new File(host.dataDirectory(), schedule ? "schedule.json" : "backups.json"));
        String key = schedule ? "jobs" : "backups";
        json.addProperty(schedule ? "enabled" : "available", json.has(key));
        if (!json.has(key)) json.add(key, new JsonArray());
        json.addProperty("managedByApp", true);
        json.addProperty("editable", false);
        return json;
    }

    private void settings(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        if ("GET".equals(exchange.getRequestMethod())) sendJson(exchange, 200, properties(null));
        else if ("POST".equals(exchange.getRequestMethod())) {
            JsonObject patch = readJson(exchange);
            if (!patch.has("properties") || !patch.get("properties").isJsonObject()) throw new IllegalArgumentException();
            sendJson(exchange, 200, properties(patch.getAsJsonObject("properties")));
        } else sendError(exchange, 405, "Method not allowed");
    }

    private boolean managedKey(String key) {
        return key.toLowerCase(Locale.ROOT).matches(".*(secret|password|token|key).*|.*rcon.*|server-ip|server-port|management-server-.*");
    }

    synchronized JsonObject properties(JsonObject patch) throws IOException {
        File file = new File(root(), "server.properties");
        if (!file.isFile() || Files.isSymbolicLink(file.toPath())) throw new IOException("Missing properties");
        Properties values = new Properties();
        try (InputStream input = new FileInputStream(file)) { values.load(input); }
        if (patch != null) {
            for (Map.Entry<String,JsonElement> change : patch.entrySet()) {
                String key = change.getKey();
                if (managedKey(key) || !key.matches("[a-zA-Z0-9._-]+")) throw new SecurityException();
                if (!change.getValue().isJsonPrimitive()) throw new IllegalArgumentException();
                String value = change.getValue().getAsString();
                if (value.contains("\n") || value.contains("\r") || value.length() > 4096)
                    throw new IllegalArgumentException();
                values.setProperty(key, change.getValue().getAsString());
            }
            File tmp = File.createTempFile(".properties-", ".tmp", root());
            try {
                try (OutputStream out = new FileOutputStream(tmp)) { values.store(out, "Minecraft server properties"); }
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                // The Android launcher owns a subset of server.properties. Signal just the edited
                // keys so that its next launch does not overwrite dashboard changes.
                for (Map.Entry<String,JsonElement> change : patch.entrySet()) {
                    String key = change.getKey();
                    if (key.matches("motd|max-players|gamemode|difficulty|pvp|white-list|online-mode|view-distance|level-seed|level-type"))
                        new File(host.dataDirectory(), "pending-" + key).createNewFile();
                }
            } finally { tmp.delete(); }
        }
        JsonObject props = new JsonObject();
        for (String key : values.stringPropertyNames()) {
            if (!managedKey(key)) props.addProperty(key, values.getProperty(key));
        }
        JsonObject result = new JsonObject();
        result.add("properties", props);
        result.addProperty("success", true);
        return result;
    }

    // -------------------------------------------------------------- plumbing

    static boolean same(String expected, String supplied) {
        return supplied != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }

    boolean allowed(HttpExchange exchange) throws IOException {
        cors(exchange);
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return false;
        }
        Headers headers = exchange.getRequestHeaders();
        String authorization = headers.getFirst("Authorization");
        String supplied = query(exchange, "token", "");
        if (same("Bearer " + token, authorization) || same(token, supplied) || same(token, headers.getFirst("X-API-Token"))) {
            return true;
        }
        sendError(exchange, 401, "unauthorized");
        return false;
    }

    private Properties serverProperties() {
        Properties properties = new Properties();
        try {
            File file = new File(root(), "server.properties");
            if (file.isFile()) {
                try (InputStreamReader reader = new InputStreamReader(
                        new FileInputStream(file), StandardCharsets.UTF_8)) {
                    properties.load(reader);
                }
            }
        } catch (Throwable ignored) {
        }
        return properties;
    }

    void cors(HttpExchange exchange) {
        Headers headers = exchange.getResponseHeaders();
        if ("/mcp".equals(exchange.getRequestURI().getPath())) {
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            if (origin != null && de.kodahosting.kodadash.protocol.McpProtocol.validOrigin(exchange))
                headers.set("Access-Control-Allow-Origin", origin);
            headers.set("Vary", "Origin");
        } else headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Headers", "Authorization, Content-Type, X-API-Token, MCP-Protocol-Version");
        headers.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
    }

    void sendJson(HttpExchange exchange, int code, JsonElement body) throws IOException {
        cors(exchange);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        byte[] data = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(code, data.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(data);
        }
    }

    void sendError(HttpExchange exchange, int code, String message) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("ok", false);
        json.addProperty("error", message);
        sendJson(exchange, code, json);
    }

    static String readBody(HttpExchange exchange, int limit) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() + n > limit) throw new IllegalArgumentException("Body too large");
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static JsonObject readJson(HttpExchange exchange) throws IOException {
        String body = readBody(exchange, exchange.getRequestURI().getPath().startsWith("/api/files/")
                ? 24 * 1024 * 1024 : 1024 * 1024);
        return new JsonParser().parse(body).getAsJsonObject();
    }

    private static String query(HttpExchange exchange, String key, String fallback) {
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) return fallback;
        for (String part : raw.split("&")) {
            int split = part.indexOf('=');
            String name = split < 0 ? part : part.substring(0, split);
            if (!name.equals(key)) continue;
            String value = split < 0 ? "" : part.substring(split + 1);
            try {
                return URLDecoder.decode(value, "UTF-8");
            } catch (Throwable ignored) {
                return value;
            }
        }
        return fallback;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static double number(JsonObject json, String key, double fallback) {
        try {
            return json.has(key) ? json.get(key).getAsDouble() : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String text(JsonObject json, String key, String fallback) {
        try {
            return json.has(key) ? json.get(key).getAsString() : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String readFile(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    private static void writeFile(File file, String content) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
