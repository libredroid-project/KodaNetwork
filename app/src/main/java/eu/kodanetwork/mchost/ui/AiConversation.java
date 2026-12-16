// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.content.Context;
import android.util.AtomicFile;
import androidx.lifecycle.MutableLiveData;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.AiHelper;
import eu.kodanetwork.mchost.util.AiSupportEscalation;

/** Main-thread state. Pending requests keep their own chat alive across navigation. */
final class AiConversation {
    private static final Map<File,AiConversation> pending = new HashMap<>();
    private final File path;
    private final Context app;
    final MutableLiveData<Boolean> changed = new MutableLiveData<>();
    JSONArray items = new JSONArray();
    String ticket = "";
    String error;
    boolean deleted;
    boolean sendingTicket;

    static File folder(Context context, String server) {
        String scope = App.getPrefs(context).getString("app_uuid","") + "/" + server;
        return new File(context.getNoBackupFilesDir(), "ai/" +
                UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8)));
    }

    static AiConversation open(Context context, File folder, String id) {
        File path = new File(folder, UUID.fromString(id).toString());
        AiConversation current = pending.get(path);
        return current != null ? current : new AiConversation(context.getApplicationContext(), path);
    }

    private AiConversation(Context app, File path) {
        this.app = app;
        this.path = path;
        try {
            JSONObject data = new JSONObject(new String(new AtomicFile(path).readFully(), StandardCharsets.UTF_8));
            items = data.getJSONArray("messages");
            ticket = data.optString("ticket");
        } catch (IOException | JSONException ignored) {}
    }

    String id() { return path.getName(); }
    boolean busy() { return pending.containsKey(path); }
    boolean unanswered() {
        return items.length() > 0 && "user".equals(items.optJSONObject(items.length()-1).optString("role"));
    }

    private void save() {
        if (deleted) return;
        AtomicFile file = new AtomicFile(path);
        FileOutputStream out = null;
        try {
            byte[] data = new JSONObject().put("messages",items).put("ticket",ticket)
                    .toString().getBytes(StandardCharsets.UTF_8);
            out = file.startWrite();
            out.write(data);
            file.finishWrite(out);
        } catch (IOException | JSONException e) {
            if (out != null) file.failWrite(out);
            error = app.getString(R.string.tool_ai_unsaved);
        }
    }

    void delete() {
        deleted = true;
        new AtomicFile(path).delete();
    }

    private void append(String role, String text) {
        try {
            items.put(new JSONObject().put("role",role).put("content",text).put("time",System.currentTimeMillis()));
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        save();
    }

    void ask(ServerInstance server, String text, String context, boolean retry) {
        if (busy() || deleted) return;
        error = null;
        if (!retry) append("user", text);
        pending.put(path, this);
        changed.setValue(true);
        new Thread(() -> {
            try {
                String answer = AiHelper.askHelpSync(app, server, items, context);
                if (answer == null || answer.trim().isEmpty()) throw new IOException();
                finish(() -> append("assistant", answer));
            } catch (Exception e) {
                finish(() -> error = e instanceof AiHelper.RateLimitException
                        ? app.getString(R.string.ai_rate_limited, ((AiHelper.RateLimitException)e).used)
                        : app.getString(R.string.tool_ai_retry));
            }
        }, "KodaHelp").start();
    }

    private void finish(Runnable action) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            pending.remove(path);
            sendingTicket = false;
            if (deleted) return;
            action.run();
            changed.setValue(false);
        });
    }

    void share(ServerInstance server) {
        if (busy() || deleted || items.length()==0 || !ticket.isEmpty()) return;
        pending.put(path,this);
        sendingTicket = true;
        error = null;
        changed.setValue(true);
        AiSupportEscalation.create(app, server, items, id(), new AiSupportEscalation.Callback() {
            public void onCreated(String id) { finish(() -> { ticket = id; save(); }); }
            public void onFailed(String reason) { finish(() -> error = app.getString(R.string.ai_help_ticket_failed)); }
        });
    }
}
