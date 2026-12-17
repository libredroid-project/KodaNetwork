// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.*;
import android.content.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.*;
import eu.kodanetwork.mchost.util.*;
import java.util.*;
import java.io.File;
import org.json.JSONArray;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;
import java.time.Duration;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application=Application.class,sdk=35,qualifiers="de-w360dp-h800dp-mdpi",
        shadows={ServerToolsTest.FakeAi.class,ServerToolsTest.FakeSupport.class,ServerToolsTest.Network.class})
public class ServerToolsTest {
    private Application app;
    private SharedPreferences prefs;
    private static volatile int prompts,tickets;

    @Implements(value=AiHelper.class,isInAndroidSdk=false)
    public static class FakeAi {
        @Implementation public static String askHelpSync(Context context,ServerInstance server,JSONArray history,String crash) {
            prompts++;
            return "Fake answer "+prompts;
        }
    }

    @Implements(value=AiSupportEscalation.class,isInAndroidSdk=false)
    public static class FakeSupport {
        @Implementation public static void create(Context context,ServerInstance s,JSONArray items,String id,AiSupportEscalation.Callback cb) {
            tickets++;
        }
    }

    @Implements(value=NetworkMonitorManager.class,isInAndroidSdk=false)
    public static class Network {
        static boolean connected;
        @Implementation public static boolean isInternetAvailable(Context context) { return connected; }
    }

