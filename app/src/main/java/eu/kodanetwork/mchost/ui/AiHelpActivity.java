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
import eu.kodanetwork.mchost.util.AiSupportEscalation;
import eu.kodanetwork.mchost.util.ChatFlight;

/**
 * the AI help chat as a real screen. the bottom sheet only collects the first
 * question; from there on the conversation lives here, where scrolling, the
 * keyboard and long answers behave like the other chat screens.
 */
public class AiHelpActivity extends AppCompatActivity {

    public static final String EXTRA_SERVER_ID = "AI_SERVER_ID";
    public static final String EXTRA_CRASH_CONTEXT = "AI_CRASH_CONTEXT";
    public static final String EXTRA_CRASH_LOG = "AI_CRASH_LOG";
    public static final String EXTRA_PROMPT = "AI_PROMPT";
    public static final String EXTRA_HUMAN = "AI_HUMAN";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final JSONArray history = new JSONArray();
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
    private int userPrompts;
    private boolean escalated;
    private boolean busy;

    public static void open(Activity from, @Nullable ServerInstance server,
                            @Nullable String crashContext, @Nullable String crashLog,
                            @Nullable String prompt, boolean human) {
        if (from == null || from.isFinishing()) return;
        Intent intent = new Intent(from, AiHelpActivity.class);
        if (server != null) intent.putExtra(EXTRA_SERVER_ID, server.getId());
        if (crashContext != null) intent.putExtra(EXTRA_CRASH_CONTEXT, crashContext);
        if (crashLog != null) intent.putExtra(EXTRA_CRASH_LOG, crashLog);
        if (prompt != null) intent.putExtra(EXTRA_PROMPT, prompt);
        intent.putExtra(EXTRA_HUMAN, human);
        from.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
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
        findViewById(R.id.btn_ai_help_human).setOnClickListener(v -> confirmHuman());

        appendBubble(activityGreeting(), false, false);

        String prompt = getIntent().getStringExtra(EXTRA_PROMPT);
        if (prompt != null && !prompt.trim().isEmpty()) {
            String clean = prompt.trim();
            appendBubble(clean, true, false);
            remember("user", clean);
            userPrompts++;
            beginSendFill();
            ask(clean);
        } else if (getIntent().getBooleanExtra(EXTRA_HUMAN, false)) {
            escalate();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Window window = getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF241C18));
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
        if (busy) return;
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        if (text.isEmpty()) {
            eu.kodanetwork.mchost.util.ChatSendNudge.play(send);
            return;
        }
        input.setText("");
        flyOutSendButton();
        appendBubble(text, true, true);
        remember("user", text);
        userPrompts++;
        beginSendFill();
        ask(text);
    }

    private void ask(final String text) {
        busy = true;
        setTyping(true);
        new Thread(() -> {
            try {
                String answer = AiHelper.askHelpSync(this, server, history, text, buildContext());
                main.post(() -> {
                    setTyping(false);
                    busy = false;
                    finishSendFill(true);
                    appendBubble(plainAnswer(answer), false, false);
                    remember("assistant", answer);
                    if (userPrompts >= 3 && !escalated) escalate();
                });
            } catch (Exception e) {
                main.post(() -> {
                    setTyping(false);
                    busy = false;
                    finishSendFill(false);
                    appendBubble(getString(R.string.ai_error_prefix) + " "
                            + (e.getMessage() == null ? "unknown" : e.getMessage()), false, false);
                });
            }
        }, "KodaAiHelpScreen").start();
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

    private void remember(String role, String content) {
        try {
            history.put(new JSONObject().put("role", role).put("content", content));
        } catch (Exception ignored) {
        }
    }

    private void appendBubble(String text, boolean user, boolean animate) {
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
        body.setTextSize(13f);
        body.setTextColor(user ? 0xFFFFFFFF : 0xFFF0F0F2);
        body.setLineSpacing(dp(2), 1f);
        body.setPadding(dp(12), dp(9), dp(12), dp(5));
        body.setMaxWidth(dp(260));
        Typeface koda = ResourcesCompat.getFont(this, R.font.font_koda);
        if (koda != null) body.setTypeface(koda);
        bubble.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView time = new TextView(this);
        time.setText(clock.format(new Date()));
        time.setTextSize(10f);
        time.setTextColor(user ? 0xFFD8C4B0 : 0xFF9A9A9A);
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
        if (!user) {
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
        bg.setColor(user ? 0xFF3A2A20 : 0xFF1F1F1F);
        return bg;
    }

    private void setTyping(boolean on) {
        typing.setVisibility(on ? View.VISIBLE : View.GONE);
        send.setEnabled(!on);
        send.setAlpha(on ? 0.5f : 1f);
    }

    private void updateInputBackground() {
        if (inputPill == null) return;
        inputPill.setBackgroundResource(input.hasFocus()
                ? R.drawable.bg_chat_input_focus : R.drawable.bg_chat_input_idle);
    }

    private void beginSendFill() {
        if (inputPill == null) return;
        inputPill.setBackgroundResource(R.drawable.bg_chat_input_progress);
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
        if (escalated) return;
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.ai_help_human))
                .setMessage(getString(R.string.ai_help_human_confirm))
                .setPositiveButton(getString(R.string.ai_apply), (d, w) -> escalate())
                .setNegativeButton(getString(R.string.sd_action_cancel), null)
                .show();
    }

    private void escalate() {
        if (escalated) return;
        escalated = true;
        appendBubble(getString(R.string.ai_help_escalate), false, false);
        setTyping(true);
        AiSupportEscalation.create(this, server, history, new AiSupportEscalation.Callback() {
            @Override
            public void onCreated(String ticketId) {
                setTyping(false);
                appendBubble(getString(R.string.ai_help_ticket_created), false, false);
                main.postDelayed(() -> {
                    Intent intent = new Intent(AiHelpActivity.this, SupportChatActivity.class);
                    intent.putExtra("TICKET_ID", ticketId);
                    intent.putExtra("TICKET_TITLE", "AI help"
                            + (server == null ? "" : ": " + server.getName()));
                    intent.putExtra("TICKET_STATUS", "OPEN");
                    intent.putExtra("TICKET_TYPE", "QUESTION");
                    startActivity(intent);
                }, 650);
            }

            @Override
            public void onFailed(String reason) {
                setTyping(false);
                appendBubble(getString(R.string.ai_help_ticket_failed), false, false);
            }
        });
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
