// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import java.io.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(application=Application.class,sdk=35,qualifiers="de-w360dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ServerWidgetsTest {
    private Context ctx;
    private AppWidgetManager manager;
    private ServerInstance server;
    private long now;

    private SharedPreferences prefs;
    @Before public void init() throws Exception {
        ctx=RuntimeEnvironment.getApplication();
        manager=AppWidgetManager.getInstance(ctx);
        now=System.currentTimeMillis();
        prefs=ctx.getSharedPreferences("widget-fixture",0);
        prefs.edit().putBoolean("tos_accepted_v3",true).commit();
        var field=eu.kodanetwork.mchost.App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null,prefs);
        try(FileWriter out=new FileWriter(new File(ctx.getNoBackupFilesDir(),"widget-display.json"))) {
            out.write("[]");
        }
        server=new ServerInstance("server-b","Lindenhain",ServerInstance.Type.FORGE,"1.12.2",4096,29003,
                ctx.getFilesDir().getAbsolutePath());
    }

    private int widget() {
        return shadowOf(manager).createWidget(ServerWidgets.class,R.layout.server_widget);
    }

    @Test public void realPinCallbacksBindTwoDistinctInstancesEvenWhenDeliveredBackwards() throws Exception {
        shadowOf(manager).setRequestPinAppWidgetSupported(true);
        assertTrue(ServerWidgets.pinWidget(ctx,server));
        ServerInstance second=new ServerInstance("server-c","Birkenwald",ServerInstance.Type.FORGE,"1.12.2",
                2048,29004,ctx.getFilesDir().getAbsolutePath());
        assertTrue(ServerWidgets.pinWidget(ctx,second));
        java.util.List<Intent> pins=new java.util.ArrayList<>();
        for (Intent intent:shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents()) {
            if (intent.getData()!=null && "pin".equals(intent.getData().getAuthority())) pins.add(intent);
        }
        assertEquals(2,pins.size());
        ServerWidgets provider=new ServerWidgets();
        int a=pins.get(0).getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1);
        int b=pins.get(1).getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1);
        assertNotEquals(a,b);
        provider.onReceive(ctx,pins.get(1));
        provider.onReceive(ctx,pins.get(0));
        assertEquals("server-b",WidgetLinks.target(ctx,a));
        assertEquals("server-c",WidgetLinks.target(ctx,b));
    }

    @Test public void providerRendersSeparateTargetsAndNeverSwitchesToFirstAfterDeletion() throws Exception {
        int a=widget(),b=widget();
        WidgetLinks.bind(ctx,a,"server-a",false);
        WidgetLinks.bind(ctx,b,server.getId(),false);
        JSONObject first=ServerWidgets.snapshot(server,now).put("name","Test 1").put("id","server-a");
        server.state=ServerInstance.State.ONLINE;
        server.onlinePlayers=7;
        JSONObject second=ServerWidgets.snapshot(server,now);
        File file=new File(ctx.getNoBackupFilesDir(),"widget-display.json");
        try (FileWriter out=new FileWriter(file)) {
            out.write(new JSONArray().put(first).put(second).toString());
        }
        ServerWidgets provider=new ServerWidgets();
        provider.onUpdate(ctx,manager,new int[]{a,b});
        View one=shadowOf(manager).getViewFor(a);
        View two=shadowOf(manager).getViewFor(b);
        assertEquals("Test 1",text(one,R.id.widget_name));
        assertEquals(server.getName(),text(two,R.id.widget_name));
        assertEquals(ctx.getString(R.string.start),text(one,R.id.widget_power));
        assertEquals(ctx.getString(R.string.stop),text(two,R.id.widget_power));
        assertEquals("7 / 20",text(two,R.id.widget_players));
        try (FileWriter out=new FileWriter(file)) {
            out.write(new JSONArray().put(first).toString());
        }
        provider.onUpdate(ctx,manager,new int[]{a,b});
        View unbound=shadowOf(manager).getViewFor(b);
        assertEquals(ctx.getString(R.string.widget_choose),text(unbound,R.id.widget_status));
        assertEquals(View.GONE,unbound.findViewById(R.id.widget_power).getVisibility());
    }

    @Test public void twoWidgetsWithoutCallbackRemainIndependentAcrossRefresh() throws Exception {
        int first=widget();
        WidgetLinks.bind(ctx,first,"server-a",false);
        WidgetLinks.beginPin(ctx,"server-b",new int[]{first},now);
        int second=widget();
        ServerWidgets provider=new ServerWidgets();
        provider.onUpdate(ctx,manager,new int[]{second,first});
        assertEquals("server-a",WidgetLinks.target(ctx,first));
        assertEquals("server-b",WidgetLinks.target(ctx,second));
        // Removing the new widget must not apply its request to another widget.
        assertEquals("",WidgetLinks.resolve(ctx,88,new int[]{first,88},now));
        WidgetLinks.bind(ctx,second,"server-c",false);
        WidgetLinks.confirmed(ctx,second,"server-b","delayed");
        provider.onReceive(ctx,new Intent("miui.appwidget.action.APPWIDGET_UPDATE"));
        assertEquals("server-c",WidgetLinks.target(ctx,second));
        provider.onDeleted(ctx,new int[]{first});
        assertEquals("",WidgetLinks.target(ctx,first));
        assertEquals("server-c",WidgetLinks.target(ctx,second));
    }

    @Test public void anonymousAmbiguousAndExpiredPinsNeverGuessFirstServer() throws Exception {
        assertEquals("",WidgetLinks.resolve(ctx,3,new int[]{3},now));
        WidgetLinks.beginPin(ctx,"server-b",new int[]{3},now);
        assertEquals("",WidgetLinks.resolve(ctx,3,new int[]{3,4},now));
        assertEquals("",WidgetLinks.resolve(ctx,4,new int[]{3,4,5},now));
        assertEquals("",WidgetLinks.resolve(ctx,4,new int[]{3,4},now+120000));
        WidgetLinks.confirmed(ctx,4,"server-d","delayed");
        assertEquals("server-d",WidgetLinks.resolve(ctx,4,new int[]{3,4},now+120000));
    }

    @Test public void handlesOldMappingsAndRestoredIds() {
        ctx.getSharedPreferences("widget_servers",0).edit().putString("server41","old").commit();
        assertEquals("old",WidgetLinks.resolve(ctx,41,new int[]{41},now));
        new ServerWidgets().onRestored(ctx,new int[]{41},new int[]{52});
        assertEquals("old",WidgetLinks.target(ctx,52));
    }

    @Test public void staleControlCannotAffectAnotherServerOrRun() {
        int id=widget();
        WidgetLinks.bind(ctx,id,server.getId(),false);
        PendingIntent start=ServerWidgets.control(ctx,id,server.getId(),false,0);
        assertTrue(shadowOf(start).isImmutable());
        assertTrue(shadowOf(start).isForegroundServiceIntent());
        Intent action=shadowOf(start).getSavedIntent();
        assertEquals(KodaServerService.ACTION_START,action.getAction());
        assertEquals(server.getId(),action.getStringExtra(KodaServerService.EXTRA_ID));
        assertTrue(ServerWidgets.accepts(ctx,action,server));
        server.state=ServerInstance.State.ONLINE;
        server.health.began=42;
        assertFalse(ServerWidgets.accepts(ctx,action,server));
        Intent stop=shadowOf(ServerWidgets.control(ctx,id,server.getId(),true,42)).getSavedIntent();
        assertEquals(KodaServerService.ACTION_STOP,stop.getAction());
        assertTrue(ServerWidgets.accepts(ctx,stop,server));
        server.health.began=43;
        assertFalse(ServerWidgets.accepts(ctx,stop,server));
        server.health.began=42;
        WidgetLinks.bind(ctx,id,"server-c",false);
        assertFalse(ServerWidgets.accepts(ctx,stop,server));
        WidgetLinks.remove(ctx,id);
        assertFalse(ServerWidgets.accepts(ctx,stop,server));
    }

    private View layout(JSONObject row,int width,int height,long updated) {
        Bundle options=new Bundle();
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,height);
        View view=WidgetViews.render(ctx,18,row,options,updated,now).apply(ctx,new FrameLayout(ctx));
        view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
        view.layout(0,0,width,height);
        TextView button=view.findViewById(R.id.widget_power);
        if (button.getVisibility()==View.VISIBLE) {
            assertTrue(button.getLayout().getLineLeft(0)<button.getWidth());
            assertEquals(0,button.getLayout().getEllipsisCount(0));
            assertTrue(button.getPaddingLeft()>=10);
        }
        return view;
    }
    private void save(View view,String name) throws Exception {
        Bitmap b=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(b));
        try(var stream=new FileOutputStream(new File(System.getProperty("koda.preview.dir"),"widget-"+name+".png"))) {
            b.compress(Bitmap.CompressFormat.PNG,100,stream);
        }
    }
    private String text(View view,int id) {
        return ((TextView)view.findViewById(id)).getText().toString();
    }

    @Test public void launcherPreviewShowsTheChosenServerWithoutLiveActions() throws Exception {
        server.state=ServerInstance.State.STARTING;
        server.health.percent=65;
        View preview=WidgetViews.render(ctx,AppWidgetManager.INVALID_APPWIDGET_ID,
                ServerWidgets.snapshot(server,now),Bundle.EMPTY,now,now).apply(ctx,new FrameLayout(ctx));
        assertEquals(server.getName(),text(preview,R.id.widget_name));
        assertTrue(text(preview,R.id.widget_status).contains("65%"));
        assertFalse(preview.hasOnClickListeners());
        assertFalse(preview.findViewById(R.id.widget_next).hasOnClickListeners());
        server.state=ServerInstance.State.OFFLINE;
        View offline=WidgetViews.render(ctx,AppWidgetManager.INVALID_APPWIDGET_ID,
                ServerWidgets.snapshot(server,now),Bundle.EMPTY,now,now).apply(ctx,new FrameLayout(ctx));
        assertEquals(View.VISIBLE,offline.findViewById(R.id.widget_power).getVisibility());
        assertFalse(offline.findViewById(R.id.widget_power).hasOnClickListeners());
    }

    @Test public void regularBuildRegistersOneNativeProviderWithBothPreviewFormats() throws Exception {
        android.content.pm.ActivityInfo info=ctx.getPackageManager().getReceiverInfo(
                new ComponentName(ctx,ServerWidgets.class),android.content.pm.PackageManager.GET_META_DATA);
        assertFalse(info.metaData.containsKey("miuiWidget"));
        assertEquals(R.xml.server_widget_info,info.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER));
        String androidNs="http://schemas.android.com/apk/res/android";
        try (android.content.res.XmlResourceParser xml=ctx.getResources().getXml(R.xml.server_widget_info)) {
            while (xml.getEventType()!=org.xmlpull.v1.XmlPullParser.START_TAG) {
                assertNotEquals(org.xmlpull.v1.XmlPullParser.END_DOCUMENT,xml.next());
            }
            assertEquals("appwidget-provider",xml.getName());
            assertEquals(R.drawable.server_widget_preview,xml.getAttributeResourceValue(androidNs,"previewImage",0));
            assertEquals(R.layout.server_widget_preview,xml.getAttributeResourceValue(androidNs,"previewLayout",0));
            assertEquals(R.layout.server_widget,xml.getAttributeResourceValue(androidNs,"initialLayout",0));
        }
        ImageView preview=(ImageView)new RemoteViews(ctx.getPackageName(),R.layout.server_widget_preview)
                .apply(ctx,new FrameLayout(ctx));
        assertNotNull(preview.getDrawable());
        assertFalse(preview.hasOnClickListeners());
    }

    /** Rebuild the static picker fallbacks from real RemoteViews, without user data or actions. */
    @Test @Config(qualifiers="en-w360dp-h760dp-xhdpi")
    public void pickerPreviewsUseOnlySampleData() throws Exception {
        server.setName("KodaHosting");
        server.state=ServerInstance.State.ONLINE;
        server.health.began=now-310000;
        server.ramMeasured=true;
        for(int i=30;i>=0;i--) {
            server.onlinePlayers=11+(int)(Math.sin(i*.65)*4)+(int)(Math.sin(i*.23)*2);
            server.ramUsageMB=2340+(i%7)*186;
            server.lastTpsSampleAt=now-i*10000L;
            server.currentTps=19.8f-(i==6 || i==22?5:0);
            server.health.sample(server,server.lastTpsSampleAt);
        }
        JSONObject row=ServerWidgets.snapshot(server,now);
        assertFalse(row.has("icon"));
        for(String tag:new String[]{"en","de","pl","zh-CN"}) {
            android.content.res.Configuration config=new android.content.res.Configuration(ctx.getResources().getConfiguration());
            config.setLocale(java.util.Locale.forLanguageTag(tag));
            Context localized=ctx.createConfigurationContext(config);
            View view=WidgetViews.render(localized,AppWidgetManager.INVALID_APPWIDGET_ID,row,Bundle.EMPTY,now,now)
                    .apply(localized,new FrameLayout(localized));
            view.measure(View.MeasureSpec.makeMeasureSpec(656,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(288,View.MeasureSpec.EXACTLY));
            view.layout(0,0,656,288);
            assertFalse(view.hasOnClickListeners());
            assertEquals(localized.getString(R.string.stop),text(view,R.id.widget_power));
            save(view,"picker-"+tag);
        }
    }

    @Test public void widgetHidesDataAndActionsUntilConsent() throws Exception {
        int id=widget();
        WidgetLinks.bind(ctx,id,server.getId(),false);
        Intent start=shadowOf(ServerWidgets.control(ctx,id,server.getId(),false,0)).getSavedIntent();
        File file=new File(ctx.getNoBackupFilesDir(),"widget-display.json");
        try (FileWriter out=new FileWriter(file)) {
            out.write(new JSONArray().put(ServerWidgets.snapshot(server,now)).toString());
        }
        prefs.edit().putBoolean("tos_accepted_v3",false).commit();
        ServerWidgets.update(ctx,null);
        assertFalse(file.exists());
        assertFalse(ServerWidgets.accepts(ctx,start,server));
        new ServerWidgets().onUpdate(ctx,manager,new int[]{id});
        View placeholder=shadowOf(manager).getViewFor(id);
        assertEquals(android.R.id.background,placeholder.getId());
        assertNull(placeholder.findViewById(R.id.widget_name));
        assertNull(placeholder.findViewById(R.id.widget_power));
        assertTrue(placeholder.hasOnClickListeners());
    }

    @Test public void hyperOsRestoresMultipleIdsWithoutMixingOrReplaying() {
        int a=widget(),b=widget();
        WidgetLinks.bind(ctx,11,"a",false);
        WidgetLinks.bind(ctx,12,"b",false);
        Bundle remap=new Bundle();
        remap.putBoolean("miuiIdChanged",true);
        remap.putIntArray("miuiOldIds",new int[]{11,12});
        remap.putIntArray("miuiNewIds",new int[]{a,b});
        ServerWidgets provider=new ServerWidgets();
        provider.onAppWidgetOptionsChanged(ctx,manager,a,remap);
        assertEquals("a",WidgetLinks.target(ctx,a));
        assertEquals("b",WidgetLinks.target(ctx,b));
        assertTrue(manager.getAppWidgetOptions(a).getBoolean("miuiIdChangedComplete"));
        assertTrue(manager.getAppWidgetOptions(b).getBoolean("miuiIdChangedComplete"));
        WidgetLinks.bind(ctx,b,"other",false);
        remap.putBoolean("miuiIdChangedComplete",true);
        provider.onAppWidgetOptionsChanged(ctx,manager,b,remap);
        assertEquals("other",WidgetLinks.target(ctx,b));
        provider.onRestored(ctx,new int[]{a,b},new int[]{b,a});
        assertEquals("other",WidgetLinks.target(ctx,a));
        assertEquals("a",WidgetLinks.target(ctx,b));
    }

    @Test @Config(qualifiers="zh-rCN-w360dp-h800dp-xxhdpi")
    public void catalogPhonePreviews() throws Exception {
        server.setName("KodaHosting");
        server.state=ServerInstance.State.ONLINE;
        server.health.began=now-310000;
        server.ramMeasured=true;
        for(int i=30;i>=0;i--) {
            server.onlinePlayers=11+(int)(Math.sin(i*.65)*4)+(int)(Math.sin(i*.23)*2);
            server.ramUsageMB=2340+(i%7)*186;
            server.lastTpsSampleAt=now-i*10000L;
            server.currentTps=19.8f-(i==6 || i==22?5:0);
            server.health.sample(server,server.lastTpsSampleAt);
        }
        JSONObject row=ServerWidgets.snapshot(server,now);
        assertFalse(row.has("icon"));
        for(String tag:new String[]{"zh-CN","en"}) {
            for(boolean dark:new boolean[]{false,true}) {
                android.content.res.Configuration config=new android.content.res.Configuration(ctx.getResources().getConfiguration());
                config.setLocale(java.util.Locale.forLanguageTag(tag));
                config.uiMode=(config.uiMode&~48)|(dark?32:16);
                Context localized=ctx.createConfigurationContext(config);
                View view=WidgetViews.render(localized,AppWidgetManager.INVALID_APPWIDGET_ID,row,Bundle.EMPTY,now,now)
                        .apply(localized,new FrameLayout(localized));
                assertEquals(android.R.id.background,view.getId());
                assertEquals(localized.getString(R.string.stop),text(view,R.id.widget_power));
                // The release-only Xiaomi resource overlay defines 12.6667dp at 3x scale.
                ((android.graphics.drawable.GradientDrawable)view.getBackground().mutate()).setCornerRadius(38);
                for (int[] size:new int[][]{{948,440},{980,418}}) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(size[0],View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(size[1],View.MeasureSpec.EXACTLY));
                    view.layout(0,0,size[0],size[1]);
                    for(int id:new int[]{R.id.widget_name,R.id.widget_status,R.id.widget_power,
                            R.id.widget_ram,R.id.widget_players,R.id.widget_tps}) {
                        TextView label=view.findViewById(id);
                        assertEquals(0,label.getLayout().getEllipsisCount(0));
                    }
                    assertFalse(view.hasOnClickListeners());
                    save(view,"catalog-"+tag+"-"+(dark?"dark":"light")+"-"+size[0]+"x"+size[1]);
                }
            }
        }
    }

    @Test public void actualRemoteViewsRenderReadingsIconAndThreeGraphs() throws Exception {
        Bitmap icon=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
        icon.eraseColor(0xFF578DC2);
        try(var stream=new FileOutputStream(new File(ctx.getFilesDir(),"server-icon.png"))) {
            icon.compress(Bitmap.CompressFormat.PNG,100,stream);
        }
        server.state=ServerInstance.State.ONLINE;
        server.health.began=now-310000;
        server.ramMeasured=true;
        for(int i=30;i>=0;i--) {
            server.onlinePlayers=8+(int)(Math.sin(i*.65)*3);
            server.ramUsageMB=2340+(i%6)*212;
            server.lastTpsSampleAt=now-i*10000L;
            server.currentTps=19.8f-(i==6 || i==22?5:0);
            server.health.sample(server,server.lastTpsSampleAt);
        }
        JSONObject row=ServerWidgets.snapshot(server,now);
        assertEquals(31,row.getJSONArray("history").length());
        View v=layout(row,328,144,now);
        assertEquals("Lindenhain",text(v,R.id.widget_name));
        assertEquals("8 / 20",text(v,R.id.widget_players));
        assertTrue(text(v,R.id.widget_ram).contains("GB"));
        assertTrue(text(v,R.id.widget_tps).startsWith("19"));
        assertEquals(ctx.getString(R.string.stop),text(v,R.id.widget_power));
        assertEquals(View.VISIBLE,v.findViewById(R.id.widget_power).getVisibility());
        for(int id:new int[]{R.id.widget_players_chart,R.id.widget_ram_chart,R.id.widget_tps_chart}) {
            ImageView chart=v.findViewById(id);
            assertNotNull(chart.getDrawable());
            assertTrue(chart.getHeight()>10);
        }
        save(v,"online");
        save(layout(row,300,110,now),"short");
        save(layout(row,196,128,now),"narrow");
        View compact=layout(row,160,60,now);
        assertEquals(View.VISIBLE,compact.findViewById(R.id.widget_power_small).getVisibility());
        assertEquals(View.GONE,compact.findViewById(R.id.widget_metrics).getVisibility());
        save(compact,"mini");
    }

    @Test public void missingMeasurementsNeverTurnIntoZerosAndStaleOrUnboundHasNoPower() throws Exception {
        server.state=ServerInstance.State.ONLINE;
        server.lastTpsSampleAt=now-70000;
        JSONObject row=ServerWidgets.snapshot(server,now);
        View v=layout(row,320,140,now);
        assertEquals("—",text(v,R.id.widget_ram));
        assertEquals("—",text(v,R.id.widget_tps));
        View stale=layout(row,320,140,now-130000);
        assertEquals(ctx.getString(R.string.widget_old),text(stale,R.id.widget_status));
        assertEquals(View.GONE,stale.findViewById(R.id.widget_power).getVisibility());
        View empty=layout(null,320,140,now);
        assertEquals(ctx.getString(R.string.widget_choose),text(empty,R.id.widget_status));
        assertEquals(View.GONE,empty.findViewById(R.id.widget_power).getVisibility());
        server.state=ServerInstance.State.OFFLINE;
        View offline=layout(ServerWidgets.snapshot(server,now),320,140,now);
        assertEquals(ctx.getString(R.string.start),text(offline,R.id.widget_power));
        save(offline,"offline");
        server.state=ServerInstance.State.STOPPING;
        View stopping=layout(ServerWidgets.snapshot(server,now),320,140,now);
        assertEquals(View.GONE,stopping.findViewById(R.id.widget_power).getVisibility());
    }
}