    @Before public void prepare() throws Exception {
        app=RuntimeEnvironment.getApplication();
        prefs=app.getSharedPreferences("tools-test",0);
        java.lang.reflect.Field field=App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null,prefs);
        prefs.edit().putString("app_uuid","fake").putBoolean("ai_consent",true).commit();
        prompts=tickets=0;
        Network.connected=false;
    }

    @Test public void fourthPromptStaysInLocalChatAndDeletionLasts() throws Exception {
        Network.connected=true;
        var controller=Robolectric.buildActivity(AiHelpActivity.class).setup();
        var a=controller.get();
        EditText input=a.findViewById(R.id.et_ai_help_message);
        View send=a.findViewById(R.id.btn_ai_help_send);
        for(int i=1;i<=4;i++) {
            input.setText("Prompt "+i);
            send.performClick();
            for(int n=0;n<100 && !send.isEnabled();n++) {
                Thread.sleep(5);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
            }
            assertTrue(send.isEnabled());
            assertEquals(i,prompts);
            assertEquals(0,tickets);
        }
        File dir=AiConversation.folder(app,null);
        assertEquals(1,dir.list().length);
        String id=dir.list()[0];
        AiConversation chat=AiConversation.open(app,dir,id);
        assertEquals(8,chat.items.length());
        assertEquals("Fake answer 4",chat.items.getJSONObject(7).getString("content"));
        Network.connected=false;
        controller.recreate();
        EditText offline=controller.get().findViewById(R.id.et_ai_help_message);
        offline.setText("Keep my offline draft");
        controller.get().findViewById(R.id.btn_ai_help_send).performClick();
        assertEquals("Keep my offline draft", offline.getText().toString());
        assertEquals(4,prompts);
        assertEquals(0,tickets);
        controller.get().findViewById(R.id.btn_ai_help_human).performClick();
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertEquals(0,tickets);
        assertTrue(checkIcons(ShadowDialog.getLatestDialog(),false)>=3);
        press(ShadowDialog.getLatestDialog().getWindow().getDecorView(),R.string.tool_ai_delete);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
        press(ShadowDialog.getLatestDialog().getWindow().getDecorView(),R.string.tool_ai_delete);
        assertEquals(0,tickets);
        assertEquals(0,AiConversation.open(app,dir,id).items.length());
        controller.pause().stop().destroy();
    }

    private View find(View view,String label) {
        if (view instanceof TextView && label.contentEquals(((TextView)view).getText())) {
            View parent=view;
            while (!parent.hasOnClickListeners() && parent.getParent() instanceof View) parent=(View)parent.getParent();
            if (parent.hasOnClickListeners() || label.equals(app.getString(R.string.tool_waiting))) return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) {
                View result=find(group.getChildAt(i),label);
                if (result!=null) return result;
            }
        }
        return null;
    }
    private void press(View root,int text) {
        View target=find(root,app.getString(text));
        assertNotNull(app.getString(text),target);
        while (!target.hasOnClickListeners() && target.getParent() instanceof View) target=(View)target.getParent();
        assertTrue(target.isEnabled() && target.performClick());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void invitationQrRoundTripsThroughRenderedCard() throws Exception {
        var controller=Robolectric.buildActivity(Activity.class);
        Activity host=controller.get();
        host.setTheme(R.style.Theme_KodaNetwork);
        controller.setup();
        ServerInstance server=new ServerInstance("invite","Test ⚡",ServerInstance.Type.PAPER,"1.21.8",2048,29000,app.getFilesDir().getPath());
        for (String target:new String[]{"example.org","minecraft://?addExternalServer=Test%20One|example.org:19132"}) {
            ServerArtwork.invite(host,server,"example.org",target);
            Dialog dialog=ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            View decor=dialog.getWindow().getDecorView();
            ArrayList<View> matches=new ArrayList<>();
            decor.findViewsWithText(matches,"example.org",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            ImageView image=(ImageView) matches.get(0);
            android.graphics.Bitmap card=((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap();
            int w=card.getWidth(),h=card.getHeight();
            int[] pixels=new int[w*h];
            card.getPixels(pixels,0,w,0,0,w,h);
            var luminance=new com.google.zxing.RGBLuminanceSource(w,h,pixels);
            var bitmap=new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(luminance));
            assertEquals(target,new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText());
            dialog.dismiss();
        }
        controller.pause().stop().destroy();
    }

    @Test public void crashRetryBudgetAndCauseArePerServer() {
        ServerInstance s=new ServerInstance("fixture-budget","Example",ServerInstance.Type.FORGE,"1.12.2",2048,29001,app.getFilesDir().getPath());
        long now=System.currentTimeMillis();
        for (int i=0;i<5;i++) assertTrue(ServerHealth.takeRestart(app,s,now+i));
        assertFalse(ServerHealth.canRestart(app,s,now+5));
        assertFalse(ServerHealth.takeRestart(app,s,now+5));
        assertTrue(ServerHealth.canRestart(app,s,now+ServerHealth.HOUR));
        s.crashCategory="OS_KILLED";
        s.crashFixAction="old";
        s.health.begin(app,s);
        assertNull(s.crashCategory);
        assertNull(s.crashFixAction);
    }

    @Test public void crashRestartIsManualAndCancelsPendingRecovery() {
        File dir=new File(app.getFilesDir(),"test-crash");
        dir.mkdirs();
        ServerInstance s=new ServerInstance("fixture-crash","Example",ServerInstance.Type.FORGE,"1.12.2",2048,29001,dir.getPath());
        assertFalse(s.recoverCrashes);
        s.localTest=true;
        s.state=ServerInstance.State.CRASHED;
        s.health.began=12345;
        s.crashReason="Fixture crash";
        ServerRepo.get(app).add(s);
        Intent open=new Intent(app,CrashAlertActivity.class).putExtra("id",s.getId());
        var first=Robolectric.buildActivity(CrashAlertActivity.class,open).setup();
        assertTrue(first.get().findViewById(R.id.btn_crash_restart).isShown());
        assertNull(Shadows.shadowOf(first.get()).getNextStartedActivity());
        first.pause().stop().destroy();
        s.recoverCrashes=true;
        s.health.restartAt=System.currentTimeMillis()+30000;
        var controller=Robolectric.buildActivity(CrashAlertActivity.class,open).setup();
        Button retry=controller.get().findViewById(R.id.btn_crash_restart);
        assertTrue(retry.isEnabled() && retry.performClick());
        assertEquals(0,s.health.restartAt);
        assertTrue(s.recoverCrashes);
        Intent start=Shadows.shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(ServerDetailActivity.class.getName(),start.getComponent().getClassName());
        assertEquals(s.getId(),start.getStringExtra("id"));
        assertEquals(s.health.began,start.getLongExtra(CrashAlertActivity.RETRY_ATTEMPT,-1));
        assertNull(Shadows.shadowOf(controller.get()).getNextStartedActivity());
        controller.pause().stop().destroy();
    }

    @Test public void crashIntentReusesStartOnceAndIgnoresStaleAttempts() {
        File dir=new File(app.getFilesDir(),"empty-crash-start");
        dir.mkdirs();
        ServerInstance s=new ServerInstance("fixture-retry","Example",ServerInstance.Type.FORGE,"1.12.2",2048,29003,dir.getPath());
        s.localTest=true;
        s.state=ServerInstance.State.CRASHED;
        s.health.began=12345;
        ServerRepo.get(app).add(s);
        int[] starts={0};
        for(long attempt:new long[]{s.health.began, s.health.began-1}) {
            Intent intent=new Intent(app,ServerDetailActivity.class).putExtra("id",s.getId())
                    .putExtra(CrashAlertActivity.RETRY_ATTEMPT,attempt);
            var controller=Robolectric.buildActivity(ServerDetailActivity.class,intent).create();
            var detail=controller.get();
            assertFalse(detail.getIntent().hasExtra(CrashAlertActivity.RETRY_ATTEMPT));
            // Count dispatch to the existing start button. Never launch a JVM in this test.
            detail.findViewById(R.id.btn_start).setOnClickListener(v -> starts[0]++);
            controller.start().resume().visible();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1,starts[0]);
            controller.pause().stop().destroy();
        }
    }

    private static void measure(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
        view.layout(0,0,width,height);
    }

    private static void saveView(View view,String name) throws Exception {
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(
                view.getWidth(),view.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas=new android.graphics.Canvas(bitmap);
        canvas.drawColor(0xFF0A0807);
        view.draw(canvas);
        try (var stream=new java.io.FileOutputStream(new File(System.getProperty("koda.preview.dir"),name+".png"))) {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream);
        }
    }

    private static void dragMenu(Dialog menu, View scroll, boolean forward) {
        int[] location=new int[2];
        scroll.getLocationInWindow(location);
        float x=location[0]+scroll.getWidth()*.48f;
        long start=android.os.SystemClock.uptimeMillis();
        for (int step=0;step<=12;step++) {
            float fraction=step/12f;
            float y=location[1]+scroll.getHeight()*(forward ? .86f-.72f*fraction : .14f+.72f*fraction);
            int action=step==0 ? MotionEvent.ACTION_DOWN : step==12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent event=MotionEvent.obtain(start,start+step*35L,action,x,y,0);
            menu.dispatchTouchEvent(event);
            event.recycle();
        }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    }

    private static int checkIcons(Dialog menu,boolean withHelp) {
        ViewGroup scroll=menu.findViewById(R.id.tool_scroll);
        assertTrue(scroll instanceof androidx.core.widget.NestedScrollView);
        ViewGroup body=(ViewGroup)scroll.getChildAt(0);
        int count=0;
        for(int i=0;i<body.getChildCount();i++) {
            View item=body.getChildAt(i);
            if (!item.hasOnClickListeners()) continue;
            ImageView image=item.findViewById(R.id.tool_row_icon);
            assertNotNull(image);
            assertNotNull(image.getDrawable());
            if (withHelp) assertNotNull(item.findViewById(R.id.tool_usage));
            count++;
        }
        return count;
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers="de-w360dp-h600dp-mdpi")
    public void longMenuSwipesBothWaysAndHelpReachesLastAction() throws Exception {
        File dir=new File(app.getFilesDir(),"menu-fixture");
        dir.mkdirs();
        ServerInstance local=new ServerInstance("local-menu","Birkenwald",ServerInstance.Type.PAPER,"1.21.8",2048,29007,dir.getPath());
        local.localTest=true;
        ServerRepo.get(app).add(local);
        var controller=Robolectric.buildActivity(ServerDetailActivity.class,
                new Intent(app,ServerDetailActivity.class).putExtra("id",local.getId())).setup();
        var host=controller.get();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        measure(host.getWindow().getDecorView(),360,600);
        saveView(host.findViewById(R.id.app_top_bar),"server-actions");

        // Supply all conditional menu entries without starting a service or making requests.
        ServerInstance example=new ServerInstance("menu","Birkenwald",ServerInstance.Type.PAPER,"1.21.8",2048,29009,dir.getPath());
        example.setBaseDomain("example.org");
        example.setBedrockSupport(true);
        example.setBedrockPort(19132);
        example.state=ServerInstance.State.ONLINE;
        Network.connected=true;
        new ServerTools(host,example,cmd -> fail("No command expected")).show();
        Dialog menu=ShadowDialog.getLatestDialog();
        View decor=menu.getWindow().getDecorView();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        measure(decor,360,600);
        saveView(decor,"server-tools");
        assertTrue(checkIcons(menu,true)>=11);
        ViewGroup scroll=menu.findViewById(R.id.tool_scroll);
        ViewGroup body=(ViewGroup)scroll.getChildAt(0);
        View last=body.getChildAt(body.getChildCount()-1);
        assertTrue(scroll.getHeight()>0 && scroll.canScrollVertically(1));
        assertEquals(0,scroll.getScrollY());
        dragMenu(menu,scroll,true);
        assertTrue("Swipe over a row should move the list",scroll.getScrollY()>0);
        assertTrue(menu.isShowing());
        for(int i=0;i<8 && scroll.canScrollVertically(-1);i++) dragMenu(menu,scroll,false);
        assertEquals(0,scroll.getScrollY());
        View help=menu.findViewById(R.id.tool_help);
        assertTrue(help.performClick());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        measure(decor,360,600);
        saveView(decor,"server-tools-help");
        assertEquals(View.VISIBLE,last.findViewById(R.id.tool_usage).getVisibility());
        for(int i=0;i<18 && scroll.canScrollVertically(1);i++) dragMenu(menu,scroll,true);
        assertTrue(menu.isShowing());
        assertFalse("Final action must be reachable",scroll.canScrollVertically(1));
        assertTrue(last.getBottom()<=scroll.getScrollY()+scroll.getHeight());
        assertTrue(help.performClick());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        measure(decor,360,600);
        assertEquals(View.GONE,last.findViewById(R.id.tool_usage).getVisibility());
        assertTrue(last.getBottom()<=scroll.getScrollY()+scroll.getHeight());
        int[] point=new int[2];
        last.getLocationInWindow(point);
        long now=android.os.SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event=MotionEvent.obtain(now,now+action*60L,action,point[0]+last.getWidth()/2f,point[1]+last.getHeight()/2f,0);
            menu.dispatchTouchEvent(event);
            event.recycle();
        }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        assertNotNull(find(ShadowDialog.getLatestDialog().getWindow().getDecorView(),app.getString(R.string.start)));
        ShadowDialog.getLatestDialog().dismiss();
        Network.connected=false;
        controller.pause().stop().destroy();
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers="de-w640dp-h360dp-land-mdpi")
    public void menuFitsWithLandscapeInsetsAndShortListsWrap() throws Exception {
        var controller=Robolectric.buildActivity(Activity.class);
        var host=controller.get();
        host.setTheme(R.style.Theme_KodaNetwork);
        controller.setup();
        for (int rows:new int[]{1,10}) {
            KodaSheet menu=KodaSheet.menu(host,"Serverwerkzeuge",null);
            for (int i=0;i<rows;i++)
                menu.row(R.drawable.ic_tool_drive,"Speicherplatz",null,false,v -> {});
            menu.showStyled();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900));
            View decor=menu.sheet.getWindow().getDecorView();
            menu.root.setPadding(24,12,24,64);
            measure(decor,640,360);
            View scroll=menu.root.findViewById(R.id.tool_scroll);
            assertTrue(scroll.getHeight()>0);
            assertTrue(scroll.getBottom()<=menu.root.getHeight()-64);
            if (rows==1) {
                assertFalse(scroll.canScrollVertically(1));
                assertEquals(menu.body.getHeight(),scroll.getHeight());
            } else {
                assertTrue(scroll.canScrollVertically(1));
                dragMenu(menu.sheet,scroll,true);
                assertTrue(scroll.getScrollY()>0);
                assertTrue(menu.sheet.isShowing());
            }
            menu.sheet.dismiss();
        }
        controller.pause().stop().destroy();
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void serverMenusAcrossSkins() throws Exception {
        File dir=new File(app.getFilesDir(),"synthetic");
        dir.mkdirs();
        ServerInstance s=new ServerInstance("fixture","Test",ServerInstance.Type.FORGE,"1.12.2",2048,29000,dir.getPath());
        s.localTest=true;
        ServerRepo.get(app).add(s);
        for(String skin:new String[]{"classic","dev_sleek_enabled","dev_terminal_enabled","dev_material3_enabled",
                "dev_mono_skin_enabled","dev_apple_skin_enabled","dev_notion_skin_enabled","dev_website_design","dev_liquid_glass","light"}) {
            prefs.edit().clear().putBoolean(skin,true)
                    .putString("theme_mode",skin.equals("light") ? "light" : "dark").commit();
            Intent launch=new Intent(app,ServerDetailActivity.class).putExtra("id",s.getId());
            var controller=Robolectric.buildActivity(ServerDetailActivity.class,launch).setup();
            var a=controller.get();
            assertNotNull(skin,a.findViewById(R.id.tabs));
            assertNotNull(skin,a.findViewById(R.id.panel_files));
            assertNotNull(skin,a.findViewById(R.id.panel_settings));
            CompoundButton recovery=a.findViewById(R.id.switch_crash_recovery);
            assertNotNull(skin,recovery);
            assertFalse(skin,recovery.isChecked());
            recovery.performClick();
            assertTrue(skin,ServerInstance.fromJson(s.toJson()).recoverCrashes);
            s.state=ServerInstance.State.CRASHED;
            s.health.restartAt=System.currentTimeMillis()+30000;
            recovery.performClick();
            assertFalse(skin,s.recoverCrashes);
            assertEquals(skin,0,s.health.restartAt);
            s.state=ServerInstance.State.OFFLINE;
            assertNull(skin,a.findViewById(R.id.btn_server_ai));
            assertTrue(skin,a.findViewById(R.id.btn_server_tools).performClick());
            Dialog menu=ShadowDialog.getLatestDialog();
            assertTrue(skin,menu.isShowing());
            assertTrue(skin,checkIcons(menu,true)>=7);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900));
            measure(a.getWindow().getDecorView(),360,800);
            saveView(a.findViewById(R.id.app_top_bar),"server-header-"+skin);
            measure(menu.getWindow().getDecorView(),360,800);
            saveView(menu.getWindow().getDecorView(),"server-sheet-"+skin);
            View surface = menu.findViewById(R.id.tool_sheet);
            android.graphics.drawable.Drawable backgroundDrawable = surface.getBackground();
            int fill = backgroundDrawable instanceof android.graphics.drawable.ColorDrawable solid
                    ? solid.getColor()
                    : ((android.graphics.drawable.GradientDrawable) backgroundDrawable).getColor().getDefaultColor();
            // Android 15 enforces a transparent navigation bar. Check the actual surface below it.
            View container = menu.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (container.getBackground() instanceof com.google.android.material.shape.MaterialShapeDrawable shape) {
                assertEquals(skin, fill, shape.getFillColor().getDefaultColor());
            }
            assertFalse(skin, menu.getWindow().isNavigationBarContrastEnforced());
            assertEquals(skin, androidx.core.graphics.ColorUtils.calculateLuminance(fill) > 0.5,
                    androidx.core.view.WindowCompat.getInsetsController(menu.getWindow(), surface)
                            .isAppearanceLightNavigationBars());
            if (skin.equals("classic")) assertEquals(app.getColor(R.color.card_surface), fill);
            if (skin.equals("light")) assertEquals(android.graphics.Color.WHITE, fill);
            if ("dev_material3_enabled".equals(skin)) {
                TextView title=menu.findViewById(R.id.tool_row_title);
                int background=Material3ThemeHelper.resolveRoles(menu.getContext()).surfaceContainer;
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(title.getCurrentTextColor(),background)>=4.5);
            }
            assertTrue(menu.findViewById(R.id.tool_help).performClick());
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            measure(menu.getWindow().getDecorView(),360,800);
            View scroll=menu.findViewById(R.id.tool_scroll);
            assertTrue(skin,scroll.canScrollVertically(1));
            dragMenu(menu,scroll,true);
            assertTrue(skin,scroll.getScrollY()>0 && menu.isShowing());
            assertNull(skin,((ImageView)a.findViewById(R.id.btn_server_tools)).getColorFilter());
            assertTrue(skin,menu.findViewById(R.id.btn_server_ai).hasOnClickListeners());
            press(menu.getWindow().getDecorView(),R.string.tool_lag);
            Dialog graph=ShadowDialog.getLatestDialog();
            assertTrue(skin, graph.isShowing());
            assertNotNull(skin,find(graph.getWindow().getDecorView(),app.getString(R.string.tool_waiting)));
            graph.dismiss();
            controller.pause().stop().destroy();
        }
    }
}
