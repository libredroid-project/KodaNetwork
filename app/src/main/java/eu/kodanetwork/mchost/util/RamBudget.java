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

import android.app.ActivityManager;
import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;

/**
 * one place that decides how much RAM the phone can give to a server.
 *
 * Every RAM picker (create, import, server settings) and the start check use the same
 * numbers, so a 16 GB phone offers up to its real ceiling instead of a hardcoded 8 GB
 * while still keeping enough room for Android itself.
 */
public final class RamBudget {

    private static final int[] PRESETS_MB = {
            256, 512, 768, 1024, 1536, 2048, 3072, 4096, 5120, 6144, 8192,
            10240, 12288, 14336, 16384, 20480, 24576, 32768
    };

    private RamBudget() {
    }

    public static long totalMb(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 4096L;
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return Math.max(512L, info.totalMem / 1048576L);
        } catch (Throwable ignored) {
            return 4096L;
        }
    }

    public static long availMb(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0L;
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return Math.max(0L, info.availMem / 1048576L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /** RAM that other running servers already hold. */
    public static long runningMb(Context context, String excludeId) {
        long sum = 0L;
        try {
            for (ServerInstance s : ServerRepo.get(context).all()) {
                if (excludeId != null && excludeId.equals(s.getId())) continue;
                if (occupiesDevice(s)) {
                    sum += s.getRamMB();
                }
            }
        } catch (Throwable ignored) {
        }
        return sum;
    }

    /**
     * what Android keeps for itself. Ultra Performance leaves it less headroom because
     * it is explicitly meant to own the device.
     */
    public static long reserveMb(long totalMb, boolean ultra) {
        if (ultra) return Math.max(1024L, Math.round(totalMb * 0.10));
        return Math.max(1024L, Math.round(totalMb * 0.12));
    }

    /** the absolute ceiling for one server, ignoring other running servers. */
    public static long absoluteMaxMb(Context context, boolean ultra) {
        long total = totalMb(context);
        long threshold = 0;
        if (ultra) {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(info);
                threshold = info.threshold / 1048576L;
            }
        }
        return ceilingMb(total, threshold, ultra);
    }

    static long ceilingMb(long total, long threshold, boolean ultra) {
        // Leave Android's low-memory threshold plus room for native JVM, network and thread stacks.
        long reserve = Math.max(reserveMb(total, ultra), threshold + 512L);
        return Math.max(256L, roundDown(total - reserve, 512L));
    }

    public static void refreshHeap(Context context, ServerInstance server) {
        server.setUltraHeapMb(server.isUltraPerformance() ? (int) absoluteMaxMb(context, true) : 0);
    }

    public static String heapArgs(ServerInstance server) {
        int max = server.getRamMB();
        int initial = server.isUltraPerformance() ? Math.min(2048, max) : max;
        return "-Xmx" + max + "M -Xms" + initial + "M";
    }

    public static boolean occupiesDevice(ServerInstance server) {
        switch (server.state) {
            case ONLINE: case STARTING: case INSTALLING: case SETTING_UP: case STOPPING: case RESTARTING:
                return true;
            default: return false;
        }
    }

    /** the highest value this server can pick right now. */
    public static long maxSelectableMb(Context context, String excludeId, boolean ultra) {
        if (ultra) return absoluteMaxMb(context, true);
        long total = totalMb(context);
        long budget = total - reserveMb(total, false) - runningMb(context, excludeId);
        return Math.max(256L, roundDown(budget, 512L));
    }

    /**
     * the slider/wheel stops: friendly presets up to the device ceiling, the ceiling
     * itself, and the current value even when it is above the ceiling so nothing jumps.
     */
    public static List<Integer> stepsMb(Context context, String excludeId, int currentMb, boolean ultra) {
        long ceiling = maxSelectableMb(context, excludeId, ultra);
        TreeSet<Integer> values = new TreeSet<>();
        for (int preset : PRESETS_MB) {
            if (preset <= ceiling) values.add(preset);
        }
        values.add((int) ceiling);
        if (currentMb > 0 && currentMb <= ceiling) values.add(currentMb);
        if (currentMb > ceiling) values.add(currentMb);
        return new ArrayList<>(values);
    }

    public static int percent(Context context, int mb) {
        long total = totalMb(context);
        if (total <= 0) return 0;
        return (int) Math.round(mb * 100.0 / total);
    }

    /** 0 fine, 1 high (60%+), 2 critical (80%+ or above what fits right now). */
    public static int level(Context context, int mb, String excludeId, boolean ultra) {
        long total = totalMb(context);
        if (mb > maxSelectableMb(context, excludeId, ultra)) return 2;
        if (mb * 100L >= total * 80) return 2;
        if (mb * 100L >= total * 60) return 1;
        return 0;
    }

    /** "512 MB", "1.5 GB", "12 GB" instead of a bare number. */
    public static String format(int mb) {
        if (mb < 1024) return mb + " MB";
        if (mb % 1024 == 0) return (mb / 1024) + " GB";
        return String.format(Locale.US, "%.1f GB", mb / 1024f);
    }

    public static String formatLong(long mb) {
        return format((int) mb);
    }

    private static long roundDown(long value, long step) {
        return (value / step) * step;
    }
}
