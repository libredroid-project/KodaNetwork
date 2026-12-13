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

import java.util.EnumSet;

/** A single cold-start attempt. Only the UI thread advances this state. */
final class BootState {
    enum Check { INTERNET, DEVICE, ACCOUNT, CLOUD, DATABASE, SERVICE, VPS }
    enum Status { RUNNING, RETRY, WARNING, READY }

    private static final EnumSet<Check> REMOTE = EnumSet.of(Check.INTERNET, Check.ACCOUNT, Check.CLOUD, Check.VPS);
    private final EnumSet<Check> pending = EnumSet.allOf(Check.class);
    private final EnumSet<Check> failed = EnumSet.noneOf(Check.class);
    private final EnumSet<Check> timedOut = EnumSet.noneOf(Check.class);
    private boolean offline;

    boolean offline() { return offline; }

    void goOffline() {
        offline = true;
        // Remote checks are deferred, never counted as a positive access verdict.
        pending.removeAll(REMOTE);
        failed.removeAll(REMOTE);
        timedOut.removeAll(REMOTE);
    }

    void record(Check check, boolean success) {
        if (check == Check.INTERNET && !success) goOffline();
        else if (pending.remove(check) && !success) failed.add(check);
    }

    void timeout() {
        if (pending.isEmpty()) return;
        timedOut.addAll(pending);
        failed.addAll(pending);
        pending.clear();
    }

    Status status() {
        if (!timedOut.isEmpty()) return Status.RETRY;
        if (!pending.isEmpty()) return Status.RUNNING;
        if (failed.isEmpty()) return Status.READY;
        // A missing optional service cannot stand in for an account or security verdict.
        for (Check check : failed) {
            if (check != Check.VPS && check != Check.DATABASE) return Status.RETRY;
        }
        return Status.WARNING;
    }

    Check current() { return pending.isEmpty() ? null : pending.iterator().next(); }
    int total() { return Check.values().length - (offline ? REMOTE.size() : 0); }
    int completed() { return total() - pending.size() - timedOut.size(); }
    boolean failed(Check check) { return failed.contains(check); }
    boolean waiting(Check check) { return pending.contains(check); }
}
