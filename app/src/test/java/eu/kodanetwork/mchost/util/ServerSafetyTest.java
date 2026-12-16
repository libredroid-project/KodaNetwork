// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import eu.kodanetwork.mchost.model.ServerInstance;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ServerSafetyTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    File root;
    private String readText(Path path) throws IOException { return new String(Files.readAllBytes(path)); }
    ServerInstance server;
    @Before public void setup() throws Exception {
        root=temp.newFolder("server");
        server=new ServerInstance("local","Test",ServerInstance.Type.FORGE,"1.12.2",2048,25565,root.getPath());
        put("world/level.dat","real-world");
    }
    private File put(String name,String value) throws Exception {
        File f=new File(root,name);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(),value.getBytes());
        return f;
    }
    private File zip(String name) throws Exception {
        File f=temp.newFile();
        try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(f))) {
            if(name!=null) {
                ZipEntry entry=new ZipEntry(name);
                byte[] value="new-data".getBytes();
                CRC32 crc=new CRC32();
                crc.update(value);
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(value.length);
                entry.setCrc(crc.getValue());
                out.putNextEntry(entry);
                out.write(value);
                out.closeEntry();
            }
        }
        return f;
    }
    private void invalid(File archive) throws Exception {
        assertThrows(IOException.class,()->SafeInstall.restore(root,archive));
        assertEquals("real-world",readText(new File(root,"world/level.dat").toPath()));
        assertEquals(0,temp.getRoot().listFiles(f->f.getName().startsWith(".restore-")).length);
    }
    @Test public void cancelledPaperCannotPublishAfterNewStart() throws Exception {
        File original=put("paper-1.21-1.jar","ok");
        File staged=zip("new.class"),next=put("paper-1.21-2.jar","new");
        Object attempt=new Object();
        java.util.concurrent.atomic.AtomicReference<Object> owner=new java.util.concurrent.atomic.AtomicReference<>(attempt);
        owner.set(null);
        owner.set(new Object());
        assertThrows(InterruptedIOException.class,()->PaperMCDownloader.commitPaper(staged,next,()->owner.get()==attempt));
        assertEquals("ok",readText(original.toPath()));
        assertEquals("new",readText(next.toPath()));
    }
    @Test public void brokenArchivesNeverReplaceTheLiveWorld() throws Exception {
        invalid(zip(null));
        invalid(zip("../escape.dat"));
        invalid(zip("/absolute"));
        File shortZip=zip("world/level.dat");
        try(RandomAccessFile r=new RandomAccessFile(shortZip,"rw")) { r.setLength(shortZip.length()/2); }
        invalid(shortZip);
        File badCrc=zip("test");
        byte[] bytes=Files.readAllBytes(badCrc.toPath());
        bytes[34]^=1;
        Files.write(badCrc.toPath(),bytes);
        invalid(badCrc);
    }
    @Test public void validArchiveReplacesWholeTree() throws Exception {
        put("removed.txt","previous");
        SafeInstall.restore(root,zip("world/level.dat"));
        assertEquals("new-data",readText(new File(root,"world/level.dat").toPath()));
        assertFalse(new File(root,"removed.txt").exists());
    }
    @Test public void conflictingStartAndRestoreAreExclusive() {
        assertTrue(server.beginFileWork());
        assertFalse(server.reserveStart());
        assertFalse(server.beginFileWork());
        server.endFileWork();
        assertTrue(server.reserveStart());
        assertFalse(server.beginFileWork());
        for(ServerInstance.State state:ServerInstance.State.values()) {
            server.state=state;
            if(state!=ServerInstance.State.OFFLINE && state!=ServerInstance.State.CRASHED)
                assertFalse(state.name(),server.beginFileWork());
        }
    }
    @Test public void badHashInterruptedDownloadAndFailedRenameLeaveInstalledVersion() throws Exception {
        File old=put("mods/old.jar","installed");
        File dir=old.getParentFile(),source=zip("mod.class");
        String hash=DownloadVerifier.hashHex(source,"SHA-512");
        byte[] bytes=Files.readAllBytes(source.toPath());
        assertThrows(IOException.class,()->SafeInstall.stageJar(dir,"mod.jar",new ByteArrayInputStream(bytes),bytes.length,new String(new char[128]).replace((char)0,(char)48),null));
        assertThrows(IOException.class,()->SafeInstall.stageJar(dir,"mod.jar",new ByteArrayInputStream(bytes,0,9),bytes.length,hash,null));
        assertThrows(IOException.class,()->SafeInstall.stageJar(dir,"../mod.jar",new ByteArrayInputStream(bytes),bytes.length,hash,null));
        File staged=SafeInstall.stageJar(dir,"mod.jar",new ByteArrayInputStream(bytes),bytes.length,hash,null);
        assertThrows(IOException.class,()->SafeInstall.commitJar(staged,new File(dir,"missing/path.jar"),old));
        assertEquals("installed",readText(old.toPath()));
        File next=new File(dir,"mod.jar");
        SafeInstall.commitJar(staged,next,old);
        assertEquals(1,dir.list().length);
        assertEquals(hash,DownloadVerifier.hashHex(next,"SHA-512"));
    }
    @Test public void testCopyHasIndependentWorldIdentityAndCredentials() throws Exception {
        put("mods/game.jar","ok"); put("mods/KodaDash.jar","private");
        put("mods/KodaTransfer.jar","internal");
        server.setLauncherJar("server.jar");
        put("server.jar","game"); put("logs/latest.log","ignore");
        put("server.properties","rcon.password=test\nserver-ip=0.0.0.0");
        put("plugins/KodaDash/config.yml","token"); put(".frpc.toml","address");
        put("config/kodadash/schedule.json","schedule");
        server.setRconPassword("private");
        server.setKodadashSupport(true);
        server.recoverCrashes=true;
        ServerInstance copy=ServerFiles.duplicate(server,null,Collections.singletonList(server),"Test copy");
        File out=new File(copy.getServerDir());
        assertNotEquals(server.getId(),copy.getId());
        assertNotEquals(server.getPort(),copy.getPort());
        assertFalse(copy.isKodadashSupport());
        assertFalse(copy.isAutoSetup());
        assertEquals("server.jar",copy.getLauncherJar());
        assertFalse(new File(out,"mods/KodaTransfer.jar").exists());
        assertTrue(copy.getJoinAddress().startsWith("127.0.0.1:"));
        assertFalse(copy.recoverCrashes);
        assertTrue(copy.getRconPassword().isEmpty());
        assertTrue(ServerInstance.fromJson(copy.toJson()).localTest);
        assertFalse(readText(new File(out,"server.properties").toPath()).contains("password"));
        for(String file:new String[]{"logs","mods/KodaDash.jar","plugins/KodaDash","config",".frpc.toml"})
            assertFalse(new File(out,file).exists());
        Files.write(new File(out,"world/level.dat").toPath(),"changed".getBytes());
        assertEquals("real-world",readText(new File(root,"world/level.dat").toPath()));
    }
    @Test public void cleanupNeverDescendsIntoWorldOrSymlink() throws Exception {
        File dated=put("logs/2020-03-01-1.log.gz","old");
        File live=put("logs/latest.log","live");
        File other=put("world/2020-03-01-1.log.gz","world");
        Files.createSymbolicLink(new File(root,"logs/2020-04-01-1.log.gz").toPath(),other.toPath());
        long cutoff=System.currentTimeMillis()+1000;
        assertEquals(3L,ServerFiles.cleanup(root,cutoff,false));
        assertTrue(dated.exists());
        assertEquals(3L,ServerFiles.cleanup(root,cutoff,true));
        assertTrue(live.exists() && other.exists());
    }
    @Test public void historyIsBoundedAndNeverPretendsToMeasure() {
        server.state=ServerInstance.State.ONLINE;
        for(int i=0;i<800;i++) server.health.sample(server,10000L*i);
        assertEquals(720,server.health.history(0).size());
        assertEquals(180,server.health.history(6200000L).size());
        assertEquals(-1,server.health.history(0).get(0).ram);
        assertEquals(-1f,server.health.history(0).get(0).tps,0f);
    }
    @Test public void startupMilestonesAreMonotonic() {
        server.health.line("Preparing level world");
        server.health.line("Loading Minecraft");
        assertEquals(65,server.health.percent);
        server.health.line("Preparing spawn area");
        assertEquals(88,server.health.percent);
    }
    @Test public void snapshotStoresHashesNotPasswords() throws Exception {
        File config=put("config/mod.toml","password=secret");
        Properties before=ServerFiles.snapshot(server);
        assertFalse(before.toString().contains("secret"));
        Files.write(config.toPath(),"password=other".getBytes());
        assertNotEquals(before.getProperty("config/mod.toml"),ServerFiles.snapshot(server).getProperty("config/mod.toml"));
    }
    @Test public void restartLimitsIgnoreExpiredEntriesAndDeterministicErrors() {
        assertEquals(5,ServerHealth.recent("1,2,3,4,5,6,broken",3600001L).size());
        assertTrue(ServerHealth.retryable("OS_KILLED",true));
        assertTrue(ServerHealth.retryable("UNKNOWN",true));
        assertFalse(ServerHealth.retryable("UNKNOWN",false));
        for (String code:new String[]{"MOD_CRASH","OOM","JAVA_VERSION","EULA","STORAGE","WORLD_CORRUPT"})
            assertFalse(ServerHealth.retryable(code,true));
    }
    @Test public void whitelistParserRejectsChatAndCommandFragments() {
        assertEquals("Steve",ServerHealth.deniedPlayer("[Server thread/INFO]: Disconnecting Steve (/127.0.0.1): You are not whitelisted"));
        assertEquals("Alex",ServerHealth.deniedPlayer("Disconnecting com.mojang.authlib.GameProfile@aaa[id=123,name=Alex,properties={}]: not white-listed"));
        assertNull(ServerHealth.deniedPlayer("[Server thread/INFO]: <Alex> Disconnecting Steve (/test): not whitelisted"));
        assertNull(ServerHealth.deniedPlayer("Disconnecting Steve;op A (/host): not whitelisted"));
        assertNull(ServerHealth.deniedPlayer("Disconnecting Steve: Banned"));
    }
    @Test public void encryptedAttachmentIsAuthenticatedAndFresh() throws Exception {
        byte[] bytes="photo".getBytes();
        OnceMedia a=new OnceMedia(bytes),b=new OnceMedia(bytes);
        assertNotEquals(a.secret,b.secret);
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,new SecretKeySpec(Base64.getDecoder().decode(a.secret),"AES"),
                new GCMParameterSpec(128,a.payload,0,12));
        assertArrayEquals(bytes,c.doFinal(a.payload,12,a.payload.length-12));
        a.payload[12]^=1;
        assertThrows(AEADBadTagException.class,()->c.doFinal(a.payload,12,a.payload.length-12));
    }

    @Test public void trashRespectsBoundariesAndDoesNotFollowLinks() throws Exception {
        File outside=temp.newFolder("server-other");
        File user=new File(outside,"keep.dat");
        Files.write(user.toPath(),new byte[]{42});
        assertNull(FileTrash.moveToTrash(root,user));
        File source=put("mods/keep.jar","ok");
        File moved=FileTrash.moveToTrash(root,source);
        assertNotNull(moved);
        assertEquals("keep.jar",FileTrash.list(root).get(0).name);
        assertTrue(ServerFiles.sizes(root,temp.newFolder("empty-backups")).get(FileTrash.DIR)>0L);
        assertTrue(FileTrash.restore(root,moved));
        moved=FileTrash.moveToTrash(root,source);
        Files.write(new File(moved.getParentFile(),"meta.txt").toPath(),"../server-other/overwrite".getBytes());
        assertFalse(FileTrash.restore(root,moved));
        Files.createSymbolicLink(new File(moved.getParentFile(),"outside").toPath(),outside.toPath());
        FileTrash.empty(root);
        assertTrue(user.isFile());
        Files.createSymbolicLink(new File(root,"etc").toPath(),outside.toPath());
        assertNull(FileTrash.moveToTrash(root,new File(root,"etc/keep.dat")));
        assertTrue(user.isFile());
    }

    @Test public void voiceHostAcceptsDnsAndRejectsConfigurationText() throws Exception {
        server.setVoiceHost("Stimme.Example.org");
        assertEquals("stimme.example.org",ServerInstance.fromJson(server.toJson()).getVoiceHost());
        for(String invalid:new String[]{"a:123","https://some.host","a.b\nport=5","a b","a..b"})
            assertThrows(IllegalArgumentException.class,()->server.setVoiceHost(invalid));
        server.setVoiceHost("");
        assertEquals("",server.getVoiceHost());
    }

    @Test public void hostedDuplicateUsesWizardIdentityAndSelectedWorld() throws Exception {
        File destination=new File(root.getParentFile(),"copy");
        put("server.jar","game");
        put("Forest/level.dat","forest");
        put("server.properties","level-name=Forest\nrcon.password=test\nserver-ip=127.0.0.1\nserver-port=1234");
        put("plugins/KodaDash.jar","private");
        put("plugins/game.jar","keep");
        put(".frpc.toml","private");
        server.setLauncherJar("server.jar");
        ServerInstance created=new ServerInstance("new","Fresh",server.getType(),server.getVersion(),2048,30678,destination.getPath());
        assertTrue(server.beginFileWork());
        assertThrows(IOException.class,()->ServerFiles.copyForHosting(server,created));
        server.endFileWork();
        ServerFiles.copyForHosting(server,created);
        assertFalse(created.localTest);
        assertFalse(created.isAutoSetup());
        assertEquals(30678,created.getPort());
        assertEquals("server.jar",created.getLauncherJar());
        assertEquals("forest",readText(new File(destination,"Forest/level.dat").toPath()));
        assertEquals("keep",readText(new File(destination,"plugins/game.jar").toPath()));
        assertFalse(new File(destination,"plugins/KodaDash.jar").exists());
        assertFalse(new File(destination,".frpc.toml").exists());
        Properties props=new Properties();
        try(InputStream in=new FileInputStream(new File(destination,"server.properties"))){ props.load(in); }
        assertEquals(Collections.singletonMap("level-name","Forest"),props);
        assertThrows(IOException.class,()->ServerFiles.copyForHosting(server,created));
        assertFalse(server.hasFileWork());
    }
}
