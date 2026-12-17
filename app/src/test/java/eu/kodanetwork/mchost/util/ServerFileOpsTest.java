// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.*;

import static org.junit.Assert.*;

public class ServerFileOpsTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private File text(File dir, String name) throws Exception {
        File file = new File(dir, name);
        Files.write(file.toPath(), name.getBytes());
        return file;
    }

    @Test public void exportNestedFoldersAndLooseFilesAndExtractAgain() throws Exception {
        File root = folder.getRoot();
        File world = folder.newFolder("世界");
        folder.newFolder("世界", "empty");
        File level = text(world, "level.dat");
        File settings = text(root, "server.properties");
        text(world, ".manual_override");
        Files.createSymbolicLink(new File(world, "link").toPath(), settings.toPath());
        ByteArrayOutputStream single = new ByteArrayOutputStream();
        ServerFileOps.export(root, List.of(level), single);
        assertArrayEquals(Files.readAllBytes(level.toPath()), single.toByteArray());
        assertTrue(ServerFileOps.asZip(List.of(world)));
        File zip = folder.newFile("test.zip");
        ServerFileOps.export(root, List.of(world, settings), Files.newOutputStream(zip.toPath()));
        File dest = folder.newFolder("extracted");
        ZipExtract.extractBackup(zip, dest);
        assertTrue(new File(dest, "世界/empty").isDirectory());
        assertFalse(new File(dest, "世界/.manual_override").exists());
        assertFalse(new File(dest, "世界/link").exists());
        assertArrayEquals(Files.readAllBytes(level.toPath()), Files.readAllBytes(dest.toPath().resolve("世界/level.dat")));
        assertTrue(new File(dest, "server.properties").exists());
    }

    @Test public void multipleCopyMoveDeleteAndRestore() throws Exception {
        File root = folder.getRoot();
        File world = folder.newFolder("world");
        text(world, "data");
        File file = text(root, "config.json");
        File target = folder.newFolder("destination");
        File other = folder.newFolder("other");
        List<File> files = List.of(file, world);
        assertThrows(IOException.class, () -> ServerFileOps.paste(root, files, world, true));
        assertTrue(file.exists());
        ServerFileOps.paste(root, files, target, false);
        assertTrue(new File(target, "world/data").exists());
        assertThrows(IOException.class, () -> ServerFileOps.paste(root, files, target, true));
        assertTrue(world.exists());
        ServerFileOps.paste(root, files, other, true);
        assertFalse(file.exists());
        assertFalse(world.exists());
        List<File> copies = List.of(new File(other, "world"), new File(other, "config.json"));
        List<File> moved = ServerFileOps.trash(root, copies);
        assertEquals(2, moved.size());
        for (File item : copies) assertFalse(item.exists());
        for (File item : moved) assertTrue(FileTrash.restore(root, item));
        for (File item : copies) assertTrue(item.exists());
    }

    @Test public void linksTraversalAndAppFoldersAreOutOfBounds() throws Exception {
        File root = folder.newFolder("root");
        File outside = folder.newFolder("outside");
        Files.createSymbolicLink(new File(root, "alias").toPath(), outside.toPath());
        for (String part : List.of("alias/key", "../outside", ".frpc.key", ".sys", ".koda_trash", ".manual_override")) {
            File file = new File(root, part);
            assertFalse(ServerFileOps.safe(root, file));
            assertThrows(IOException.class, () -> ServerFileOps.export(root, List.of(file), new ByteArrayOutputStream()));
        }
        assertThrows(IOException.class, () -> ServerFileOps.destination(root, "../escape"));
        assertThrows(IOException.class, () -> ServerFileOps.destination(root, ".manual_override"));
    }

    @Test public void badCrcAndDuplicatePathsAreRejected() throws Exception {
        for (boolean crc : List.of(true, false)) {
            File zip = folder.newFile("bad-" + crc + ".zip");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
                out.putNextEntry(new ZipEntry("folder/test"));
                out.write(1);
                out.closeEntry();
                if (!crc) {
                    out.putNextEntry(new ZipEntry("folder\\test"));
                    out.write(2);
                    out.closeEntry();
                }
            }
            if (crc) {
                byte[] data = Files.readAllBytes(zip.toPath());
                int pos = 0;
                while (!(data[pos] == 80 && data[pos + 1] == 75 && data[pos + 2] == 1 && data[pos + 3] == 2)) pos++;
                data[pos + 16] ^= 0x20;
                Files.write(zip.toPath(), data);
            }
            File target = folder.newFolder("target-" + crc);
            assertThrows(IOException.class, () -> ZipExtract.extractBackup(zip, target));
        }
    }

    @Test public void oldWindowsNamesAndUmlautsSurviveExtraction() throws Exception {
        File win = folder.newFile("world.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(win.toPath()),
                java.nio.charset.Charset.forName("IBM437"))) {
            out.putNextEntry(new ZipEntry("Wälder/Grün.properties"));
            out.write(57);
            out.closeEntry();
        }
        File target = folder.newFolder("dest");
        ZipExtract.extractBackup(win, target);
        assertTrue(new File(target, "Wälder/Grün.properties").exists());
    }
}
