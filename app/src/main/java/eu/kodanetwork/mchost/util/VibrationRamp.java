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

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Haptic ramps for the Ultra hold button and its explosion:
 * - while holding, pulses get faster and stronger with the fill progress
 * - on completion, an extremely fast stream of strong pulses runs alongside the tunnel
 *   animation until it finishes.
 */
public final class VibrationRamp {

    private VibrationRamp() {
    }

    public static boolean enabled(Context context) {
        try {
            return eu.kodanetwork.mchost.App.getPrefs(context).getBoolean("haptics_enabled", true);
        } catch (Exception e) {
            return true;
        }
    }

    public static Vibrator vibrator(Context context) {
        if (context == null) return null;
        try {
            Vibrator v = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) v = vm.getDefaultVibrator();
            }
            if (v == null) {
                v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (v != null && v.hasVibrator()) return v;
        } catch (Exception ignored) {
        }
        return null;
    }

    public static void pulse(Context context, int durationMs, int amplitude) {
        if (!enabled(context)) return;
        try {
            Vibrator v = vibrator(context);
            if (v == null) return;
            int amp = Math.max(1, Math.min(255, amplitude));
            int dur = Math.max(1, durationMs);
            v.vibrate(VibrationEffect.createOneShot(dur, amp));
        } catch (Exception ignored) {
        }
    }

    public static void cancel(Context context) {
        try {
            Vibrator v = vibrator(context);
            if (v != null) v.cancel();
        } catch (Exception ignored) {
        }
    }

    public interface Progress {
        float progress();
    }

    /** accelerating pulses while the hold button fills up. */
    public static final class Hold {
        private final Context context;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private boolean running;
        private Progress progress;

        public Hold(Context context) {
            this.context = context.getApplicationContext();
        }

        public void start(Progress progress) {
            stop();
            this.progress = progress;
            if (!enabled(context)) return;
            running = true;
            handler.postDelayed(tick, 60);
        }

        public void stop() {
            running = false;
            handler.removeCallbacks(tick);
            cancel(context);
        }

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                if (!enabled(context)) {
                    stop();
                    return;
                }
                float p = progress == null ? 0f : Math.max(0f, Math.min(1f, progress.progress()));
                int interval = Math.round(150f - 122f * p); // 150ms -> 28ms as the button fills
                int duration = Math.max(8, Math.min(24, Math.round(interval * 0.55f)));
                int amplitude = Math.round(90f + 165f * p);
                pulse(context, duration, amplitude);
                handler.postDelayed(this, Math.max(24, interval));
            }
        };
    }

    /** extremely fast heavy pulses for the full-screen explosion. */
    public static final class Explosion {
        private final Context context;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private boolean running;
        private long endAt;

        public Explosion(Context context) {
            this.context = context.getApplicationContext();
        }

        public void start(long durationMs) {
            stop();
            if (!enabled(context)) return;
            endAt = SystemClock.uptimeMillis() + Math.max(100L, durationMs);
            running = true;
            cancel(context);
            loop.run();
        }

        public void stop() {
            running = false;
            handler.removeCallbacks(loop);
            cancel(context);
        }

        private final Runnable loop = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                if (SystemClock.uptimeMillis() >= endAt) {
                    stop();
                    return;
                }
                if (!enabled(context)) {
                    stop();
                    return;
                }
                pulse(context, 13, 255);
                handler.postDelayed(this, 17);
            }
        };
    }
}
