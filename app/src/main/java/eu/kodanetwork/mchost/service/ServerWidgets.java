// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.util.AtomicFile;
import android.os.Bundle;
import eu.kodanetwork.mchost.ui.WidgetServerActivity;
import eu.kodanetwork.mchost.util.ServerHealth;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.*;
import eu.kodanetwork.mchost.ui.MainActivity;
import java.io.*;
import java.util.*;
import org.json.*;

/** Main process publishes a small display snapshot. Xiaomi's widget process never starts the hosting stack. */
public final class ServerWidgets extends AppWidgetProvider {
    public static final String OPEN = "widget_dashboard_id";
    private static final String SELECT = "eu.kodanetwork.mchost.widget.SELECT";
    private static final String PIN = "eu.kodanetwork.mchost.widget.PIN";
    private static final String XIAOMI = "miui.appwidget.action.APPWIDGET_UPDATE";
    private static final String REFRESH = "eu.kodanetwork.mchost.widget.REFRESH";
    private static String lastSnapshot;

    public static Intent dashboard(Context ctx,String id) {
        return new Intent(ctx,MainActivity.class).setAction(Intent.ACTION_VIEW)
                .setData(new Uri.Builder().scheme("koda").authority("dashboard").appendPath(id).build())
                .putExtra(OPEN,id);
    }

    private static ShortcutInfo shortcut(Context ctx,ServerInstance s) {
        String label=s.getName().trim();
        if (label.isEmpty()) label=ctx.getString(R.string.app_name);
        return new ShortcutInfo.Builder(ctx,"server-"+s.getId())
                .setShortLabel(label).setIcon(Icon.createWithResource(ctx,R.mipmap.ic_launcher))
                .setIntent(dashboard(ctx,s.getId())).build();
    }

    /** A true return value means the launcher accepted the request, not that the user approved it. */
    public static boolean pin(Context ctx,ServerInstance s) {
        try {
            ShortcutManager manager=ctx.getSystemService(ShortcutManager.class);
            return manager!=null && manager.isRequestPinShortcutSupported() &&
                    manager.requestPinShortcut(shortcut(ctx,s),null);
        } catch (RuntimeException unavailable) { return false; }
    }

    public static boolean dynamic(Context ctx,ServerInstance s) {
        try {
            ShortcutManager manager=ctx.getSystemService(ShortcutManager.class);
            return manager!=null && !manager.isRateLimitingActive()
                    && manager.addDynamicShortcuts(Collections.singletonList(shortcut(ctx,s)));
        } catch (RuntimeException unavailable) { return false; }
    }

