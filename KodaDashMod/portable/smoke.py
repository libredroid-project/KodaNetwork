#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run the packaged JVM dashboard using a local RCON fixture, without an Android device or a game world."""
import http.client
import json
import os
from pathlib import Path
import shutil
import socket
import socketserver
import struct
import subprocess
import tempfile
import threading
import time
import zipfile

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets"
COMMANDS = []


class Console(socketserver.StreamRequestHandler):
    def handle(self):
        session = []
        self.server.sessions.append(session)
        authenticated = False
        while True:
            header = self.rfile.read(4)
            if not header:
                return
            length, = struct.unpack("<i", header)
            request, actual = struct.unpack("<ii", self.rfile.read(8))
            text = self.rfile.read(length - 8)[:-2].decode()
            if not authenticated:
                assert actual == 3 and text == "fixture-only"
                authenticated = True
                reply = ""
            else:
                assert actual == 2
                session.append(text)
                COMMANDS.append(text)
                if text == "say lost reply":
                    # Command already executed. Lose the reply to simulate an ambiguous failure.
                    return
                reply = {"list": "There are 2/20 players online: Alex, Steve",
                         "time query gametime": "The time is 123"}.get(text, "accepted")
            data = reply.encode()
            self.wfile.write(struct.pack("<iii", len(data) + 10, request, 2 if actual == 3 else 0) + data + b"\0\0")
            if self.server.test_reconnect and len(session) == 4:
                # The idle connection is gone before the third sample.
                return


