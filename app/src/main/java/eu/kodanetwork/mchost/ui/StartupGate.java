/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.KodaSheet;

import static eu.kodanetwork.mchost.ui.BootState.Check;
import static eu.kodanetwork.mchost.ui.BootState.Status;

/** One overlay per cold launch. All check results are serialized on the main thread. */
final class StartupGate {
    private static final long DEADLINE_MS = 18_000;
    private final Activity host;
    private final ViewGroup parent;
    private final View home;
    private final int oldAccessibility;
    private final BootView overlay;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Consumer<Attempt> startWork;
    private final BooleanSupplier connected;
    private final Runnable ready;
    private Attempt current;
    private KodaSheet notice;
    private boolean resumed, closing, disposed;

    boolean offline() { return current != null && current.state.offline(); }

    void connectivityChanged() {
        if (resumed && current != null && current.active()) update();
    }

    StartupGate(Activity host, BooleanSupplier connected, Consumer<Attempt> startWork, Runnable ready) {
        this.host = host;
        this.connected = connected;
        this.startWork = startWork;
        this.ready = ready;
        parent = host.findViewById(android.R.id.content);
        home = parent.getChildAt(0);
        oldAccessibility = home.getImportantForAccessibility();
        home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        overlay = new BootView(host, App.getPrefs(host).getBoolean("animations_enabled", true));
        overlay.setElevation(100 * host.getResources().getDisplayMetrics().density);
        parent.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.requestFocus();
    }

    /** Passing an attempt to a worker prevents a late result from satisfying a retry. */
    final class Attempt {
        final BootState state = new BootState();
        final Runnable deadline = () -> {
            if (!active()) return;
            state.timeout();
            update();
        };

        boolean active() {
            return current == this && !disposed && !closing && !host.isFinishing() && !host.isDestroyed();
        }

        void report(Check check, boolean passed) {
            ui.post(() -> {
                if (!active() || !state.waiting(check)) return;
                state.record(check, passed);
                update();
            });
        }
    }

    void resume() {
        resumed = true;
        if (closing || disposed) return;
        if (current == null) {
            begin(connected.getAsBoolean());
        } else {
            update();
        }
    }

    void pause() {
        resumed = false;
        overlay.running(false);
    }

    void serviceConnected() {
        if (current != null) current.report(Check.SERVICE, true);
    }

    private void begin(boolean online) {
        if (disposed || closing) return;
        dismissNotice();
        if (current != null) ui.removeCallbacks(current.deadline);
        current = new Attempt();
        current.state.record(Check.INTERNET, online);
        ui.postDelayed(current.deadline, DEADLINE_MS);
        startWork.accept(current);
        update();
    }

    private void update() {
        if (!current.active()) return;
        BootState state = current.state;
        if (!resumed) return;
        boolean online = connected.getAsBoolean();
        if (state.offline() && online) {
            begin(true);
            return;
        }
        if (!state.offline() && !online) {
            dismissNotice();
            state.goOffline();
        }
        Status status = state.status();
        if (status != Status.RUNNING) ui.removeCallbacks(current.deadline);
        if (notice != null) return;
        if (status == Status.RUNNING) {
            overlay.setProgress(label(state.current()), state.completed(), state.total());
            overlay.running(true);
            return;
        }
        if (status == Status.READY) {
            reveal();
            return;
        }
        overlay.running(false);
        overlay.setProgress(R.string.startup_waiting, state.completed(), state.total());
        notice = KodaSheet.create(host, host.getString(R.string.startup_unavailable)).lockSheet();
        for (Check check : Check.values()) {
            if (state.failed(check)) notice.text(host.getString(problem(check)), 0xFFE0DEDB);
        }
        if (status == Status.WARNING) {
            notice.secondary(host.getString(R.string.startup_continue), v -> reveal());
        }
        notice.primary(host.getString(R.string.devices_retry), v -> begin(connected.getAsBoolean()));
        notice.sheet.setCanceledOnTouchOutside(false);
        notice.sheet.setOnCancelListener(d -> host.finish());
        notice.show();
    }

    private void reveal() {
        if (closing || disposed) return;
        closing = true;
        dismissNotice();
        overlay.reveal(() -> {
            if (disposed || host.isDestroyed() || host.isFinishing()) return;
            dispose();
            ready.run();
        });
    }

    private void dismissNotice() {
        if (notice != null) {
            notice.sheet.dismiss();
            notice = null;
        }
    }

    void dispose() {
        disposed = true;
        ui.removeCallbacksAndMessages(null);
        dismissNotice();
        parent.removeView(overlay);
        home.setImportantForAccessibility(oldAccessibility);
    }

    static int label(Check check) {
        return switch (check) {
            case INTERNET -> R.string.startup_internet;
            case DEVICE -> R.string.startup_security;
            case ACCOUNT -> R.string.startup_account;
            case CLOUD -> R.string.startup_cloud;
            case DATABASE -> R.string.startup_database;
            case SERVICE -> R.string.startup_service;
            case VPS -> R.string.startup_vps;
        };
    }

    static int problem(Check check) {
        return switch (check) {
            case INTERNET -> R.string.startup_offline_help;
            case DEVICE -> R.string.startup_security_help;
            case ACCOUNT -> R.string.startup_account_help;
            case CLOUD -> R.string.startup_cloud_help;
            case DATABASE -> R.string.startup_database_help;
            case SERVICE -> R.string.startup_service_help;
            case VPS -> R.string.startup_vps_help;
        };
    }
}
