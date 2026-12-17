// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import eu.kodanetwork.mchost.util.NbtReader;

/** The disk snapshot and encoding belong to the document, never to the activity or its widgets. */
final class EditorDocument {
    static final int LIMIT = 2 * 1024 * 1024;
    private static final int TAIL_BYTES = 512 * 1024;
    private static final String[] BLOCKED = {
            ".jar", ".java", ".class", ".exe", ".dll", ".so", ".bin", ".apk", ".dex",
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".ico", ".pdf", ".tga",
            ".zip", ".gz", ".tar", ".xz", ".rar", ".7z", ".db", ".sqlite", ".region",
            ".mp3", ".ogg", ".wav", ".mp4", ".flac", ".jks", ".p12", ".keystore"};
    private static final Pattern MANAGED = Pattern.compile("^[ \\t\\f]*(server-port|server-ip)(?:[ \\t\\f:=].*)?$");
    static final class Conflict extends IOException {}
    static final class TooLarge extends IOException {}
    static final class Unsupported extends IOException {}
    static final class InvalidProperties extends IOException {}

    final File file;
    final String text;
    final Charset charset;
    final String newline;
    final boolean nbt, tail;
    String backupName;
    private final byte[] original;
    private final int bom;
    private final String raw;

    private EditorDocument(File file, byte[] bytes, int bom, Charset charset, String raw, boolean nbt, boolean tail) {
        this.file = file;
        this.original = bytes;
        this.bom = bom;
        this.charset = charset;
        this.nbt = nbt;
        this.tail = tail;
        this.raw = raw;
        newline = raw.contains("\r\n") ? "\r\n" : raw.contains("\r") ? "\r" : "\n";
        text = raw.replace("\r\n", "\n").replace('\r', '\n');
    }

    boolean readOnly() { return nbt || tail || original == null; }

    String format() {
        if (nbt) return "NBT";
        if (charset == null) return file.getName().toLowerCase(Locale.ROOT).endsWith(".mca") ? "MCA" : "MCR";
        String eol = newline.equals("\r\n") ? "CRLF" : newline.equals("\r") ? "CR" : "LF";
        return charset.name() + (bom > 0 ? " BOM" : "") + " · " + eol;
    }

