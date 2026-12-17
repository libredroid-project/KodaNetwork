// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Application;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient;
import eu.kodanetwork.mchost.util.DomainStates;
import eu.kodanetwork.mchost.util.ModrinthHelper;
import eu.kodanetwork.mchost.util.ServerFileOps;
import eu.kodanetwork.mchost.util.ServerImportFiles;
import eu.kodanetwork.mchost.util.ArchiveStaging;
import eu.kodanetwork.mchost.util.ServerImportInspector;

/** One draft per wizard. No Activity references or changes to the live server during review. */
public final class ImportSession extends AndroidViewModel {
    enum State { EMPTY, READING, READY, INSTALLING, DONE }
    final MutableLiveData<State> state = new MutableLiveData<>(State.EMPTY);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private ServerInstance existing;
    private File destination;
    private boolean wake;
    private boolean initialized;
    boolean filesOnly;
    boolean unpack;
    ServerImportFiles source;
    int page, error, conflicts, installed;
    boolean replace, updatePlugins;
    String name = "", domain = "kodanetwork.eu", version = "", launcher = "", resultId;
    ServerInstance.Type type;
    int ram = 2048;

    public ImportSession(Application app) { super(app); }

    boolean initialize(String id, String path, boolean wakeAfterRestore) {
        if (initialized) return true;
        wake = wakeAfterRestore;
        filesOnly = path != null;
        if (id != null) {
            existing = ServerRepo.get(getApplication()).byId(id);
            if (existing == null || existing.banned || filesOnly && existing.getServerDir() == null) return false;
            if (filesOnly) destination = new File(path);
            else if (existing.getServerDir() == null || existing.getServerDir().isEmpty())
                destination = new File(getApplication().getFilesDir(), "servers/" + id);
            else destination = new File(existing.getServerDir());
            if (!safeDestination()) return false;
            name = existing.getName();
            domain = existing.getBaseDomain();
            ram = existing.getRamMB();
        } else if (filesOnly) return false;
        initialized = true;
        return true;
    }

    private boolean safeDestination() {
        try {
            File target = destination.getCanonicalFile();
            if (filesOnly) {
                File root = new File(existing.getServerDir());
                return target.isDirectory() && ServerFileOps.safe(root, destination)
                        && target.toPath().startsWith(root.getCanonicalFile().toPath());
            }
            File files = getApplication().getFilesDir().getCanonicalFile();
            File parent = target.getParentFile();
            boolean privateDir = new File(files, "servers").equals(parent)
                    || database() && new File(files, "dbs").equals(parent);
            return privateDir && existing.getId().equals(target.getName());
        } catch (IOException e) {
            return false;
        }
    }

    boolean recovery() { return existing != null && !filesOnly; }
    boolean database() { return recovery() && existing.isDatabase(); }
    boolean busy() { return state.getValue() == State.READING || state.getValue() == State.INSTALLING; }
    String serverId() { return existing == null ? null : existing.getId(); }
    String destinationLabel() {
        if (!filesOnly) return name;
        return name + " / " + new File(existing.getServerDir()).toPath().relativize(destination.toPath());
    }

    void read(List<Uri> uris, boolean folder) {
        if (uris.isEmpty()) return;
        read(uris, folder, null);
    }

    void readLocal(String name) {
        read(java.util.Collections.emptyList(), false, name);
    }

