// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static java.nio.charset.StandardCharsets.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.util.Arrays;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EditorDocumentTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private File file(String name, byte[] bytes) throws IOException {
        File file = folder.newFile(name);
        Files.write(file.toPath(), bytes);
        return file;
    }

    @Test public void bomAndNewlinesSurviveConsecutiveSaves() throws Exception {
        File file = file("config.yml", "\uFEFFname: one\r\nworld: two".getBytes(UTF_8));
        EditorDocument first = EditorDocument.open(file);
        assertEquals("name: one\nworld: two", first.text);
        EditorDocument second = first.save(first.text.replace("one", "test"));
        second.save(second.text + "\nfoo: bar");
        assertArrayEquals("\uFEFFname: test\r\nworld: two\r\nfoo: bar".getBytes(UTF_8), Files.readAllBytes(file.toPath()));
        assertEquals(1, folder.getRoot().list().length);
    }

    @Test public void alternateEncodingsRoundTripAndCannotLoseCharacters() throws Exception {
        for (var charset : Arrays.asList(UTF_16BE, UTF_16LE)) {
            File f = file(charset.name() + ".txt", "\uFEFFHello\rWorld\r".getBytes(charset));
            EditorDocument d = EditorDocument.open(f);
            assertEquals(charset, d.charset);
            d.save(d.text.replace("World", "世界"));
            assertArrayEquals("\uFEFFHello\r世界\r".getBytes(charset), Files.readAllBytes(f.toPath()));
        }
        byte[] source = "motd=Grüße".getBytes(ISO_8859_1);
        File f = file("legacy.properties", source);
        EditorDocument d = EditorDocument.open(f);
        assertEquals("motd=Grüße", d.text);
        assertThrows(CharacterCodingException.class, () -> d.save("motd=世界"));
        assertArrayEquals(source, Files.readAllBytes(f.toPath()));
    }

    @Test public void conflictsLeaveTheNewerFileIntactAndNoTempFiles() throws Exception {
        File f = file("config.toml", "key=1".getBytes(UTF_8));
        EditorDocument a = EditorDocument.open(f), b = EditorDocument.open(f);
        a.save("key=2");
        assertThrows(EditorDocument.Conflict.class, () -> b.save("key=3"));
        assertArrayEquals("key=2".getBytes(UTF_8), Files.readAllBytes(f.toPath()));
        assertEquals(1, folder.getRoot().list().length);
    }

    @Test public void networkKeysStayManagedAndNoPhantomNewlines() throws Exception {
        File f = file("server.properties", "server-port=25588\nserver-ip=\nmotd=test".getBytes(UTF_8));
        EditorDocument original = EditorDocument.open(f);
        EditorDocument edited = original.save("server-port: 9000\nmotd=hello");
        assertEquals("server-port=25588\nmotd=hello\nserver-ip=", edited.text);
        assertEquals(edited.text, edited.save(edited.text).text);
        File empty = file("other.txt", new byte[0]);
        assertEquals("", EditorDocument.open(empty).text);
    }

    @Test public void binaryAndNbtRejectPlainTextWrites() throws Exception {
        File binary = file("surprise.yml", new byte[]{97, 0, 98});
        assertThrows(EditorDocument.Unsupported.class, () -> EditorDocument.open(binary));
        File jar = file("example.JAR", "txt".getBytes(UTF_8));
        assertThrows(EditorDocument.Unsupported.class, () -> EditorDocument.open(jar));
        byte[] bytes = {10, 0, 0, 0};
        File nbt = file("level.dat", bytes);
        EditorDocument parsed = EditorDocument.open(nbt);
        assertTrue(parsed.readOnly());
        assertThrows(EditorDocument.Unsupported.class, () -> parsed.save("wrong"));
        assertArrayEquals(bytes, Files.readAllBytes(nbt.toPath()));
    }

    @Test public void largeLogsAreBoundedReadOnlyPreviews() throws Exception {
        byte[] data = new byte[EditorDocument.LIMIT+1];
        Arrays.fill(data, (byte) 'x');
        data[data.length-1] = 'Z';
        File log = file("latest.log", data);
        EditorDocument preview = EditorDocument.open(log);
        assertTrue(preview.readOnly());
        assertEquals(512 * 1024, preview.text.length());
        assertTrue(preview.text.endsWith("Z"));
        assertThrows(EditorDocument.Unsupported.class, () -> preview.save("preview"));
        File config = file("world.yml", data);
        assertThrows(EditorDocument.TooLarge.class, () -> EditorDocument.open(config));
    }

    @Test public void jsonFormattingIsLosslessAndRejectsBrokenInput() throws Exception {
        String input = "{\"p\":1.00,\"p\":123456789012345678901234567890,\"nested\":[{},[],\"a,b{}\\\"\"]}\n";
        String formatted = EditorJson.format(input);
        assertEquals(input.trim(), formatted.replaceAll("\\s", ""));
        assertTrue(formatted.contains("\n  \"p\": 1.00,"));
        assertEquals(formatted, EditorJson.format(formatted));
        assertTrue(formatted.endsWith("\n"));
        assertThrows(IOException.class, () -> EditorJson.format("{\"oops\":}"));
        assertThrows(IOException.class, () -> EditorJson.format("{\"oops\":true} []"));
    }

    @Test public void previewRegionHeaderAndCoordinatesWithoutEnablingWrites() throws Exception {
        byte[] bytes = new byte[12288];
        java.nio.ByteBuffer.wrap(bytes).putInt(33 * 4, (2 << 8) | 1).putInt(4096 + 33 * 4, -1);
        for (String ext : new String[]{".mca", ".mcr"}) {
            File region = file("r.-2.3" + ext, bytes);
            EditorDocument doc = EditorDocument.open(region);
            assertTrue(doc.readOnly());
            assertTrue(doc.text.contains("\"savedChunks\": 1"));
            assertTrue(doc.text.contains("\"chunkX\": -63"));
            assertTrue(doc.text.contains("\"chunkZ\": 97"));
            assertTrue(doc.text.contains("4294967295"));
            assertThrows(EditorDocument.Unsupported.class, () -> doc.save("{}"));
            assertArrayEquals(bytes, Files.readAllBytes(region.toPath()));
        }
    }
}
