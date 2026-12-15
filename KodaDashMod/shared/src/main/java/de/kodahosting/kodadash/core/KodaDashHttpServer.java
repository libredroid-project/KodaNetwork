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
    private String token;
    private int port = 7867;
    private HttpServer server;
    private ScheduledExecutorService historyTimer;

    public KodaDashHttpServer(KodaDashHost host) {
        this.host = host;
        this.configFile = new File(host.dataDirectory(), "config.json");
        loadConfig();
    }

    private void loadConfig() {
        try {
            if (configFile.isFile()) {
                JsonObject json = new JsonParser().parse(readFile(configFile)).getAsJsonObject();
                if (json.has("port")) port = json.get("port").getAsInt();
                if (json.has("token")) token = json.get("token").getAsString();
            }
            if (token == null || token.isEmpty()) {
                token = UUID.randomUUID().toString().replace("-", "");
                JsonObject json = new JsonObject();
                json.addProperty("port", port);
                json.addProperty("token", token);
                writeFile(configFile, GSON.toJson(json));
            }
        } catch (Throwable error) {
            token = UUID.randomUUID().toString().replace("-", "");
        }
    }

    public void start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/api/auth", this::auth);
            server.createContext("/api/capabilities", this::capabilities);
            server.createContext("/api/server-action", this::serverAction);
            server.createContext("/api/server", this::server);
            server.createContext("/api/device", this::device);
            server.createContext("/api/mods", this::mods);
            server.createContext("/api/players", this::players);
            server.createContext("/api/console", this::console);
            server.createContext("/api/logs", this::logs);
            server.createContext("/api/files", this::files);
            server.createContext("/api/stats", this::stats);
            server.createContext("/api/mcp", this::notImplemented);
            server.createContext("/", this::staticFile);
            // cached threads: one dashboard tab holds an SSE stream open for a long time,
            // the fixed pool would starve file and console requests behind it
            server.setExecutor(Executors.newCachedThreadPool());
            server.start();

            historyTimer = Executors.newSingleThreadScheduledExecutor();
            historyTimer.scheduleAtFixedRate(this::sampleHistory, 5, 10, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
    }

    public void stop() {
        if (historyTimer != null) {
            historyTimer.shutdownNow();
            historyTimer = null;
        }
        if (server != null) {
            server.stop(2);
            server = null;
        }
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
        if (token.equals(supplied) || ("Bearer " + token).equals(supplied)) {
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
        json.addProperty("settings", false);
        json.addProperty("plugins", false);
        json.addProperty("mods", true);
        json.addProperty("backups", false);
        json.addProperty("schedules", false);
        json.addProperty("mcp", false);
        json.addProperty("device", true);
        json.addProperty("efficiency", false);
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
        sendJson(exchange, 200, json);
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
    private JsonArray searchModrinth(String query, int limit) throws IOException {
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
        if (projectId.isEmpty()) {
            sendError(exchange, 400, "Missing 'projectId'");
            return;
        }
        try {
            String downloadUrl;
            String fileName;
            if ("curseforge".equals(source)) {
                String key = curseForgeKey();
                if (key.isEmpty()) {
                    sendError(exchange, 400, "CurseForge needs an API key");
                    return;
                }
                String game = gameVersion();
                JsonObject root = fetchJson("https://api.curseforge.com/v1/mods/"
                        + encode(projectId) + "/files"
                        + (game.isEmpty() ? "" : "?gameVersion=" + encode(game))
                        + (game.isEmpty() ? "?" : "&") + "modLoaderType=" + loaderType(), key);
                JsonArray files = array(root, "data");
                if (files.size() == 0) {
                    sendError(exchange, 404, "No compatible file on CurseForge");
                    return;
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
                    sendError(exchange, 404, "No compatible file on Modrinth for "
                            + loaderName() + " " + gameVersion());
                    return;
                }
                JsonArray files = array(chosen, "files");
                if (files.size() == 0) {
                    sendError(exchange, 404, "No files in that Modrinth version");
                    return;
                }
                JsonObject file = files.get(0).getAsJsonObject();
                for (int i = 0; i < files.size(); i++) {
                    JsonObject candidate = files.get(i).getAsJsonObject();
                    if (candidate.has("primary") && candidate.get("primary").getAsBoolean()) {
                        file = candidate;
                        break;
                    }
                }
                downloadUrl = text(file, "url", "");
                fileName = text(file, "filename", "");
            }
            if (downloadUrl.isEmpty()) {
                sendError(exchange, 404, "That file has no download URL");
                return;
            }
            File target = new File(modsDir(), safeJarName(fileName));
            long size = downloadFile(downloadUrl, target);
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            json.addProperty("file", target.getName());
            json.addProperty("size", size);
            sendJson(exchange, 200, json);
        } catch (Exception error) {
            sendError(exchange, 502, "Install failed: " + shortMessage(error));
        }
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
        File dir = new File(root(), "mods");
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

    private static long downloadFile(String url, File target) throws IOException {
        HttpURLConnection connection = open(url, null, "application/java-archive");
        File temp = new File(target.getParentFile(), target.getName() + ".part");
        long total = 0L;
        try (InputStream in = connection.getInputStream();
             FileOutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_MOD_BYTES) throw new IOException("file too large");
                out.write(buffer, 0, read);
            }
        } catch (IOException error) {
            temp.delete();
            throw error;
        } finally {
            connection.disconnect();
        }
        if (!temp.renameTo(target)) {
            target.delete();
            if (!temp.renameTo(target)) {
                temp.delete();
                throw new IOException("could not write " + target.getName());
            }
        }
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
                    "KodaDash-Mod/1.3.0 (https://host.kodanetwork.eu)");
            connection.setRequestProperty("Accept", accept);
            if (curseForgeKey != null && !curseForgeKey.isEmpty()) {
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

    private JsonObject readJsonFile(File file) {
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
            JsonObject json = new JsonObject();
            json.add("items", new JsonArray());
            sendJson(exchange, 200, json);
            return;
        }
        if ("GET".equalsIgnoreCase(method) && path.endsWith("/enderchest")) {
            JsonObject json = new JsonObject();
            json.add("slots", new JsonArray());
            sendJson(exchange, 200, json);
            return;
        }
        if ("GET".equalsIgnoreCase(method)) {
            JsonObject json = new JsonObject();
            json.add("players", host.players());
            json.addProperty("maxPlayers", (int) number(host.status(), "maxPlayers", 0));
            sendJson(exchange, 200, json);
            return;
        }

        // POST /api/players/<name>/<action>, mapped onto a console command. The mod
        // has no Bukkit API, so anything that is not a vanilla command stays unsupported.
        String base = "/api/players/";
        String rest = path.startsWith(base) ? path.substring(base.length()) : "";
        int split = rest.lastIndexOf('/');
        if (split <= 0) {
            sendError(exchange, 404, "Unknown player action");
            return;
        }
        String name = URLDecoder.decode(rest.substring(0, split), "UTF-8");
        String action = rest.substring(split + 1);
        JsonObject body = readJson(exchange);
        String command;
        if (name.trim().isEmpty()) {
            sendError(exchange, 400, "Missing player name");
            return;
        }
        if ("kick".equals(action)) {
            command = "kick " + name;
        } else if ("ban".equals(action)) {
            command = "ban " + name;
        } else if ("unban".equals(action)) {
            command = "pardon " + name;
        } else if ("op".equals(action)) {
            command = "op " + name;
        } else if ("deop".equals(action)) {
            command = "deop " + name;
        } else if ("whitelist".equals(action)) {
            command = "whitelist add " + name;
        } else if ("unwhitelist".equals(action)) {
            command = "whitelist remove " + name;
        } else if ("message".equals(action)) {
            String message = body.has("message") ? body.get("message").getAsString() : "";
            command = "tell " + name + " " + message;
        } else if ("gamemode".equals(action)) {
            String mode = body.has("gamemode") ? body.get("gamemode").getAsString() : "survival";
            command = "gamemode " + mode + " " + name;
        } else if ("heal".equals(action)) {
            command = "effect give " + name + " instant_health 1 20";
        } else if ("feed".equals(action)) {
            command = "effect give " + name + " saturation 1 20";
        } else if ("kill".equals(action)) {
            command = "kill " + name;
        } else if ("starve".equals(action)) {
            command = "effect give " + name + " hunger 30 4";
        } else if ("xp".equals(action)) {
            String amount = body.has("amount") ? body.get("amount").getAsString() : "0";
            command = "xp add " + name + " " + amount + " levels";
        } else {
            sendError(exchange, 404, "Unknown player action");
            return;
        }
        int result = host.applyConsoleLine(command);
        JsonObject json = new JsonObject();
        json.addProperty("ok", result >= 0);
        json.addProperty("result", result);
        sendJson(exchange, 200, json);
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
            json.add("players", new JsonArray());
            json.add("arguments", new JsonObject());
            sendJson(exchange, 200, json);
            return;
        }
        if (path.endsWith("/complete")) {
            String input = query(exchange, "input", "");
            JsonObject json = new JsonObject();
            JsonArray suggestions = new JsonArray();
            for (String suggestion : host.complete(input)) suggestions.add(suggestion);
            json.add("suggestions", suggestions);
            json.addProperty("from", input.lastIndexOf(' ') + 1);
            json.addProperty("to", input.length());
            sendJson(exchange, 200, json);
            return;
        }
        if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            JsonObject body = readJson(exchange);
            String line = body.has("command") ? body.get("command").getAsString() : "";
            int result = host.applyConsoleLine(line);
            JsonObject json = new JsonObject();
            json.addProperty("ok", result >= 0);
            json.addProperty("result", result);
            sendJson(exchange, 200, json);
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
        int lines = parseInt(query(exchange, "lines", "200"), 200);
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
        try {
            relative = URLDecoder.decode(relative, "UTF-8");
        } catch (Throwable ignored) {
        }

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
            json.add("entries", listEntries(new File(root(), "resourcepacks")));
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
            if (!source.renameTo(new File(source.getParentFile(), newName))) {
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
            File file = resolve(path);
            if (!file.isFile()) {
                sendError(exchange, 404, "File not found");
                return;
            }
            byte[] data;
            try (FileInputStream in = new FileInputStream(file)) {
                data = readAll(in);
            }
            String name = file.getName().replace("\"", "");
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + name + "\"");
            exchange.sendResponseHeaders(200, data.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(data);
            }
        } catch (SecurityException error) {
            sendError(exchange, 403, error.getMessage());
        }
    }

    private JsonObject describe(File target, String relative) throws IOException {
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
    private File resolve(String relative) throws IOException, SecurityException {
        File base = root();
        File target = new File(base, relative).getCanonicalFile();
        if (!target.getPath().equals(base.getPath())
                && !target.getPath().startsWith(base.getPath() + File.separator)) {
            throw new SecurityException("outside the server directory");
        }
        String name = target.getName();
        if (name.equals(".frpc.toml")) throw new SecurityException("blocked path");
        String underBase = target.getPath().substring(base.getPath().length()).replace(File.separatorChar, '/');
        if (underBase.equals("/config/kodadash/config.json")
                || underBase.equals("/config/kodadash/curseforge.key")
                || underBase.equals("/plugins/KodaDash/config.yml")
                || underBase.startsWith("/plugins/KodaDash/mcp-audit.log")) {
            throw new SecurityException("blocked path");
        }
        return target;
    }

    private static void writeBytes(File target, byte[] data, boolean overwrite) throws IOException {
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
        JsonObject json = new JsonObject();
        JsonArray samples = new JsonArray();
        synchronized (history) {
            for (JsonObject sample : history) samples.add(sample);
        }
        json.add("history", samples);
        json.addProperty("intervalSeconds", 10);
        sendJson(exchange, 200, json);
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

    private void notImplemented(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        sendError(exchange, 501, "MCP is not available in this build yet");
    }

    // -------------------------------------------------------------- plumbing

    private boolean allowed(HttpExchange exchange) throws IOException {
        cors(exchange);
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return false;
        }
        Headers headers = exchange.getRequestHeaders();
        String authorization = headers.getFirst("Authorization");
        String supplied = query(exchange, "token", "");
        if ((authorization != null && authorization.equals("Bearer " + token))
                || token.equals(supplied)) {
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

    private void cors(HttpExchange exchange) {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Headers", "Authorization, Content-Type");
        headers.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
    }

    private void sendJson(HttpExchange exchange, int code, JsonElement body) throws IOException {
        cors(exchange);
        byte[] data = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(code, data.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(data);
        }
    }

    private void sendError(HttpExchange exchange, int code, String message) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("ok", false);
        json.addProperty("error", message);
        sendJson(exchange, code, json);
    }

    private static JsonObject readJson(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            String body = new String(readAll(in), StandardCharsets.UTF_8);
            if (body.isEmpty()) return new JsonObject();
            return new JsonParser().parse(body).getAsJsonObject();
        } catch (Throwable ignored) {
            return new JsonObject();
        }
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
