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
package eu.kodanetwork.mchost.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class ServerInstance {

    public enum Type       { PAPER, PURPUR, FORGE, FABRIC, VANILLA, NEOFORGE, VELOCITY, FOLIA, MARIADB, REDIS, MONGODB, POSTGRESQL, PUMPKIN }
    public enum State      { OFFLINE, STARTING, ONLINE, STOPPING, CRASHED, INSTALLING, RESTARTING, SETTING_UP, HIBERNATED }
    public enum Gamemode    { survival, creative, adventure, spectator }
    public enum Difficulty  { peaceful, easy, normal, hard }

    private String    id;
    private String    name;
    private Type      type;
    private String    version;
    private int       ramMB;
    private int       port;
    private String    subdomain;
    /** file name of the jar this server launches, empty means the app picks one itself. */
    private String    launcherJar = "";
    /** The import review supersedes the legacy first-start loader heuristic. */
    private boolean   importTypeConfirmed;
    /** Ultra Performance Mode: exclusive phone access, CPU priority, wake/Wi-Fi locks, max RAM. */
    private boolean   ultraPerformance = false;
    // Derived on this device. The saved slider choice remains intact across restarts.
    private transient int ultraHeapMb;
    private String    serverDir;
    private long      lastActive;
    private String    dbUsername = "admin";
    // 24 hex chars of uuid randomness, the old 12 was on the short side for a db credential
    private String    dbPassword = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 24);

    private int       maxPlayers = 20;
    private Gamemode   gamemode   = Gamemode.survival;
    private Difficulty difficulty = Difficulty.normal;
    private boolean    pvp        = true;
    private boolean    whitelist  = false;
    private String     motd       = "A KodaNetwork Server";

    public final transient eu.kodanetwork.mchost.util.ServerHealth health = new eu.kodanetwork.mchost.util.ServerHealth();
    public transient long iconRevision;
    public volatile boolean localTest;
    public volatile boolean testCommandBlocks;
    public volatile boolean testSpawnProtection;
    public volatile boolean testMonsters = true;
    public volatile int testMinutes;
    public volatile long testOnlineSince;

    public boolean testTimeElapsed(long now) {
        return localTest && state == State.ONLINE && testMinutes > 0 && testOnlineSince > 0
                && now - testOnlineSince >= testMinutes * 60000L;
    }

    public void addTestProperties(java.util.Map<String,String> updates) {
        if (!localTest) return;
        updates.put("server-ip", "127.0.0.1");
        updates.put("enable-command-block", String.valueOf(testCommandBlocks));
        updates.put("spawn-protection", testSpawnProtection ? "16" : "0");
        updates.put("spawn-monsters", String.valueOf(testMonsters));
    }
    public volatile boolean recoverCrashes;
    public volatile State state      = State.OFFLINE;
    public long       startTime  = 0;
    public int        onlinePlayers = 0;
    /** timestamp of the last console "tps" command, runtime only, throttles the fallback. */
    public transient long lastTpsCommand = 0L;
    public transient int ramUsageMB = 0;
    public transient float currentTps = 20.0f;
    // A configured limit or a fallback estimate is not a measured resource sample.
    public transient boolean ramMeasured;
    public transient long lastTpsSampleAt;
    public transient java.util.List<String> onlinePlayerNames = new java.util.ArrayList<>();

    // crash diagnostics, transient so they never land in the JSON
    public transient String  crashReason    = null;   // what the user gets to read
    public transient String  crashCategory  = null;   // Category key: OOM, EULA, MOD_CRASH, etc.
    public transient int     crashExitCode  = 0;      // Process exit code
    public transient long    crashTime      = 0;      // System.currentTimeMillis() of crash
    public transient String  crashFix       = null;   // what the fix does, when we know one
    public transient String  crashFixAction = null;   // Internal fix action key
    public transient String  crashStackTrace = null;  // Relevant stacktrace lines
    public java.util.List<String> knownPlayers = new java.util.ArrayList<>();

    private String    domainLink    = "";
    private String    velocitySecret = "";
    private boolean   useNative     = true;  // always the native flow, Termux is gone
    private String    themeColor    = "#FF6B00"; 
    private boolean   autoSetup     = true;
    private String    aiPrompt      = "";
    private String    modpackName   = "";
    private int       javaRuntime   = 0; // 0 = auto (Fabric gets 21, otherwise 25)
    /** local rcon for forge/neoforge, their embedded console does not read stdin. */
    private int       rconPort     = 0;
    private String    rconPassword = "";
    private boolean   bedrockSupport = false;
    private int       bedrockPort    = 0;
    private boolean   voicechat      = false;
    private int       voicechatPort  = 0;
    private String    voiceHost = "";
    private boolean   kodadashSupport = false;
    private int       kodadashPort   = 0;
    
    public java.util.Map<String, String> pluginVersions = new java.util.HashMap<>();

    // server ban state, synced from the network (is_banned/ban_reason). a banned
    // server never starts, no matter who presses start.
    public boolean banned = false;
    public String banReason = "";

    // set while the server sits on a temporary domain (its own domain is switched
    // off), the original domain it moves back to
    public String domainSwitchedFrom = null;

    /**
     * where each downloaded file came from (file name -> source label, e.g.
     * "Modrinth · chunky" or "download.geysermc.org"), filled at download time so
     * the files tab can show a real source under Info instead of guessing.
     */
    public java.util.Map<String, String> pluginSources = new java.util.HashMap<>();

    private String lastBackupTime;

    // backups, world pre-generation and console behaviour travel with the server
    // world generation comes from the create wizard (empty = leave the server default alone)
    private String levelType = "";
    private String levelSeed = "";
    // empty means "leave whatever the file/defaults have"; the wizard sets them explicitly
    private String onlineMode = "";
    private String viewDistance = "";
    private String backupMode = "off";       // off | daily | on_stop
    private int backupKeep = 3;              // how many ZIPs to keep
    private boolean pregenerate = false;     // run Chunky on the first start
    private boolean pregenerateDone = false; // pre-generation has been kicked off
    private long lastBackupAt = 0L;
    private boolean consoleAutoScroll = true;
    
    private String customDomain = "";
    private String baseDomain = "kodanetwork.eu";
    
    // runtime state, never saved to json
    private transient volatile boolean isUpdating = false;
    private transient volatile boolean fileWork;
    public synchronized boolean canRetryCrash() {
        return !banned && !fileWork && !isUpdating && (state == State.CRASHED || state == State.OFFLINE);
    }

    /** Explicit starts and opting out only cancel crash recovery, never a requested restart. */
    public synchronized void cancelCrashRecovery() {
        if (state == State.CRASHED) health.restartAt = 0;
    }

    public synchronized boolean reserveStart() {
        if (fileWork || isUpdating || state == State.STOPPING || state == State.ONLINE) return false;
        cancelCrashRecovery();
        state = State.STARTING;
        return true;
    }

    public synchronized boolean beginFileWork() {
        if (fileWork || isUpdating || (state != State.OFFLINE && state != State.CRASHED)) return false;
        fileWork = true;
        return true;
    }
    /** A recovery may fill a hibernated placeholder, but must never race a start or update. */
    public synchronized boolean beginRestore() {
        if (banned || fileWork || isUpdating) return false;
        if (state != State.HIBERNATED) return beginFileWork();
        fileWork = true;
        return true;
    }

    public synchronized void endFileWork() { fileWork = false; }
    public boolean hasFileWork() { return fileWork; }

    public ServerInstance() {}

    public ServerInstance(String id, String name, Type type, String version, int ramMB, int port, String serverDir) {
        this.id = id;
        this.name = name;
        this.type = type;
        this.version = version;
        this.ramMB = ramMB;
        this.port = port;
        this.serverDir = serverDir;
        this.subdomain = sanitize(name);
    }

    private static String sanitize(String s) {
        return s.toLowerCase().trim().replaceAll("[^a-z0-9]", "-").replaceAll("-+", "-");
    }

    public String getJoinAddress() {
        return localTest ? "127.0.0.1:" + port : subdomain + "." + getBaseDomain();
    }

    public boolean isRunning() {
        return state == State.ONLINE || state == State.STARTING;
    }

    /** Bukkit-based server types that can load the managed Spigot builds. */
    public boolean supportsGeyser() {
        return supportsGeyser(type);
    }

    public static boolean supportsGeyser(Type type) {
        return type == Type.PAPER || type == Type.PURPUR || type == Type.FOLIA;
    }

    public boolean isDatabase() {
        return type == Type.MARIADB || type == Type.REDIS || type == Type.MONGODB || type == Type.POSTGRESQL;
    }

    public String getDbUsername() { return dbUsername; }
    public void setDbUsername(String dbUsername) { this.dbUsername = dbUsername; }
    public String getDbPassword() { return dbPassword; }
    public void setDbPassword(String dbPassword) { this.dbPassword = dbPassword; }
    public void setType(Type t) { this.type = t; }
    public void confirmImportType(Type t) { type = t; importTypeConfirmed = true; }
    public boolean isImportTypeConfirmed() { return importTypeConfirmed; }
    public void setPort(int port) { this.port = port; }

    public String getLevelType() { return levelType; }
    public void setLevelType(String value) { this.levelType = value == null ? "" : value; }
    public String getLevelSeed() { return levelSeed; }
    public void setLevelSeed(String value) { this.levelSeed = value == null ? "" : value; }
    public void setOnlineMode(String value) { this.onlineMode = value == null ? "" : value; }
    public String getOnlineMode() { return onlineMode; }
    public void setViewDistance(String value) { this.viewDistance = value == null ? "" : value; }
    public String getViewDistance() { return viewDistance; }

    public String getBackupMode() { return backupMode; }
    public void setBackupMode(String mode) { this.backupMode = mode == null ? "off" : mode; }
    public int getBackupKeep() { return backupKeep; }
    public void setBackupKeep(int keep) { this.backupKeep = Math.max(1, Math.min(20, keep)); }
    public boolean isPregenerate() { return pregenerate; }
    public void setPregenerate(boolean value) { this.pregenerate = value; }
    public boolean isPregenerateDone() { return pregenerateDone; }
    public void setPregenerateDone(boolean value) { this.pregenerateDone = value; }
    public long getLastBackupAt() { return lastBackupAt; }
    public void setLastBackupAt(long value) { this.lastBackupAt = value; }
    public boolean isConsoleAutoScroll() { return consoleAutoScroll; }
    public void setConsoleAutoScroll(boolean value) { this.consoleAutoScroll = value; }

    public String getFormattedUptime() {
        if (startTime == 0 || !isRunning()) return "--:--:--";
        long s = (System.currentTimeMillis() - startTime) / 1000;
        return String.format("%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject j = new JSONObject();
        if (localTest) {
            j.put("testMinutes",testMinutes);
            j.put("testCommandBlocks",testCommandBlocks);
            j.put("testSpawnProtection",testSpawnProtection);
            j.put("testMonsters",testMonsters);
        }
        j.put("localTest",localTest); j.put("recoverCrashes",recoverCrashes);
        j.put("id", id); j.put("name", name); j.put("type", type.name());
        j.put("version", version); j.put("ramMB", ramMB); j.put("port", port);
        j.put("subdomain", subdomain); j.put("maxPlayers", maxPlayers);
        j.put("gamemode", gamemode.name()); j.put("difficulty", difficulty.name());
        j.put("pvp", pvp); j.put("whitelist", whitelist); j.put("motd", motd);
        j.put("velocitySecret", velocitySecret); j.put("serverDir", serverDir);
        j.put("domainLink", domainLink);
        j.put("useNative", useNative);
        j.put("themeColor", themeColor);
        j.put("autoSetup", autoSetup);
        j.put("aiPrompt", aiPrompt);
        j.put("modpackName", modpackName);
        j.put("javaRuntime", javaRuntime);
        j.put("rconPort", rconPort);
        j.put("rconPassword", rconPassword == null ? "" : rconPassword);
        j.put("bedrockSupport", bedrockSupport);
        j.put("bedrockPort", bedrockPort);
        j.put("voicechat", voicechat);
        j.put("voicechatPort", voicechatPort);
        j.put("voiceHost", voiceHost);
        j.put("kodadashSupport", kodadashSupport);
        j.put("kodadashPort", kodadashPort);
        j.put("lastActive", lastActive);
        j.put("customDomain", customDomain);
        j.put("baseDomain", baseDomain);
        j.put("levelType", levelType);
        j.put("levelSeed", levelSeed);
        j.put("onlineMode", onlineMode);
        j.put("viewDistance", viewDistance);
        j.put("backupMode", backupMode);
        j.put("backupKeep", backupKeep);
        j.put("pregenerate", pregenerate);
        j.put("pregenerateDone", pregenerateDone);
        j.put("lastBackupAt", lastBackupAt);
        j.put("consoleAutoScroll", consoleAutoScroll);
        j.put("launcherJar", launcherJar == null ? "" : launcherJar);
        if (importTypeConfirmed) j.put("importTypeConfirmed", true);
        j.put("ultraPerformance", ultraPerformance);
        if (state == State.HIBERNATED) {
            j.put("isHibernated", true);
        }
        
        JSONObject pv = new JSONObject();
        for (java.util.Map.Entry<String, String> entry : pluginVersions.entrySet()) {
            pv.put(entry.getKey(), entry.getValue());
        }
        j.put("pluginVersions", pv);

        JSONObject ps = new JSONObject();
        for (java.util.Map.Entry<String, String> entry : pluginSources.entrySet()) {
            ps.put(entry.getKey(), entry.getValue());
        }
        j.put("pluginSources", ps);

        j.put("banned", banned);
        j.put("banReason", banReason == null ? "" : banReason);
        if (domainSwitchedFrom != null) j.put("domainSwitchedFrom", domainSwitchedFrom);
        
        JSONArray kp = new JSONArray();
        for (String p : knownPlayers) kp.put(p);
        j.put("knownPlayers", kp);
        
        return j;
    }

    public static ServerInstance fromJson(JSONObject j) throws JSONException {
        ServerInstance s = new ServerInstance();
        s.testMinutes = Math.max(0,j.optInt("testMinutes",0));
        s.testCommandBlocks = j.optBoolean("testCommandBlocks");
        s.testSpawnProtection = j.optBoolean("testSpawnProtection");
        s.testMonsters = j.optBoolean("testMonsters",true);
        s.localTest = j.optBoolean("localTest"); s.recoverCrashes = j.optBoolean("recoverCrashes");
        s.id             = j.getString("id");
        s.name           = j.getString("name");
        s.type           = Type.valueOf(j.getString("type"));
        s.version        = j.getString("version");
        s.ramMB          = j.getInt("ramMB");
        s.port           = j.getInt("port");
        s.subdomain      = j.optString("subdomain", sanitize(s.name));
        s.maxPlayers     = j.optInt("maxPlayers", 20);
        s.gamemode       = Gamemode.valueOf(j.optString("gamemode", "survival"));
        s.difficulty     = Difficulty.valueOf(j.optString("difficulty", "normal"));
        s.pvp            = j.optBoolean("pvp", true);
        s.whitelist      = j.optBoolean("whitelist", false);
        s.motd           = j.optString("motd", "A KodaNetwork Server");
        s.velocitySecret = j.optString("velocitySecret", "");
        s.serverDir      = j.getString("serverDir");
        s.domainLink     = j.optString("domainLink", "");
        s.useNative      = j.optBoolean("useNative", true);  // the default on the wire is true
        s.themeColor     = j.optString("themeColor", "#FF6B00");
        s.autoSetup      = j.optBoolean("autoSetup", true);
        s.aiPrompt       = j.optString("aiPrompt", "");
        s.modpackName    = j.optString("modpackName", "");
        s.javaRuntime    = j.optInt("javaRuntime", 0);
        s.rconPort       = j.optInt("rconPort", 0);
        s.rconPassword   = j.optString("rconPassword", "");
        s.bedrockSupport = j.optBoolean("bedrockSupport", false);
        s.bedrockPort    = j.optInt("bedrockPort", 0);
        s.voicechat      = j.optBoolean("voicechat", false);
        s.voicechatPort  = j.optInt("voicechatPort", 0);
        try { s.setVoiceHost(j.optString("voiceHost", "")); }
        catch (IllegalArgumentException ignored) { s.voiceHost = ""; }
        s.kodadashSupport = j.optBoolean("kodadashSupport", false);
        s.kodadashPort   = j.optInt("kodadashPort", 0);
        s.lastActive     = j.optLong("lastActive", System.currentTimeMillis());
        s.customDomain   = j.optString("customDomain", "");
        s.baseDomain     = j.optString("baseDomain", "kodanetwork.eu");
        s.levelType         = j.optString("levelType", "");
        s.levelSeed         = j.optString("levelSeed", "");
        s.onlineMode        = j.optString("onlineMode", "");
        s.viewDistance      = j.optString("viewDistance", "");
        s.backupMode        = j.optString("backupMode", "off");
        s.backupKeep        = j.optInt("backupKeep", 3);
        s.pregenerate       = j.optBoolean("pregenerate", false);
        s.pregenerateDone   = j.optBoolean("pregenerateDone", false);
        s.lastBackupAt      = j.optLong("lastBackupAt", 0L);
        s.consoleAutoScroll = j.optBoolean("consoleAutoScroll", true);
        s.launcherJar       = j.optString("launcherJar", "");
        s.importTypeConfirmed = j.optBoolean("importTypeConfirmed", false);
        s.ultraPerformance  = j.optBoolean("ultraPerformance", false);
        if (j.optBoolean("isHibernated", false)) {
            s.state = State.HIBERNATED;
        }

        JSONArray kp = j.optJSONArray("knownPlayers");
        if (kp != null) {
            for (int i=0; i<kp.length(); i++) s.knownPlayers.add(kp.getString(i));
        }
        
        JSONObject pv = j.optJSONObject("pluginVersions");
        if (pv != null) {
            java.util.Iterator<String> keys = pv.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                s.pluginVersions.put(key, pv.getString(key));
            }
        }

        JSONObject ps = j.optJSONObject("pluginSources");
        if (ps != null) {
            java.util.Iterator<String> keys = ps.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                s.pluginSources.put(key, ps.getString(key));
            }
        }

        s.banned = j.optBoolean("banned", false);
        s.banReason = j.optString("banReason", "");
        s.domainSwitchedFrom = j.has("domainSwitchedFrom") ? j.optString("domainSwitchedFrom", null) : null;
        
        return s;
    }

    public String getId()                      { return id; }
    public void   setId(String v)              { id = v; }
    public String getName()                    { return name; }

    /** enum names are uppercase, the UI shows the product spelling. */
    public String getTypeDisplayName() {
        if (type == null) return "";
        switch (type) {
            case NEOFORGE:   return "NeoForge";
            case MARIADB:    return "MariaDB";
            case POSTGRESQL: return "PostgreSQL";
            case MONGODB:    return "MongoDB";
            case PURPUR:     return "Purpur";
            case VELOCITY:   return "Velocity";
            case PUMPKIN:    return "Pumpkin";
            case PAPER:      return "Paper";
            case FORGE:      return "Forge";
            case FABRIC:     return "Fabric";
            case VANILLA:    return "Vanilla";
            case FOLIA:      return "Folia";
            case REDIS:      return "Redis";
            default: return type.name().substring(0, 1)
                    + type.name().substring(1).toLowerCase(java.util.Locale.US);
        }
    }

    // renaming only touches the local display name. the subdomain is the DNS
    // identity and must only change through setSubdomain() (at creation for example).
    public void   setName(String v)            { name = v; }
    public Type   getType()                    { return type; }
    public String getVersion()                 { return version; }
    public void   setVersion(String v)         { version = v; }
    public long   getLastActive()              { return lastActive; }
    public void   setLastActive(long v)        { lastActive = v; }
    public int    getRamMB()                   { return ultraPerformance && ultraHeapMb > 0 ? ultraHeapMb : ramMB; }
    public void   setUltraHeapMb(int mb)       { ultraHeapMb = mb; }
    public void   setRamMB(int ramMB)          { this.ramMB = ramMB; }
    public int    getPort()                    { return port; }
    public String getSubdomain()               { return subdomain == null ? "" : subdomain; }
    public void   setSubdomain(String v)       { subdomain = sanitize(v); }

    /** the jar this server starts, "" means the launcher picks one from the folder. */
    public String getLauncherJar()             { return launcherJar == null ? "" : launcherJar; }
    public void   setLauncherJar(String v)     { launcherJar = v == null ? "" : v.trim(); }

    public boolean isUltraPerformance()          { return ultraPerformance; }
    public void    setUltraPerformance(boolean v) { ultraPerformance = v; }
    public int    getMaxPlayers()              { return maxPlayers; }
    public void   setMaxPlayers(int v)         { maxPlayers = v; }
    public Gamemode getGamemode()              { return gamemode; }
    public void   setGamemode(Gamemode v)      { gamemode = v; }
    public Difficulty getDifficulty()          { return difficulty; }
    public void   setDifficulty(Difficulty v)  { difficulty = v; }
    public boolean isPvp()                     { return pvp; }
    public void   setPvp(boolean v)            { pvp = v; }
    public boolean isWhitelist()               { return whitelist; }
    public void   setWhitelist(boolean v)      { whitelist = v; }
    public String getMotd()                    { return motd; }
    public void   setMotd(String v)            { motd = v; }
    public String getVelocitySecret()          { return velocitySecret; }
    public void   setVelocitySecret(String v)  { velocitySecret = v; }
    public String getDomainLink()              { return domainLink == null ? "" : domainLink; }
    public void   setDomainLink(String v)      { domainLink = v; }
    public String getServerDir()               { return serverDir; }
    public void   setServerDir(String v)       { serverDir = v; }
    public boolean isUseNative()               { return useNative; }
    public void   setUseNative(boolean v)      { useNative = v; }
    public String getThemeColor()              { return themeColor; }
    public void   setThemeColor(String v)      { themeColor = v; }
    public boolean isAutoSetup()               { return autoSetup; }
    public void   setAutoSetup(boolean v)      { autoSetup = v; }
    public String getAiPrompt()                { return aiPrompt == null ? "" : aiPrompt; }
    public void   setAiPrompt(String v)        { aiPrompt = v; }
    public String getModpackName()             { return modpackName == null ? "" : modpackName; }
    public void   setModpackName(String v)     { modpackName = v; }
    public int    getJavaRuntime()             { return javaRuntime; }
    public void   setJavaRuntime(int v)        { javaRuntime = v; }
    public int    getRconPort()                { return rconPort; }
    public void   setRconPort(int v)           { rconPort = v; }
    public String getRconPassword()            { return rconPassword == null ? "" : rconPassword; }
    public void   setRconPassword(String v)    { rconPassword = v == null ? "" : v; }

    /**
     * minecraft before 1.13 reads numeric gamemode and difficulty from server.properties,
     * 1.13+ the names. writing the name into an old file makes the server clamp it back,
     * which then looks like a manual edit on the next open.
     */
    public boolean isLegacyProperties() {
        try {
            String[] p = (version == null ? "" : version).split("\\.");
            if (p.length < 2) return false;
            return Integer.parseInt(p[0]) == 1 && Integer.parseInt(p[1]) < 13;
        } catch (Exception e) {
            return false;
        }
    }

    public String getGamemodePropValue() {
        if (gamemode == null) return isLegacyProperties() ? "0" : "survival";
        return isLegacyProperties() ? String.valueOf(gamemode.ordinal()) : gamemode.name().toLowerCase();
    }

    public String getDifficultyPropValue() {
        if (difficulty == null) return isLegacyProperties() ? "2" : "normal";
        return isLegacyProperties() ? String.valueOf(difficulty.ordinal()) : difficulty.name().toLowerCase();
    }
    public boolean isBedrockSupport()          { return !localTest && bedrockSupport; }
    public void   setBedrockSupport(boolean v) { bedrockSupport = v; }
    public int    getBedrockPort()             { return bedrockPort; }
    public void   setBedrockPort(int v)        { bedrockPort = v; }
    public String getVoiceHost() { return voiceHost; }
    public void setVoiceHost(String raw) {
        String host = raw == null ? "" : raw.trim();
        if (host.isEmpty()) { voiceHost = ""; return; }
        String ascii = java.net.IDN.toASCII(host, java.net.IDN.USE_STD3_ASCII_RULES);
        if (ascii.length() > 253 || !ascii.matches("[a-zA-Z0-9-]+([.][a-zA-Z0-9-]+)*"))
            throw new IllegalArgumentException("Invalid voice host");
        voiceHost = ascii.toLowerCase(java.util.Locale.ROOT);
    }
    public boolean isVoicechat()               { return !localTest && voicechat; }
    public void   setVoicechat(boolean v)      { voicechat = v; }
    public int    getVoicechatPort()           { return voicechatPort; }
    public void   setVoicechatPort(int v)      { voicechatPort = v; }
    
    public boolean isKodadashSupport()         { return !localTest && kodadashSupport; }
    public void   setKodadashSupport(boolean v){ kodadashSupport = v; }
    public int    getKodadashPort()            { return kodadashPort; }
    public void   setKodadashPort(int v)       { kodadashPort = v; }
    
    public String getLastBackupTime()          { return lastBackupTime; }
    public void   setLastBackupTime(String v)  { lastBackupTime = v; }
    
    public String getCustomDomain()            { return customDomain == null ? "" : customDomain; }
    public void   setCustomDomain(String v)    { customDomain = v; }
    
    public String getBaseDomain()              { return baseDomain == null ? "kodanetwork.eu" : baseDomain; }
    public void   setBaseDomain(String v)      { baseDomain = v; }
    
    public boolean isUpdating()                { return isUpdating; }
    public void   setUpdating(boolean v)       { isUpdating = v; }
}
