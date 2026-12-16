// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Pattern;

/** Local player files. Never wait for a profile service when opening a world or reading a snapshot. */
public final class PlayerStatsParser {
    private static final Pattern ID = Pattern.compile("[0-9a-fA-F]{8}(?:-?[0-9a-fA-F]{4}){3}-?[0-9a-fA-F]{12}");
    private static final String[] LIVE = {"plugins/KodaTransfer/playerdata/stats", "koda_transfer/playerdata/stats"};
    private PlayerStatsParser() {}

    public static String getWorldName(File dir) {
        try (Reader in = Files.newBufferedReader(new File(dir, "server.properties").toPath())) {
            Properties props = new Properties();
            props.load(in);
            String name = props.getProperty("level-name", "world").trim();
            if (!name.isEmpty() && new File(dir, name).getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator))
                return name;
        } catch (Exception ignored) {}
        return "world";
    }

    private static String uuid(String value) {
        if (value == null || !ID.matcher(value).matches()) return null;
        String id = value.replace("-", "").toLowerCase(Locale.ROOT);
        return id.substring(0,8)+"-"+id.substring(8,12)+"-"+id.substring(12,16)+"-"+id.substring(16,20)+"-"+id.substring(20);
    }

    private static String offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String json(File f) throws IOException {
        if (!f.isFile() || f.length() > 16 * 1024 * 1024) throw new IOException("Invalid snapshot");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    public static final class Index {
        private final File[] data, saved, live;
        private final Map<String,String> names = new LinkedHashMap<>();
        private final Map<String,Set<String>> ids = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        public Index(File dir) {
            File world = new File(dir, getWorldName(dir));
            data = new File[]{new File(world,"players/data"), new File(world,"playerdata")};
            saved = new File[]{new File(world,"players/stats"), new File(world,"stats")};
            live = new File[]{new File(dir,LIVE[0]),new File(dir,LIVE[1]),saved[0],saved[1]};
            for (String file : new String[]{"usercache.json","whitelist.json","ops.json","banned-players.json"}) {
                try {
                    JSONArray cache = new JSONArray(json(new File(dir, file)));
                    for (int i=0;i<cache.length();i++) {
                        JSONObject entry = cache.optJSONObject(i);
                        if (entry == null) continue;
                        String id = uuid(entry.optString("uuid"));
                        String name = entry.optString("name").trim();
                        if (id == null || name.isEmpty()) continue;
                        names.putIfAbsent(id,name);
                        ids.computeIfAbsent(name,k -> new LinkedHashSet<>()).add(id);
                    }
                } catch (Exception ignored) {}
            }
        }

        private File latest(File[] folders, String value, String suffix) {
            String id = uuid(value);
            if (id == null) throw new IllegalArgumentException("Invalid player UUID");
            File result = new File(folders[0], id + suffix);
            long newest = 0;
            for (File folder : folders) {
                for (String key : new String[]{id,id.replace("-","")}) {
                    File file = new File(folder,key+suffix);
                    if (file.isFile() && file.lastModified() >= newest) {
                        result = file;
                        newest = file.lastModified();
                    }
                }
            }
            return result;
        }

        public File data(String id) {
            File current=latest(data,id,".dat");
            if (current.isFile()) return current;
            File backup=latest(data,id,".dat_old");
            return backup.isFile() ? new File(backup.getPath().substring(0,backup.getPath().length()-4)) : current;
        }
        public File saved(String id) { return latest(saved,id,".json"); }
        public File live(String id) { return latest(live,id,"_live.json"); }

        public String resolve(String name) {
            if (uuid(name) != null) return uuid(name);
            Set<String> candidates = new LinkedHashSet<>(ids.getOrDefault(name,Collections.emptySet()));
            candidates.add(offline(name));
            String selected = candidates.iterator().next();
            long best = -1;
            for (String id : candidates) {
                long time = Math.max(Math.max(data(id).lastModified(), saved(id).lastModified()),live(id).lastModified());
                if (time > best) { best = time; selected = id; }
            }
            return selected;
        }

        /** Include imported worlds even if the app has never seen anyone join. */
        public Map<String,String> players(Collection<String> known) {
            for (String name : known) if (name != null && !name.isEmpty()) names.putIfAbsent(offline(name),name);
            Map<String,String> found = new LinkedHashMap<>();
            for (File[] dirs : new File[][]{live,data}) for (File dir : dirs) {
                String[] files = dir.list();
                if (files == null) continue;
                for (String file : files) {
                    String key = file.replaceFirst("(?i)(?:_live\\.json|\\.json|\\.dat|\\.dat_old)$","");
                    String id = uuid(key);
                    if (id != null && !key.equals(file)) found.put(id,names.getOrDefault(id,id));
                }
            }
            return found;
        }

        public PlayerStats stats(String id) {
            File vanilla = saved(id), transfer = live(id);
            PlayerStats base = parse(vanilla,false);
            PlayerStats update = parse(transfer,true);
            if (!update.available()) return base;
            if (!base.available()) return update;
            boolean fresher = transfer.lastModified() >= vanilla.lastModified();
            PlayerStats result = fresher ? update : base;
            PlayerStats fallback = fresher ? base : update;
            if (result.ticks < 0 && fallback.ticks >= 0 &&
                    (result.hoursPlayed<0 || (fallback.ticks+36000)/72000==result.hoursPlayed))
                result.ticks = fallback.ticks;
            if (result.hoursPlayed < 0) result.hoursPlayed = fallback.hoursPlayed;
            if (result.deaths < 0) result.deaths = fallback.deaths;
            if (result.mobsKilled < 0) result.mobsKilled = fallback.mobsKilled;
            if (result.damageTaken < 0) result.damageTaken = fallback.damageTaken;
            if (result.blocksMined < 0) result.blocksMined = fallback.blocksMined;
            return result;
        }
    }

    public static File getPlayerDataFile(File dir, String id) { return new Index(dir).data(id); }
    public static File getStatsFile(File dir, String id) { return new Index(dir).saved(id); }
    public static File getLiveStatsFile(File dir, String id) { return new Index(dir).live(id); }
    public static PlayerStats getStats(File dir, String id) { return new Index(dir).stats(id); }
    public static String getUuidFromName(File dir, String name) { return new Index(dir).resolve(name); }

    public static final class PlayerStats {
        public long ticks = -1, hoursPlayed = -1, deaths = -1, mobsKilled = -1, blocksMined = -1, damageTaken = -1;
        public boolean available() {
            return ticks >= 0 || hoursPlayed >= 0 || deaths >= 0 || mobsKilled >= 0 || blocksMined >= 0 || damageTaken >= 0;
        }
        public String duration() {
            if (ticks < 0) return hoursPlayed < 0 ? "—" : hoursPlayed == 0 ? "< 30 min" : "≈ " + hoursPlayed + " h";
            long seconds = ticks / 20;
            if (seconds < 60) return seconds + " s";
            return (seconds < 3600 ? "" : seconds / 3600 + " h ") + seconds / 60 % 60 + " min";
        }
        public String damage() {
            return damageTaken < 0 ? "—" : java.text.NumberFormat.getInstance().format(damageTaken / 10.0);
        }
        public String count(long value) { return value < 0 ? "—" : java.text.NumberFormat.getIntegerInstance().format(value); }
    }

    private static long first(JSONObject obj, String... names) {
        for (String key : names) {
            long value = obj.optLong(key,-1);
            if (value >= 0) return value;
        }
        return -1;
    }

    private static PlayerStats parse(File file, boolean transfer) {
        PlayerStats s = new PlayerStats();
        if (!file.isFile()) return s;
        try {
            JSONObject root = new JSONObject(json(file));
            JSONObject groups = root.optJSONObject("stats");
            if (transfer && groups == null) {
                s.ticks = first(root,"playTicks","playOneMinute","playTimeTicks");
                s.hoursPlayed = first(root,"hoursPlayed");
                s.deaths = first(root,"deaths");
                s.mobsKilled = first(root,"mobsKilled","mobKills");
                s.damageTaken = first(root,"damageTaken");
                s.blocksMined = first(root,"blocksMined");
                return s;
            }
            JSONObject custom = groups == null ? root : groups.optJSONObject("minecraft:custom");
            if (custom != null) {
                s.ticks = first(custom,"minecraft:play_time","minecraft:play_one_minute","stat.playOneMinute","stat.playTime");
                s.deaths = first(custom,"minecraft:deaths","stat.deaths");
                s.mobsKilled = first(custom,"minecraft:mob_kills","stat.mobKills");
                s.damageTaken = first(custom,"minecraft:damage_taken","stat.damageTaken");
                if (s.ticks >= 0) s.hoursPlayed = s.ticks / 72000;
            }
            JSONObject mined = groups == null ? root : groups.optJSONObject("minecraft:mined");
            if (mined != null) for (Iterator<String> it = mined.keys(); it.hasNext();) {
                String key = it.next();
                if (groups == null && !key.startsWith("stat.mineBlock.")) continue;
                long amount = mined.optLong(key,-1);
                if (amount >= 0) s.blocksMined = Math.max(0,s.blocksMined) + amount;
            }
            // Vanilla omits counters whose value is zero. Only infer these from recognized files.
            if (s.available()) {
                s.deaths = Math.max(0,s.deaths);
                s.mobsKilled = Math.max(0,s.mobsKilled);
                s.damageTaken = Math.max(0,s.damageTaken);
                s.blocksMined = Math.max(0,s.blocksMined);
            }
        } catch (Exception ignored) { return new PlayerStats(); }
        return s;
    }
}
