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
package eu.kodanetwork.mchost.util;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.network.supabase.SupportApi;

/**
 * turns a finished AI help chat into a real support ticket. the transcript is the
 * first message, so a human can continue without asking the same questions again.
 */
public final class AiSupportEscalation {

    public interface Callback {
        void onCreated(String ticketId);
        void onFailed(String message);
    }

    private AiSupportEscalation() {
    }

    public static void create(Context context, ServerInstance server, JSONArray history,
                              Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String ticketId = null;
            String failure = "Could not create the ticket";
            try {
                String uuid = eu.kodanetwork.mchost.App.getPrefs(context).getString("app_uuid", "");
                String deviceToken = eu.kodanetwork.mchost.App.getPrefs(context).getString("device_token", "");
                String sessionToken = eu.kodanetwork.mchost.App.getPrefs(context).getString("koda_session_token", null);
                if (uuid == null || uuid.isEmpty()) {
                    throw new Exception("Not signed in");
                }

                String title = "AI help" + (server != null ? ": " + server.getName() : "");
                JSONObject create = new JSONObject();
                create.put("p_reporter_uuid", uuid);
                create.put("p_device_token", deviceToken);
                create.put("p_ticket_type", "QUESTION");
                create.put("p_reference_id", "");
                create.put("p_title", title);
                String response = SupportApi.makeSupabaseRequest(
                        "rest/v1/rpc/rpc_create_ticket", "POST", create.toString(), sessionToken);
                ticketId = response == null ? "" : response.replace("\"", "").trim();
                if (ticketId.isEmpty() || ticketId.startsWith("{")) {
                    throw new Exception(failure);
                }

                StringBuilder transcript = new StringBuilder("AI help transcript\n");
                if (server != null) {
                    transcript.append("Server: ").append(server.getName())
                            .append(" (").append(server.getType().name())
                            .append(" ").append(server.getVersion()).append(")\n");
                }
                transcript.append('\n');
                if (history != null) {
                    for (int i = 0; i < history.length(); i++) {
                        JSONObject item = history.optJSONObject(i);
                        if (item == null) continue;
                        String role = item.optString("role", "");
                        String content = item.optString("content", "");
                        if (content.isEmpty()) continue;
                        transcript.append("user".equals(role) ? "User: " : "Koda AI: ")
                                .append(content).append("\n\n");
                    }
                }

                JSONObject message = new JSONObject();
                message.put("p_ticket_id", ticketId);
                message.put("p_sender_uuid", uuid);
                message.put("p_device_token", deviceToken);
                message.put("p_message", transcript.toString());
                SupportApi.makeSupabaseRequest(
                        "rest/v1/rpc/rpc_create_ticket_message", "POST", message.toString(), sessionToken);
            } catch (Exception e) {
                if (e.getMessage() != null) failure = e.getMessage();
                ticketId = null;
            }
            final String id = ticketId;
            final String reason = failure;
            main.post(() -> {
                if (callback == null) return;
                if (id != null && !id.isEmpty()) callback.onCreated(id);
                else callback.onFailed(reason);
            });
        }, "KodaAiTicket").start();
    }
}
