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
import eu.kodanetwork.mchost.ui.widget.KodaSeekBar;
import eu.kodanetwork.mchost.ui.widget.SegmentedSlider;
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

    private android.content.SharedPreferences prepare(String mode) throws Exception {
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork);
        java.lang.reflect.Field field =
                eu.kodanetwork.mchost.App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        android.content.SharedPreferences prefs = a.getSharedPreferences("tabs-test", 0);
        field.set(null, prefs);
        prefs.edit().clear().putString("app_theme", "modern").putString("theme_mode", mode).apply();
        return prefs;
    }

    void screens(String mode, int width, String prefix) throws Exception {
        prepare(mode);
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
                ServerActionStyle.setLoading(a.findViewById(R.id.btn_start), a.findViewById(R.id.pb_start_spin), false);
                ServerActionStyle.setLoading(a.findViewById(R.id.btn_restart), a.findViewById(R.id.pb_restart_spin), false);
                ServerActionStyle.setLoading(a.findViewById(R.id.btn_stop), a.findViewById(R.id.pb_stop_spin), false);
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
            if (id == R.layout.activity_settings) {
                SegmentedSlider theme = a.findViewById(R.id.container_theme);
                theme.select(mode.equals("light") ? 1 : 0, false);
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
                    assertNotNull(row.getBackground());
                    assertEquals(list.getWidth() - list.getPaddingLeft() - list.getPaddingRight(), row.getWidth());
                    assertTrue(list.getChildAt(1).getTop() >= list.getChildAt(0).getBottom());
                    View line = row.findViewById(R.id.status_line);
                    assertNotNull(line);
                    assertEquals(View.VISIBLE, line.getVisibility());
                    assertTrue(line.getHeight() > 0);
                    assertEquals(row.getHeight(), line.getBottom());
                    assertEquals(row.getWidth(), line.getWidth());
                    for (int actionId : new int[]{R.id.btn_start_action, R.id.btn_restart_action, R.id.btn_stop_action}) {
                        View action = row.findViewById(actionId);
                        assertNotNull(action);
                        assertTrue(action.getWidth() > 0 && action.getHeight() > 0);
                        assertTrue(action.getWidth() >= action.getHeight());
                    }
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

    private static void assertNeutral(int color) {
        int max = Math.max(Color.red(color), Math.max(Color.green(color), Color.blue(color)));
        int min = Math.min(Color.red(color), Math.min(Color.green(color), Color.blue(color)));
        assertTrue("Unexpected tint #" + Integer.toHexString(color), max - min <= 10);
    }

    private static Bitmap drawSlider(View slider, int width) {
        assertEquals(34, slider.getLayoutParams().height);
        slider.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(34, View.MeasureSpec.EXACTLY));
        slider.layout(0, 0, width, 34);
        Bitmap bitmap = Bitmap.createBitmap(width, 34, Bitmap.Config.ARGB_8888);
        slider.draw(new Canvas(bitmap));
        return bitmap;
    }

    @Test public void slidersUseTheSameHeightAndReadableSelectionAfterResize() throws Exception {
        for (String mode : new String[]{"dark", "light"}) {
            for (String skin : new String[]{"classic", "dev_material3_enabled", "dev_mono_skin_enabled"}) {
                prepare(mode).edit().putBoolean(skin, true).putString("m3_color_mode", "custom")
                        .putInt("m3_custom_color", 0xFF0099DD).apply();
                boolean m3 = "dev_material3_enabled".equals(skin);
                if (m3) Material3ThemeHelper.applyTheme(a);
                a.setContentView(m3 ? R.layout.activity_settings_m3 : R.layout.activity_settings);
                ThemeHelper.apply(a);
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(260));
                for (int id : new int[]{R.id.container_theme, R.id.container_style, R.id.container_timeout,
                        R.id.container_m3_color_mode}) {
                    SegmentedSlider slider = a.findViewById(id);
                    slider.select(1, false);
                    for (int width : new int[]{313, 238}) {
                        Bitmap pixels = drawSlider(slider, width);
                        for (int i = 0; i < slider.getChildCount(); i++) {
                            TextView item = (TextView) slider.getChildAt(i);
                            int background = pixels.getPixel((item.getLeft() + item.getRight()) / 2, 4);
                            assertEquals(i == 1, item.isSelected());
                            if (i != 1) assertNeutral(background);
                            assertTrue(mode + " " + skin + " " + item.getText(),
                                    androidx.core.graphics.ColorUtils.calculateContrast(
                                            item.getCurrentTextColor(), background) >= 4.5);
                        }
                    }
                }
            }
        }
    }

    @Test public void ordinarySheetsKeepSliderAndFieldBackgroundsDistinctInBothModes() throws Exception {
        for (String mode : new String[]{"dark", "light"}) {
            prepare(mode);
            boolean light = mode.equals("light");
            KodaSheet sheet = KodaSheet.create(a, "Backups");
            int[] choice = {-1};
            SegmentedSlider slider = sheet.addSlider(new String[]{"Off", "Daily", "On stop"}, 1, i -> choice[0] = i);
            EditText field = sheet.field("5", "Keep", true);
            sheet.add(field, 44);
            sheet.show();
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(610));
            assertEquals(34, slider.getHeight());
            assertEquals(44, field.getHeight());
            int surface = shapeColor(sheet.root);
            assertEquals(light ? Color.WHITE : a.getColor(R.color.card_surface), surface);
            assertEquals(a.getColor(light ? R.color.card_inset_light : R.color.card_inset), shapeColor(slider));
            assertEquals(shapeColor(field), shapeColor(slider));
            assertNotEquals(surface, shapeColor(slider));
            assertTrue(slider.getChildAt(1).isSelected());
            assertEquals(-1, choice[0]);
            assertTrue(slider.getChildAt(2).performClick());
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
            assertEquals(2, choice[0]);
            assertTrue(slider.getChildAt(2).isSelected());
            assertFalse(slider.getChildAt(1).isSelected());
            save(sheet.sheet.getWindow().getDecorView(), 390, 810, "slider-sheet-" + mode);
            sheet.sheet.dismiss();
        }
    }

    private static int shapeColor(View view) {
        return ((android.graphics.drawable.GradientDrawable) view.getBackground()).getColor().getDefaultColor();
    }

    @Test public void continuousSlidersAndWizardControlsShareTheAppDimensions() throws Exception {
        for (String mode : new String[]{"dark", "light"}) {
            prepare(mode);
            for (int layout : new int[]{R.layout.activity_create_server, R.layout.activity_server_detail,
                    R.layout.activity_server_detail_terminal, R.layout.activity_server_detail_m3}) {
                boolean m3 = layout == R.layout.activity_server_detail_m3;
                eu.kodanetwork.mchost.App.getPrefs(a).edit().putBoolean("dev_material3_enabled", m3).apply();
                if (m3) Material3ThemeHelper.applyTheme(a);
                a.setContentView(layout);
                boolean create = layout == R.layout.activity_create_server;
                if (create) {
                    SegmentedSlider domain = a.findViewById(R.id.container_domain);
                    SegmentedSlider backup = a.findViewById(R.id.backup_slider);
                    drawSlider(domain, 324);
                    backup.select(1, false);
                    Bitmap fill = drawSlider(backup, 324);
                    assertEquals(fill.getPixel(54, 4), fill.getPixel(162, 4));
                    assertNotEquals(fill.getPixel(54, 4), fill.getPixel(270, 4));
                }
                int[] ids = create
                        ? new int[]{R.id.sb_pregen_inline, R.id.seek_ram, R.id.sb_backup_keep,
                                R.id.sb_max_players, R.id.sb_view_distance}
                        : new int[]{R.id.seek_settings_ram, R.id.sb_view_distance, R.id.sb_sim_distance};
                for (int id : ids) {
                    KodaSeekBar bar = a.findViewById(id);
                    bar.setProgress(bar.getMax() / 2);
                    Bitmap rendered = drawSlider(bar, 300);
                    assertNeutral(rendered.getPixel(50, 5));
                    assertEquals(bar.getProgressTintList().getDefaultColor(), rendered.getPixel(70, 17));
                    assertEquals(bar.getProgressBackgroundTintList().getDefaultColor(), rendered.getPixel(230, 17));
                    assertEquals(bar.getMax() / 2, bar.getProgress());
                    int rail = bar.getProgressBackgroundTintList().getDefaultColor();
                    assertNeutral(rail);
                    assertEquals(a.getColor(mode.equals("dark") ? R.color.slider_rail : R.color.slider_rail_light), rail);
                    assertNotEquals(rail, bar.getProgressTintList().getDefaultColor());
                }
            }
        }
    }

    @Test public void serverCardsKeepNeutralSurfacesAndReadableActionsOnRebind() throws Exception {
        for (String mode : new String[]{"dark", "light"}) {
            prepare(mode).edit().putString("theme_color", "#FF00DD").apply();
            boolean light = mode.equals("light");
            ServerInstance server = new ServerInstance("fixture", "Willow", ServerInstance.Type.PAPER,
                    "1.21.8", 1536, 25565, a.getFilesDir().toString());
            ServerCardAdapter adapter = new ServerCardAdapter(a, (s, origin) -> {});
            adapter.setData(java.util.List.of(server));
            RecyclerView list = new RecyclerView(a);
            list.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(a));
            var holder = adapter.onCreateViewHolder(list, 0);
            View row = holder.itemView;
            TextView start = row.findViewById(R.id.btn_start_action);
            ProgressBar spinner = row.findViewById(R.id.pb_start_spin);
            for (var state : new ServerInstance.State[]{ServerInstance.State.STARTING, ServerInstance.State.OFFLINE}) {
                server.state = state;
                adapter.onBindViewHolder(holder, 0);
                assertEquals(state == ServerInstance.State.STARTING ? View.VISIBLE : View.GONE, spinner.getVisibility());
                int fill = ((android.graphics.drawable.ColorDrawable) row.findViewById(R.id.container_main)
                        .getBackground()).getColor();
                assertEquals(light ? Color.WHITE : a.getColor(R.color.card_surface), fill);
                assertNeutral(fill);
                ImageView icon = row.findViewById(R.id.iv_server_icon);
                int tint = a.getColor(light ? R.color.card_icon_light : R.color.card_icon);
                assertNeutral(tint);
                assertEquals(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_ATOP), icon.getColorFilter());
            }
            int fill = ((android.graphics.drawable.GradientDrawable) start.getBackground()).getColor().getDefaultColor();
            int base = light ? Color.WHITE : a.getColor(R.color.card_surface);
            int background = androidx.core.graphics.ColorUtils.compositeColors(fill, base);
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(start.getCurrentTextColor(), background) >= 4.5);
            assertEquals(start.getCurrentTextColor(), spinner.getIndeterminateTintList().getDefaultColor());
            assertEquals(0xFFA1A1AA, ((android.graphics.drawable.ColorDrawable) row.findViewById(R.id.status_line)
                    .getBackground()).getColor());
        }
    }

    @Test public void alternateServerCardsUseNeutralDefaults() throws Exception {
        for (String design : new String[]{"dev_v2_cards_dark", "dev_material3_enabled", "dev_website_design"}) {
            prepare("dark").edit().putBoolean(design, true).putString("m3_color_mode", "custom")
                    .putInt("m3_custom_color", 0xFFFF6B00).apply();
            if (design.equals("dev_material3_enabled")) Material3ThemeHelper.applyTheme(a);
            var servers = java.util.List.of(new ServerInstance("fixture", "Willow", ServerInstance.Type.PAPER,
                    "1.21.8", 1536, 25565, a.getFilesDir().toString()));
            RecyclerView list = new RecyclerView(a);
            list.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(a));
            View row;
            if (design.equals("dev_website_design")) {
                var adapter = new WebsiteServerAdapter(a, servers, s -> {});
                var holder = adapter.onCreateViewHolder(list, 0);
                adapter.onBindViewHolder(holder, 0);
                row = holder.itemView;
                ImageView icon = row.findViewById(R.id.iv_server_icon);
                assertEquals(new PorterDuffColorFilter(a.getColor(R.color.card_icon), PorterDuff.Mode.SRC_ATOP),
                        icon.getColorFilter());
            } else {
                var adapter = new ServerCardAdapter(a, (s, origin) -> {});
                adapter.setData(servers);
                var holder = adapter.onCreateViewHolder(list, 0);
                adapter.onBindViewHolder(holder, 0);
                row = holder.itemView;
                var face = row.findViewById(R.id.container_main).getBackground();
                assertNeutral(face instanceof android.graphics.drawable.ColorDrawable flat
                        ? flat.getColor() : ((android.graphics.drawable.GradientDrawable) face).getColor().getDefaultColor());
                TextView start = row.findViewById(R.id.btn_action);
                assertNeutral(start.getBackgroundTintList().getDefaultColor());
            }
            row.animate().cancel();
            row.setAlpha(1f);
            row.setTranslationY(0);
            save(row, 390, 288, "card-" + design);
        }
    }

    @Test public void customMaterialSeedsChangeActionsAndLeaveCardsNeutral() throws Exception {
        for (String mode : new String[]{"dark", "light"}) {
            var prefs = prepare(mode);
            prefs.edit().putBoolean("dev_material3_enabled", true).putString("m3_color_mode", "custom")
                    .putInt("m3_custom_color", 0xFFFF6B00).apply();
            var orange = Material3ThemeHelper.resolveRoles(a);
            prefs.edit().putInt("m3_custom_color", 0xFF006874).apply();
            var blue = Material3ThemeHelper.resolveRoles(a);
            assertNotEquals(orange.primary, blue.primary);
            assertEquals(orange.surfaceContainer, blue.surfaceContainer);
            assertNeutral(blue.surfaceContainer);
            assertNeutral(blue.surfaceContainerHigh);
            var card = new androidx.cardview.widget.CardView(a);
            Material3ThemeHelper.styleTree(card, blue);
            assertEquals(blue.surfaceContainer, card.getCardBackgroundColor().getDefaultColor());
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(blue.onSurfaceVariant, blue.surfaceContainer) >= 4.5);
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

    @Test public void filledInputsStayBorderlessOnFocus() throws Exception {
        for (String mode : new String[]{"light", "dark"}) {
            prepare(mode);
            for (int id : new int[]{R.drawable.input_bg, R.drawable.input_bg_active, R.drawable.input_field,
                    R.drawable.input_console_bg, R.drawable.console_input_bg, R.drawable.bg_input,
                    R.drawable.bg_input_field, R.drawable.bg_koda_field, R.drawable.bg_personal_input,
                    R.drawable.bg_chat_input_bar, R.drawable.sleek_input}) {
                EditText field = new EditText(a);
                field.setBackgroundResource(id);
                if (mode.equals("light")) ThemeHelper.applyLightSurface(field);
                for (boolean focused : new boolean[]{false, true}) {
                    if (focused) field.requestFocus();
                    var bg = field.getBackground();
                    Bitmap image = Bitmap.createBitmap(260, 56, Bitmap.Config.ARGB_8888);
                    bg.setBounds(0, 0, 260, 56);
                    bg.draw(new Canvas(image));
                    int fill = image.getPixel(130, 28);
                    String name = mode + " " + a.getResources().getResourceEntryName(id);
                    assertEquals(name, fill, image.getPixel(130, 0));
                    assertEquals(name, fill, image.getPixel(130, 55));
                    assertEquals(name, fill, image.getPixel(0, 28));
                    assertEquals(name, fill, image.getPixel(259, 28));
                }
            }
            eu.kodanetwork.mchost.App.getPrefs(a).edit().putBoolean("dev_material3_enabled", true).apply();
            Material3ThemeHelper.applyTheme(a);
            for (int layout : new int[]{R.layout.activity_create_db_m3, R.layout.activity_transfer_receiver}) {
                a.setContentView(layout);
                int boxes = checkMaterialFields(a.findViewById(android.R.id.content));
                assertEquals(layout == R.layout.activity_create_db_m3 ? 4 : 1, boxes);
            }
        }
    }

    private int checkMaterialFields(View view) {
        if (view instanceof com.google.android.material.textfield.TextInputLayout input) {
            assertEquals(com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_FILLED,
                    input.getBoxBackgroundMode());
            assertEquals(0, input.getBoxStrokeWidth());
            input.getEditText().requestFocus();
            assertEquals(0, input.getBoxStrokeWidthFocused());
            return 1;
        }
        int total = 0;
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) total += checkMaterialFields(group.getChildAt(i));
        return total;
    }
}
