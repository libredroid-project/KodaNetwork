// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import eu.kodanetwork.mchost.model.ServerInstance;
import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** One routing decision for installation, launch, local clients and the tunnel. */
public final class KodaDashRuntime {
    private static final String[] MANAGED = {
        "kodadash-forge-1.16.5.jar", "kodadash-forge-1.20.1.jar",
        "kodadash-fabric-1.20.1.jar", "kodadash-neoforge-1.21.1.jar"
    };
    private static final Map<String, Integer> ports = new HashMap<>();

    @FunctionalInterface
    public interface Assets { InputStream open(String name) throws IOException; }

    private KodaDashRuntime() {}

    public static boolean modded(ServerInstance server) {
        switch (server.getType()) {
            case FORGE: case FABRIC: case NEOFORGE: return true;
            default: return false;
        }
    }

    public static String nativeAsset(ServerInstance server) {
        String version = server.getVersion();
        switch (server.getType()) {
            case FORGE:
                if ("1.16.5".equals(version)) return MANAGED[0];
                if ("1.20.1".equals(version)) return MANAGED[1];
                break;
            case FABRIC:
                if ("1.20.1".equals(version)) return MANAGED[2];
                break;
            case NEOFORGE:
                if ("1.21.1".equals(version)) return MANAGED[3];
                break;
            default: break;
        }
        return null;
    }

    public static boolean portable(ServerInstance server) {
        return modded(server) && server.isKodadashSupport() && nativeAsset(server) == null;
    }

    public static File data(ServerInstance server) {
        return new File(server.getServerDir(), modded(server) ? "config/kodadash" : "plugins/KodaDash");
    }

