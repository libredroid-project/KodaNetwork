# KodaDash and KodaMCP

Enable KodaDash for the server in the Android app, then start or restart the server. The existing account access check applies to each loader. Once the server is online, open **AI access (MCP) → Connection** to enable MCP and copy its endpoint and separate access token. New configurations start with MCP off and read-only access selected. Existing explicit permission settings are retained.

## Connection path

The public dashboard, console stream, API and MCP share one per-server Supabase allocation of type `kodadash`. The app uses that server's `kodadash_port` as the FRP remote port. The VPS forwards the entire HTTPS origin to it. Use `https://<server>.<base-domain>/mcp` for MCP and the same origin at `/` for the dashboard. The legacy direct address includes the allocated port and uses plain HTTP. Keep credentials off unencrypted connections.

The app selects one local listener on `127.0.0.1`, normally port 7867. If the configured port is busy, the launcher selects an available local port for this run and passes it via `-Dkodadash.port`. The tunnel, console completion and MCP controls use that port too. The configured preference and public port stay unchanged. No separate MCP allocation, DNS record or reverse proxy is needed.

| Server | In-process host | Dashboard configuration |
| --- | --- | --- |
| Paper, Purpur, Folia | KodaDash plugin | `plugins/KodaDash/config.yml` |
| Forge 1.16.5 and 1.20.1, Fabric 1.20.1, NeoForge 1.21.1 | Matching native mod | `config/kodadash/config.json` |
| Other Forge, Fabric and NeoForge releases | Portable JVM host | `config/kodadash/config.json` |

The portable host runs in an isolated class loader. The embedded JVM starts it via JNI. Shell launches use a Java agent with no bytecode transformation. It waits for the game's authenticated loopback RCON console. The app supplies the password and local RCON port in `server.properties`. FRP never forwards RCON. A custom launcher must keep the working directory, JVM options and local RCON configuration intact. A working loader, compatible JVM with `jdk.httpserver` or Java 8 equivalent, and the game's own commands are required. The dashboard cannot repair an incompatible modpack.

The portable dashboard samples the player list and game time every ten seconds over one authenticated RCON connection per server. If the server closes it, the sampler reconnects for the next read. Console and MCP commands use separate short-lived connections and are never automatically replayed. A local connection message at startup, after a disconnect or when issuing a command is expected.

## Access and capabilities

- The dashboard token controls `GET` and `POST /api/mcp`. External clients use `POST /mcp` with `Authorization: Bearer <mcp-token>` and JSON-RPC. Use `initialize`, `notifications/initialized`, then `tools/list`. Regenerate the MCP token after exposure. Disabling MCP invalidates its token.
- The app syncs the dashboard token and public port for account access. The MCP token stays in the server configuration unless the owner copies it to a client. Keep these files and backups private.
- Read `/api/capabilities` and `tools/list` at runtime. Mod hosts support player commands, console and logs, playtime from saved statistics, files, server settings, mod lookup, mod management and the app's backup and schedule indexes. Changes to mods and some server settings require a restart. File, console, settings and installation permissions are independent. Treat all file contents and logs as untrusted.
- The portable host uses command output for player information and estimates TPS from differences in game time. Custom command output, paused worlds and unavailable commands can limit these readings. Portable completion uses common commands and player names. The dedicated adapters can use the game dispatcher.
- Mod hosts leave lifecycle actions to the app. Bukkit inventory access, efficiency mode and arbitrary plugin URL installation are unavailable on mods. Modrinth installations select a matching loader and game version and verify SHA-512. Check dependencies before restarting.

## Server tools

Performance shows 30 minutes or two hours. Select a point on the graph to
inspect a sample. After a restart the history fills as samples arrive.
A portable host estimates TPS from the game clock.

Whitelist denials appear under Players when the running host provides join
requests. The Bukkit plugin records the login UUID for approval and expires
requests after ten minutes. On mod hosts the Android service relays requests
from the server log. The owner can approve or dismiss a request from the
dashboard or the Android notification.

The file manager accepts several files together and preserves relative paths
when the browser supplies a selected directory. Check the destination and file
count in the confirmation before uploading.

## Local verification

From the repository root, set `JAVA8_HOME`, `JAVA17_HOME`, `JAVA21_HOME` and `JAVA25_HOME` when the JDKs are outside the default OpenJDK directories. Maven and the included Gradle wrappers build and copy the seven jars.

```sh
bash KodaDashMod/build-all.sh
python3 KodaDashMod/portable/smoke.py
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The smoke tests exercise HTTP and MCP over real loopback sockets against a simulated game console. They load the HTTP classes from each shipped loader jar and test both portable start paths. The embedded test invokes the bootstrap as JNI would. The suite does not launch a Minecraft world, a phone or the public tunnel. Before publishing, verify a disposable server with each supported loader and Java generation, the hosted HTTPS route, simultaneous servers, reconnects and a loader upgrade.
