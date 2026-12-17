// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** An isolated, inspected copy of a backup. Only the install methods write to the server. */
public final class ServerImportFiles implements AutoCloseable {
    private final File scratch;
    public final File root;
    public final ServerImportInspector.Inspection inspection;
    public final List<String> jars = new ArrayList<>();
    public final String label;
    // Keep only a small sample. A world backup can contain hundreds of thousands of files.
    public final List<String> preview = new ArrayList<>();
    public final List<String> matches = new ArrayList<>();
    public int count;
    public long bytes;

    public static final class NotArchive extends IOException {}

    public static final class InvalidArchive extends IOException {
        public final boolean rar;
        public final boolean encrypted;
        InvalidArchive(Exception cause, boolean rar) {
            super(cause);
            this.rar = rar;
            encrypted = cause instanceof RarExtract.Encrypted;
        }
    }

    public static ServerImportFiles read(Context context, Uri uri, boolean archiveSelected) throws IOException {
        return stage(context, uri, archiveSelected, true, null);
    }

    /** Preserve wrapper folders in the file manager, including the world folder of a single-world ZIP. */
    public static ServerImportFiles archive(Context context, Uri uri, File local) throws IOException {
        return stage(context, uri, true, false, local);
    }

    private static ServerImportFiles stage(Context context, Uri uri, boolean archiveSelected, boolean server, File local)
            throws IOException {
        File scratch = Files.createTempDirectory(context.getCacheDir().toPath(), "koda-import-").toFile();
        try {
            File files = new File(scratch, "files");
            Files.createDirectory(files.toPath());
            String label;
            if (archiveSelected) {
                label = local != null ? local.getName() : displayName(context, uri);
                String lower = label.toLowerCase(Locale.ROOT);
                boolean rar = lower.endsWith(".rar");
                boolean unknown = !rar && !lower.endsWith(".zip");
                if (unknown) {
                    if (local != null) throw new NotArchive();
                    // Providers can return only an opaque document ID and application/octet-stream.
                    String type = context.getContentResolver().getType(uri);
                    if (label.contains(".") || type != null && (type.contains("java-archive")
                            || type.contains("android.package"))) throw new NotArchive();
                }
                File archive = local != null ? local : new File(scratch, "source");
                if (local == null) copyDocument(context, uri, archive);
                if (unknown) {
                    rar = RarExtract.hasSignature(archive);
                    label = rar ? "backup.rar" : "backup.zip";
                }
                try {
                    if (rar) RarExtract.extractBackup(archive, files);
                    else ZipExtract.extractBackup(archive, files);
                    if (local != null && new File(files, label).exists())
                        throw new IOException("Archive would overwrite itself");
                } catch (ArchiveStaging.NoSpace e) {
                    throw e;
                } catch (Exception e) {
                    throw new InvalidArchive(e, rar);
                }
                if (local == null) Files.delete(archive.toPath());
            } else {
                String id = DocumentsContract.getTreeDocumentId(uri);
                label = displayName(context, DocumentsContract.buildDocumentUriUsingTree(uri, id));
                copyTree(context, uri, id, files, 0);
            }
            return new ServerImportFiles(scratch, files, label, server);
        } catch (IOException | RuntimeException e) {
            remove(scratch);
            throw e;
        }
    }