    static EditorDocument open(File file) throws IOException {
        if (!file.isFile()) throw new IOException();
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".mca") || name.endsWith(".mcr"))
            return new EditorDocument(file, null, 0, null, RegionPreview.read(file), false, false);
        if (NbtReader.isNbtFile(name)) {
            if (file.length() > 8 * 1024 * 1024) throw new TooLarge();
            byte[] data = Files.readAllBytes(file.toPath());
            boolean dat = name.endsWith(".dat") || name.endsWith(".dat_old");
            if (!dat || data.length > LIMIT || data.length > 0 && (data[0] == 10 || data[0] == 0x1f
                    || data.length > 1 && (data[0] & 15) == 8 && ((data[0] & 255) * 256 + (data[1] & 255)) % 31 == 0)) {
                try {
                    return new EditorDocument(file, data, 0, null, NbtDocument.preview(data), true, false);
                } catch (IOException e) {
                    // A plain plugin file can begin with a newline (also the compound tag ID).
                    if (!dat || data.length == 0 || data[0] != 10 || e instanceof TooLarge) throw e;
                }
            }
            // Some plugins use .dat for plain text. The strict decoder below still rejects binary data.
        }
        boolean compressed = name.matches(".*[.](log|txt|jsonl?|ndjson|ya?ml|csv|tsv|xml|properties|snbt|toml|ini|conf|mcmeta)[.]gz");
        byte[] bytes;
        boolean tail;
        if (compressed) {
            if (file.length() > 64L * 1024 * 1024) throw new TooLarge();
            // Retain a bounded suffix for large archived logs. Never write the preview to the archive.
            try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(file.toPath()))) {
                ByteArrayOutputStream decoded = new ByteArrayOutputStream();
                byte[] chunk = new byte[32768];
                int total = 0, n;
                while ((n = in.read(chunk)) != -1) {
                    total += n;
                    if (total > 64 * 1024 * 1024) throw new TooLarge();
                    decoded.write(chunk, 0, n);
                    if (decoded.size() > LIMIT) {
                        byte[] previous = decoded.toByteArray();
                        decoded.reset();
                        decoded.write(previous, previous.length - TAIL_BYTES, TAIL_BYTES);
                    }
                }
                tail = total > LIMIT;
                bytes = decoded.toByteArray();
                if (tail) bytes = Arrays.copyOfRange(bytes, bytes.length - TAIL_BYTES, bytes.length);
            }
        } else {
            for (String extension : BLOCKED) if (name.endsWith(extension)) throw new Unsupported();
            try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                long length = in.length();
                tail = length > LIMIT;
                if (tail && !name.endsWith(".log")) throw new TooLarge();
                int size = tail ? TAIL_BYTES : (int) length;
                in.seek(length - size);
                bytes = new byte[size];
                in.readFully(bytes);
            }
        }
        Charset charset = StandardCharsets.UTF_8;
        int offset = 0;
        if (tail) {
            // A tail can start in the middle of a UTF-8 character.
            while (offset < bytes.length && (bytes[offset] & 0xC0) == 0x80) offset++;
        } else if (bytes.length >= 3 && bytes[0] == -17 && bytes[1] == -69 && bytes[2] == -65) {
            offset = 3;
        } else if (bytes.length >= 2 && ((bytes[0] == -1 && bytes[1] == -2) || (bytes[0] == -2 && bytes[1] == -1))) {
            offset = 2;
            charset = bytes[0] == -1 ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE;
        }
        String raw;
        try {
            raw = charset.newDecoder().decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        } catch (CharacterCodingException e) {
            if (offset != 0 || !name.endsWith(".properties")) throw new Unsupported();
            charset = StandardCharsets.ISO_8859_1;
            raw = new String(bytes, charset);
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 32 && "\r\n\t\f\u001b".indexOf(c) < 0) throw new Unsupported();
        }
        return new EditorDocument(file, compressed || tail ? null : bytes, tail ? 0 : offset, charset, raw, false, tail);
    }

    /** Keep existing line terminators, including mixed files and a missing final newline. */
    private String serialize(String draft) {
        if (newline.equals("\n")) return draft;
        StringBuilder out = new StringBuilder(draft.length());
        Matcher ends = Pattern.compile("\r\n|[\r\n]").matcher(raw);
        int start = 0;
        for (int i = 0; i < draft.length(); i++) {
            if (draft.charAt(i) != '\n') continue;
            out.append(draft, start, i).append(ends.find() ? ends.group() : newline);
            start = i + 1;
        }
        return out.append(draft, start, draft.length()).toString();
    }

    EditorDocument save(String draft) throws IOException {
        if (readOnly()) throw new Unsupported();
        if (file.getName().equals("server.properties")) draft = protectManaged(draft);
        String output = serialize(draft);
        ByteBuffer encoded = charset.newEncoder().encode(CharBuffer.wrap(output));
        if (encoded.remaining() + bom > LIMIT) throw new TooLarge();
        byte[] bytes = Arrays.copyOf(original, encoded.remaining() + bom);
        encoded.get(bytes, bom, encoded.remaining());
        replace(bytes);
        return new EditorDocument(file, bytes, bom, charset, output, false, false);
    }

    /** Only reachable after explicit consent for the open NBT document. */
    EditorDocument saveNbt(String draft) throws IOException {
        if (!nbt) throw new Unsupported();
        byte[] bytes = NbtDocument.encode(original, draft);
        // Verify the exact data we are about to publish before touching the world.
        EditorDocument next = new EditorDocument(file, bytes, 0, null, NbtDocument.preview(bytes), true, false);
        next.backupName = replace(bytes);
        return next;
    }

    private String replace(byte[] bytes) throws IOException {
        Path target = file.toPath();
        if (Files.isSymbolicLink(target) || !Files.isRegularFile(target)) throw new Conflict();
        Path temp = Files.createTempFile(target.getParent(), ".koda-edit-", ".tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(temp.toFile())) {
                stream.write(bytes);
                stream.getFD().sync();
            }
            try {
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target));
            } catch (UnsupportedOperationException ignored) {
                // Some Android storage providers have no POSIX permission bits.
            }
            return publish(target, temp);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // Serialize the compare-and-rename between editor windows, without blocking reads or typing.
    private String publish(Path target, Path temp) throws IOException {
        synchronized (EditorDocument.class) {
            if (Files.isSymbolicLink(target) || !Files.isRegularFile(target)
                    || Files.size(target) != original.length || !Arrays.equals(original, Files.readAllBytes(target)))
                throw new Conflict();
            String backup = null;
            if (nbt) {
                Path copy = Files.createTempFile(target.getParent(), file.getName() + ".", ".bak");
                try (FileOutputStream stream = new FileOutputStream(copy.toFile())) {
                    stream.write(original);
                    stream.getFD().sync();
                } catch (IOException e) {
                    Files.deleteIfExists(copy);
                    throw e;
                }
                backup = copy.getFileName().toString();
                if (!Arrays.equals(original, Files.readAllBytes(target))) throw new Conflict();
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return backup;
        }
    }

    private static Properties properties(String text) throws IOException {
        Properties p = new Properties();
        try {
            p.load(new StringReader(text));
        } catch (IllegalArgumentException ex) {
            throw new InvalidProperties();
        }
        return p;
    }

    private String protectManaged(String draft) throws IOException {
        Properties before = properties(text);
        if (sameNetwork(before, properties(draft))) return draft;
        StringBuilder result = new StringBuilder();
        Set<String> seen = new HashSet<>();
        for (String line : draft.split("\n", -1)) {
            Matcher m = MANAGED.matcher(line);
            if (m.matches()) {
                String key = m.group(1);
                if (!before.containsKey(key) || !seen.add(key)) continue;
                line = key + "=" + before.getProperty(key);
            }
            result.append(line).append('\n');
        }
        for (String key : new String[]{"server-port", "server-ip"}) {
            if (before.containsKey(key) && !seen.contains(key))
                result.append(key).append('=').append(before.getProperty(key)).append('\n');
        }
        if (result.length() > 0) result.setLength(result.length() - 1);
        String restored = result.toString();
        if (!sameNetwork(before, properties(restored))) throw new InvalidProperties();
        return restored;
    }

    private static boolean sameNetwork(Properties a, Properties b) {
        return Objects.equals(a.get("server-port"), b.get("server-port"))
                && Objects.equals(a.get("server-ip"), b.get("server-ip"));
    }
}
