// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import eu.kodanetwork.mchost.model.ServerInstance;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class BedrockBridgeTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void actualAndroidAssetMatchesPinnedHash() throws Exception {
        File lib = new File("src/main/assets/nethernet/arm64-v8a/libdatachannel-java.so");
        assertTrue(BedrockBridge.matches(lib, BedrockBridge.NATIVE_SHA));
        assertFalse(BedrockBridge.matches(lib, BedrockBridge.OLD_NATIVE_SHA));
    }

    @Test public void spigotInstallerIsOnlyUsedForBukkitServers() {
        for (ServerInstance.Type type : ServerInstance.Type.values()) {
            assertEquals(type == ServerInstance.Type.PAPER || type == ServerInstance.Type.PURPUR
                    || type == ServerInstance.Type.FOLIA, ServerInstance.supportsGeyser(type));
        }
    }

    @Test public void damagedDownloadPreservesBothPluginsAndRemovesStagingFiles() throws Exception {
        File plugins = temp.newFolder();
        File g = new File(plugins, "Geyser.jar"), f = new File(plugins, "Floodgate.jar");
        Files.write(g.toPath(), new byte[] {1});
        Files.write(f.toPath(), new byte[] {2});
        assertThrows(IOException.class, () -> BedrockBridge.install(plugins,
                (path, target) -> Files.write(target.toPath(), new byte[] {3})));
        assertArrayEquals(new byte[] {1}, Files.readAllBytes(g.toPath()));
        assertArrayEquals(new byte[] {2}, Files.readAllBytes(f.toPath()));
        assertEquals(2, plugins.list().length);
    }

    @Test public void linkedJarIsNeverFollowedOrOverwritten() throws Exception {
        File plugins = temp.newFolder();
        File other = temp.newFile();
        File linked = new File(plugins, "Floodgate.jar");
        Files.createSymbolicLink(linked.toPath(), other.toPath());
        assertThrows(IOException.class, () -> BedrockBridge.install(plugins, (p, t) -> fail()));
        assertTrue(Files.isSymbolicLink(linked.toPath()));
    }

    @Test public void unknownJniCannotSelectEitherLibrary() throws Exception {
        File jar = temp.newFile();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar.toPath()))) {
            zip.putNextEntry(new ZipEntry("tel/schich/libdatachannel/LibDataChannelNative.class"));
            zip.write(new byte[] {0, 1, 2});
            zip.closeEntry();
        }
        assertEquals("", BedrockBridge.nativeFor(jar));
    }
}
