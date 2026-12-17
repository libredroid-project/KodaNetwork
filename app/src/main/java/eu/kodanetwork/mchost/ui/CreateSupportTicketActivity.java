/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.network.supabase.SupportApi;
import eu.kodanetwork.mchost.util.ThemeHelper;

public class CreateSupportTicketActivity extends AppCompatActivity {

    private String ticketType;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(this)
                ? R.layout.activity_create_support_ticket_m3 : R.layout.activity_create_support_ticket);
        ThemeHelper.apply(this);

        ticketType = getIntent().getStringExtra("TICKET_TYPE");
        if (ticketType == null) ticketType = "BUG";

        TextView tvTitle = findViewById(R.id.tv_title);
        // ThemeHelper paints every tv_title and button 50 ms after onCreate. Mark
        // these two as already styled so the quiet form style survives the pass.
        tvTitle.setTag(R.id.tag_themed, "BLOCKED");
        tvTitle.setAllCaps(false);
        tvTitle.setLetterSpacing(0f);
        tvTitle.setTextColor(ThemeHelper.isLightMode(this) ? 0xFF17171A : 0xFFF5F5F7);
        tvTitle.setShadowLayer(0, 0, 0, 0);
        tvTitle.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda),
                android.graphics.Typeface.BOLD);
        tvTitle.setTextSize(20);

        com.google.android.material.button.MaterialButton createButton = findViewById(R.id.btn_create_ticket);
        createButton.setTag(R.id.tag_themed, "BLOCKED");
        createButton.setAllCaps(false);
        createButton.setLetterSpacing(0.04f);
        createButton.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda),
                android.graphics.Typeface.BOLD);
        createButton.setTextSize(14);

        EditText etReference = findViewById(R.id.et_reference);
        EditText etMessage = findViewById(R.id.et_message);
        android.view.View referenceSection = findViewById(R.id.ll_reference_section);
        // questions and ideas have no "reference", the message alone is the ticket.
        // "PERSONAL" comes from the crisis support screen: a private message, no diagnostics
        final boolean wantsReference = !("QUESTION".equals(ticketType) || "IDEA".equals(ticketType)
                || "PERSONAL".equals(ticketType));
        if ("PERSONAL".equals(ticketType)) {
            tvTitle.setText(R.string.ticket_personal_title);
            etMessage.setHint(R.string.ticket_personal_hint);
        } else if (ticketType.equals("SERVER_REPORT")) {
            tvTitle.setText(R.string.report_server);
            etReference.setHint(R.string.ticket_server_hint);
            etMessage.setHint(R.string.message_hint);
        } else if (ticketType.equals("QUESTION")) {
            tvTitle.setText(R.string.chat_type_question);
            etMessage.setHint(R.string.ticket_subject_question);
        } else if (ticketType.equals("IDEA")) {
            tvTitle.setText(R.string.chat_type_idea);
            etMessage.setHint(R.string.ticket_subject_idea);
        } else {
            tvTitle.setText(R.string.report_bug);
            etReference.setHint(R.string.ticket_bug_hint);
            etMessage.setHint(R.string.message_hint);
        }
        if (!wantsReference) {
            // no separate subject: the first line of the message becomes the title.
            // hide the whole section, not only the field, so no orphan label is left
            referenceSection.setVisibility(android.view.View.GONE);
        }

        android.widget.CompoundButton diagnostics = findViewById(R.id.ticket_diagnostics);
        diagnostics.setVisibility("BUG".equals(ticketType) ? android.view.View.VISIBLE : android.view.View.GONE);
        diagnostics.setText(getString(R.string.ticket_include_diagnostics, diagnosticSummary()));
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        findViewById(R.id.btn_create_ticket).setOnClickListener(v -> {
            String reference = etReference.getText().toString().trim();
            String message = ((EditText) findViewById(R.id.et_message)).getText().toString().trim();

            if (message.isEmpty() || (wantsReference && reference.isEmpty())) {
                Toast.makeText(this, R.string.ticket_fill_all, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!wantsReference) {
                reference = message.length() > 120 ? message.substring(0, 120) : message;
            }

            createTicket(reference, message, diagnostics.isChecked());
        });
    }

    static String diagnosticSummary() {
        return android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + " · Android " + android.os.Build.VERSION.RELEASE
                + " · KodaHosting " + eu.kodanetwork.mchost.BuildConfig.VERSION_NAME
                + " (" + eu.kodanetwork.mchost.BuildConfig.VERSION_CODE + ")";
    }

    static boolean includeDiagnostics(String type, boolean checked) {
        return checked && "BUG".equals(type);
    }

    private void createTicket(String reference, String message, boolean diagnostics) {
        if (!OnlineFeatures.available(this)) return;
        String uuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", null);
        String sessionToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("koda_session_token", null);
        String deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
        if (uuid == null) {
            Toast.makeText(this, R.string.ticket_not_logged_in, Toast.LENGTH_SHORT).show();
            return;
        }

        android.view.View send = findViewById(R.id.btn_create_ticket);
        if (!send.isEnabled()) return;
        send.setEnabled(false);
        new Thread(() -> {
            try {
                // at most 5 open tickets per device. the team stays on top of the queue and
                // nobody floods it with duplicates. resolved ones never count.
                try {
                    JSONObject listObj = new JSONObject();
                    listObj.put("p_reporter_uuid", uuid);
                    listObj.put("p_device_token", deviceToken);
                    String listResp = SupportApi.makeSupabaseRequest(
                            "rest/v1/rpc/rpc_get_tickets", "POST", listObj.toString(), null);
                    org.json.JSONArray existing = new org.json.JSONArray(listResp);
                    int open = 0;
                    for (int i = 0; i < existing.length(); i++) {
                        if (!"RESOLVED".equals(existing.getJSONObject(i).optString("status", "OPEN"))) {
                            open++;
                        }
                    }
                    if (open >= 5) {
                        runOnUiThread(() -> Toast.makeText(this,
                                getString(R.string.chat_ticket_limit), Toast.LENGTH_LONG).show());
                        return;
                    }
                } catch (Exception ignored) {
                    // a courtesy check: if the list fails, the ticket still goes through
                }

                if (ticketType.equals("SERVER_REPORT")) {
                    // server existence goes through the public status view
                    String checkResponse = SupportApi.makeSupabaseRequest(
                            "rest/v1/v_servers_public?host=eq." + reference + "&select=id", "GET", null, sessionToken);
                    if (checkResponse == null || checkResponse.equals("[]")) {
                        runOnUiThread(() -> Toast.makeText(this, R.string.ticket_server_missing, Toast.LENGTH_SHORT).show());
                        return;
                    }
                }

                // 1. create the ticket via rpc (device_token required since the security fix)
                JSONObject rpcObj = new JSONObject();
                rpcObj.put("p_reporter_uuid", uuid);
                rpcObj.put("p_device_token", deviceToken);
                rpcObj.put("p_ticket_type", ticketType);
                if (ticketType.equals("SERVER_REPORT")) {
                    rpcObj.put("p_reference_id", reference);
                    rpcObj.put("p_title", "Server Report: " + reference);
                } else {
                    rpcObj.put("p_reference_id", "");
                    rpcObj.put("p_title", reference);
                }

                String ticketResponseStr = SupportApi.makeSupabaseRequest(
                        "rest/v1/rpc/rpc_create_ticket", "POST", rpcObj.toString(), sessionToken);

                // postgrest returns a json string, e.g. "uuid"
                String ticketId = ticketResponseStr.replace("\"", "").trim();

                if (ticketId != null && !ticketId.isEmpty() && !ticketId.startsWith("{")) {
                    // 2. the first message
                    JSONObject msgObj = new JSONObject();
                    msgObj.put("p_ticket_id", ticketId);
                    msgObj.put("p_sender_uuid", uuid);
                    msgObj.put("p_device_token", deviceToken);
                    msgObj.put("p_message", message);

                    SupportApi.makeSupabaseRequest(
                            "rest/v1/rpc/rpc_create_ticket_message", "POST", msgObj.toString(), sessionToken);

                    // The ticket already exists. Optional device details must never trigger a resubmission.
                    boolean diagnosticFailure = false;
                    if (includeDiagnostics(ticketType, diagnostics)) {
                        try {
                            msgObj.put("p_message", "--- SYSTEM TELEMETRY ---\n" + diagnosticSummary());
                            SupportApi.makeSupabaseRequest("rest/v1/rpc/rpc_create_ticket_message",
                                    "POST", msgObj.toString(), sessionToken);
                        } catch (Exception unavailable) {
                            diagnosticFailure = true;
                        }
                    }
                    final boolean missingDetails = diagnosticFailure;
                    // 3. open the chat activity
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        int toast = missingDetails ? R.string.ticket_without_diagnostics
                                : "PERSONAL".equals(ticketType) ? R.string.ticket_personal_created : R.string.ticket_created;
                        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
                        Intent intent = new Intent(this, SupportChatActivity.class);
                        intent.putExtra("TICKET_ID", ticketId);
                        if (!"PERSONAL".equals(ticketType)) {
                            intent.putExtra("TICKET_TITLE", ticketType.equals("SERVER_REPORT")
                                    ? getString(R.string.report_server) + ": " + reference : reference);
                            intent.putExtra("TICKET_STATUS", "OPEN");
                        }
                        startActivity(intent);
                        finish();
                    });
                } else {
                    throw new Exception("Failed to retrieve created ticket");
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.ticket_create_failed, Toast.LENGTH_SHORT).show());
            } finally {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) send.setEnabled(true);
                });
            }
        }, "CreateSupportTicket").start();
    }
}
