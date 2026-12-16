// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Intent;
import android.text.format.Formatter;
import android.view.View;
import android.widget.*;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.*;
import eu.kodanetwork.mchost.util.*;
import java.util.List;
import java.io.File;

final class TestServers {
    private TestServers() {}

    static boolean supported(ServerInstance s) {
        return !s.banned && !s.isDatabase() && s.getType()!=ServerInstance.Type.PUMPKIN
                && s.getType()!=ServerInstance.Type.VELOCITY;
    }

    static void show(Activity host) {
        List<ServerInstance> list=ServerRepo.get(host).all();
        KodaSheet sheet=KodaSheet.menu(host,host.getString(R.string.test_servers),null);
        for (ServerInstance s:list) if (s.localTest && supported(s)) {
            sheet.row(R.drawable.ic_tool_test,s.getName(),s.getJoinAddress(),false,v -> {
                sheet.sheet.dismiss();
                if (host instanceof MainActivity main) main.openServer(s,null);
            });
        }
        sheet.label(host.getString(R.string.tool_copy));
        boolean available=list.stream().anyMatch(TestServers::supported);
        sheet.text(host.getString(available ? R.string.test_source : R.string.test_empty),0xFFBCBCC6);
        for (ServerInstance s:list) if (supported(s)) {
            View button=sheet.row(R.drawable.ic_tool_duplicate,s.getName(),
                    idle(s) ? s.getType()+" · "+s.getVersion() : host.getString(R.string.tool_stop_first),false,v -> {
                if (!idle(s)) {
                    Toast.makeText(host,R.string.tool_stop_first,Toast.LENGTH_SHORT).show();
                    return;
                }
                sheet.sheet.dismiss();
                choose(host,s);
            });
            if (!idle(s)) button.setAlpha(.65f);
        }
        sheet.showStyled();
    }

    private static boolean idle(ServerInstance s) {
        return !s.hasFileWork() && !s.isUpdating() &&
                (s.state==ServerInstance.State.OFFLINE || s.state==ServerInstance.State.CRASHED);
    }

    static void choose(Activity host,ServerInstance source) {
        if (!supported(source) || !idle(source)) {
            Toast.makeText(host,R.string.tool_stop_first,Toast.LENGTH_LONG).show();
            return;
        }
        KodaSheet sheet=KodaSheet.menu(host,host.getString(R.string.tool_copy),host.getString(R.string.tool_copy_desc));
        EditText name=sheet.field(source.getName()+" · "+host.getString(R.string.tool_local),source.getName(),false);
        sheet.add(name,48);
        var worlds=sheet.toggle(host.getString(R.string.test_world),true);
        var addons=sheet.toggle(host.getString(R.string.test_addons),true);
        addons.setEnabled(false);
        addons.setAlpha(.55f);
        worlds.setOnCheckedChangeListener((button,checked) -> {
            if (checked) addons.setChecked(true);
            addons.setEnabled(!checked);
            addons.setAlpha(checked?.55f:1f);
        });
        sheet.text(host.getString(R.string.test_fresh),0xFFBCBCC6);
        java.util.function.Consumer<File> create = backup -> {
            String title=name.getText().toString().trim();
            if (title.isEmpty()) { name.setError(host.getString(R.string.tool_copy));return; }
            if (!idle(source)) { Toast.makeText(host,R.string.tool_stop_first,Toast.LENGTH_SHORT).show();return; }
            sheet.sheet.dismiss();
            duplicate(host,source,backup,title,worlds.isChecked(),addons.isChecked());
        };
        sheet.row(R.drawable.ic_tool_test,host.getString(R.string.tool_copy_now),null,false,v -> create.accept(null));
        for (BackupManager.Backup backup:BackupManager.list(host,source.getId()))
            sheet.row(R.drawable.ic_tool_backup,backup.file.getName(),Formatter.formatFileSize(host,backup.file.length()),
                    false,v -> create.accept(backup.file));
        sheet.showStyled();
    }

    private static void duplicate(Activity host,ServerInstance source,File backup,String title,boolean worlds,boolean addons) {
        ServerRepo repo=ServerRepo.get(host);
        var existing=repo.all();
        KodaSheet progress=KodaSheet.create(host,host.getString(R.string.tool_working),title);
        progress.add(new ProgressBar(host),48);
        progress.showStyled();
        new Thread(() -> {
            try {
                ServerInstance copy=ServerFiles.duplicate(source,backup,existing,title,worlds,addons);
                host.runOnUiThread(() -> {
                    repo.add(copy);
                    if (host.isFinishing() || host.isDestroyed() || !progress.sheet.isShowing()) return;
                    progress.sheet.dismiss();
                    host.startActivity(new Intent(host,ServerDetailActivity.class).putExtra("id",copy.getId()));
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (host.isFinishing() || host.isDestroyed()) return;
                    progress.sheet.dismiss();
                    Toast.makeText(host,R.string.tool_file_error,Toast.LENGTH_LONG).show();
                });
            }
        },"KodaTestCopy").start();
    }

    static void options(Activity host,ServerInstance s,Runnable refresh) {
        if (!s.localTest) return;
        KodaSheet sheet=KodaSheet.menu(host,host.getString(R.string.test_options),
                host.getString(R.string.test_scope,s.getJoinAddress()));
        var command=sheet.toggle(host.getString(R.string.test_commands),s.testCommandBlocks);
        var protectedSpawn=sheet.toggle(host.getString(R.string.test_protection),s.testSpawnProtection);
        var monsters=sheet.toggle(host.getString(R.string.test_monsters),s.testMonsters);
        sheet.label(host.getString(R.string.test_timer));
        int[] durations={0,5,15,30,60};
        RadioGroup group=new RadioGroup(host);
        for (int minutes:durations) {
            RadioButton radio=new RadioButton(host);
            radio.setId(View.generateViewId());
            radio.setText(minutes==0 ? host.getString(R.string.backup_off) : minutes+" min");
            radio.setTag(minutes);
            radio.setEnabled(idle(s));
            group.addView(radio);
            if (minutes==s.testMinutes) group.check(radio.getId());
        }
        sheet.add(group);
        if (!idle(s)) sheet.text(host.getString(R.string.test_active),0xFFBCBCC6);
        sheet.primary(host.getString(R.string.ai_apply),v -> {
            s.testCommandBlocks=command.isChecked();
            s.testSpawnProtection=protectedSpawn.isChecked();
            s.testMonsters=monsters.isChecked();
            View selected=group.findViewById(group.getCheckedRadioButtonId());
            if (idle(s) && selected!=null && selected.isEnabled()) s.testMinutes=(int)selected.getTag();
            ServerRepo.get(host).update(s);
            refresh.run();
            sheet.sheet.dismiss();
        });
        sheet.secondary(host.getString(R.string.sd_action_cancel),v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }
}
