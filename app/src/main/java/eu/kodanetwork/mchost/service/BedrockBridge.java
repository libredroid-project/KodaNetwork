// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import eu.kodanetwork.mchost.util.DownloadVerifier;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.zip.ZipFile;

/** The Geyser JNI signatures must match the phone library, even for an offline restart. */
final class BedrockBridge {
    static final String GEYSER = "geyser/versions/2.12.2/builds/1342/downloads/spigot";
    static final String FLOODGATE = "floodgate/versions/2.2.5/builds/143/downloads/spigot";
    static final String GEYSER_SHA = "b1344de7ba0e01519e203f0172c4e3550b171a3e1bbf57199532c2394d70f156";
    static final String FLOODGATE_SHA = "139e2cf7fbe5cc58f2533c1fc560395cbf1b7cd304667c6b19537e1486c628f1";
    static final String NATIVE_SHA = "b3cd488b46f594fb2b66e0402bcf43eec147eac89f0160440516e376e3b72ffa";
    static final String OLD_NATIVE_SHA = "31302cfa3648b858bf0b46fe396866c31a8525df0fbeaf29fab6b714b5063e94";
    private static final String JNI_CLASS = "tel/schich/libdatachannel/LibDataChannelNative.class";
    private static final String CURRENT_JNI = "038af99a45e6e6436eef8f1c7bd353e3b76532642585dbfdb1d0137cfc43a3e0";
    private static final String OLD_JNI = "b21b7ad769e7501edf0b8b7e649eecdef827fbbd905e245f3f2685a39e9bb17e";

    private BedrockBridge() {}

    interface Download { void fetch(String path, File target) throws Exception; }

    static boolean matches(File file, String hash) throws Exception {
        return file.isFile() && !Files.isSymbolicLink(file.toPath())
                && DownloadVerifier.matches(hash, DownloadVerifier.hashHex(file, "SHA-256"));
    }

    static String nativeFor(File geyser) throws Exception {
        try (ZipFile zip = new ZipFile(geyser)) {
            var entry = zip.getEntry(JNI_CLASS);
            if (entry == null || entry.getSize() < 1 || entry.getSize() > 65536) return "";
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (InputStream input = zip.getInputStream(entry)) {
                byte[] buf = new byte[4096];
                int total = 0;
                for (int n; (n = input.read(buf)) != -1; ) {
                    total += n;
                    if (total > 65536) return "";
                    hash.update(buf, 0, n);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : hash.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
            if (CURRENT_JNI.contentEquals(hex)) return NATIVE_SHA;
            if (OLD_JNI.contentEquals(hex)) return OLD_NATIVE_SHA;
            return "";
        }
    }

    static void download(String path, File target) throws IOException {
        var url = new URL("https://download.geysermc.org/v2/projects/" + path);
        var connection = (HttpURLConnection) url.openConnection();
        connection.setRequestProperty("User-Agent", "KodaHosting/0.149beta (https://host.kodanetwork.eu)");
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(30000);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("GeyserMC HTTP " + connection.getResponseCode());
            try (InputStream input = connection.getInputStream();
                 var output = Files.newOutputStream(target.toPath())) {
                byte[] buf = new byte[65536];
                long total = 0;
                for (int n; (n = input.read(buf)) != -1; ) {
                    total += n;
                    if (total > 128L * 1024 * 1024) throw new IOException("Unexpected plugin size");
                    output.write(buf, 0, n);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    static void replace(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    // Verify both downloads before touching either live JAR. Geyser, the ABI-sensitive
    // half, is replaced last. The original signed archives remain byte-for-byte intact.
    static synchronized boolean install(File plugins, Download source) throws Exception {
        File geyser = new File(plugins, "Geyser.jar");
        File floodgate = new File(plugins, "Floodgate.jar");
        if (!Files.isDirectory(plugins.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid plugins directory");
        for (File jar : new File[] {geyser, floodgate}) {
            if (Files.isSymbolicLink(jar.toPath()) || (jar.exists() && !jar.isFile()))
                throw new IOException("Invalid plugin path: " + jar.getName());
        }
        boolean updateGeyser = !matches(geyser, GEYSER_SHA);
        boolean updateFloodgate = !matches(floodgate, FLOODGATE_SHA);
        if (!updateGeyser && !updateFloodgate) return false;
        Path temp = Files.createTempDirectory(plugins.toPath(), ".bedrock-");
        Path g = temp.resolve("geyser.part"), f = temp.resolve("floodgate.part");
        Path backup = temp.resolve("floodgate.bak");
        boolean keepBackup = false;
        try {
            if (updateGeyser) {
                source.fetch(GEYSER, g.toFile());
                if (!matches(g.toFile(), GEYSER_SHA)) throw new IOException("Geyser SHA-256 mismatch");
            }
            if (updateFloodgate) {
                source.fetch(FLOODGATE, f.toFile());
                if (!matches(f.toFile(), FLOODGATE_SHA)) throw new IOException("Floodgate SHA-256 mismatch");
            }
            boolean pair = updateFloodgate && updateGeyser;
            if (pair && floodgate.exists()) Files.copy(floodgate.toPath(), backup);
            if (updateFloodgate) replace(f, floodgate.toPath());
            try {
                if (updateGeyser) replace(g, geyser.toPath());
            } catch (IOException failure) {
                if (pair) {
                    try {
                        if (Files.exists(backup)) replace(backup, floodgate.toPath());
                        else Files.deleteIfExists(floodgate.toPath());
                    } catch (IOException rollback) {
                        keepBackup = true;
                        failure.addSuppressed(rollback);
                    }
                }
                throw failure;
            }
            return true;
        } finally {
            Files.deleteIfExists(g);
            Files.deleteIfExists(f);
            if (!keepBackup) {
                Files.deleteIfExists(backup);
                Files.deleteIfExists(temp);
            }
        }
    }
}
