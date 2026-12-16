// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Only complete, verified files can replace a live server or add-on. */
public final class SafeInstall {
    private SafeInstall() {}

    public static void unpack(File archive, File empty) throws IOException {
        File[] children = empty.listFiles();
        if (children == null || children.length != 0) throw new IOException("Destination must be empty");
        Path root = empty.getCanonicalFile().toPath();
        byte[] buf = new byte[65536];
        int files = 0;
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path path = root.resolve(entry.getName()).normalize();
                if (!path.startsWith(root) || path.equals(root) || entry.getName().startsWith("/"))
                    throw new IOException("Invalid entry");
                if (entry.isDirectory()) { Files.createDirectories(path); continue; }
                Files.createDirectories(path.getParent());
                CRC32 crc = new CRC32();
                long count = 0;
                try (InputStream in = zip.getInputStream(entry);
                     OutputStream out = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        count += n;
                        if (count > entry.getSize()) throw new IOException("Invalid entry length");
                        crc.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                }
                if (count != entry.getSize() || crc.getValue() != entry.getCrc())
                    throw new IOException("Incomplete backup");
                if (count > 0) files++;
            }
        }
        if (files == 0) throw new IOException("Empty backup");
    }

    /** Do not follow links when removing a staged or retired tree. */
    static void remove(File node) {
        if (!Files.isSymbolicLink(node.toPath())) {
            File[] files = node.listFiles();
            if (files != null) for (File child : files) remove(child);
        }
        node.delete();
    }

    static void restore(File dir, File archive) throws IOException {
        if (!dir.isDirectory() || Files.isSymbolicLink(dir.toPath())) throw new IOException("Invalid server folder");
        Path live = dir.getAbsoluteFile().toPath();
        Path stage = Files.createTempDirectory(live.getParent(), ".restore-");
        Path safety = live.resolveSibling(dir.getName() + "_before_restore_" + UUID.randomUUID());
        try {
            unpack(archive, stage.toFile());
            Files.move(live, safety, StandardCopyOption.ATOMIC_MOVE);
            try {
                Files.move(stage, live, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException failure) {
                try { Files.move(safety, live, StandardCopyOption.ATOMIC_MOVE); }
                catch (IOException rollback) { failure.addSuppressed(rollback); }
                throw failure;
            }
            remove(safety.toFile());
        } finally { remove(stage.toFile()); }
    }

    public interface Progress { void bytes(long n); }

    static File stageJar(File dir, String file, InputStream in, long size, String sha, Progress progress) throws Exception {
        if (!file.equals(new File(file).getName()) || !file.toLowerCase(Locale.ROOT).endsWith(".jar")
                || !sha.matches("[A-Fa-f0-9]{128}")) throw new IOException("Invalid Modrinth file metadata");
        File temp = File.createTempFile(".addon-", ".part", dir);
        boolean valid = false;
        try {
            long count = 0;
            try (FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer,0,n);
                    count += n;
                    if (progress != null) progress.bytes(count);
                }
                out.getFD().sync();
            }
            if (count == 0 || (size > 0 && count != size) ||
                    !DownloadVerifier.matches(sha, DownloadVerifier.hashHex(temp, "SHA-512")))
                throw new IOException("Incomplete or corrupt Modrinth download");
            try (ZipFile jar = new ZipFile(temp)) {
                if (jar.size() == 0) throw new IOException("Empty mod");
            }
            valid = true;
            return temp;
        } finally { if (!valid) temp.delete(); }
    }

    static synchronized void commitJar(File temp, File dest, File previous) throws IOException {
        if (previous == null || previous.equals(dest)) {
            Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        Path retired = previous.toPath().resolveSibling(".previous-" + UUID.randomUUID() + ".bak");
        Files.move(previous.toPath(), retired, StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            Files.move(retired, previous.toPath(), StandardCopyOption.ATOMIC_MOVE);
            throw failed;
        }
        retired.toFile().delete();
    }
}
