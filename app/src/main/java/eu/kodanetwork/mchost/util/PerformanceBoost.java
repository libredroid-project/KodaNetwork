/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.util;

import android.os.Process;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.HashMap;
import java.util.Map;

/** Best effort only. Preserve Android's cpusets, frequency and temperature controls. */
public final class PerformanceBoost {
    private static final String TAG = "PerformanceBoost";
    private final Map<Integer, Saved> saved = new HashMap<>();

    private static final class Saved {
        final File task;
        final String identity;
        final int priority;
        Saved(File task, String identity, int priority) {
            this.task = task;
            this.identity = identity;
            this.priority = priority;
        }
    }

    private static String read(File file) {
        try (BufferedReader in = new BufferedReader(new FileReader(file))) {
            String line = in.readLine();
            return line == null ? "" : line;
        } catch (Exception denied) { return ""; }
    }

    // Include Linux start time to avoid restoring an unrelated thread after TID reuse.
    private static String identity(File task) {
        String stat = read(new File(task, "stat"));
        int end = stat.lastIndexOf(')');
        if (end < 0) return "";
        String[] fields = stat.substring(end + 1).trim().split("\\s+");
        return fields.length > 19 ? fields[19] : "";
    }

    private static boolean raise(int tid, int old, boolean tick) {
        int[] priorities = tick ? new int[] {Process.THREAD_PRIORITY_DISPLAY,
                Process.THREAD_PRIORITY_FOREGROUND, -1} : new int[] {Process.THREAD_PRIORITY_FOREGROUND, -1};
        for (int target : priorities) {
            if (old <= target) continue;
            try {
                Process.setThreadPriority(tid, target);
                if (Process.getThreadPriority(tid) < old) return true;
            } catch (RuntimeException refused) { /* try the next permitted level */ }
        }
        return false;
    }

    public static void boostCurrentThread() {
        try {
            int tid = Process.myTid();
            raise(tid, Process.getThreadPriority(tid), false);
        } catch (RuntimeException denied) {
            Log.d(TAG, "Launcher priority unavailable");
        }
    }

    public synchronized void apply(int pid) {
        saved.values().removeIf(entry -> !entry.identity.equals(identity(entry.task)));
        visit(pid, 0);
    }

    private void visit(int pid, int depth) {
        if (pid <= 0 || depth > 4) return;
        File root = new File("/proc/" + pid + "/task");
        File[] tasks = root.listFiles();
        if (tasks == null) return;
        for (File task : tasks) {
            try {
                int tid = Integer.parseInt(task.getName());
                if (saved.containsKey(tid)) continue;
                String name = read(new File(task, "comm"));
                boolean tick = name.equals("Server thread") || name.startsWith("Region Schedule");
                if (!tick && !name.startsWith("Worker-Main") && !name.startsWith("Chunk I/O")
                        && !name.startsWith("Chunk worker") && !name.startsWith("ForkJoinPool-")) continue;
                String identity = identity(task);
                if (identity.isEmpty()) continue;
                int old = Process.getThreadPriority(tid);
                if (raise(tid, old, tick)) {
                    saved.put(tid, new Saved(task, identity, old));
                    if (tick) Log.i(TAG, "Server thread priority " + Process.getThreadPriority(tid));
                }
            } catch (RuntimeException vanished) { /* a worker may have finished */ }
        }
        // Native launchers use a shell pipeline. Follow only descendants of our own
        // Process, never an arbitrary number from an imported server.pid file.
        String children = read(new File(root, pid + "/children"));
        if (!children.isEmpty()) {
            for (String child : children.trim().split("\\s+")) {
                try { visit(Integer.parseInt(child), depth + 1); }
                catch (NumberFormatException ignored) {}
            }
        }
    }

    public synchronized void restore() {
        for (Map.Entry<Integer,Saved> entry : saved.entrySet()) {
            Saved value = entry.getValue();
            if (!value.identity.equals(identity(value.task))) continue;
            try { Process.setThreadPriority(entry.getKey(), value.priority); }
            catch (RuntimeException ignored) {}
        }
        saved.clear();
    }
}
