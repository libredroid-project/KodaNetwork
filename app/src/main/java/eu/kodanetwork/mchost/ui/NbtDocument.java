// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.*;
import java.util.zip.*;

/**
 * An editable JSON view of a Java Edition compound. The original binary is the schema.
 * Walk it again on save, writing the same names, tag types, lengths and compression.
 * This preserves e.g. byte vs int, empty list types, 64-bit seeds and array elements.
 */
final class NbtDocument {
    static final class InvalidEdit extends IOException {
        InvalidEdit(Exception cause) { super(cause); }
    }

    private final DataInputStream input;
    private final DataOutputStream binary;
    private final JsonReader edited;
    private final JsonWriter json;
    private final StringWriter preview;
    private int remaining = 400_000;

    private NbtDocument(DataInputStream input, DataOutputStream binary, JsonReader edited, StringWriter preview) {
        this.input = input;
        this.binary = binary;
        this.edited = edited;
        this.preview = preview;
        json = preview == null ? null : new JsonWriter(preview);
        if (json != null) json.setIndent("  ");
    }

    private static InputStream decode(byte[] bytes) throws IOException {
        InputStream raw = new ByteArrayInputStream(bytes);
        if (bytes.length == 0) throw new EOFException();
        if ((bytes[0] & 255) == 0x1f) return new GZIPInputStream(raw);
        if ((bytes[0] & 15) == 8) return new InflaterInputStream(raw);
        return raw;
    }

    static String preview(byte[] bytes) throws IOException {
        StringWriter text = new StringWriter();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(decode(bytes)))) {
            new NbtDocument(in, null, null, text).run();
        }
        if (text.getBuffer().length() > EditorDocument.LIMIT) throw new EditorDocument.TooLarge();
        return text.toString();
    }

    static byte[] encode(byte[] bytes, String text) throws IOException {
        if (text.length() > EditorDocument.LIMIT) throw new EditorDocument.TooLarge();
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(decode(bytes)));
             JsonReader reader = new JsonReader(new StringReader(text));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                     bytes[0] == 10 ? result : bytes[0] == 0x1f
                             ? new GZIPOutputStream(result) : new DeflaterOutputStream(result)))) {
            new NbtDocument(in, out, reader, null).run();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
        } catch (IOException | RuntimeException e) {
            throw new InvalidEdit(e);
        }
        return result.toByteArray();
    }

    private void run() throws IOException {
        if (input.readUnsignedByte() != 10) throw new IOException("Expected a root compound");
        String rootName = input.readUTF();
        if (binary != null) {
            binary.writeByte(10);
            binary.writeUTF(rootName);
        }
        tag(10, 0);
        if (input.read() != -1) throw new IOException("Unexpected trailing data");
    }

    private void tag(int type, int depth) throws IOException {
        if (depth > 64 || --remaining < 0 || (preview != null && preview.getBuffer().length() > EditorDocument.LIMIT))
            throw new EditorDocument.TooLarge();
        switch (type) {
            case 10:
                if (json != null) json.beginObject(); else edited.beginObject();
                while (true) {
                    int child = input.readUnsignedByte();
                    if (binary != null) binary.writeByte(child);
                    if (child == 0) break;
                    String key = input.readUTF();
                    if (json != null) json.name(key);
                    else {
                        if (!key.equals(edited.nextName())) throw new IOException("Changed tag name");
                        binary.writeUTF(key);
                    }
                    tag(child, depth + 1);
                }
                if (json != null) json.endObject(); else edited.endObject();
                break;
            case 7: case 9: case 11: case 12:
                int item = type == 9 ? input.readUnsignedByte() : type == 7 ? 1 : type == 11 ? 3 : 4;
                int count = input.readInt();
                if (count < 0 || count > remaining || item > 12 || item == 0 && count > 0) throw new IOException();
                if (json != null) json.beginArray();
                else {
                    if (type == 9) binary.writeByte(item);
                    binary.writeInt(count);
                    edited.beginArray();
                }
                for (int i = 0; i < count; i++) tag(item, depth + 1);
                if (json != null) json.endArray(); else edited.endArray();
                break;
            case 8:
                String value = input.readUTF();
                if (json != null) json.value(value);
                else {
                    if (edited.peek() != JsonToken.STRING) throw new IOException();
                    binary.writeUTF(edited.nextString());
                }
                break;
            case 1: case 2: case 3: case 4:
                long number = type == 1 ? input.readByte() : type == 2 ? input.readShort()
                        : type == 3 ? input.readInt() : input.readLong();
                if (json != null) json.value(number);
                else {
                    if (edited.peek() != JsonToken.NUMBER) throw new IOException();
                    long n = Long.parseLong(edited.nextString());
                    if (type == 1 && (byte)n == n) binary.writeByte((int)n);
                    else if (type == 2 && (short)n == n) binary.writeShort((int)n);
                    else if (type == 3 && (int)n == n) binary.writeInt((int)n);
                    else if (type == 4) binary.writeLong(n);
                    else throw new IOException("Integer out of range");
                }
                break;
            case 5: case 6:
                long bits = type == 5 ? input.readInt() : input.readLong();
                double old = type == 5 ? Float.intBitsToFloat((int) bits) : Double.longBitsToDouble(bits);
                if (json != null) {
                    if (!Double.isFinite(old)) json.value(Double.toString(old));
                    else if (type == 5) json.value(Float.valueOf((float) old));
                    else json.value(old);
                } else if (edited.peek() == JsonToken.STRING && !Double.isFinite(old)) {
                    if (!edited.nextString().equals(Double.toString(old))) throw new IOException();
                    if (type == 5) binary.writeInt((int) bits); else binary.writeLong(bits);
                } else {
                    if (edited.peek() != JsonToken.NUMBER) throw new IOException();
                    String decimal = edited.nextString();
                    if (type == 5) {
                        float f = Float.parseFloat(decimal);
                        if (!Float.isFinite(f)) throw new IOException();
                        binary.writeFloat(f);
                    } else {
                        double d = Double.parseDouble(decimal);
                        if (!Double.isFinite(d)) throw new IOException();
                        binary.writeDouble(d);
                    }
                }
                break;
            default: throw new IOException("Unsupported tag");
        }
    }
}