    private void read(List<Uri> uris, boolean folder, String localName) {
        if (busy()) return;
        error = 0;
        page = 0;
        conflicts = 0;
        ServerImportFiles previous = source;
        source = null;
        state.setValue(State.READING);
        worker.execute(() -> {
            if (previous != null) previous.close();
            if (closed) return;
            ServerImportFiles staged = null;
            try {
                if (filesOnly && unpack) {
                    if (!safeDestination()) throw new IOException();
                    File local = localName == null ? null
                            : ServerFileOps.destination(destination, localName);
                    staged = ServerImportFiles.archive(getApplication(), local == null ? uris.get(0) : null, local);
                } else {
                    staged = filesOnly ? ServerImportFiles.documents(getApplication(), uris, folder)
                            : ServerImportFiles.read(getApplication(), uris.get(0), !folder);
                }
                int collisions = filesOnly ? staged.conflicts(destination)
                        : recovery() && ServerImportFiles.populated(destination) ? 1 : 0;
                ServerImportFiles complete = staged;
                main.post(() -> {
                    if (closed) {
                        new Thread(complete::close, "ImportCleanup").start();
                        return;
                    }
                    source = complete;
                    conflicts = collisions;
                    replace = false;
                    updatePlugins = false;
                    if (!filesOnly) prefill();
                    else if (unpack) page = collisions > 0 ? 1 : 2;
                    state.setValue(State.READY);
                });
            } catch (IOException | RuntimeException e) {
                if (staged != null) staged.close();
                int message = R.string.iw_read_error;
                if (e instanceof ServerImportFiles.NotArchive) message = R.string.iw_zip_required;
                if (e instanceof ArchiveStaging.NoSpace) message = R.string.ft_no_space;
                if (e instanceof ServerImportFiles.InvalidArchive invalid) {
                    message = invalid.encrypted ? R.string.ft_rar_encrypted
                            : invalid.rar ? R.string.ft_rar_error : R.string.ft_archive_error;
                }
                fail(message, State.EMPTY);
            }
        });
    }

    private void prefill() {
        if (!recovery()) {
            name = source.label.replaceFirst("(?i)[.](zip|rar)$", "").trim();
            ram = 2048;
        }
        ServerImportInspector.Inspection in = source.inspection;
        type = database() ? existing.getType() : in.detectedType;
        if (type == null && recovery()) type = existing.getType();
        version = database() ? "" : in.detectedVersion;
        if (version.isEmpty() && recovery() && existing.getVersion() != null) version = existing.getVersion();
        launcher = automaticLauncher();
    }

    private String automaticLauncher() {
        if (filesOnly || database() || type == null) return "";
        ServerImportInspector.Candidate candidate = ServerImportInspector.bestForType(source.inspection, type);
        return candidate == null ? "" : candidate.name;
    }

    void selectType(ServerInstance.Type selected) {
        if (type == selected) return;
        type = selected;
        if (!canUpdatePlugins()) updatePlugins = false;
        launcher = automaticLauncher();
        ServerImportInspector.Candidate jar = ServerImportInspector.bestForType(source.inspection, type);
        if (jar != null && !jar.version.isEmpty()) version = jar.version;
    }

    boolean compatible(String jar) {
        ServerInstance.Type kind = ServerImportInspector.typeForJarName(jar);
        return kind == null || kind == type || jar.equalsIgnoreCase("server.jar");
    }

    String address() {
        if (existing != null) return existing.getJoinAddress();
        return new ServerInstance("", name, type, version, ram, 0, "").getSubdomain() + "." + domain;
    }

    boolean canUpdatePlugins() {
        return source != null && !filesOnly && !recovery() && source.inspection.pluginCount > 0
                && ModrinthHelper.supportsPlugins(type);
    }

    boolean valid() {
        if (source == null) return false;
        if (filesOnly) return replace || source.count == 0 || conflicts < source.count;
        if (database()) return true;
        return !name.trim().isEmpty() && type != null && !version.trim().isEmpty()
                && (launcher.isEmpty() || compatible(launcher));
    }

    private void fail(int message, State next) {
        main.post(() -> {
            if (closed) return;
            error = message;
            state.setValue(next);
        });
    }

