// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import eu.kodanetwork.mchost.model.ServerInstance;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class PlayerDataTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    File root;
    String uuid="ae19bcce-f726-4812-92e3-0c3e03b37603";
    @Before public void init() throws Exception { root=tmp.newFolder("fixture"); }

    private File put(String name,String value) throws Exception {
        File file=new File(root,name);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return file;
    }

    @Test public void forge1122FlatStatsAndCustomWorld() throws Exception {
        put("server.properties","level-name = My\\ World\n");
        put("usercache.json","[null,{'name':'Alex','uuid':'bad'}, {'name':'Alex','uuid':'"+uuid.replace("-","")+"'}]");
        put("My World/stats/"+uuid+".json","{'stat.playOneMinute':2450,'stat.deaths':2,'stat.mineBlock.minecraft.stone':19,"
                +"'stat.mineBlock.mod.copper':3,'stat.mobKills':7,'stat.damageTaken':13}");
        var index=new PlayerStatsParser.Index(root);
        assertEquals(uuid,index.resolve("alex"));
        assertEquals("Alex",index.players(Collections.emptyList()).get(uuid));
        var stats=index.stats(uuid);
        assertEquals("2 min",stats.duration());
        assertEquals(2,stats.deaths);
        assertEquals(22,stats.blocksMined);
        assertEquals(7,stats.mobsKilled);
        assertEquals(13,stats.damageTaken);
    }

    @Test public void stalePartialAndBrokenTransferCannotEraseSavedCounters() throws Exception {
        File live=put("koda_transfer/playerdata/stats/"+uuid+"_live.json","{'deaths':0,'hoursPlayed':0}");
        File vanilla=put("world/players/stats/"+uuid+".json","{'stats':{'minecraft:custom':{'minecraft:deaths':4,"
                +"'minecraft:play_one_minute':74000},'minecraft:mined':{'minecraft:stone':47}}}");
        assertTrue(live.setLastModified(vanilla.lastModified()-10000));
        var index=new PlayerStatsParser.Index(root);
        assertEquals(4,index.stats(uuid).deaths);
        assertEquals("1 h 1 min",index.stats(uuid).duration());
        Files.write(live.toPath(),"{'deaths':5,'playTicks':76200}".getBytes("UTF-8"));
        assertTrue(live.setLastModified(vanilla.lastModified()+10000));
        assertEquals(5,index.stats(uuid).deaths);
        assertEquals(47,index.stats(uuid).blocksMined);
        assertEquals("1 h 3 min",index.stats(uuid).duration());
        for (String invalid:new String[]{"{","{}","{\"deaths\":"}) {
            Files.write(live.toPath(),invalid.getBytes("UTF-8"));
            assertEquals(4,index.stats(uuid).deaths);
        }
        assertTrue(vanilla.delete());
        assertFalse(index.stats(uuid).available());
    }

    @Test public void liveOnlyOfflineIdAndUnknownFilesAreDiscoverableWithoutNetwork() throws Exception {
        String offline=UUID.nameUUIDFromBytes("OfflinePlayer:Alex".getBytes("UTF-8")).toString();
        put("usercache.json","[{'name':'Alex','uuid':'"+uuid+"'}]");
        put("plugins/KodaTransfer/playerdata/stats/"+offline+"_live.json","{'playTicks':500,'deaths':0}");
        put("world/playerdata/"+uuid+".dat","data");
        var index=new PlayerStatsParser.Index(root);
        var players=index.players(Collections.singletonList("Alex"));
        assertEquals(2,players.size());
        assertEquals("Alex",players.get(offline));
        assertEquals("25 s",index.stats(offline).duration());
        assertEquals("—",index.stats(offline).damage());
        assertThrows(IllegalArgumentException.class,() -> index.data("../file"));
        put("server.properties","level-name=../../another");
        assertEquals("world",PlayerStatsParser.getWorldName(root));
    }

    @Test public void updatePreservesCommentsEscapesAndUnrelatedLogicalLines() throws Exception {
        File target=put("server.properties","# original\r\nmotd : &cOld\\\r\ncontinued\r\nother=x\\\r\nmotd=unrelated\r\nmotd=duplicate\r\n");
        PropertyEdits.write(target,Map.of("motd","A\\u000AB"));
        String text=new String(Files.readAllBytes(target.toPath()),"UTF-8");
        assertTrue(text.contains("# original\r\n"));
        assertTrue(text.contains("other=x\\\r\nmotd=unrelated\r\n"));
        Properties props=new Properties();
        try (FileInputStream in=new FileInputStream(target)) { props.load(in); }
        assertEquals("A\nB",props.getProperty("motd"));
        assertEquals("xmotd=unrelated",props.getProperty("other"));
        assertThrows(IOException.class,() -> PropertyEdits.write(target,Map.of("motd","literal\nline")));
        assertEquals(text,new String(Files.readAllBytes(target.toPath()),"UTF-8"));
    }

    @Test public void freshWorldAndTimedTestNeverChangeProduction() throws Exception {
        ServerInstance source=new ServerInstance("fixture","Test",ServerInstance.Type.FORGE,"1.12.2",2048,25565,root.getPath());
        put("server.jar","game"); put("world/level.dat","original"); put("mods/game.jar","mod");
        assertThrows(IOException.class,() -> ServerFiles.duplicate(source,null,List.of(source),"Test",true,false));
        ServerInstance test=ServerFiles.duplicate(source,null,List.of(source),"Test",false,false);
        assertFalse(new File(test.getServerDir(),"world").exists());
        assertFalse(new File(test.getServerDir(),"mods").exists());
        assertTrue(new File(root,"world/level.dat").exists());
        test.testMinutes=5; test.testCommandBlocks=true; test.testMonsters=false; test.testSpawnProtection=true;
        var restored=ServerInstance.fromJson(test.toJson());
        Map<String,String> updates=new HashMap<>();
        source.addTestProperties(updates);
        assertTrue(updates.isEmpty());
        restored.addTestProperties(updates);
        assertEquals("127.0.0.1",updates.get("server-ip"));
        assertEquals("16",updates.get("spawn-protection"));
        assertEquals("true",updates.get("enable-command-block"));
        assertEquals("false",updates.get("spawn-monsters"));
        restored.testOnlineSince=1000;
        assertFalse(restored.testTimeElapsed(302000));
        restored.state=ServerInstance.State.ONLINE;
        assertFalse(restored.testTimeElapsed(300999));
        assertTrue(restored.testTimeElapsed(301000));
        restored.localTest=false;
        assertFalse(restored.testTimeElapsed(400000));
    }
}
