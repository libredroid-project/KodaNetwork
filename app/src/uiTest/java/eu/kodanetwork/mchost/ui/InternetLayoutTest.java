// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.*;
import android.net.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.NetworkMonitorManager;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.function.Consumer;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
public class InternetLayoutTest {
    Activity a;
    ConnectivityManager cm;
    OnlineFeatures controls;

    void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    @Before
    public void init() throws Exception {
        a = Robolectric.buildActivity(Activity.class).setup().get();
        cm = a.getSystemService(ConnectivityManager.class);
        online(true);
        var field = NetworkMonitorManager.class.getDeclaredField("instance");
        field.setAccessible(true);
        field.set(null, null);
    }

    void online(boolean validated) {
        NetworkCapabilities caps = ShadowNetworkCapabilities.newInstance();
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI);
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        if (validated) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        else shadowOf(caps).removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        assertNotNull(cm.getActiveNetwork());
        shadowOf(cm).setNetworkCapabilities(cm.getActiveNetwork(), caps);
    }

    @After
    public void cleanup() {
        if (controls != null) controls.stop();
    }

    @Test
    public void validatedNotJustWifi() {
        assertTrue(OnlineFeatures.available(a));
        online(false);
        assertFalse(OnlineFeatures.available(a));
        online(true);
        assertTrue(OnlineFeatures.available(a));
    }

    @Test
    public void pollAndStop() {
        ArrayList<Boolean> events = new ArrayList<>();
        Consumer<Boolean> callback = events::add;
        NetworkMonitorManager.observe(a, callback);
        assertEquals("[true]", events.toString());
        online(false);
        idle(2501);
        assertEquals("[true, false]", events.toString());
        idle(2501);
        assertEquals(2, events.size());
        online(true);
        idle(2501);
        assertEquals("[true, false, true]", events.toString());
        NetworkMonitorManager.removeObserver(callback);
        online(false);
        idle(3000);
        assertEquals(3, events.size());
    }

    @Test
    public void localhostAddressDoesNotMutatePublicHost() {
        ServerInstance s = new ServerInstance();
        s.setSubdomain("localtest");
        s.setPort(26021);
        String domain = s.getJoinAddress();
        assertEquals(domain, OnlineFeatures.address(a, s));
        online(false);
        assertEquals("localhost:26021", OnlineFeatures.address(a, s));
        assertEquals(domain, s.getJoinAddress());
        online(true);
        assertEquals(domain, OnlineFeatures.address(a, s));
    }

    // Only attach a window. No real app startup, credentials, or remote workers.
    <T extends Activity> T layout(Class<T> type, int id) throws Exception {
        T activity = Robolectric.buildActivity(type).get();
        activity.setTheme(R.style.Theme_KodaNetwork);
        if (id == R.layout.activity_main_m3) activity.setTheme(R.style.Theme_KodaNetwork_Material3);
        var f = eu.kodanetwork.mchost.App.class.getDeclaredField("cachedPrefs");
        f.setAccessible(true);
        f.set(null, a.getSharedPreferences("net-test", 0));
        activity.getWindow().setContentView(id);
        return activity;
    }

    void check(Activity screen, int[] remote, int local) {
        controls = new OnlineFeatures(screen);
        for (int id : remote)
            assertNotNull(
                    "Missing " + screen.getResources().getResourceEntryName(id),
                    screen.findViewById(id));
        View unaffected = screen.findViewById(local);
        boolean original = unaffected.isEnabled();
        View first = screen.findViewById(remote[0]);
        first.setEnabled(true);
        float alpha = first.getAlpha();
        View second = screen.findViewById(remote[1]);
        second.setEnabled(false);
        online(false);
        idle(2501);
        for (int id : remote) assertFalse(screen.findViewById(id).isEnabled());
        assertTrue(first.getAlpha() < 0.5f);
        assertEquals(original, unaffected.isEnabled());
        online(true);
        idle(2501);
        assertTrue(first.isEnabled());
        assertFalse(second.isEnabled());
        assertEquals(alpha, first.getAlpha(), 0.001f);
        assertEquals(original, unaffected.isEnabled());
    }

    @Test
    public void offlineHome() throws Exception {
        check(
                layout(MainActivity.class, R.layout.activity_main),
                new int[] {R.id.fab_add, R.id.btn_notifications},
                R.id.btn_settings);
    }

    @Test
    public void moreMenuTracksConnectionWhileOpen() throws Exception {
        a.setTheme(R.style.Theme_KodaNetwork);
        var prefs = eu.kodanetwork.mchost.App.class.getDeclaredField("cachedPrefs");
        prefs.setAccessible(true);
        prefs.set(null, a.getSharedPreferences("net-test", 0));
        a.setContentView(R.layout.activity_main);
        HomeActions.bind(a);
        online(false);
        assertTrue(a.findViewById(R.id.btn_more).performClick());
        idle(640);
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        int[] remote = {
            R.id.btn_support_main, R.id.btn_discord_main, R.id.btn_github_main, R.id.btn_donate_main
        };
        for (int id : remote) {
            assertFalse(dialog.findViewById(id).isEnabled());
            assertTrue(dialog.findViewById(id).getAlpha() < 0.5f);
        }
        assertTrue(dialog.findViewById(R.id.btn_debug_log).isEnabled());
        assertTrue(dialog.findViewById(R.id.fab_add_db).isEnabled());
        online(true);
        idle(2501);
        for (int id : remote) assertTrue(dialog.findViewById(id).isEnabled());
        online(false);
        idle(2501);
        for (int id : remote) assertFalse(dialog.findViewById(id).isEnabled());
        assertTrue(dialog.findViewById(R.id.btn_debug_log).performClick());
        assertFalse(dialog.isShowing());
        assertEquals(
                DebugLogActivity.class.getName(),
                shadowOf(a).getNextStartedActivity().getComponent().getClassName());
    }

    @Test
    public void offlineSettings() throws Exception {
        Activity settings = layout(SettingsWindow.class, R.layout.activity_settings);
        check(
                settings,
                new int[] {
                    R.id.card_account,
                    R.id.btn_github,
                    R.id.btn_generate_code,
                    R.id.btn_my_tickets,
                    R.id.btn_report_bug,
                    R.id.btn_report_server
                },
                R.id.btn_theme_light);
        online(false);
        idle(2501);
        assertTrue(settings.findViewById(R.id.btn_ask_ai_help).isEnabled());
    }

    public static class SettingsWindow extends SettingsActivity {
        @Override
        public void onInternetChanged(boolean online) {} // isolate from real account sync
    }

    @Test
    public void offlineWebsite() throws Exception {
        check(
                layout(MainActivity.class, R.layout.activity_main_website),
                new int[] {R.id.btn_new_server, R.id.btn_notifications},
                R.id.btn_settings);
    }

    @Test
    public void offlineM3() throws Exception {
        check(
                layout(MainActivity.class, R.layout.activity_main_m3),
                new int[] {R.id.fab_add, R.id.btn_notifications},
                R.id.btn_settings);
    }

    @Test
    public void offlineSleek() throws Exception {
        check(
                layout(MainActivity.class, R.layout.activity_main_sleek),
                new int[] {R.id.fab_add, R.id.btn_notifications},
                R.id.btn_settings);
    }

    static void setField(Object o, String field, Object value) throws Exception {
        var f = ServerDetailActivity.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, value);
    }

    @Test
    public void detailControlsAndTabs() throws Exception {
        var detail = layout(ServerDetailActivity.class, R.layout.activity_server_detail);
        ((ViewStub) detail.findViewById(R.id.dashboard_stub)).inflate();
        var server =
                new ServerInstance(
                        "fixture",
                        "Willow SMP",
                        ServerInstance.Type.PAPER,
                        "1.21.8",
                        1536,
                        25645,
                        a.getFilesDir().toString());
        var tabs = (com.google.android.material.tabs.TabLayout) detail.findViewById(R.id.tabs);
        for (String t : new String[] {"Dashboard", "Console", "Files", "Plugins", "Settings"})
            tabs.addTab(tabs.newTab().setText(t));
        setField(detail, "tabs", tabs);
        setField(detail, "server", server);
        setField(detail, "tvJoinAddr", detail.findViewById(R.id.tv_join_addr));
        setField(detail, "tvSettingsInfo", detail.findViewById(R.id.tv_settings_info));
        online(false);
        tabs.getTabAt(3).select();
        controls = new OnlineFeatures(detail);
        assertEquals(0, tabs.getSelectedTabPosition());
        assertFalse(detail.addonsTab().isEnabled());
        assertTrue(((ViewGroup) tabs.getChildAt(0)).getChildAt(2).isEnabled());
        assertEquals(
                "localhost:25645",
                ((TextView) detail.findViewById(R.id.tv_join_addr)).getText().toString());
        for (int id :
                new int[] {
                    R.id.btn_dl_jar,
                    R.id.btn_transfer_device,
                    R.id.btn_link_domain,
                    R.id.btn_settings_update,
                    R.id.btn_create_invite,
                    R.id.switch_bedrock,
                    R.id.switch_voicechat
                })
            assertFalse(
                    detail.getResources().getResourceEntryName(id),
                    detail.findViewById(id).isEnabled());
        // Local history and deletion remain available when sending is offline.
        assertTrue(detail.findViewById(R.id.btn_server_tools).isEnabled());
        assertTrue(detail.findViewById(R.id.btn_start).isEnabled());
        assertTrue(detail.findViewById(R.id.btn_export_zip).isEnabled());
        controls.stop();
        assertTrue(detail.addonsTab().isEnabled());
    }

    @Test
    public void unsentTicketSurvivesDisconnect() throws Exception {
        var screen = Robolectric.buildActivity(CreateSupportTicketActivity.class).get();
        screen.setTheme(R.style.Theme_KodaNetwork);
        var draft = new EditText(screen);
        draft.setText("test draft");
        screen.getWindow().setContentView(draft);
        controls = new OnlineFeatures(screen);
        online(false);
        idle(2501);
        assertFalse(draft.isEnabled());
        online(true);
        idle(2501);
        assertTrue(draft.isEnabled());
        assertEquals("test draft", draft.getText().toString());
    }
}
