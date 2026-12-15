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
package eu.kodanetwork.mchost.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;

import eu.kodanetwork.mchost.model.ServerInstance;

/** Forge 1.12.2 backups hold minecraft_server.jar next to the forge jar. */
public class ServerImportInspectorTest {

    private static File touch(File file) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(1);
        }
        return file;
    }

    private static ServerInstance server(File dir, ServerInstance.Type type, String version) {
        ServerInstance s = new ServerInstance("test", "forge12", type, version, 2048, 25565, dir.getAbsolutePath());
        return s;
    }

    /** the vanilla jar is created first, like a downloaded vanilla folder that forge was installed into. */
    private static File forgeFolder() throws Exception {
        File dir = Files.createTempDirectory("koda-import-").toFile();
        touch(new File(dir, "minecraft_server.1.12.2.jar"));
        touch(new File(dir, "forge-1.12.2-14.23.5.2859.jar"));
        touch(new File(dir, "libraries/net/minecraftforge/forge/1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859-universal.jar"));
        touch(new File(dir, "server.properties"));
        touch(new File(dir, "eula.txt"));
        touch(new File(dir, "world/level.dat"));
        touch(new File(dir, "mods/example.jar"));
        return dir;
    }

    @Test
    public void forgeBeatsVanillaJar() throws Exception {
        File dir = forgeFolder();
        ServerImportInspector.Inspection in = ServerImportInspector.inspect(dir);

        assertEquals(ServerInstance.Type.FORGE, in.detectedType);
        assertEquals(ServerInstance.Type.FORGE, in.best().type);
        assertTrue(in.best().name.startsWith("forge-"));
        assertEquals("1.12.2", in.detectedVersion);
        assertEquals("forge-1.12.2-14.23.5.2859.jar", ServerImportInspector.bestForType(in, ServerInstance.Type.FORGE).name);
        assertEquals("minecraft_server.1.12.2.jar", ServerImportInspector.bestForType(in, ServerInstance.Type.VANILLA).name);
    }

    @Test
    public void applyKeepsChosenForge() throws Exception {
        File dir = forgeFolder();
        ServerInstance s = server(dir, ServerInstance.Type.FORGE, "1.12.2");
        ServerImportInspector.Inspection in = ServerImportInspector.inspect(dir);

        ServerImportInspector.apply(s, in, null);

        assertEquals(ServerInstance.Type.FORGE, s.getType());
        assertEquals("1.12.2", s.getVersion());
        assertTrue(s.getLauncherJar().startsWith("forge-"));
    }

    /** a vanilla choice must not be turned into forge by a forge candidate. */
    @Test
    public void applyDoesNotOverwriteVanillaChoice() throws Exception {
        File dir = forgeFolder();
        ServerInstance s = server(dir, ServerInstance.Type.VANILLA, "1.12.2");
        ServerImportInspector.Inspection in = ServerImportInspector.inspect(dir);

        ServerImportInspector.apply(s, in, in.best());

        assertEquals(ServerInstance.Type.VANILLA, s.getType());
        assertEquals("minecraft_server.1.12.2.jar", s.getLauncherJar());
    }

    /** 1.12.2 backups often keep the forge jar under maven/ only. */
    @Test
    public void nestedForgeJarIsFoundAndPromoted() throws Exception {
        File dir = Files.createTempDirectory("koda-import-maven-").toFile();
        touch(new File(dir, "minecraft_server.1.12.2.jar"));
        touch(new File(dir, "maven/net/minecraftforge/forge/1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859.jar"));
        touch(new File(dir, "server.properties"));
        touch(new File(dir, "world/level.dat"));

        ServerImportInspector.Inspection in = ServerImportInspector.inspect(dir);
        assertEquals(ServerInstance.Type.FORGE, in.detectedType);
        ServerImportInspector.Candidate candidate = ServerImportInspector.bestForType(in, ServerInstance.Type.FORGE);
        assertNotNull(candidate);

        ServerInstance s = server(dir, ServerInstance.Type.FORGE, "1.12.2");
        ServerImportInspector.apply(s, in, null);
        assertEquals("forge-1.12.2-14.23.5.2859.jar", s.getLauncherJar());
        assertTrue(new File(dir, "forge-1.12.2-14.23.5.2859.jar").isFile());
    }
}
