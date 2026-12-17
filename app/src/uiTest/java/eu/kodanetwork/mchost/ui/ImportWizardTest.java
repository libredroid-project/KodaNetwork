// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.core.graphics.ColorUtils;
import androidx.lifecycle.ViewModelProvider;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowContentResolver;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.util.ServerImportFiles;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ImportWizardTest {
    private static final String FORGE = "forge-1.12.2-14.23.5.2860-universal.jar";
    private Application app;
    private SharedPreferences prefs;
    private ActivityController<ImportServerActivity> controller;
    private ImportServerActivity host;
    private ImportSession session;
    private File zip;

    @Before public void setup() throws Exception {
        app = RuntimeEnvironment.getApplication();
        var instance = ServerRepo.class.getDeclaredField("inst");
        instance.setAccessible(true);
        instance.set(null, null);
        prefs = app.getSharedPreferences("import-test", 0);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null, prefs);
        prefs.edit().clear().putString("theme_mode", "dark").putString("app_uuid", "fixture").commit();
        zip = new File(app.getFilesDir(), "Forest.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
            entry(out, "minecraft_server.1.12.2.jar", "vanilla");
            entry(out, "maven/net/minecraftforge/forge/1.12.2-14.23.5.2860/" + FORGE, "forge");
            entry(out, "world/level.dat", "world");
            entry(out, "mods/example.jar", "mod");
            entry(out, "server.properties", "max-players=18\nmotd=Test server\n");
            entry(out, "eula.txt", "eula=true");
        }
    }

    private static String readText(java.nio.file.Path path) throws IOException {
        return new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void writeText(java.nio.file.Path path, String value) throws IOException {
        Files.write(path, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void entry(ZipOutputStream out, String name, String data) throws IOException {
        out.putNextEntry(new ZipEntry("backup/" + name));
        out.write(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.closeEntry();
    }

    @After public void close() {
        if (controller != null) controller.pause().stop().destroy();
    }

    private void start(Intent intent) {
        controller = Robolectric.buildActivity(ImportServerActivity.class, intent).setup();
        host = controller.get();
        session = new ViewModelProvider(host).get(ImportSession.class);
        assertFalse(host.isFinishing());
    }

    private void settle() throws Exception {
        for (int i = 0; session.busy() && i < 300; i++) {
            Thread.sleep(5);
            shadowOf(Looper.getMainLooper()).idle();
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(610));
        assertFalse(session.busy());
    }

    private void read() throws Exception {
        session.read(List.of(Uri.fromFile(zip)), false);
        settle();
        assertEquals(ImportSession.State.READY, session.state.getValue());
    }

    private void save(String name) throws Exception {
        settle();
        MainLayoutTest images = new MainLayoutTest();
        images.a = host;
        images.save(host.findViewById(android.R.id.content), 390, 810, "import-" + name);
    }

    private void next() { host.findViewById(R.id.btn_import_screen_save).performClick(); }

    @Test public void mixedForgeBackupPreservesDraftAndRequiresConfirmation() throws Exception {
        start(new Intent(app, ImportServerActivity.class));
        next();
        assertEquals(0, session.page);
        assertEquals(View.VISIBLE, host.findViewById(R.id.iw_error).getVisibility());
        read();
        assertEquals("Forest", session.name);
        assertEquals(ServerInstance.Type.FORGE, session.type);
        assertEquals("1.12.2", session.version);
        assertEquals(FORGE, session.launcher);
        assertFalse(session.compatible("minecraft_server.1.12.2.jar"));
        assertEquals(1, session.source.inspection.modCount);
        assertEquals(1, session.source.inspection.worldFolders.size());
        save("source");
        next();
        save("settings");
        assertEquals(34, host.findViewById(R.id.iw_ram).getHeight());
        assertEquals(34, host.findViewById(R.id.iw_domain).getHeight());
        EditText name = host.findViewById(R.id.iw_name);
        name.setText("");
        next();
        assertEquals(1, session.page);
        name.setText("Another");
        next();
        assertEquals(2, session.page);
        save("review");
        controller.recreate();
        host = controller.get();
        assertSame(session, new ViewModelProvider(host).get(ImportSession.class));
        host.getOnBackPressedDispatcher().onBackPressed();
        assertEquals(1, session.page);
        assertEquals("Another", ((EditText) host.findViewById(R.id.iw_name)).getText().toString());
        assertEquals(FORGE, session.launcher);
        assertTrue(ServerRepo.get(app).all().isEmpty());
    }

    @Test public void recoveryWritesOnlyAfterReviewAndUsesSelectedLoader() throws Exception {
        prefs.edit().putString("theme_mode", "light").commit();
        JSONObject row = new JSONObject().put("host", "synthetic").put("id", "fixture");
        ServerInstance s = ServerCreation.recoveryTarget(app, row);
        assertSame(s, ServerCreation.recoveryTarget(app, row));
        start(new Intent(app, ImportServerActivity.class).putExtra("serverId", s.getId())
                .putExtra("makeAvailable", true));
        read();
        next();
        save("recovery-light");
        next();
        File dir = new File(s.getServerDir());
        assertFalse(new File(dir, "server.properties").exists());
        assertEquals(ServerInstance.State.HIBERNATED, s.state);
        next();
        settle();
        assertEquals(ImportSession.State.DONE, session.state.getValue());
        assertEquals(ServerInstance.State.OFFLINE, s.state);
        assertFalse(s.hasFileWork());
        assertEquals(ServerInstance.Type.FORGE, s.getType());
        assertFalse(s.isAutoSetup());
        assertTrue(ServerInstance.fromJson(s.toJson()).isImportTypeConfirmed());
        assertEquals("1.12.2", s.getVersion());
        assertEquals(FORGE, s.getLauncherJar());
        assertEquals("forge", readText(new File(dir, FORGE).toPath()));
        assertEquals(18, s.getMaxPlayers());
        assertEquals("Test server", s.getMotd());
        assertTrue(zip.isFile());
    }

    @Test public void mergingBackupRequiresConsentAndKeepsUnrelatedFiles() throws Exception {
        File dir = Files.createTempDirectory(app.getFilesDir().toPath(), "existing").toFile();
        File original = new File(dir, "server.properties");
        writeText(original.toPath(), "previous");
        writeText(new File(dir, "keep").toPath(), "keep");
        try (ServerImportFiles draft = ServerImportFiles.read(app, Uri.fromFile(zip), true)) {
            assertThrows(IOException.class, () -> draft.install(dir, false));
            assertEquals("previous", readText(original.toPath()));
            draft.install(dir, true);
            assertTrue(readText(original.toPath()).contains("max-players=18"));
            assertEquals("keep", readText(new File(dir, "keep").toPath()));
        }
    }

    @Test public void fileManagerKeepsArchiveAndSkipsExistingUntilOverridden() throws Exception {
        File target = Files.createTempDirectory(app.getFilesDir().toPath(), "files").toFile();
        File copy = new File(target, zip.getName());
        writeText(copy.toPath(), "original");
        File extra = new File(app.getFilesDir(), "extra.txt");
        writeText(extra.toPath(), "extra");
        try (ServerImportFiles files = ServerImportFiles.documents(app,
                List.of(Uri.fromFile(zip), Uri.fromFile(extra)), false)) {
            assertEquals(1, files.conflicts(target));
            assertEquals(1, files.installSelection(target, false));
            assertEquals("original", readText(copy.toPath()));
            assertEquals(2, files.installSelection(target, true));
            assertArrayEquals(Files.readAllBytes(zip.toPath()), Files.readAllBytes(copy.toPath()));
            assertFalse(new File(target, "backup").exists());
        }
        assertThrows(IOException.class, () -> ServerImportFiles.child(target, "../escape"));
    }

    @Test public void folderProviderPreservesFolderInFileModeAndInspectsServerContents() throws Exception {
        File props = new File(app.getFilesDir(), "fabric-server-launcher.properties");
        writeText(props.toPath(), "serverJar=wrapped.jar");
        String authority = "test.koda.files";
        ContentProvider provider = new ContentProvider() {
            @Override public boolean onCreate() { return true; }
            @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
                MatrixCursor result = new MatrixCursor(columns);
                if (columns.length == 1) result.addRow(new Object[]{"Tree"});
                else {
                    result.addRow(new Object[]{"1", props.getName(), "text/plain"});
                    result.addRow(new Object[]{"2", "wrapped.jar", "application/java-archive"});
                    result.addRow(new Object[]{"3", "fabric-server-launch.jar", "application/java-archive"});
                }
                return result;
            }
            @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
                return ParcelFileDescriptor.open(props, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            @Override public String getType(Uri uri) { return null; }
            @Override public Uri insert(Uri uri, ContentValues vals) { return null; }
            @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
            @Override public int update(Uri uri, ContentValues vals, String selection, String[] args) { return 0; }
        };
        android.content.pm.ProviderInfo info = new android.content.pm.ProviderInfo();
        info.authority = authority;
        provider.attachInfo(app, info);
        ShadowContentResolver.registerProviderInternal(authority, provider);
        Uri tree = DocumentsContract.buildTreeDocumentUri(authority, "root");
        try (ServerImportFiles draft = ServerImportFiles.read(app, tree, false)) {
            assertEquals(ServerInstance.Type.FABRIC, draft.inspection.detectedType);
            assertEquals("fabric-server-launch.jar", draft.inspection.best().name);
            assertEquals(1, draft.inspection.candidates.size());
        }
        try (ServerImportFiles files = ServerImportFiles.documents(app, List.of(tree), true)) {
            assertTrue(new File(files.root, "Tree/wrapped.jar").isFile());
            assertEquals(3, files.count);
        }
    }

    @Test public void zipPickerRejectsJarContainersButAcceptsUppercaseZip() throws Exception {
        start(new Intent(app, ImportServerActivity.class));
        File jar = new File(app.getFilesDir(), "server.jar");
        Files.copy(zip.toPath(), jar.toPath());
        session.read(List.of(Uri.fromFile(jar)), false);
        settle();
        assertEquals(R.string.iw_zip_required, session.error);
        assertNull(session.source);
        File backup = new File(app.getFilesDir(), "backup.ZIP");
        Files.move(jar.toPath(), backup.toPath());
        session.read(List.of(Uri.fromFile(backup)), false);
        settle();
        assertEquals(ImportSession.State.READY, session.state.getValue());
    }

    @Test public void invalidArchiveCanBeReplacedAndLeavesNoServer() throws Exception {
        start(new Intent(app, ImportServerActivity.class));
        File invalid = new File(app.getFilesDir(), "invalid.zip");
        writeText(invalid.toPath(), "invalid");
        session.read(List.of(Uri.fromFile(invalid)), false);
        settle();
        assertEquals(ImportSession.State.EMPTY, session.state.getValue());
        assertEquals(R.string.ft_archive_error, session.error);
        read();
        assertEquals(0, session.error);
        assertTrue(ServerRepo.get(app).all().isEmpty());
    }

    @Test public void brokenOrUnsafeBackupNeverReachesReview() throws Exception {
        byte[] bytes = Files.readAllBytes(zip.toPath());
        File broken = new File(app.getFilesDir(), "incomplete.zip");
        Files.write(broken.toPath(), java.util.Arrays.copyOf(bytes, bytes.length - 32));
        assertThrows(IOException.class, () -> ServerImportFiles.read(app, Uri.fromFile(broken), true));
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(broken.toPath()))) {
            entry(out, "server.properties", "motd=untrusted");
            entry(out, "../../outside.txt", "escape");
        }
        assertThrows(IOException.class, () -> ServerImportFiles.read(app, Uri.fromFile(broken), true));
        assertTrue(ServerRepo.get(app).all().isEmpty());
    }

    @Test public void conflictingFilesRequireExplicitChoiceAndFinalConfirmation() throws Exception {
        ServerInstance s = ServerCreation.recoveryTarget(app,
                new JSONObject().put("host", "local").put("id", "files"));
        File dir = new File(s.getServerDir());
        assertTrue(dir.mkdirs());
        File existing = new File(dir, zip.getName());
        writeText(existing.toPath(), "old");
        start(new Intent(app, ImportServerActivity.class).putExtra("serverId", s.getId())
                .putExtra("targetDirectory", dir.getAbsolutePath()));
        Intent picker = shadowOf(host).getNextStartedActivity();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.getAction());
        assertEquals("*/*", picker.getType());
        assertTrue(picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        read();
        assertEquals(1, session.conflicts);
        next();
        assertFalse(session.valid());
        next();
        assertEquals(1, session.page);
        host.findViewById(R.id.iw_toggle).performClick();
        assertTrue(session.valid());
        next();
        save("file-review");
        next();
        assertEquals(PraetorWarningActivity.class.getName(),
                shadowOf(host).getNextStartedActivity().getComponent().getClassName());
        assertEquals("old", readText(existing.toPath()));
        assertEquals(ImportSession.State.READY, session.state.getValue());
    }

    @Test public void skinsRetainFilledFieldsAndSliderDimensions() throws Exception {
        for (String skin : new String[]{"dev_material3_enabled", "dev_mono_skin_enabled",
                "dev_apple_skin_enabled", "dev_notion_skin_enabled", "dev_sleek_enabled"}) {
            prefs.edit().putBoolean(skin, true).putString("m3_color_mode", "custom").commit();
            start(new Intent(app, ImportServerActivity.class));
            read();
            next();
            save(skin);
            assertEquals(34, host.findViewById(R.id.iw_domain).getHeight());
            assertEquals(34, host.findViewById(R.id.iw_ram).getHeight());
            EditText name = host.findViewById(R.id.iw_name);
            assertTrue(name.requestFocus());
            assertNotNull(name.getBackground());
            next();
            assertEquals(2, session.page);
            close();
            controller = null;
            prefs.edit().remove(skin).commit();
        }
    }

    @Implements(value = eu.kodanetwork.mchost.util.DomainStates.class, isInAndroidSdk = false)
    public static class Domains {
        @Implementation public static String modeOf(android.content.Context ctx, String domain) {
            return "active";
        }
    }

    @Implements(value = eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient.class, isInAndroidSdk = false)
    public static class Reservations {
        @Implementation public void __constructor__(android.content.Context context) {}
        @Implementation public boolean checkServerName(String token, String name, String domain) {
            return "forest".equals(name);
        }
        @Implementation public int allocatePort(String token, String name, String type) {
            return 32001;
        }
    }

    @Implements(value = ServerCreation.class, isInAndroidSdk = false)
    public static class Publication {
        @Implementation public static void publish(android.content.Context context, ServerInstance server) {
            ServerRepo.get(context).add(server);
        }
    }

    @Test
    @Config(shadows = {Domains.class, Reservations.class, Publication.class})
    public void takenAddressCanBeFixedWithoutReselectingTheBackup() throws Exception {
        start(new Intent(app, ImportServerActivity.class));
        read();
        next();
        next();
        session.install();
        settle();
        assertEquals(ImportSession.State.READY, session.state.getValue());
        assertEquals(R.string.iw_taken, session.error);
        assertTrue(ServerRepo.get(app).all().isEmpty());
        host.findViewById(R.id.iw_previous).performClick();
        ((EditText)host.findViewById(R.id.iw_name)).setText("Maple");
        ((android.view.ViewGroup)host.findViewById(R.id.iw_domain)).getChildAt(1).performClick();
        next();
        session.install();
        settle();
        assertEquals(ImportSession.State.DONE, session.state.getValue());
        ServerInstance s = ServerRepo.get(app).byId(session.resultId);
        assertEquals("maple.kodaserv.eu", s.getJoinAddress());
        assertEquals(32001, s.getPort());
        assertEquals(ServerInstance.Type.FORGE, s.getType());
        assertFalse(s.isAutoSetup());
        assertFalse(s.isRunning());
        assertTrue(new File(s.getServerDir(), "world/level.dat").isFile());
        Intent detail = shadowOf(host).getNextStartedActivity();
        assertEquals(ServerDetailActivity.class.getName(), detail.getComponent().getClassName());
        assertEquals(s.getId(), detail.getStringExtra("id"));
        assertFalse(detail.hasExtra("auto_start_server"));
    }

    @Test public void fileImportWithoutConflictsGoesStraightToReview() throws Exception {
        ServerInstance s = ServerCreation.recoveryTarget(app,
                new JSONObject().put("host", "local").put("id", "files"));
        File dir = new File(s.getServerDir());
        assertTrue(dir.mkdirs());
        start(new Intent(app, ImportServerActivity.class).putExtra("serverId", s.getId())
                .putExtra("targetDirectory", dir.getAbsolutePath()));
        read();
        assertEquals(0, session.conflicts);
        assertEquals(View.GONE, host.findViewById(R.id.iw_tab_setup).getVisibility());
        next();
        assertEquals(2, session.page);
        host.getOnBackPressedDispatcher().onBackPressed();
        assertEquals(0, session.page);
        assertFalse(new File(dir, zip.getName()).exists());
        next();
        next();
        settle();
        assertEquals(ImportSession.State.DONE, session.state.getValue());
        assertArrayEquals(Files.readAllBytes(zip.toPath()), Files.readAllBytes(new File(dir, zip.getName()).toPath()));
    }

    @Test public void explicitChoiceOverridesMixedBackupAndBusyServerRejectsRestore() throws Exception {
        ServerInstance s = ServerCreation.recoveryTarget(app,
                new JSONObject().put("host", "fixture").put("id", "manual"));
        start(new Intent(app, ImportServerActivity.class).putExtra("serverId", s.getId()));
        read();
        next();
        session.selectType(ServerInstance.Type.VANILLA);
        assertEquals("minecraft_server.1.12.2.jar", session.launcher);
        assertFalse(session.compatible(FORGE));
        next();
        s.state = ServerInstance.State.ONLINE;
        next();
        assertEquals(ImportSession.State.READY, session.state.getValue());
        assertEquals(R.string.tool_stop_first, session.error);
        assertFalse(new File(s.getServerDir(), "world").exists());
        s.state = ServerInstance.State.HIBERNATED;
        next();
        settle();
        assertEquals(ImportSession.State.DONE, session.state.getValue());
        ServerInstance reloaded = ServerInstance.fromJson(s.toJson());
        assertTrue(reloaded.isImportTypeConfirmed());
        assertEquals(ServerInstance.Type.VANILLA, reloaded.getType());
        assertEquals("minecraft_server.1.12.2.jar", reloaded.getLauncherJar());
        assertEquals(ServerInstance.State.HIBERNATED, reloaded.state);
    }

    // A shared GradientDrawable can report its sibling's color while still drawing the old fill.
    private int renderedSurface(View view) {
        Bitmap image = Bitmap.createBitmap(
                view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(image));
        return image.getPixel(view.getWidth() - 12, view.getHeight() / 2);
    }

    @Test public void lightImportStaysReadableAcrossDesigns() throws Exception {
        for (String design : List.of("dev_mono_skin_enabled", "dev_apple_skin_enabled",
                "dev_notion_skin_enabled", "dev_sleek_enabled", "dev_material3_enabled")) {
            prefs.edit().putString("theme_mode", "light").putString("m3_color_mode", "custom")
                    .putBoolean(design, true).commit();
            start(new Intent(app, ImportServerActivity.class));
            save("light-" + design);
            for (int id : new int[]{R.id.iw_folder, R.id.iw_zip, R.id.iw_rar}) {
                TextView source = host.findViewById(id);
                int surface = renderedSurface(source);
                assertTrue(design + " source " + Integer.toHexString(surface),
                        ColorUtils.calculateLuminance(surface) > .5);
                assertTrue(design + " source label",
                        ColorUtils.calculateContrast(source.getCurrentTextColor(), surface) >= 4.5);
            }
            read();
            next();
            save("light-options-" + design);
            for (int id : new int[]{R.id.iw_identity, R.id.iw_config}) {
                int surface = renderedSurface(host.findViewById(id));
                assertTrue(design + " options " + Integer.toHexString(surface),
                        ColorUtils.calculateLuminance(surface) > .5);
            }
            next();
            save("light-review-" + design);
            assertEquals(2, session.page);
            assertTrue(design + " review",
                    ColorUtils.calculateLuminance(renderedSurface(host.findViewById(R.id.iw_summary_card))) > .5);
            close();
            controller = null;
            prefs.edit().remove(design).commit();
        }
    }

    @Test public void lightImportHasReadableSourcesAndSettingsBeforeAnyTimer() throws Exception {
        prefs.edit().putString("theme_mode", "light").commit();
        start(new Intent(app, ImportServerActivity.class));
        for (int id : new int[]{R.id.iw_folder, R.id.iw_zip, R.id.iw_rar}) {
            TextView source = host.findViewById(id);
            int background = LightLayoutTest.surface(source, Color.BLACK);
            assertEquals(Color.WHITE, background);
            assertTrue(ColorUtils.calculateContrast(source.getCurrentTextColor(), background) >= 4.5);
            assertEquals(0f, source.getLetterSpacing(), .001f);
        }
        save("light-empty");
        host.findViewById(R.id.iw_folder).performClick();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, shadowOf(host).getNextStartedActivity().getAction());
        host.findViewById(R.id.iw_zip).performClick();
        Intent picker = shadowOf(host).getNextStartedActivity();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.getAction());
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE));
        assertEquals("application/zip", picker.getType());
        assertArrayEquals(new String[]{"application/zip", "application/x-zip-compressed", "application/x-zip"},
                picker.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
        host.findViewById(R.id.iw_rar).performClick();
        Intent rar = shadowOf(host).getNextStartedActivity();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, rar.getAction());
        assertEquals("application/vnd.rar", rar.getType());
        assertArrayEquals(new String[]{"application/vnd.rar", "application/x-rar-compressed", "application/x-rar"},
                rar.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
        read();
        next();
        save("light-options");
        assertEquals(Color.WHITE, LightLayoutTest.surface(
                host.findViewById(R.id.iw_identity), Color.BLACK));
        host.findViewById(R.id.row_import_type).performClick();
        android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        assertEquals(Color.WHITE, LightLayoutTest.surface(
                dialog.findViewById(R.id.tool_sheet), Color.BLACK));
        dialog.dismiss();
        next();
        save("light-review");
        assertEquals(2, session.page);
    }

    @Test public void unpackHereKeepsWrapperAndWaitsForFinalTap() throws Exception {
        ServerInstance s = ServerCreation.recoveryTarget(app,
                new JSONObject().put("host", "local").put("id", "extract"));
        File dir = new File(s.getServerDir());
        assertTrue(dir.mkdirs());
        File archive = new File(dir, "Local.ZIP");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(archive.toPath()))) {
            entry(out, "Backup\\world\\level.dat", "level");
            entry(out, "Backup/config.json", "{}");
        }
        start(new Intent(app, ImportServerActivity.class).putExtra("serverId", s.getId())
                .putExtra("targetDirectory", dir.getPath()).putExtra("extract", true)
                .putExtra("archiveName", archive.getName()));
        settle();
        assertEquals(ImportSession.State.READY, session.state.getValue());
        assertEquals(2, session.page);
        assertEquals(2, session.source.count);
        assertFalse(new File(dir, "backup").exists());
        assertNull(shadowOf(host).getNextStartedActivity());
        save("unpack");
        next();
        settle();
        assertEquals(ImportSession.State.DONE, session.state.getValue());
        assertEquals("level", readText(dir.toPath().resolve("backup/Backup/world/level.dat")));
        assertTrue(archive.exists());
    }

    @Test public void unpackCanSkipConflictsAndRejectsReplacingArchiveItself() throws Exception {
        ServerInstance s = ServerCreation.recoveryTarget(app,
                new JSONObject().put("host", "local").put("id", "extract"));
        File dir = new File(s.getServerDir());
        assertTrue(dir.mkdirs());
        assertTrue(new File(dir, "backup").mkdir());
        File props = new File(dir, "backup/server.properties");
        writeText(props.toPath(), "keep=true");
        File local = new File(dir, "pack.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(local.toPath()))) {
            out.putNextEntry(new ZipEntry("pack.zip"));
            out.write(42);
            out.closeEntry();
        }
        start(new Intent(app, ImportServerActivity.class).putExtra("serverId", s.getId())
                .putExtra("targetDirectory", dir.getAbsolutePath()).putExtra("extract", true));
        assertEquals("application/zip", shadowOf(host).getNextStartedActivity().getType());
        session.readLocal("pack.zip");
        settle();
        assertEquals(R.string.ft_archive_error, session.error);
        read();
        assertEquals(1, session.page);
        assertEquals(1, session.conflicts);
        next();
        next();
        settle();
        assertEquals("keep=true", readText(props.toPath()));
        assertTrue(new File(dir, "backup/world/level.dat").exists());
        assertEquals(5, session.installed);
    }

    @Test public void opaqueBackupAndImportFeedbackRespectPreferences() throws Exception {
        start(new Intent(app, ImportServerActivity.class));
        android.os.Vibrator vibrator = host.getSystemService(android.os.VibratorManager.class).getDefaultVibrator();
        var haptics = shadowOf(vibrator);
        haptics.setHasVibrator(true);
        host.findViewById(R.id.iw_zip_browse).performClick();
        assertEquals("*/*", shadowOf(host).getNextStartedActivity().getType());
        assertTrue(haptics.isVibrating());
        vibrator.cancel();
        App.getPrefs(host).edit().putBoolean("haptics_enabled", false).commit();
        host.findViewById(R.id.iw_zip).performClick();
        assertFalse(haptics.isVibrating());
        Uri opaque = Uri.parse("content://test.documents/4321");
        shadowOf(app.getContentResolver()).registerInputStream(opaque,
                new java.io.ByteArrayInputStream(Files.readAllBytes(zip.toPath())));
        session.read(List.of(opaque), false);
        settle();
        assertEquals(ImportSession.State.READY, session.state.getValue());
        assertEquals(6, session.source.count);
    }

    @Test public void zipPickerAcceptsSingleClipAndIgnoresCancellation() throws Exception {
        start(new Intent(app, ImportServerActivity.class));
        host.findViewById(R.id.iw_zip).performClick();
        Intent picker = shadowOf(host).getNextStartedActivity();
        Intent result = new Intent();
        result.setClipData(android.content.ClipData.newRawUri("server", Uri.fromFile(zip)));
        assertNull(ImportServerActivity.picked(android.app.Activity.RESULT_CANCELED, result));
        shadowOf(host).receiveResult(picker, android.app.Activity.RESULT_OK, result);
        settle();
        assertEquals(ImportSession.State.READY, session.state.getValue());
        assertEquals(6, session.source.count);
    }
}
