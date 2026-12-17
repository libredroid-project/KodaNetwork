// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.*;
import eu.kodanetwork.mchost.service.*;
import eu.kodanetwork.mchost.util.*;
import java.io.File;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class ServerTools {
    private final ServerDetailActivity host;
    private final ServerInstance server;
    private final File dir;
    private final ServerRepo repo;
    private final Consumer<String> command;

    ServerTools(ServerDetailActivity host, ServerInstance server, Consumer<String> command) {
        this.host=host;
        this.server=server;
        this.dir=new File(server.getServerDir());
        this.repo=ServerRepo.get(host);
        this.command=command;
    }

    private String tr(int id) { return host.getString(id); }
    private void toast(int id) { Toast.makeText(host,id,Toast.LENGTH_LONG).show(); }
    private String bytes(long value) { return Formatter.formatFileSize(host,value); }
    private void row(KodaSheet sheet,int icon,int title,String subtitle,int help,Runnable action) {
        sheet.row(icon,tr(title),subtitle,tr(help),false,v -> {
            sheet.sheet.dismiss();
            action.run();
        });
    }

    private void addHelp(KodaSheet sheet) {
        ImageButton help=new ImageButton(host);
        help.setId(R.id.tool_help);
        help.setBackground(null);
        help.setImageResource(R.drawable.ic_tool_help);
        help.setColorFilter(host.getColor(ThemeHelper.isLightMode(host) ? R.color.card_icon_light : R.color.card_icon));
        int size=Math.round(host.getResources().getDisplayMetrics().density*48);
        help.setMinimumWidth(size);
        help.setMinimumHeight(size);
        help.setContentDescription(tr(R.string.tool_show_help));
        help.setTooltipText(help.getContentDescription());
        help.setOnClickListener(v -> {
            boolean show=!v.isSelected();
            v.setSelected(show);
            help.setImageResource(show ? R.drawable.ic_tool_close : R.drawable.ic_tool_help);
            help.setContentDescription(tr(show ? R.string.tool_hide_help : R.string.tool_show_help));
            help.setTooltipText(help.getContentDescription());
            View scroll=sheet.root.findViewById(R.id.tool_scroll);
            View first=null;
            for (int i=0;i<sheet.body.getChildCount();i++) {
                View item=sheet.body.getChildAt(i);
                if (first==null && scroll!=null && item.getBottom()>scroll.getScrollY()) first=item;
                View hint=item.findViewById(R.id.tool_usage);
                if (hint!=null) hint.setVisibility(show ? View.VISIBLE : View.GONE);
            }
            // Keep the currently visible action in view as preceding rows grow or shrink.
            if (first!=null && scroll!=null) {
                View anchor=first;
                int offset=scroll.getScrollY()-anchor.getTop();
                sheet.body.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override public void onLayoutChange(View view,int l,int t,int r,int b,int ol,int ot,int or,int ob) {
                        view.removeOnLayoutChangeListener(this);
                        scroll.scrollTo(0,anchor.getTop()+Math.min(offset,anchor.getHeight()/2));
                    }
                });
            }
        });
        sheet.accessory(help);
    }

    void show() {
        KodaSheet sheet=KodaSheet.menu(host,tr(R.string.tool_tools),server.getName()+
                (server.localTest ? " · "+tr(R.string.tool_local) : ""));
        addHelp(sheet);
        sheet.row(R.drawable.ic_ai_sparkle,tr(R.string.tool_ai_brand),null,tr(R.string.help_dashboard_ai),false,v -> {
            sheet.sheet.dismiss();
            AiHelpSheet.show(host,server,null,null);
        }).setId(R.id.btn_server_ai);
        ImageView aiIcon=sheet.body.findViewById(R.id.tool_row_icon);
        aiIcon.clearColorFilter();
        if (!server.isDatabase()) {
            row(sheet,R.drawable.ic_tool_activity,R.string.tool_lag,tr(R.string.tool_lag_desc),R.string.help_lag,() -> timeline(host,server,30));
            row(sheet,R.drawable.ic_tool_user_add,R.string.tool_requests,tr(R.string.whitelist_label)+" · "+server.health.requests.size(),R.string.help_requests,this::requests);
        }
        row(sheet,R.drawable.ic_tool_drive,R.string.tool_storage,null,R.string.help_storage,this::storage);
        row(sheet,R.drawable.ic_tool_changes,R.string.tool_changes,null,R.string.help_changes,() -> work(() -> ServerFiles.changes(host,server),text -> {
            if (host.isDestroyed() || host.isFinishing()) return;
            KodaSheet compare=KodaSheet.menu(host,tr(R.string.tool_changes),server.getName());
            compare.text(text==null?tr(R.string.tool_no_start):text,0xFFDEDBD9).setTextIsSelectable(true);
            compare.showStyled();
        }));
        if (TestServers.supported(server)) {
            row(sheet,R.drawable.ic_tool_test,R.string.tool_copy,tr(R.string.tool_local),R.string.help_copy,() -> TestServers.choose(host,server));
            if (OnlineFeatures.available(host)) row(sheet,R.drawable.ic_tool_duplicate,R.string.tool_duplicate,null,R.string.help_duplicate,this::duplicateForHosting);
        }
        if (!server.isDatabase()) {
            row(sheet,R.drawable.ic_tool_stats,R.string.tool_offline_stats,null,R.string.help_offline_stats,this::stats);
            row(sheet,R.drawable.ic_tool_pixels,R.string.tool_icon,null,R.string.help_icon,() -> ServerArtwork.icon(host,server));
            if (!server.localTest && OnlineFeatures.available(host)) {
                row(sheet,R.drawable.ic_tool_qr,R.string.tool_invite,server.getJoinAddress(),R.string.help_invite,
                        () -> ServerArtwork.invite(host,server,server.getJoinAddress(),server.getJoinAddress()));
                if (server.isBedrockSupport() && server.getBedrockPort()>0) {
                    String address=server.getJoinAddress()+":"+server.getBedrockPort();
                    row(sheet,R.drawable.ic_tool_bedrock,R.string.tool_invite,"Bedrock · "+address,R.string.help_bedrock,() ->
                            ServerArtwork.invite(host,server,address,"minecraft://?addExternalServer="+
                                    android.net.Uri.encode(server.getName().replace('|',' '))+"|"+address));
                }
            }
        }
        row(sheet,R.drawable.ic_tool_pin,R.string.quick_title,tr(R.string.tool_pin),
                R.string.quick_widget_info,() -> ServerQuickAccess.show(host,server));
        if (server.getType()==ServerInstance.Type.PAPER && server.state==ServerInstance.State.ONLINE) {
            row(sheet,R.drawable.ic_tool_spark,R.string.tool_spark,null,R.string.help_spark,() -> {
                KodaSheet confirm=KodaSheet.create(host,tr(R.string.tool_spark),tr(R.string.tool_spark_desc));
                confirm.primary(tr(R.string.start),v -> {
                    confirm.sheet.dismiss();
                    if(server.state==ServerInstance.State.ONLINE) command.accept("spark profiler start --timeout 60");
                });
                confirm.showStyled();
            });
        }
        sheet.showStyled();
    }

    private <T> void work(Callable<T> action,Consumer<T> success) {
        KodaSheet progress=KodaSheet.create(host,tr(R.string.tool_working),server.getName());
        ProgressBar bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        progress.add(bar,10);
        progress.showStyled();
        new Thread(() -> {
            try {
                T value=action.call();
                host.runOnUiThread(() -> {
                    if (!host.isDestroyed()) progress.sheet.dismiss();
                    success.accept(value);
                });
            } catch (Exception e) {
                android.util.Log.w("Koda","Server file operation failed",e);
                host.runOnUiThread(() -> {
                    if (!host.isDestroyed()) progress.sheet.dismiss();
                    toast(R.string.tool_file_error);
                });
            }
        },"ServerFiles").start();
    }

    private void duplicateForHosting() {
        if (server.isUpdating() || server.hasFileWork() ||
                (server.state!=ServerInstance.State.OFFLINE && server.state!=ServerInstance.State.CRASHED)) {
            toast(R.string.tool_stop_first);
            return;
        }
        KodaSheet sheet=KodaSheet.create(host,tr(R.string.tool_duplicate),tr(R.string.tool_duplicate_info));
        sheet.primary(tr(R.string.tool_duplicate_next),v -> {
            sheet.sheet.dismiss();
            host.startActivity(new Intent(host,CreateServerActivity.class)
                    .putExtra(CreateServerActivity.COPY_SOURCE,server.getId()));
        });
        sheet.showStyled();
    }

    private record Player(String id,String name,PlayerStatsParser.PlayerStats stats) {}

    private String summary(PlayerStatsParser.PlayerStats stats) {
        if (!stats.available()) return tr(R.string.player_no_stats);
        return stats.duration()+"  ·  "+tr(R.string.pm_deaths)+" "+stats.count(stats.deaths)
                +"\n"+tr(R.string.pm_blocks_mined)+" "+stats.count(stats.blocksMined)
                +"  ·  "+tr(R.string.pm_mobs_killed)+" "+stats.count(stats.mobsKilled);
    }

    private void stats() {
        List<String> names=new ArrayList<>(server.knownPlayers);
        work(() -> {
            PlayerStatsParser.Index index=new PlayerStatsParser.Index(dir);
            List<Player> records=new ArrayList<>();
            index.players(names).forEach((id,name) -> records.add(new Player(id,name,index.stats(id))));
            records.sort(Comparator.comparing(Player::name,String.CASE_INSENSITIVE_ORDER));
            return records;
        },records -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            KodaSheet sheet=KodaSheet.menu(host,tr(R.string.tool_offline_stats),server.getName());
            if (records.isEmpty()) sheet.text(tr(R.string.tool_no_stats),0xFFDEDBD9);
            for (Player player:records) {
                View row=sheet.row(R.drawable.ic_tool_stats,player.name,summary(player.stats),false,v -> {
                    sheet.sheet.dismiss();
                    work(() -> new PlayerInventory.Snapshot(new PlayerStatsParser.Index(dir).data(player.id),dir),
                            snapshot -> savedPlayer(player,snapshot));
                });
                ImageView face=row.findViewById(R.id.tool_row_icon);
                face.setId(R.id.iv_row_player_head);
                int size=Math.round(host.getResources().getDisplayMetrics().density*38);
                face.getLayoutParams().height=face.getLayoutParams().width=size;
                face.clearColorFilter();
                face.setImageBitmap(MinecraftHeadLoader.placeholder(player.id));
                row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    public void onViewAttachedToWindow(View v) {
                        MinecraftHeadLoader.load(host,player.name,96,bitmap -> {
                            if (bitmap!=null && v.isAttachedToWindow()) face.setImageBitmap(bitmap);
                        });
                    }
                    public void onViewDetachedFromWindow(View v) {}
                });
            }
            sheet.showStyled();
        });
    }

    private void savedPlayer(Player player, PlayerInventory.Snapshot snapshot) {
        if (host.isFinishing() || host.isDestroyed()) return;
        String stats=summary(player.stats);
        if (player.stats.available()) stats+="\n"+tr(R.string.pm_damage_taken)+" "+player.stats.damage();
        KodaSheet sheet=KodaSheet.menu(host,player.name,stats);
        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        sheet.add(body);
        new PlayerInventory(host,body).render(snapshot);
        sheet.showStyled();
    }

    private void storage() {
        long cutoff=System.currentTimeMillis()-14*24*ServerHealth.HOUR;
        work(() -> {
            Map<String,Long> sizes=ServerFiles.sizes(dir,BackupManager.dirFor(host,server.getId()));
            sizes.put("cleanup",ServerFiles.cleanup(dir,cutoff,false));
            return sizes;
        }, sizes -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            long cleanup=sizes.remove("cleanup"),total=0;
            for (long value:sizes.values()) total+=value;
            KodaSheet sheet=KodaSheet.menu(host,tr(R.string.tool_storage),tr(R.string.tool_total)+" · "+bytes(total));
            List<String> names=new ArrayList<>(sizes.keySet());
            names.sort((a,b)->Long.compare(sizes.get(b),sizes.get(a)));
            for (String key:names) {
                String name=key.equals("other")?tr(R.string.tool_other):key.equals("backups")?tr(R.string.tool_backups):key;
                if (FileTrash.DIR.equals(key)) {
                    sheet.row(R.drawable.ic_tool_trash,tr(R.string.trash_title),bytes(sizes.get(key)),false,v -> {
                        sheet.sheet.dismiss();
                        host.showTrashSheet();
                    });
                } else {
                    sheet.text(name+"   ·   "+bytes(sizes.get(key)),0xFFF0EEEC);
                }
                ProgressBar bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
                bar.setMax(1000);
                bar.setProgress((int)(1000d*sizes.get(key)/Math.max(1,total)));
                sheet.add(bar,7);
            }
            if (cleanup>0) sheet.row(R.drawable.ic_tool_trash,tr(R.string.tool_cleanup),host.getString(R.string.tool_cleanup_info,bytes(cleanup)),true,v->{
                sheet.sheet.dismiss();
                KodaSheet confirm=KodaSheet.create(host,tr(R.string.tool_cleanup),host.getString(R.string.tool_cleanup_info,bytes(cleanup)));
                confirm.primaryWithCountdown(tr(R.string.tool_cleanup),3,click->{
                    confirm.sheet.dismiss();
                    if (!server.beginFileWork()) { toast(R.string.tool_stop_first); return; }
                    work(() -> {
                        try { return ServerFiles.cleanup(dir,cutoff,true); }
                        finally { server.endFileWork(); }
                    },removed -> { if (!host.isDestroyed() && !host.isFinishing()) storage(); });
                });
                confirm.secondary(tr(R.string.sd_action_cancel),click->confirm.sheet.dismiss());
                confirm.showStyled();
            });
            sheet.showStyled();
        });
    }

    private void requests() {
        KodaSheet sheet=KodaSheet.menu(host,tr(R.string.tool_requests),server.getName());
        if (server.health.requests.isEmpty()) sheet.text(tr(R.string.tool_empty),0xFFCBC7C5);
        server.health.requests.forEach((name,at)->{
            sheet.row(R.drawable.ic_tool_user_add,name,DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at)),false,v -> {
                sheet.sheet.dismiss();
                KodaSheet decision=KodaSheet.create(host,host.getString(R.string.tool_request,name),server.getName());
                decision.primary(tr(R.string.tool_allow),button -> answer(decision,name,at,true));
                decision.secondary(tr(R.string.tool_reject),button -> answer(decision,name,at,false));
                decision.showStyled();
            });
        });
        sheet.showStyled();
    }

    private void answer(KodaSheet sheet,String player,long at,boolean allow) {
        sheet.sheet.dismiss();
        host.startService(KodaServerService.joinIntent(host,server,player,at,allow));
    }

    static void timeline(Activity activity,ServerInstance server,int minutes) {
        KodaSheet sheet=KodaSheet.create(activity,activity.getString(R.string.tool_lag),server.getName());
        long end=System.currentTimeMillis(),start=end-minutes*60000L;
        List<ServerHealth.Sample> points=server.health.history(start);
        if (points.isEmpty()) sheet.text(activity.getString(R.string.tool_waiting),0xFFDFDAD4);
        else {
            TextView detail=sheet.text("",0xFFF7F5F3);
            detail.setMinLines(3);
            Timeline plot=new Timeline(activity,server,points,start,end,detail);
            sheet.add(plot,174);
        }
        sheet.secondary(minutes==30?"2 h":"30 min",v->{
            sheet.sheet.dismiss();
            timeline(activity,server,minutes==30?120:30);
        });
        sheet.showStyled();
    }

    private static final class Timeline extends View {
        private final List<ServerHealth.Sample> data;
        private final long start,end;
        private final int[] colors;
        private final boolean light;
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextView label;
        private final ServerInstance server;
        private int index;

        Timeline(Activity host,ServerInstance server,List<ServerHealth.Sample> data,long start,long end,TextView label) {
            super(host);
            light = ThemeHelper.isLightMode(host);
            colors = light ? new int[]{0xFF146346, 0xFF963A00, 0xFF2D4690}
                    : new int[]{0xFF64D5AB, 0xFFFBA55B, 0xFF99B5FF};
            this.data=data; this.server=server; this.start=start; this.end=end; this.label=label;
            setClickable(true);
            select(data.size()-1);
        }

        private float x(long time) { return (time-start)*getWidth()/(float)(end-start); }
        private void select(int i) {
            index=i;
            ServerHealth.Sample point=data.get(i);
            String time=DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date(point.at));
            String[] values={point.tps<0?"—":String.format(Locale.getDefault(),"%.1f",point.tps),
                    point.ram<0?"—":String.valueOf(point.ram),point.players<0?"—":String.valueOf(point.players)};
            String[] units={"TPS","MB",getContext().getString(R.string.players)};
            android.text.SpannableStringBuilder text=new android.text.SpannableStringBuilder(time+"\n");
            for (int j=0;j<3;j++) {
                int from=text.length();
                text.append(values[j]+" "+units[j]+"    ");
                text.setSpan(new android.text.style.ForegroundColorSpan(colors[j]),from,text.length(),33);
            }
            text.append("\n");
            int[] events={R.string.tool_backups,R.string.tool_chunks,R.string.tool_boot,R.string.tool_crash};
            for(int j=0;j<events.length;j++) if ((point.events&(1<<j))!=0) text.append(getContext().getString(events[j])+"  ");
            label.setText(text);
            setContentDescription(text);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            int action=event.getActionMasked();
            if (action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_MOVE) {
                getParent().requestDisallowInterceptTouchEvent(true);
                int nearest=0;
                for(int i=1;i<data.size();i++)
                    if (Math.abs(x(data.get(i).at)-event.getX())<Math.abs(x(data.get(nearest).at)-event.getX())) nearest=i;
                select(nearest);
            } else {
                getParent().requestDisallowInterceptTouchEvent(false);
                if (action==MotionEvent.ACTION_UP) performClick();
            }
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }
        @Override protected void onDraw(Canvas canvas) {
            float density=getResources().getDisplayMetrics().density;
            float lastX=0,h=getHeight()-density*10;
            float[] last={-1,-1,-1};
            long time=0;
            pen.setStrokeWidth(1);
            pen.setColor(light ? 0x26000000 : 0x33FFFFFF);
            for (int n=0;n<5;n++) canvas.drawLine(0,h*n/4,getWidth(),h*n/4,pen);
            for(ServerHealth.Sample p:data) {
                float x=x(p.at);
                if (p.events!=0) {
                    pen.setColor(light ? 0x99000000 : 0x99FFFFFF);
                    pen.setStrokeWidth(density);
                    canvas.drawLine(x,0,x,h,pen);
                }
                float[] v={p.tps/20f,p.ram/(float)Math.max(1,server.getRamMB()),p.players/(float)Math.max(1,server.getMaxPlayers())};
                for(int n=0;n<3;n++) {
                    if(v[n]<0) {last[n]=-1;continue;}
                    float y=h*(1-Math.min(1,v[n]));
                    pen.setColor(colors[n]);pen.setStrokeWidth(1.6f*density);
                    if(last[n]>=0 && p.at-time<25000) canvas.drawLine(lastX,last[n],x,y,pen);
                    else canvas.drawCircle(x,y,2*density,pen);
                    last[n]=y;
                }
                lastX=x;time=p.at;
            }
            pen.setColor(light ? Color.BLACK : Color.WHITE);
            float focus=x(data.get(index).at);
            canvas.drawLine(focus,0,focus,h,pen);
        }
    }
}
