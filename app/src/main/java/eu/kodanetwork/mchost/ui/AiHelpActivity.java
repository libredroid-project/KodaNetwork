/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.res.ResourcesCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.util.AiHelper;
import eu.kodanetwork.mchost.util.ThemeHelper;
import eu.kodanetwork.mchost.util.ChatFlight;

import eu.kodanetwork.mchost.util.KodaSheet;
import java.io.File;
import java.util.UUID;

public class AiHelpActivity extends AppCompatActivity {

    public static final String EXTRA_SERVER_ID = "AI_SERVER_ID";
    public static final String EXTRA_CRASH_CONTEXT = "AI_CRASH_CONTEXT";
    public static final String EXTRA_CRASH_LOG = "AI_CRASH_LOG";
    private static final String CHAT = "AI_CHAT";

    private final Handler main = new Handler(Looper.getMainLooper());
    private AiConversation chat;
    private File directory;
    private int rendered;
    private View notice;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private ServerInstance server;
    private String crashContext;
    private String crashLog;
    private ScrollView scroller;
    private LinearLayout messages;
    private EditText input;
    private ImageButton send;
    private TextView typing;
    private View inputPill;
    private ValueAnimator fillAnim;
    public static void open(Activity from, @Nullable ServerInstance server,
                            @Nullable String crashContext, @Nullable String crashLog) {
        if (from == null || from.isFinishing()) return;
        Intent intent = new Intent(from, AiHelpActivity.class);
        if (server != null) intent.putExtra(EXTRA_SERVER_ID, server.getId());
        if (crashContext != null) intent.putExtra(EXTRA_CRASH_CONTEXT, crashContext);
        if (crashLog != null) intent.putExtra(EXTRA_CRASH_LOG, crashLog.substring(Math.max(0, crashLog.length()-12000)));
        from.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.NotionSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.AppleSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.MonoSkinHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.SleekThemeHelper.applyTheme(this);
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_help);

        String serverId = getIntent().getStringExtra(EXTRA_SERVER_ID);
        if (serverId != null) server = ServerRepo.get(this).byId(serverId);
        crashContext = getIntent().getStringExtra(EXTRA_CRASH_CONTEXT);
        crashLog = getIntent().getStringExtra(EXTRA_CRASH_LOG);

        scroller = findViewById(R.id.sv_ai_help);
        messages = findViewById(R.id.ll_ai_help_messages);
        input = findViewById(R.id.et_ai_help_message);
        send = findViewById(R.id.btn_ai_help_send);
        typing = findViewById(R.id.tv_ai_help_typing);
        inputPill = findViewById(R.id.ll_ai_help_pill);

        TextView title = findViewById(R.id.tv_ai_help_title);
        if (title != null) {
            title.setText(server == null ? getString(R.string.ai_help_title) : server.getName());
        }

