// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.Dialog;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FileEditorTest {
    private ActivityController<FileEditorActivity> controller;
    private FileEditorActivity host;
    private EditorField editor;
    private EditorSession session;
    private File file;
    private static final String CONFIG = "# Server settings\nserver-name: Willow SMP\nmax-players: 24\n"
            + "online-mode: true\nworlds:\n  - name: willow\n    seed: 55188\n"
            + "    spawn-monsters: false\n  - name: nether\n    seed: 3388\n"
            + "    spawn-monsters: true\nmessage: \"Welcome to the server\"\n";

    private void start(String name, String content, String mode, boolean m3) throws Exception {
        start(name, content.getBytes(StandardCharsets.UTF_8), mode, m3);
    }

    private void start(String name, byte[] bytes, String mode, boolean m3) throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        var prefs = app.getSharedPreferences("editor-test", 0);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null, prefs);
        prefs.edit().clear().putString("theme_mode", mode).putBoolean("dev_material3_enabled", m3)
                .putString("m3_color_mode", "custom").commit();
        file = new File(app.getFilesDir(), name);
        Files.write(file.toPath(), bytes);
        controller = Robolectric.buildActivity(FileEditorActivity.class,
                new Intent(app, FileEditorActivity.class).putExtra("path", file.getAbsolutePath())).setup();
        bind();
    }

    private void bind() throws Exception {
        host = controller.get();
        editor = host.findViewById(R.id.et_editor);
        session = new ViewModelProvider(host).get(EditorSession.class);
        settle();
        assertFalse(host.isFinishing());
        assertNotNull(session.document);
    }

    @After public void close() {
        if (controller != null) controller.pause().stop().destroy();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 300 && Boolean.TRUE.equals(session.busy.getValue()); i++) {
            Thread.sleep(5);
            shadowOf(Looper.getMainLooper()).idle();
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(610));
        assertEquals(false, session.busy.getValue());
    }

    private void click(int id) { host.findViewById(id).performClick(); }
    private void type(int id, String text) { ((EditText) host.findViewById(id)).setText(text); }
    private String text(int id) { return ((TextView) host.findViewById(id)).getText().toString(); }

    private void capture(String name) throws Exception {
        settle();
        MainLayoutTest preview = new MainLayoutTest();
        preview.a = host;
        preview.save(host.findViewById(android.R.id.content), 390, 790, "editor-" + name);
    }

    private View find(View view, String title) {
        if (view instanceof TextView text && title.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View got = find(group.getChildAt(i), title);
                if (got != null) return got;
            }
        }
        return null;
    }

    private void choose(int label) {
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        View v = find(dialog.getWindow().getDecorView(), host.getString(label));
        assertNotNull(v);
        while (!v.isClickable()) v = (View) v.getParent();
        v.performClick();
    }

    @Test public void searchReplaceHistoryAndSaveInLightMode() throws Exception {
        start("config.yml", CONFIG, "light", false);
        assertEquals(CONFIG, text(R.id.et_editor));
        assertFalse(host.findViewById(R.id.btn_save_editor).isEnabled());
        capture("light");
        click(R.id.fe_find);
        type(R.id.et_search, "willow");
        settle();
        assertEquals("1/2", text(R.id.tv_match_count));
        click(R.id.btn_search_prev);
        assertEquals("2/2", text(R.id.tv_match_count));
        click(R.id.fe_case);
        assertEquals("1/1", text(R.id.tv_match_count));
        click(R.id.fe_case);
        type(R.id.fe_replacement, "Forest");
        capture("search");
        click(R.id.fe_replace_all);
        String replaced = CONFIG.replace("Willow", "Forest").replace("willow", "Forest");
        assertEquals(replaced, text(R.id.et_editor));
        click(R.id.fe_search_close);
        click(R.id.fe_undo);
        assertEquals(CONFIG, text(R.id.et_editor));
        click(R.id.fe_redo);
        assertEquals(replaced, text(R.id.et_editor));
        click(R.id.btn_save_editor);
        settle();
        assertFalse(host.isFinishing());
        assertFalse(host.findViewById(R.id.btn_save_editor).isEnabled());
        assertEquals(replaced, new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void rotateWhileDirtyThenDiscardOrCancel() throws Exception {
        start("config.yaml", CONFIG, "dark", false);
        editor.setSelection(0, CONFIG.indexOf("max-players"));
        click(R.id.fe_indent);
        assertTrue(text(R.id.et_editor).startsWith("  # Server settings\n  server-name"));
        capture("dark");
        String draft = text(R.id.et_editor);
        controller.recreate();
        bind();
        assertEquals(draft, text(R.id.et_editor));
        click(R.id.fe_undo);
        assertEquals(CONFIG, text(R.id.et_editor));
        click(R.id.fe_redo);
        click(R.id.btn_back_editor);
        choose(R.string.fe_continue);
        assertFalse(host.isFinishing());
        click(R.id.btn_back_editor);
        choose(R.string.fe_discard);
        assertTrue(host.isFinishing());
        assertEquals(CONFIG, new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void materialEditorFormatsAndHandlesConflicts() throws Exception {
        String input = "{\"users\":[\"Alex\", \"Steve\"],\"enabled\":true}";
        start("whitelist.json", input, "light", true);
        click(R.id.fe_tools);
        choose(R.string.fe_format);
        assertEquals(EditorJson.format(input), text(R.id.et_editor));
        capture("material");
        Files.write(file.toPath(), "[]".getBytes(StandardCharsets.UTF_8));
        click(R.id.btn_save_editor);
        settle();
        assertEquals(EditorJson.format(input), text(R.id.et_editor));
        choose(R.string.fe_reload);
        settle();
        assertEquals("[]", text(R.id.et_editor));
        assertFalse(session.history.canUndo());
    }

    @Test public void archivedLogCanBeSearchedButNotEditedOrOverwritten() throws Exception {
        File archive = new File(RuntimeEnvironment.getApplication().getFilesDir(), "temp.log.gz");
        try (var out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(archive.toPath()))) {
            out.write("WARN: test\nServer ready".getBytes(StandardCharsets.UTF_8));
        }
        byte[] source = Files.readAllBytes(archive.toPath());
        start("2026-02-01.log.gz", source, "light", false);
        assertEquals("WARN: test\nServer ready", text(R.id.et_editor));
        assertNull(editor.getKeyListener());
        assertEquals(View.GONE, host.findViewById(R.id.btn_save_editor).getVisibility());
        click(R.id.fe_find);
        type(R.id.et_search, "ready");
        settle();
        assertEquals("1/1", text(R.id.tv_match_count));
        assertEquals(View.GONE, host.findViewById(R.id.fe_replace).getVisibility());
        assertArrayEquals(source, Files.readAllBytes(file.toPath()));
    }

    @Test public void managedPortIsRestoredAndNewValueIsVisibleWhileEditing() throws Exception {
        start("server.properties", "server-port=25577\nmotd=one", "dark", false);
        editor.getText().replace(0, editor.length(), "server-port=8000\nmotd=two");
        click(R.id.btn_save_editor);
        settle();
        assertEquals("server-port=25577\nmotd=two", text(R.id.et_editor));
        assertEquals(text(R.id.et_editor), new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        assertFalse(host.findViewById(R.id.btn_save_editor).isEnabled());
    }

    @Test public void literalReplaceAndWrappedLines() throws Exception {
        start("settings.toml", "long = \"" + "ab".repeat(90) + "\"\nsecond = \"$3$3\"\n", "dark", false);
        capture("wrapped");
        assertEquals(3, editor.lineCount());
        assertTrue(editor.getLineCount() > editor.lineCount());
        click(R.id.fe_find);
        type(R.id.et_search, "$3");
        type(R.id.fe_replacement, "$5");
        settle();
        click(R.id.fe_replace);
        assertTrue(text(R.id.et_editor).contains("$5$3"));
        click(R.id.fe_replace);
        assertTrue(text(R.id.et_editor).contains("$5$5"));
    }

    @Test public void nbtEditingRequiresWarningAndMakesBackup() throws Exception {
        byte[] source = {10, 0, 0, 1, 0, 2, 'H', 'P', 10, 0};
        start("level.dat", source, "light", false);
        assertNull(editor.getKeyListener());
        assertTrue(session.locked());
        click(R.id.btn_save_editor);
        choose(R.string.sd_action_cancel);
        assertTrue(session.locked());
        click(R.id.btn_save_editor);
        choose(R.string.fe_nbt_accept);
        assertFalse(session.locked());
        assertNotNull(editor.getKeyListener());
        assertFalse(session.history.canUndo());
        assertTrue(text(R.id.et_editor).contains("10"));
        int value = text(R.id.et_editor).indexOf("10");
        editor.getText().replace(value, value + 2, "17");
        click(R.id.btn_save_editor);
        settle();
        assertNotNull(session.document.backupName);
        assertArrayEquals(source, Files.readAllBytes(file.toPath().resolveSibling(session.document.backupName)));
        assertEquals(17, Files.readAllBytes(file.toPath())[8]);
        capture("nbt");
    }

    private void touch(long time, int delay, int type, float y) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(time, time + delay, type, 180f, y, 0);
        editor.onTouchEvent(event);
        event.recycle();
    }

    @Test public void flingContinuesAfterReleaseAndStopsAtNextTouch() throws Exception {
        start("latest.log", CONFIG.repeat(60), "dark", false);
        editor.scrollTo(0, 0);
        long now = android.os.SystemClock.uptimeMillis();
        touch(now, 0, android.view.MotionEvent.ACTION_DOWN, 480);
        for (int i = 1; i <= 6; i++)
            touch(now, i * 12, android.view.MotionEvent.ACTION_MOVE, 480 - i * 40);
        touch(now, 84, android.view.MotionEvent.ACTION_UP, 200);
        int released = editor.getScrollY();
        assertTrue("Dragged " + released, released > 0);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(70));
        editor.computeScroll();
        int after = editor.getScrollY();
        assertTrue("Released " + released + ", after " + after, after > released);
        touch(now + 170, 0, android.view.MotionEvent.ACTION_DOWN, 155);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60));
        editor.computeScroll();
        assertEquals(after, editor.getScrollY());
        touch(now + 170, 80, android.view.MotionEvent.ACTION_CANCEL, 155);
    }
}
