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
import com.google.gson.JsonPrimitive;
import com.sun.net.httpserver.HttpExchange;
import de.kodahosting.kodadash.KodaDash;
import de.kodahosting.kodadash.server.RouteHandler;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * reads the console, streams it over SSE and takes commands.
 * handle() is overridden because of the sub-paths (/stream, /command).
 *
 * reconnects: every SSE frame carries an {@code id:} with the line index, so the browser
 * sends {@code Last-Event-ID} when it comes back. that or an explicit {@code ?since=}
 * parameter backfills what it missed, so a dropped tunnel does not lose output.
 */
public class ConsoleRoute extends RouteHandler {

    public ConsoleRoute(KodaDash plugin) {
        super(plugin);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            applyCors(exchange);

            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!plugin.getAuthManager().authenticate(exchange)) {
                sendError(exchange, 401, "Unauthorized");
                return;
            }

            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();

            if (path.endsWith("/stream") && "GET".equalsIgnoreCase(method)) {
                handleStream(exchange);
            } else if (path.endsWith("/commands") && "GET".equalsIgnoreCase(method)) {
                handleCommandList(exchange);
            } else if (path.endsWith("/complete") && "GET".equalsIgnoreCase(method)) {
                handleComplete(exchange);
            } else if (path.endsWith("/command") && "POST".equalsIgnoreCase(method)) {
                handleCommand(exchange);
            } else if ("GET".equalsIgnoreCase(method)) {
                handleGet(exchange);
            } else {
                sendError(exchange, 405, "Method Not Allowed");
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Console route error: " + e.getMessage());
            try {
                sendError(exchange, 500, "Internal Server Error");
            } catch (IOException ignored) {}
        }
    }

    @Override
    protected void handleGet(HttpExchange exchange) throws IOException {
        int since = readIntParam(exchange, "since", -1);

        Object linesData;
        if (since >= 0) {
            linesData = plugin.getConsoleManager().getLinesSince(since);
        } else {
            linesData = plugin.getConsoleManager().getRecentLines();
        }

        JsonObject response = new JsonObject();
        response.add("lines", gson.toJsonTree(linesData));
        response.addProperty("total", plugin.getConsoleManager().getTotalLines());
        response.addProperty("clients", plugin.getConsoleManager().getConnectedClients());

        sendJson(exchange, 200, response);
    }

    /**
     * the SSE endpoint for the live console. it sends a backfill snapshot first and then
     * hands the socket to a writer thread in the ConsoleManager, which owns it from there.
     */
    private void handleStream(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.getResponseHeaders().set("X-Accel-Buffering", "no");
        exchange.sendResponseHeaders(200, 0);

        OutputStream os = exchange.getResponseBody();
        os.write("retry: 1000\n\n".getBytes(StandardCharsets.UTF_8));
        os.flush();

        // where to resume: the browser sends Last-Event-ID, but ?since= wins when it is there
        int since = readIntParam(exchange, "since", -1);
        String lastEventId = exchange.getRequestHeaders().getFirst("Last-Event-ID");
        if (since < 0 && lastEventId != null) {
            try {
                since = Integer.parseInt(lastEventId.trim()) + 1;
            } catch (NumberFormatException ignored) {}
        }

        List<JsonObject> backfill = since >= 0
                ? plugin.getConsoleManager().getLinesSince(since)
                : plugin.getConsoleManager().getRecentLines();
        List<String> frames = new ArrayList<>(backfill.size());
        for (JsonObject line : backfill) {
            frames.add(plugin.getConsoleManager().buildFrame(line));
        }

        plugin.getConsoleManager().registerSseListener(os, exchange, frames);
        // the exchange stays open on purpose, the ConsoleManager writer owns the socket now
    }

    /**
     * runs a server command, that is the POST.
     */
    private void handleCommand(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        if (body == null) {
            sendError(exchange, 413, "Request body too large");
            return;
        }
        if (body.trim().isEmpty()) {
            sendError(exchange, 400, "Missing request body");
            return;
        }

        JsonObject json;
        try {
            json = new com.google.gson.JsonParser().parse(body).getAsJsonObject();
        } catch (Exception e) {
            sendError(exchange, 400, "Malformed JSON body");
            return;
        }

        if (!json.has("command") || json.get("command").isJsonNull()) {
            sendError(exchange, 400, "Missing command parameter");
            return;
        }

        String command = json.get("command").getAsString().trim();
        if (command.isEmpty()) {
            sendError(exchange, 400, "Empty command");
            return;
        }

        if (plugin.getConsoleManager().isCommandBlocked(command)) {
            sendError(exchange, 403, "This command is blocked");
            return;
        }

        boolean dispatched = plugin.getConsoleManager().executeCommand(command);

        JsonObject response = new JsonObject();
        response.addProperty("success", dispatched);
        response.addProperty("command", command);
        sendJson(exchange, dispatched ? 200 : 403, response);
    }

    /**
     * completions for the console input: every command the server knows with the namespace
     * stripped, plus the online player names. a few common commands also get argument hints so
     * the browser can complete the second word.
     */
    /**
     * full tab completion for one input line. brigadier gives vanilla arguments, subcommands,
     * selectors and entity/item ids; the command map adds the plugin TabCompleters. both run
     * on the main thread and the result is capped so a stuck completer cannot hold the request.
     */
    private void handleComplete(HttpExchange exchange) throws IOException {
        String input = readQueryParam(exchange, "input");
        if (input == null) input = "";
        if (input.startsWith("/")) input = input.substring(1);
        if (input.length() > 512) input = input.substring(0, 512);

        int cursor = readIntParam(exchange, "cursor", input.length());
        if (cursor < 0) cursor = 0;
        if (cursor > input.length()) cursor = input.length();
        int limit = Math.max(1, Math.min(100, readIntParam(exchange, "limit", 50)));

        final String completeInput = input;
        final int completeCursor = cursor;
        final int completeLimit = limit;

        JsonObject response;
        try {
            Future<JsonObject> future = Bukkit.getScheduler().callSyncMethod(plugin,
                    () -> completeOnMain(completeInput, completeCursor, completeLimit));
            response = future.get(400, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // a slow plugin completer must not block the console; the client falls back locally
            response = new JsonObject();
            response.add("suggestions", new JsonArray());
            response.addProperty("from", tokenStart(completeInput, completeCursor));
            response.addProperty("to", completeCursor);
            response.addProperty("source", "timeout");
        }
        sendJson(exchange, 200, response);
    }

    /** runs on the server thread: brigadier first, then the command map for plugin completers. */
    private JsonObject completeOnMain(String input, int cursor, int limit) {
        Set<String> values = new LinkedHashSet<>();
        int from = tokenStart(input, cursor);
        int to = cursor;
        String source = "commandmap";

        try {
            JsonObject brigadier = completeWithBrigadier(input, cursor, values);
            if (brigadier != null) {
                from = brigadier.get("from").getAsInt();
                to = brigadier.get("to").getAsInt();
                source = "brigadier";
            }
        } catch (Throwable ignored) {
            // not a brigadier server, or the mappings changed; the command map below still works
        }

        try {
            List<String> raw = completeWithCommandMap(input, cursor);
            if (raw != null) {
                for (String value : raw) {
                    if (value != null && !value.isEmpty()) values.add(value);
                }
            }
        } catch (Throwable ignored) {
            // suggestions are best effort, an empty result is still a valid answer
        }

        List<String> sorted = new ArrayList<>(values);
        Collections.sort(sorted, String.CASE_INSENSITIVE_ORDER);
        JsonArray suggestions = new JsonArray();
        for (int i = 0; i < sorted.size() && i < limit; i++) {
            JsonObject entry = new JsonObject();
            entry.addProperty("text", sorted.get(i));
            suggestions.add(entry);
        }

        JsonObject response = new JsonObject();
        response.add("suggestions", suggestions);
        response.addProperty("from", Math.max(0, Math.min(from, to)));
        response.addProperty("to", Math.max(0, Math.min(to, input.length())));
        response.addProperty("source", source);
        return response;
    }

    /**
     * brigadier through reflection: spigot has no compile-time dependency on the mapped
     * server classes, and paper keeps the dispatcher on the NMS server instance.
     */
    private JsonObject completeWithBrigadier(String input, int cursor, Set<String> values) throws Exception {
        Object craftServer = Bukkit.getServer();
        Object nmsServer = findMethod(craftServer.getClass(), "getServer", 0).invoke(craftServer);
        if (nmsServer == null) return null;
        Object commands = findMethod(nmsServer.getClass(), "getCommands", 0).invoke(nmsServer);
        if (commands == null) return null;
        Object dispatcher = findMethod(commands.getClass(), "getDispatcher", 0).invoke(commands);
        if (dispatcher == null) return null;

        Object commandSource = null;
        for (Method method : nmsServer.getClass().getMethods()) {
            if (method.getName().equals("createCommandSourceStack") && method.getParameterCount() == 0) {
                commandSource = method.invoke(nmsServer);
                break;
            }
        }
        if (commandSource == null) return null;

        Method parse = null;
        for (Method method : dispatcher.getClass().getMethods()) {
            if (method.getName().equals("parse") && method.getParameterCount() == 2
                    && method.getParameterTypes()[0] == String.class
                    && method.getParameterTypes()[1].isInstance(commandSource)) {
                parse = method;
                break;
            }
        }
        if (parse == null) return null;
        Object parseResult = parse.invoke(dispatcher, input, commandSource);

        Method completions = null;
        for (Method method : dispatcher.getClass().getMethods()) {
            if (method.getName().equals("getCompletionSuggestions") && method.getParameterCount() == 2) {
                completions = method;
                break;
            }
        }
        if (completions == null) return null;
        Object suggestions = completions.invoke(dispatcher, parseResult, cursor);
        if (suggestions == null) return null;

        Object range = suggestions.getClass().getMethod("getRange").invoke(suggestions);
        int from = (Integer) range.getClass().getMethod("getStart").invoke(range);
        int to = (Integer) range.getClass().getMethod("getEnd").invoke(range);

        Object list = suggestions.getClass().getMethod("getList").invoke(suggestions);
        if (list instanceof List) {
            for (Object suggestion : (List<?>) list) {
                Object text = suggestion.getClass().getMethod("getText").invoke(suggestion);
                if (text != null) values.add(String.valueOf(text));
            }
        }

        JsonObject result = new JsonObject();
        result.addProperty("from", from);
        result.addProperty("to", to);
        return result;
    }

    /** bukkit command map: command names and every plugin TabCompleter. */
    private List<String> completeWithCommandMap(String input, int cursor) {
        String before = input.substring(0, cursor);
        CommandSender sender = Bukkit.getConsoleSender();
        Object map = null;
        try {
            map = findMethod(Bukkit.getServer().getClass(), "getCommandMap", 0).invoke(Bukkit.getServer());
        } catch (Throwable ignored) {}
        if (map == null) return null;

        try {
            Method tabComplete = map.getClass().getMethod("tabComplete", CommandSender.class, String.class);
            Object raw = tabComplete.invoke(map, sender, before);
            if (raw instanceof List) {
                @SuppressWarnings("unchecked")
                List<String> list = (List<String>) raw;
                return list;
            }
        } catch (Throwable ignored) {}

        // older command maps do not expose tabComplete(CommandSender, String): resolve the
        // first token and call its own tab completer with the arguments split the bukkit way
        try {
            String[] parts = before.split(" ", -1);
            if (parts.length == 0 || parts[0].isEmpty()) return null;
            Object command = map.getClass().getMethod("getCommand", String.class).invoke(map, parts[0]);
            if (command == null) return null;
            String[] args = new String[Math.max(0, parts.length - 1)];
            System.arraycopy(parts, 1, args, 0, args.length);
            Object raw = command.getClass().getMethod("tabComplete", CommandSender.class, String.class, String[].class)
                    .invoke(command, sender, parts[0], args);
            if (raw instanceof List) {
                @SuppressWarnings("unchecked")
                List<String> list = (List<String>) raw;
                return list;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Method findMethod(Class<?> type, String name, int parameters) throws NoSuchMethodException {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameters) {
                return method;
            }
        }
        return type.getMethod(name);
    }

    private static int tokenStart(String input, int cursor) {
        int start = Math.max(0, Math.min(cursor, input.length()));
        while (start > 0 && !Character.isWhitespace(input.charAt(start - 1))) start--;
        return start;
    }

    private String readQueryParam(HttpExchange exchange, String name) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null) return null;
        for (String param : query.split("&")) {
            String[] pair = param.split("=", 2);
            if (pair.length > 1 && name.equals(pair[0])) {
                try {
                    return URLDecoder.decode(pair[1], StandardCharsets.UTF_8.name());
                } catch (Exception ignored) {
                    return pair[1];
                }
            }
        }
        return null;
    }

    private void handleCommandList(HttpExchange exchange) throws IOException {
        JsonArray commands = new JsonArray();
        java.util.TreeSet<String> names = new java.util.TreeSet<>();

        try {
            Object server = Bukkit.getServer();
            Object commandMap = server.getClass().getMethod("getCommandMap").invoke(server);
            Object all = commandMap.getClass().getMethod("getCommands").invoke(commandMap);

            // old servers hand back a Map<String, Command>, new ones a Collection<Command>
            if (all instanceof java.util.Map) {
                for (Object key : ((java.util.Map<?, ?>) all).keySet()) {
                    addCommandName(names, String.valueOf(key));
                }
            } else if (all instanceof java.util.Collection) {
                for (Object entry : (java.util.Collection<?>) all) {
                    if (entry instanceof Command) {
                        Command command = (Command) entry;
                        addCommandName(names, command.getName());
                        for (String alias : command.getAliases()) addCommandName(names, alias);
                    } else {
                        addCommandName(names, String.valueOf(entry));
                    }
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not read the command map: " + t.getMessage());
        }

        for (String name : names) commands.add(new JsonPrimitive(name));

        JsonArray players = new JsonArray();
        for (Player player : Bukkit.getOnlinePlayers()) players.add(new JsonPrimitive(player.getName()));

        JsonObject arguments = new JsonObject();
        addHints(arguments, "gamemode", "survival", "creative", "adventure", "spectator");
        addHints(arguments, "difficulty", "peaceful", "easy", "normal", "hard");
        addHints(arguments, "weather", "clear", "rain", "thunder");
        addHints(arguments, "time", "set", "add", "query");
        addHints(arguments, "kill", "@e", "@a");
        addHints(arguments, "defaultgamemode", "survival", "creative", "adventure", "spectator");

        JsonObject response = new JsonObject();
        response.add("commands", commands);
        response.add("players", players);
        response.add("arguments", arguments);
        sendJson(exchange, 200, response);
    }

    /** names arrive namespaced ("minecraft:give"), but people type the plain name. */
    private void addCommandName(java.util.Set<String> names, String raw) {
        String name = raw == null ? "" : raw.trim().toLowerCase();
        int colon = name.indexOf(':');
        if (colon >= 0) name = name.substring(colon + 1);
        if (!name.isEmpty() && name.matches("[a-z0-9_-]+")) names.add(name);
    }

    private void addHints(JsonObject target, String command, String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) array.add(new JsonPrimitive(value));
        target.add(command, array);
    }

    /** reads an int query parameter, the fallback catches garbage and missing ones. */
    private int readIntParam(HttpExchange exchange, String name, int fallback) {
        String query = exchange.getRequestURI().getQuery();
        if (query == null) return fallback;
        for (String param : query.split("&")) {
            String[] pair = param.split("=", 2);
            if (pair.length > 1 && name.equals(pair[0])) {
                try {
                    return Integer.parseInt(pair[1]);
                } catch (NumberFormatException ignored) {
                    return fallback;
                }
            }
        }
        return fallback;
    }
}
