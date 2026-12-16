// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.service.ServerWidgets;
import eu.kodanetwork.mchost.util.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.io.*;
import java.time.Duration;
import java.nio.file.Files;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(application=Application.class,sdk=35,qualifiers="de-w360dp-h760dp-mdpi",shadows=ServerToolsTest.Network.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DashboardToolsTest {
    private AppCompatActivity host;
    private SharedPreferences prefs;
    private ServerInstance server;

    @Before public void init() throws Exception {
        host=Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        host.setTheme(R.style.Theme_KodaNetwork);
        prefs=host.getSharedPreferences("dash-fixture",0);
        var field=App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null,prefs);
        prefs.edit().clear().commit();
        ServerToolsTest.Network.connected=false;
        server=new ServerInstance("fixture","Lindenhain",ServerInstance.Type.FORGE,"1.12.2",2048,29003,host.getFilesDir().getPath());
    }

    private Dialog latest() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(750));
        Dialog sheet=ShadowDialog.getLatestDialog();
        assertTrue(sheet.isShowing());
        return sheet;
    }
    private void save(View view,String name) throws Exception {
        Bitmap b=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(b));
        try(var stream=new FileOutputStream(new File(System.getProperty("koda.preview.dir"),name+".png"))) {
            b.compress(Bitmap.CompressFormat.PNG,100,stream);
        }
    }

    @Test public void colorRoundTripAndLegacyDowngradeAgreeWithPreview() throws Exception {
        String text="  &a你好 &fWhite\n<#223344>🌟 &x&1&2&3&4&5&6Blue";
        String serverText=MinecraftColors.toServerMotd(text,true);
        assertFalse(serverText.contains("\n"));
        Properties properties=new Properties();
        properties.load(new StringReader("motd="+serverText));
        assertEquals(MinecraftColors.serverText(text,true),properties.getProperty("motd"));
        assertEquals("  你好 White\n🌟 Blue",MinecraftColors.toSpannable(properties.getProperty("motd")).toString());
        assertFalse(MinecraftColors.serverText(text,false).contains("§x"));
        assertEquals("A🌟B",MinecraftColors.toSpannable(MinecraftColors.gradient("A🌟B",0xff000000,0xffffffff)).toString());
        assertFalse(MinecraftColors.supportsHex("1.12.2"));
        assertTrue(MinecraftColors.supportsHex("1.21.8"));
        assertTrue(MinecraftColors.supportsHex("26.1"));
    }

    @Test public void wizardAndServerSkinsShareDraftSelectionUndoAndCancel() throws Exception {
        for(int layout : new int[]{R.layout.activity_server_detail,R.layout.activity_server_detail_m3,
                R.layout.activity_server_detail_terminal,R.layout.activity_create_server}) {
            boolean m3=layout==R.layout.activity_server_detail_m3;
            prefs.edit().putBoolean("dev_material3_enabled",m3).commit();
            host.setTheme(m3 ? R.style.Theme_KodaNetwork_Material3 : R.style.Theme_KodaNetwork);
            host.setContentView(layout);
            EditText field=host.findViewById(R.id.et_motd);
            assertNotNull(field);
            MotdBuilder.attach(host,field,() -> false);
            field.setText("Hello world");
            field.setSelection(6,11);
            host.findViewById(R.id.motd_open).performClick();
            Dialog sheet=latest();
            EditText draft=sheet.findViewById(R.id.motd_draft);
            sheet.findViewById(R.id.motd_gradient_btn).performClick();
            assertTrue(draft.getText().toString().startsWith("Hello &#FF8738w"));
            assertEquals("Hello world",field.getText().toString());
            sheet.findViewById(R.id.motd_undo_btn).performClick();
            assertEquals("Hello world",draft.getText().toString());
            sheet.findViewById(R.id.motd_redo_btn).performClick();
            assertTrue(draft.getText().toString().contains("&#E17CFCd"));
            draft.setText("&6Lindenhain\n&fSurvival &8· &aOnline");
            if (layout==R.layout.activity_server_detail) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
                save(sheet.findViewById(R.id.tool_sheet),"motd-editor");
            }
            sheet.findViewById(R.id.motd_apply).performClick();
            assertEquals(draft.getText().toString(),field.getText().toString());
            assertEquals("Lindenhain\nSurvival · Online",((TextView)host.findViewById(R.id.tv_motd_preview)).getText().toString());
            host.findViewById(R.id.motd_open).performClick();
            Dialog cancel=latest();
            ((EditText)cancel.findViewById(R.id.motd_draft)).setText("Discard");
            cancel.cancel();
            assertEquals(draft.getText().toString(),field.getText().toString());
        }
    }

    @Test public void readNbtBackupAndHandleModernEquipmentWithoutBlankingSlots() throws Exception {
        File dat=new File(host.getCacheDir(),"test.dat");
        Files.write(dat.toPath(),new byte[]{10,0,0,7,0,1,65,127,-1,-1,-1});
        try (DataOutputStream out=new DataOutputStream(new GZIPOutputStream(new FileOutputStream(dat+"_old")))) {
            out.writeByte(10);out.writeUTF("");
            out.writeByte(9);out.writeUTF("Inventory");out.writeByte(10);out.writeInt(1);
            out.writeByte(1);out.writeUTF("Slot");out.writeByte(-106);
            out.writeByte(8);out.writeUTF("id");out.writeUTF("minecraft:torch");
            out.writeByte(1);out.writeUTF("Count");out.writeByte(32);
            out.writeByte(0);out.writeByte(0);
        }
        var snapshot=new PlayerInventory.Snapshot(dat);
        assertTrue(snapshot.backup);
        assertEquals(32,snapshot.items.get(-106).count);
        var modern=PlayerInventory.decode(Map.of("inventory",List.of(
                Map.of("slot",5,"item",Map.of("id","minecraft:bread","count",7)),
                Map.of("Slot",6,"id",5,"Count",4),Map.of("Slot",9,"id","minecraft:ender_pearl","count",16)),
                "equipment",Map.of("head",Map.of("id","example:silver_helmet","components",Map.of("minecraft:damage",4))),
                "EnderItems",List.of(Map.of("Slot",1,"id","minecraft:diamond","Count",5))));
        assertEquals(5,modern.size());
        assertEquals(4,modern.get(103).damage);
        assertEquals(7,modern.get(5).count);
        assertEquals("5",modern.get(6).id);
        assertEquals(5,modern.get(201).count);
        KodaSheet menu=KodaSheet.menu(host,"Alex","1 h 17 min");
        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        menu.add(body);
        PlayerInventory preview=new PlayerInventory(host,body);
        snapshot.items.putAll(modern);
        preview.render(snapshot);
        menu.showStyled();
        latest();
        save(menu.root,"inventory-offline");
        ArrayList<View> bread=new ArrayList<>();
        body.findViewsWithText(bread,"Bread",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        assertEquals(1,bread.size());
        View slot=bread.get(0);
        assertTrue(slot.getWidth()>0 && slot.getWidth()*9<=body.getWidth());
        preview.render(null);
        assertTrue(slot.isClickable());
        slot.performClick();
        assertTrue(latest()!=menu.sheet);
    }

    @Test public void quickAccessIsPresentEvenWhenLauncherDoesNotPin() throws Exception {
        Intent open=ServerWidgets.dashboard(host,server.getId());
        assertEquals(server.getId(),open.getStringExtra(ServerWidgets.OPEN));
        assertFalse(open.hasExtra("auto_start_server"));
        ServerQuickAccess.show(host,server);
        Dialog dialog=latest();
        assertTrue(dialog.findViewById(R.id.shortcut_widget).isShown());
        assertTrue(dialog.findViewById(R.id.shortcut_pin).isShown());
        assertTrue(dialog.findViewById(R.id.shortcut_fallback).isShown());
        assertTrue(dialog.findViewById(R.id.shortcut_settings).isShown());
        save(dialog.findViewById(R.id.tool_sheet),"quick-access");
    }

    @Test public void hyperOsAsksBeforePinAndKeepsPermissionChoiceAvailable() throws Exception {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi");
        ServerQuickAccess.show(host,server);
        Dialog dialog=latest();
        dialog.findViewById(R.id.shortcut_widget).performClick();
        Dialog ask=latest();
        assertNotSame(dialog,ask);
        assertTrue(ask.findViewById(R.id.widget_permissions).isShown());
        save(ask.findViewById(R.id.tool_sheet),"widget-permission");
        ask.findViewById(R.id.widget_permissions).performClick();
        Intent settings=shadowOf(host).getNextStartedActivity();
        assertEquals("miui.intent.action.APP_PERM_EDITOR",settings.getAction());
        assertEquals(host.getPackageName(),settings.getStringExtra("extra_pkgname"));
        assertTrue(ask.isShowing());
        ask.dismiss();
        dialog.findViewById(R.id.shortcut_pin).performClick();
        assertTrue(latest().findViewById(R.id.widget_permissions).isShown());
    }

    @Test public void testOptionsAreLocalOnlyAndAllSettingsLayoutsHaveNavigation() throws Exception {
        server.localTest=true;
        for(int layout:new int[]{R.layout.activity_server_detail,R.layout.activity_server_detail_m3,R.layout.activity_server_detail_terminal}) {
            boolean m3=layout==R.layout.activity_server_detail_m3;
            prefs.edit().putBoolean("dev_material3_enabled",m3).commit();
            host.setTheme(m3 ? R.style.Theme_KodaNetwork_Material3 : R.style.Theme_KodaNetwork);
            host.setContentView(layout);
            ServerSettingsSections.attach(host,server);
            assertNotNull(host.findViewById(R.id.settings_sections));
            assertEquals(View.GONE,host.findViewById(R.id.card_settings_network).getVisibility());
            assertNotNull(host.findViewById(R.id.card_settings_automation));
            assertNotNull(host.findViewById(R.id.card_settings_extras));
            host.findViewById(R.id.test_panel).performClick();
            Dialog dialog=latest();
            save(dialog.findViewById(R.id.tool_sheet),"local-test-settings");
            dialog.cancel();
        }
    }
    @Test public void menuMotionPreservesClickAndCancelsDuringScroll() {
        var button=new Button(host);
        int[] clicks={0};
        button.setOnClickListener(v -> clicks[0]++);
        host.setContentView(button,new ViewGroup.LayoutParams(200,100));
        ActionMotion.install(host.getWindow());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        int[] point={0,0};
        button.getLocationInWindow(point);
        int x=point[0]+40,y=point[1]+35;
        Window.Callback callback=host.getWindow().getCallback();
        assertTrue(callback instanceof ActionMotion);
        callback.dispatchTouchEvent(MotionEvent.obtain(0,0,MotionEvent.ACTION_DOWN,x,y,0));
        assertNotNull(button.getAnimation());
        callback.dispatchTouchEvent(MotionEvent.obtain(0,50,MotionEvent.ACTION_MOVE,x,y+100,0));
        assertNull(button.getAnimation());
        callback.dispatchTouchEvent(MotionEvent.obtain(0,80,MotionEvent.ACTION_CANCEL,x,y+100,0));
        assertEquals(0,clicks[0]);
        callback.dispatchTouchEvent(MotionEvent.obtain(200,200,MotionEvent.ACTION_DOWN,x,y,0));
        callback.dispatchTouchEvent(MotionEvent.obtain(200,270,MotionEvent.ACTION_UP,x,y,0));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        assertEquals(1,clicks[0]);
        prefs.edit().putBoolean("animations_enabled",false).commit();
        button.clearAnimation();
        callback.dispatchTouchEvent(MotionEvent.obtain(700,700,MotionEvent.ACTION_DOWN,x,y,0));
        assertNull(button.getAnimation());
        callback.dispatchTouchEvent(MotionEvent.obtain(700,740,MotionEvent.ACTION_UP,x,y,0));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        assertEquals(2,clicks[0]);
    }

    @Test public void localTexturesAreReadFromModResourcesWithoutAnInternetConnection() throws Exception {
        File mods=new File(host.getFilesDir(),"mods");
        mods.mkdirs();
        var stacks=PlayerInventory.decode(Map.of("Inventory",List.of(Map.of("Slot",0,"id","example:silver_helmet"))));
        try(var zip=new java.util.zip.ZipOutputStream(new FileOutputStream(new File(mods,"fixture.jar")))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("assets/example/textures/items/silver_helmet.png"));
            Bitmap sample=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888);
            sample.eraseColor(Color.CYAN);
            sample.compress(Bitmap.CompressFormat.PNG,100,zip);
            zip.closeEntry();
        }
        byte[] art=InventoryIcons.local(host.getFilesDir(),stacks.values()).get("example:silver_helmet");
        assertNotNull(art);
        assertEquals(Color.CYAN,BitmapFactory.decodeByteArray(art,0,art.length).getPixel(0,0));
    }

    @Test public void savedStatsDiscoverImportedPlayersAndAlwaysDisplayAHead() throws Exception {
        File root=new File(host.getFilesDir(),"saved-world");
        File stats=new File(root,"world/stats");
        stats.mkdirs();
        String id="257e9b18-48d3-11ef-b864-0242ac120002";
        Files.write(new File(root,"usercache.json").toPath(),("[{name:'Alex',uuid:'"+id+"'}]").getBytes("UTF-8"));
        Files.write(new File(stats,id+".json").toPath(),"{'stat.playOneMinute':20100,'stat.deaths':2}".getBytes("UTF-8"));
        ServerInstance local=new ServerInstance("local","Test",ServerInstance.Type.FORGE,"1.12.2",2048,29003,root.getPath());
        local.localTest=true;
        eu.kodanetwork.mchost.model.ServerRepo.get(host).add(local);
        var controller=Robolectric.buildActivity(ServerDetailActivity.class,
                new Intent(host,ServerDetailActivity.class).putExtra("id",local.getId())).setup();
        var detail=controller.get();
        detail.findViewById(R.id.btn_server_tools).performClick();
        Dialog tools=latest();
        ArrayList<View> entries=new ArrayList<>();
        tools.getWindow().getDecorView().findViewsWithText(entries,host.getString(R.string.tool_offline_stats),View.FIND_VIEWS_WITH_TEXT);
        assertEquals(1,entries.size());
        View row=entries.get(0);
        while (!row.hasOnClickListeners()) row=(View)row.getParent();
        row.performClick();
        for (int i=0;i<150 && ShadowDialog.getLatestDialog().findViewById(R.id.iv_row_player_head)==null;i++) {
            Thread.sleep(5);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(15));
        }
        Dialog saved=latest();
        ImageView head=saved.findViewById(R.id.iv_row_player_head);
        assertNotNull(head);
        assertNotNull(head.getDrawable());
        assertTrue(head.getWidth()>=32);
        save(saved.findViewById(R.id.tool_sheet),"player-saved");
        saved.dismiss();
        controller.pause().stop().destroy();
    }
    @Test public void savingMotdLeavesManuallyEditedPropertiesAlone() throws Exception {
        File root=new File(host.getFilesDir(),"properties-test");
        root.mkdirs();
        File props=new File(root,"server.properties");
        Files.write(props.toPath(),("server-ip=127.0.0.1\nserver-port=29008\nview-distance=3\n"+
                "simulation-distance=4\ncustom-property=ok\nmotd=Before\n").getBytes("UTF-8"));
        ServerInstance local=new ServerInstance("local-props","Test",ServerInstance.Type.FORGE,"1.12.2",2048,29008,root.getPath());
        local.localTest=true;
        local.setMotd("Before");
        eu.kodanetwork.mchost.model.ServerRepo.get(host).add(local);
        var controller=Robolectric.buildActivity(ServerDetailActivity.class,
                new Intent(host,ServerDetailActivity.class).putExtra("id",local.getId())).setup();
        var detail=controller.get();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
        EditText field=detail.findViewById(R.id.et_motd);
        field.setText("&bNew\n&#FFFF55世界");
        controller.pause();
        Properties saved=new Properties();
        try(FileInputStream in=new FileInputStream(props)) { saved.load(in); }
        assertEquals("3",saved.getProperty("view-distance"));
        assertEquals("4",saved.getProperty("simulation-distance"));
        assertEquals("ok",saved.getProperty("custom-property"));
        assertEquals("§bNew\n§e世界",saved.getProperty("motd"));
        assertEquals("&bNew\n&#FFFF55世界",local.getMotd());
        controller.stop().destroy();
    }

    @Test public void lightMotdEditorAndTestServerChooser() throws Exception {
        prefs.edit().putString("theme_mode","light").commit();
        host.setContentView(R.layout.activity_create_server);
        EditText field=host.findViewById(R.id.et_motd);
        MotdBuilder.attach(host,field,() -> true);
        field.setText("&6Lindenhain\n&fSurvival &8· &aOnline");
        host.findViewById(R.id.motd_open).performClick();
        Dialog editor=latest();
        save(editor.findViewById(R.id.tool_sheet),"motd-editor-light");
        editor.dismiss();
        TestServers.choose(host,server);
        Dialog dialog=latest();
        save(dialog.findViewById(R.id.tool_sheet),"test-copy-light");
    }
}