    void install() {
        if (page != 2 || state.getValue() != State.READY || !valid()) return;
        if (existing != null && (existing.banned || !safeDestination()
                || ServerRepo.get(getApplication()).byId(existing.getId()) != existing
                || (filesOnly ? existing.hasFileWork() || existing.isUpdating() : !existing.beginRestore()))) {
            error = R.string.tool_stop_first;
            state.setValue(State.READY);
            return;
        }
        error = 0;
        state.setValue(State.INSTALLING);
        worker.execute(this::commit);
    }

    private void commit() {
        Application app = getApplication();
        boolean reserved = false;
        ServerInstance server = existing;
        try {
            if (filesOnly) {
                installed = source.installSelection(destination, replace);
                main.post(() -> state.setValue(State.DONE));
                return;
            }
            if (!recovery()) {
                if (!DomainStates.allowsNewServers(DomainStates.modeOf(app, domain))) {
                    fail(R.string.iw_domain_paused, State.READY);
                    return;
                }
                String id = UUID.randomUUID().toString();
                destination = new File(app.getFilesDir(), "servers/" + id);
                server = new ServerInstance(id, name.trim(), type, version, ram, 0, destination.getAbsolutePath());
                server.setUseNative(true);
                server.setBaseDomain(domain);
                SupabaseFunctionsClient client = new SupabaseFunctionsClient(app);
                if (client.checkServerName("", server.getSubdomain(), domain)) {
                    fail(R.string.iw_taken, State.READY);
                    return;
                }
                server.setPort(client.allocatePort("", server.getSubdomain(), "main"));
                reserved = true;
            }
            source.prepareLauncher(launcher);
            if (updatePlugins && canUpdatePlugins()) {
                // Modrinth installs relative to serverDir. Keep every write inside the draft.
                server.setServerDir(source.root.getAbsolutePath());
                File[] plugins = new File(source.root, "plugins").listFiles(file ->
                        file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".jar"));
                if (plugins != null) for (File jar : plugins) {
                    ModrinthHelper.scanAndUpdateImportedPluginSync(jar, server, main, null);
                }
                server.setServerDir(destination.getAbsolutePath());
            }
            source.install(destination, recovery() && conflicts > 0);
            ServerInstance saved = server;
            main.post(() -> finishInstall(saved));
        } catch (Exception e) {
            if (reserved) {
                try {
                    new SupabaseFunctionsClient(app).deleteDnsLink("", server.getSubdomain(), domain);
                } catch (Exception ignored) {}
            }
            if (recovery()) existing.endFileWork();
            String reason = String.valueOf(e.getMessage());
            int message = reason.contains("ports_exhausted") ? R.string.error_ports_exhausted
                    : reason.contains("profanity_detected") ? R.string.error_profanity_detected
                    : reason.contains("length_invalid") ? R.string.error_length_invalid
                    : reason.contains("invalid_characters") ? R.string.error_invalid_characters
                    : filesOnly ? R.string.iw_transfer_error : R.string.iw_install_error;
            fail(message, State.READY);
        }
    }

    private void finishInstall(ServerInstance server) {
        if (!database()) {
            server.confirmImportType(type);
            server.setAutoSetup(false);
            server.setVersion(version);
            server.setLauncherJar(launcher);
            server.setRamMB(ram);
            if (source.inspection.playerLimit > 0) server.setMaxPlayers(source.inspection.playerLimit);
            if (!source.inspection.motd.isEmpty()) server.setMotd(source.inspection.motd);
        }
        if (recovery()) {
            server.setServerDir(destination.getAbsolutePath());
            if (wake && server.state == ServerInstance.State.HIBERNATED) server.state = ServerInstance.State.OFFLINE;
            server.endFileWork();
            ServerRepo.get(getApplication()).update(server);
        } else ServerCreation.publish(getApplication(), server);
        resultId = server.getId();
        state.setValue(State.DONE);
    }

    @Override protected void onCleared() {
        closed = true;
        ServerImportFiles stage = source;
        if (stage != null) worker.execute(stage::close);
        if (state.getValue() == State.READING) worker.shutdownNow();
        else worker.shutdown();
    }
}
