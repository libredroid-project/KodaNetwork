// SPDX-License-Identifier: GPL-3.0-only
package de.kodahosting.kodadash.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.kodanetwork.mchost.util.RconClient;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Works across mappings and loader releases using the dedicated server's local console. */
public final class PortableHost implements KodaDashHost {
    private final File root = new File(".").getAbsoluteFile();
    private final Properties config = new Properties();
    private final long started = System.nanoTime();
    private final String software = System.getProperty("koda.loader", "Forge");
    private final String version = System.getProperty("koda.game", "unknown");
    private volatile JsonArray players = new JsonArray();
    private volatile double tps;
    // Owned by KodaDash-local only. HTTP/MCP commands use separate one-shot connections.
    private RconClient.Session sampler;
    private long lastTicks = -1, lastSample;
    private static final Pattern LAST_NUMBER = Pattern.compile("(\\d+)\\D*$");
    private static final Pattern PLAYER = Pattern.compile("([A-Za-z0-9_]{1,16})(?: \\(([0-9a-fA-F-]{36})\\))?");

    public static void launch() {
        Thread waiter = new Thread(() -> {
            PortableHost host = null;
            try {
                host = new PortableHost();
                // Do not open the dashboard during setup or keep a failed server alive.
                while (!host.poll()) Thread.sleep(3000);
                KodaDashHttpServer dashboard = new KodaDashHttpServer(host);
                dashboard.start();
                Runtime.getRuntime().addShutdownHook(new Thread(dashboard::stop));
                do {
                    JsonObject status = host.status();
                    status.addProperty("updatedAt", System.currentTimeMillis());
                    try {
                        Files.write(new File(host.dataDirectory(), "stats.json").toPath(),
                                status.toString().getBytes(StandardCharsets.UTF_8));
                    } catch (IOException ignored) {}
                    Thread.sleep(10000);
                    host.poll();
                } while (!Thread.currentThread().isInterrupted());
            } catch (Exception problem) {
                System.err.println("[KodaDash] Portable host stopped: " + problem);
            } finally {
                if (host != null) host.disconnectSampler();
            }
        }, "KodaDash-local");
        waiter.setDaemon(true);
        waiter.start();
    }

    PortableHost() throws IOException {
        try (InputStream input = new FileInputStream(new File(root, "server.properties"))) {
            config.load(input);
        }
        if (!"127.0.0.1".equals(config.getProperty("server-ip")) ||
                !"true".equals(config.getProperty("enable-rcon")) || config.getProperty("rcon.password", "").isEmpty()) {
            throw new IOException("Local RCON is required");
        }
    }

    private String command(String line) {
        return RconClient.runCommandForOutput("127.0.0.1", Integer.parseInt(config.getProperty("rcon.port")),
                config.getProperty("rcon.password"), line);
    }

    private void disconnectSampler() {
        if (sampler != null) sampler.close();
        sampler = null;
    }

    private String queryStatus(String query) {
        // Only retry a read on a previously established, now stale connection.
        // Never spin on a rejected login or replay a console command.
        if (sampler != null) {
            try {
                return sampler.execute(query);
            } catch (IOException stale) {
                disconnectSampler();
            }
        }
        try {
            sampler = RconClient.connect("127.0.0.1", Integer.parseInt(config.getProperty("rcon.port")),
                    config.getProperty("rcon.password"));
            return sampler.execute(query);
        } catch (IOException unavailable) {
            disconnectSampler();
            return null;
        }
    }

    private boolean poll() {
        String list = queryStatus("list");
        if (list == null) return false;
        players = parsePlayers(list);
        // Measure the change in game time instead of inventing 20 TPS. Unsupported commands,
        // paused worlds and clock resets leave the value unknown until two valid samples.
        String time = queryStatus("time query gametime");
        long now = System.nanoTime();
        Matcher match = LAST_NUMBER.matcher(time == null ? "" : time.trim());
        if (match.find()) {
            long ticks = Long.parseLong(match.group(1));
            if (lastTicks >= 0 && ticks >= lastTicks && now > lastSample)
                tps = Math.min(20.0, (ticks - lastTicks) * 1e9 / (now - lastSample));
            lastTicks = ticks;
            lastSample = now;
        }
        return true;
    }

    static JsonArray parsePlayers(String response) {
        JsonArray result = new JsonArray();
        String clean = response.replaceAll("§.", "");
        int colon = clean.indexOf(':');
        if (colon < 0) return result;
        for (String part : clean.substring(colon + 1).split(",")) {
            Matcher match = PLAYER.matcher(part.trim());
            if (!match.matches()) continue;
            JsonObject player = new JsonObject();
            player.addProperty("name", match.group(1));
            if (match.group(2) != null) player.addProperty("uuid", match.group(2));
            result.add(player);
        }
        return result;
    }

    public File serverDirectory() { return root; }
    public File dataDirectory() { return new File(root, "config/kodadash"); }
    public JsonArray players() { return players; }

    public JsonObject status() {
        JsonObject info = new JsonObject();
        info.addProperty("software", software);
        info.addProperty("version", version);
        info.addProperty("motd", config.getProperty("motd", ""));
        info.addProperty("players", players.size());
        info.addProperty("maxPlayers", Integer.parseInt(config.getProperty("max-players", "20")));
        info.addProperty("uptimeMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        Runtime runtime = Runtime.getRuntime();
        info.addProperty("ramUsedMb", (runtime.totalMemory() - runtime.freeMemory()) / 1048576);
        info.addProperty("ramMaxMb", runtime.maxMemory() / 1048576);
        info.addProperty("tps", tps);
        return info;
    }

    public int applyConsoleLine(String line) { return command(line) == null ? -1 : 1; }

    @Override public JsonObject execute(String line) {
        String response = command(line);
        JsonObject json = new JsonObject();
        json.addProperty("ok", response != null);
        json.addProperty("result", response == null ? -1 : 1);
        if (response != null) json.addProperty("output", response);
        return json;
    }

    public List<String> complete(String input) {
        List<String> candidates = new ArrayList<>();
        if (input.indexOf(' ') < 0) {
            Collections.addAll(candidates, "list", "say", "help", "time", "weather", "gamerule",
                    "gamemode", "difficulty", "whitelist", "tp", "give", "kick", "ban", "pardon",
                    "op", "deop", "tell", "effect", "xp", "save-all", "seed", "worldborder");
            if (software.equalsIgnoreCase("forge")) candidates.add("forge");
        } else if (input.startsWith("whitelist ") && input.indexOf(' ', 10) < 0) {
            Collections.addAll(candidates, "on", "off", "list", "add", "remove", "reload");
        } else {
            for (JsonElement p : players) candidates.add(p.getAsJsonObject().get("name").getAsString());
        }
        String prefix = input.substring(input.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT);
        candidates.removeIf(c -> !c.toLowerCase(Locale.ROOT).startsWith(prefix));
        return candidates;
    }

    public String readLogTail(int lines) {
        File log = new File(root, "logs/latest.log");
        if (!log.isFile()) log = new File(root, "server.log");
        try (RandomAccessFile file = new RandomAccessFile(log, "r")) {
            int length = (int) Math.min(file.length(), 2 * 1024 * 1024);
            byte[] data = new byte[length];
            file.seek(file.length() - length);
            file.readFully(data);
            int start = length;
            while (start > 0) {
                if (data[start - 1] == '\n' && start != length && --lines == 0) break;
                start--;
            }
            return new String(data, start, length - start, StandardCharsets.UTF_8);
        } catch (IOException ignored) { return ""; }
    }
}
