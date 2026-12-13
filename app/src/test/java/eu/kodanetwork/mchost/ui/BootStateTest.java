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

import org.junit.Test;
import static org.junit.Assert.*;
import static eu.kodanetwork.mchost.ui.BootState.Check;
import static eu.kodanetwork.mchost.ui.BootState.Status;

public class BootStateTest {
    private BootState allExcept(Check last) {
        BootState state = new BootState();
        for (Check check : Check.values()) {
            if (check != last) state.record(check, true);
        }
        return state;
    }

    @Test public void githubInstallCanFinishStartupWithoutPlayIntegrity() {
        BootState state = new BootState();
        for (Check check : new Check[]{Check.INTERNET, Check.DEVICE, Check.ACCOUNT, Check.CLOUD,
                Check.DATABASE, Check.SERVICE, Check.VPS}) {
            state.record(check, true);
        }
        assertEquals(Status.READY, state.status());
    }

    @Test public void anyLastCheckHoldsTheScreen() {
        for (Check check : Check.values()) {
            BootState state = allExcept(check);
            assertEquals(Status.RUNNING, state.status());
            assertEquals(check, state.current());
            assertEquals(Check.values().length - 1, state.completed());
            state.record(check, true);
            assertEquals(Status.READY, state.status());
        }
    }

    @Test public void offlineWaitsOnlyForLocalChecks() {
        BootState state = new BootState();
        state.record(Check.INTERNET, false);
        assertTrue(state.offline());
        assertEquals(Status.RUNNING, state.status());
        assertFalse(state.waiting(Check.ACCOUNT));
        assertFalse(state.waiting(Check.CLOUD));
        assertFalse(state.waiting(Check.VPS));
        state.record(Check.SERVICE, true);
        state.record(Check.DATABASE, true);
        assertEquals(Status.RUNNING, state.status());
        state.record(Check.DEVICE, true);
        assertEquals(Status.READY, state.status());
        assertEquals(state.total(), state.completed());
    }

    @Test public void losingInternetDoesNotSkipLocalRequirements() {
        for (Check last : new Check[]{Check.DEVICE, Check.SERVICE}) {
            BootState state = allExcept(last);
            state.goOffline();
            assertEquals(Status.RUNNING, state.status());
            state.record(last, false);
            assertEquals(Status.RETRY, state.status());
        }
    }

    @Test public void offlineLocalDatabaseFailureStillWarns() {
        BootState state = allExcept(Check.DATABASE);
        state.goOffline();
        state.record(Check.DATABASE, false);
        assertEquals(Status.WARNING, state.status());
    }

    @Test public void networkLossDefersPendingOrFailedRemoteChecksOnly() {
        BootState state = new BootState();
        state.record(Check.INTERNET, true);
        state.record(Check.DEVICE, true);
        state.record(Check.SERVICE, true);
        state.record(Check.DATABASE, true);
        state.record(Check.ACCOUNT, false);
        state.goOffline();
        state.record(Check.CLOUD, false);
        assertEquals(Status.READY, state.status());
        assertTrue(state.offline());
        assertFalse(state.failed(Check.ACCOUNT));
    }

    @Test public void requiredFailuresCannotBeAcknowledgedAsSuccess() {
        for (Check check : new Check[]{Check.DEVICE, Check.ACCOUNT, Check.CLOUD, Check.SERVICE}) {
            BootState state = allExcept(check);
            state.record(check, false);
            assertEquals(Status.RETRY, state.status());
        }
    }

    @Test public void deadlineIsNotAValidVerdict() {
        for (Check last : Check.values()) {
            BootState state = allExcept(last);
            state.timeout();
            assertEquals(Status.RETRY, state.status());
            assertEquals(Check.values().length - 1, state.completed());
            state.record(last, true);
            assertEquals(Status.RETRY, state.status());
        }
    }

    @Test public void missingTelemetryIsReported() {
        BootState state = allExcept(Check.VPS);
        state.record(Check.VPS, false);
        assertEquals(Status.WARNING, state.status());
        assertTrue(state.failed(Check.VPS));
    }
}
