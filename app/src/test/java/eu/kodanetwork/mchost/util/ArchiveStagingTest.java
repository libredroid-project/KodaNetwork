// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import static org.junit.Assert.*;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ArchiveStagingTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void rejectsTraversalAndLinksBeforeOpeningAnyFile() throws Exception {
        File root = temp.newFolder();
        File outside = temp.newFolder();
        Files.createSymbolicLink(root.toPath().resolve("link"), outside.toPath());
        try (ArchiveStaging sink = new ArchiveStaging(root)) {
            for (String path : new String[]{"/absolute", "C:\\bad", "\\\\share\\file", "../outside",
                    "level/../../outside", "level\\..\\outside", "link/world", "file\0.txt", "a/".repeat(129) + "f"}) {
                assertThrows(path, IOException.class, () -> sink.begin(path, 1, false));
            }
        }
        assertEquals(0, outside.list().length);
    }

    @Test public void noOverwriteAndExactSizesForBothFormats() throws Exception {
        File root = temp.newFolder();
        try (ArchiveStaging sink = new ArchiveStaging(root)) {
            sink.beginRar("Welt\\地图🌍.dat".getBytes(StandardCharsets.UTF_8), 3, false);
            sink.write(new byte[]{1, 2, 3}, 3);
            sink.finish();
            assertThrows(IOException.class, () -> sink.begin("Welt/地图🌍.dat", 0, false));
            assertArrayEquals(new byte[]{1,2,3}, Files.readAllBytes(root.toPath().resolve("Welt/地图🌍.dat")));
            assertThrows(IOException.class, () -> sink.begin("huge", Long.MAX_VALUE, false));
            sink.begin("small", 2, false);
            assertThrows(IOException.class, () -> sink.write(new byte[3], 3));
            assertThrows(IOException.class, sink::finish);
        }
    }

    @Test public void invalidNamesAndEmptyArchivesAreRejected() throws Exception {
        try (ArchiveStaging sink = new ArchiveStaging(temp.newFolder())) {
            assertThrows(IOException.class, sink::requireEntries);
            assertThrows(IOException.class, () -> sink.beginRar(new byte[]{(byte)0xff}, 0, false));
        }
    }
}
