// SPDX-License-Identifier: GPL-3.0-only
package de.kodahosting.kodadash.managers;

import com.google.gson.*;
import de.kodahosting.kodadash.KodaDash;
import org.bukkit.Bukkit;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerLoginEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Do not collect addresses. An approval always applies to the actual login UUID. */
public final class JoinRequests implements Listener {
    private static final long TTL = 600000;
    private static final class Entry {
        final String name;
        final UUID id;
        final long time = System.currentTimeMillis();
        Entry(String player, UUID uuid) { name=player; id=uuid; }
    }

    private final Map<String,Entry> pending=new LinkedHashMap<>();
    private final KodaDash plugin;
    public JoinRequests(KodaDash plugin) {
        this.plugin=plugin;
        write();
        Bukkit.getScheduler().runTaskTimer(plugin,this::expire,200L,200L);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public synchronized void login(PlayerLoginEvent event) {
        if (event.getResult()!=PlayerLoginEvent.Result.KICK_WHITELIST) return;
        String name=event.getPlayer().getName();
        expire();
        if (!name.matches("[a-zA-Z0-9_]{1,16}") || pending.size()>=32 || pending.containsKey(name)) return;
        pending.put(name,new Entry(name,event.getPlayer().getUniqueId()));
        write();
    }

    private synchronized void expire() {
        if (pending.values().removeIf(entry -> System.currentTimeMillis()-entry.time>=TTL)) write();
    }

    public synchronized boolean decide(String name,boolean allow) {
        expire();
        Entry entry=pending.remove(name);
        if (entry==null) return false;
        if (allow) Bukkit.getOfflinePlayer(entry.id).setWhitelisted(true);
        write();
        return true;
    }

    public synchronized JsonArray list() {
        JsonArray array=new JsonArray();
        for (Entry entry:pending.values()) {
            JsonObject row=new JsonObject();
            row.addProperty("name",entry.name);
            row.addProperty("at",entry.time);
            array.add(row);
        }
        return array;
    }

    private void write() {
        try {
            Path root=plugin.getDataFolder().toPath();
            Files.createDirectories(root);
            Path tmp=Files.createTempFile(root,".join-",".tmp");
            try {
                Files.write(tmp,list().toString().getBytes(StandardCharsets.UTF_8));
                Files.move(tmp,root.resolve("join-requests.json"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException e) { plugin.getLogger().warning("Could not sync join requests"); }
    }
}
