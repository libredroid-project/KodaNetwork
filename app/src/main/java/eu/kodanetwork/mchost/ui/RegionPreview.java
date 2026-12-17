// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import com.google.gson.stream.JsonWriter;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read the two 4 KiB header sectors of an Anvil or McRegion file. Never load the chunk payloads. */
final class RegionPreview {
    private static final Pattern NAME = Pattern.compile("r[.](-?[0-9]+)[.](-?[0-9]+)[.]mc[ar]", Pattern.CASE_INSENSITIVE);

    private RegionPreview() {}

    static String read(File file) throws IOException {
        byte[] header = new byte[8192];
        long size;
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            size = in.length();
            if (size < header.length) throw new EditorDocument.Unsupported();
            in.readFully(header);
        }
        ByteBuffer data = ByteBuffer.wrap(header);
        Matcher coords = NAME.matcher(file.getName());
        boolean global = coords.matches();
        long originX = 0, originZ = 0;
        if (global) {
            originX = 32L * Integer.parseInt(coords.group(1));
            originZ = 32L * Integer.parseInt(coords.group(2));
        }
        int count = 0;
        for (int i = 0; i < 1024; i++) if (data.getInt(i * 4) != 0) count++;
        StringWriter result = new StringWriter();
        try (JsonWriter out = new JsonWriter(result)) {
            out.setIndent("  ");
            out.beginObject();
            out.name("savedChunks").value(count);
            out.name("chunks").beginArray();
            for (int i = 0; i < 1024; i++) {
                int location = data.getInt(i * 4);
                if (location == 0) continue;
                int sector = location >>> 8;
                int sectors = location & 255;
                long timestamp = data.getInt(4096 + i * 4) & 0xFFFFFFFFL;
                out.beginObject();
                out.name(global ? "chunkX" : "localX").value(originX + i % 32);
                out.name(global ? "chunkZ" : "localZ").value(originZ + i / 32);
                out.name("timestamp").value(timestamp);
                out.name("allocatedBytes").value(sectors * 4096L);
                if (sector < 2 || sectors == 0 || (sector + sectors) * 4096L > size)
                    out.name("invalidLocation").value(true);
                out.endObject();
            }
            out.endArray().endObject();
        }
        return result.toString();
    }
}
