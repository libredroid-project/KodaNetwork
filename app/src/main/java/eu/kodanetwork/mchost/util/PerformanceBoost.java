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

import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Best-effort CPU boost for Ultra Performance Mode.
 *
 * Android does not let a normal app give another process a higher nice value, so the
 * boost is built from what actually works without root:
 *  - pin the server threads to the fast cores when the phone has little cores too,
 *  - raise the priority of the JVM main thread (inherited by Minecraft's server thread).
 * Everything fails soft: a refused call just leaves the default scheduler behaviour.
 */
public final class PerformanceBoost {

    private static final String TAG = "PerformanceBoost";
    /** only hex bitmasks with a positive pid ever reach the native affinity call. */
    private static final Pattern HEX_MASK = Pattern.compile("[0-9a-f]{1,16}");

    private static native int nativeSetAffinity(int pid, long mask);

    static {
        try {
            System.loadLibrary("embeddedjvm");
        } catch (Throwable ignored) {
        }
    }

    private PerformanceBoost() {
    }

    /**
     * Hex affinity mask containing only the big/performance cores, or null when the
     * phone is homogeneous or the topology cannot be read (nothing to narrow).
     */
    public static String fastCoreMask() {
        int cores = Runtime.getRuntime().availableProcessors();
        if (cores <= 1) return null;
        List<Long> capacities = new ArrayList<>();
        try {
            for (int i = 0; i < cores; i++) {
                long capacity = readLong("/sys/devices/system/cpu/cpu" + i + "/cpu_capacity");
                if (capacity <= 0) {
                    capacity = readLong("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
                }
                if (capacity <= 0) return null;
                capacities.add(capacity);
            }
        } catch (Throwable ignored) {
            return null;
        }
        long max = 0;
        long min = Long.MAX_VALUE;
        for (long c : capacities) {
            if (c > max) max = c;
            if (c < min) min = c;
        }
        if (max <= 0 || max == min) return null;
        // with only a small gap between tiers (e.g. 4608 vs 3628 MHz) every core is still
        // a fast core, narrowing would just reduce parallel GC and chunk generation
        long threshold = Math.round(max * 0.60);
        long mask = 0;
        int kept = 0;
        for (int i = 0; i < capacities.size(); i++) {
            if (capacities.get(i) >= threshold) {
                mask |= (1L << i);
                kept++;
            }
        }
        if (kept == 0 || kept == cores) return null;
        return Long.toHexString(mask);
    }

    public static String allCoreMask() {
        int cores = Runtime.getRuntime().availableProcessors();
        if (cores <= 0) return null;
        long mask = cores >= 63 ? -1L : ((1L << cores) - 1L);
        return Long.toHexString(mask);
    }

    /** true when the affinity actually changed to a subset of cores. */
    public static boolean pinToFastCores(int pid) {
        if (pid <= 0) return false;
        String mask = fastCoreMask();
        if (mask == null) return false;
        return setAffinity(pid, mask);
    }

    public static boolean restoreAllCores(int pid) {
        if (pid <= 0) return false;
        String mask = allCoreMask();
        if (mask == null) return false;
        return setAffinity(pid, mask);
    }

    private static boolean setAffinity(int pid, String mask) {
        if (pid <= 0 || mask == null || !HEX_MASK.matcher(mask).matches()) return false;
        try {
            long bits = Long.parseLong(mask, 16);
            return nativeSetAffinity(pid, bits) == 0;
        } catch (Throwable error) {
            Log.d(TAG, "setAffinity failed: " + error.getMessage());
            return false;
        }
    }

    /**
     * Called inside the process that runs the JVM. Raises the priority of the calling
     * thread as far as Android allows; the JVM creates Minecraft's server thread from it.
     */
    public static void boostCurrentThread() {
        int[] priorities = {
                android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY,
                android.os.Process.THREAD_PRIORITY_DISPLAY,
                android.os.Process.THREAD_PRIORITY_FOREGROUND
        };
        for (int priority : priorities) {
            try {
                android.os.Process.setThreadPriority(priority);
                Log.i(TAG, "thread priority set to " + priority);
                return;
            } catch (Throwable ignored) {
            }
        }
        Log.d(TAG, "raising thread priority was refused by the system");
    }

    private static long readLong(String path) {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            String line = reader.readLine();
            if (line == null) return 0L;
            line = line.trim();
            return line.isEmpty() ? 0L : Long.parseLong(line);
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}