    private static String displayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri,
                new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (RuntimeException ignored) {}
        String name = uri.getLastPathSegment();
        return name == null ? "" : new File(name).getName();
    }

    /** The file manager keeps the selected folder name and never unpacks a selected ZIP. */
    public static ServerImportFiles documents(Context context, List<Uri> uris, boolean folder) throws IOException {
        File scratch = Files.createTempDirectory(context.getCacheDir().toPath(), "koda-import-").toFile();
        try {
            File files = new File(scratch, "files");
            Files.createDirectory(files.toPath());
            List<String> names = new ArrayList<>();
            for (Uri uri : uris) {
                String id = folder ? DocumentsContract.getTreeDocumentId(uri) : null;
                String name = displayName(context, folder ? DocumentsContract.buildDocumentUriUsingTree(uri, id) : uri);
                File out = child(files, name);
                if (out.exists()) throw new IOException("Duplicate document");
                if (folder) {
                    Files.createDirectory(out.toPath());
                    copyTree(context, uri, id, out, 0);
                } else copyDocument(context, uri, out);
                names.add(name);
            }
            return new ServerImportFiles(scratch, files, String.join(", ", names), false);
        } catch (IOException | RuntimeException e) {
            remove(scratch);
            throw e;
        }
    }

    ServerImportFiles(File scratch, File files, String label) throws IOException {
        this(scratch, files, label, true);
    }

    ServerImportFiles(File scratch, File files, String label, boolean server) throws IOException {
        this.scratch = scratch;
        this.label = label;
        root = server ? unwrap(files) : files;
        countFiles(root, 0);
        if (count == 0 && (server || children(root).length == 0)) throw new IOException("Empty backup");
        inspection = server ? ServerImportInspector.inspect(root) : new ServerImportInspector.Inspection();
        if (!server) return;
        for (ServerImportInspector.Candidate candidate : inspection.candidates) jars.add(candidate.name);
        for (File file : children(root)) {
            String lower = file.getName().toLowerCase(Locale.ROOT);
            if (file.isFile() && lower.endsWith(".jar") && !lower.contains("installer")
                    && !jars.contains(file.getName())) jars.add(file.getName());
        }
    }

    private static File unwrap(File dir) throws IOException {
        for (int i = 0; i < 16; i++) {
            File only = null;
            for (File file : children(dir)) {
                if (file.getName().equals("__MACOSX") || file.getName().equals(".DS_Store")) continue;
                if (only != null || !file.isDirectory()) return dir;
                only = file;
            }
            if (only == null || new File(only, "level.dat").isFile()) return dir;
            switch (only.getName().toLowerCase(Locale.ROOT)) {
                case "plugins": case "mods": case "libraries": case "maven": case "config":
                case "world": case "world_nether": case "world_the_end": case "region": return dir;
                default: dir = only;
            }
        }
        return dir;
    }

    private static File[] children(File dir) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("Cannot read directory");
        return files;
    }

    private static void checkDepth(int depth) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        if (depth > 128) throw new IOException("Directory nesting is too deep");
    }

    private void countFiles(File dir, int depth) throws IOException {
        checkDepth(depth);
        for (File f : children(dir)) {
            if (Files.isSymbolicLink(f.toPath())) throw new IOException("Unsupported link");
            if (f.isDirectory()) countFiles(f, depth + 1);
            else {
                if (preview.size() < 6) preview.add(relative(f));
                count++;
                bytes += f.length();
            }
        }
    }

    private String relative(File file) {
        return root.toPath().relativize(file.toPath()).toString();
    }

    public static File child(File dir, String name) throws IOException {
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
                || name.equals(".") || name.equals("..")) throw new IOException("Invalid file name");
        File file = new File(dir, name);
        if (Files.isSymbolicLink(file.toPath())) throw new IOException("Unsupported link");
        return file;
    }

    private static void copyTree(Context context, Uri tree, String parent, File folder, int depth) throws IOException {
        checkDepth(depth);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        try (Cursor c = context.getContentResolver().query(children, columns, null, null, null)) {
            if (c == null) throw new IOException("Cannot read selected folder");
            while (c.moveToNext()) {
                String id = c.getString(0);
                File dest = child(folder, c.getString(1));
                if (dest.exists()) throw new IOException("Duplicate document");
                if (Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                    Files.createDirectory(dest.toPath());
                    copyTree(context, tree, id, dest, depth + 1);
                } else {
                    copyDocument(context, DocumentsContract.buildDocumentUriUsingTree(tree, id), dest);
                }
            }
        }
    }

    private static void copyDocument(Context context, Uri uri, File dest) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = Files.newOutputStream(dest.toPath())) {
            if (in == null) throw new IOException("Cannot open source");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                out.write(buf, 0, n);
            }
        }
    }

    /** Make the selected nested Forge launcher available at the root before publishing the directory. */
    public void prepareLauncher(String name) throws IOException {
        if (name.isEmpty()) return;
        if (!jars.contains(name)) throw new IOException("Unknown launcher");
        File dest = child(root, name);
        if (dest.isFile()) return;
        for (ServerImportInspector.Candidate c : inspection.candidates) {
            if (c.nested && c.name.equals(name)) {
                Files.copy(c.file.toPath(), dest.toPath());
                return;
            }
        }
        throw new IOException("Missing launcher");
    }

    private static void copyInto(File src, File dest, int depth) throws IOException {
        checkDepth(depth);
        Files.createDirectories(dest.toPath());
        for (File f : children(src)) {
            if (Files.isSymbolicLink(f.toPath())) throw new IOException("Unsupported link");
            File out = child(dest, f.getName());
            if (f.isDirectory()) copyInto(f, out, depth + 1);
            else Files.copy(f.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static boolean populated(File dir) throws IOException {
        return dir.exists() && children(dir).length > 0;
    }

    /** Existing files are merged into a separate directory and only swapped in once complete. */
    public void install(File target, boolean allowMerge) throws IOException {
        if (Files.isSymbolicLink(target.toPath()) || !root.isDirectory()) throw new IOException("Invalid destination");
        File parent = target.getParentFile();
        if (parent == null) throw new IOException("Missing parent");
        Files.createDirectories(parent.toPath());
        boolean merge = populated(target);
        if (merge && !allowMerge) throw new IOException("Destination changed");
        File next = root;
        if (merge) {
            next = new File(scratch, "merged-" + UUID.randomUUID());
            copyInto(target, next, 0);
            copyInto(root, next, 0);
        }
        File old = new File(parent, ".previous-" + UUID.randomUUID());
        boolean moveOld = target.exists();
        if (moveOld) Files.move(target.toPath(), old.toPath(), StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.move(next.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            if (moveOld) Files.move(old.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            throw e;
        }
        if (moveOld) remove(old);
    }

    public int conflicts(File destination) throws IOException {
        matches.clear();
        return conflicts(root, destination);
    }

    private int conflicts(File source, File dest) throws IOException {
        int count = 0;
        for (File entry : children(source)) {
            File out = ServerFileOps.destination(dest, entry.getName());
            if (out.exists() && entry.isDirectory() != out.isDirectory()) throw new IOException("File and folder conflict");
            if (entry.isDirectory()) count += conflicts(entry, out);
            else if (out.exists()) {
                count++;
                if (matches.size() < 6) matches.add(relative(entry));
            }
        }
        return count;
    }

    /** Replace individual files atomically, never swap an active server tree in the file manager. */
    public int installSelection(File destination, boolean replace) throws IOException {
        return installSelection(root, destination, replace);
    }

    private static int installSelection(File source, File dest, boolean replace) throws IOException {
        int done = 0;
        for (File entry : children(source)) {
            File out = ServerFileOps.destination(dest, entry.getName());
            if (entry.isDirectory()) {
                Files.createDirectories(out.toPath());
                done += installSelection(entry, out, replace);
            } else if (replace || !out.exists()) {
                File temp = File.createTempFile(".import-", ".tmp", dest);
                try {
                    Files.copy(entry.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    if (replace) Files.move(temp.toPath(), out.toPath(), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                    else Files.move(temp.toPath(), out.toPath());
                    done++;
                } finally {
                    temp.delete();
                }
            }
        }
        return done;
    }

    static void remove(File node) {
        if (!Files.isSymbolicLink(node.toPath()) && node.isDirectory()) {
            File[] files = node.listFiles();
            if (files != null) for (File f : files) remove(f);
        }
        node.delete();
    }

    @Override public void close() {
        remove(scratch);
    }
}
