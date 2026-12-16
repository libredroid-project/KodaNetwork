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
package de.kodahosting.kodadash.protocol;

import com.google.gson.*;
import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Shared stateless JSON-RPC transport. Both server types supply their own authenticated tool adapter. */
public abstract class McpProtocol {
    public abstract String instructions();
    public abstract String version();
    public abstract JsonArray definitions();
    public abstract JsonObject call(String name, JsonObject arguments, String remote);

    public static boolean validOrigin(HttpExchange exchange) {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin == null) return true;
        if (exchange.getRequestHeaders().get("Origin").size() != 1) return false;
        String host = exchange.getRequestHeaders().getFirst("Host");
        return "https://host.kodanetwork.eu".equals(origin)
                || (host != null && host.matches("(127[.]0[.]0[.]1|localhost)(:[0-9]{1,5})?")
                    && (origin.equalsIgnoreCase("https://" + host)
                    || origin.equalsIgnoreCase("http://" + host)));
    }

    public static final String DEFAULT_PROTOCOL = "2025-11-25";
    private static final Set<String> KNOWN_PROTOCOLS = new HashSet<String>(Arrays.asList(
            "2024-11-05", "2025-03-26", "2025-06-18", DEFAULT_PROTOCOL));

    public void respond(HttpExchange exchange, String body) throws IOException {
        String protocol = exchange.getRequestHeaders().getFirst("MCP-Protocol-Version");
        if (protocol != null && !KNOWN_PROTOCOLS.contains(protocol)) {
            send(exchange, 400, rpcError(null, -32600, "Unsupported protocol version"));
            return;
        }
        if (body.trim().isEmpty()) {
            sendRpc(exchange, rpcError(null, -32700, "Parse error: empty body"));
            return;
        }

        JsonElement parsed;
        try {
            parsed = new JsonParser().parse(body);
        } catch (Exception e) {
            sendRpc(exchange, rpcError(null, -32700, "Parse error"));
            return;
        }

        if (parsed == null) {
            sendRpc(exchange, rpcError(null, -32700, "Parse error"));
            return;
        }

        if (parsed.isJsonArray()) {
            handleBatch(exchange, parsed.getAsJsonArray());
            return;
        }
        if (!parsed.isJsonObject()) {
            sendRpc(exchange, rpcError(null, -32600, "Invalid Request"));
            return;
        }

        JsonObject response = handleRequest(exchange, parsed.getAsJsonObject());
        if (response == null) {
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
            return;
        }
        sendRpc(exchange, response);
    }

    private void handleBatch(HttpExchange exchange, JsonArray batch) throws IOException {
        if (batch.size() == 0 || batch.size() > 20) {
            sendRpc(exchange, rpcError(null, -32600, "Invalid batch size"));
            return;
        }
        JsonArray responses = new JsonArray();
        for (int i = 0; i < batch.size(); i++) {
            JsonElement entry = batch.get(i);
            if (entry == null || !entry.isJsonObject()) {
                responses.add(rpcError(null, -32600, "Invalid Request"));
                continue;
            }
            JsonObject response = handleRequest(exchange, entry.getAsJsonObject());
            if (response != null) responses.add(response);
        }
        if (responses.size() == 0) {
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
            return;
        }
        sendRpc(exchange, responses);
    }

    /**
     * @return the JSON-RPC response, or null for a notification.
     */
    private JsonObject handleRequest(HttpExchange exchange, JsonObject request) {
        JsonElement id = request.has("id") ? request.get("id") : null;
        boolean notification = id == null;
        if (!new JsonPrimitive("2.0").equals(request.get("jsonrpc"))
                || (id != null && (!id.isJsonPrimitive() || id.getAsJsonPrimitive().isBoolean())))
            return rpcError(null, -32600, "Invalid Request");
        if (notification && (request.has("result") || request.has("error"))) return null;
        if (request.has("params") && !request.get("params").isJsonObject())
            return rpcError(id, -32602, "Invalid params");

        if (!request.has("method") || request.get("method").isJsonNull()
                || !request.get("method").isJsonPrimitive() || !request.getAsJsonPrimitive("method").isString()) {
            return rpcError(id, -32600, "Invalid Request: missing method");
        }
        String method = request.get("method").getAsString();
        JsonObject params = request.has("params") && request.get("params").isJsonObject()
                ? request.getAsJsonObject("params") : new JsonObject();

        if ("notifications/initialized".equals(method) || "notifications/cancelled".equals(method)) {
            return notification ? null : rpcResult(id, new JsonObject());
        }
        if ("ping".equals(method)) {
            return notification ? null : rpcResult(id, new JsonObject());
        }
        if ("initialize".equals(method)) {
            return notification ? null : rpcResult(id, initialize(params));
        }
        if ("tools/list".equals(method)) {
            JsonObject result = new JsonObject();
            result.add("tools", definitions());
            return notification ? null : rpcResult(id, result);
        }
        if ("tools/call".equals(method)) {
            return notification ? null : toolsCall(exchange, id, params);
        }
        return notification ? null : rpcError(id, -32601, "Method not found: " + method);
    }

    private JsonObject initialize(JsonObject params) {
        String requested = params.has("protocolVersion") && params.get("protocolVersion").isJsonPrimitive()
                ? params.get("protocolVersion").getAsString() : DEFAULT_PROTOCOL;
        String protocol = KNOWN_PROTOCOLS.contains(requested) ? requested : DEFAULT_PROTOCOL;

        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", protocol);

        JsonObject capabilities = new JsonObject();
        JsonObject toolsCapability = new JsonObject();
        toolsCapability.addProperty("listChanged", false);
        capabilities.add("tools", toolsCapability);
        result.add("capabilities", capabilities);

        JsonObject serverInfo = new JsonObject();
        serverInfo.addProperty("name", "KodaDash");
        serverInfo.addProperty("version", version());
        result.add("serverInfo", serverInfo);

        result.addProperty("instructions", instructions());
        return result;
    }

    private JsonObject toolsCall(HttpExchange exchange, JsonElement id, JsonObject params) {
        if (!params.has("name") || !params.get("name").isJsonPrimitive() || !params.getAsJsonPrimitive("name").isString()
                || (params.has("arguments") && !params.get("arguments").isJsonObject())) {
            return rpcError(id, -32602, "Invalid params: missing tool name");
        }
        String name = params.get("name").getAsString();
        JsonObject arguments = params.has("arguments") && params.get("arguments").isJsonObject()
                ? params.getAsJsonObject("arguments") : new JsonObject();

        String remote = exchange.getRemoteAddress().getAddress().getHostAddress();
        JsonObject result = call(name, arguments, remote);
        JsonObject content = new JsonObject();
        content.addProperty("type", "text");
        content.addProperty("text", result.toString());
        JsonArray blocks = new JsonArray();
        blocks.add(content);
        JsonObject response = new JsonObject();
        response.add("content", blocks);
        response.addProperty("isError", result.has("error"));
        return rpcResult(id, response);
    }

    private void sendRpc(HttpExchange exchange, JsonElement response) throws IOException {
        send(exchange, 200, response);
    }

    private void send(HttpExchange exchange, int status, JsonElement response) throws IOException {
        String version = exchange.getRequestHeaders().getFirst("MCP-Protocol-Version");
        if (response.isJsonObject() && response.getAsJsonObject().has("result")) {
            JsonObject result = response.getAsJsonObject().getAsJsonObject("result");
            if (result.has("protocolVersion")) version = result.get("protocolVersion").getAsString();
        }
        exchange.getResponseHeaders().set("MCP-Protocol-Version", KNOWN_PROTOCOLS.contains(version) ? version : DEFAULT_PROTOCOL);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
    }

    private static JsonObject rpcResult(JsonElement id, JsonObject result) {
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? JsonNull.INSTANCE : id);
        response.add("result", result);
        return response;
    }

    private static JsonObject rpcError(JsonElement id, int code, String message) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);

        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? JsonNull.INSTANCE : id);
        response.add("error", error);
        return response;
    }
}
