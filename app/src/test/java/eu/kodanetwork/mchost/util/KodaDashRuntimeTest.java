// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerInstance.Type;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class KodaDashRuntimeTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    private ServerInstance server(Type type, String version) {
        ServerInstance s = new ServerInstance(type + version, "Example", type, version, 1024, 25565,
                root.getRoot().getPath());
        s.setKodadashSupport(true);
        s.setKodadashPort(38001);
        return s;
    }

    @Test public void loaderCatalogUsesExactlyOneImplementation() {
        for (String version : VersionCatalog.FABRIC_VERSIONS) check(Type.FABRIC, version, "1.20.1".equals(version));
        for (String version : VersionCatalog.FORGE_VERSIONS)
            check(Type.FORGE, version, "1.16.5".equals(version) || "1.20.1".equals(version));
        for (String version : VersionCatalog.NEOFORGE_VERSIONS) check(Type.NEOFORGE, version, "1.21.1".equals(version));
        check(Type.FORGE, "1.16.4", false);
        check(Type.FORGE, "1.20.10", false);
        check(Type.FABRIC, "26.1", false);
        check(Type.NEOFORGE, "1.21.11", false);
        assertFalse(KodaDashRuntime.portable(server(Type.PAPER, "1.21.4")));
    }

    private void check(Type type, String version, boolean direct) {
        ServerInstance s = server(type, version);
        assertEquals(direct, KodaDashRuntime.nativeAsset(s) != null);
        assertEquals(!direct, KodaDashRuntime.portable(s));
        String embedded = KodaDashRuntime.options(s, true);
        String shell = KodaDashRuntime.options(s, false);
        assertTrue(embedded.startsWith("-Dkodadash.port=7867\n"));
        assertTrue(shell.startsWith("-Dkodadash.port=7867 "));
        assertEquals(!direct, embedded.contains("-Xbootclasspath/a:.sys/kodadash-bootstrap.jar"));
        assertEquals(!direct, shell.contains("-javaagent:.sys/kodadash-bootstrap.jar"));
        assertFalse(embedded.contains("-javaagent"));
        s.setKodadashSupport(false);
        assertEquals("", KodaDashRuntime.options(s, false));
        assertEquals("", KodaDashRuntime.options(s, true));
    }

    @Test public void collisionChangesOnlyLocalPortAndReleaseRestoresConfiguredPort() throws Exception {
        ServerInstance a = server(Type.PAPER, "1.20.1");
        ServerInstance b = server(Type.FORGE, "1.12.2");
        b.setBaseDomain("example.org");
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int local = KodaDashRuntime.assignPort(a.getId(), busy.getLocalPort());
            assertNotEquals(busy.getLocalPort(), local);
            int next = KodaDashRuntime.assignPort(b.getId(), local);
            assertNotEquals(local, next);
            assertTrue(KodaDashRuntime.options(b, true).startsWith("-Dkodadash.port=" + next + "\n"));
            assertEquals("https://example.example.org/mcp", KodaDashRuntime.endpoint(b, true));
            assertEquals("http://example.example.org:38001/mcp", KodaDashRuntime.endpoint(b, false));
            assertEquals(38001, b.getKodadashPort());
        } finally {
            KodaDashRuntime.release(a.getId());
            KodaDashRuntime.release(b.getId());
        }
        assertEquals(7867, KodaDashRuntime.port(b));
    }

    @Test public void ownerCredentialsAreIndependentOfMcpAndLoaderConfig() throws Exception {
        ServerInstance a = server(Type.PAPER, "1.20.1");
        ServerInstance b = server(Type.FABRIC, "1.19.2");
        File paper = root.newFolder("plugins", "KodaDash");
        File mod = root.newFolder("config", "kodadash");
        write(paper, "config.yml", "port: 8001 # preferred\napi-token: 'paper'\n");
        write(mod, "config.json", "{\"port\":8002,\"token\":\"mod\"}");
        write(mod, "mcp.json", "{\"token\":\"separate\"}");
        assertEquals(8001, KodaDashRuntime.port(a));
        assertEquals(8002, KodaDashRuntime.port(b));
        assertEquals("paper", KodaDashRuntime.token(a));
        assertEquals("mod", KodaDashRuntime.token(b));
        b.setKodadashSupport(false);
        assertEquals("", KodaDashRuntime.token(b));
    }

    @Test public void forgeOwnerTokenIsReadyForFirstReportBeforeRconAndSurvivesRestart() throws Exception {
        ServerInstance s = server(Type.FORGE, "1.12.2");
        KodaDashRuntime.Assets assets = n -> Files.newInputStream(new File("src/main/assets", n).toPath());
        try {
            KodaDashRuntime.prepare(s, assets);
            String first = KodaDashRuntime.token(s);
            assertTrue(first.matches("[a-f0-9]{32}"));
            File dir = KodaDashRuntime.data(s);
            assertFalse(new File(dir, "mcp.json").exists());
            KodaDashRuntime.release(s.getId());
            KodaDashRuntime.prepare(s, assets);
            assertEquals(first, KodaDashRuntime.token(s));
            s.setVersion("1.16.5");
            KodaDashRuntime.prepare(s, assets);
            assertEquals(first, KodaDashRuntime.token(s));
        } finally { KodaDashRuntime.release(s.getId()); }
    }

    @Test public void activationAndHeartbeatSendTheSameOwnerTokenAndAllocatedPort() throws Exception {
        ServerInstance s = server(Type.FORGE, "1.12.2");
        File mod = root.newFolder("config", "kodadash");
        write(mod, "mcp.json", "{\"token\":\"mcp-secret\"}");
        org.json.JSONObject first = KodaDashRuntime.activationPatch(s);
        assertEquals(38001, first.getInt("kodadash_port"));
        assertTrue(first.getString("kodadash_token").matches("[a-f0-9]{32}"));
        assertFalse(first.toString().contains("mcp-secret"));
        org.json.JSONObject report = new org.json.JSONObject();
        KodaDashRuntime.addAccountAccess(s, report);
        assertEquals(first.getString("kodadash_token"), report.getString("kodadash_token"));
        assertEquals(first.getInt("kodadash_port"), report.getInt("kodadash_port"));
        s.setKodadashSupport(false);
        KodaDashRuntime.addAccountAccess(s, report);
        assertTrue(report.isNull("kodadash_token"));
        assertTrue(report.isNull("kodadash_port"));
    }

    @Test public void preparePreservesCustomSettingsAndNeverReusesMcpToken() throws Exception {
        ServerInstance s = server(Type.FORGE, "1.12.2");
        KodaDashRuntime.Assets assets = n -> Files.newInputStream(new File("src/main/assets", n).toPath());
        File dir = root.newFolder("config", "kodadash");
        File config = new File(dir, "config.json");
        write(dir, "mcp.json", "{\"token\":\"mcp-only\"}");
        write(dir, "config.json", "{\"port\":8050,\"custom\":true,\"token\":\"  \"}");
        try {
            KodaDashRuntime.prepare(s, assets);
            org.json.JSONObject settings = new org.json.JSONObject(new String(Files.readAllBytes(config.toPath()), StandardCharsets.UTF_8));
            assertEquals(8050, settings.getInt("port"));
            assertTrue(settings.getBoolean("custom"));
            assertTrue(settings.getString("token").matches("[a-f0-9]{32}"));
            assertNotEquals("mcp-only", KodaDashRuntime.token(s));
            for (String saved : new String[]{"{\"token\":\"my-existing-token\"}", "{broken"}) {
                write(dir, "config.json", saved);
                KodaDashRuntime.prepare(s, assets);
                assertArrayEquals(saved.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(config.toPath()));
            }
        } finally { KodaDashRuntime.release(s.getId()); }
    }

    @Test public void onlyEditedSettingsAreImportedOnce() throws Exception {
        ServerInstance s = server(Type.FORGE, "1.12.2");
        File mod = root.newFolder("config", "kodadash");
        write(root.getRoot(), "server.properties", "gamemode=1\nmax-players=33\nserver-port=10000\n");
        write(mod, "pending-gamemode", "");
        write(mod, "pending-max-players", "");
        assertTrue(KodaDashRuntime.importSettings(s));
        assertEquals("1", s.getGamemodePropValue());
        assertEquals(33, s.getMaxPlayers());
        assertEquals(25565, s.getPort());
        s.setMaxPlayers(15);
        assertFalse(KodaDashRuntime.importSettings(s));
        assertEquals(15, s.getMaxPlayers());
    }

    @Test public void actualAssetsSurviveLoaderChangeAndDisableWithoutDeletingUserFiles() throws Exception {
        File assets = new File("src/main/assets");
        KodaDashRuntime.Assets source = name -> Files.newInputStream(new File(assets, name).toPath());
        ServerInstance s = server(Type.FABRIC, "1.20.1");
        File mods = root.newFolder("mods");
        write(mods, "example.jar", "user supplied");
        File api = new File(mods, "fabric-api-1.20.1.jar");
        File direct = new File(mods, "kodadash-fabric-1.20.1.jar");
        try {
            KodaDashRuntime.prepare(s, source);
            assertTrue(direct.isFile());
            assertTrue(api.isFile());
            assertTrue(KodaDashRuntime.hasFabricApi(mods));
            s.setVersion("1.21.4");
            KodaDashRuntime.prepare(s, source);
            assertFalse(direct.exists());
            assertFalse(api.exists());
            for (String file : new String[]{"kodadash-portable.jar", "kodadash-bootstrap.jar"})
                assertEquals(new File(assets, file).length(), new File(root.getRoot(), ".sys/" + file).length());
            s.setType(Type.FORGE);
            s.setVersion("1.16.5");
            KodaDashRuntime.prepare(s, source);
            File forge = new File(mods, "kodadash-forge-1.16.5.jar");
            assertTrue(forge.isFile());
            s.setKodadashSupport(false);
            KodaDashRuntime.prepare(s, source);
            assertFalse(forge.exists());
            assertTrue(new File(mods, "example.jar").isFile());
            assertEquals("", KodaDashRuntime.options(s, true));
            assertEquals("", KodaDashRuntime.endpoint(s, true));
        } finally { KodaDashRuntime.release(s.getId()); }
    }

    @Test public void pluginUsesSamePortSelectionAndLifecycle() throws Exception {
        KodaDashRuntime.Assets assets = n -> Files.newInputStream(new File("src/main/assets", n).toPath());
        ServerInstance s = server(Type.PAPER, "1.21.1");
        File data = root.newFolder("plugins", "KodaDash");
        write(data, "config.yml", "port: 25565\napi-token: 'saved' # comment\n");
        File jar = new File(root.getRoot(), "plugins/KodaDash.jar");
        try {
            KodaDashRuntime.prepare(s, assets);
            assertTrue(jar.isFile());
            assertNotEquals(s.getPort(), KodaDashRuntime.port(s));
            assertEquals("saved", KodaDashRuntime.token(s));
            assertEquals("-Dkodadash.port=" + KodaDashRuntime.port(s) + "\n", KodaDashRuntime.options(s, true));
            s.setKodadashSupport(false);
            KodaDashRuntime.prepare(s, assets);
            assertFalse(jar.exists());
            assertTrue(new File(data, "config.yml").isFile());
        } finally { KodaDashRuntime.release(s.getId()); }
    }

    private void write(File dir, String path, String value) throws Exception {
        Files.write(new File(dir, path).toPath(), value.getBytes(StandardCharsets.UTF_8));
    }
}
