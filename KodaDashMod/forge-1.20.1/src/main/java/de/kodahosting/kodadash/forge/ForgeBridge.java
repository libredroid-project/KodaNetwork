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

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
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

/**
 * All Minecraft access lives here. The shared HTTP layer never touches server classes
 * directly, so Fabric and NeoForge use the same API through their own adapters.
 */
public final class ForgeBridge implements KodaDashHost {
    private final MinecraftServer server;

    public ForgeBridge(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public File serverDirectory() {
        try {
            return server.getServerDirectory();
        } catch (Throwable ignored) {
            return new File(".");
        }
    }

    @Override
    public File dataDirectory() {
        File dir = new File(serverDirectory(), "config/kodadash");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    public File logFile() {
        File latest = new File(serverDirectory(), "logs/latest.log");
        if (latest.isFile()) return latest;
        return new File(serverDirectory(), "server.log");
    }

    @Override
    public JsonObject status() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("software", "Forge");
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

    /** the companion app reads this file for the server card, same shape as the plugin. */
    public void writeStats() {
        try {
            JsonObject json = status();
            json.addProperty("updatedAt", System.currentTimeMillis());
            File target = new File(dataDirectory(), "stats.json");
            java.nio.file.Files.write(target.toPath(),
                    json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // best effort, the dashboard falls back to the API values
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

    public double tps() {
        try {
            long[] times = server.tickTimes;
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

    /**
     * Runs the command on the server thread and waits for it to finish. The output itself
     * goes to the console/log; the caller gets the Brigadier result code.
     */
    @Override
    public int applyConsoleLine(String command) {
        final int[] result = {-1};
        final CountDownLatch latch = new CountDownLatch(1);
        server.execute(() -> {
            try {
                ParseResults<CommandSourceStack> parse = server.getCommands().getDispatcher()
                        .parse(command, server.createCommandSourceStack());
                result[0] = server.getCommands().performCommand(parse, command);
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
            CommandSourceStack source = server.createCommandSourceStack();
            Suggestions suggestions = server.getCommands().getDispatcher()
                    .getCompletionSuggestions(server.getCommands().getDispatcher()
                            .parse(input, source)).join();
            for (Suggestion suggestion : suggestions.getList()) {
                if (!result.contains(suggestion.getText())) result.add(suggestion.getText());
            }
        } catch (Throwable ignored) {
            // a half typed command often fails to parse; the local fallback handles it
        }
        return result;
    }

    @Override
    public String readLogTail(int lines) {
        File file = logFile();
        if (!file.isFile()) return "";
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long length = raf.length();
            long start = Math.max(0, length - 2 * 1024 * 1024);
            raf.seek(start);
            byte[] data = new byte[(int) (length - start)];
            raf.readFully(data);
            String text = new String(data, StandardCharsets.UTF_8);
            String[] split = text.split("\\r?\\n", -1);
            int from = Math.max(0, split.length - Math.max(1, lines));
            StringBuilder out = new StringBuilder();
            for (int i = from; i < split.length; i++) out.append(split[i]).append('\n');
            return out.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