        Typeface koda = ResourcesCompat.getFont(this, R.font.font_koda);
        if (koda != null) input.setTypeface(koda);
        input.setOnFocusChangeListener((v, hasFocus) -> updateInputBackground());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrent();
                return true;
            }
            return false;
        });
        send.setOnClickListener(v -> sendCurrent());

        findViewById(R.id.btn_ai_help_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_ai_help_human).setOnClickListener(v -> options());
        ThemeHelper.apply(this);
        eu.kodanetwork.mchost.util.NotionSkinHelper.apply(this);
        eu.kodanetwork.mchost.util.AppleSkinHelper.apply(this);
        eu.kodanetwork.mchost.util.MonoSkinHelper.apply(this);
        eu.kodanetwork.mchost.util.SleekThemeHelper.apply(this);
        directory = AiConversation.folder(this, serverId);
        String id = savedInstanceState == null ? null : savedInstanceState.getString(CHAT);
        if (id == null && crashContext == null) {
            File[] files = conversations();
            if (files.length > 0) id = files[0].getName();
        }
        display(id == null ? UUID.randomUUID().toString() : id);
    }

    private File[] conversations() {
        File[] files = directory.listFiles(f -> f.isFile() && f.getName().matches("[a-f0-9-]{36}"));
        if (files == null) return new File[0];
        java.util.Arrays.sort(files, (a,b) -> Long.compare(b.lastModified(),a.lastModified()));
        return files;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(CHAT, chat.id());
    }

    private void display(String id) {
        if (chat != null) {
            chat.changed.removeObservers(this);
            crashContext = crashLog = null;
            getIntent().removeExtra(EXTRA_CRASH_CONTEXT);
            getIntent().removeExtra(EXTRA_CRASH_LOG);
            input.setText("");
            if (fillAnim != null) fillAnim.cancel();
            updateInputBackground();
        }
        chat = AiConversation.open(this, directory, id);
        messages.removeAllViews();
        rendered = 0;
        notice = null;
        appendBubble(activityGreeting(), false, false);
        render(false);
        chat.changed.observe(this, running -> {
            if (!running) finishSendFill(chat.error == null);
            render(true);
        });
    }

    private void render(boolean animate) {
        if (notice != null) messages.removeView(notice);
        while (rendered < chat.items.length()) {
            JSONObject item = chat.items.optJSONObject(rendered++);
            boolean user = "user".equals(item.optString("role"));
            String content = item.optString("content");
            appendBubble(user ? content : plainAnswer(content), user, animate, item.optLong("time"));
        }
        setTyping(chat.busy());
        typing.setText(chat.sendingTicket ? R.string.tool_ai_send : R.string.ai_help_typing);
        if (chat.busy()) return;
        TextView action = new TextView(this);
        action.setTextColor(0xFFFFAA55);
        action.setPadding(dp(20),dp(14),dp(20),dp(14));
        if (chat.error != null || chat.unanswered()) {
            action.setText(chat.error == null ? getString(R.string.tool_ai_retry) : chat.error);
            if (chat.unanswered()) action.setOnClickListener(v -> {
                if (OnlineFeatures.available(this))
                    chat.ask(server, chat.items.optJSONObject(chat.items.length()-1).optString("content"), buildContext(), true);
            });
        } else if (!chat.ticket.isEmpty()) {
            action.setText(R.string.tool_ai_ticket);
            action.setOnClickListener(v -> openTicket());
        } else return;
        messages.addView(action);
        notice = action;
    }

    private void options() {
        KodaSheet sheet = KodaSheet.menu(this, getString(R.string.tool_ai_menu), getString(R.string.tool_ai_local));
        sheet.row(R.drawable.ic_tool_new_chat, getString(R.string.tool_ai_new), null, false, v -> {
            sheet.sheet.dismiss();
            display(UUID.randomUUID().toString());
        });
        if (chat.items.length()>0) {
            if (!chat.busy() && chat.ticket.isEmpty())
                sheet.row(R.drawable.ic_tool_support, getString(R.string.ai_help_human), getString(R.string.tool_ai_send), false, v -> {
                    sheet.sheet.dismiss();
                    confirmHuman();
                });
            if (!chat.ticket.isEmpty()) sheet.row(R.drawable.ic_lucide_ticket, getString(R.string.tool_ai_ticket), null, false, v -> {
                sheet.sheet.dismiss();
                openTicket();
            });
            if (!chat.sendingTicket) sheet.row(R.drawable.ic_tool_trash, getString(R.string.tool_ai_delete),null,true,v -> {
                sheet.sheet.dismiss();
                KodaSheet confirm = KodaSheet.create(this,getString(R.string.tool_ai_delete),getString(R.string.tool_ai_forget));
                confirm.primaryWithCountdown(getString(R.string.tool_ai_delete), 2, click -> {
                    confirm.sheet.dismiss();
                    chat.delete();
                    display(UUID.randomUUID().toString());
                });
                confirm.secondary(getString(R.string.sd_action_cancel), click -> confirm.sheet.dismiss());
                confirm.showStyled();
            });
        }
        for (File file : conversations()) {
            if (file.getName().equals(chat.id())) continue;
            AiConversation other = AiConversation.open(this,directory,file.getName());
            JSONObject item = other.items.optJSONObject(0);
            if (item == null) continue;
            String title = item.optString("content").replace('\n',' ');
            sheet.row(R.drawable.ic_tool_chat, title.substring(0,Math.min(title.length(),65)),
                    java.text.DateFormat.getDateTimeInstance(3,3).format(new Date(file.lastModified())),false,
                    v -> { sheet.sheet.dismiss(); display(file.getName()); });
        }
        sheet.showStyled();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (chat != null && !chat.ticket.isEmpty() && eu.kodanetwork.mchost.App.getPrefs(this)
                .getBoolean("ai_withdrawn_" + chat.ticket,false)) {
            chat.ticket = "";
            render(false);
        }
        Window window = getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(getColor(R.color.card_surface)));
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
        }
        androidx.core.view.WindowInsetsControllerCompat bars =
                androidx.core.view.WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);

        View root = findViewById(R.id.ai_help_root);
        if (root != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                androidx.core.graphics.Insets ime =
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
                androidx.core.graphics.Insets sys =
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
                View spacer = findViewById(R.id.ai_status_bar_spacer);
                if (spacer != null && spacer.getLayoutParams().height != sys.top) {
                    spacer.getLayoutParams().height = sys.top;
                    spacer.setLayoutParams(spacer.getLayoutParams());
                }
                int bottom = Math.max(ime.bottom, sys.bottom);
                View inputBar = findViewById(R.id.ll_ai_help_input);
                if (inputBar != null) {
                    ViewGroup.MarginLayoutParams lp =
                            (ViewGroup.MarginLayoutParams) inputBar.getLayoutParams();
                    if (lp.bottomMargin != bottom) {
                        lp.bottomMargin = bottom;
                        inputBar.setLayoutParams(lp);
                    }
                }
                v.setPadding(0, 0, 0, 0);
                if (ime.bottom > 0 && scroller != null) {
                    scroller.post(() -> scroller.fullScroll(View.FOCUS_DOWN));
                }
                return androidx.core.view.WindowInsetsCompat.CONSUMED;
            });
            root.requestApplyInsets();
        }
    }

    private String activityGreeting() {
        return crashContext != null && !crashContext.isEmpty()
                ? getString(R.string.ai_help_greeting_crash)
                : getString(R.string.ai_help_greeting);
    }

    private void sendCurrent() {
        if (chat.busy()) return;
        if (!OnlineFeatures.available(this)) {
            android.widget.Toast.makeText(this, R.string.sd_toast_no_internet, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        if (text.isEmpty()) {
            eu.kodanetwork.mchost.util.ChatSendNudge.play(send);
            return;
        }
        input.setText("");
        flyOutSendButton();
        beginSendFill();
        chat.ask(server, text, buildContext(), false);
    }

    private String buildContext() {
        StringBuilder b = new StringBuilder();
        if (crashContext != null && !crashContext.isEmpty()) {
            b.append("Crash: ").append(crashContext).append('\n');
        }
        if (crashLog != null && !crashLog.isEmpty()) {
            int from = Math.max(0, crashLog.length() - 12000);
            b.append(crashLog.substring(from));
        }
        return b.toString();
    }

    /** the bubble is plain text; markdown symbols read like noise on a phone */
    private String plainAnswer(String answer) {
        if (answer == null) return "";
        return answer.replace("**", "").replace("__", "").replace("`", "");
    }

    private void appendBubble(String text, boolean user, boolean animate) {
        appendBubble(text,user,animate,System.currentTimeMillis());
    }

    private void appendBubble(String text, boolean user, boolean animate, long timestamp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);
        row.setPadding(dp(8), dp(2), dp(8), dp(2));

        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setBackground(bubbleBackground(user));
        // short messages still need room for the time on one line
        bubble.setMinimumWidth(dp(84));

        TextView body = new TextView(this);
        body.setText(text == null ? "" : text);
        body.setTextSize(14f);
        body.setTextIsSelectable(true);
        body.setTextColor(ThemeHelper.isLightMode(this)?0xFF211F1C:user ? 0xFFFFFFFF : 0xFFF0F0F2);
        body.setLineSpacing(dp(2), 1f);
        body.setPadding(dp(12), dp(9), dp(12), dp(5));
        body.setMaxWidth(dp(260));
        Typeface koda = ResourcesCompat.getFont(this, R.font.font_koda);
        if (koda != null) body.setTypeface(koda);
        bubble.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView time = new TextView(this);
        time.setText(clock.format(new Date(timestamp)));
        time.setTextSize(10f);
        time.setTextColor(ThemeHelper.isLightMode(this)?0xFF65594F:user ? 0xFFD8C4B0 : 0xFF9A9A9A);
        time.setGravity(Gravity.END);
        time.setPadding(dp(12), 0, dp(12), dp(6));
        bubble.addView(time, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.setMargins(user ? dp(36) : 0, dp(2), user ? 0 : dp(36), dp(2));
        row.addView(bubble, bp);
        messages.addView(row);

        scroller.post(() -> {
            scroller.fullScroll(View.FOCUS_DOWN);
            if (animate && user) {
                // wait one frame so the bubble has its final size and position
                bubble.postOnAnimation(() -> ChatFlight.launch(
                        findViewById(R.id.ai_help_root), send, bubble));
            }
        });
        if (!user && animate) {
            bubble.setAlpha(0f);
            bubble.setTranslationX(-dp(10));
            bubble.setScaleX(0.96f);
            bubble.setScaleY(0.96f);
            bubble.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .setDuration(220).start();
        }
    }

    private GradientDrawable bubbleBackground(boolean user) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        if (ThemeHelper.isLightMode(this)) bg.setColor(user ? 0xFFFFE6CC : 0xFFF3F2EF);
        else if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(this)) bg.setColor(user ? 0xFF343434 : 0xFF1B1B1B);
        else bg.setColor(user ? 0xFF3A2A20 : 0xFF1F1F1F);
        return bg;
    }

    private void setTyping(boolean on) {
        typing.setVisibility(on ? View.VISIBLE : View.GONE);
        send.setEnabled(!on);
        send.setAlpha(on ? 0.5f : 1f);
    }

    private void updateInputBackground() {
        if (inputPill == null) return;
        ThemeHelper.setComposerBackground(inputPill, input.hasFocus()
                ? R.drawable.bg_chat_input_focus : R.drawable.bg_chat_input_idle);
    }

    private void beginSendFill() {
        if (inputPill == null) return;
        ThemeHelper.setComposerBackground(inputPill, R.drawable.bg_chat_input_progress);
        final android.graphics.drawable.Drawable bg = inputPill.getBackground();
        bg.setLevel(0);
        fillAnim = ValueAnimator.ofInt(0, 9200);
        // the AI answer is the real wait: the bar creeps for a while and completes on reply
        fillAnim.setDuration(6000);
        fillAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.2f));
        fillAnim.addUpdateListener(a -> {
            if (inputPill.getBackground() == bg) bg.setLevel((Integer) a.getAnimatedValue());
        });
        fillAnim.start();
    }

    private void finishSendFill(boolean ok) {
        if (inputPill == null) return;
        if (fillAnim != null) {
            fillAnim.cancel();
            fillAnim = null;
        }
        final android.graphics.drawable.Drawable bg = inputPill.getBackground();
        if (ok) {
            ValueAnimator finish = ValueAnimator.ofInt(bg.getLevel(), 10000);
            finish.setDuration(160);
            finish.addUpdateListener(a -> {
                if (inputPill.getBackground() == bg) bg.setLevel((Integer) a.getAnimatedValue());
            });
            finish.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    updateInputBackground();
                }
            });
            finish.start();
        } else {
            updateInputBackground();
        }
    }

    private void flyOutSendButton() {
        if (send == null) return;
        send.animate().translationX(dp(58)).scaleX(0.7f).scaleY(0.7f).alpha(0f)
                .setDuration(160).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    send.setTranslationX(-dp(58));
                    send.setScaleX(1f);
                    send.setScaleY(1f);
                    send.animate().translationX(0f).alpha(1f)
                            .setDuration(200).setInterpolator(new DecelerateInterpolator())
                            .start();
                }).start();
    }

    private void confirmHuman() {
        KodaSheet sheet = KodaSheet.create(this, getString(R.string.ai_help_human),getString(R.string.tool_ai_share));
        sheet.primary(getString(R.string.tool_ai_send), v -> {
            sheet.sheet.dismiss();
            if (OnlineFeatures.available(this)) chat.share(server);
            else android.widget.Toast.makeText(this, R.string.sd_toast_no_internet, android.widget.Toast.LENGTH_SHORT).show();
        });
        sheet.secondary(getString(R.string.sd_action_cancel), v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    private void openTicket() {
        if (chat.ticket.isEmpty()) return;
        startActivity(new Intent(this, SupportChatActivity.class)
                .putExtra("TICKET_ID", chat.ticket).putExtra("TICKET_TITLE", getString(R.string.ai_help_title))
                .putExtra("TICKET_STATUS", "OPEN").putExtra("TICKET_TYPE", "QUESTION"));
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
