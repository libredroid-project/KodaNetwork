// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.network.supabase.SupportApi;
import eu.kodanetwork.mchost.util.NetworkMonitorManager;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(application=Application.class, sdk=35, qualifiers="en-w390dp-h820dp-mdpi",
        shadows={ReleaseReadinessTest.Network.class, ReleaseReadinessTest.Tickets.class})
public class ReleaseReadinessTest {
    private Application app;
    private static final List<String> messages = new CopyOnWriteArrayList<>();
    private static final AtomicInteger created = new AtomicInteger();

    @Implements(value=NetworkMonitorManager.class, isInAndroidSdk=false)
    public static class Network {
        @Implementation public static boolean isInternetAvailable(Context c) { return true; }
    }

    @Implements(value=SupportApi.class, isInAndroidSdk=false)
    public static class Tickets {
        @Implementation public static String makeSupabaseRequest(String path, String method,
                String body, String token) throws Exception {
            if (path.endsWith("/rpc_get_tickets")) return "[]";
            if (path.endsWith("/rpc_create_ticket")) {
                created.incrementAndGet();
                return "\"ticket-id\"";
            }
            if (path.endsWith("/rpc_create_ticket_message")) {
                messages.add(new JSONObject(body).getString("p_message"));
                return "null";
            }
            throw new AssertionError(path);
        }
    }

