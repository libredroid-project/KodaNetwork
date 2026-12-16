// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import android.content.Context;
import android.content.SharedPreferences;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.R;
import java.util.*;
import java.util.regex.*;

/** Runtime data is per server. Only restart limits and successful start times survive a process restart. */
public final class ServerHealth {
    public static final long HOUR=3600000;
    private static final Pattern PROFILE=Pattern.compile("(?i)(?:disconnecting |com[.]mojang[.]authlib[.]GameProfile[^\\n]*?name=)([a-z0-9_]{1,16})(?=[, /\\[])");
    public static String deniedPlayer(String line) {
        String lower=line.toLowerCase(Locale.ROOT);
        if (!lower.contains("disconnecting ") || !(lower.contains("not white-listed") ||
                lower.contains("not whitelisted") || lower.contains("not on the whitelist"))) return null;
        int from=lower.indexOf("disconnecting ");
        if (from>0 && !lower.substring(0,from).trim().endsWith(":")) return null;
        Matcher match=PROFILE.matcher(line.substring(from));
        return match.find()?match.group(1):null;
    }

    public static boolean retryable(String category,boolean reachedOnline) {
        return "OS_KILLED".equals(category) || (reachedOnline && (category==null || category.isEmpty() || "UNKNOWN".equals(category)));
    }

    public static List<Long> recent(String saved,long now) {
        List<Long> result=new ArrayList<>();
        for(String stamp:saved.split(",")) {
            try {
                long t=Long.parseLong(stamp);
                if (now-t >= 0 && now-t<HOUR) result.add(t);
            } catch(NumberFormatException ignored) {}
        }
        return result;
    }

    public static synchronized boolean canRestart(Context ctx,ServerInstance s,long now) {
        return recent(prefs(ctx).getString("attempts:"+s.getId(),""),now).size() < 5;
    }

    public static synchronized boolean takeRestart(Context ctx,ServerInstance s,long now) {
        SharedPreferences p=prefs(ctx);
        String key="attempts:"+s.getId();
        List<Long> recent=recent(p.getString(key,""),now);
        if (recent.size()>=5) return false;
        recent.add(now);
        return p.edit().putString(key,join(recent)).commit();
    }

    private static String join(List<Long> values) {
        StringBuilder text=new StringBuilder();
        for(long n:values) text.append(n).append(',');
        return text.toString();
    }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences("server_health",0); }

    public static final class Sample {
        public final long at;
        public final float tps;
        public final int ram,players,events;
        Sample(long at,float tps,int ram,int players,int events) {
            this.at=at; this.tps=tps; this.ram=ram; this.players=players; this.events=events;
        }
    }

    public static final int BACKUP=1,CHUNKS=2,START=4,CRASH=8;
    private final Deque<Sample> samples=new ArrayDeque<>();
    private int events;
    public volatile long began,lastProgress,expected,restartAt;
    public volatile int percent;
    public volatile boolean reachedOnline;
    public final Map<String,Long> requests=new java.util.concurrent.ConcurrentHashMap<>();

    public synchronized void begin(Context ctx,ServerInstance s) {
        // An early failure must never reuse the previous run's cause or proposed repair.
        s.crashCategory = s.crashReason = s.crashFix = s.crashFixAction = s.crashStackTrace = null;
        s.crashTime = s.crashExitCode = 0;
        began=lastProgress=System.currentTimeMillis();
        percent=3;
        reachedOnline=false;
        restartAt=0;
        requests.clear();
        long sum=0,count=0;
        for (String value:prefs(ctx).getString("boot:"+s.getId(),"").split(",")) {
            try { long n=Long.parseLong(value); if(n>0) {sum+=n;count++;} } catch(NumberFormatException ignored){}
        }
        expected=count==0?0:sum/count;
        events|=START;
    }

    public synchronized void online(Context ctx,ServerInstance s) {
        if (reachedOnline) return;
        reachedOnline=true;
        percent=100;
        long duration=System.currentTimeMillis()-began;
        if (duration<=0 || duration>HOUR) return;
        String key="boot:"+s.getId();
        List<Long> times=new ArrayList<>();
        for(String v:prefs(ctx).getString(key,"").split(",")) {
            try {times.add(Long.parseLong(v));} catch(NumberFormatException ignored){}
        }
        times.add(duration);
        while(times.size()>5) times.remove(0);
        prefs(ctx).edit().putString(key,join(times)).apply();
    }

    public synchronized void progress(int value) {
        if (percent<value) { percent=value; lastProgress=System.currentTimeMillis(); }
    }

    public synchronized void line(String line) {
        if (line.contains("Preparing spawn") || line.contains("Preparing start region") || line.contains("[Chunky]")) events|=CHUNKS;
        if (percent>=100) return;
        if (line.contains("Preparing spawn")) progress(88);
        else if (line.contains("Preparing start region")) progress(78);
        else if (line.contains("Preparing level")) progress(65);
        else if (line.contains("Starting Minecraft server on")) progress(55);
        else if (line.contains("Starting minecraft server") || line.contains("Loading Minecraft")) progress(40);
    }

    public synchronized void event(int flag) { events|=flag; }

    public synchronized void sample(ServerInstance s,long now) {
        if (s.state!=ServerInstance.State.ONLINE && events==0) return;
        boolean online=s.state==ServerInstance.State.ONLINE;
        samples.add(new Sample(now,online && s.lastTpsSampleAt>0 && now-s.lastTpsSampleAt<60000 ? s.currentTps : -1,
                online && s.ramMeasured?s.ramUsageMB:-1,online?s.onlinePlayers:-1,events));
        events=0;
        while(samples.size()>720) samples.removeFirst();
    }

    public synchronized List<Sample> history(long since) {
        List<Sample> result=new ArrayList<>();
        for(Sample s:samples) if(s.at>=since) result.add(s);
        return result;
    }

    public String label(Context context,ServerInstance s) {
        long now=System.currentTimeMillis();
        if (s.state==ServerInstance.State.CRASHED && restartAt>now)
            return context.getString(R.string.tool_retry_in,(restartAt-now+999)/1000);
        if (s.state!=ServerInstance.State.STARTING && s.state!=ServerInstance.State.SETTING_UP) return "";
        long remaining=expected-(now-began);
        String eta=expected>0 && remaining>0 ? " · ~"+(remaining+999)/1000+" s" : "";
        if (lastProgress>0 && now-lastProgress>Math.max(120000,expected*2)) eta=" · "+context.getString(R.string.tool_stalled);
        return Math.max(percent,1)+"%"+eta;
    }
}
