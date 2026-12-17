// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Shared path and selection rules for the Files tab and its import wizard. */
public final class ServerFileOps {
    private ServerFileOps() {}

    private static boolean reserved(String name) {
        return name.equals(FileTrash.DIR) || name.equals(".sys") || name.startsWith(".frpc")
                || name.equals(".manual_override") || name.startsWith(".koda-copy-");
    }

    public static File override(File root, File target) {
        File plugins = new File(root, "plugins");
        for (File dir = target; dir != null && !dir.equals(root); dir = dir.getParentFile()) {
            if (plugins.equals(dir.getParentFile()) && (dir.getName().equals("Geyser-Spigot")
                    || dir.getName().equals("floodgate") || dir.getName().equals("voicechat")))
                return new File(dir, ".manual_override");
        }
        return null;
    }

    public static boolean visible(File file) {
        return !reserved(file.getName()) && !Files.isSymbolicLink(file.toPath())
                && (file.isDirectory() || file.isFile());
    }

    public static boolean safe(File root, File file) {
        Path base = root.toPath().toAbsolutePath();
        Path path = file.toPath().toAbsolutePath();
        if (!path.equals(path.normalize()) || !path.startsWith(base)) return false;
        while (!path.equals(base)) {
            if (reserved(path.getFileName().toString()) || Files.isSymbolicLink(path)) return false;
            path = path.getParent();
        }
        return !Files.isSymbolicLink(base);
    }

    public static File destination(File dir, String name) throws IOException {
        File file = ServerImportFiles.child(dir, name);
        if (reserved(name) || name.trim().isEmpty() || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0)
            throw new IOException("Reserved name");
        return file;
    }

    public static void check(File root, File file) throws IOException {
        if (root.equals(file) || !safe(root, file) || !visible(file)) throw new IOException("Invalid selection");
    }

    public static File[] list(File root, File dir) throws IOException {
        if (!safe(root, dir)) throw new IOException("Invalid directory");
        File[] entries = dir.listFiles(ServerFileOps::visible);
        if (entries == null) throw new IOException("Cannot read directory");
        return entries;
    }

    /** Validate every name before the first move. A partially copied directory is never published. */
    public static void paste(File root, List<File> files, File folder, boolean move) throws IOException {
        if (!safe(root, folder) || !folder.isDirectory()) throw new IOException("Invalid target");
        Set<File> names = new HashSet<>();
        for (File src : files) {
            check(root, src);
            File dest = destination(folder, src.getName());
            if (dest.exists() || !names.add(dest)) throw new FileAlreadyExistsException(dest.getName());
            if (folder.toPath().startsWith(src.toPath())) throw new IOException("Recursive paste");
        }
        for (File src : files) {
            File dest = destination(folder, src.getName());
            if (move) Files.move(src.toPath(), dest.toPath());
            else {
                File stage = Files.createTempDirectory(folder.toPath(), ".koda-copy-").toFile();
                try {
                    File copy = new File(stage, "item");
                    copy(root, src, copy, 0);
                    Files.move(copy.toPath(), dest.toPath());
                } finally {
                    ServerImportFiles.remove(stage);
                }
            }
        }
    }

    private static void copy(File root, File src, File dest, int depth) throws IOException {
        if (depth > 128) throw new IOException("Folder nesting too deep");
        if (src.isDirectory()) {
            Files.createDirectory(dest.toPath());
            for (File child : list(root, src)) copy(root, child, new File(dest, child.getName()), depth + 1);
        } else Files.copy(src.toPath(), dest.toPath());
    }

    /** A single ordinary file keeps its original bytes. All other selections are portable ZIPs. */
    public static boolean asZip(List<File> files) {
        return files.size() != 1 || files.get(0).isDirectory();
    }

    public static void export(File root, List<File> files, OutputStream out) throws IOException {
        if (files.isEmpty() || out == null) throw new IOException("Missing export target");
        for (File file : files) check(root, file);
        if (!asZip(files)) {
            Files.copy(files.get(0).toPath(), out);
            return;
        }
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out, 65536))) {
            for (File file : files) zip(root, file, "", zip, 0);
        }
    }

    private static void zip(File root, File src, String prefix, ZipOutputStream out, int depth) throws IOException {
        if (depth > 128 || src.getName().contains("\\")) throw new IOException("Invalid archive path");
        boolean folder = src.isDirectory();
        String path = prefix + src.getName() + (folder ? "/" : "");
        ZipEntry entry = new ZipEntry(path);
        entry.setTime(src.lastModified());
        out.putNextEntry(entry);
        if (!folder) Files.copy(src.toPath(), out);
        out.closeEntry();
        if (folder) for (File child : list(root, src)) zip(root, child, path, out, depth + 1);
    }

    public static List<File> trash(File root, List<File> files) throws IOException {
        for (File file : files) check(root, file);
        FileTrash.purgeOld(root);
        List<File> moved = new ArrayList<>();
        for (File file : files) {
            File payload = FileTrash.moveEntry(root, file);
            if (payload == null) {
                for (File item : moved) FileTrash.restore(root, item);
                throw new IOException("Could not move to trash");
            }
            moved.add(payload);
        }
        return moved;
    }
}
