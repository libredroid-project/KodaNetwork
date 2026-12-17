// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.os.Handler;
import android.os.Looper;
import android.text.Editable;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.io.File;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.NbtReader;

/** Retain the draft, bounded change history and pending I/O through activity recreation. */
public final class EditorSession extends ViewModel {
    final MutableLiveData<Boolean> busy = new MutableLiveData<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    final History history = new History();
    EditorDocument document;
    String draft;
    int start, end, scrollY, error;
    boolean nbtUnlocked;
    boolean saved, managed, exitAfterSave, searchOpen, caseSensitive;

    void load(File file) {
        busy.setValue(true);
        worker.execute(() -> {
            try {
                EditorDocument loaded = EditorDocument.open(file);
                main.post(() -> {
                    nbtUnlocked = false;
                    document = loaded;
                    draft = loaded.text;
                    start = end = loaded.tail ? draft.length() : 0;
                    scrollY = 0;
                    history.clear();
                    busy.setValue(false);
                });
            } catch (IOException | RuntimeException e) {
                fail(e, NbtReader.isNbtFile(file.getName()) ? R.string.fe_nbt_error : R.string.fe_load_error);
            }
        });
    }

    boolean locked() {
        return document == null || document.readOnly() && !(document.nbt && nbtUnlocked);
    }

    void save(String text, boolean exit) {
        if (locked() || Boolean.TRUE.equals(busy.getValue())) return;
        draft = text;
        exitAfterSave = exit;
        EditorDocument current = document;
        busy.setValue(true);
        worker.execute(() -> {
            try {
                EditorDocument written = current.nbt ? current.saveNbt(text) : current.save(text);
                main.post(() -> {
                    managed = !written.nbt && !written.text.equals(text);
                    if (!written.text.equals(text)) history.clear();
                    document = written;
                    draft = written.text;
                    saved = true;
                    busy.setValue(false);
                });
            } catch (IOException | RuntimeException e) {
                fail(e, R.string.fe_save_error);
            }
        });
    }

    private void fail(Exception e, int fallback) {
        main.post(() -> {
            error = e instanceof EditorDocument.Conflict ? R.string.fe_conflict
                    : e instanceof NbtDocument.InvalidEdit ? R.string.fe_invalid_nbt
                    : e instanceof EditorDocument.Unsupported ? R.string.fe_unsupported
                    : e instanceof EditorDocument.TooLarge ? R.string.fe_limit
                    : e instanceof CharacterCodingException ? R.string.fe_encoding
                    : e instanceof EditorDocument.InvalidProperties ? R.string.fe_invalid_props : fallback;
            exitAfterSave = false;
            busy.setValue(false);
        });
    }

    @Override protected void onCleared() {
        worker.shutdown();
    }

    /** Retain edits as deltas. A multi-line replace or format is a single undo step. */
    static final class History {
        private static final int MAX_CHARS = 2 * EditorDocument.LIMIT;
        private final ArrayDeque<Edit> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
        private int size;

        private static final class Edit {
            final int offset;
            final String before, after;
            Edit(int offset, String before, String after) {
                this.offset = offset;
                this.before = before;
                this.after = after;
            }
            int size() { return before.length() + after.length(); }
        }

        void clear() { undo.clear(); redo.clear(); size = 0; }
        boolean canUndo() { return !undo.isEmpty(); }
        boolean canRedo() { return !redo.isEmpty(); }

        void record(int offset, String before, String after) {
            if (before.equals(after)) return;
            redo.clear();
            Edit entry = new Edit(offset, before, after);
            undo.push(entry);
            size += entry.size();
            while (undo.size() > 160 || size > MAX_CHARS) size -= undo.removeLast().size();
        }

        int apply(Editable text, boolean forward) {
            ArrayDeque<Edit> from = forward ? redo : undo;
            if (from.isEmpty()) return -1;
            Edit change = from.pop();
            String old = forward ? change.before : change.after;
            String value = forward ? change.after : change.before;
            text.replace(change.offset, change.offset + old.length(), value);
            (forward ? undo : redo).push(change);
            size += forward ? change.size() : -change.size();
            return change.offset + value.length();
        }
    }
}