def run(home, loader, version, embedded, adapter=None):
    with tempfile.TemporaryDirectory() as work, socketserver.ThreadingTCPServer(("127.0.0.1", 0), Console) as rcon:
        rcon.sessions = []
        rcon.test_reconnect = embedded and version == "1.12.2" and not adapter
        COMMANDS.clear()
        root = Path(work)
        sys = root / ".sys"
        sys.mkdir()
        for jar in ("kodadash-bootstrap.jar", "kodadash-portable.jar"):
            shutil.copy(ASSETS / jar, sys)
        for directory in ("config/kodadash", "logs", "world/stats"):
            (root / directory).mkdir(parents=True, exist_ok=True)
        dash = root / "config/kodadash"
        # Android prepares the owner's token before the first status report.
        # Keep the agent path without a file to cover standalone generation too.
        prepared = "0123456789abcdef0123456789abcdef" if embedded or adapter else None
        if prepared:
            (dash / "config.json").write_text(json.dumps({"port": 7867, "token": prepared}))
        (root / "logs/latest.log").write_text("[server/INFO]: example log\n")
        (root / "server.properties").write_text("enable-rcon=true\nserver-ip=127.0.0.1\nrcon.password=fixture-only\nrcon.port=%d\n" % rcon.server_address[1])
        (root / "usercache.json").write_text('[{"name":"Alex","uuid":"00000000-0000-0000-0000-000000000001"}]')
        (root / "world/stats/00000000-0000-0000-0000-000000000001.json").write_text('{"stats":{"minecraft:custom":{"minecraft:play_time":200}}}')
        (dash / "schedule.json").write_text('{"jobs":[{"type":"save"}]}')
        if adapter:
            # Exercise the actual remapped shared HTTP classes from each shipped loader jar.
            # Only the game-facing host is substituted. Fail if it falls back to the portable core.
            shutil.copy(ASSETS / adapter, root / "adapter.jar")
            bootstrap = (
                'Class<?> core = Class.forName("de.kodahosting.kodadash.core.KodaDashHttpServer");'
                'if (!core.getProtectionDomain().getCodeSource().getLocation().getPath().endsWith("adapter.jar"))'
                ' throw new AssertionError("Wrong dashboard build");'
                'Class.forName("de.kodahosting.kodadash.core.PortableHost").getMethod("launch").invoke(null);'
            )
        elif embedded:
            bootstrap = 'Class.forName("de.kodahosting.kodadash.bootstrap.Bootstrap").getMethod("start").invoke(null);'
        else:
            bootstrap = ""
        (root / "Runner.java").write_text("class Runner { public static void main(String[] args) throws Exception { "
                + bootstrap + " System.in.read(); } }")
        subprocess.run([home + "/bin/javac", "Runner.java"], cwd=work, check=True)
        threading.Thread(target=rcon.serve_forever, daemon=True).start()
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        args = [home + "/bin/java", "-Xmx192m", "-Dkodadash.port=%d" % port,
                "-Dkoda.loader=" + loader, "-Dkoda.game=" + version]
        if adapter:
            args += ["-cp", os.pathsep.join([".", "adapter.jar", ".sys/kodadash-portable.jar"])]
        else:
            args += [("-Xbootclasspath/a:" if embedded else "-javaagent:") + ".sys/kodadash-bootstrap.jar"]
        args += ["Runner"]
        proc = subprocess.Popen(args, cwd=work, stdin=subprocess.PIPE)
        try:
            def request(path, data=None, token=None, code=200, origin=None):
                connection = http.client.HTTPConnection("127.0.0.1", port, timeout=4)
                headers = {"Content-Type": "application/json"}
                if token:
                    headers["Authorization"] = "Bearer " + token
                if origin:
                    headers["Origin"] = origin
                connection.request("POST" if data is not None else "GET", path,
                                   None if data is None else json.dumps(data), headers)
                response = connection.getresponse()
                content = response.read()
                connection.close()
                assert response.status == code, (path, response.status, code, content[:130])
                if content and response.getheader("Content-Type", "").startswith("application/json"):
                    return json.loads(content)
                return content

            for _ in range(120):
                try:
                    if b"KodaDash" in request("/"):
                        break
                except OSError:
                    time.sleep(.1)
            else:
                raise RuntimeError("No dashboard")
            sample = ["list", "time query gametime"]
            assert rcon.sessions == [sample], rcon.sessions
            owner = json.loads((dash / "config.json").read_text())["token"]
            if prepared:
                assert owner == prepared
            assert b"KodaDash" in request("/?token=" + owner)
            assert json.loads((dash / "config.json").read_text())["port"] == 7867
            assert request("/api/auth", {"token": owner})["ok"]
            assert request("/api/capabilities", token=owner)["mcp"]
            assert request("/api/server", token=owner)["version"] == version
            assert request("/api/mods", token=owner)["loader"] == loader.lower()
            assert request("/api/players", token=owner)["players"][0]["name"] == "Alex"
            assert request("/api/players/playtime", token=owner)["items"][0]["seconds"] == 10
            assert request("/api/schedule", token=owner)["jobs"][0]["type"] == "save"
            assert request("/api/players/heal", {"player": "Steve"}, owner)["ok"]
            assert COMMANDS[-1].startswith("effect Steve" if version == "1.12.2" else "effect give Steve")
            assert request("/api/console/command", {"command": "say hi"}, owner)["output"] == "accepted"
            assert rcon.sessions[2] == ["say hi"], rcon.sessions
            if rcon.test_reconnect:
                deadline = time.monotonic() + 26
                while COMMANDS.count("time query gametime") < 3 and time.monotonic() < deadline:
                    time.sleep(.1)
                assert rcon.sessions[0] == sample * 2, rcon.sessions
                assert len(rcon.sessions) == 4 and rcon.sessions[3] == sample, rcon.sessions
                assert COMMANDS.count("say hi") == 1
                result = request("/api/console/command", {"command": "say lost reply"}, owner, 502)
                assert not result["ok"] and COMMANDS.count("say lost reply") == 1
                print("PASS 3 samples, 2 status connections including forced disconnect, no command replay", flush=True)
            assert "Steve" in request("/api/console/complete?input=tp%20St", token=owner)["suggestions"]
            request("/api/mcp", code=401)
            request("/api/unknown", code=404)
            request("/mcp", {}, code=404)
            assert "fixture-only" not in str(request("/api/settings", token=owner))
            initial = request("/api/mcp", {"enabled": True}, owner)
            secret = initial["token"]
            assert secret and secret != owner and initial["readOnly"]
            request("/mcp", {}, owner, 401)
            request("/mcp?token=" + secret, {}, code=401)
            request("/mcp", token=secret, code=405)
            request("/mcp", {}, secret, 403, "https://invalid.example")
            request("/mcp", {}, secret, 403, "null")
            request("/mcp", {"jsonrpc":"2.0","id":1,"method":"ping"}, secret, 200, "http://127.0.0.1:%d" % port)
            request("/mcp", {"jsonrpc":"2.0","method":"notifications/initialized"}, secret, 202)
            request("/api/mcp", token=secret, code=401)

            def rpc(method, **params):
                return request("/mcp", {"jsonrpc":"2.0", "id":12, "method":method, "params":params},
                               secret, origin="https://host.kodanetwork.eu")["result"]

            def call(name, error=False, **args):
                result = rpc("tools/call", name=name, arguments=args)
                assert result["isError"] == error, (name, result)
                return json.loads(result["content"][0]["text"])

            assert rpc("initialize", protocolVersion="2025-11-25")["protocolVersion"] == "2025-11-25"
            assert "console_command" not in [t["name"] for t in rpc("tools/list")["tools"]]
            assert call("server_context")["server"]["software"] == loader
            assert secret not in str(call("mcp_status"))
            assert "example log" in call("logs_tail")["content"]
            call("console_command", True, command="say denied", confirm=True)
            request("/api/mcp", {"readOnly":False, "allowConsole":True, "allowFileWrite":True, "allowSettings":True}, owner)
            assert "console_command" in [t["name"] for t in rpc("tools/list")["tools"]]
            call("console_command", True, command="/minecraft:stop", confirm=True)
            call("console_command", True, command="execute run stop", confirm=True)
            assert call("console_command", command="say ok", confirm=True)["ok"]
            call("files_write", True, path="test.txt", content="denied")
            call("files_write", path="test.txt", content="saved privately", confirm=True)
            assert call("files_read", path="test.txt")["content"] == "saved privately"
            for data in ("SGVs", "bG8="):
                call("files_chunk_append", path="chunks.part", base64=data, confirm=True)
            call("files_replace_atomic", True, **{"from":"chunks.part","path":"server.properties","confirm":True})
            call("files_replace_atomic", **{"from":"chunks.part","path":"test.txt","confirm":True})
            assert call("files_read", path="test.txt")["content"] == "Hello"
            call("files_write", True, path="mods/test.jar", content="denied", confirm=True)
            call("files_rename", True, path="test.txt", newName="ignored.jar", confirm=True)
            for path in ["../outside", "config/kodadash/mcp.json", "server.properties", ".frpc.toml", ".sys/kodadash-bootstrap.jar"]:
                call("files_read", True, path=path)
            call("settings_update", True, properties={"rcon.password":"other"}, confirm=True)
            assert call("server_setting", key="motd", value="changed", confirm=True)["properties"]["motd"] == "changed"
            assert (dash / "pending-motd").exists()
            assert "saved privately" not in (dash / "mcp-audit.log").read_text()
            next_token = request("/api/mcp", {"regenerate":True}, owner)["token"]
            request("/mcp", {}, secret, 401)
            assert next_token != secret
            assert request("/api/mcp", {"enabled":False}, owner)["token"] == ""
            request("/mcp", {}, next_token, 404)
            print("PASS", loader, version, "loader HTTP core" if adapter else "bootstrap" if embedded else "agent", Path(home).name, flush=True)
        finally:
            proc.stdin.close()
            try:
                proc.wait(timeout=4)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                raise
            rcon.shutdown()


