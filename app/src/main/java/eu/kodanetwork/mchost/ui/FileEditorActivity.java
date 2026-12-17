/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.text.Editable;
import android.text.Spannable;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.KodaSheet;
import eu.kodanetwork.mchost.util.Material3ThemeHelper;
import eu.kodanetwork.mchost.util.ThemeHelper;

public class FileEditorActivity extends AppCompatActivity {
    private EditorField editor;
    private EditorSearch search;
    private EditorSession session;
    private File file;
    private TextView info, position;
    private boolean light, binding, replaying, dirty;
    private android.text.method.KeyListener editingKeys;
    private EditorDocument bound;
    private static final String SIZE = "editor_text_size";
    private static final int[] SIZES = {12, 14, 16, 18};

    @Override protected void onCreate(Bundle state) {
        Material3ThemeHelper.applyTheme(this);
        super.onCreate(state);
        String path = getIntent().getStringExtra("path");
        if (path == null) { finish(); return; }
        file = new File(path);
        setContentView(Material3ThemeHelper.isM3Enabled(this)
                ? R.layout.activity_file_editor_m3 : R.layout.activity_file_editor);
        light = ThemeHelper.isLightMode(this);
        ThemeHelper.apply(this);
        session = new ViewModelProvider(this).get(EditorSession.class);
        editor = findViewById(R.id.et_editor);
        editingKeys = editor.getKeyListener();
        // App handles the system bars. Keep the editor tools above the software keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.fe_toolbar), (view, insets) -> {
            int keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            int bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            int extra = Math.max(0, keyboard - bars);
            if (lp.bottomMargin != extra) {
                lp.bottomMargin = extra;
                view.setLayoutParams(lp);
            }
            return insets;
        });
        editor.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda_mono));
        editor.setTextSize(App.getPrefs(this).getInt(SIZE, 14));
        info = findViewById(R.id.fe_info);
        position = findViewById(R.id.fe_position);
        ((TextView) findViewById(R.id.tv_filename)).setText(file.getName());
        search = new EditorSearch(this, editor, session);
        editor.onCursorMoved(this::position);
        editor.addTextChangedListener(changes);
        findViewById(R.id.btn_back_editor).setOnClickListener(v -> back());
        findViewById(R.id.btn_save_editor).setOnClickListener(v -> {
            if (bound != null && bound.nbt && session.locked()) unlockNbt();
            else save(false);
        });
        findViewById(R.id.fe_tools).setOnClickListener(v -> tools());
        findViewById(R.id.fe_undo).setOnClickListener(v -> history(false));
        findViewById(R.id.fe_redo).setOnClickListener(v -> history(true));
        findViewById(R.id.fe_indent).setOnClickListener(v -> indent(false));
        findViewById(R.id.fe_outdent).setOnClickListener(v -> indent(true));
        position.setOnClickListener(v -> goToLine());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        if (session.busy.getValue() == null) session.load(file);
        session.busy.observe(this, this::render);
    }

    private boolean busy() { return Boolean.TRUE.equals(session.busy.getValue()); }
    boolean canEdit() { return bound != null && !session.locked() && !busy(); }

    private void render(boolean loading) {
        editor.setEnabled(!loading);
        for (int id : new int[]{R.id.fe_tools, R.id.fe_find, R.id.fe_position})
            findViewById(id).setEnabled(!loading);
        if (loading) {
            info.setText(R.string.loading);
            buttons();
            return;
        }
        if (session.document != null && bound != session.document) {
            bound = session.document;
            setAccess();
            if (!session.saved || session.managed || !session.draft.contentEquals(editor.getText())) {
                binding = true;
                editor.setText(session.draft);
                editor.setSelection(Math.min(session.start, editor.length()), Math.min(session.end, editor.length()));
                binding = false;
                editor.post(() -> {
                    if (bound.tail && session.scrollY == 0) editor.reveal(editor.length());
                    else editor.scrollTo(0, session.scrollY);
                });
            }
            search.ready(session.locked());
        }
        if (session.error != 0) {
            int error = session.error;
            session.error = 0;
            if (error == R.string.fe_conflict) conflict();
            else message(error);
            if (bound == null) { finish(); return; }
        }
        changed();
        if (session.saved) {
            session.saved = false;
            if (bound.backupName != null)
                Toast.makeText(this, getString(R.string.fe_nbt_saved, bound.backupName), Toast.LENGTH_LONG).show();
            else message(session.managed ? R.string.sd_props_port_ip_managed : R.string.fe_saved);
            if (session.exitAfterSave) finish();
        }
    }

    private void setAccess() {
        boolean locked = session.locked();
        if (locked && editor.getKeyListener() != null) {
            editor.setKeyListener(null);
            editor.setTextIsSelectable(true);
        } else if (!locked && editor.getKeyListener() == null) {
            editor.setTextIsSelectable(false);
            editor.setKeyListener(editingKeys);
            editor.setFocusableInTouchMode(true);
            editor.setMovementMethod(android.text.method.ArrowKeyMovementMethod.getInstance());
        }
        TextView save = findViewById(R.id.btn_save_editor);
        save.setVisibility(!locked || bound.nbt ? View.VISIBLE : View.GONE);
        save.setText(locked && bound.nbt ? R.string.fe_edit_nbt : R.string.acc_sheet_save);
        for (int id : new int[]{R.id.fe_undo, R.id.fe_redo, R.id.fe_indent, R.id.fe_outdent})
            findViewById(id).setVisibility(locked ? View.GONE : View.VISIBLE);
    }

    private void unlockNbt() {
        KodaSheet sheet = KodaSheet.create(this, getString(R.string.fe_edit_nbt),
                getString(R.string.fe_nbt_warning, file.getName()));
        sheet.primary(getString(R.string.fe_nbt_accept), v -> {
            sheet.sheet.dismiss();
            session.nbtUnlocked = true;
            setAccess();
            search.ready(false);
            changed();
        });
        sheet.secondary(getString(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    private final TextWatcher changes = new TextWatcher() {
        private String removed;
        @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            if (!binding && !replaying) removed = text.subSequence(start, start + count).toString();
        }
        @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
            if (!binding && !replaying)
                session.history.record(start, removed, text.subSequence(start, start + count).toString());
        }
        @Override public void afterTextChanged(Editable text) {
            if (!binding) changed();
        }
    };

    private final Runnable highlight = () -> syntaxHighlight(editor.getText(), light);

    private void changed() {
        if (bound == null) return;
        String text = editor.getText().toString();
        dirty = !session.locked() && !bound.text.equals(text);
        editor.updateLines(text);
        info.setText(bound.tail ? getString(R.string.fe_tail) :
                (dirty ? getString(R.string.fe_modified) + " · " : "") + bound.format()
                        + (session.locked() ? " · " + getString(R.string.fe_readonly) : ""));
        position();
        buttons();
        editor.removeCallbacks(highlight);
        editor.postDelayed(highlight, 140);
        search.schedule();
    }

    private void position() {
        int offset = editor.getSelectionEnd();
        if (offset < 0 || binding) return;
        int line = editor.lineAt(offset);
        position.setText(getString(R.string.fe_position, line + 1, offset - editor.startOf(line) + 1));
    }

    private void buttons() {
        enabled(R.id.btn_save_editor, dirty && canEdit() || !busy() && bound != null && bound.nbt && session.locked());
        enabled(R.id.fe_undo, canEdit() && session.history.canUndo());
        enabled(R.id.fe_redo, canEdit() && session.history.canRedo());
        enabled(R.id.fe_indent, canEdit());
        enabled(R.id.fe_outdent, canEdit());
    }

    private void enabled(int id, boolean enabled) {
        View view = findViewById(id);
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : .45f);
    }

    private void history(boolean forward) {
        if (!canEdit()) return;
        replaying = true;
        try {
            int cursor = session.history.apply(editor.getText(), forward);
            if (cursor >= 0) editor.setSelection(cursor);
        } finally {
            replaying = false;
            buttons();
        }
    }

    private void remember() {
        if (bound == null || busy()) return;
        session.draft = editor.getText().toString();
        session.start = Math.max(0, editor.getSelectionStart());
        session.end = Math.max(0, editor.getSelectionEnd());
        session.scrollY = editor.getScrollY();
    }

    @Override protected void onPause() {
        remember();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (editor != null) editor.removeCallbacks(highlight);
        super.onDestroy();
    }

    private void save(boolean exit) {
        if (!dirty || !canEdit()) return;
        remember();
        session.save(session.draft, exit);
    }

    private void back() {
        if (busy() && bound != null) return;
        if (session.searchOpen) { search.show(false); return; }
        if (!dirty) { finish(); return; }
        KodaSheet sheet = KodaSheet.create(this, getString(R.string.fe_discard_title, file.getName()));
        sheet.row(R.drawable.ic_tool_trash, getString(R.string.fe_discard), null, true, v -> {
            sheet.sheet.dismiss();
            finish();
        });
        sheet.primary(getString(R.string.acc_sheet_save), v -> { sheet.sheet.dismiss(); save(true); });
        sheet.secondary(getString(R.string.fe_continue), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    private void conflict() {
        KodaSheet sheet = KodaSheet.create(this, getString(R.string.fe_conflict),
                getString(R.string.fe_conflict_hint, file.getName()));
        sheet.row(R.drawable.ic_website_copy, getString(R.string.fe_copy), null, false, v -> copy());
        sheet.row(R.drawable.ic_tool_changes, getString(R.string.fe_reload), null, true, v -> {
            sheet.sheet.dismiss();
            session.load(file);
        });
        sheet.secondary(getString(R.string.fe_continue), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    private void tools() {
        KodaSheet sheet = KodaSheet.menu(this, getString(R.string.fe_tools), file.getName());
        option(sheet, R.drawable.ic_editor_line, R.string.fe_goto, this::goToLine);
        option(sheet, R.drawable.ic_website_copy, R.string.fe_copy, this::copy);
        if (!dirty) option(sheet, R.drawable.ic_tool_changes, R.string.fe_reload, () -> session.load(file));
        if (canEdit()) {
            option(sheet, R.drawable.ic_editor_replace, R.string.fe_replace, () -> search.show(true));
            option(sheet, R.drawable.ic_tool_duplicate, R.string.fe_duplicate, this::duplicate);
            String name = file.getName().toLowerCase(Locale.ROOT);
            if (name.endsWith(".json") || name.endsWith(".mcmeta") || name.endsWith(".mcmodel"))
                option(sheet, R.drawable.ic_editor_json, R.string.fe_format, this::format);
        }
        sheet.label(getString(R.string.fe_size));
        int size = App.getPrefs(this).getInt(SIZE, 14);
        sheet.addSlider(new String[]{"12", "14", "16", "18"}, (size - 12) / 2, i -> {
            App.getPrefs(this).edit().putInt(SIZE, SIZES[i]).apply();
            editor.setTextSize(SIZES[i]);
            editor.updateLines(editor.getText().toString());
        });
        sheet.showStyled();
    }

    private void option(KodaSheet sheet, int icon, int title, Runnable run) {
        sheet.row(icon, getString(title), null, false, v -> { sheet.sheet.dismiss(); run.run(); });
    }

    private void copy() {
        if (editor.length() > 200_000) { message(R.string.fe_copy_limit); return; }
        getSystemService(ClipboardManager.class).setPrimaryClip(
                ClipData.newPlainText(file.getName(), editor.getText().toString()));
        if (android.os.Build.VERSION.SDK_INT < 33) message(R.string.fe_copied);
    }

    private void goToLine() {
        if (bound == null) return;
        KodaSheet sheet = KodaSheet.create(this, getString(R.string.fe_goto));
        String range = getString(R.string.fe_range, editor.lineCount());
        EditText input = sheet.field("", range, true);
        sheet.add(input, 48);
        sheet.primary(getString(R.string.fe_go), v -> {
            int line;
            try { line = Integer.parseInt(input.getText().toString()); }
            catch (NumberFormatException ignored) { line = 0; }
            if (line < 1 || line > editor.lineCount()) { input.setError(range); return; }
            sheet.sheet.dismiss();
            int offset = editor.startOf(line - 1);
            editor.requestFocus();
            editor.setSelection(offset);
            editor.post(() -> editor.reveal(offset));
        });
        sheet.showStyled();
        input.requestFocus();
    }

    private void duplicate() {
        if (!canEdit()) return;
        int line = editor.lineAt(editor.getSelectionEnd());
        int from = editor.startOf(line);
        int to = line + 1 == editor.lineCount() ? editor.length() : editor.startOf(line + 1) - 1;
        String value = "\n" + editor.getText().subSequence(from, to);
        if (value.length() + editor.length() > EditorDocument.LIMIT) { message(R.string.fe_limit); return; }
        editor.getText().insert(to, value);
        editor.setSelection(to + value.length());
    }

    private void indent(boolean remove) {
        if (!canEdit()) return;
        int a = Math.min(editor.getSelectionStart(), editor.getSelectionEnd());
        int b = Math.max(editor.getSelectionStart(), editor.getSelectionEnd());
        int first = editor.lineAt(a), last = editor.lineAt(Math.max(a, b - 1));
        int from = editor.startOf(first);
        int to = last + 1 == editor.lineCount() ? editor.length() : editor.startOf(last + 1) - 1;
        String[] lines = editor.getText().subSequence(from, to).toString().split("\n", -1);
        int delta = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int spaces = line.startsWith("  ") ? 2 : line.startsWith(" ") || line.startsWith("\t") ? 1 : 0;
            lines[i] = remove ? line.substring(spaces) : "  " + line;
            if (i == 0) delta = lines[i].length() - line.length();
        }
        String result = String.join("\n", lines);
        if (editor.length() - (to - from) + result.length() > EditorDocument.LIMIT) {
            message(R.string.fe_limit);
            return;
        }
        editor.getText().replace(from, to, result);
        if (a == b) editor.setSelection(Math.max(from, a + delta));
        else editor.setSelection(from, from + result.length());
    }

    private void format() {
        if (!canEdit()) return;
        try {
            String formatted = EditorJson.format(editor.getText().toString());
            if (formatted.contentEquals(editor.getText())) message(R.string.fe_valid_json);
            else editor.getText().replace(0, editor.length(), formatted);
        } catch (EditorDocument.TooLarge e) {
            message(R.string.fe_limit);
        } catch (IOException | RuntimeException e) {
            message(R.string.fe_invalid_json);
        }
    }

    void message(int message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override public boolean onKeyShortcut(int keyCode, KeyEvent event) {
        if (!event.isCtrlPressed() || busy() || bound == null) return super.onKeyShortcut(keyCode, event);
        switch (keyCode) {
            case KeyEvent.KEYCODE_S: save(false); break;
            case KeyEvent.KEYCODE_H:
            case KeyEvent.KEYCODE_F: search.show(true); break;
            case KeyEvent.KEYCODE_G: goToLine(); break;
            case KeyEvent.KEYCODE_Z: history(event.isShiftPressed()); break;
            case KeyEvent.KEYCODE_Y: history(true); break;
            default: return super.onKeyShortcut(keyCode, event);
        }
        return true;
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        App.resetAfkTimer();
        return super.dispatchTouchEvent(ev);
    }

    // Match whole strings before comment markers, so "https://..." and colors in quotes survive.
    private static final Pattern TOKENS = Pattern.compile(
            "(?m)(^[ \\t]*+[\\w.-]++(?=[ \\t]*+[:=])|^\\[[^\\]\\n]++\\])"
            + "|(\"(?:[^\"\\\\\\r\\n]++|\\\\.)*+\"|'[^'\\r\\n]*+')"
            + "|(#[^\\n]*|//[^\\n]*|^;[^\\n]*)"
            + "|(\\b(?:true|false|null|yes|no|on|off)\\b)"
            + "|(-?\\b\\d++(?:\\.\\d++)?\\b)"
            + "|(\\b(?:WARN|ERROR|SEVERE|FATAL)\\b)");
    private static final int[] LIGHT = {0xFF005A87, 0xFF8B3812, 0xFF426727, 0xFF34349B, 0xFF335F26, 0xFFAE3029};
    private static final int[] DARK = {0xFF9CDCFE, 0xFFCE9178, 0xFF88B877, 0xFF71B6F0, 0xFFB5CEA8, 0xFFFF8787};

    static void syntaxHighlight(Spannable text, boolean light) {
        for (ForegroundColorSpan span : text.getSpans(0, text.length(), ForegroundColorSpan.class))
            text.removeSpan(span);
        if (text.length() > 200_000) return;
        int[] colors = light ? LIGHT : DARK;
        Matcher tokens = TOKENS.matcher(text.toString());
        int count = 0;
        while (count++ < 4000 && tokens.find()) {
            int group = 1;
            while (tokens.start(group) < 0) group++;
            int end = tokens.end();
            if (group == 2 && end < text.length() && text.charAt(end) == ':') group = 1;
            text.setSpan(new ForegroundColorSpan(colors[group - 1]), tokens.start(), end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}
