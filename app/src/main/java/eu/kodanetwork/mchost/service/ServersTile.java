// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.service;

import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.*;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.*;
import eu.kodanetwork.mchost.ui.MainActivity;

public final class ServersTile extends TileService {
    @Override public void onStartListening() {
        Tile tile=getQsTile();
        if (tile==null) return;
        int active=0;
        for(ServerInstance s:ServerRepo.get(this).all()) if (s.isRunning()) active++;
        tile.setLabel(getString(R.string.tool_qs));
        if (android.os.Build.VERSION.SDK_INT>=29) tile.setSubtitle(getString(R.string.tool_active,active));
        tile.setState(active>0?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    // The PendingIntent overload is unavailable below API 34. Only older devices take the Intent branch.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Override public void onClick() {
        Intent home=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (android.os.Build.VERSION.SDK_INT>=34)
            startActivityAndCollapse(PendingIntent.getActivity(this,0,home,PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(home);
    }
}
