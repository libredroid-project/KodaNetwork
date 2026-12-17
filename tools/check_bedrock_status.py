#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Test Geyser's server-list response with the app config and a loopback Java status stub.

Usage: python3 tools/check_bedrock_status.py /path/to/Geyser-Standalone.jar
Use the official 2.12.2 build 1342 and a Java 25 runtime (JAVA_BIN or PATH).
Geyser contacts upstream services during startup. This check uses no account,
server directory or public listener. It cannot test authentication, UDP or Android.
"""
import hashlib
import http.client
import json
import os
from pathlib import Path
import socket
import socketserver
import subprocess
import sys
import tempfile
import threading
import time

HOST = "127.0.0.1"
SHA256 = "cb02b285a05c7eed00f90a7724a166b6e5965c48bfd9d1774b68b214fab6c5a5"
CONFIG = Path(__file__).resolve().parents[1] / "app/src/main/assets/geyser_config.yml"
EXPECTED = {"name": "Koda local test", "version": "26.71", "protocol": 2259,
            "players": 2, "maxPlayers": 24, "transportLayer": 2}


def varint(value):
    if value < 128:
        return bytes([value])
    return bytes([128 | (value & 127)]) + varint(value >> 7)


class Status(socketserver.StreamRequestHandler):
    timeout = 3

    def read_packet(self):
        size = 0
        for offset in range(0, 35, 7):
            byte = self.rfile.read(1)
            if not byte:
                return b""
            size |= (byte[0] & 127) << offset
            if byte[0] < 128:
                return self.rfile.read(size) if size <= 4096 else b""
        return b""

    def handle(self):
        try:
            if not self.read_packet() or self.read_packet() != b"\0":
                return
            status = json.dumps({
                "version": {"name": "26.3", "protocol": 777},
                "players": {"max": 24, "online": 2},
                "description": {"text": "Koda local test"},
            }).encode()
            reply = b"\0" + varint(len(status)) + status
            self.wfile.write(varint(len(reply)) + reply)
            ping = self.read_packet()
            if len(ping) == 9 and ping[0] == 1:
                self.wfile.write(varint(len(ping)) + ping)
        except OSError:
            pass


def check(process, port):
    deadline = time.monotonic() + 40
    while time.monotonic() < deadline and process.poll() is None:
        time.sleep(0.5)
        conn = http.client.HTTPConnection(HOST, port, timeout=1)
        try:
            conn.request("GET", "/v1/join")
            response = conn.getresponse()
            if response.status == 200:
                data = json.loads(response.read(65536))
                if all(data.get(k) == v for k, v in EXPECTED.items()):
                    print("Geyser signaling HTTP 200", EXPECTED)
                    return
        except (OSError, http.client.HTTPException):
            pass
        finally:
            conn.close()
    raise SystemExit("No matching status response. Check the Java version and network availability.")


def main(jar):
    with jar.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != SHA256:
            raise SystemExit("Expected the official Geyser standalone build 1342")
    with socketserver.ThreadingTCPServer((HOST, 0), Status) as backend, tempfile.TemporaryDirectory() as work:
        threading.Thread(target=backend.serve_forever, daemon=True).start()
        with socket.socket() as test:
            test.bind((HOST, 0))
            port = test.getsockname()[1]
        cfg = CONFIG.read_text().replace("{GEYSER_PORT}", str(port))
        cfg = cfg.replace("{BEDROCK_ADVERTISE}", f"{HOST}:{port}")
        cfg = cfg.replace("{SERVER_PORT}", str(backend.server_address[1]))
        cfg = cfg.replace("address: 0.0.0.0", "address: 127.0.0.1").replace("stun-discovery: true", "stun-discovery: false")
        if cfg.count("  address: 127.0.0.1") != 2 or "address: 0.0.0.0" in cfg:
            raise SystemExit("Expected both listeners to be local")
        (Path(work) / "config.yml").write_text(cfg)
        (Path(work) / "key.pem").write_bytes(os.urandom(16))
        args = [os.getenv("JAVA_BIN", "java"), "-Xmx512M", "-Djava.awt.headless=true",
                "-DgeyserTransport=nethernet", "-jar", str(jar.resolve()), "nogui"]
        with subprocess.Popen(args, cwd=work, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,
                              stderr=subprocess.STDOUT) as process:
            try:
                check(process, port)
            finally:
                backend.shutdown()
                try:
                    process.communicate(b"geyser stop\n", timeout=5)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(Path(sys.argv[1]))