    @Before public void setup() throws Exception {
        app = RuntimeEnvironment.getApplication();
        var prefs = app.getSharedPreferences("release-tests", 0);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null, prefs);
        prefs.edit().clear().putString("app_uuid", "fixture").putString("device_token", "fixture")
                .putString("theme_mode", "light").putString("m3_color_mode", "custom").commit();
        messages.clear();
        created.set(0);
    }

    private void send(String type, boolean optIn, boolean material) throws Exception {
        App.getPrefs(app).edit().putBoolean("dev_material3_enabled", material).commit();
        var intent = new Intent(app, CreateSupportTicketActivity.class).putExtra("TICKET_TYPE", type);
        var controller = Robolectric.buildActivity(CreateSupportTicketActivity.class, intent).setup();
        var activity = controller.get();
        CompoundButton box = activity.findViewById(R.id.ticket_diagnostics);
        assertEquals(type.equals("BUG") ? View.VISIBLE : View.GONE, box.getVisibility());
        assertFalse(box.isChecked());
        box.setChecked(optIn);
        ((EditText) activity.findViewById(R.id.et_reference)).setText("Fixture title");
        ((EditText) activity.findViewById(R.id.et_message)).setText("Fixture question");
        View submit = activity.findViewById(R.id.btn_create_ticket);
        submit.performClick();
        assertFalse(submit.isEnabled());
        submit.performClick();
        for (int i = 0; i < 200 && !activity.isFinishing(); i++) {
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertTrue(activity.isFinishing());
        assertEquals(1, created.get());
        assertEquals("Fixture question", messages.get(0));
        controller.pause().stop().destroy();
    }

    @Test public void questionNeverSendsDiagnosticsEvenWithRestoredCheck() throws Exception {
        send("QUESTION", true, false);
        assertEquals(1, messages.size());
        for (String type : List.of("IDEA", "PERSONAL", "SERVER_REPORT"))
            assertFalse(CreateSupportTicketActivity.includeDiagnostics(type, true));
    }

    @Test public void bugReportStartsPrivate() throws Exception {
        send("BUG", false, true);
        assertEquals(1, messages.size());
    }

    @Test public void consentAddsOnlyThePreviewedDeviceAndVersions() throws Exception {
        send("BUG", true, false);
        assertEquals(2, messages.size());
        assertEquals("--- SYSTEM TELEMETRY ---\n" + android.os.Build.MANUFACTURER + " "
                + android.os.Build.MODEL + " · Android " + android.os.Build.VERSION.RELEASE
                + " · KodaHosting " + eu.kodanetwork.mchost.BuildConfig.VERSION_NAME
                + " (" + eu.kodanetwork.mchost.BuildConfig.VERSION_CODE + ")", messages.get(1));
    }

    @Test public void supportUsesSystemPickerWithoutLibraryAccess() throws Exception {
        var info = app.getPackageManager().getPackageInfo(app.getPackageName(),
                android.content.pm.PackageManager.GET_PERMISSIONS);
        for (String permission : info.requestedPermissions) {
            assertFalse(permission.startsWith("android.permission.READ_MEDIA_"));
            assertNotEquals("android.permission.READ_EXTERNAL_STORAGE", permission);
        }
        Intent request = SupportChatActivity.mediaPickerIntent(app);
        assertEquals(android.provider.MediaStore.ACTION_PICK_IMAGES, request.getAction());
        assertFalse(request.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
    }

    @Test @Config(sdk=28) public void olderPhonesUseTheDocumentPicker() {
        Intent request = SupportChatActivity.mediaPickerIntent(app);
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.getAction());
        assertArrayEquals(new String[]{"image/*", "video/*"}, request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
    }

    @Test public void playUpdateDoesNotRestartActiveServers() {
        assertFalse(PlayUpdateFlow.canRestart(null));
        ServerInstance server = new ServerInstance();
        for (ServerInstance.State state : ServerInstance.State.values()) {
            server.state = state;
            boolean allowed = switch (state) {
                case OFFLINE, CRASHED, HIBERNATED -> true;
                default -> false;
            };
            assertEquals(state.toString(), allowed, PlayUpdateFlow.canRestart(List.of(server)));
        }
    }

    @Test public void downloadedInBackgroundRequiresForegroundConfirmationAndRechecksHosting() {
        var controller = Robolectric.buildActivity(AppCompatActivity.class).setup();
        var host = controller.get();
        host.setTheme(R.style.Theme_KodaNetwork);
        var play = new com.google.android.play.core.appupdate.testing.FakeAppUpdateManager(host);
        play.setUpdateAvailable(eu.kodanetwork.mchost.BuildConfig.VERSION_CODE + 1);
        ServerInstance server = new ServerInstance();
        server.state = ServerInstance.State.OFFLINE;
        var flow = new PlayUpdateFlow(host, play, () -> List.of(server), () -> {});
        flow.resume();
        flow.request(() -> fail("Play flow should be available"));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(play.isConfirmationDialogVisible());
        play.userAcceptsUpdate();
        play.downloadStarts();
        flow.pause();
        play.downloadCompletes();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(play.isInstallSplashScreenVisible());
        flow.resume();
        shadowOf(Looper.getMainLooper()).idle();
        var dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        server.state = ServerInstance.State.STARTING;
        find(dialog.getWindow().getDecorView(), host.getString(R.string.update_install)).performClick();
        assertFalse(play.isInstallSplashScreenVisible());
        flow.pause();
        server.state = ServerInstance.State.OFFLINE;
        flow.resume();
        shadowOf(Looper.getMainLooper()).idle();
        dialog = ShadowDialog.getLatestDialog();
        find(dialog.getWindow().getDecorView(), host.getString(R.string.update_install)).performClick();
        assertTrue(play.isInstallSplashScreenVisible());
        flow.pause();
        controller.pause().stop().destroy();
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void longChangelogsCanScrollOnSmallScreens() {
        var controller = Robolectric.buildActivity(AppCompatActivity.class).setup();
        var host = controller.get();
        host.setTheme(R.style.Theme_KodaNetwork);
        var scroller = (androidx.core.widget.NestedScrollView) host.getLayoutInflater()
                .inflate(R.layout.dialog_praetor_update, new android.widget.FrameLayout(host), false);
        ((TextView) scroller.findViewById(R.id.tvUpdateMessage)).setText("New features and fixes. ".repeat(120));
        scroller.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.AT_MOST));
        scroller.layout(0, 0, scroller.getMeasuredWidth(), scroller.getMeasuredHeight());
        assertTrue(scroller.canScrollVertically(1));
        scroller.scrollTo(0, Integer.MAX_VALUE);
        assertTrue(scroller.getScrollY() > 0);
        controller.pause().stop().destroy();
    }

    private static View find(View view, String text) {
        if (text == null && view instanceof EditText) return view;
        if (text != null && view instanceof TextView label && text.contentEquals(label.getText())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), text);
                if (result != null) return result;
            }
        }
        return null;
    }

    @Test public void voiceChatValidatesOptionalHostAndShowsAllocatedUdpPort() {
        var controller = Robolectric.buildActivity(AppCompatActivity.class).setup();
        var host = controller.get();
        host.setTheme(R.style.Theme_KodaNetwork);
        var server = new ServerInstance("fixture", "Willow", ServerInstance.Type.PAPER,
                "1.21.1", 1536, 25565, host.getFilesDir().toString());
        var toggle = new CheckBox(host);
        var saves = new AtomicInteger();
        VoiceChatSettings.show(host, server, toggle, saves::incrementAndGet);
        var dialog = ShadowDialog.getLatestDialog();
        View root = dialog.getWindow().getDecorView();
        EditText field = (EditText) find(root, null);
        View enable = find(root, host.getString(R.string.tool_enable_voice));
        field.setText("https://invalid:123");
        enable.performClick();
        assertNotNull(field.getError());
        assertEquals(0, saves.get());
        assertFalse(toggle.isChecked());
        field.setText("");
        enable.performClick();
        assertTrue(toggle.isChecked());
        assertEquals(1, saves.get());
        server.setVoicechat(true);
        server.setVoicechatPort(28123);
        VoiceChatSettings.show(host, server, toggle, saves::incrementAndGet);
        dialog = ShadowDialog.getLatestDialog();
        assertNotNull(find(dialog.getWindow().getDecorView(), host.getString(R.string.voice_udp_port, 28123)));
        dialog.dismiss();
        controller.pause().stop().destroy();
    }
}
