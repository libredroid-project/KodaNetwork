// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.FileTrash;
import eu.kodanetwork.mchost.util.HapticUtil;
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.KodaUndo;
import eu.kodanetwork.mchost.util.Material3ThemeHelper;
import eu.kodanetwork.mchost.util.ServerFileOps;
import eu.kodanetwork.mchost.util.ThemeHelper;

/** One Files tab for all dashboard layouts. Disk traversal and transfers run off the UI thread. */
final class ServerFilesPanel {
    public static final class State extends ViewModel {
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final Set<File> selected = new LinkedHashSet<>();
        File dir;
        boolean selecting, move, busy;
        List<File> clipboard = Collections.emptyList(), export = Collections.emptyList();
        final MutableLiveData<Boolean> working = new MutableLiveData<>(false);
        @Override protected void onCleared() { io.shutdown(); }
    }

    private final AppCompatActivity host;
    private final ServerInstance server;
    private final Consumer<File> open, header;
    private final BiConsumer<File, String> info;
    private final State state;
    private final File root;
    private final EditText query;
    private final RecyclerView list;
    private final Rows rows = new Rows();
    private List<Entry> contents = Collections.emptyList();
    private final List<Entry> shown = new ArrayList<>();
    private boolean loading, failed;
    private volatile int generation;

