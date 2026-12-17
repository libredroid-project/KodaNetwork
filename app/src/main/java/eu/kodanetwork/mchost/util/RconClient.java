/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.util;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Local RCON for the app console and the portable dashboard's status sampler. */
public final class RconClient {

    private static final int TYPE_AUTH = 3;
    private static final int TYPE_COMMAND = 2;

    private RconClient() {}

    /**
     * authenticates and runs one console command.
     *
     * @return true when the server accepted the command
     */
    public static boolean runCommand(String host, int port, String password, String command) {
        return runCommandForOutput(host, port, password, command) != null;
    }

    /**
     * authenticates, runs one command and returns the text the server sent back
     * (empty string when the command produced no output).
     *
     * @return null when the server could not be reached or rejected the password
     */
    public static String runCommandForOutput(String host, int port, String password, String command) {
        if (port <= 0) return null;
        // A user command may have side effects. Keep it isolated and never retry it.
        try (Session session = connect(host, port, password)) {
            return session.execute(command);
        } catch (Exception e) {
            return null;
        }
    }

    /** Opens and authenticates a session for one owner. No commands are replayed. */
    public static Session connect(String host, int port, String password) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 2000);
            socket.setSoTimeout(3000);
            return new Session(socket, password);
        } catch (IOException | RuntimeException e) {
            try { socket.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /** Single-threaded. Discard the session after any protocol or I/O error. */
    public static final class Session implements Closeable {
        private final Socket socket;
        private final OutputStream out;
        private final InputStream in;
        private int sequence = 1;

        private Session(Socket socket, String password) throws IOException {
            this.socket = socket;
            out = socket.getOutputStream();
            in = socket.getInputStream();
            send(out, sequence, TYPE_AUTH, password == null ? "" : password);
            Packet auth = read(in);
            if (auth == null || auth.id != sequence || auth.type != 2)
                throw new IOException("RCON authentication failed");
        }

        public String execute(String command) throws IOException {
            send(out, ++sequence, TYPE_COMMAND, command == null ? "" : command);
            Packet response = read(in);
            if (response == null || response.id != sequence || response.type != 0)
                throw new IOException("Invalid RCON response");
            return response.body;
        }

        @Override public void close() {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private static void send(OutputStream out, int id, int type, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        int length = 4 + 4 + payload.length + 2;
        ByteBuffer buf = ByteBuffer.allocate(4 + length).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(length);
        buf.putInt(id);
        buf.putInt(type);
        buf.put(payload);
        buf.put((byte) 0).put((byte) 0);
        out.write(buf.array());
        out.flush();
    }

    private static final class Packet {
        int id;
        int type;
        String body;
    }

    private static Packet read(InputStream in) throws IOException {
        byte[] sizeBytes = readFully(in, 4);
        if (sizeBytes == null) return null;
        int length = ByteBuffer.wrap(sizeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (length < 10 || length > 4 * 1024 * 1024) return null;
        byte[] data = readFully(in, length);
        if (data == null) return null;
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.id = buf.getInt();
        p.type = buf.getInt();
        int bodyLen = Math.max(0, length - 10);
        if (bodyLen > 0) {
            byte[] body = new byte[bodyLen];
            buf.get(body);
            p.body = new String(body, StandardCharsets.UTF_8);
        } else {
            p.body = "";
        }
        return p;
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] out = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(out, offset, length - offset);
            if (read < 0) return null;
            offset += read;
        }
        return out;
    }
}
