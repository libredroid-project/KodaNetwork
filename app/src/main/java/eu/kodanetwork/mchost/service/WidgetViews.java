// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance.State;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

/** RemoteViews run in the launcher. Keep bitmaps small and never give it a server directory. */
final class WidgetViews {
    private static final int GREEN=0xFF6FE3B3, ORANGE=0xFFFFAB62, PURPLE=0xFFA8AEFF;
    private static final int RED=0xFFFF8176, GREY=0xFFBCB4B0;
    private static final int[] VALUES={R.id.widget_players,R.id.widget_ram,R.id.widget_tps};
    private static final int[] CHARTS={R.id.widget_players_chart,R.id.widget_ram_chart,R.id.widget_tps_chart};
    private static final int[] COLORS={GREEN,ORANGE,PURPLE};

    static RemoteViews render(Context ctx,int id,JSONObject row,Bundle options,long updated,long now) {
        RemoteViews view=new RemoteViews(ctx.getPackageName(),R.layout.server_widget);
        boolean portrait=ctx.getResources().getConfiguration().orientation!=Configuration.ORIENTATION_LANDSCAPE;
        int width=options.getInt(portrait?AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH:AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH);
        int height=options.getInt(portrait?AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT:AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT);
        float font=ctx.getResources().getConfiguration().fontScale;
        boolean narrow=width>0 && width<260 || font>1.3f;
        boolean tiny=width>0 && width<212;
        boolean showMetrics=row!=null && (height==0 || height>=68+32*font);
        boolean showChart=showMetrics && (height==0 || height>=74+32*font);
        String target=row==null?"":row.optString("id");
        State state=null;
        if (row!=null) try { state=State.valueOf(row.optString("state")); }
        catch (IllegalArgumentException oldFormat) { /* request fresh data when opening the dashboard */ }
        if (state!=State.OFFLINE && state!=State.CRASHED && state!=State.HIBERNATED
                && (now-updated>120000 || updated>now+60000)) state=null;
        boolean online=state==State.ONLINE;
        int tint=online?GREEN:state==State.CRASHED?RED:state==null || state==State.OFFLINE?GREY:ORANGE;
        String name=row==null?ctx.getString(R.string.app_name):row.optString("name");
        String status=row==null?ctx.getString(R.string.widget_choose):ctx.getString(label(state));
        if ((state==State.STARTING || state==State.SETTING_UP) && row.optInt("progress")>0)
            status+=" · "+row.optInt("progress")+"%";
        view.setTextViewText(R.id.widget_name,name);
        view.setTextViewText(R.id.widget_status,status);
        view.setTextColor(R.id.widget_status,tint);
        view.setViewVisibility(R.id.widget_icon,tiny?View.GONE:View.VISIBLE);
        if (!tiny) view.setImageViewBitmap(R.id.widget_icon,icon(ctx,row,tint));
        boolean interactive=id!=AppWidgetManager.INVALID_APPWIDGET_ID;
        if (interactive) {
            PendingIntent choose=ServerWidgets.picker(ctx,id);
            view.setOnClickPendingIntent(R.id.widget_next,choose);
            view.setOnClickPendingIntent(android.R.id.background,row==null?choose:PendingIntent.getActivity(ctx,id,
                    ServerWidgets.dashboard(ctx,target),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
        }

        boolean canStart=(state==State.OFFLINE || state==State.CRASHED) && !row.optBoolean("banned");
        boolean enabled=online || canStart;
        view.setViewVisibility(R.id.widget_power,enabled && !narrow?View.VISIBLE:View.GONE);
        view.setViewVisibility(R.id.widget_power_small,enabled && narrow?View.VISIBLE:View.GONE);
        if (enabled) {
            int button=narrow?R.id.widget_power_small:R.id.widget_power;
            String action=ctx.getString(online?R.string.stop:R.string.start);
            if (narrow) view.setImageViewResource(button,online?R.drawable.ic_widget_stop:R.drawable.ic_widget_start);
            else view.setTextViewText(button,action);
            view.setInt(button,"setBackgroundResource",online?R.drawable.widget_stop:R.drawable.widget_start);
            int pad=Math.round((narrow?10:12)*ctx.getResources().getDisplayMetrics().density);
            view.setViewPadding(button,pad,0,pad,0);
            view.setContentDescription(button,ctx.getString(R.string.widget_control,action,name));
            if (interactive) view.setOnClickPendingIntent(button,
                    ServerWidgets.control(ctx,id,target,online,row.optLong("begin")));
        }

        view.setViewVisibility(R.id.widget_metrics,showMetrics?View.VISIBLE:View.GONE);
        if (!showMetrics) return view;
        int players=online?row.optInt("players",-1):-1;
        int ram=online?row.optInt("ram",-1):-1;
        double tps=online?row.optDouble("tps",-1):-1;
        String[] readings={
                players<0?"—":players+" / "+row.optInt("slots"),
                ram<0?"—":ram<1024?ram+" MB":String.format(Locale.getDefault(),"%.1f GB",ram/1024d),
                tps<0?"—":String.format(Locale.getDefault(),"%.1f",tps)};
        int[] limits={row.optInt("slots"),row.optInt("capacity"),20};
        JSONArray history=online?row.optJSONArray("history"):null;
        for (int i=0;i<VALUES.length;i++) {
            view.setTextViewText(VALUES[i],readings[i]);
            view.setViewVisibility(CHARTS[i],showChart?View.VISIBLE:View.GONE);
            if (showChart) view.setImageViewBitmap(CHARTS[i],chart(history,i+1,limits[i],COLORS[i],updated));
        }
        if (showChart && online) view.setContentDescription(android.R.id.background,
                name+", "+status+", "+ctx.getString(R.string.widget_history));
        else view.setContentDescription(android.R.id.background,name+", "+status);
        return view;
    }

    private static int label(State state) {
        if (state==null) return R.string.widget_old;
        switch (state) {
            case ONLINE: return R.string.status_online;
            case STARTING: case SETTING_UP: return R.string.status_starting;
            case STOPPING: return R.string.status_stopping;
            case RESTARTING: return R.string.status_restarting;
            case INSTALLING: return R.string.status_installing;
            case CRASHED: return R.string.status_crashed;
            case HIBERNATED: return R.string.status_hibernated;
            default: return R.string.status_offline;
        }
    }

    private static Bitmap icon(Context ctx,JSONObject row,int tint) {
        Bitmap bitmap=Bitmap.createBitmap(108,108,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bitmap);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(tint);
        canvas.drawCircle(54,54,54,paint);
        paint.setColor(0xFF382D26);
        canvas.drawCircle(54,54,49,paint);
        String path=row==null?"":row.optString("icon");
        if (!path.isEmpty()) {
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(path,opts);
            int size=Math.max(opts.outWidth,opts.outHeight);
            if (size>0 && size<=8192) {
                opts.inJustDecodeBounds=false;
                opts.inSampleSize=1;
                while (size/opts.inSampleSize>200) opts.inSampleSize*=2;
                Bitmap source=BitmapFactory.decodeFile(path,opts);
                if (source!=null) {
                    BitmapShader shader=new BitmapShader(source,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
                    float scale=98f/Math.min(source.getWidth(),source.getHeight());
                    Matrix matrix=new Matrix();
                    matrix.setScale(scale,scale);
                    matrix.postTranslate(54-source.getWidth()*scale/2,54-source.getHeight()*scale/2);
                    shader.setLocalMatrix(matrix);
                    paint.setShader(shader);
                    canvas.drawCircle(54,54,49,paint);
                    return bitmap;
                }
            }
        }
        Drawable glyph=ctx.getDrawable(R.drawable.ic_server_simple).mutate();
        glyph.setTint(ORANGE);
        glyph.setBounds(24,24,84,84);
        glyph.draw(canvas);
        return bitmap;
    }

    /** Fixed five-minute axis. Break the line across missing measurements and suspended service ticks. */
    static Bitmap chart(JSONArray history,int column,int limit,int color,long until) {
        Bitmap bmp=Bitmap.createBitmap(240,64,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bmp);
        Paint line=new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(0x24FFFFFF);
        line.setStrokeWidth(2);
        canvas.drawLine(4,56,236,56,line);
        if (history==null) return bmp;
        line.setColor(color);
        line.setStrokeWidth(4);
        line.setStrokeCap(Paint.Cap.ROUND);
        Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setShader(new LinearGradient(0,0,0,60,(color&0xFFFFFF)|0x66000000,color&0xFFFFFF,Shader.TileMode.CLAMP));
        Path area=new Path();
        float px=0,py=0;
        long last=-1;
        for (int i=0;i<history.length();i++) {
            JSONArray sample=history.optJSONArray(i);
            if (sample==null) continue;
            long time=sample.optLong(0);
            double value=sample.optDouble(column,-1);
            if (value<0 || time<until-300000 || time>until) { last=-1; continue; }
            float x=234-228f*(until-time)/300000;
            float y=56-48*(float)Math.min(1,value/Math.max(1,limit));
            if (last>=0 && time-last<20000) {
                area.rewind();
                area.moveTo(px,58); area.lineTo(px,py); area.lineTo(x,y); area.lineTo(x,58); area.close();
                canvas.drawPath(area,fill);
                canvas.drawLine(px,py,x,y,line);
            } else canvas.drawCircle(x,y,2,line);
            px=x; py=y; last=time;
        }
        if (last!=-1) canvas.drawCircle(px,py,5,line);
        return bmp;
    }
}
