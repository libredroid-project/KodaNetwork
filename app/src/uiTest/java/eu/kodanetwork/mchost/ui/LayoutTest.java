// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.graphics.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LayoutTest {
    AppCompatActivity a;

    void setup() {
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork);
        a.setContentView(R.layout.activity_server_detail);
    }

    void save(View root, int width, int height, String name) throws Exception {
        int density = (int) a.getResources().getDisplayMetrics().density;
        width *= density;
        height *= density;
        root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
        Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.BLACK);
        root.draw(c);
        try (FileOutputStream stream =
                new FileOutputStream(
                        new File(System.getProperty("koda.preview.dir"), name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    @Test
    public void classic() {
        setup();
        ((ViewStub) a.findViewById(R.id.dashboard_stub)).inflate();
        for (int id :
                new int[] {
                    R.id.btn_start,
                    R.id.btn_stop,
                    R.id.layout_physics_container,
                    R.id.tv_dl_msg,
                    R.id.tv_join_addr,
                    R.id.tv_uptime,
                    R.id.btn_wake_up_dash
                }) assertNotNull(a.findViewById(id));
        assertEquals(0, a.getResources().getIdentifier(
                "website_dashboard_content", "id", a.getPackageName()));
    }

    void home(int width, String name) throws Exception {
        if (name.contains("large")) RuntimeEnvironment.setFontScale(1.3f);
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork);
        a.setContentView(R.layout.activity_main_website);
        android.net.ConnectivityManager cm =
                a.getSystemService(android.net.ConnectivityManager.class);
        var validated = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance();
        Shadows.shadowOf(validated)
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        Shadows.shadowOf(validated)
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.getActiveNetwork(), validated);
        View root = a.findViewById(R.id.website_root);
        RecyclerView rv = a.findViewById(R.id.rv);
        java.util.List<ServerInstance> list = new java.util.ArrayList<>();
        String[] names = {
            "Willow SMP",
            "Build Lab",
            "Skyblock",
            "Redstone Academy",
            "Survival",
            "Nether Hub",
            "Vanilla 1.21",
            "Creative",
            "Modpack Test"
        };
        for (int i = 0; i < names.length; i++) {
            ServerInstance.Type[] software = {
                ServerInstance.Type.PAPER,
                ServerInstance.Type.VANILLA,
                ServerInstance.Type.FABRIC,
                ServerInstance.Type.PAPER,
                ServerInstance.Type.PURPUR,
                ServerInstance.Type.VELOCITY,
                ServerInstance.Type.VANILLA,
                ServerInstance.Type.PAPER,
                ServerInstance.Type.FORGE
            };
            String[] versions = {
                "1.21.8", "1.21.11", "1.20.1", "1.21.4", "1.21.8", "3.4.0", "1.21", "1.21.4",
                "1.20.1"
            };
            ServerInstance srv =
                    new ServerInstance(
                            "fixture-" + i,
                            names[i],
                            software[i],
                            versions[i],
                            1536,
                            25565 + i,
                            a.getFilesDir().toString());
            boolean running = i == 0 || i == 3;
            srv.ramUsageMB = 950;
            srv.ramMeasured = running;
            srv.currentTps = 19.8f;
            srv.startTime = running ? System.currentTimeMillis() - 38057000L : 0;
            srv.lastTpsSampleAt = System.currentTimeMillis();
            srv.onlinePlayers = i == 0 ? 4 : i == 3 ? 11 : 0;
            srv.state =
                    running
                            ? ServerInstance.State.ONLINE
                            : i == 2 ? ServerInstance.State.STARTING : ServerInstance.State.OFFLINE;
            list.add(srv);
        }
        ServerInstance[] selected = new ServerInstance[1];
        WebsiteServerAdapter adapter = new WebsiteServerAdapter(a, list, srv -> selected[0] = srv);
        rv.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(a));
        rv.setItemAnimator(null);
        rv.setAdapter(adapter);
        Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(750));
        save(root, width, 780, name);
        WebsiteServerAdapter.VH vh =
                (WebsiteServerAdapter.VH) rv.findViewHolderForAdapterPosition(0);
        assertNotNull(vh);
        assertTrue(vh.iconFrame instanceof StatusRingFrame);
        assertEquals("Willow SMP", vh.name.getText().toString());
        assertEquals(list.get(0).getJoinAddress(), vh.address.getText().toString());
        assertEquals(View.VISIBLE, vh.start.getVisibility());
        assertEquals(View.VISIBLE, vh.restart.getVisibility());
        assertEquals(View.VISIBLE, vh.stop.getVisibility());
        vh.itemView.performClick();
        assertEquals(list.get(0), selected[0]);
        vh.copy.performClick();
        assertEquals(
                list.get(0).getJoinAddress(),
                ((android.content.ClipboardManager) a.getSystemService("clipboard"))
                        .getPrimaryClip()
                        .getItemAt(0)
                        .getText()
                        .toString());
        Shadows.shadowOf(validated)
                .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.getActiveNetwork(), validated);
        vh.bind(list.get(0));
        assertEquals("localhost:25565", vh.address.getText().toString());
        vh.copy.performClick();
        assertEquals(
                "localhost:25565",
                ((android.content.ClipboardManager) a.getSystemService("clipboard"))
                        .getPrimaryClip()
                        .getItemAt(0)
                        .getText()
                        .toString());
        Shadows.shadowOf(validated)
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.getActiveNetwork(), validated);
        assertNotNull(a.findViewById(R.id.topbar_container));
        assertNotNull(a.findViewById(R.id.website_title_row));
        assertNotNull(a.findViewById(R.id.btn_new_server));
        assertNotNull(a.findViewById(R.id.website_more_overlay));
        assertNotNull(a.findViewById(R.id.tv_wordmark));
        rv.setVisibility(View.GONE);
        a.findViewById(R.id.tv_empty).setVisibility(View.VISIBLE);
        save(root, width, 780, name + "-empty");
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void homeScreens() throws Exception {
        home(390, "website-home");
    }

    @Test
    @Config(qualifiers = "de-w320dp-h720dp-mdpi")
    public void smallHome() throws Exception {
        home(320, "website-home-small");
    }

    @Test
    public void preferenceScope() throws Exception {
        setup();
        java.lang.reflect.Field field =
                eu.kodanetwork.mchost.App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        android.content.SharedPreferences prefs = a.getSharedPreferences("tabs-test", 0);
        field.set(null, prefs);
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        ServerDetailActivity server = Robolectric.buildActivity(ServerDetailActivity.class).get();
        assertFalse(WebsiteDesign.isActive(home));
        assertFalse(WebsiteDesign.isActive(server));
        prefs.edit().putBoolean("dev_server_tabs", true).commit();
        assertFalse("Koda Mobile must not turn on Website design", WebsiteDesign.isActive(server));
        assertFalse(WebsiteDesign.isActive(home));
        assertFalse(WebsiteDesign.isActive(a));
        prefs.edit().putBoolean(WebsiteDesign.PREFERENCE, true).commit();
        assertTrue(WebsiteDesign.isActive(home));
        assertFalse("Website design is home screen only", WebsiteDesign.isActive(server));
        prefs.edit().clear().commit();
        field.set(null, null);
    }

    @Test
    public void developerSettingsLayouts() throws Exception {
        setup();
        for (int id : new int[] {R.layout.activity_settings, R.layout.activity_settings_m3}) {
            if (id == R.layout.activity_settings_m3)
                a.setTheme(R.style.Theme_KodaNetwork_Material3);
            a.setContentView(id);
            ViewGroup dev = a.findViewById(R.id.card_developer_options);
            assertNotNull(dev);
            assertNotNull(a.findViewById(R.id.switch_dev_liquid_glass));
            assertNotNull(a.findViewById(R.id.card_app_info));
            assertEquals("Koda Mobile option must be removed", 0,
                    a.getResources().getIdentifier(
                            "switch_dev_server_tabs", "id", a.getPackageName()));
            CompoundButton web = dev.findViewById(R.id.switch_dev_website);
            assertNotNull(web);
            assertFalse(web.isChecked());
            web.performClick();
            assertTrue(web.isChecked());
        }
    }
}