    ServerFilesPanel(AppCompatActivity host, ServerInstance server, Consumer<File> open,
                     BiConsumer<File, String> info, Consumer<File> header) {
        this.host = host;
        this.server = server;
        this.open = open;
        this.info = info;
        this.header = header;
        root = new File(server.getServerDir());
        state = new ViewModelProvider(host).get(State.class);
        if (state.dir == null) state.dir = root;
        list = host.findViewById(R.id.files_list);
        list.setLayoutManager(new LinearLayoutManager(host));
        list.setAdapter(rows);
        list.setItemAnimator(null);
        query = host.findViewById(R.id.files_query);
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (state.selecting) state.selected.clear();
                filter();
            }
        });
        bind(R.id.files_up, this::back);
        bind(R.id.files_find, () -> search(!visible(R.id.files_filter)));
        bind(R.id.files_close, () -> search(false));
        bind(R.id.files_select, () -> select(true));
        bind(R.id.files_done, () -> select(false));
        bind(R.id.files_actions, () -> actions(new ArrayList<>(state.selected)));
        bind(R.id.files_all, () -> {
            boolean clear = allShown();
            for (Entry item : shown) {
                if (clear) state.selected.remove(item.file);
                else state.selected.add(item.file);
            }
            update();
        });
        bind(R.id.files_paste, this::paste);
        bind(R.id.files_cancel, () -> { state.clipboard = Collections.emptyList(); update(); });
        bind(R.id.btn_import_file, this::add);
        bind(R.id.btn_files_trash, this::showTrashSheet);
        state.working.observe(host, busy -> {
            visible(R.id.files_progress, loading || busy);
            if (!busy && host.findViewById(R.id.panel_files).isShown()) refresh();
        });
    }

    private void bind(int id, Runnable action) {
        host.findViewById(id).setOnClickListener(v -> {
            HapticUtil.forceVibrate(host, 25);
            if (!state.busy) action.run();
            else toast(R.string.ft_busy);
        });
    }

    private String text(int id, Object... args) { return host.getString(id, args); }
    private void toast(int id, Object... args) { Toast.makeText(host, text(id, args), Toast.LENGTH_LONG).show(); }
    private boolean visible(int id) { return host.findViewById(id).getVisibility() == View.VISIBLE; }
    private void visible(int id, boolean yes) { host.findViewById(id).setVisibility(yes ? View.VISIBLE : View.GONE); }
    private boolean alive() { return !host.isDestroyed() && !host.isFinishing(); }

    private String path() {
        return server.getName() + " /" + root.toPath().relativize(state.dir.toPath());
    }

    private void search(boolean show) {
        visible(R.id.files_filter, show);
        if (show) {
            query.requestFocus();
            query.post(() -> host.getSystemService(InputMethodManager.class).showSoftInput(query, 0));
        } else {
            query.setText("");
            query.clearFocus();
            host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(query.getWindowToken(), 0);
        }
    }

    boolean back() {
        if (state.selecting) select(false);
        else if (visible(R.id.files_filter)) search(false);
        else if (!state.dir.equals(root)) navigate(state.dir.getParentFile());
        else return false;
        return true;
    }

    private void navigate(File to) {
        if (visible(R.id.files_filter)) search(false);
        state.dir = to;
        contents = Collections.emptyList();
        list.stopScroll();
        list.scrollToPosition(0);
        refresh();
    }

    private static final class Entry {
        final File file;
        final boolean directory, archive;
        final String detail;
        Entry(File file, boolean dir, String detail) {
            this.file = file;
            directory = dir;
            String name = file.getName().toLowerCase(Locale.ROOT);
            archive = !dir && (name.endsWith(".zip") || name.endsWith(".rar"));
            this.detail = detail;
        }
    }

    void refresh() {
        final int request = ++generation;
        final File dir = state.dir;
        ((TextView) host.findViewById(R.id.tv_files_root)).setText(path());
        visible(R.id.files_up, !root.equals(dir));
        ((ViewGroup) host.findViewById(R.id.layout_files)).removeAllViews();
        loading = true;
        failed = false;
        filter();
        state.io.execute(() -> {
            if (request != generation) return;
            List<Entry> result = new ArrayList<>();
            boolean error = false;
            try {
                DateFormat date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
                for (File file : ServerFileOps.list(root, dir)) {
                    if (request != generation) return;
                    boolean folder = file.isDirectory();
                    String size = folder ? text(R.string.ft_folder) : Formatter.formatFileSize(host, file.length());
                    result.add(new Entry(file, folder, size + "  ·  " + date.format(new Date(file.lastModified()))));
                }
                result.sort(Comparator.comparing((Entry e) -> !e.directory)
                        .thenComparing(e -> e.file.getName(), String.CASE_INSENSITIVE_ORDER));
            } catch (IOException | RuntimeException e) {
                error = true;
            }
            boolean readFailed = error;
            host.runOnUiThread(() -> {
                if (!alive() || generation != request) return;
                contents = result;
                failed = readFailed;
                loading = false;
                if (!readFailed) header.accept(dir);
                Set<File> valid = new HashSet<>();
                for (Entry entry : result) valid.add(entry.file);
                state.selected.retainAll(valid);
                filter();
            });
        });
    }

    private void filter() {
        String term = query.getText().toString().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Entry item : contents) {
            if (term.isEmpty() || item.file.getName().toLowerCase(Locale.ROOT).contains(term)) shown.add(item);
        }
        visible(R.id.files_progress, loading || state.busy);
        visible(R.id.files_empty, !loading && shown.isEmpty());
        ((TextView) host.findViewById(R.id.files_empty)).setText(failed ? R.string.ft_error
                : term.isEmpty() ? R.string.sd_files_empty : R.string.ft_no_match);
        update();
    }

    private boolean allShown() {
        if (shown.isEmpty()) return false;
        for (Entry entry : shown) if (!state.selected.contains(entry.file)) return false;
        return true;
    }

    private void select(boolean active) {
        state.selecting = active;
        if (!active) state.selected.clear();
        update();
    }

    private void toggle(File file) {
        if (!state.selected.add(file)) state.selected.remove(file);
        select(true);
    }

    private void update() {
        visible(R.id.files_selection, state.selecting);
        visible(R.id.files_path_container, !state.selecting);
        visible(R.id.files_clip, !state.clipboard.isEmpty() && !state.selecting);
        ((TextView) host.findViewById(R.id.files_paste)).setText(text(R.string.ft_paste, state.clipboard.size()));
        ((TextView) host.findViewById(R.id.files_count)).setText(text(R.string.ft_selected, state.selected.size()));
        ((TextView) host.findViewById(R.id.files_all)).setText(allShown() ? R.string.ft_none : R.string.fe_all);
        View more = host.findViewById(R.id.files_actions);
        more.setEnabled(!state.selected.isEmpty());
        more.setAlpha(more.isEnabled() ? 1f : .4f);
        rows.notifyDataSetChanged();
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return shown.size(); }

        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View view = LayoutInflater.from(host).inflate(R.layout.row_server_file, parent, false);
            ThemeHelper.applyIfLight(view);
            if (Material3ThemeHelper.isM3Enabled(host)) {
                Material3ThemeHelper.Roles roles = Material3ThemeHelper.resolveRoles(host);
                Material3ThemeHelper.styleTree(view, roles);
                ((ImageView) view.findViewById(R.id.files_icon)).setImageTintList(
                        android.content.res.ColorStateList.valueOf(roles.onSurfaceVariant));
            }
            return new RecyclerView.ViewHolder(view) {};
        }

        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            View row = holder.itemView;
            Entry entry = shown.get(position);
            File file = entry.file;
            boolean selected = state.selected.contains(file);
            row.setSelected(selected);
            row.setBackgroundColor(selected ? (ThemeHelper.isLightMode(host) ? 0x11000000 : 0x18ffffff) : 0);
            ((TextView) row.findViewById(R.id.files_name)).setText(file.getName());
            ((TextView) row.findViewById(R.id.files_detail)).setText(entry.detail);
            ((ImageView) row.findViewById(R.id.files_icon)).setImageResource(entry.directory ? R.drawable.ic_files_folder
                    : entry.archive ? R.drawable.ic_files_archive : R.drawable.ic_files_file);
            ImageView more = row.findViewById(R.id.files_more);
            more.setImageResource(!state.selecting ? R.drawable.ic_website_more
                    : selected ? R.drawable.ic_files_select : R.drawable.ic_files_box);
            more.setContentDescription(text(state.selecting ? R.string.ft_select : R.string.website_more) + " · " + file.getName());
            more.setOnClickListener(v -> {
                HapticUtil.forceVibrate(host, 25);
                if (state.busy) return;
                if (state.selecting) toggle(file);
                else actions(Collections.singletonList(file));
            });
            row.setOnClickListener(v -> {
                HapticUtil.forceVibrate(host, 22);
                if (state.busy) return;
                if (state.selecting) toggle(file);
                else if (entry.directory) navigate(file);
                else if (entry.archive) unpack(file);
                else if (writable(file)) open.accept(file);
            });
            row.setOnLongClickListener(v -> {
                if (state.busy) return true;
                HapticUtil.forceVibrate(host, 40);
                toggle(file);
                return true;
            });
        }
    }

    private void row(KodaSheet sheet, int icon, int title, Runnable action) {
        sheet.row(icon, text(title), null, title == R.string.ft_trash, v -> {
            sheet.sheet.dismiss();
            action.run();
        });
    }

    private boolean writable(File target) {
        if (state.busy || server.banned || server.hasFileWork() || server.isUpdating()) {
            toast(R.string.ft_busy);
            return false;
        }
        if (!ServerFileOps.safe(root, target)) {
            toast(R.string.ft_error);
            return false;
        }
        File marker = ServerFileOps.override(root, target);
        if (marker != null && !marker.isFile()) {
            toast(R.string.sd_toast_manual_locked);
            return false;
        }
        return true;
    }

    private void add() {
        KodaSheet sheet = KodaSheet.menu(host, text(R.string.ft_add), path());
        row(sheet, R.drawable.ic_files_file, R.string.sd_files_new_file, () -> name(null, false));
        row(sheet, R.drawable.ic_files_folder, R.string.sd_files_new_folder, () -> name(null, true));
        row(sheet, R.drawable.ic_attach_file, R.string.sd_files_import_files, () -> pick(false));
        row(sheet, R.drawable.sleek_ic_folder, R.string.sd_files_import_folder, () -> pick(true));
        row(sheet, R.drawable.ic_files_archive, R.string.ft_import_archive, () -> unpack(null));
        row(sheet, R.drawable.ic_tool_changes, R.string.devices_refresh, this::refresh);
        sheet.showStyled();
    }

    private void pick(boolean folder) {
        if (writable(state.dir)) host.startActivityForResult(ImportServerActivity.files(
                host, server.getId(), state.dir, folder), ServerDetailActivity.REQ_IMPORT_FILE);
    }

    private void unpack(File file) {
        if (writable(state.dir)) host.startActivityForResult(ImportServerActivity.unpack(
                host, server.getId(), state.dir, file), ServerDetailActivity.REQ_IMPORT_FILE);
    }

    private void actions(List<File> items) {
        if (items.isEmpty() || state.busy) return;
        File first = items.get(0);
        boolean single = items.size() == 1;
        KodaSheet sheet = KodaSheet.menu(host, single ? first.getName() : text(R.string.ft_selected, items.size()), path());
        if (single) {
            String name = first.getName().toLowerCase(Locale.ROOT);
            if (first.isFile() && (name.endsWith(".zip") || name.endsWith(".rar")))
                row(sheet, R.drawable.ic_files_archive, R.string.sd_files_unpack, () -> unpack(first));
            row(sheet, R.drawable.ic_files_rename, R.string.sd_dialog_rename, () -> name(first, first.isDirectory()));
        }
        row(sheet, R.drawable.ic_website_copy, R.string.sd_action_copy, () -> clipboard(items, false));
        row(sheet, R.drawable.ic_files_cut, R.string.sd_action_cut, () -> clipboard(items, true));
        row(sheet, R.drawable.ic_files_export, ServerFileOps.asZip(items) ? R.string.ft_export_zip : R.string.sd_files_export,
                () -> export(items));
        if (single) row(sheet, R.drawable.ic_files_info, R.string.sd_files_info, () -> info.accept(first, first.getName()));
        row(sheet, R.drawable.ic_tool_trash, R.string.ft_trash, () -> trash(items));
        sheet.showStyled();
    }

    private interface Operation { void run() throws IOException; }

    private void perform(Operation task, Runnable success, int error) {
        if (state.busy) { toast(R.string.ft_busy); return; }
        state.busy = true;
        state.working.setValue(true);
        state.io.execute(() -> {
            int failure = 0;
            try { task.run(); }
            catch (FileAlreadyExistsException e) { failure = R.string.sd_files_exists; }
            catch (IOException | RuntimeException e) { failure = error; }
            int result = failure;
            host.runOnUiThread(() -> {
                state.busy = false;
                state.working.setValue(false);
                if (!alive()) return;
                if (result != 0) toast(result);
                else {
                    select(false);
                    success.run();
                }
            });
        });
    }

    private void name(File original, boolean folder) {
        File dir = state.dir;
        if (!writable(original == null ? dir : original)) return;
        int title = original != null ? R.string.sd_dialog_rename : folder ? R.string.sd_files_new_folder : R.string.sd_files_new_file;
        KodaSheet sheet = KodaSheet.create(host, text(title), path());
        EditText field = sheet.field(original == null ? "" : original.getName(), text(R.string.ft_name), false);
        field.setSingleLine();
        sheet.add(field, 48);
        sheet.primary(text(original == null ? R.string.sd_files_create : R.string.sd_dialog_rename), v -> {
            File dest;
            try { dest = ServerFileOps.destination(dir, field.getText().toString().trim()); }
            catch (IOException | RuntimeException e) { field.setError(text(R.string.sd_files_name_invalid)); return; }
            if (dest.equals(original)) { sheet.sheet.dismiss(); return; }
            if (dest.exists()) { field.setError(text(R.string.sd_files_exists)); return; }
            if (!writable(dir)) return;
            sheet.sheet.dismiss();
            perform(() -> {
                if (original != null) {
                    ServerFileOps.check(root, original);
                    Files.move(original.toPath(), dest.toPath());
                } else if (folder) Files.createDirectory(dest.toPath());
                else Files.createFile(dest.toPath());
            }, () -> {
                if (visible(R.id.files_filter)) search(false);
                if (!folder && original == null) open.accept(dest);
            }, R.string.ft_error);
        });
        sheet.secondary(text(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        sheet.showStyled();
        field.requestFocus();
        field.selectAll();
    }

    private void clipboard(List<File> items, boolean move) {
        if (move) for (File item : items) if (!writable(item)) return;
        state.clipboard = items;
        state.move = move;
        select(false);
        toast(R.string.ft_clipboard, items.size());
    }

    private void paste() {
        File dir = state.dir;
        if (!writable(dir)) return;
        List<File> files = state.clipboard;
        boolean move = state.move;
        if (move) for (File item : files) if (!writable(item)) return;
        perform(() -> ServerFileOps.paste(root, files, dir, move), () -> {
            state.clipboard = Collections.emptyList();
            if (visible(R.id.files_filter)) search(false);
            update();
        }, R.string.ft_error);
    }

    private void trash(List<File> items) {
        for (File item : items) if (!writable(item)) return;
        KodaSheet sheet = KodaSheet.create(host, text(R.string.ft_trash),
                items.size() == 1 ? items.get(0).getName() : text(R.string.ft_selected, items.size()));
        sheet.primary(text(R.string.ft_trash), v -> {
            sheet.sheet.dismiss();
            List<File> moved = new ArrayList<>();
            perform(() -> moved.addAll(ServerFileOps.trash(root, items)), () ->
                    KodaUndo.show(host.findViewById(android.R.id.content), text(R.string.ft_removed, items.size()), () ->
                        perform(() -> {
                            boolean restored = true;
                            for (File item : moved) restored &= FileTrash.restore(root, item);
                            if (!restored) throw new IOException("Restore failed");
                        }, () -> toast(R.string.trash_restored), R.string.trash_restore_failed)), R.string.ft_error);
        });
        sheet.secondary(text(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    void showTrashSheet() {
        if (state.busy) { toast(R.string.ft_busy); return; }
        KodaSheet sheet = KodaSheet.menu(host, text(R.string.trash_title), server.getName());
        TextView summary = sheet.text(text(R.string.loading), host.getColor(R.color.card_icon));
        sheet.showStyled();
        state.io.execute(() -> {
            List<FileTrash.Entry> entries = FileTrash.list(root);
            long bytes = 0;
            for (FileTrash.Entry entry : entries) bytes += entry.size;
            String label = entries.isEmpty() ? text(R.string.trash_nothing)
                    : text(R.string.trash_summary, entries.size(), FileTrash.humanSize(bytes));
            host.runOnUiThread(() -> {
                if (!alive() || !sheet.sheet.isShowing()) return;
                summary.setText(label);
                if (entries.isEmpty()) return;
                row(sheet, R.drawable.ic_editor_undo, R.string.trash_restore_all, () -> restore(entries));
                sheet.row(R.drawable.ic_tool_trash, text(R.string.trash_empty), null, true, v -> {
                    sheet.sheet.dismiss();
                    permanentlyDelete(entries);
                });
                sheet.divider();
                trashPage(sheet, entries, 0);
            });
        });
    }

    private void trashPage(KodaSheet sheet, List<FileTrash.Entry> entries, int first) {
        DateFormat date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        int limit = Math.min(entries.size(), first + 30);
        for (FileTrash.Entry entry : entries.subList(first, limit)) {
            String detail = FileTrash.humanSize(entry.size) + "  ·  " + date.format(new Date(entry.deletedAt));
            sheet.row(entry.isDir ? R.drawable.ic_files_folder : R.drawable.ic_files_file, entry.original, detail,
                    false, v -> {
                        sheet.sheet.dismiss();
                        KodaSheet actions = KodaSheet.menu(host, entry.original, detail);
                        row(actions, R.drawable.ic_editor_undo, R.string.trash_restore,
                                () -> restore(Collections.singletonList(entry)));
                        row(actions, R.drawable.ic_files_info, R.string.sd_files_info,
                                () -> info.accept(entry.payload, entry.name));
                        actions.row(R.drawable.ic_tool_trash, text(R.string.trash_action_delete), null, true, delete -> {
                            actions.sheet.dismiss();
                            permanentlyDelete(Collections.singletonList(entry));
                        });
                        actions.showStyled();
                    });
        }
        if (limit < entries.size()) {
            sheet.row(R.drawable.ic_website_more, text(R.string.website_more), null, false, more -> {
                more.setVisibility(View.GONE);
                trashPage(sheet, entries, limit);
            });
        }
        sheet.applyStyle();
    }

    private void restore(List<FileTrash.Entry> entries) {
        if (!writable(root)) return;
        int[] restored = {0};
        perform(() -> {
            for (FileTrash.Entry entry : entries) {
                File target = new File(root, entry.original);
                if (ServerFileOps.safe(root, target) && FileTrash.restore(root, entry.payload)) restored[0]++;
            }
            if (restored[0] == 0) throw new IOException("Restore failed");
        }, () -> {
            if (entries.size() == 1) toast(R.string.trash_restored);
            else toast(R.string.trash_restored_all, restored[0]);
        }, R.string.trash_restore_failed);
    }

    private void permanentlyDelete(List<FileTrash.Entry> entries) {
        boolean single = entries.size() == 1;
        KodaSheet sheet = KodaSheet.create(host, single ? entries.get(0).original : text(R.string.trash_confirm_title),
                text(R.string.trash_confirm_body, entries.size()));
        sheet.primaryWithCountdown(text(single ? R.string.trash_action_delete : R.string.trash_confirm_btn), 3, v -> {
            sheet.sheet.dismiss();
            if (!writable(root)) return;
            perform(() -> {
                // A new deletion after the dialog opened was never part of this confirmation.
                for (FileTrash.Entry entry : entries) {
                    if (!FileTrash.deleteEntry(entry)) throw new IOException("Delete failed");
                }
            }, () -> toast(single ? R.string.trash_deleted : R.string.trash_emptied), R.string.ft_error);
        });
        sheet.secondary(text(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    private String exportName(List<File> items) {
        return items.size() == 1 ? items.get(0).getName() + (ServerFileOps.asZip(items) ? ".zip" : "")
                : server.getName() + ".zip";
    }

    private void export(List<File> items) {
        state.export = items;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(ServerFileOps.asZip(items) ? "application/zip" : "application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, exportName(items));
        try { host.startActivityForResult(intent, ServerDetailActivity.REQ_EXPORT_FILE); }
        catch (android.content.ActivityNotFoundException e) {
            state.export = Collections.emptyList();
            toast(R.string.sd_files_export_failed);
        }
    }

    void exportResult(Uri uri) {
        List<File> items = state.export;
        state.export = Collections.emptyList();
        if (uri == null) return;
        if (items.isEmpty()) { toast(R.string.sd_files_export_failed); return; }
        String name = exportName(items);
        perform(() -> {
            try (OutputStream out = host.getContentResolver().openOutputStream(uri, "wt")) {
                ServerFileOps.export(root, items, out);
            }
        }, () -> toast(R.string.sd_files_exported, name), R.string.sd_files_export_failed);
    }
}
