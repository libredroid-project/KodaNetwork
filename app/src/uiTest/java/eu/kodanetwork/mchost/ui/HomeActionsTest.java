// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.network.supabase.SupportApi;
import eu.kodanetwork.mchost.ui.design.LoginPageActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;

@RunWith(org.robolectric.RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "de-w320dp-h640dp-mdpi",
        shadows = {ServerToolsTest.Network.class, HomeActionsTest.Tickets.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HomeActionsTest {
    private AppCompatActivity host;
    private SharedPreferences prefs;
    private static volatile String records;
    private static volatile int reads;

    @Implements(value = SupportApi.class, isInAndroidSdk = false)
    public static class Tickets {
        @Implementation public static String makeSupabaseRequest(
                String endpoint, String method, String body, String token) {
            assertEquals("rest/v1/rpc/rpc_get_tickets", endpoint);
            assertEquals("POST", method);
            reads++;
            return records;
        }
    }

    @Before public void setup() throws Exception {
        host = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        host.setTheme(R.style.Theme_KodaNetwork);
        prefs = host.getSharedPreferences("home-actions", Context.MODE_PRIVATE);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        field.set(null, prefs);
        prefs.edit().clear().putString("app_uuid", "fixture").putString("device_token", "device")
                .putString("koda_session_token", "account").commit();
        ServerToolsTest.Network.connected = true;
        records = "[]";
        reads = 0;
    }

    private static Dialog latest() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(610));
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog instanceof BottomSheetDialog);
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private static void rows(Dialog dialog, int... ids) {
        NestedScrollView scroll = dialog.findViewById(R.id.tool_scroll);
        ViewGroup body = (ViewGroup) scroll.getChildAt(0);
        assertEquals(ids.length, body.getChildCount());
        for (int i = 0; i < ids.length; i++) {
            View row = body.getChildAt(i);
            assertEquals(ids[i], row.getId());
            ImageView image = row.findViewById(R.id.tool_row_icon);
            assertNotNull(image.getDrawable());
            assertEquals(View.VISIBLE, image.getVisibility());
            TextView title = row.findViewById(R.id.tool_row_title);
            assertEquals(0f, title.getLetterSpacing(), .001f);
            assertTrue(row.getHeight() >= 48);
            assertEquals(1, title.getLineCount());
        }
    }

    private static void capture(Dialog dialog, String name) throws Exception {
        View view = dialog.findViewById(R.id.tool_sheet);
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        try (FileOutputStream stream = new FileOutputStream(
                new File(System.getProperty("koda.preview.dir"), name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    private static void until(BooleanSupplier done) throws Exception {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
            Thread.sleep(5);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25));
        }
        assertTrue(done.getAsBoolean());
    }

    @Test public void importEntryOpensStandaloneWizardInBothMenus() {
        HomeActions.show(host);
        latest().findViewById(R.id.btn_import).performClick();
        assertEquals(ImportServerActivity.class.getName(),
                shadowOf(host).getNextStartedActivity().getComponent().getClassName());
        host.setContentView(R.layout.activity_main_website);
        HomeActions.bindWebsite(host, () -> {});
        host.findViewById(R.id.btn_import).performClick();
        assertEquals(ImportServerActivity.class.getName(),
                shadowOf(host).getNextStartedActivity().getComponent().getClassName());
    }

    @Test public void menuAndTicketTypesHaveIconsAndOpenTheRightForm() throws Exception {
        HomeActions.show(host);
        Dialog more = latest();
        rows(more, R.id.btn_import, R.id.test_menu, R.id.btn_support_main, R.id.btn_debug_log, R.id.fab_add_db,
                R.id.btn_discord_main, R.id.btn_github_main, R.id.btn_donate_main);
        capture(more, "home-more");
        more.findViewById(R.id.btn_support_main).performClick();
        Dialog support = latest();
        assertFalse(more.isShowing());
        rows(support, R.id.btn_my_tickets, R.id.btn_new_ticket);
        capture(support, "home-support");
        support.findViewById(R.id.btn_my_tickets).performClick();
        assertEquals(SupportTicketListActivity.class.getName(),
                shadowOf(host).getNextStartedActivity().getComponent().getClassName());
        int[] ids = {R.id.btn_report_bug, R.id.btn_report_server, R.id.btn_question, R.id.btn_idea};
        String[] types = {"BUG", "SERVER_REPORT", "QUESTION", "IDEA"};
        for (int i = 0; i < ids.length; i++) {
            SupportSheets.show(host);
            Dialog first = latest();
            first.findViewById(R.id.btn_new_ticket).performClick();
            Dialog second = latest();
            assertFalse(first.isShowing());
            rows(second, ids);
            if (i == 0) capture(second, "home-ticket-types");
            assertNull(shadowOf(host).getNextStartedActivity());
            second.findViewById(ids[i]).performClick();
            Intent form = shadowOf(host).getNextStartedActivity();
            assertEquals(CreateSupportTicketActivity.class.getName(), form.getComponent().getClassName());
            assertEquals(types[i], form.getStringExtra("TICKET_TYPE"));
        }
        assertEquals(0, reads);
    }

    @Test public void lightMenuAndWebsiteStopAtDonationSheetBeforeExternalIntent() throws Exception {
        prefs.edit().putString("theme_mode", "light").commit();
        HomeActions.show(host);
        Dialog more = latest();
        rows(more, R.id.btn_import, R.id.test_menu, R.id.btn_support_main, R.id.btn_debug_log, R.id.fab_add_db,
                R.id.btn_discord_main, R.id.btn_github_main, R.id.btn_donate_main);
        more.findViewById(R.id.btn_donate_main).performClick();
        Dialog donate = latest();
        capture(donate, "home-donate-light");
        android.widget.Button cancel = donate.findViewById(R.id.btn_dialog_cancel);
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(cancel.getCurrentTextColor(),
                cancel.getBackgroundTintList().getDefaultColor()) > 4.5);
        assertNull(shadowOf(host).getNextStartedActivity());
        donate.findViewById(R.id.btn_dialog_cancel).performClick();
        assertNull(shadowOf(host).getNextStartedActivity());
        host.setContentView(R.layout.activity_main_website);
        int[] closed = {0};
        HomeActions.bindWebsite(host, () -> closed[0]++);
        host.findViewById(R.id.btn_support_main).performClick();
        Dialog support = latest();
        rows(support, R.id.btn_my_tickets, R.id.btn_new_ticket);
        support.dismiss();
        host.findViewById(R.id.btn_donate_main).performClick();
        assertEquals(2, closed[0]);
        donate = latest();
        assertNull(shadowOf(host).getNextStartedActivity());
        donate.findViewById(R.id.btn_open_kofi).performClick();
        Intent browser = shadowOf(host).getNextStartedActivity();
        assertEquals(Intent.ACTION_VIEW, browser.getAction());
        assertEquals("https://ko-fi.com/kodahosting", browser.getDataString());
    }

    @Test public void supportAndDonationActionsStayReachableAcrossSkins() throws Exception {
        for (String skin : new String[]{"classic", "dev_sleek_enabled", "dev_terminal_enabled",
                "dev_material3_enabled", "dev_mono_skin_enabled", "dev_apple_skin_enabled",
                "dev_notion_skin_enabled", "dev_website_design", "dev_liquid_glass", "light"}) {
            prefs.edit().clear().putBoolean(skin, true).putString("koda_session_token", "account")
                    .putString("theme_mode", skin.equals("light") ? "light" : "dark").commit();
            HomeActions.show(host);
            Dialog more = latest();
            more.findViewById(R.id.btn_support_main).performClick();
            Dialog support = latest();
            rows(support, R.id.btn_my_tickets, R.id.btn_new_ticket);
            support.findViewById(R.id.btn_new_ticket).performClick();
            Dialog types = latest();
            rows(types, R.id.btn_report_bug, R.id.btn_report_server, R.id.btn_question, R.id.btn_idea);
            types.dismiss();
            HomeActions.show(host);
            latest().findViewById(R.id.btn_donate_main).performClick();
            Dialog donate = latest();
            assertTrue(skin, donate.findViewById(R.id.btn_open_kofi).isShown());
            if (skin.equals("dev_material3_enabled") || skin.equals("dev_mono_skin_enabled")) {
                capture(donate, "home-donate-" + skin);
            }
            assertTrue(skin, donate.findViewById(R.id.btn_dialog_cancel).performClick());
            assertNull(skin, shadowOf(host).getNextStartedActivity());
        }
    }

    @Test public void creatingRegularTicketsStillRequiresLogin() {
        prefs.edit().remove("koda_session_token").commit();
        SupportSheets.show(host);
        latest().findViewById(R.id.btn_new_ticket).performClick();
        latest().findViewById(R.id.btn_question).performClick();
        assertEquals(LoginPageActivity.class.getName(),
                shadowOf(host).getNextStartedActivity().getComponent().getClassName());
        assertEquals(0, reads);
    }

    @Test public void donationLabelsFitLargeSystemText() throws Exception {
        org.robolectric.RuntimeEnvironment.setFontScale(1.6f);
        try {
            HomeActions.show(host);
            latest().findViewById(R.id.btn_donate_main).performClick();
            Dialog donate = latest();
            capture(donate, "home-donate-large");
            for (int id : new int[]{R.id.btn_open_kofi, R.id.btn_dialog_cancel}) {
                TextView button = donate.findViewById(id);
                assertEquals(1, button.getLineCount());
                assertEquals(0, button.getLayout().getEllipsisCount(0));
                assertTrue(button.getWidth() > 0);
                assertTrue(button.getRight() <= ((View) button.getParent()).getWidth());
            }
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f);
        }
    }

    private static final String OPEN = "{'id':'active','status':'OPEN','ticket_type':'PERSONAL','title':'Chat'}";
    private static final String CLOSED = "{'id':'old','status':'RESOLVED','ticket_type':'PERSONAL','title':'Old'}";

    @Test public void signedOutCanOnlyResumeExistingPersonalChat() throws Exception {
        prefs.edit().remove("koda_session_token").commit();
        records = "[" + CLOSED + "," + OPEN + "]";
        SupportSheets.show(host);
        Dialog menu = latest();
        menu.findViewById(R.id.btn_my_tickets).performClick();
        until(() -> !menu.isShowing());
        Intent chat = shadowOf(host).getNextStartedActivity();
        assertEquals(PersonalChatActivity.class.getName(), chat.getComponent().getClassName());
        assertEquals("active", chat.getStringExtra("TICKET_ID"));
        records = "[" + CLOSED + "]";
        SupportSheets.show(host);
        Dialog empty = latest();
        empty.findViewById(R.id.btn_my_tickets).performClick();
        until(() -> !empty.isShowing());
        assertEquals(LoginPageActivity.class.getName(),
                shadowOf(host).getNextStartedActivity().getComponent().getClassName());
        assertEquals(2, reads);
    }

    @Test public void dismissingDuringLookupDoesNotLaunchChat() throws Exception {
        prefs.edit().remove("koda_session_token").commit();
        records = "[" + OPEN + "]";
        SupportSheets.show(host);
        Dialog menu = latest();
        menu.findViewById(R.id.btn_my_tickets).performClick();
        menu.dismiss();
        until(() -> reads == 1);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertNull(shadowOf(host).getNextStartedActivity());
    }

    @Test public void personalChatIsPinnedAndOpensItsOwnConversation() throws Exception {
        records = "[" + CLOSED + ",{'id':'report','status':'OPEN','ticket_type':'SERVER_REPORT','title':'Report'},"
                + OPEN + "]";
        var controller = Robolectric.buildActivity(SupportTicketListActivity.class).setup();
        var list = controller.get();
        RecyclerView tickets = list.findViewById(R.id.rv_tickets);
        until(() -> tickets.getAdapter().getItemCount() == 3);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        var top = tickets.findViewHolderForAdapterPosition(0).itemView;
        assertEquals("Chat", ((TextView) top.findViewById(R.id.tv_ticket_title)).getText().toString());
        top.performClick();
        Intent chat = shadowOf(list).getNextStartedActivity();
        assertEquals(PersonalChatActivity.class.getName(), chat.getComponent().getClassName());
        assertEquals("active", chat.getStringExtra("TICKET_ID"));
        tickets.findViewHolderForAdapterPosition(1).itemView.performClick();
        Intent history = shadowOf(list).getNextStartedActivity();
        assertEquals(SupportChatActivity.class.getName(), history.getComponent().getClassName());
        assertEquals("old", history.getStringExtra("TICKET_ID"));
        controller.pause().stop().destroy();
    }
}
