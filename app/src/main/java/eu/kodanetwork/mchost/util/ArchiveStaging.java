// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

/** ZIP and RAR share one writer. Only accepts a fresh, app-private staging directory. */
public final class ArchiveStaging implements AutoCloseable {
    public static final class NoSpace extends IOException {}
    private final File root;
    private final boolean spaceKnown;
    private long available;
    private int count;
    private long remaining;
    private OutputStream output;

    ArchiveStaging(File root) throws IOException {
        this.root = root;
        Files.createDirectories(root.toPath());
        if (Files.isSymbolicLink(root.toPath())) throw new IOException("Invalid staging root");
        available = root.getUsableSpace();
        spaceKnown = available > 0;
    }

    // Called by KodaRar.c. Standard UTF-8 keeps non-BMP names intact across JNI.
    void beginRar(byte[] path, long size, boolean directory) throws IOException {
        begin(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(path)).toString(), size, directory);
    }

    void begin(String name, long size, boolean directory) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        name = name.replace('\\', '/');
        if (++count > 300000 || name.length() > 4096 || name.startsWith("/")
                || name.matches("^[a-zA-Z]:.*") || name.indexOf(0) >= 0)
            throw new IOException("Invalid archive entry");
        File target = root;
        int depth = 0;
        for (String part : name.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (++depth > 128 || part.equals("..")) throw new IOException("Invalid archive path");
            target = new File(target, part);
            if (Files.isSymbolicLink(target.toPath())) throw new IOException("Unsupported archive link");
        }
        remaining = size;
        if (directory) {
            if (size != 0) throw new IOException("Unexpected directory data");
            Files.createDirectories(target.toPath());
            return;
        }
        if (depth == 0 || size < 0 || name.endsWith("/")) throw new IOException("Invalid archive file");
        if (spaceKnown) {
            if (size > available) throw new NoSpace();
            available -= size;
        }
        Files.createDirectories(target.getParentFile().toPath());
        output = new BufferedOutputStream(Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW));
    }

    void write(byte[] buffer, int bytes) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        if (output == null || bytes < 0 || bytes > remaining) throw new IOException("Invalid archive data size");
        output.write(buffer, 0, bytes);
        remaining -= bytes;
    }

    void finish() throws IOException {
        close();
        if (remaining != 0) throw new IOException("Incomplete archive entry");
    }

    void requireEntries() throws IOException {
        if (count == 0) throw new IOException("Empty archive");
    }

    @Override public void close() throws IOException {
        if (output != null) {
            OutputStream stream = output;
            output = null;
            stream.close();
        }
    }
}
