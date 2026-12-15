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
package eu.kodanetwork.mchost.security;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import java.util.List;

import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.ui.PraetorWarningActivity;
import eu.kodanetwork.mchost.R;

public class PraetorSystem {

    /**
     * looks for a working internet connection.
     * without one we open the PRAETOR warning and return false.
     */
    public static boolean checkNetwork(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
        boolean isConnected = activeNetwork != null && activeNetwork.isConnectedOrConnecting();

        if (!isConnected) {
            triggerWarning(context, 
                "No Internet Connection.\nCritical network operations are blocked to prevent data corruption.", 
                "RETRY CONNECTION");
            return false;
        }
        return true;
    }

    /**
     * looks for another server that is online or starting.
     * setting up a second one now pushes the running one into an OOM kill.
     */
    public static boolean checkConcurrentServer(Context context) {
        List<ServerInstance> servers = ServerRepo.get(context).all();
        boolean isAnyRunning = false;
        for (ServerInstance server : servers) {
            if (server.state == ServerInstance.State.ONLINE || server.state == ServerInstance.State.STARTING) {
                isAnyRunning = true;
                break;
            }
        }

        if (isAnyRunning) {
            triggerWarning(context, 
                "Simultaneous server setup blocked.\nAnother server is currently running. Setting up a new server now would cause a memory overload and forcefully crash the active server.", 
                "UNDERSTOOD");
            return false;
        }
        return true;
    }

    /**
     * does the target server still fit next to whatever is already running.
     * the ceiling comes from RamBudget (device total minus the Android reserve), the
     * same numbers every RAM picker uses. Ultra Performance Mode owns the phone, so
     * no other server may run next to it and it may not start while others run.
     */
    public static boolean checkRamForStart(Context context, ServerInstance targetServer) {
        long totalSystemRamMB = eu.kodanetwork.mchost.util.RamBudget.totalMb(context);
        long runningServersRamMB = 0;
        ServerInstance ultraRunning = null;
        for (ServerInstance server : ServerRepo.get(context).all()) {
            if (server.getId().equals(targetServer.getId())) continue;
            boolean running = server.state == ServerInstance.State.ONLINE
                    || server.state == ServerInstance.State.STARTING
                    || server.state == ServerInstance.State.SETTING_UP;
            if (!running) continue;
            if (server.isUltraPerformance()) ultraRunning = server;
            runningServersRamMB += server.getRamMB();
        }

        if (ultraRunning != null) {
            String reason = context.getString(R.string.praetor_ultra_busy, ultraRunning.getName());
            Intent intent = new Intent(context, PraetorWarningActivity.class);
            intent.putExtra(PraetorWarningActivity.EXTRA_REASON, reason);
            intent.putExtra(PraetorWarningActivity.EXTRA_ACTION, "UNDERSTOOD");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return false;
        }
        if (targetServer.isUltraPerformance() && runningServersRamMB > 0) {
            String reason = context.getString(R.string.praetor_ultra_needs_all);
            Intent intent = new Intent(context, PraetorWarningActivity.class);
            intent.putExtra(PraetorWarningActivity.EXTRA_REASON, reason);
            intent.putExtra(PraetorWarningActivity.EXTRA_ACTION, "UNDERSTOOD");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return false;
        }

        // High RAM assignments are allowed on purpose: the user decides how much of
        // the phone a server may use. Only Ultra Performance exclusivity is enforced.
        return true;
    }

    private static void triggerWarning(Context context, String reason, String actionText) {
        Intent intent = new Intent(context, PraetorWarningActivity.class);
        intent.putExtra(PraetorWarningActivity.EXTRA_REASON, reason);
        intent.putExtra(PraetorWarningActivity.EXTRA_ACTION, actionText);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}
