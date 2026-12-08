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
package de.kodahosting.kodadash.fabric;

import de.kodahosting.kodadash.core.KodaDashHttpServer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Fabric entry point, the dashboard follows the server lifecycle. */
public final class KodaDashFabric implements ModInitializer {
    private KodaDashHttpServer dashboard;
    private ScheduledExecutorService statsTimer;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::stop);
    }

    private void start(MinecraftServer server) {
        FabricBridge bridge = new FabricBridge(server);
        dashboard = new KodaDashHttpServer(bridge);
        dashboard.start();

        statsTimer = Executors.newSingleThreadScheduledExecutor();
        statsTimer.scheduleAtFixedRate(bridge::writeStats, 10, 10, TimeUnit.SECONDS);
    }

    private void stop(MinecraftServer server) {
        if (statsTimer != null) {
            statsTimer.shutdownNow();
            statsTimer = null;
        }
        if (dashboard != null) {
            dashboard.stop();
            dashboard = null;
        }
    }
}
