// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.widget.Toast;

import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.install.InstallStateUpdatedListener;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.util.KodaSheet;
import java.util.List;
import java.util.function.Supplier;

/** Observe flexible Play downloads only while the host is in the foreground. */
final class PlayUpdateFlow {
    private final Activity host;
    private final AppUpdateManager manager;
    private final Supplier<List<ServerInstance>> servers;
    private final Runnable onDownloaded;
    private boolean foreground;
    private boolean requesting;
    private boolean installing;
    private boolean deferred;
    private KodaSheet ready;
    private final InstallStateUpdatedListener listener = state -> onStatus(state.installStatus());

    PlayUpdateFlow(Activity host, AppUpdateManager manager, Supplier<List<ServerInstance>> servers, Runnable onDownloaded) {
        this.host = host;
        this.manager = manager;
        this.servers = servers;
        this.onDownloaded = onDownloaded;
    }

    void resume() {
        if (foreground) return;
        foreground = true;
        manager.registerListener(listener);
        manager.getAppUpdateInfo().addOnSuccessListener(info -> onStatus(info.installStatus()));
    }

    void pause() {
        if (!foreground) return;
        foreground = false;
        manager.unregisterListener(listener);
        requesting = false;
    }

    static boolean canRestart(List<ServerInstance> servers) {
        if (servers == null) return false;
        for (ServerInstance server : servers) {
            if (server.state != ServerInstance.State.OFFLINE && server.state != ServerInstance.State.CRASHED
                    && server.state != ServerInstance.State.HIBERNATED) return false;
        }
        return true;
    }

    private boolean active() {
        return foreground && !host.isFinishing() && !host.isDestroyed();
    }

    private boolean checkServers() {
        if (canRestart(servers.get())) return true;
        Toast.makeText(host, R.string.update_stop_servers, Toast.LENGTH_LONG).show();
        return false;
    }

    void request(Runnable store) {
        if (!active() || requesting || installing || !checkServers()) return;
        deferred = false;
        requesting = true;
        manager.getAppUpdateInfo().addOnCompleteListener(result -> {
            requesting = false;
            if (!active()) return;
            if (!result.isSuccessful()) {
                store.run();
                return;
            }
            var info = result.getResult();
            int status = info.installStatus();
            if (status == InstallStatus.DOWNLOADED) {
                onStatus(status);
                return;
            }
            if (status == InstallStatus.DOWNLOADING || status == InstallStatus.PENDING
                    || status == InstallStatus.INSTALLING) return;
            if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    && info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) {
                try {
                    if (manager.startUpdateFlowForResult(info, AppUpdateType.FLEXIBLE, host, 123)) return;
                } catch (android.content.IntentSender.SendIntentException ignored) {
                    // The Play Store listing remains reachable without an in-app flow.
                }
            }
            store.run();
        });
    }

    private void onStatus(int status) {
        if (!active()) return;
        if (status == InstallStatus.FAILED || status == InstallStatus.CANCELED) {
            installing = false;
            return;
        }
        if (status != InstallStatus.DOWNLOADED || installing || deferred) return;
        if (ready != null && ready.sheet.isShowing()) return;
        onDownloaded.run();
        KodaSheet prompt = KodaSheet.create(host, host.getString(R.string.update_ready),
                host.getString(R.string.update_restart_info));
        ready = prompt;
        prompt.primary(host.getString(R.string.update_install), v -> {
            if (!active() || installing) return;
            if (!checkServers()) {
                prompt.sheet.dismiss();
                return;
            }
            installing = true;
            prompt.sheet.dismiss();
            manager.completeUpdate().addOnFailureListener(error -> {
                installing = false;
                if (active()) Toast.makeText(host, R.string.praetor_jre_reason_install_failed,
                        Toast.LENGTH_LONG).show();
            });
        });
        prompt.secondary(host.getString(R.string.transfer_welcome_later), v -> {
            deferred = true;
            prompt.sheet.dismiss();
        });
        prompt.showStyled();
    }
}
