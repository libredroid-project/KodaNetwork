/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.json.JSONArray;
import org.json.JSONObject;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.AiHelper;
import eu.kodanetwork.mchost.util.AiSupportEscalation;

/**
 * the help chat behind "I need more help". It starts as an AI ticket, keeps the
 * context of the crash, and turns into a real support ticket after three prompts
 * or when the user asks for a human directly.
 */
public final class AiHelpSheet {

    private final Activity activity;
    private final ServerInstance server;
    private final String crashContext;
    private final String crashLog;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final JSONArray history = new JSONArray();

    private BottomSheetDialog sheet;
    private LinearLayout messages;
    private ScrollView scroller;
    private EditText input;
    private ImageButton send;
    private TextView typing;
    private int userPrompts;
    private boolean escalated;
    private boolean busy;

    private AiHelpSheet(Activity activity, ServerInstance server, String crashContext, String crashLog) {
        this.activity = activity;
        this.server = server;
        this.crashContext = crashContext;
        this.crashLog = crashLog;
    }

    public static void show(Activity activity, ServerInstance server,
                            String crashReason, String crashLog) {
        if (activity == null || activity.isFinishing() || !OnlineFeatures.available(activity)) return;
        if (!AiHelper.hasConsent(activity)) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                    .setTitle(activity.getString(R.string.ai_consent_title))
                    .setMessage(activity.getString(R.string.ai_consent_message))
                    .setPositiveButton(activity.getString(R.string.ai_consent_agree), (d, w) -> {
                        AiHelper.setConsent(activity, true);
                        show(activity, server, crashReason, crashLog);
                    })
                    .setNegativeButton(activity.getString(R.string.sd_action_cancel), null)
                    .show();
            return;
        }
        new AiHelpSheet(activity, server, crashReason, crashLog).open();
    }

    private void open() {
        sheet = new BottomSheetDialog(activity, R.style.KodaBottomSheetDialog);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_ai_sheet);
        root.setClipToOutline(true);
        // no bottom padding: the input bar has square lower corners and sits on the keyboard
        root.setPadding(dp(20), dp(12), dp(20), 0);

        View handle = new View(activity);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0xFF3A3A44);
        hb.setCornerRadius(dp(2));
        handle.setBackground(hb);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(32), dp(4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(14);
        root.addView(handle, hp);

        TextView brand = new TextView(activity);
        brand.setText("KODA AI");
        brand.setTextSize(11f);
        brand.setLetterSpacing(0.18f);
        brand.setTextColor(0xFFFF8C38);
        Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(
                activity, R.font.font_koda);
        if (koda != null) brand.setTypeface(koda, Typeface.BOLD);
        root.addView(brand);

        TextView title = new TextView(activity);
        title.setText(activity.getString(R.string.ai_help_title));
        title.setTextColor(0xFFF5F5F7);
        title.setTextSize(21f);
        title.setPadding(0, dp(6), 0, 0);
        if (koda != null) title.setTypeface(koda, Typeface.BOLD);
        root.addView(title);

        TextView hint = new TextView(activity);
        hint.setText(activity.getString(R.string.ai_help_hint));
        hint.setTextColor(0xFF8A8A9A);
        hint.setTextSize(12f);
        hint.setPadding(0, dp(4), 0, dp(10));
        root.addView(hint);

        scroller = new ScrollView(activity);
        scroller.setFillViewport(false);
        messages = new LinearLayout(activity);
        messages.setOrientation(LinearLayout.VERTICAL);
        scroller.addView(messages, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        typing = new TextView(activity);
        typing.setText(activity.getString(R.string.ai_help_typing));
        typing.setTextColor(0xFF8A8A9A);
        typing.setTextSize(12f);
        typing.setVisibility(View.GONE);
        typing.setGravity(Gravity.START);
        typing.setPadding(dp(12), dp(4), 0, dp(2));
        root.addView(typing);

        LinearLayout inputRow = new LinearLayout(activity);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(activity);
        input.setHint(activity.getString(R.string.ai_help_hint_input));
        input.setHintTextColor(0xFF8A8A9A);
        input.setTextColor(0xFFF5F5F7);
        input.setTextSize(13f);
        input.setSingleLine(false);
        input.setMaxLines(3);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setBackgroundResource(R.drawable.bg_chat_input_idle);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        if (koda != null) input.setTypeface(koda);
        input.setOnFocusChangeListener((v, hasFocus) -> input.setBackgroundResource(
                hasFocus ? R.drawable.bg_chat_input_focus : R.drawable.bg_chat_input_idle));
        inputRow.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        send = new ImageButton(activity);
        send.setBackgroundResource(R.drawable.bg_chat_send_circle);
        send.setImageResource(R.drawable.ic_send_custom);
        androidx.core.widget.ImageViewCompat.setImageTintList(send,
                android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        send.setContentDescription(activity.getString(R.string.chat_send));
        send.setPadding(dp(13), dp(13), dp(13), dp(13));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sp.setMargins(dp(8), 0, 0, 0);
        inputRow.addView(send, sp);

        // a plain text link, no Material outline or elevation around it
        TextView human = new TextView(activity);
        human.setText(activity.getString(R.string.ai_help_human));
        human.setTextColor(0xFFFF8C38);
        human.setTextSize(12f);
        human.setGravity(Gravity.CENTER);
        human.setPadding(0, dp(10), 0, dp(10));
        android.util.TypedValue ripple = new android.util.TypedValue();
        activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        human.setBackgroundResource(ripple.resourceId);
        LinearLayout.LayoutParams humanParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        humanParams.topMargin = dp(2);
        root.addView(human, humanParams);

        // the input is the lowest element so its square bottom corners sit on the keyboard
        root.addView(inputRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        send.setOnClickListener(v -> {
            flyOutSendButton();
            sendMessage();
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage();
                return true;
            }
            return false;
        });
        human.setOnClickListener(v -> confirmHuman());

        sheet.setContentView(root);
        sheet.setCancelable(true);
        if (sheet.getWindow() != null) {
            sheet.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        // the bottom sheet draws edge to edge, so ADJUST_RESIZE alone leaves the input
        // behind the keyboard. lift the whole content by the keyboard height instead.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets ime =
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
            androidx.core.graphics.Insets bars =
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            int keyboard = Math.max(0, ime.bottom - bars.bottom);
            v.setPadding(dp(20), dp(12), dp(20), keyboard);
            return insets;
        });
        OnlineFeatures.dismissOffline(sheet);
        sheet.show();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setNavigationBarColor(0xFF241C18);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                sheet.getWindow().setNavigationBarContrastEnforced(false);
            }
        }
        View bottom = sheet.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (bottom != null) {
            bottom.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
            BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(bottom);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            behavior.setSkipCollapsed(true);
            behavior.setDraggable(true);
        }
        eu.kodanetwork.mchost.util.KodaSheetMotion.reveal(root);

        String greeting = crashContext != null && !crashContext.isEmpty()
                ? activity.getString(R.string.ai_help_greeting_crash)
                : activity.getString(R.string.ai_help_greeting);
        appendBubble(greeting, false);
    }

    private void flyOutSendButton() {
        if (send == null) return;
        send.animate().scaleX(1.35f).scaleY(1.35f).alpha(0f).translationY(-dp(18))
                .setDuration(150).withEndAction(() -> {
                    send.setScaleX(1f);
                    send.setScaleY(1f);
                    send.setAlpha(1f);
                    send.setTranslationY(0f);
                }).start();
    }

    private void sendMessage() {
        if (!OnlineFeatures.available(activity)) return;
        if (busy) return;
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        if (text.isEmpty()) {
            eu.kodanetwork.mchost.util.ChatSendNudge.play(send);
            return;
        }
        input.setText("");
        // the sheet only asks the first question; the conversation moves to a real
        // screen where the nested sheet drag cannot swallow the scroll gestures
        final String first = text;
        send.postDelayed(() -> {
            if (sheet != null && sheet.isShowing()) sheet.dismiss();
            AiHelpActivity.open(activity, server, crashContext, crashLog, first, false);
        }, 120);
    }

    private void ask(final String text) {
        if (!OnlineFeatures.available(activity)) return;
        busy = true;
        setTyping(true);
        new Thread(() -> {
            try {
                String answer = AiHelper.askHelpSync(activity, server, history, text, buildContext());
                main.post(() -> {
                    setTyping(false);
                    busy = false;
                    appendBubble(answer, false);
                    try {
                        history.put(new JSONObject().put("role", "assistant").put("content", answer));
                    } catch (Exception ignored) {
                    }
                    if (userPrompts >= 3 && !escalated) escalate();
                });
            } catch (Exception e) {
                main.post(() -> {
                    setTyping(false);
                    busy = false;
                    appendBubble(activity.getString(R.string.ai_error_prefix) + " "
                            + (e.getMessage() == null ? "unknown" : e.getMessage()), false);
                });
            }
        }, "KodaAiHelp").start();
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

    private void confirmHuman() {
        if (escalated) return;
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.ai_help_human))
                .setMessage(activity.getString(R.string.ai_help_human_confirm))
                .setPositiveButton(activity.getString(R.string.ai_apply),
                        (d, w) -> escalate())
                .setNegativeButton(activity.getString(R.string.sd_action_cancel), null)
                .show();
    }

    private void escalate() {
        if (escalated) return;
        escalated = true;
        appendBubble(activity.getString(R.string.ai_help_escalate), false);
        setTyping(true);
        AiSupportEscalation.create(activity, server, history, new AiSupportEscalation.Callback() {
            @Override
            public void onCreated(String ticketId) {
                setTyping(false);
                if (sheet != null) sheet.dismiss();
                android.widget.Toast.makeText(activity,
                        activity.getString(R.string.ai_help_ticket_created),
                        android.widget.Toast.LENGTH_LONG).show();
                android.content.Intent intent = new android.content.Intent(
                        activity, SupportChatActivity.class);
                intent.putExtra("TICKET_ID", ticketId);
                intent.putExtra("TICKET_TITLE", "Koda AI help");
                intent.putExtra("TICKET_STATUS", "OPEN");
                activity.startActivity(intent);
            }

            @Override
            public void onFailed(String message) {
                setTyping(false);
                escalated = false;
                android.widget.Toast.makeText(activity,
                        activity.getString(R.string.ai_help_ticket_failed) + " " + message,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private void appendBubble(String text, boolean user) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);
        TextView bubble = new TextView(activity);
        bubble.setText(text == null ? "" : text);
        bubble.setTextSize(13f);
        bubble.setTextColor(user ? 0xFFFFFFFF : 0xFFF0F0F2);
        bubble.setLineSpacing(dp(2), 1f);
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(user ? 0xFF3A2A20 : 0xFF1F1F1F);
        bubble.setBackground(bg);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.setMargins(user ? dp(36) : 0, dp(4), user ? 0 : dp(36), dp(4));
        row.addView(bubble, bp);
        bubble.setAlpha(0f);
        bubble.setTranslationY(dp(8));
        bubble.setScaleX(0.86f);
        bubble.setScaleY(0.86f);
        messages.addView(row);
        bubble.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f))
                .setDuration(220).start();
        scroller.post(() -> scroller.fullScroll(View.FOCUS_DOWN));
    }

    private void setTyping(boolean on) {
        typing.setVisibility(on ? View.VISIBLE : View.GONE);
        send.setEnabled(!on);
        send.setAlpha(on ? 0.5f : 1f);
    }

    private int dp(float value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }
}
