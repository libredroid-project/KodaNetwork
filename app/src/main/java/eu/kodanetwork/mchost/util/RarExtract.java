// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Only the two RAR readers are registered. No external viewer or shell is invoked. */
final class RarExtract {
    static final class Encrypted extends IOException {}
    private RarExtract() {}

    static boolean hasSignature(File file) throws IOException {
        try (InputStream in = new java.io.BufferedInputStream(Files.newInputStream(file.toPath()))) {
            for (int b : new int[]{'R', 'a', 'r', '!', 0x1a, 7}) if (in.read() != b) return false;
            int generation = in.read();
            return generation == 0 || (generation == 1 && in.read() == 0);
        }
    }

    static void extractBackup(File archive, File destination) throws IOException {
        try (ArchiveStaging sink = new ArchiveStaging(destination)) {
            System.loadLibrary("koda_rar");
            int status = decode(archive.getAbsolutePath().getBytes(StandardCharsets.UTF_8), sink);
            if (status == 1) throw new Encrypted();
            if (status != 0) throw new IOException("Invalid or unsupported RAR archive");
            sink.requireEntries();
        } catch (LinkageError unavailable) {
            throw new IOException("RAR reader unavailable", unavailable);
        }
    }

    private static native int decode(byte[] filename, ArchiveStaging sink) throws IOException;
}
