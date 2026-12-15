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
import eu.kodanetwork.mchost.util.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MainLayoutTest {
    AppCompatActivity a;

    void text(int id, String label) {
        ((TextView) a.findViewById(id)).setText(label);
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

    void screens(String mode, int width, String prefix) throws Exception {
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork);
        java.lang.reflect.Field field =
                eu.kodanetwork.mchost.App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        android.content.SharedPreferences prefs = a.getSharedPreferences("tabs-test", 0);
        field.set(null, prefs);
        prefs.edit().clear().putString("app_theme", "modern").putString("theme_mode", mode).apply();
        for (int id :
                new int[] {
                    R.layout.activity_main,
                    R.layout.activity_server_detail,
                    R.layout.activity_create_server,
                    R.layout.activity_create_database,
                    R.layout.activity_settings
                }) {
            a.setContentView(id);
            View root = a.findViewById(android.R.id.content);
            String label = "classic" + prefix + mode;
            if (id == R.layout.activity_main) {
                HomeActions.bind(a);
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
                        "1.21.8", "1.21.11", "1.20.1", "1.21.4", "1.21.8", "3.4.0", "1.21",
                        "1.21.4", "1.20.1"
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
                    for (int n = 0; n < srv.onlinePlayers; n++)
                        srv.onlinePlayerNames.add("Player" + n);
                    srv.state =
                            running
                                    ? ServerInstance.State.ONLINE
                                    : i == 2
                                            ? ServerInstance.State.STARTING
                                            : ServerInstance.State.OFFLINE;
                    list.add(srv);
                }
                ServerCardAdapter adapter = new ServerCardAdapter(a, (s, origin) -> {});
                rv.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(a));
                rv.setAdapter(adapter);
                adapter.setData(list);
                text(R.id.tv_footer_count, "9" + a.getString(R.string.server_plural));
                label += "home";
            } else if (id == R.layout.activity_server_detail) {
                ((ViewStub) a.findViewById(R.id.dashboard_stub)).inflate();
                TabLayout tabs = a.findViewById(R.id.tabs);
                for (int res :
                        new int[] {
                            R.string.tab_dashboard,
                            R.string.tab_console,
                            R.string.tab_files,
                            R.string.tab_settings
                        }) tabs.addTab(tabs.newTab().setText(res));
                if (!"light".equals(mode)) tabs.addTab(tabs.newTab().setText("Plugins"), 3, false);
                text(R.id.tv_title, "Willow SMP");
                text(R.id.tv_badge, a.getString(R.string.status_online));
                text(R.id.tv_join_addr, "willow-smp.kodanetwork.eu");
                text(R.id.tv_ver_info, "Paper 1.21.8");
                text(R.id.tv_ram_info, "0.9 / 1.5 GB");
                text(R.id.tv_java_info, "OpenJDK 21");
                text(R.id.tv_players, "4 / 20");
                text(R.id.tv_uptime, "10:34:17");
                a.findViewById(R.id.btn_start).setEnabled(false);
                for (int b : new int[] {R.id.btn_restart, R.id.btn_stop})
                    a.findViewById(b).setEnabled(true);
                ((TextView) a.findViewById(R.id.tv_badge)).setTextColor(0xff69781d);
                label += "server";
            } else
                label +=
                        id == R.layout.activity_settings
                                ? "settings"
                                : id == R.layout.activity_create_server ? "create" : "database";
            if (id == R.layout.activity_server_detail) {
                ((TextView) a.findViewById(R.id.tv_players))
                        .setText(a.getString(R.string.players_count_format, 4, 20));
            }
            ThemeHelper.apply(a);
            Shadows.shadowOf(android.os.Looper.getMainLooper())
                    .idleFor(java.time.Duration.ofMillis(260));
            save(root, width, 810, label);
            ButtonMetrics.trim(root, a.getResources().getDisplayMetrics().density);
            if (id == R.layout.activity_server_detail) {
                save(root, width, 810, label);
                assertEquals(
                        0f, ((TextView) a.findViewById(R.id.tv_title)).getShadowRadius(), 0.001f);
                assertTrue(
                        a.findViewById(R.id.app_top_bar).getBackground()
                                instanceof android.graphics.drawable.ColorDrawable);
                int[] panels = {
                    R.id.panel_dash,
                    R.id.panel_console,
                    R.id.panel_files,
                    R.id.panel_plugins,
                    R.id.panel_settings
                };
                text(
                        R.id.tv_log,
                        "[10:30:22 INFO] Loading properties\n"
                            + "[10:30:24 INFO] Preparing level world\n"
                            + "[10:30:27 INFO] Done (2.628s)! For help, type help");
                text(R.id.tv_files_root, "Willow SMP");
                text(R.id.tv_settings_ram, "1.5 GB");
                text(R.id.tv_start_jar, a.getString(R.string.sd_start_jar_auto_value));
                text(R.id.tv_run_script, a.getString(R.string.run_script_default));
                for (int i = 1; i < 5; i++) {
                    for (int panel : panels)
                        a.findViewById(panel)
                                .setVisibility(panel == panels[i] ? View.VISIBLE : View.GONE);
                    TabLayout tabs = a.findViewById(R.id.tabs);
                    tabs.selectTab(tabs.getTabAt(i), false);
                    save(root, width, 810, label + i);
                }
            } else {
                save(root, width, 810, label);
                if (id == R.layout.activity_main) {
                    assertTrue(
                            a.findViewById(R.id.main_top_bar).getBackground()
                                    instanceof android.graphics.drawable.ColorDrawable);
                    assertNull(a.findViewById(R.id.fab_add_db));
                    assertNull(a.findViewById(R.id.btn_support_main));
                    assertNull(a.findViewById(R.id.btn_debug_log));
                    assertTrue(
                            a.findViewById(R.id.btn_more).getWidth()
                                    >= 48 * a.getResources().getDisplayMetrics().density);
                    View fab = a.findViewById(R.id.fab_add);
                    RecyclerView list = a.findViewById(R.id.rv);
                    View row = list.getChildAt(0).findViewById(R.id.container_main);
                    assertTrue(
                            row.getBackground() instanceof android.graphics.drawable.ColorDrawable);
                    assertEquals(list.getWidth(), row.getWidth());
                    assertEquals(0, row.getTop());
                    assertEquals(row.getHeight(), list.getChildAt(1).getTop());
                    float radius = 10f * a.getResources().getDisplayMetrics().density;
                    for (View v : new View[] {row.findViewById(R.id.btn_action)}) {
                        com.google.android.material.button.MaterialButton btn =
                                (com.google.android.material.button.MaterialButton) v;
                        assertEquals(
                                radius,
                                btn.getShapeAppearanceModel()
                                        .getTopLeftCornerSize()
                                        .getCornerSize(
                                                new RectF(0, 0, v.getWidth(), v.getHeight())),
                                0.5f);
                    }
                    assertNull(row.findViewById(R.id.status_line));
                    assertTrue(a.findViewById(R.id.btn_more).performClick());
                    Shadows.shadowOf(android.os.Looper.getMainLooper())
                            .idleFor(java.time.Duration.ofMillis(610));
                    android.app.Dialog menu =
                            org.robolectric.shadows.ShadowDialog.getLatestDialog();
                    assertTrue(menu.isShowing());
                    save(menu.getWindow().getDecorView(), width, 810, label + "menu");
                    View db = menu.findViewById(R.id.fab_add_db);
                    assertTrue(db.isEnabled() && db.isClickable() && db.getAlpha() < 1f);
                    if (fab instanceof TextView) {
                        assertEquals(1, ((TextView) fab).getLineCount());
                    } else {
                        assertTrue(
                                fab instanceof
                                        eu.kodanetwork.mchost.ui.widget.HomeBottomDock);
                    }
                    assertTrue(db.performClick());
                    assertFalse(menu.isShowing());
                    Shadows.shadowOf(android.os.Looper.getMainLooper())
                            .idleFor(java.time.Duration.ofMillis(380));
                    android.app.Dialog dialog =
                            org.robolectric.shadows.ShadowDialog.getLatestDialog();
                    assertTrue(
                            dialog
                                    instanceof
                                    com.google.android.material.bottomsheet.BottomSheetDialog);
                    assertTrue(dialog.isShowing());
                    assertEquals(
                            a.getString(R.string.database_creation_disabled),
                            ((TextView) dialog.findViewById(R.id.database_notice_message))
                                    .getText()
                                    .toString());
                    assertNull(Shadows.shadowOf(a).getNextStartedActivity());
                    save(dialog.getWindow().getDecorView(), width, 810, label + "notice");
                    assertTrue(dialog.findViewById(R.id.database_notice_close).performClick());
                    Shadows.shadowOf(android.os.Looper.getMainLooper())
                            .idleFor(java.time.Duration.ofMillis(380));
                    assertFalse(dialog.isShowing());
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h800dp-mdpi")
    public void pl() throws Exception {
        screens("light", 360, "pol");
    }

    @Test
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-xxhdpi")
    public void zh() throws Exception {
        screens("dark", 390, "chn");
    }

    @Test
    public void dark() throws Exception {
        screens("dark", 390, "main");
    }

    @Test
    public void light() throws Exception {
        screens("light", 390, "main");
    }

    @Test
    @Config(qualifiers = "de-w320dp-h720dp-mdpi")
    public void german() throws Exception {
        RuntimeEnvironment.setFontScale(1.25f);
        screens("dark", 320, "ger");
    }
}
