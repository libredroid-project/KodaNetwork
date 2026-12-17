// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.ThemeHelper;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ServerFilesPanelTest {
    private ActivityController<AppCompatActivity> controller;
    private AppCompatActivity host;
    private ServerFilesPanel panel;
    private ServerFilesPanel.State state;
    private RecyclerView list;
    private File root;

    private void start(String mode, int layout) throws Exception {
        controller = Robolectric.buildActivity(AppCompatActivity.class).setup();
        host = controller.get();
        host.setTheme(R.style.Theme_KodaNetwork);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        var prefs = host.getSharedPreferences("file-panel-test", 0);
        field.set(null, prefs);
        prefs.edit().clear().putString("theme_mode", mode).putString("app_theme", "modern")
                .putBoolean("dev_material3_enabled", layout == R.layout.activity_server_detail_m3)
                .putString("m3_color_mode", "custom").commit();
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(host);
        host.setContentView(layout);
        host.findViewById(R.id.panel_files).setVisibility(View.VISIBLE);
        View dash = host.findViewById(R.id.panel_dash);
        if (dash != null) dash.setVisibility(View.GONE);
        root = new File(host.getFilesDir(), "fixture");
        assertTrue(root.mkdirs());
        assertTrue(new File(root, "world").mkdir());
        Files.write(root.toPath().resolve("world/level.dat"), new byte[]{1, 2});
        for (String file : new String[]{"server.properties", "Backup.zip", "config.json", ".frpc-config"})
            Files.write(root.toPath().resolve(file), new byte[]{1, 2, 3});
        ServerInstance server = new ServerInstance("fixture", "Willow", ServerInstance.Type.FORGE,
                "1.12.2", 1536, 25565, root.getAbsolutePath());
        panel = new ServerFilesPanel(host, server, file -> {}, (file, name) -> {}, dir -> {});
        state = new ViewModelProvider(host).get(ServerFilesPanel.State.class);
        list = host.findViewById(R.id.files_list);
        ThemeHelper.apply(host);
        panel.refresh();
        settle();
        assertEquals(4, list.getAdapter().getItemCount());
    }

    private void settle() throws Exception {
        for (int i = 0; i < 2; i++) {
            state.io.submit(() -> {}).get(3, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(380));
        }
    }

    private void capture(String name) throws Exception {
        settle();
        MainLayoutTest preview = new MainLayoutTest();
        preview.a = host;
        preview.save(host.findViewById(android.R.id.content), 390, 790, "files-" + name);
    }

    @After public void close() {
        if (controller != null) controller.pause().stop().destroy();
    }

    private View find(View view, String title) {
        if (view instanceof TextView text && title.contentEquals(text.getText())) {
            View button = view;
            while (!button.isClickable() && button.getParent() instanceof View parent) button = parent;
            if (button.hasOnClickListeners()) return button;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View got = find(group.getChildAt(i), title);
                if (got != null) return got;
            }
        }
        return null;
    }

    private void choose(int label) {
        var dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        View v = find(dialog.getWindow().getDecorView(), host.getString(label));
        assertNotNull(v);
        v.performClick();
    }

    private void click(int id) { host.findViewById(id).performClick(); }
    private View row(int i) { return list.findViewHolderForAdapterPosition(i).itemView; }

    @Test public void folderAndFileExportViaSheetAndDocumentPicker() throws Exception {
        start("light", R.layout.activity_server_detail);
        capture("light");
        row(0).performLongClick();
        settle();
        row(2).performClick();
        capture("selection");
        assertEquals(2, state.selected.size());
        click(R.id.files_actions);
        choose(R.string.ft_export_zip);
        Intent save = shadowOf(host).getNextStartedActivity();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, save.getAction());
        assertEquals("application/zip", save.getType());
        File result = new File(host.getFilesDir(), "exported.zip");
        panel.exportResult(Uri.fromFile(result));
        settle();
        try (ZipFile zip = new ZipFile(result)) {
            assertNotNull(zip.getEntry("world/level.dat"));
            assertNotNull(zip.getEntry("config.json"));
        }
        assertFalse(state.selecting);
    }

    @Test public void filterSelectionClipboardAndBack() throws Exception {
        start("dark", R.layout.activity_server_detail_terminal);
        capture("dark");
        click(R.id.files_find);
        ((EditText) host.findViewById(R.id.files_query)).setText("JSON");
        settle();
        assertEquals(1, list.getAdapter().getItemCount());
        click(R.id.files_select);
        click(R.id.files_all);
        assertEquals(1, state.selected.size());
        click(R.id.files_actions);
        choose(R.string.sd_action_copy);
        assertTrue(panel.back());
        settle();
        row(0).performClick();
        settle();
        assertEquals("world", state.dir.getName());
        click(R.id.files_paste);
        settle();
        assertTrue(new File(root, "world/config.json").exists());
        assertTrue(new File(root, "config.json").exists());
        assertTrue(panel.back());
        assertEquals(root, state.dir);
        assertFalse(panel.back());
    }

    @Test public void addArchiveAndExistingZipOpenCorrectWizard() throws Exception {
        start("light", R.layout.activity_server_detail_m3);
        capture("m3");
        click(R.id.btn_import_file);
        choose(R.string.ft_import_archive);
        Intent intent = shadowOf(host).getNextStartedActivity();
        assertTrue(intent.getBooleanExtra("extract", false));
        assertNull(intent.getStringExtra("archiveName"));
        row(1).performClick();
        assertEquals("Backup.zip", shadowOf(host).getNextStartedActivity().getStringExtra("archiveName"));
    }

    @Test public void tappingRarOpensInternalWizardInCurrentFolder() throws Exception {
        start("dark", R.layout.activity_server_detail);
        File folder = new File(root, "world");
        Files.write(folder.toPath().resolve("example.RAR"), new byte[]{1, 2, 3});
        row(0).performClick();
        settle();
        View archive = find(list, "example.RAR");
        assertNotNull(archive);
        archive.performClick();
        Intent intent = shadowOf(host).getNextStartedActivity();
        assertNotNull(intent);
        assertNotEquals(Intent.ACTION_VIEW, intent.getAction());
        assertEquals(ImportServerActivity.class.getName(), intent.getComponent().getClassName());
        assertTrue(intent.getBooleanExtra("extract", false));
        assertEquals("example.RAR", intent.getStringExtra("archiveName"));
        assertEquals(folder.getAbsolutePath(), intent.getStringExtra("targetDirectory"));
        assertNull(shadowOf(host).getNextStartedActivity());
    }

    private EditText field(View view) {
        if (view instanceof EditText edit) return edit;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText child = field(group.getChildAt(i));
                if (child != null) return child;
            }
        }
        return null;
    }

    @Test public void createRenameTrashAndRestoreUsingSheets() throws Exception {
        start("light", R.layout.activity_server_detail);
        click(R.id.btn_import_file);
        choose(R.string.sd_files_new_folder);
        var dialog = ShadowDialog.getLatestDialog();
        EditText name = field(dialog.getWindow().getDecorView());
        name.setText("../outside");
        choose(R.string.sd_files_create);
        assertTrue(dialog.isShowing());
        assertNotNull(name.getError());
        name.setText("Maps");
        choose(R.string.sd_files_create);
        settle();
        assertTrue(new File(root, "Maps").isDirectory());
        row(0).findViewById(R.id.files_more).performClick();
        choose(R.string.sd_dialog_rename);
        name = field(ShadowDialog.getLatestDialog().getWindow().getDecorView());
        assertEquals("Maps", name.getText().toString());
        name.setText("Islands");
        choose(R.string.sd_dialog_rename);
        settle();
        assertFalse(new File(root, "Maps").exists());
        assertTrue(new File(root, "Islands").isDirectory());
        row(0).performLongClick();
        settle();
        row(1).performClick();
        click(R.id.files_actions);
        choose(R.string.ft_trash);
        choose(R.string.ft_trash);
        settle();
        assertFalse(new File(root, "Islands").exists());
        assertFalse(new File(root, "world").exists());
        click(R.id.btn_files_trash);
        settle();
        choose(R.string.trash_restore_all);
        settle();
        assertTrue(new File(root, "Islands").isDirectory());
        assertTrue(new File(root, "world/level.dat").isFile());
    }
}
