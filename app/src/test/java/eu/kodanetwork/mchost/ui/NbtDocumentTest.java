// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.nio.file.Files;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;

public class NbtDocumentTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private byte[] compound(int encoding, String player) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(encoding == 0 ? bytes :
                encoding == 1 ? new GZIPOutputStream(bytes) : new DeflaterOutputStream(bytes))) {
            out.writeByte(10); out.writeUTF("Named root");
            out.writeByte(1); out.writeUTF("Byte"); out.writeByte(101);
            out.writeByte(2); out.writeUTF("Short"); out.writeShort(1234);
            out.writeByte(3); out.writeUTF("Int"); out.writeInt(-100);
            out.writeByte(4); out.writeUTF("Seed"); out.writeLong(Long.MIN_VALUE + 1);
            out.writeByte(5); out.writeUTF("Health"); out.writeFloat(19.5f);
            out.writeByte(6); out.writeUTF("Distance"); out.writeDouble(-0.0);
            out.writeByte(7); out.writeUTF("Blocks"); out.writeInt(2); out.writeShort(4321);
            out.writeByte(9); out.writeUTF("Players"); out.writeByte(10); out.writeInt(1);
            out.writeByte(8); out.writeUTF("Name"); out.writeUTF(player);
            out.writeByte(0);
            out.writeByte(9); out.writeUTF("Empty"); out.writeByte(0); out.writeInt(0);
            out.writeByte(11); out.writeUTF("UUID"); out.writeInt(1); out.writeInt(100000);
            out.writeByte(12); out.writeUTF("Longs"); out.writeInt(1); out.writeLong(Long.MAX_VALUE);
            out.writeByte(0);
        }
        return bytes.toByteArray();
    }

    @Test public void allTagTypesKeepTheirWidthsAndCompressionAndLeaveAnExactBackup() throws Exception {
        String[] extensions = {"dat", "schem", "nbt"};
        for (int i = 0; i < 3; i++) {
            File target = folder.newFile("level." + extensions[i]);
            byte[] original = compound(i, "Old");
            Files.write(target.toPath(), original);
            EditorDocument doc = EditorDocument.open(target);
            assertTrue(doc.nbt);
            assertTrue(doc.text.contains(Long.toString(Long.MAX_VALUE)));
            assertThrows(EditorDocument.Unsupported.class, () -> doc.save(doc.text));
            EditorDocument next = doc.saveNbt(doc.text.replace("Old", "村人 🌳"));
            assertArrayEquals(original, Files.readAllBytes(target.toPath().resolveSibling(next.backupName)));
            assertArrayEquals(compound(i, "村人 🌳"), Files.readAllBytes(target.toPath()));
            assertTrue(EditorDocument.open(target).text.contains("村人 🌳"));
            assertThrows(EditorDocument.Conflict.class, () -> doc.saveNbt(doc.text));
        }
    }

    @Test public void invalidChangesLeaveTheOriginalAndNoBackup() throws Exception {
        File target = folder.newFile("player.dat");
        byte[] bytes = compound(1, "Old");
        Files.write(target.toPath(), bytes);
        EditorDocument doc = EditorDocument.open(target);
        String s = doc.text;
        for (String invalid : new String[]{s.replace("101", "128"), s.replace("Seed", "seed"),
                s.replace("19.5", "1e90"), s.replace("100000", "1, 2"), s.replace("\"Old\"", "true"), "{}", s + " {}"}) {
            assertThrows(NbtDocument.InvalidEdit.class, () -> doc.saveNbt(invalid));
        }
        assertEquals(1, folder.getRoot().list().length);
        assertArrayEquals(bytes, Files.readAllBytes(target.toPath()));
    }

    @Test public void textDatAndCompressedConfigOpenWithCorrectAccess() throws Exception {
        File plain = folder.newFile("plugin.dat");
        Files.write(plain.toPath(), "hello=world".getBytes());
        assertFalse(EditorDocument.open(plain).nbt);
        File archived = folder.newFile("config.json.gz");
        try (GZIPOutputStream gzip = new GZIPOutputStream(Files.newOutputStream(archived.toPath()))) {
            gzip.write("{}".getBytes());
        }
        EditorDocument doc = EditorDocument.open(archived);
        assertEquals("{}", doc.text);
        assertThrows(EditorDocument.Unsupported.class, () -> doc.save("{ }"));
    }
}
