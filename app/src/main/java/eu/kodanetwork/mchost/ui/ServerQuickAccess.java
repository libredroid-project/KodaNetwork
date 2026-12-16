// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.*;
import android.content.*;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.service.*;
import eu.kodanetwork.mchost.util.KodaSheet;

final class ServerQuickAccess {
    private ServerQuickAccess() {}

    static void show(Activity host,ServerInstance server) {
        KodaSheet sheet=KodaSheet.menu(host,host.getString(R.string.quick_title),host.getString(R.string.quick_info));
        if (xiaomi())
            sheet.text(host.getString(R.string.quick_xiaomi),0xFFBCBCC6);
        sheet.row(R.drawable.ic_tool_pin,host.getString(R.string.tool_pin),server.getName(),false,v ->
                add(host,server,false))
                .setId(R.id.shortcut_pin);
        sheet.row(R.drawable.ic_tool_activity,host.getString(R.string.quick_widget),host.getString(R.string.quick_widget_info),false,v ->
                add(host,server,true))
                .setId(R.id.shortcut_widget);
        sheet.row(R.drawable.ic_tool_pixels,host.getString(R.string.quick_dynamic),host.getString(R.string.quick_hold),false,v ->
                message(host,ServerWidgets.dynamic(host,server) ? R.string.quick_hold:R.string.quick_dynamic_fail))
                .setId(R.id.shortcut_fallback);
        sheet.row(R.drawable.ic_tool_changes,host.getString(R.string.quick_tile),host.getString(R.string.quick_tile_info),
                false,v -> tile(host));
        sheet.row(R.drawable.ic_tool_help,host.getString(R.string.quick_system),null,false,v -> {
            try {
                host.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package",host.getPackageName(),null)));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                message(host,R.string.quick_unsupported);
            }
        }).setId(R.id.shortcut_settings);
        sheet.showStyled();
    }

    private static boolean xiaomi() {
        return "xiaomi".equalsIgnoreCase(Build.MANUFACTURER) || "xiaomi".equalsIgnoreCase(Build.BRAND)
                || "redmi".equalsIgnoreCase(Build.BRAND) || "poco".equalsIgnoreCase(Build.BRAND);
    }

    private static void add(Activity host,ServerInstance server,boolean widget) {
        Runnable request=() -> {
            boolean sent=widget ? ServerWidgets.pinWidget(host,server) : ServerWidgets.pin(host,server);
            message(host,sent ? R.string.quick_confirm : R.string.quick_unsupported);
        };
        if (!xiaomi()) { request.run(); return; }
        // HyperOS exposes a vendor switch, not a runtime permission. Returning from Settings
        // does not imply consent. Keep this sheet open so the user can explicitly continue.
        KodaSheet permission=KodaSheet.menu(host,host.getString(R.string.widget_permission),server.getName());
        permission.text(host.getString(R.string.widget_permission_info),0xFFBCBCC6);
        permission.row(R.drawable.ic_tool_pin,host.getString(R.string.widget_permissions_open),null,false,
                v -> permissions(host)).setId(R.id.widget_permissions);
        permission.primary(host.getString(widget ? R.string.quick_widget : R.string.tool_pin),v -> {
            permission.sheet.dismiss();
            request.run();
        });
        permission.showStyled();
    }

    private static void permissions(Activity host) {
        Intent editor=new Intent("miui.intent.action.APP_PERM_EDITOR").setPackage("com.miui.securitycenter")
                .putExtra("extra_pkgname",host.getPackageName());
        Intent details=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package",host.getPackageName(),null));
        for (Intent intent:new Intent[]{editor,details}) {
            try { host.startActivity(intent); return; }
            catch (ActivityNotFoundException | SecurityException unavailable) { /* try app details */ }
        }
        message(host,R.string.quick_unsupported);
    }

    private static void tile(Activity host) {
        if (Build.VERSION.SDK_INT>=33) {
            StatusBarManager manager=host.getSystemService(StatusBarManager.class);
            if (manager!=null) try {
                manager.requestAddTileService(new ComponentName(host,ServersTile.class),host.getString(R.string.tool_qs),
                        Icon.createWithResource(host,R.drawable.ic_server_more),host.getMainExecutor(),result -> {
                            if (result!=StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED &&
                                    result!=StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                                message(host,R.string.quick_tile_info);
                        });
                return;
            } catch (RuntimeException ignored) {}
        }
        message(host,R.string.quick_tile_info);
    }

    private static void message(Activity host,int id) {
        Toast.makeText(host,id,Toast.LENGTH_LONG).show();
    }
}
