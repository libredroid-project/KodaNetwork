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
package de.kodahosting.kodadash.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import de.kodahosting.kodadash.core.KodaDashHost;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** NeoForge adapter for the shared KodaDash API. */
public final class NeoForgeBridge implements KodaDashHost {
    private final MinecraftServer server;

    public NeoForgeBridge(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public File serverDirectory() {
        try {
            java.nio.file.Path directory = server.getServerDirectory();
            // 1.21.1 returns an empty relative path, which would resolve to /config
            if (directory != null && !directory.toString().isEmpty()) {
                return directory.toFile();
            }
        } catch (Throwable ignored) {
        }
        return new File(".");
    }

    @Override
    public File dataDirectory() {
        File dir = new File(serverDirectory(), "config/kodadash");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    @Override
    public JsonObject status() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("software", "NeoForge");
        try {
            json.addProperty("version", server.getServerVersion());
        } catch (Throwable ignored) {
            json.addProperty("version", "unknown");
        }
        try {
            json.addProperty("motd", server.getMotd());
        } catch (Throwable ignored) {
            json.addProperty("motd", "");
        }
        json.addProperty("players", server.getPlayerList().getPlayerCount());
        json.addProperty("maxPlayers", server.getPlayerList().getMaxPlayers());
        json.addProperty("tps", tps());
        json.addProperty("uptimeMs", server.getTickCount() * 50L);
        Runtime runtime = Runtime.getRuntime();
        json.addProperty("ramUsedMb", (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024);
        json.addProperty("ramMaxMb", runtime.maxMemory() / 1024 / 1024);
        return json;
    }

    public void writeStats() {
        try {
            JsonObject json = status();
            json.addProperty("updatedAt", System.currentTimeMillis());
            File target = new File(dataDirectory(), "stats.json");
            java.nio.file.Files.write(target.toPath(),
                    json.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public JsonArray players() {
        JsonArray array = new JsonArray();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            JsonObject json = new JsonObject();
            json.addProperty("name", player.getName().getString());
            json.addProperty("uuid", player.getUUID().toString());
            array.add(json);
        }
        return array;
    }

    private double tps() {
        try {
            long[] times = null;
            for (java.lang.reflect.Field field : MinecraftServer.class.getFields()) {
                if (field.getType() == long[].class) {
                    times = (long[]) field.get(server);
                    break;
                }
            }
            if (times == null || times.length == 0) return 20.0;
            int count = Math.min(100, times.length);
            long total = 0;
            for (int i = 0; i < count; i++) total += times[i];
            double averageMs = total / (double) count / 1_000_000.0;
            if (averageMs <= 0) return 20.0;
            return Math.min(20.0, 1000.0 / averageMs);
        } catch (Throwable ignored) {
            return 20.0;
        }
    }

    @Override
    public int applyConsoleLine(String line) {
        final int[] result = {-1};
        final CountDownLatch latch = new CountDownLatch(1);
        server.execute(() -> {
            try {
                CommandDispatcher<CommandSourceStack> dispatcher =
                        server.getCommands().getDispatcher();
                ParseResults<CommandSourceStack> parse =
                        dispatcher.parse(line, server.createCommandSourceStack());
                result[0] = dispatcher.execute(parse);
            } catch (Throwable ignored) {
                result[0] = -1;
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return result[0];
    }

    @Override
    public List<String> complete(String input) {
        List<String> result = new ArrayList<>();
        try {
            CommandDispatcher<CommandSourceStack> dispatcher =
                    server.getCommands().getDispatcher();
            ParseResults<CommandSourceStack> parse =
                    dispatcher.parse(input, server.createCommandSourceStack());
            Suggestions suggestions = dispatcher.getCompletionSuggestions(parse).join();
            for (Suggestion suggestion : suggestions.getList()) {
                if (!result.contains(suggestion.getText())) result.add(suggestion.getText());
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    @Override
    public String readLogTail(int lines) {
        File file = new File(serverDirectory(), "logs/latest.log");
        if (!file.isFile()) return "";
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long length = raf.length();
            long start = Math.max(0, length - 2 * 1024 * 1024);
            raf.seek(start);
            byte[] data = new byte[(int) (length - start)];
            raf.readFully(data);
            String content = new String(data, StandardCharsets.UTF_8);
            String[] split = content.split("\\r?\\n", -1);
            int from = Math.max(0, split.length - Math.max(1, lines));
            StringBuilder out = new StringBuilder();
            for (int i = from; i < split.length; i++) out.append(split[i]).append('\n');
            return out.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
