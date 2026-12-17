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

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.service.KodaServerService;
import eu.kodanetwork.mchost.util.ModrinthHelper;
import eu.kodanetwork.mchost.util.PaperMCDownloader;

public class UpdateServerActivity extends AppCompatActivity {
    
    private String serverId;
    private ServerInstance server;
    private ServerRepo repo;
    
    private TextView tvMsg;
    private TextView tvSubMsg;
    private Handler handler;
    
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        if (!OnlineFeatures.available(this)) {
            finish();
            return;
        }
        setContentView(eu.kodanetwork.mchost.util.Material3ThemeHelper.isM3Enabled(this)
                ? R.layout.activity_update_server_m3 : R.layout.activity_update_server);
        eu.kodanetwork.mchost.util.ThemeHelper.applyIfLight(this);
        
        tvMsg = findViewById(R.id.tv_update_msg);
        tvSubMsg = findViewById(R.id.tv_update_submsg);
        handler = new Handler(Looper.getMainLooper());
        
        android.view.View btnClose = findViewById(R.id.btn_close_update);
        if (btnClose != null) {
            btnClose.setOnClickListener(v -> finish());
        }
        
        serverId = getIntent().getStringExtra("SERVER_ID");
        if (serverId == null) {
            finish();
            return;
        }
        
        repo = ServerRepo.get(this);
        server = repo.byId(serverId);
        if (server == null) {
            finish();
            return;
        }
        
        startUpdateProcess();
    }
    
    private void setMsg(String msg, String sub) {
        handler.post(() -> {
            tvMsg.setText(msg);
            if (sub != null) tvSubMsg.setText(sub);
        });
    }
    
    private void startUpdateProcess() {
        new Thread(() -> {
            try {
                synchronized (server) {
                    if (server.hasFileWork() || server.isUpdating()) { handler.post(this::finish); return; }
                    server.setUpdating(true);
                }
                boolean wasRunning = server.isRunning();
                repo.update(server);
                if (wasRunning) {
                    setMsg(getString(R.string.tool_wait), "");
                    startService(new Intent(this, KodaServerService.class)
                            .setAction(KodaServerService.ACTION_STOP).putExtra(KodaServerService.EXTRA_ID, serverId));
                }
                long deadline = android.os.SystemClock.elapsedRealtime() + 90000;
                while (server.state != ServerInstance.State.OFFLINE && server.state != ServerInstance.State.CRASHED) {
                    if (!wasRunning || android.os.SystemClock.elapsedRealtime() >= deadline)
                        throw new IllegalStateException(getString(R.string.tool_wait));
                    Thread.sleep(250);
                }
                List<String> failed = new ArrayList<>();
                List<String> results = new ArrayList<>();
                for (String pid : new ArrayList<>(server.pluginVersions.keySet())) {
                    setMsg(getString(R.string.tool_update), pid);
                    try {
                        JSONObject latest = ModrinthHelper.resolveNewestVersion(pid, server);
                        if (latest == null) { failed.add(pid); continue; }
                        if (!latest.getString("id").equals(server.pluginVersions.get(pid))
                                && ModrinthHelper.downloadVersionFile(pid, server, latest, null) == null) {
                            failed.add(pid);
                        } else {
                            results.add(pid + " · " + latest.optString("version_number"));
                            repo.update(server);
                        }
                    } catch (Exception e) { failed.add(pid + " · " + e.getMessage()); }
                }
                // 3. the server software itself, paper only for now
                if (server.getType() == ServerInstance.Type.PAPER) {
                    try {
                        PaperMCDownloader.downloadLatestPaperSync(UpdateServerActivity.this, server.getVersion(), new File(server.getServerDir()), new PaperMCDownloader.DownloadCallback() {
                            @Override
                            public void onProgress(String message) {
                                setMsg(getString(R.string.tool_update), message);
                            }

                            @Override
                            public void onSuccess(File jarFile) {
                                results.add("Paper");
                            }

                            @Override
                            public void onError(String error) {
                                failed.add("Paper · " + error);
                            }
                        });
                    } catch (Exception e) {
                        failed.add("Paper · " + e.getMessage());
                    }
                }
                
                server.setUpdating(false);
                repo.update(server);
                
                if (!failed.isEmpty()) {
                    setMsg(getString(R.string.tool_update_failed), android.text.TextUtils.join("\n", failed));
                    return;
                }
                setMsg(getString(R.string.tool_updated), android.text.TextUtils.join("\n", results));
                if (wasRunning) {
                    // bring it back up, it was running before the update
                    Intent startIntent = new Intent(this, KodaServerService.class);
                    startIntent.setAction(KodaServerService.ACTION_START);
                    startIntent.putExtra(KodaServerService.EXTRA_ID, server.getId());
                    startService(startIntent);
                }
                
                handler.postDelayed(this::finish, 2000);
                
            } catch (Exception e) {
                e.printStackTrace();
                setMsg(getString(R.string.tool_update_failed), e.getMessage());
                server.setUpdating(false);
                repo.update(server);
                handler.postDelayed(this::finish, 3000);
            }
        }).start();
    }
}
