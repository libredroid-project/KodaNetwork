// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.ui.widget.SegmentedSlider;
import eu.kodanetwork.mchost.ui.widget.WizardActionButton;
import eu.kodanetwork.mchost.util.*;

/** Pick a source, configure the draft, then review and commit exactly that copy. */
public class ImportServerActivity extends AppCompatActivity {
    private static final String SERVER = "serverId", DIRECTORY = "targetDirectory",
            PICK_FOLDER = "pickFolder", WAKE = "makeAvailable";
    private ImportSession session;
    private WizardActionButton next, previous;
    private EditText name;
    private CompoundButton toggle;
    private SegmentedSlider domain;
    private boolean loadingVersions;
    private final ActivityResultLauncher<Uri> folder = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri != null) session.read(Collections.singletonList(uri), true);
            });
    // Some OEM pickers put even a single result exclusively in ClipData.
    static Uri picked(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return null;
        if (data.getData() != null) return data.getData();
        android.content.ClipData items = data.getClipData();
        return items != null && items.getItemCount() == 1 ? items.getItemAt(0).getUri() : null;
    }

    private final ActivityResultLauncher<Intent> archivePicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Uri uri = picked(result.getResultCode(), result.getData());
                if (uri != null) session.read(Collections.singletonList(uri), false);
                else if (result.getResultCode() == RESULT_OK) showError(R.string.iw_read_error);
            });
    private final ActivityResultLauncher<String[]> documents = registerForActivityResult(
            new ActivityResultContracts.OpenMultipleDocuments(), uris -> session.read(uris, false));
    private final ActivityResultLauncher<Intent> confirm = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && session.valid()) session.install();
            });
    private final ActivityResultLauncher<Intent> support = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && session.valid()) authenticate();
            });
    private final ActivityResultLauncher<Intent> biometric = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && session.valid()) confirmImport();
            });

    static Intent recovery(Activity host, String serverId, boolean wake) {
        return new Intent(host, ImportServerActivity.class).putExtra(SERVER, serverId).putExtra(WAKE, wake);
    }

    static Intent files(Activity host, String serverId, File target, boolean folder) {
        return new Intent(host, ImportServerActivity.class).putExtra(SERVER, serverId)
                .putExtra(DIRECTORY, target.getAbsolutePath()).putExtra(PICK_FOLDER, folder);
    }

    static Intent unpack(Activity host, String serverId, File target, File archive) {
        return files(host, serverId, target, false).putExtra("extract", true)
                .putExtra("archiveName", archive == null ? null : archive.getName());
    }

    @Override protected void onCreate(Bundle saved) {
        Material3ThemeHelper.applyTheme(this);
        MonoSkinHelper.applyTheme(this);
        AppleSkinHelper.applyTheme(this);
        NotionSkinHelper.applyTheme(this);
        SleekThemeHelper.applyTheme(this);
        super.onCreate(saved);
        session = new ViewModelProvider(this, new ViewModelProvider.AndroidViewModelFactory(getApplication()))
                .get(ImportSession.class);
        if (!session.initialize(getIntent().getStringExtra(SERVER), getIntent().getStringExtra(DIRECTORY),
                getIntent().getBooleanExtra(WAKE, false))) {
            Toast.makeText(this, R.string.iw_install_error, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        session.unpack = session.filesOnly && getIntent().getBooleanExtra("extract", false);
        setContentView(R.layout.activity_import_server);
        View footer = findViewById(R.id.iw_footer);
        int base = footer.getPaddingBottom();
        // App handles system bars on the root. Only account for the additional keyboard height here.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(footer, (view, insets) -> {
            int keyboard = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom;
            int bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(),
                    base + Math.max(0, keyboard - bars));
            return insets;
        });
        next = findViewById(R.id.btn_import_screen_save);
        previous = findViewById(R.id.iw_previous);
        previous.setStyle(WizardActionButton.STYLE_OUTLINE);
        previous.setFillFull();
        name = findViewById(R.id.iw_name);
        domain = findViewById(R.id.iw_domain);
        toggle = findViewById(R.id.iw_toggle);
        next.setOnClickListener(v -> { tap(); advance(); });
        previous.setOnClickListener(v -> { tap(); back(); });
        findViewById(R.id.btn_import_screen_back).setOnClickListener(v -> { tap(); back(); });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        text(R.id.tv_import_screen_title, getString(session.unpack ? R.string.sd_files_unpack : session.filesOnly ? R.string.iw_files_title : R.string.iw_title));
        if (session.filesOnly && !session.unpack) text(R.id.iw_zip, getString(R.string.sd_files_import_files));
        visible(R.id.iw_folder, !session.unpack);
        visible(R.id.iw_rar, session.unpack || !session.filesOnly);
        findViewById(R.id.iw_rar).setOnClickListener(v -> {
            tap();
            if (session.busy()) return;
            try {
                archivePicker.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/vnd.rar")
                        .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_MIME_TYPES,
                                new String[]{"application/vnd.rar", "application/x-rar-compressed", "application/x-rar"}));
            } catch (android.content.ActivityNotFoundException e) {
                showError(R.string.iw_read_error);
            }
        });
        visible(R.id.iw_zip_browse, session.unpack || !session.filesOnly);
        findViewById(R.id.iw_zip_browse).setOnClickListener(v -> {
            tap();
            try { archivePicker.launch(new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)); }
            catch (android.content.ActivityNotFoundException e) { showError(R.string.iw_read_error); }
        });
        findViewById(R.id.iw_folder).setOnClickListener(v -> { tap(); choose(true); });
        findViewById(R.id.iw_zip).setOnClickListener(v -> { tap(); choose(false); });
        findViewById(R.id.row_import_type).setOnClickListener(v -> { tap(); software(); });
        findViewById(R.id.row_import_version).setOnClickListener(v -> { tap(); versions(); });
        findViewById(R.id.row_import_file).setOnClickListener(v -> { tap(); launchers(); });
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                session.name = s.toString().trim();
                text(R.id.iw_address, session.address());
                updateAction();
            }
        });
        for (int i = 0; i < domain.getChildCount(); i++) {
            int index = i;
            domain.getChildAt(i).setOnClickListener(v -> {
                tap();
                domain.select(index, true);
                session.domain = DomainStates.KNOWN_DOMAINS[index];
                text(R.id.iw_address, session.address());
            });
        }
        toggle.setOnClickListener(v -> tap());
        toggle.setOnCheckedChangeListener((v, checked) -> {
            if (session.filesOnly) {
                session.replace = checked;
                text(R.id.iw_details, filePolicy());
            } else session.updatePlugins = checked;
            updateAction();
        });
        session.state.observe(this, state -> {
            if (state == ImportSession.State.DONE) {
                HapticUtil.forceVibrate(this, 65);
                setResult(RESULT_OK);
                if (session.filesOnly) Toast.makeText(this, getString(R.string.iw_transferred, session.installed), Toast.LENGTH_LONG).show();
                else if (!session.recovery()) startActivity(new Intent(this, ServerDetailActivity.class).putExtra("id", session.resultId));
                finish();
                return;
            }
            if (state == ImportSession.State.READY && !session.filesOnly) bindSettings();
            render();
        });
        ThemeHelper.apply(this);
        MonoSkinHelper.apply(this);
        AppleSkinHelper.apply(this);
        NotionSkinHelper.apply(this);
        SleekThemeHelper.apply(this);
        if (session.filesOnly && saved == null) {
            String archive = getIntent().getStringExtra("archiveName");
            if (session.unpack && archive != null) session.readLocal(archive);
            else choose(getIntent().getBooleanExtra(PICK_FOLDER, false));
        }
    }

    private void tap() { HapticUtil.forceVibrate(this, 32); }

    private void choose(boolean tree) {
        if (session.busy()) return;
        try {
            if (tree) folder.launch(null);
            else if (session.filesOnly && !session.unpack) documents.launch(new String[]{"*/*"});
            else archivePicker.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/zip")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"application/zip", "application/x-zip-compressed", "application/x-zip"}));
        } catch (android.content.ActivityNotFoundException e) {
            showError(R.string.iw_read_error);
        }
    }

    private void text(int id, CharSequence label) {
        ((TextView) findViewById(id)).setText(label);
    }

    private void visible(int id, boolean show) {
        findViewById(id).setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void bindSettings() {
        if (!name.getText().toString().trim().equals(session.name)) name.setText(session.name);
        domain.select("kodaserv.eu".equals(session.domain) ? 1 : 0, false);
        text(R.id.iw_address, session.address());
        List<Integer> steps = RamBudget.stepsMb(this, session.serverId(), session.ram, false);
        SeekBar ram = findViewById(R.id.iw_ram);
        ram.setOnSeekBarChangeListener(null);
        ram.setMax(steps.size() - 1);
        ram.setProgress(Math.max(0, steps.indexOf(session.ram)));
        ram.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (user && session.ram != steps.get(value)) {
                    HapticUtil.forceVibrate(ImportServerActivity.this, 18);
                    session.ram = steps.get(value);
                }
                text(R.id.tv_import_ram_value, RamBudget.format(session.ram));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
    }

    private static String softwareLabel(ServerInstance.Type type) {
        if (type == ServerInstance.Type.NEOFORGE) return "NeoForge";
        if (type == ServerInstance.Type.MARIADB) return "MariaDB";
        return type.name().substring(0, 1) + type.name().substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private boolean hasOptions() {
        return !session.database() && (!session.filesOnly || session.conflicts > 0);
    }

    private String launcher() {
        return session.launcher.isEmpty() ? getString(R.string.iw_auto) : session.launcher;
    }

    private void render() {
        int page = session.page;
        boolean busy = session.busy(), selected = session.source != null;
        boolean files = session.filesOnly, db = session.database(), recovery = session.recovery();
        int[] tabs = {R.id.iw_tab_files, R.id.iw_tab_setup, R.id.iw_tab_review};
        int[] lines = {R.id.iw_line_files, R.id.iw_line_setup, R.id.iw_line_review};
        boolean light = ThemeHelper.isLightMode(this);
        int active = getColor(light ? R.color.slider_active_light : R.color.koda_orange);
        if (Material3ThemeHelper.isM3Enabled(this)) active = Material3ThemeHelper.resolveRoles(this).primary;
        if (MonoSkinHelper.isMonoEnabled(this)) active = getColor(light ? R.color.mono_accent_light : R.color.mono_accent_dark);
        for (int i = 0; i < tabs.length; i++) {
            TextView label = findViewById(tabs[i]);
            label.setSelected(i == page);
            label.setTextColor(i == page ? active : getColor(light ? R.color.card_icon_light : R.color.card_icon));
            findViewById(lines[i]).setBackgroundColor(i == page ? active
                    : light ? 0xFFE0E0E0 : getColor(R.color.card_divider));
        }
        visible(R.id.iw_tab_setup, hasOptions());
        visible(R.id.iw_line_setup, hasOptions());
        visible(R.id.iw_progress, busy);
        visible(R.id.iw_sources, page == 0 && !busy);
        visible(R.id.iw_summary_card, selected && page != 1 && !busy);
        visible(R.id.iw_identity, page == 1 && !files && !recovery);
        visible(R.id.iw_config, page == 1 && !files && !db);
        boolean plugins = session.canUpdatePlugins();
        visible(R.id.iw_settings, !busy && (page == 2 || page == 1 && (files || plugins)));
        visible(R.id.iw_toggle, page == 1 && (files && session.conflicts > 0 || plugins));
        visible(R.id.tv_import_screen_warnings, false);
        visible(R.id.btn_import_screen_save, !busy);
        visible(R.id.iw_previous, session.state.getValue() != ImportSession.State.INSTALLING);
        previous.setText(page > 0 ? R.string.wizard_back : recovery ? R.string.praetor_update_skip : R.string.sd_action_cancel);
        next.setText(page == 2 ? (session.unpack ? R.string.sd_files_unpack : R.string.iw_import) : R.string.wizard_next);
        showError(session.error);
        text(R.id.iw_heading, getString(busy ? page == 0 ? R.string.iw_reading : R.string.iw_saving
                : page == 0 ? R.string.iw_pick : page == 1 ? R.string.iw_options : R.string.iw_review));
        text(R.id.iw_explain, files || recovery ? getString(R.string.iw_target, session.destinationLabel())
                : getString(page == 0 ? R.string.iw_pick_hint : page == 1 ? R.string.iw_setup_hint : R.string.iw_review_hint));
        if (selected && !busy) {
            ServerImportInspector.Inspection in = session.source.inspection;
            text(R.id.iw_filename, session.source.label);
            String summary = getString(R.string.iw_size, session.source.count, Formatter.formatFileSize(this, session.source.bytes));
            if (!files && !db) {
                summary += "\n" + getString(R.string.iw_contents, in.worldFolders.size(), in.modCount, in.pluginCount);
                if (!in.worldFolders.isEmpty()) summary += "\n" + TextUtils.join(", ", in.worldFolders);
                if (in.detectedType != null) summary += "\n" + softwareLabel(in.detectedType) + " " + in.detectedVersion;
            }
            if (files) summary += paths(session.source.preview, session.source.count);
            text(R.id.tv_import_screen_summary, summary);
            String details;
            if (files) {
                details = filePolicy();
                toggle.setText(R.string.iw_replace);
                toggle.setChecked(session.replace);
            } else if (db) {
                details = session.name + "\n" + softwareLabel(session.type);
            } else {
                String type = session.type == null ? getString(R.string.iw_choose) : softwareLabel(session.type);
                text(R.id.tv_import_type_value, type);
                text(R.id.tv_import_version_value, loadingVersions ? getString(R.string.import_screen_loading)
                        : session.version.isEmpty() ? getString(R.string.iw_choose) : session.version);
                text(R.id.tv_import_file_value, launcher());
                text(R.id.tv_import_ram_value, RamBudget.format(session.ram));
                details = page == 1 ? getString(R.string.iw_plugins_hint) : session.name + "\n" + session.address()
                        + "\n" + type + "  " + session.version + "\n" + launcher() + "\n" + RamBudget.format(session.ram);
                if (plugins && page == 2 && session.updatePlugins) details += "\n" + getString(R.string.iw_plugins);
                toggle.setText(R.string.iw_plugins);
                toggle.setChecked(session.updatePlugins);
            }
            text(R.id.iw_details, details);
            List<String> notes = new ArrayList<>();
            if (recovery && session.conflicts != 0) notes.add(getString(R.string.iw_merge));
            if (!files && !db) {
                if (in.worldFolders.isEmpty() && session.type != ServerInstance.Type.VELOCITY) notes.add(getString(R.string.import_warn_no_world));
                if (!in.installers.isEmpty() && in.candidates.isEmpty()) notes.add(getString(R.string.import_warn_installer_only));
                if (session.launcher.isEmpty() && !in.hasForgeLibraries && !in.hasFabricLauncher)
                    notes.add(getString(R.string.iw_no_jar));
                if (!in.eulaAccepted) notes.add(getString(R.string.iw_eula));
            }
            visible(R.id.tv_import_screen_warnings, !notes.isEmpty());
            text(R.id.tv_import_screen_warnings, TextUtils.join("\n\n", notes));
        }
        updateAction();
    }

    private String paths(List<String> sample, int count) {
        if (sample.isEmpty()) return "";
        return "\n\n" + TextUtils.join("\n", sample)
                + (count > sample.size() ? "\n+ " + (count - sample.size()) : "");
    }

    private String filePolicy() {
        String matches = getString(R.string.iw_matches, session.conflicts);
        if (session.conflicts == 0) return matches;
        return matches + "\n" + getString(session.replace ? R.string.iw_merge : R.string.iw_skip)
                + paths(session.source.matches, session.conflicts);
    }

    private void showError(int message) {
        visible(R.id.iw_error, message != 0);
        if (message != 0) {
            ((TextView) findViewById(R.id.iw_error)).setTextColor(ThemeHelper.isLightMode(this) ? 0xFFAA231E : 0xFFFF7772);
            text(R.id.iw_error, getString(message));
        }
    }

    private void updateAction() {
        boolean ready = !session.busy() && (session.page == 0 ? session.source != null : session.valid());
        next.setFillProgress(ready ? 1f : 0f);
        if (ready && session.error == 0) showError(0);
    }

    private void go(int page) {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(name.getWindowToken(), 0);
        name.clearFocus();
        int direction = page > session.page ? 1 : -1;
        session.page = page;
        session.error = 0;
        render();
        ScrollView scroll = findViewById(R.id.iw_scroll);
        scroll.scrollTo(0, 0);
        if (ActionMotion.enabled(scroll)) {
            scroll.setTranslationX(direction * 24f * getResources().getDisplayMetrics().density);
            scroll.setAlpha(.5f);
            scroll.animate().translationX(0).alpha(1).setDuration(180).start();
        }
    }

    private void back() {
        if (session.state.getValue() == ImportSession.State.INSTALLING) return;
        if (session.page > 0) go(hasOptions() ? session.page - 1 : 0);
        else finish();
    }

    private void advance() {
        if (session.busy()) return;
        if (session.source == null || (session.page > 0 && !session.valid())) {
            next.playError();
            showError(session.source == null ? R.string.iw_pick : session.filesOnly ? R.string.iw_all_exist : R.string.iw_incomplete);
            return;
        }
        if (session.page < 2) {
            go(hasOptions() ? session.page + 1 : 2);
            return;
        }
        if (session.filesOnly || session.recovery()) {
            confirmImport();
            return;
        }
        if (!ServerCreation.allowed(this)) return;
        if (CrisisTextDetector.matches(session.name)) support.launch(new Intent(this, CrisisSupportActivity.class));
        else authenticate();
    }

    private void authenticate() {
        if (BiometricHelper.isBioEnabledFor(this, "bio_on_create_server"))
            biometric.launch(new Intent(this, BiometricAuthActivity.class));
        else confirmImport();
    }

    private void confirmImport() {
        if (session.page != 2 || !session.valid()) return;
        boolean overwrite = session.conflicts > 0 && (session.recovery() || session.replace);
        if (!overwrite && (session.filesOnly || session.recovery())) {
            session.install();
            return;
        }
        String reason = overwrite ? getString(R.string.iw_merge) : getString(R.string.iw_confirm,
                session.name, softwareLabel(session.type), session.version, launcher());
        confirm.launch(new Intent(this, PraetorWarningActivity.class)
                .putExtra(PraetorWarningActivity.EXTRA_REASON, reason)
                .putExtra(PraetorWarningActivity.EXTRA_ACTION, getString(session.unpack ? R.string.sd_files_unpack : R.string.iw_import)));
    }

    private void software() {
        KodaSheet menu = KodaSheet.menu(this, getString(R.string.server_type_label), null);
        for (ServerInstance.Type type : VersionCatalog.types()) {
            if (type == ServerInstance.Type.PUMPKIN) continue;
            menu.row(softwareLabel(type), type == session.source.inspection.detectedType ? getString(R.string.iw_detected) : null,
                    false, v -> {
                        menu.sheet.dismiss();
                        session.selectType(type);
                        render();
                    });
        }
        menu.show();
    }

    private void versions() {
        if (loadingVersions) return;
        if (session.type == null) {
            software();
            return;
        }
        ServerInstance.Type type = session.type;
        loadingVersions = true;
        render();
        new Thread(() -> {
            List<String> versions = new ArrayList<>();
            try {
                versions.addAll(VersionCatalog.forType(type));
            } catch (RuntimeException ignored) {
                // A version identified in the archive remains selectable offline.
            }
            runOnUiThread(() -> {
                loadingVersions = false;
                if (isFinishing() || isDestroyed()) return;
                render();
                if (session.type != type || session.page != 1 || !hasWindowFocus()) return;
                if (!session.version.isEmpty() && !versions.contains(session.version)) versions.add(0, session.version);
                if (versions.isEmpty()) showError(R.string.import_screen_no_versions);
                else KodaVersionWheel.show(this, versions, Collections.emptyMap(), session.version,
                        getString(R.string.import_screen_version_label), version -> {
                            session.version = version;
                            render();
                        });
            });
        }, "ImportVersions").start();
    }

    private void launchers() {
        if (session.type == null) {
            software();
            return;
        }
        KodaSheet menu = KodaSheet.menu(this, getString(R.string.iw_launcher), softwareLabel(session.type));
        menu.row(getString(R.string.iw_auto), null, false, v -> {
            session.launcher = "";
            menu.sheet.dismiss();
            render();
        });
        for (String jar : session.source.jars) {
            if (!session.compatible(jar)) continue;
            menu.row(jar, null, false, v -> {
                session.launcher = jar;
                menu.sheet.dismiss();
                render();
            });
        }
        menu.show();
    }
}
