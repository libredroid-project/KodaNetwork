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

import com.google.android.material.tabs.TabLayout;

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
    Bitmap pair;

    void drawScreen(Canvas sheet, View root, int left, int width, int height, int density) {
        int top = 26 * density;
        sheet.save();
        sheet.translate(left, top);
        Path path = new Path();
        path.addRoundRect(0, 0, width, height, 26 * density, 26 * density, Path.Direction.CW);
        sheet.clipPath(path);
        root.draw(sheet);
        sheet.restore();
    }

    void setup() {
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork);
        a.setContentView(R.layout.activity_server_detail);
    }

    void text(int id, String label) {
        ((TextView) a.findViewById(id)).setText(label);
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
        if (name.startsWith("compare-") && !name.endsWith("list")) {
            int border = 26 * density;
            if (pair == null) {
                pair =
                        Bitmap.createBitmap(
                                width * 2 + 3 * border,
                                height + 2 * border,
                                Bitmap.Config.ARGB_8888);
                new Canvas(pair).drawColor(0xFFD8D8D8);
            }
            Canvas board = new Canvas(pair);
            drawScreen(
                    board,
                    root,
                    name.endsWith("dark") ? width + 2 * border : border,
                    width,
                    height,
                    density);
        }
        try (FileOutputStream stream =
                new FileOutputStream(
                        new File(System.getProperty("koda.preview.dir"), name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    void seedFaces(ServerInstance server) throws Exception {
        java.lang.reflect.Field field =
                eu.kodanetwork.mchost.util.MinecraftHeadLoader.class.getDeclaredField("cache");
        field.setAccessible(true);
        java.util.Map<String, Bitmap> cache = (java.util.Map<String, Bitmap>) field.get(null);
        String[] names = {"Haze", "Finn", "Mika", "Lumi", "Ash"};
        int[][] pal = {
            {0x382530, 0x674443, 0xE5A67C, 0xC58057, 0x377FA8},
            {0xAA4C29, 0xE1873F, 0xFFDAB5, 0xECAC7C, 0x218466},
            {0x263344, 0x455777, 0xB07854, 0x8B523C, 0x543728},
            {0x604981, 0xA384CA, 0xF5C394, 0xDD895F, 0x5154AC},
            {0x373737, 0x808080, 0xDD9071, 0xCC7766, 0x553322}
        };
        String[] templates = {
            "aabbaaab/abaababa/abcaccca/acccccca/cefcdfec/cccddccc/dcbccbcd/ddcbbcdd",
            "aabbbaab/abbabbbb/bbbacbbd/abcccbba/cefccfeb/dccddcca/bccddccb/bcccccab",
            "bbbaabbb/abababaa/abadccba/bcccccca/aefccfea/cccddccc/adccccda/baddddab",
            "aabaabab/abbbabba/bbcbbcca/bccccccb/befccfeb/accddcca/abccccba/bbcddcbb"
        };
        for (int i = 0; i < names.length; i++) {
            Bitmap bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            String pixels = templates[i % 4].replace("/", "");
            for (int j = 0; j < 64; j++) {
                int p = pixels.charAt(j) - 'a';
                int rgb = p == 4 ? 0xFFFFFF : p == 5 ? pal[i][4] : pal[i][p];
                bitmap.setPixel(j % 8, j / 8, 0xFF000000 | rgb);
            }
            cache.put(names[i].toLowerCase(java.util.Locale.ROOT), bitmap);
            if (i < 4) server.onlinePlayerNames.add(names[i]);
        }
    }

    void render(int width, String name, boolean running, boolean db, boolean extras)
            throws Exception {
        if (name.contains("large")) RuntimeEnvironment.setFontScale(1.3f);
        setup();
        ServerInstance srv =
                new ServerInstance(
                        "fixture",
                        "Willow SMP",
                        db ? ServerInstance.Type.REDIS : ServerInstance.Type.PAPER,
                        db ? "7.2" : "1.21.8",
                        1536,
                        25565,
                        a.getFilesDir().toString());
        srv.ramUsageMB = 950;
        srv.ramMeasured = running;
        srv.currentTps = 19.8f;
        srv.lastTpsSampleAt = System.currentTimeMillis();
        srv.onlinePlayers = 4;
        if (!db) seedFaces(srv);
        srv.state = running ? ServerInstance.State.ONLINE : ServerInstance.State.OFFLINE;
        ViewStub stub = a.findViewById(R.id.dashboard_stub);
        WebsiteDesign design =
                new WebsiteDesign(a, WebsiteDesign.inflate(a, stub, !name.contains("dark")), srv);
        TabLayout tabs = a.findViewById(R.id.tabs);
        WebsiteDesign.addTab(tabs, a.getText(R.string.website_overview));
        WebsiteDesign.addTab(tabs, a.getText(R.string.tab_console));
        WebsiteDesign.addTab(tabs, a.getText(R.string.tab_files));
        if (!db) WebsiteDesign.addTab(tabs, "Plugins");
        WebsiteDesign.addTab(tabs, a.getText(R.string.tab_settings));
        assertEquals(db ? 4 : 5, tabs.getTabCount());
        tabs.selectTab(tabs.getTabAt(2));
        assertEquals(2, tabs.getSelectedTabPosition());
        tabs.selectTab(tabs.getTabAt(0));
        text(
                R.id.tv_title,
                name.contains("large") ? "Willow SMP • Community survival world" : srv.getName());
        text(R.id.tv_ver_info, WebsiteServerUi.version(srv));
        text(R.id.tv_java_info, "OpenJDK 21");
        text(R.id.tv_uptime, running ? "10:34:17" : "--:--:--");
        WebsiteServerUi.Status status = WebsiteServerUi.status(srv, false);
        text(R.id.tv_badge, a.getString(status.label));
        a.findViewById(R.id.btn_start).setEnabled(!running);
        a.findViewById(R.id.btn_restart).setEnabled(running);
        a.findViewById(R.id.btn_stop).setEnabled(running);
        if (db) a.findViewById(R.id.card_players).setVisibility(View.GONE);
        text(
                R.id.tv_join_addr,
                width < 360 ? "this-is-a-long-custom-address.example.org" : srv.getJoinAddress());
        if (extras) {
            a.findViewById(R.id.layout_bedrock_port).setVisibility(View.VISIBLE);
            text(R.id.tv_bedrock_address, srv.getJoinAddress());
            text(R.id.tv_bedrock_port_dash, "19132");
            a.findViewById(R.id.layout_kodadash).setVisibility(View.VISIBLE);
            text(R.id.tv_kodadash_url, srv.getJoinAddress() + ":8080");
            design.bindAddresses(true, srv.getJoinAddress());
            assertEquals(
                    width < 360 ? View.VISIBLE : View.GONE,
                    a.findViewById(R.id.website_bedrock_host).getVisibility());
        }
        design.bindState(status);
        design.bindLive(srv);
        Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(750));
        View root = ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        save(root, width, 780, name);
        eu.kodanetwork.mchost.util.ButtonMetrics.trim(
                root, a.getResources().getDisplayMetrics().density);
        save(root, width, 780, name);
        assertEquals(
                running ? View.GONE : View.VISIBLE, a.findViewById(R.id.btn_start).getVisibility());
        assertEquals(
                running ? View.VISIBLE : View.GONE, a.findViewById(R.id.btn_stop).getVisibility());
        assertEquals(
                running ? View.VISIBLE : View.GONE,
                a.findViewById(R.id.btn_restart).getVisibility());
        for (int id : new int[] {R.id.btn_restart, R.id.btn_stop, R.id.btn_start}) {
            com.google.android.material.button.MaterialButton btn = a.findViewById(id);
            int target =
                    WebsiteDesign.color(
                            a,
                            id == R.id.btn_stop
                                    ? R.attr.websiteDanger
                                    : id == R.id.btn_start
                                            ? R.attr.websitePositive
                                            : R.attr.websiteLink);
            assertEquals(target, btn.getCurrentTextColor());
            assertEquals(target, btn.getIconTint().getDefaultColor());
        }
        LinearLayout heads = a.findViewById(R.id.website_player_heads);
        if (running && !db) {
            assertEquals(
                    WebsiteDesign.color(a, R.attr.websitePositive),
                    ((TextView) a.findViewById(R.id.tv_badge)).getCurrentTextColor());
            int visible = heads.getChildCount();
            assertTrue(visible > 0 && visible <= 4);
            if (width >= 390) assertEquals(4, visible);
            assertTrue(heads.getChildAt(0).getLeft() >= 0);
            View first = heads.getChildAt(0);
            assertNotNull(first.getForeground());
            design.bindLive(srv);
            assertSame(first, heads.getChildAt(0));
            srv.onlinePlayerNames.add("Ash");
            design.bindLive(srv);
            assertEquals(visible, heads.getChildCount());
            srv.onlinePlayerNames.remove(0);
            design.bindLive(srv);
            assertEquals("Finn", heads.getChildAt(0).getContentDescription());
            srv.onlinePlayerNames.clear();
            design.bindLive(srv);
            assertEquals(0, heads.getChildCount());
            assertEquals(
                    "4 / 20", ((TextView) a.findViewById(R.id.tv_players)).getText().toString());
            srv.onlinePlayerNames.add("Haze");
            design.bindLive(srv);
            assertEquals(1, heads.getChildCount());
            srv.state = ServerInstance.State.OFFLINE;
            design.bindLive(srv);
            assertEquals(0, heads.getChildCount());
            srv.state = ServerInstance.State.ONLINE;
        } else assertEquals(0, heads.getChildCount());
        int[] tabPos = new int[2], bodyPos = new int[2];
        tabs.getLocationInWindow(tabPos);
        a.findViewById(R.id.panel_dash).getLocationInWindow(bodyPos);
        assertTrue(tabPos[1] + tabs.getHeight() <= bodyPos[1]);
        assertEquals(0, tabs.getSelectedTabPosition());
        ScrollView scroll = (ScrollView) a.findViewById(R.id.website_dashboard_content).getParent();
        int[] pos = new int[2];
        View action = a.findViewById(running ? R.id.btn_stop : R.id.btn_start);
        action.getLocationInWindow(pos);
        int actionY = pos[1];
        assertTrue(action.getHeight() >= 40 * a.getResources().getDisplayMetrics().density);
        scroll.scrollTo(0, scroll.getChildAt(0).getHeight());
        action.getLocationInWindow(pos);
        assertEquals(actionY - scroll.getScrollY(), pos[1]);
        assertTrue(pos[1] + action.getHeight() <= bodyPos[1] + scroll.getHeight());
        assertTrue(scroll.getHeight() > 0);
        if (width == 320) assertTrue(scroll.getScrollY() > 0);
        scroll.scrollTo(0, 0);
        assertEquals(
                name.contains("dark") ? 0xFF0B0B0B : Color.WHITE,
                WebsiteDesign.color(a, R.attr.websiteSurface));
        assertEquals(
                name.contains("dark") ? 0xFFF5F5F5 : 0xFF141414,
                WebsiteDesign.color(a, R.attr.websiteInk));
        for (int id :
                new int[] {
                    R.id.btn_start,
                    R.id.btn_restart,
                    R.id.btn_stop,
                    R.id.tv_uptime,
                    R.id.tv_join_addr
                }) {
            TextView t = a.findViewById(id);
            if (!t.isShown()) continue;
            assertTrue(t.getWidth() > 0);
            assertTrue(
                    t.getText().toString() + " clipped " + t.getHeight(),
                    t.getLayout().getHeight() <= t.getHeight());
        }
        if (!db) {
            design.bindState(WebsiteServerUi.Status.OFFLINE);
            assertEquals(View.GONE, a.findViewById(R.id.btn_restart).getVisibility());
            assertEquals(View.VISIBLE, a.findViewById(R.id.btn_start).getVisibility());
            design.bindState(WebsiteServerUi.Status.ONLINE);
            assertEquals(View.VISIBLE, a.findViewById(R.id.btn_restart).getVisibility());
            assertEquals(View.GONE, a.findViewById(R.id.btn_start).getVisibility());
            WebsiteServerAdapter adapter =
                    new WebsiteServerAdapter(a, java.util.List.of(srv), s -> {});
            RecyclerView rv = new RecyclerView(a);
            rv.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(a));
            WebsiteServerAdapter.VH vh = adapter.onCreateViewHolder(rv, 0);
            vh.bind(srv);
            FrameLayout parent = new FrameLayout(a);
            parent.addView(vh.itemView, new FrameLayout.LayoutParams(-1, -2));
            parent.setPadding(16, 16, 16, 16);
            save(parent, width, 350, name + "-list");
        }
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void phoneLight() throws Exception {
        render(390, "phone-light", true, false, true);
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void phoneDark() throws Exception {
        render(390, "phone-dark", true, false, true);
    }

    @Test
    @Config(qualifiers = "de-w360dp-h720dp-mdpi")
    public void large() throws Exception {
        render(360, "large-dark", true, false, true);
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void comparison() throws Exception {
        render(390, "compare-light", true, false, true);
        render(390, "compare-dark", true, false, true);
        try (FileOutputStream out =
                new FileOutputStream(
                        new File(
                                System.getProperty("koda.preview.dir"), "android-dashboard.png"))) {
            pair.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    @Test
    public void offlineDark() throws Exception {
        render(390, "offline-dark", false, false, false);
    }

    @Test
    public void live() throws Exception {
        render(390, "live", true, false, true);
    }

    @Test
    public void database() throws Exception {
        render(390, "db", true, true, false);
    }

    @Test
    @Config(qualifiers = "de-w320dp-h720dp-mdpi")
    public void german() throws Exception {
        render(320, "de", true, false, true);
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h720dp-mdpi")
    public void polish() throws Exception {
        render(360, "pl", false, false, false);
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
    public void chinese() throws Exception {
        render(360, "zh", true, false, true);
    }

    void home(int width, String name) throws Exception {
        if (name.contains("large")) RuntimeEnvironment.setFontScale(1.3f);
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork);
        a.getTheme()
                .applyStyle(
                        name.contains("dark") ? R.style.WebsiteDark : R.style.WebsiteLight, true);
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
        vh.row.websiteOpenServer.performClick();
        assertEquals(list.get(0), selected[0]);
        assertEquals(View.GONE, vh.row.websiteQuickControls.getVisibility());
        vh.row.websiteToggleControls.performClick();
        assertEquals(View.VISIBLE, vh.row.websiteQuickControls.getVisibility());
        assertEquals(View.GONE, vh.row.btnStart.getVisibility());
        assertEquals(View.VISIBLE, vh.row.btnStop.getVisibility());
        save(root, width, 780, name.replace("compare-", "") + "-expanded");
        vh.row.websiteCopyRow.performClick();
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
        assertEquals("localhost:25565", vh.row.tvAddress.getText().toString());
        vh.row.websiteCopyRow.performClick();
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
        vh.bind(list.get(1));
        assertEquals(View.GONE, vh.row.websiteQuickControls.getVisibility());
        assertEquals(View.VISIBLE, vh.row.btnStart.getVisibility());
        vh.bind(list.get(0));
        assertEquals(View.VISIBLE, vh.row.websiteQuickControls.getVisibility());
        rv.setVisibility(View.GONE);
        a.findViewById(R.id.tv_empty).setVisibility(View.VISIBLE);
        save(root, width, 780, name.replace("compare-", "") + "-empty");
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void homeScreens() throws Exception {
        home(390, "compare-home-light");
        home(390, "compare-home-dark");
        try (FileOutputStream out =
                new FileOutputStream(
                        new File(System.getProperty("koda.preview.dir"), "android-home.png"))) {
            pair.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    @Test
    @Config(qualifiers = "de-w320dp-h720dp-mdpi")
    public void smallHome() throws Exception {
        home(320, "home-large");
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
        prefs.edit().putBoolean(ServerTabsTheme.PREFERENCE, true).commit();
        assertTrue(WebsiteDesign.isActive(server));
        assertFalse(WebsiteDesign.isActive(home));
        assertFalse(WebsiteDesign.isActive(a));
        prefs.edit().putBoolean(WebsiteDesign.PREFERENCE, true).commit();
        assertTrue(WebsiteDesign.isActive(home));
        prefs.edit().putBoolean(ServerTabsTheme.PREFERENCE, false).commit();
        assertTrue(WebsiteDesign.isActive(server));
        assertTrue(WebsiteDesign.isActive(home));
        prefs.edit().clear().commit();
        field.set(null, null);
    }

    void panels(int width, String name) throws Exception {
        if (name.contains("small")) RuntimeEnvironment.setFontScale(1.25f);
        setup();
        File rootDir = new File(a.getFilesDir(), "servers/Willow SMP");
        rootDir.mkdirs();
        ServerInstance srv =
                new ServerInstance(
                        "fixture",
                        "Willow SMP",
                        ServerInstance.Type.PAPER,
                        "1.21.8",
                        1536,
                        25565,
                        rootDir.toString());
        srv.ramUsageMB = 950;
        srv.ramMeasured = true;
        srv.currentTps = 19.8f;
        srv.lastTpsSampleAt = System.currentTimeMillis();
        srv.onlinePlayers = 4;
        seedFaces(srv);
        srv.state = ServerInstance.State.ONLINE;
        ViewStub stub = a.findViewById(R.id.dashboard_stub);
        WebsiteDesign design =
                new WebsiteDesign(a, WebsiteDesign.inflate(a, stub, !name.contains("dark")), srv);
        ServerTabsTheme theme = new ServerTabsTheme(a);
        TabLayout tabs = a.findViewById(R.id.tabs);
        WebsiteDesign.addTab(tabs, a.getText(R.string.website_overview));
        WebsiteDesign.addTab(tabs, a.getText(R.string.tab_console));
        WebsiteDesign.addTab(tabs, a.getText(R.string.tab_files));
        WebsiteDesign.addTab(tabs, "Plugins");
        WebsiteDesign.addTab(tabs, a.getText(R.string.tab_settings));
        text(R.id.tv_title, srv.getName());
        text(R.id.tv_ver_info, WebsiteServerUi.version(srv));
        text(R.id.tv_java_info, "OpenJDK 21");
        text(R.id.tv_uptime, "10:34:17");
        text(R.id.tv_join_addr, srv.getJoinAddress());
        text(R.id.tv_files_root, a.getString(R.string.mobile_files));
        text(R.id.tv_java_runtime, a.getString(R.string.java_runtime_auto, 21));
        text(R.id.tv_start_jar, a.getString(R.string.sd_start_jar_auto_value));
        text(R.id.tv_run_script, a.getString(R.string.run_script_default));
        text(R.id.tv_settings_ram, "1.5 GB");
        text(
                R.id.tv_version_current,
                a.getString(R.string.version_switch_current_label, srv.getVersion()));
        a.<SeekBar>findViewById(R.id.seek_settings_ram).setProgress(35);
        a.<android.widget.CompoundButton>findViewById(R.id.switch_bedrock).setChecked(true);
        a.findViewById(R.id.btn_restart).setEnabled(true);
        a.findViewById(R.id.btn_stop).setEnabled(true);
        design.bindState(WebsiteServerUi.Status.ONLINE);
        design.bindLive(srv);
        theme.addPluginModes(
                sel -> {
                    a.findViewById(R.id.ll_plugin_install)
                            .setVisibility(sel == 0 ? View.VISIBLE : View.GONE);
                    a.findViewById(R.id.ll_plugin_installed)
                            .setVisibility(sel == 1 ? View.VISIBLE : View.GONE);
                });
        for (int id : new int[] {R.id.spinner_difficulty, R.id.spinner_gamemode}) {
            Spinner spinner = a.findViewById(id);
            spinner.setAdapter(
                    new ArrayAdapter<String>(
                            a,
                            R.layout.item_mobile_server_choice,
                            new String[] {id == R.id.spinner_gamemode ? "survival" : "normal"}));
        }
        theme.apply(srv);
        assertEquals(
                srv.getServerDir(),
                ((TextView) a.findViewById(R.id.mobile_server_path)).getText().toString());
        android.text.SpannableStringBuilder log = new android.text.SpannableStringBuilder();
        for (String line :
                new String[] {
                    "[09:14:32 INFO]: Starting Minecraft server version 1.21.8",
                    "[09:14:33 INFO]: Loading properties",
                    "[09:14:34 INFO]: Starting Minecraft server on *:25565",
                    "[09:14:35 INFO]: Preparing level \"world\"",
                    "[09:14:37 INFO]: Preparing spawn area: 85%",
                    "[09:14:38 INFO]: Done (6.521s)! For help, type \"help\"",
                    "[09:20:45 INFO]: Mika joined the game",
                    "[09:23:51 INFO]: Finn joined the game",
                    "> list",
                    "[09:25:00 INFO]: There are 2 of a max of 20 players online: Mika, Finn"
                }) {
            log.append(
                    line + "\n",
                    new android.text.style.ForegroundColorSpan(theme.logColor(line)),
                    33);
        }
        a.<TextView>findViewById(R.id.tv_log).setText(log);
        LinearLayout files = a.findViewById(R.id.layout_files);
        for (String file :
                new String[] {
                    "config",
                    "libraries",
                    "logs",
                    "plugins",
                    "versions",
                    "world",
                    "world_nether",
                    "world_the_end",
                    "banned-ips.json",
                    "bukkit.yml",
                    "eula.txt",
                    "paper-1.21.8.jar",
                    "server.properties",
                    "whitelist.json"
                }) {
            File f = new File(rootDir, file);
            if (file.contains(".")) {
                try (FileOutputStream fileout = new FileOutputStream(f)) {
                    fileout.write(new byte[3142]);
                }
            } else f.mkdirs();
            files.addView(theme.fileRow(files, f, false, ""));
        }
        LinearLayout jars = a.findViewById(R.id.ll_jars);
        a.findViewById(R.id.tv_jars_empty).setVisibility(View.GONE);
        String[] plugins = {
            "WorldEdit", "EssentialsX", "LuckPerms", "ViaVersion", "Multiverse-Core", "CoreProtect"
        };
        String[] desc = {
            "Edit the world in-game with tools for building and terrain.",
            "Moderation tools, homes and warps for your server.",
            "A permissions manager for Minecraft servers.",
            "Allow newer clients to join your server.",
            "Create and manage multiple worlds.",
            "Block logging, rollback and restoration."
        };
        for (int i = 0; i < plugins.length; i++) {
            View item = a.getLayoutInflater().inflate(R.layout.item_installed_jar, jars, false);
            theme.pluginRow(item, true);
            item.<TextView>findViewById(R.id.tv_jar_name).setText(plugins[i]);
            item.<TextView>findViewById(R.id.tv_jar_desc).setText(desc[i]);
            item.<TextView>findViewById(R.id.tv_jar_version).setText("1.2.0");
            item.<android.widget.CompoundButton>findViewById(R.id.switch_jar_enabled)
                    .setChecked(i % 3 != 2);
            jars.addView(item);
        }
        RecyclerView rv = a.findViewById(R.id.rv_plugins);
        rv.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(a));
        rv.setAdapter(
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                        View item =
                                a.getLayoutInflater()
                                        .inflate(R.layout.item_modrinth_project, parent, false);
                        theme.pluginRow(item, false);
                        return new RecyclerView.ViewHolder(item) {};
                    }

                    public int getItemCount() {
                        return plugins.length;
                    }

                    public void onBindViewHolder(RecyclerView.ViewHolder holder, int i) {
                        holder.itemView
                                .<TextView>findViewById(R.id.tv_project_title)
                                .setText(plugins[i]);
                        holder.itemView
                                .<TextView>findViewById(R.id.tv_project_author)
                                .setText("Modrinth");
                        holder.itemView
                                .<TextView>findViewById(R.id.tv_project_desc)
                                .setText(desc[i]);
                    }
                });
        final int[] ids = {
            R.id.panel_dash,
            R.id.panel_console,
            R.id.panel_files,
            R.id.panel_plugins,
            R.id.panel_settings
        };
        View root = ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        for (int i = 0; i < ids.length; i++) {
            for (int j = 0; j < ids.length; j++)
                a.findViewById(ids[j]).setVisibility(i == j ? View.VISIBLE : View.GONE);
            tabs.getTabAt(i).select();
            Shadows.shadowOf(android.os.Looper.getMainLooper())
                    .idleFor(java.time.Duration.ofMillis(450));
            save(root, width, 780, name + i);
            eu.kodanetwork.mchost.util.ButtonMetrics.trim(
                    root, a.getResources().getDisplayMetrics().density);
            save(root, width, 780, name + i);
            assertEquals(i, tabs.getSelectedTabPosition());
            assertTrue(a.findViewById(ids[i]).getHeight() > 0);
            assertTrue(a.findViewById(ids[i]).isShown());
            if (i == 3) {
                TabLayout sub = a.findViewById(R.id.mobile_addon_modes);
                sub.getTabAt(1).select();
                assertTrue(jars.isShown());
                assertFalse(rv.isShown());
                save(root, width, 780, name + "-jars");
                sub.getTabAt(0).select();
                assertTrue(rv.isShown());
            }
        }
        ScrollView settings = a.findViewById(R.id.panel_settings);
        for (int id :
                new int[] {
                    R.id.card_settings_network,
                    R.id.card_settings_gameplay,
                    R.id.card_settings_controls
                }) {
            settings.scrollTo(
                    0,
                    a.findViewById(id).getTop()
                            - (int) (36 * a.getResources().getDisplayMetrics().density));
            save(root, width, 780, name + "-" + a.getResources().getResourceEntryName(id));
        }
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void tabsLight() throws Exception {
        panels(390, "tabs-light");
    }

    @Test
    @Config(qualifiers = "en-w390dp-h844dp-xxhdpi")
    public void tabsDark() throws Exception {
        panels(390, "tabs-dark");
    }

    @Test
    @Config(qualifiers = "de-w320dp-h720dp-mdpi")
    public void tabsSmall() throws Exception {
        panels(320, "tabs-small");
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
            CompoundButton mobile = dev.findViewById(R.id.switch_dev_server_tabs);
            assertNotNull(mobile);
            CompoundButton web = dev.findViewById(R.id.switch_dev_website);
            assertNotNull(web);
            assertFalse(mobile.isChecked());
            mobile.performClick();
            assertTrue(mobile.isChecked());
            assertFalse(web.isChecked());
        }
    }
}
