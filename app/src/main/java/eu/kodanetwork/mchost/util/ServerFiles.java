// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import android.content.Context;
import eu.kodanetwork.mchost.model.ServerInstance;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

public final class ServerFiles {
    private ServerFiles() {}
    private static File[] children(File dir) throws IOException {
        if (Files.isSymbolicLink(dir.toPath())) throw new IOException(dir.getName());
        File[] list = dir.listFiles();
        if (list == null) throw new IOException(dir.getName());
        return list;
    }

    private static long size(File f) throws IOException {
        if (Files.isSymbolicLink(f.toPath())) return 0;
        if (!f.isDirectory()) return f.length();
        long bytes=0;
        for (File child:children(f)) bytes+=size(child);
        return bytes;
    }

    static boolean world(File f) {
        return f.isDirectory() && (new File(f,"level.dat").isFile() || new File(f,"region").isDirectory()
                || f.getName().matches("world(_nether|_the_end)?"));
    }

    public static Map<String,Long> sizes(File root,File backups) throws IOException {
        Map<String,Long> totals = new TreeMap<>();
        for (File file : children(root)) {
            if (Files.isSymbolicLink(file.toPath())) continue;
            String name=file.getName();
            if (world(file)) name="world/"+name;
            else if (!name.matches("mods|plugins|logs|crash-reports|libraries|config|[.]koda_trash")) name="other";
            totals.put(name,totals.getOrDefault(name,0L)+size(file));
        }
        totals.put("backups",size(backups));
        return totals;
    }

    /** Deliberately shallow. Never follow links, recurse into worlds, or touch latest.log. */
    public static long cleanup(File dir,long cutoff,boolean delete) throws IOException {
        long bytes=0;
        if (Files.isSymbolicLink(dir.toPath())) throw new IOException(dir.getName());
        for (String folder : new String[]{"logs","crash-reports"}) {
            File sub=new File(dir,folder);
            if (!sub.isDirectory() || Files.isSymbolicLink(sub.toPath()) || world(sub)) continue;
            for (File child : children(sub)) {
                if (Files.isSymbolicLink(child.toPath()) || !child.isFile() ||
                        child.lastModified()<=0 || child.lastModified()>=cutoff) continue;
                if (!child.getName().matches(folder.equals("logs")
                        ? "[0-9]{4}-[0-9]{2}-[0-9]{2}-[0-9]+[.]log([.]gz)?"
                        : "crash-[0-9]{4}-[0-9]{2}-[0-9]{2}-.+[.]txt")) continue;
                long length=child.length();
                if (!delete || child.delete()) bytes+=length;
            }
        }
        return bytes;
    }

    static Properties snapshot(ServerInstance s) throws Exception {
        Properties p=new Properties();
        p.setProperty("Minecraft",s.getTypeDisplayName()+" "+s.getVersion());
        p.setProperty("Java",String.valueOf(s.getJavaRuntime()));
        p.setProperty("RAM",s.getRamMB()+" MB");
        for (Map.Entry<String,String> entry:new HashMap<>(s.pluginVersions).entrySet())
            p.setProperty("Modrinth/"+entry.getKey(),entry.getValue());
        capture(new File(s.getServerDir()),"",p);
        return p;
    }

    private static void capture(File dir,String prefix,Properties p) throws Exception {
        for (File f:children(dir)) {
            if (Files.isSymbolicLink(f.toPath())) continue;
            String path=prefix+f.getName();
            if (f.isDirectory()) {
                if ((prefix.isEmpty() && path.matches("mods|plugins|config|defaultconfigs")) || !prefix.isEmpty())
                    capture(f,path+"/",p);
            } else if (f.isFile() && path.matches("(?i).+[.](jar|properties|toml|ya?ml|conf|cfg|json5?)")
                    && !path.matches("usercache.json|ops.json|banned-.*|.*(stats|cache|history|requests).json")) {
                p.setProperty(path,DownloadVerifier.hashHex(f,"SHA-256"));
            }
        }
    }

    private static File baseline(Context ctx,ServerInstance s) {
        return new File(ctx.getNoBackupFilesDir(),"start-"+UUID.nameUUIDFromBytes(s.getId().getBytes())+".properties");
    }

