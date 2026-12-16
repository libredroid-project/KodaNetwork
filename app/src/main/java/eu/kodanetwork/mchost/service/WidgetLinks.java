// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Widget IDs are launcher instances, not indices into the server list. Only :widgetProvider
 * writes bindings. The hosting process can verify a button using the same atomic file. */
final class WidgetLinks {
    private static final long PIN_WINDOW = 90_000;
    private static AtomicFile file(Context ctx, String name) {
        return new AtomicFile(new File(ctx.getNoBackupFilesDir(), "widget-" + name + ".json"));
    }

    private static JSONObject read(AtomicFile file) {
        try {
            // Do not perform AtomicFile recovery in the reader process. It could remove
            // an in-flight .new file while the other process is publishing a selection.
            return new JSONObject(new String(Files.readAllBytes(file.getBaseFile().toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException absent) { return new JSONObject(); }
    }

    private static void write(AtomicFile file, JSONObject data) {
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            stream.write(data.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (IOException failure) {
            file.failWrite(stream);
            Log.w("Koda", "Could not save widget selection", failure);
        }
    }

    static String target(Context ctx, int id) {
        return read(file(ctx, "link-" + id)).optString("server");
    }

    static void bind(Context ctx, int id, String server, boolean provisional) {
        if (id <= 0 || server.isEmpty()) return;
        try {
            write(file(ctx, "link-" + id), new JSONObject().put("server", server)
                    .put("provisional", provisional));
        } catch (JSONException impossible) { throw new AssertionError(impossible); }
    }

    static void remove(Context ctx, int id) {
        file(ctx, "link-" + id).delete();
        ctx.getSharedPreferences("widget_servers", 0).edit().remove("server" + id).apply();
    }

    // Some launchers send UPDATE but omit the pin callback. Record which IDs were
    // present before the request. Never apply the request to an existing widget.
    static String beginPin(Context ctx, String server, int[] existing, long now) throws JSONException {
        String token = java.util.UUID.randomUUID().toString();
        write(file(ctx, "pin"), new JSONObject().put("server", server).put("at", now).put("token", token)
                .put("before", new JSONArray(existing)));
        return token;
    }

    static void cancelPin(Context ctx) { file(ctx, "pin").delete(); }

    private static void consume(Context ctx, String token) {
        if (token.equals(read(file(ctx,"pin")).optString("token"))) {
            ctx.getSharedPreferences("widget_servers",0).edit().putString("consumed", token).apply();
        }
    }

    static void confirmed(Context ctx, int id, String server, String token) {
        consume(ctx, token);
        JSONObject link = read(file(ctx, "link-" + id));
        // A delayed callback must not undo the user's choice from the server picker.
        if (!link.has("server") || link.optBoolean("provisional")) bind(ctx, id, server, false);
    }

    static String resolve(Context ctx, int id, int[] active, long now) {
        String known = target(ctx, id);
        if (!known.isEmpty()) return known;
        String old = ctx.getSharedPreferences("widget_servers", 0).getString("server" + id, "");
        if (!old.isEmpty()) {
            bind(ctx, id, old, false);
            return old;
        }
        JSONObject pending = read(file(ctx, "pin"));
        String token = pending.optString("token");
        if (token.isEmpty() || token.equals(ctx.getSharedPreferences("widget_servers",0).getString("consumed",""))) return "";
        long age = now - pending.optLong("at");
        JSONArray before = pending.optJSONArray("before");
        if (before == null || age < 0 || age > PIN_WINDOW) return "";
        int candidate = -1;
        outer: for (int current : active) {
            for (int i=0; i<before.length(); i++) if (before.optInt(i)==current) continue outer;
            if (candidate != -1) return ""; // ambiguous, let the user pick
            candidate = current;
        }
        if (candidate != id) return "";
        String server = pending.optString("server");
        bind(ctx, id, server, true);
        consume(ctx,token);
        return server;
    }
}