if __name__ == "__main__":
    for dashboard in ASSETS.glob("kodadash*.jar"):
        with zipfile.ZipFile(dashboard) as jar:
            assert not any(".mimosa/" in name for name in jar.namelist()), dashboard
            assert jar.read("COPYING" if dashboard.name == "kodadash.jar" else "LICENSE") == (ASSETS.parents[3] / "LICENSE").read_bytes(), dashboard
            if dashboard.name != "kodadash-bootstrap.jar":
                assert any(n.endswith("McpProtocol.class") for n in jar.namelist()), dashboard
                assert jar.read("webui/app.js") == (ASSETS.parents[3] / "KodaDash/src/main/resources/webui/app.js").read_bytes()
                for notice in ("monaco.txt", "codicons.txt", "cc_by_4.txt"):
                    assert any(n.endswith(notice) for n in jar.namelist()), (dashboard, notice)
    for major, loader, version in [(8,"Forge","1.12.2"), (17,"Forge","1.19.2"), (21,"Fabric","1.21.4"), (25,"Fabric","26.1")]:
        home = os.environ.get("JAVA%d_HOME" % major, "/usr/lib/jvm/java-%d-openjdk" % major)
        if not Path(home, "bin/java").exists():
            raise SystemExit("Set JAVA%d_HOME to a local JDK" % major)
        for embedded in [False, True]:
            run(home, loader, version, embedded)
    for major, loader, version in [(8,"Forge","1.16.5"), (17,"Forge","1.20.1"),
                                   (17,"Fabric","1.20.1"), (21,"NeoForge","1.21.1")]:
        home = os.environ.get("JAVA%d_HOME" % major, "/usr/lib/jvm/java-%d-openjdk" % major)
        run(home, loader, version, False, "kodadash-%s-%s.jar" % (loader.lower(), version))
