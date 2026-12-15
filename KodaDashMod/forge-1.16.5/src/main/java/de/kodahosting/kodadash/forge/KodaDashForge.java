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
package de.kodahosting.kodadash.forge;

import de.kodahosting.kodadash.core.KodaDashHttpServer;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.event.server.FMLServerStartedEvent;
import net.minecraftforge.fml.event.server.FMLServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Forge entry point. The dashboard follows the server lifecycle: it starts after the
 * server is ready and stops before the process goes down.
 */
@Mod(KodaDashForge.MODID)
public final class KodaDashForge {
    public static final String MODID = "kodadash";

    private KodaDashHttpServer dashboard;
    private ScheduledExecutorService statsTimer;

    public KodaDashForge() {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onServerStarted(FMLServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ForgeBridge bridge = new ForgeBridge(server);
        dashboard = new KodaDashHttpServer(bridge);
        dashboard.start();

        statsTimer = Executors.newSingleThreadScheduledExecutor();
        statsTimer.scheduleAtFixedRate(() -> bridge.writeStats(), 10, 10, TimeUnit.SECONDS);
    }

    @SubscribeEvent
    public void onServerStopping(FMLServerStoppingEvent event) {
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
