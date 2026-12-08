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
package de.kodahosting.kodadash.forge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * The KodaDash HTTP API for the Forge mod. It deliberately mirrors the Paper plugin's
 * paths so the app and the existing dashboard can talk to either implementation.
 */
public final class DashHttpServer {
    private static final Logger LOGGER = LogManager.getLogger("KodaDash");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final ForgeBridge bridge;
    private final File configFile;
    private String token;
    private int port = 7867;
    private HttpServer server;

    public DashHttpServer(ForgeBridge bridge) {
        this.bridge = bridge;
        this.configFile = new File(bridge.dataDirectory(), "config.json");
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
            LOGGER.warn("Could not read the KodaDash config, using a temporary token", error);
            token = UUID.randomUUID().toString().replace("-", "");
        }
    }

    public void start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/api/auth", this::auth);
            server.createContext("/api/server", this::server);
            server.createContext("/api/players", this::players);
            server.createContext("/api/console/complete", this::complete);
            server.createContext("/api/console", this::console);
            server.createContext("/api/logs", this::logs);
            server.createContext("/api/files", this::files);
            server.createContext("/api/mcp", this::notImplemented);
            server.createContext("/", this::index);
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.start();
            LOGGER.info("KodaDash dashboard on http://127.0.0.1:{}", port);
            LOGGER.info("KodaDash token: {}", token);
        } catch (Throwable error) {
            LOGGER.error("KodaDash could not start the dashboard", error);
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(2);
            server = null;
            LOGGER.info("KodaDash dashboard stopped");
        }
    }

    private void auth(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        sendJson(exchange, 200, json);
    }

    private void server(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        sendJson(exchange, 200, bridge.status());
    }

    private void players(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        JsonObject json = new JsonObject();
        json.add("players", bridge.players());
        json.addProperty("maxPlayers", bridge.status().get("maxPlayers").getAsInt());
        sendJson(exchange, 200, json);
    }

    private void console(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            JsonObject body = readJson(exchange);
            String command = body.has("command") ? body.get("command").getAsString() : "";
            int result = bridge.execute(command);
            JsonObject json = new JsonObject();
            json.addProperty("ok", result >= 0);
            json.addProperty("result", result);
            sendJson(exchange, 200, json);
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("content", bridge.readLogTail(400));
        sendJson(exchange, 200, json);
    }

    private void complete(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        String input = query(exchange, "input", "");
        JsonObject json = new JsonObject();
        JsonArray suggestions = new JsonArray();
        for (String suggestion : bridge.complete(input)) suggestions.add(suggestion);
        json.add("suggestions", suggestions);
        json.addProperty("from", input.lastIndexOf(' ') + 1);
        json.addProperty("to", input.length());
        sendJson(exchange, 200, json);
    }

    private void logs(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        int lines = parseInt(query(exchange, "lines", "200"), 200);
        JsonObject json = new JsonObject();
        json.addProperty("content", bridge.readLogTail(Math.max(1, Math.min(2000, lines))));
        sendJson(exchange, 200, json);
    }

    private void files(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        File root = bridge.serverDirectory().getCanonicalFile();
        String relative = query(exchange, "path", "");
        File target = new File(root, relative).getCanonicalFile();
        if (!target.getPath().equals(root.getPath())
                && !target.getPath().startsWith(root.getPath() + File.separator)) {
            sendError(exchange, 403, "outside the server directory");
            return;
        }

        JsonObject json = new JsonObject();
        json.addProperty("path", root.toPath().relativize(target.toPath()).toString());
        if (target.isDirectory()) {
            json.addProperty("type", "directory");
            File[] children = target.listFiles();
            List<File> list = children == null
                    ? new ArrayList<File>() : new ArrayList<File>(Arrays.asList(children));
            list.sort(Comparator.comparing((File file) -> !file.isDirectory())
                    .thenComparing(file -> file.getName().toLowerCase()));
            JsonArray entries = new JsonArray();
            for (File child : list) {
                JsonObject entry = new JsonObject();
                entry.addProperty("name", child.getName());
                entry.addProperty("directory", child.isDirectory());
                entry.addProperty("size", child.isDirectory() ? 0 : child.length());
                entry.addProperty("modified", child.lastModified());
                entries.add(entry);
            }
            json.add("entries", entries);
            sendJson(exchange, 200, json);
            return;
        }
        if (!target.isFile()) {
            sendError(exchange, 404, "file not found");
            return;
        }
        json.addProperty("type", "file");
        json.addProperty("size", target.length());
        json.addProperty("modified", target.lastModified());
        if (target.length() <= 512 * 1024 && isText(target)) {
            json.addProperty("content", readFile(target));
        }
        sendJson(exchange, 200, json);
    }

    private void notImplemented(HttpExchange exchange) throws IOException {
        if (!allowed(exchange)) return;
        sendError(exchange, 501, "MCP is not available in this build yet");
    }

    private void index(HttpExchange exchange) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            cors(exchange);
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        byte[] body = ("KodaDash is running.\nOpen the server console for the token.\n")
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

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

    private void cors(HttpExchange exchange) {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Headers", "Authorization, Content-Type");
        headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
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
            String body = readAll(in);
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

    private static boolean isText(File file) {
        String name = file.getName().toLowerCase();
        return name.endsWith(".txt") || name.endsWith(".log") || name.endsWith(".json")
                || name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".toml")
                || name.endsWith(".properties") || name.endsWith(".cfg") || name.endsWith(".conf")
                || name.endsWith(".sh") || name.endsWith(".bat") || name.endsWith(".md")
                || name.endsWith(".xml") || name.endsWith(".html") || name.endsWith(".css")
                || name.endsWith(".js") || name.endsWith(".java");
    }

    private static String readFile(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            return readAll(in);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeFile(File file, String content) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