    private static JSONObject config(ServerInstance server) throws IOException, org.json.JSONException {
        File file = new File(data(server), "config.json");
        if (!file.isFile()) return new JSONObject();
        return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    public static final int DEFAULT_PORT = 7867;

    private static int configuredPort(ServerInstance server) {
        try {
            if (modded(server)) return config(server).optInt("port", DEFAULT_PORT);
            File yaml = new File(data(server), "config.yml");
            if (yaml.isFile()) try (BufferedReader in = new BufferedReader(new FileReader(yaml))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("port:")) return Integer.parseInt(line.substring(5).split("#")[0].trim());
                }
            }
        } catch (Exception ignored) {}
        return DEFAULT_PORT;
    }

    /** Reconcile only the launcher settings edited by the dashboard since our last read. */
    public static synchronized boolean importSettings(ServerInstance server) throws IOException {
        if (!server.isKodadashSupport() || !modded(server)) return false;
        File[] pending = data(server).listFiles(f -> f.getName().startsWith("pending-") && f.isFile());
        if (pending == null || pending.length == 0) return false;
        File props = new File(server.getServerDir(), "server.properties");
        if (!props.isFile() || Files.isSymbolicLink(props.toPath())) return false;
        Properties values = new Properties();
        try (InputStream input = new FileInputStream(props)) { values.load(input); }
        catch (IllegalArgumentException malformed) { return false; }
        boolean changed = false;
        for (File marker : pending) {
            String key = marker.getName().substring("pending-".length());
            String value = values.getProperty(key);
            if (value == null || value.length() > 4096 || value.contains("\n") || value.contains("\r")) continue;
            try {
                switch (key) {
                    case "motd": server.setMotd(MinecraftColors.toAmpersand(value)); break;
                    case "max-players":
                        int count = Integer.parseInt(value);
                        if (count < 1) continue;
                        server.setMaxPlayers(count);
                        break;
                    case "gamemode": server.setGamemode(value.matches("[0-3]")
                            ? ServerInstance.Gamemode.values()[Integer.parseInt(value)]
                            : ServerInstance.Gamemode.valueOf(value)); break;
                    case "difficulty": server.setDifficulty(value.matches("[0-3]")
                            ? ServerInstance.Difficulty.values()[Integer.parseInt(value)]
                            : ServerInstance.Difficulty.valueOf(value)); break;
                    case "pvp": case "white-list": case "online-mode":
                        if (!value.matches("true|false")) continue;
                        if ("pvp".equals(key)) server.setPvp(Boolean.parseBoolean(value));
                        else if ("white-list".equals(key)) server.setWhitelist(Boolean.parseBoolean(value));
                        else server.setOnlineMode(value);
                        break;
                    case "view-distance":
                        if (!value.matches("[0-9]{1,2}")) continue;
                        server.setViewDistance(value);
                        break;
                    case "level-type": server.setLevelType(value); break;
                    case "level-seed": server.setLevelSeed(value); break;
                    default: continue;
                }
                changed = true;
                Files.deleteIfExists(marker.toPath());
            } catch (IllegalArgumentException invalid) { /* leave invalid values for the server to validate */ }
        }
        return changed;
    }

    public static synchronized int port(ServerInstance server) {
        Integer bound = ports.get(server.getId());
        return bound != null ? bound : configuredPort(server);
    }

    public static synchronized void release(String id) { ports.remove(id); }

    public static String endpoint(ServerInstance server, boolean https) {
        if (!server.isKodadashSupport() || server.getKodadashPort() < 1 || server.getKodadashPort() > 65535)
            return "";
        return (https ? "https://" : "http://") + server.getJoinAddress()
                + (https ? "" : ":" + server.getKodadashPort()) + "/mcp";
    }

    public static String token(ServerInstance server) {
        if (!server.isKodadashSupport()) return "";
        try {
            if (modded(server)) {
                Object token = config(server).opt("token");
                return token instanceof String ? (String) token : "";
            }
            try (BufferedReader in = new BufferedReader(new FileReader(new File(data(server), "config.yml")))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("api-token:"))
                        return line.substring(line.indexOf(':') + 1).split("\\s+#", 2)[0].trim()
                                .replace("\"", "").replace("'", "");
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    // The portable host waits for RCON. The first ONLINE report can precede
    // that handshake, so put the owner credential in the shared config first.
    private static void prepareModToken(ServerInstance server) {
        File file = new File(data(server), "config.json");
        if (Files.isSymbolicLink(file.toPath())) return;
        try {
            JSONObject settings = config(server);
            if (!settings.isNull("token") && !settings.optString("token").trim().isEmpty()) return;
            if (!settings.has("port")) settings.put("port", DEFAULT_PORT);
            settings.put("token", UUID.randomUUID().toString().replace("-", ""));
            replace(file, new ByteArrayInputStream(settings.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (IOException | org.json.JSONException unavailable) {
            // Preserve a broken config. The host reports config errors without failing the game.
        }
    }

    /** Called on a worker thread before the first account update, even for an offline server. */
    public static synchronized JSONObject activationPatch(ServerInstance server) throws org.json.JSONException {
        if (server.isKodadashSupport() && modded(server)) prepareModToken(server);
        JSONObject patch = new JSONObject();
        addAccountAccess(server, patch);
        return patch;
    }

    public static void addAccountAccess(ServerInstance server, JSONObject patch) throws org.json.JSONException {
        if (server.isKodadashSupport()) {
            String owner = token(server);
            if (!owner.isEmpty()) patch.put("kodadash_token", owner);
            if (server.getKodadashPort() > 0) patch.put("kodadash_port", server.getKodadashPort());
        } else if (server.getKodadashPort() > 0) {
            patch.put("kodadash_token", JSONObject.NULL);
            patch.put("kodadash_port", JSONObject.NULL);
        }
    }

    public static synchronized void prepare(ServerInstance server, Assets assets) throws IOException {
        if (server.isKodadashSupport())
            assignPort(server.getId(), configuredPort(server), server.getPort(), server.getRconPort());
        else release(server.getId());
        if (!modded(server)) {
            switch (server.getType()) {
                case PAPER: case PURPUR: case FOLIA:
                    File plugin = new File(server.getServerDir(), "plugins/KodaDash.jar");
                    if (server.isKodadashSupport()) replace(plugin, assets.open("kodadash.jar"));
                    else removeDashboard(plugin, "KodaDash.class");
                    break;
                default: break;
            }
            return;
        }
        File mods = new File(server.getServerDir(), "mods");
        String asset = server.isKodadashSupport() ? nativeAsset(server) : null;
        for (String name : MANAGED) {
            if (!name.equals(asset)) removeDashboard(new File(mods, name), "core/KodaDashHttpServer.class");
        }
        // Only retire the exact Fabric API distributed by this app on a loader/version switch.
        File api = new File(mods, "fabric-api-1.20.1.jar");
        if (api.isFile() && (server.getType() != ServerInstance.Type.FABRIC || !"1.20.1".equals(server.getVersion()))
                && sameAsset(api, assets)) Files.delete(api.toPath());
        if (!server.isKodadashSupport()) return;
        prepareModToken(server);
        if (asset == null) {
            File sys = new File(server.getServerDir(), ".sys");
            for (String name : new String[]{"kodadash-bootstrap.jar", "kodadash-portable.jar"})
                replace(new File(sys, name), assets.open(name));
        } else {
            if (MANAGED[2].equals(asset)) {
                if (!hasFabricApi(mods)) replace(api, assets.open(api.getName()));
            }
            replace(new File(mods, asset), assets.open(asset));
        }
    }

    // The local port is shared by HTTP, SSE and MCP. Only the public FRP port
    // comes from the existing Supabase "kodadash" allocation. Never publish a
    // second tunnel or overwrite a user's config to resolve a local collision.
    static synchronized int assignPort(String id, int preferred, int... reserved) throws IOException {
        ports.remove(id);
        for (int attempt = 0; attempt < 16; attempt++) {
            int candidate = attempt == 0 ? preferred : 0;
            if (candidate < 0 || candidate > 65535 || ports.containsValue(candidate)) continue;
            try (ServerSocket probe = new ServerSocket()) {
                probe.bind(new InetSocketAddress("127.0.0.1", candidate));
                int local = probe.getLocalPort();
                boolean taken = ports.containsValue(local);
                for (int port : reserved) if (local == port) taken = true;
                if (taken) continue;
                ports.put(id, local);
                return local;
            } catch (BindException busy) { /* let the OS choose a free local port */ }
        }
        throw new IOException("No free local KodaDash port");
    }

    public static boolean hasFabricApi(File mods) {
        File[] jars = mods.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (jars == null) return false;
        for (File jar : jars) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar)) {
                java.util.zip.ZipEntry entry = zip.getEntry("fabric.mod.json");
                if (entry == null || entry.getSize() < 0 || entry.getSize() > 262144) continue;
                try (DataInputStream in = new DataInputStream(zip.getInputStream(entry))) {
                    byte[] data = new byte[(int) entry.getSize()];
                    in.readFully(data);
                    JSONObject mod = new JSONObject(new String(data, StandardCharsets.UTF_8));
                    if ("fabric-api".equals(mod.optString("id"))) return true;
                }
            } catch (IOException | org.json.JSONException ignored) { /* let the loader diagnose unrelated jars */ }
        }
        return false;
    }

    private static void removeDashboard(File file, String entry) throws IOException {
        if (!file.isFile() || Files.isSymbolicLink(file.toPath())) return;
        try (java.util.zip.ZipFile jar = new java.util.zip.ZipFile(file)) {
            if (jar.getEntry("de/kodahosting/kodadash/" + entry) == null) return;
        } catch (java.util.zip.ZipException unknown) { return; }
        Files.delete(file.toPath());
    }

    private static boolean sameAsset(File file, Assets assets) throws IOException {
        try (InputStream input = assets.open(file.getName()); InputStream disk = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            DataInputStream reader = new DataInputStream(disk);
            byte[] actual = new byte[buffer.length];
            int n;
            while ((n = input.read(buffer)) != -1) {
                reader.readFully(actual, 0, n);
                for (int i = 0; i < n; i++) if (buffer[i] != actual[i]) return false;
            }
            return disk.read() == -1;
        } catch (EOFException shorter) { return false; }
    }

    private static void replace(File file, InputStream input) throws IOException {
        try (InputStream in = input) {
            Files.createDirectories(file.getParentFile().toPath());
            File tmp = File.createTempFile("koda-", ".tmp", file.getParentFile());
            try {
                Files.copy(in, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } finally { tmp.delete(); }
        }
    }

    public static String options(ServerInstance srv, boolean embedded) {
        if (!srv.isKodadashSupport()) return "";
        String sep = embedded ? "\n" : " ";
        String listener = "-Dkodadash.port=" + port(srv) + sep;
        if (!portable(srv)) return listener;
        String version = srv.getVersion();
        if (version == null || !version.matches("[A-Za-z0-9._+-]+")) version = "unknown";
        String loader = srv.getType() == ServerInstance.Type.FABRIC ? "Fabric" :
                srv.getType() == ServerInstance.Type.NEOFORGE ? "NeoForge" : "Forge";
        return listener + "-Dkoda.loader=" + loader + sep + "-Dkoda.game=" + version + sep
                + (embedded ? "-Xbootclasspath/a:" : "-javaagent:") + ".sys/kodadash-bootstrap.jar" + sep;
    }
}
