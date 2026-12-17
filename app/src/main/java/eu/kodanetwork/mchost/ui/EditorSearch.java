// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import eu.kodanetwork.mchost.R;

/** Literal search. Draw the matches in the editor without moving focus out of the search box. */
final class EditorSearch {
    private final FileEditorActivity host;
    private final EditorField editor;
    private final EditorSession session;
    private final EditText find, replace;
    private final View panel, matchCase;
    private final TextView count;
    private int[] hits = {};
    private int active = -1;
    private int length;
    private final Runnable refresh = this::refresh;

    EditorSearch(FileEditorActivity host, EditorField editor, EditorSession session) {
        this.host = host;
        this.editor = editor;
        this.session = session;
        panel = host.findViewById(R.id.fe_search_panel);
        find = host.findViewById(R.id.et_search);
        replace = host.findViewById(R.id.fe_replacement);
        matchCase = host.findViewById(R.id.fe_case);
        count = host.findViewById(R.id.tv_match_count);
        host.findViewById(R.id.fe_find).setOnClickListener(v -> show(!session.searchOpen));
        host.findViewById(R.id.fe_search_close).setOnClickListener(v -> show(false));
        host.findViewById(R.id.btn_search_next).setOnClickListener(v -> move(1));
        host.findViewById(R.id.btn_search_prev).setOnClickListener(v -> move(-1));
        host.findViewById(R.id.fe_replace).setOnClickListener(v -> replace(false));
        host.findViewById(R.id.fe_replace_all).setOnClickListener(v -> replace(true));
        matchCase.setOnClickListener(v -> {
            session.caseSensitive = !session.caseSensitive;
            refresh();
        });
        find.setOnEditorActionListener((v, action, event) -> { move(1); return true; });
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { schedule(); }
        });
        panel.setVisibility(session.searchOpen ? View.VISIBLE : View.GONE);
    }

    void ready(boolean readOnly) {
        for (int id : new int[]{R.id.fe_replacement, R.id.fe_replace, R.id.fe_replace_all})
            host.findViewById(id).setVisibility(readOnly ? View.GONE : View.VISIBLE);
        if (session.searchOpen) refresh();
    }

    void show(boolean open) {
        session.searchOpen = open;
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) {
            int a = editor.getSelectionStart(), b = editor.getSelectionEnd();
            if (a >= 0 && b > a && b - a <= 256) {
                String selection = editor.getText().subSequence(a, b).toString();
                if (!selection.contains("\n")) find.setText(selection);
            }
            find.requestFocus();
            find.selectAll();
            find.post(() -> {
                if (find.isFocused()) host.getSystemService(InputMethodManager.class).showSoftInput(find, 0);
                refresh();
            });
        } else {
            if (active >= 0 && hits[active] + length <= editor.length()) {
                editor.setSelection(hits[active], hits[active] + length);
            }
            editor.mark(new int[0], 0, -1);
            host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(find.getWindowToken(), 0);
        }
    }

    void schedule() {
        find.removeCallbacks(refresh);
        if (!session.searchOpen) return;
        active = -1;
        editor.mark(new int[0], 0, -1);
        find.postDelayed(refresh, 90);
    }

    private void refresh() {
        find.removeCallbacks(refresh);
        if (!session.searchOpen) return;
        String query = find.getText().toString();
        length = query.length();
        matchCase.setSelected(session.caseSensitive);
        matchCase.setAlpha(session.caseSensitive ? 1f : .6f);
        if (session.caseSensitive) {
            matchCase.setBackgroundResource(R.drawable.input_field);
            if (eu.kodanetwork.mchost.util.ThemeHelper.isLightMode(host))
                matchCase.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        host.getColor(R.color.card_inset_light)));
        } else matchCase.setBackground(null);
        int n = 0;
        int[] offsets = new int[16];
        if (length > 0) {
            // Keep offsets in the original UTF-16 string, even when case folding changes string length.
            int flags = Pattern.LITERAL | (session.caseSensitive ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            Matcher matcher = Pattern.compile(query, flags).matcher(editor.getText().toString());
            while (matcher.find()) {
                if (n == offsets.length) offsets = Arrays.copyOf(offsets, n * 2);
                offsets[n++] = matcher.start();
            }
        }
        hits = Arrays.copyOf(offsets, n);
        active = n > 0 ? 0 : -1;
        display(true);
    }

    private void display(boolean reveal) {
        count.setText(length == 0 ? "" : (active + 1) + "/" + hits.length);
        for (int id : new int[]{R.id.fe_replace, R.id.fe_replace_all, R.id.btn_search_prev, R.id.btn_search_next}) {
            View button = host.findViewById(id);
            button.setEnabled(active >= 0);
            button.setAlpha(active >= 0 ? 1 : .45f);
        }
        editor.mark(hits, length, active);
        if (reveal && active >= 0) editor.reveal(hits[active]);
    }

    void move(int direction) {
        if (active < 0) { refresh(); return; }
        active = (active + direction + hits.length) % hits.length;
        display(true);
    }

    private void replace(boolean all) {
        if (!host.canEdit()) return;
        if (active < 0) refresh();
        if (active < 0) return;
        String value = replace.getText().toString();
        int at = hits[active];
        long size = editor.length() + (long) (value.length() - length) * (all ? hits.length : 1);
        if (size > EditorDocument.LIMIT) { host.message(R.string.fe_limit); return; }
        if (all) {
            String text = editor.getText().toString();
            StringBuilder result = new StringBuilder((int) size);
            int start = 0;
            for (int offset : hits) {
                result.append(text, start, offset).append(value);
                start = offset + length;
            }
            result.append(text, start, text.length());
            editor.getText().replace(0, text.length(), result.toString());
        } else {
            editor.getText().replace(at, at + length, value);
        }
        refresh();
        if (!all && hits.length != 0) {
            int i = Arrays.binarySearch(hits, at + value.length());
            active = (i >= 0 ? i : -i - 1) % hits.length;
            display(true);
        }
    }
}
