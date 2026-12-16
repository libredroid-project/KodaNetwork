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
package de.kodahosting.kodadash.routes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import de.kodahosting.kodadash.KodaDash;
import de.kodahosting.kodadash.mcp.McpSettings;
import de.kodahosting.kodadash.mcp.McpTools;
import de.kodahosting.kodadash.protocol.McpProtocol;
import de.kodahosting.kodadash.server.RouteHandler;

import java.io.IOException;

public class McpRoute extends RouteHandler {
    private final McpProtocol protocol = new McpProtocol() {
        public String instructions() { return plugin.getMcpInstructions().build(); }
        public String version() { return plugin.getDescription().getVersion(); }
        public JsonArray definitions() { return plugin.getMcpTools().definitions(); }
        public JsonObject call(String name, JsonObject arguments, String remote) {
            long started = System.currentTimeMillis();
            McpTools.ToolResult result = plugin.getMcpTools().call(name, arguments);
            long duration = System.currentTimeMillis() - started;
            String error = result.error && result.json.has("error") ? result.json.get("error").getAsString() : null;
            plugin.getMcpAudit().log(name, arguments, !result.error, error, duration, remote);
            return result.json;
        }
    };

    @Override public void handle(HttpExchange exchange) throws IOException {
        if (!McpProtocol.validOrigin(exchange)) {
            sendError(exchange, 403, "Invalid origin");
            return;
        }
        super.handle(exchange);
    }

    public McpRoute(KodaDash plugin) {
        super(plugin);
    }

    private McpSettings settings() {
        return plugin.getMcpSettings();
    }

    /**
     * when MCP is off, the request falls through to handlePost/Get which answer
     * 404 without leaking whether a token exists.
     */
    @Override
    protected boolean authenticate(HttpExchange exchange) {
        McpSettings settings = settings();
        if (!settings.enabled() || settings.token().isEmpty()) return true;
        return plugin.getAuthManager().authenticateMcp(exchange, settings.token());
    }

    private boolean disabled() {
        McpSettings settings = settings();
        return !settings.enabled() || settings.token().isEmpty();
    }

    @Override
    protected void handleGet(HttpExchange exchange) throws IOException {
        methodNotAllowed(exchange);
    }

    @Override
    protected void handleDelete(HttpExchange exchange) throws IOException {
        methodNotAllowed(exchange);
    }

    @Override
    protected void handlePut(HttpExchange exchange) throws IOException {
        methodNotAllowed(exchange);
    }

    private void methodNotAllowed(HttpExchange exchange) throws IOException {
        if (disabled()) {
            sendError(exchange, 404, "Not found");
            return;
        }
        exchange.getResponseHeaders().set("Allow", "POST");
        exchange.getResponseHeaders().set("MCP-Protocol-Version", McpProtocol.DEFAULT_PROTOCOL);
        sendError(exchange, 405, "Method Not Allowed");
    }

    @Override
    protected void handlePost(HttpExchange exchange) throws IOException {
        if (disabled()) {
            sendError(exchange, 404, "Not found");
            return;
        }
        if (!"/mcp".equals(exchange.getRequestURI().getPath())) {
            sendError(exchange, 404, "Not found");
            return;
        }

        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType != null && !contentType.toLowerCase().contains("application/json")) {
            sendError(exchange, 415, "Content-Type must be application/json");
            return;
        }

        String body = readBody(exchange);
        if (body == null) {
            sendError(exchange, 413, "Request body too large");
            return;
        }
        protocol.respond(exchange, body);
    }
}