    public static boolean pinWidget(Context ctx,ServerInstance s) {
        try {
            AppWidgetManager manager=AppWidgetManager.getInstance(ctx);
            if (manager==null || !manager.isRequestPinAppWidgetSupported()) return false;
            update(ctx,null);
            ComponentName provider=new ComponentName(ctx,ServerWidgets.class);
            long now=System.currentTimeMillis();
            Bundle preview=new Bundle();
            preview.putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,
                    WidgetViews.render(ctx,AppWidgetManager.INVALID_APPWIDGET_ID,snapshot(s,now),Bundle.EMPTY,now,now));
            String token=WidgetLinks.beginPin(ctx,s.getId(),manager.getAppWidgetIds(provider),now);
            Intent callback=new Intent(ctx,ServerWidgets.class).setAction(PIN)
                    .setData(new Uri.Builder().scheme("koda").authority("pin")
                            .appendPath(token).appendPath(s.getId()).build());
            // Only the system fills in the new widget ID. The component, action and target are fixed.
            int flags=PendingIntent.FLAG_ONE_SHOT;
            if (Build.VERSION.SDK_INT>=31) flags|=PendingIntent.FLAG_MUTABLE;
            if (manager.requestPinAppWidget(provider,preview,PendingIntent.getBroadcast(ctx,0,callback,flags))) return true;
        } catch (RuntimeException | JSONException unavailable) {
            android.util.Log.w("Koda","Cannot request pinned widget",unavailable);
        }
        WidgetLinks.cancelPin(ctx);
        return false;
    }

    private static AtomicFile file(Context ctx) {
        return new AtomicFile(new File(ctx.getNoBackupFilesDir(),"widget-display.json"));
    }

    static JSONObject snapshot(ServerInstance s,long now) throws JSONException {
        boolean online=s.state==ServerInstance.State.ONLINE;
        boolean measured=online && s.lastTpsSampleAt>0 && now-s.lastTpsSampleAt<60000;
        JSONObject row=new JSONObject().put("id",s.getId()).put("name",s.getName()).put("state",s.state.name())
                .put("players",online && !s.isDatabase()?s.onlinePlayers:-1).put("slots",s.getMaxPlayers())
                .put("ram",online && s.ramMeasured?s.ramUsageMB:-1).put("capacity",s.getRamMB())
                .put("tps",measured && Float.isFinite(s.currentTps)?s.currentTps:-1)
                .put("begin",s.health.began).put("progress",s.health.percent).put("banned",s.banned);
        if (s.getServerDir()!=null) {
            File icon=new File(s.getServerDir(),"server-icon.png");
            if (icon.isFile()) row.put("icon",icon.getAbsolutePath()).put("iconTime",icon.lastModified())
                    .put("iconRevision",s.iconRevision);
        }
        // Three time-aligned series, using only samples from this run. Missing readings
        // stay negative so an unavailable TPS source never becomes a perfect 20 TPS.
        if (online) {
            JSONArray history=new JSONArray();
            for (ServerHealth.Sample sample:s.health.history(Math.max(s.health.began,now-300000))) {
                history.put(new JSONArray().put(sample.at).put(s.isDatabase()?-1:sample.players)
                        .put(sample.ram).put(Float.isFinite(sample.tps)?sample.tps:-1));
            }
            row.put("history",history);
        }
        return row;
    }

    /** Main process only. The widget process must never open the encrypted settings. */
    private static boolean accepted(Context ctx) {
        return eu.kodanetwork.mchost.App.getPrefs(ctx).getBoolean("tos_accepted_v3",false);
    }

    public static synchronized void update(Context ctx,ServerInstance changed) {
        try {
            AppWidgetManager manager=AppWidgetManager.getInstance(ctx);
            int[] ids=manager.getAppWidgetIds(new ComponentName(ctx,ServerWidgets.class));
            if (changed!=null && ids.length==0) return;
            if (!accepted(ctx)) {
                if (file(ctx).getBaseFile().exists()) {
                    file(ctx).delete();
                    lastSnapshot=null;
                    if (ids.length>0) ctx.sendBroadcast(new Intent(ctx,ServerWidgets.class).setAction(REFRESH));
                }
                return;
            }
            long now=System.currentTimeMillis();
            JSONArray rows=new JSONArray();
            for (ServerInstance s:ServerRepo.get(ctx).all()) rows.put(snapshot(s,now));
            String text=rows.toString();
            AtomicFile snapshot=file(ctx);
            if (changed!=null && text.equals(lastSnapshot) &&
                    now-snapshot.getBaseFile().lastModified()<45000) return;
            FileOutputStream out=snapshot.startWrite();
            try {
                out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                snapshot.finishWrite(out);
            } catch (IOException e) {
                snapshot.failWrite(out);
                throw e;
            }
            lastSnapshot=text;
            if (ids.length>0) ctx.sendBroadcast(new Intent(ctx,ServerWidgets.class).setAction(REFRESH));
        } catch (Exception e) { android.util.Log.w("Koda","Widget refresh failed",e); }
    }

    public static boolean owns(Context ctx,int id) {
        if (id<=0) return false;
        AppWidgetManager manager=AppWidgetManager.getInstance(ctx);
        ComponentName provider=new ComponentName(ctx,ServerWidgets.class);
        AppWidgetProviderInfo info=manager.getAppWidgetInfo(id);
        if (info!=null && info.provider!=null) return provider.equals(info.provider);
        return Arrays.stream(manager.getAppWidgetIds(provider)).anyMatch(existing -> existing==id);
    }

    public static boolean select(Context ctx,int id,String server) {
        if (!accepted(ctx) || !owns(ctx,id) || ServerRepo.get(ctx).byId(server)==null) return false;
        update(ctx,null);
        ctx.sendBroadcast(new Intent(ctx,ServerWidgets.class).setAction(SELECT)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id).putExtra(OPEN,server));
        return true;
    }

    @Override public void onDeleted(Context ctx,int[] ids) {
        for(int id:ids) WidgetLinks.remove(ctx,id);
    }

    @Override public void onRestored(Context ctx,int[] oldIds,int[] newIds) {
        if (oldIds==null || newIds==null || oldIds.length!=newIds.length) return;
        // Read all sources first. The launcher can reuse an old ID in the same migration.
        String[] targets=new String[oldIds.length];
        for (int i=0;i<oldIds.length;i++) {
            if (oldIds[i]<=0 || newIds[i]<=0) return;
            targets[i]=WidgetLinks.resolve(ctx,oldIds[i],new int[0],0);
        }
        for (int i=0;i<newIds.length;i++) {
            if (targets[i].isEmpty()) WidgetLinks.remove(ctx,newIds[i]);
            else WidgetLinks.bind(ctx,newIds[i],targets[i],false);
        }
    }

    @Override public void onAppWidgetOptionsChanged(Context ctx,AppWidgetManager manager,int id,Bundle options) {
        if (options!=null && options.getBoolean("miuiIdChanged") && !options.getBoolean("miuiIdChangedComplete")) {
            int[] from=options.getIntArray("miuiOldIds"), to=options.getIntArray("miuiNewIds");
            if (from!=null && to!=null && from.length==to.length && to.length>0
                    && Arrays.stream(to).anyMatch(value -> value==id)
                    && Arrays.stream(from).allMatch(value -> value>0)
                    && Arrays.stream(to).distinct().count()==to.length
                    && Arrays.stream(to).allMatch(value -> owns(ctx,value))) {
                onRestored(ctx,from,to);
                Bundle complete=new Bundle();
                complete.putBoolean("miuiIdChangedComplete",true);
                for (int target:to) manager.updateAppWidgetOptions(target,complete);
                onUpdate(ctx,manager,to);
                return;
            }
        }
        onUpdate(ctx,manager,new int[]{id});
    }

    @Override public void onUpdate(Context ctx,AppWidgetManager manager,int[] ids) {
        AtomicFile snapshot=file(ctx);
        Map<String,JSONObject> rows=new HashMap<>();
        long updated=snapshot.getBaseFile().lastModified();
        try {
            JSONArray list=new JSONArray(new String(java.nio.file.Files.readAllBytes(snapshot.getBaseFile().toPath()),java.nio.charset.StandardCharsets.UTF_8));
            for (int i=0;i<list.length();i++) {
                JSONObject row=list.optJSONObject(i);
                if (row!=null) rows.put(row.optString("id"),row);
            }
        } catch (IOException | JSONException unavailable) {
            // Until the app publishes its first post-consent snapshot, show no server or controls.
            android.widget.RemoteViews setup=new android.widget.RemoteViews(ctx.getPackageName(),R.layout.server_widget_setup);
            setup.setOnClickPendingIntent(android.R.id.background,PendingIntent.getActivity(ctx,0,
                    new Intent(ctx,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
            for (int id:ids) manager.updateAppWidget(id,setup);
            return;
        }
        int[] active=manager.getAppWidgetIds(new ComponentName(ctx,ServerWidgets.class));
        long now=System.currentTimeMillis();
        for (int id:ids) {
            String server=WidgetLinks.resolve(ctx,id,active,now);
            JSONObject row=rows.get(server);
            manager.updateAppWidget(id,WidgetViews.render(ctx,id,row,manager.getAppWidgetOptions(id),updated,now));
        }
    }

    @Override public void onReceive(Context ctx,Intent intent) {
        String action=intent.getAction();
        AppWidgetManager manager=AppWidgetManager.getInstance(ctx);
        if (manager==null) return;
        if (SELECT.equals(action) || PIN.equals(action)) {
            int id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1);
            if (!owns(ctx,id)) return;
            if (PIN.equals(action) && intent.getData()!=null && intent.getData().getPathSegments().size()==2) {
                WidgetLinks.confirmed(ctx,id,intent.getData().getLastPathSegment(),intent.getData().getPathSegments().get(0));
            } else if (SELECT.equals(action) && intent.getStringExtra(OPEN)!=null) {
                WidgetLinks.bind(ctx,id,intent.getStringExtra(OPEN),false);
            }
            onUpdate(ctx,manager,new int[]{id});
        } else if (XIAOMI.equals(action) || REFRESH.equals(action)) {
            onUpdate(ctx,manager,manager.getAppWidgetIds(new ComponentName(ctx,ServerWidgets.class)));
        } else super.onReceive(ctx,intent);
    }

    static PendingIntent picker(Context ctx,int widgetId) {
        Intent picker=new Intent(ctx,WidgetServerActivity.class).setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .setData(Uri.parse("koda://widget/"+widgetId))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,widgetId);
        return PendingIntent.getActivity(ctx,widgetId,picker,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent control(Context ctx,int widgetId,String server,boolean stop,long run) {
        Intent command=new Intent(ctx,KodaServerService.class)
                .setAction(stop?KodaServerService.ACTION_STOP:KodaServerService.ACTION_START)
                .setData(new Uri.Builder().scheme("koda").authority("widget").appendPath(String.valueOf(widgetId))
                        .appendPath(server).appendPath(Long.toString(run)).build())
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,widgetId)
                .putExtra(KodaServerService.EXTRA_ID,server).putExtra("widget_run",run);
        return PendingIntent.getForegroundService(ctx,widgetId,command,
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // Reject stale taps after reassignment, deletion, a state change or a new server run.
    static boolean accepts(Context ctx,Intent intent,ServerInstance server) {
        int id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1);
        if (!accepted(ctx) || !owns(ctx,id) || !server.getId().equals(WidgetLinks.target(ctx,id))) return false;
        if (KodaServerService.ACTION_STOP.equals(intent.getAction())) {
            return server.state==ServerInstance.State.ONLINE && server.health.began==intent.getLongExtra("widget_run",-1);
        }
        return KodaServerService.ACTION_START.equals(intent.getAction()) && server.canRetryCrash();
    }
}
