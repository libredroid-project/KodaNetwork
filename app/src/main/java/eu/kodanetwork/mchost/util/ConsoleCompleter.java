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

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * asks KodaDash for the same tab completion a local Minecraft console would use.
 *
 * the server side runs brigadier first and the bukkit command map second, so vanilla
 * arguments, subcommands, selectors, item/entity ids and plugin TabCompleters all show up.
 * when the phone cannot reach the plugin (offline, old KodaDash, dashboard password) the
 * caller falls back to {@link #localFallback}.
 */
public final class ConsoleCompleter {

    public static final class Result {
        public final List<String> suggestions;
        public final int from;
        public final int to;

        Result(List<String> suggestions, int from, int to) {
            this.suggestions = suggestions;
            this.from = from;
            this.to = to;
        }
    }

    public interface Callback {
        void onResult(Result result);
    }

    private static final String LOCAL_URL = "http://127.0.0.1:7867/api/console/complete";
    private static final String[] COMMON_COMMANDS = {
            "advancement", "ban", "bossbar", "clear", "clone", "damage", "data", "datapack",
            "deop", "difficulty", "effect", "enchant", "execute", "experience", "fill",
            "forceload", "function", "gamemode", "gamerule", "give", "help", "kill", "kick",
            "list", "locate", "me", "msg", "op", "pardon", "particle", "place", "playsound",
            "plugins", "recipe", "reload", "restart", "save-all", "save-off", "say", "scoreboard",
            "seed", "setblock", "setworldspawn", "spawn", "spectate", "spreadplayers", "stop",
            "summon", "tag", "team", "tell", "tellraw", "time", "title", "tp", "tps", "version",
            "weather", "whitelist", "world", "xp"
    };

    private final okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
            .connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private okhttp3.Call current;

    /** cancels the request that is still in flight. */
    public void cancel() {
        okhttp3.Call call = current;
        current = null;
        if (call != null) {
            try { call.cancel(); } catch (Exception ignored) {}
        }
    }

    /**
     * @param token the dashboard token from plugins/KodaDash/config.yml, empty to skip HTTP
     * @param input the line before the cursor, without a leading slash
     */
    public void request(String token, final String input, final int cursor, final Callback callback) {
        cancel();
        if (token == null || token.isEmpty()) {
            main.post(() -> callback.onResult(localFallback(input, cursor, null)));
            return;
        }
        String url = LOCAL_URL
                + "?input=" + android.net.Uri.encode(input)
                + "&cursor=" + Math.max(0, cursor)
                + "&limit=40";
        okhttp3.Request request = new okhttp3.Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer " + token)
                .build();
        final okhttp3.Call call = client.newCall(request);
        current = call;
        call.enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(okhttp3.Call call, java.io.IOException e) {
                if (call.isCanceled()) return;
                main.post(() -> callback.onResult(localFallback(input, cursor, null)));
            }

            @Override
            public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                try (okhttp3.Response r = response) {
                    if (!r.isSuccessful() || r.body() == null) {
                        main.post(() -> callback.onResult(localFallback(input, cursor, null)));
                        return;
                    }
                    JSONObject json = new JSONObject(r.body().string());
                    JSONArray array = json.optJSONArray("suggestions");
                    List<String> values = new ArrayList<>();
                    if (array != null) {
                        for (int i = 0; i < array.length(); i++) {
                            JSONObject entry = array.optJSONObject(i);
                            String text = entry != null ? entry.optString("text", "") : array.optString(i, "");
                            if (!text.isEmpty()) values.add(text);
                        }
                    }
                    int from = json.optInt("from", cursor);
                    int to = json.optInt("to", cursor);
                    main.post(() -> callback.onResult(new Result(values, from, to)));
                } catch (Exception e) {
                    main.post(() -> callback.onResult(localFallback(input, cursor, null)));
                }
            }
        });
    }

    /**
     * the same shape as the server answer, built from the last known command/player lists.
     * used when KodaDash is offline, too old, or a dashboard password protects it.
     */
    public static Result localFallback(String input, int cursor, Collection<String> players) {
        String before = input == null ? "" : input.substring(0, Math.max(0, Math.min(cursor, input.length())));
        String token = before.matches(".*\\s.*") ? before.replaceAll("^.*\\s", "") : before;
        int from = Math.max(0, before.length() - token.length());
        String prefix = token.toLowerCase(Locale.ROOT);
        List<String> values = new ArrayList<>();

        String trimmed = before.trim();
        int firstSpace = trimmed.indexOf(' ');
        if (firstSpace < 0) {
            for (String command : COMMON_COMMANDS) {
                if (command.startsWith(prefix)) values.add(command);
            }
        } else {
            String command = trimmed.substring(0, firstSpace).toLowerCase(Locale.ROOT);
            String[] hints = argumentHints(command);
            for (String hint : hints) {
                if (hint.toLowerCase(Locale.ROOT).startsWith(prefix)) values.add(hint);
            }
            if (players != null) {
                for (String player : players) {
                    if (player != null && player.toLowerCase(Locale.ROOT).startsWith(prefix)) values.add(player);
                }
            }
        }

        Collections.sort(values, String.CASE_INSENSITIVE_ORDER);
        if (values.size() > 40) values = new ArrayList<>(values.subList(0, 40));
        return new Result(values, from, before.length());
    }

    private static String[] argumentHints(String command) {
        switch (command) {
            case "gamemode": return new String[]{"survival", "creative", "adventure", "spectator"};
            case "difficulty": return new String[]{"peaceful", "easy", "normal", "hard"};
            case "weather": return new String[]{"clear", "rain", "thunder"};
            case "time": return new String[]{"set", "add", "query", "day", "noon", "night", "midnight"};
            case "whitelist": return new String[]{"add", "remove", "list", "reload", "on", "off"};
            case "ban": case "pardon": case "kick": case "op": case "deop":
            case "tp": case "teleport": case "give": case "clear": case "kill":
            case "msg": case "tell": case "spectate": return new String[]{"@a", "@p", "@r", "@s", "@e"};
            case "effect": return new String[]{"give", "clear"};
            default: return new String[0];
        }
    }
}
