// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.service.ServerWidgets;
import eu.kodanetwork.mchost.util.KodaSheet;
import java.util.List;

/** Launcher configuration and the switch button both require an explicit choice. */
public final class WidgetServerActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        setResult(RESULT_CANCELED, result);
        if (!ServerWidgets.owns(this, id)) { finish(); return; }
        if (!eu.kodanetwork.mchost.App.getPrefs(this).getBoolean("tos_accepted_v3", false)) {
            startActivity(new Intent(this, WelcomeActivity.class));
            finish();
            return;
        }
        List<ServerInstance> servers = ServerRepo.get(this).all();
        KodaSheet menu = KodaSheet.menu(this, getString(R.string.widget_choose),
                getString(servers.isEmpty() ? R.string.widget_empty : R.string.widget_choose_info));
        for (ServerInstance server : servers) {
            menu.row(R.drawable.ic_server_simple, server.getName(),
                    server.getType() + " · " + server.getVersion() + " · " + server.getPort(), false, v -> {
                if (ServerWidgets.select(this, id, server.getId())) setResult(RESULT_OK, result);
                menu.sheet.dismiss();
            });
        }
        menu.secondary(getString(R.string.sd_action_cancel), v -> menu.sheet.dismiss());
        menu.sheet.setOnDismissListener(d -> finish());
        menu.showStyled();
    }
}