    public static void record(Context ctx,ServerInstance s) {
        long start=s.startTime;
        try {
            Properties current=snapshot(s);
            File file=baseline(ctx,s);
            File temp=File.createTempFile("start-",".tmp",ctx.getNoBackupFilesDir());
            try {
                try(OutputStream out=new FileOutputStream(temp)) { current.store(out,null); }
                if (s.startTime==start && s.state==ServerInstance.State.ONLINE)
                    Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { temp.delete(); }
        } catch (Exception e) { android.util.Log.w("Koda","Unable to snapshot launch files",e); }
    }

    public static String changes(Context ctx,ServerInstance s) throws Exception {
        File file=baseline(ctx,s);
        if (!file.isFile()) return null;
        Properties prior=new Properties();
        try(InputStream in=new FileInputStream(file)) { prior.load(in); }
        Properties now=snapshot(s);
        TreeSet<String> keys=new TreeSet<>(prior.stringPropertyNames());
        keys.addAll(now.stringPropertyNames());
        StringBuilder text=new StringBuilder(java.text.DateFormat.getDateTimeInstance().format(new Date(file.lastModified())));
        for (String key:keys) {
            String a=prior.getProperty(key), b=now.getProperty(key);
            if (Objects.equals(a,b)) continue;
            text.append("\n").append(a==null?"+ ":b==null?"− ":"Δ ").append(key);
            if (!String.valueOf(a).matches("[a-f0-9]{64}") && !String.valueOf(b).matches("[a-f0-9]{64}"))
                text.append("   ").append(a==null?"–":a).append(" → ").append(b==null?"–":b);
        }
        return text.toString();
    }

    private static void copyNode(File f,File dest) throws IOException {
        if (Files.isSymbolicLink(f.toPath()) || f.getName().matches("session.lock|.*[.](pid|tmp|fifo)|[.]frpc.*")) return;
        if (f.isDirectory()) {
            Files.createDirectories(dest.toPath());
            for (File child:children(f)) copyNode(child,new File(dest,child.getName()));
        } else if (f.isFile()) Files.copy(f.toPath(),dest.toPath());
    }

    static void copyGame(File dir,File out) throws IOException {
        copyGame(dir,out,true,true);
    }

    private static void copyGame(File dir,File out,boolean worlds,boolean addons) throws IOException {
        boolean runtime=false;
        for (File f:children(dir)) {
            String name=f.getName();
            if (Files.isSymbolicLink(f.toPath())) continue;
            if (name.matches("mods|plugins") && f.isDirectory()) {
                if (!addons) continue;
                File target=new File(out,name);
                Files.createDirectories(target.toPath());
                for (File jar:children(f)) {
                    String lower=jar.getName().toLowerCase(Locale.ROOT);
                    if (jar.isFile() && lower.endsWith(".jar") &&
                            !lower.matches(".*(koda[-_]?(dash|mcp|transfer|network|lobby)|geyser|floodgate|voicechat|playit|ngrok|frpc).*"))
                        copyNode(jar,new File(target,jar.getName()));
                }
            } else if ((f.isFile() && name.matches(".*[.]jar|server-icon.png|fabric-server-launcher.properties"))
                    || name.matches("libraries|versions|[.]fabric") || (worlds && world(f))) {
                copyNode(f,new File(out,name));
                if (name.endsWith(".jar") || name.equals("libraries")) runtime=true;
            }
        }
        if (!runtime) throw new IOException("Missing runtime");
    }

    private static void copyLevelName(File dir,File stage,Properties props) throws IOException {
        File properties=new File(dir,"server.properties");
        if (properties.isFile() && !Files.isSymbolicLink(properties.toPath())) {
            Properties source=new Properties();
            try(InputStream in=new FileInputStream(properties)) { source.load(in); }
            String level=source.getProperty("level-name","world");
            if (!level.equals(".") && !level.equals("..") && level.equals(new File(level).getName())
                    && new File(stage,level).isDirectory()) props.put("level-name",level);
        }
    }

    /** Called only by the normal creation wizard, after it has allocated its own port. */
    public static void copyForHosting(ServerInstance source, ServerInstance created) throws IOException {
        if (source.banned || source.getType()!=created.getType() || !source.getVersion().equals(created.getVersion())
                || source.getId().equals(created.getId()) || source.getPort()==created.getPort()
                || !source.beginFileWork()) throw new IOException("Source unavailable");
        Path stage=null;
        try {
            File dir=new File(source.getServerDir());
            File dest=new File(created.getServerDir()).getAbsoluteFile();
            if (dest.exists() || Files.isSymbolicLink(dir.toPath())) throw new IOException("Invalid copy destination");
            Files.createDirectories(dest.toPath().getParent());
            stage=Files.createTempDirectory(dest.toPath().getParent(),".host-copy-");
            copyGame(dir,stage.toFile());
            Properties safe=new Properties();
            copyLevelName(dir,stage.toFile(),safe);
            if (!safe.isEmpty()) try (OutputStream out=Files.newOutputStream(stage.resolve("server.properties"))) {
                safe.store(out,null);
            }
            String launcher=source.getLauncherJar();
            if (launcher.endsWith(".jar") && launcher.equals(new File(launcher).getName())
                    && stage.resolve(launcher).toFile().isFile()) created.setLauncherJar(launcher);
            created.setAutoSetup(false);
            Files.move(stage,dest.toPath(),StandardCopyOption.ATOMIC_MOVE);
        } finally {
            if (stage!=null) SafeInstall.remove(stage.toFile());
            source.endFileWork();
        }
    }

    public static ServerInstance duplicate(ServerInstance s,File backup,List<ServerInstance> existing,String name) throws Exception {
        return duplicate(s,backup,existing,name,true,true);
    }

    public static ServerInstance duplicate(ServerInstance s,File backup,List<ServerInstance> existing,
            String name,boolean worlds,boolean addons) throws Exception {
        if (worlds && !addons) throw new IOException("Use a fresh world when omitting add-ons");
        if (s.banned || s.isUpdating() || (s.state!=ServerInstance.State.OFFLINE && s.state!=ServerInstance.State.CRASHED))
            throw new IOException("Source not available");
        if (!s.beginFileWork()) throw new IOException("Server busy");
        Path stage=null,unpacked=null;
        try {
            File dir=new File(s.getServerDir()).getCanonicalFile();
            Path parent=dir.toPath().getParent();
            String id=UUID.randomUUID().toString();
            File dest=new File(dir.getParentFile(),id);
            if (backup!=null) {
                unpacked=Files.createTempDirectory(parent,".test-source-");
                SafeInstall.unpack(backup,unpacked.toFile());
                dir=unpacked.toFile();
            }
            stage=Files.createTempDirectory(parent,".test-copy-");
            copyGame(dir,stage.toFile(),worlds,addons);
            int port;
            do {
                try(ServerSocket sock=new ServerSocket(0,1,InetAddress.getLoopbackAddress())) { port=sock.getLocalPort(); }
                for (ServerInstance other:existing) if (other.getPort()==port || other.getRconPort()==port) port=0;
            } while (port==0);
            ServerInstance copy=new ServerInstance(id,name,s.getType(),s.getVersion(),s.getRamMB(),port,dest.getPath());
            copy.localTest=true;
            copy.setAutoSetup(false);
            String launcher=s.getLauncherJar();
            if (launcher.endsWith(".jar") && launcher.equals(new File(launcher).getName())
                    && new File(stage.toFile(),launcher).isFile()) copy.setLauncherJar(launcher);
            copy.setSubdomain("local-"+id);
            copy.setJavaRuntime(s.getJavaRuntime());
            copy.setUseNative(s.isUseNative());
            copy.setMaxPlayers(s.getMaxPlayers());
            copy.setMotd(s.getMotd());
            copy.setGamemode(s.getGamemode());
            copy.setDifficulty(s.getDifficulty());
            copy.setPvp(s.isPvp());
            copy.setOnlineMode(s.getOnlineMode());
            Properties props=new Properties();
            props.put("server-ip","127.0.0.1");
            props.put("server-port",String.valueOf(port));
            if (worlds) copyLevelName(dir,stage.toFile(),props);
            try(OutputStream out=new FileOutputStream(new File(stage.toFile(),"server.properties"))) { props.store(out,null); }
            Files.move(stage,dest.toPath(),StandardCopyOption.ATOMIC_MOVE);
            return copy;
        } finally {
            if (stage!=null) SafeInstall.remove(stage.toFile());
            if (unpacked!=null) SafeInstall.remove(unpacked.toFile());
            s.endFileWork();
        }
    }
}
