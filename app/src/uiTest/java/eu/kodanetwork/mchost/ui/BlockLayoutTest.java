// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.Dialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
public class BlockLayoutTest {
    private static View findLabel(View view, String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = findLabel(group.getChildAt(i), label);
                if (result != null) return result;
            }
        }
        return null;
    }

    private void previews(int layout, int theme, String mode) throws Exception {
        var host = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        host.setTheme(theme);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        var prefs = host.getSharedPreferences("previews", 0);
        field.set(null, prefs);
        prefs.edit().clear().putString("theme_mode", mode).apply();
        var original = prefs.getAll();
        host.setContentView(layout);
        host.findViewById(R.id.card_developer_options).setVisibility(View.VISIBLE);
        BlockPreviews.bind(host);
        assertTrue(host.findViewById(R.id.btn_dev_preview_blocks).performClick());
        var main = shadowOf(Looper.getMainLooper());
        main.idleFor(Duration.ofMillis(600));
        Dialog menu = ShadowDialog.getLatestDialog();
        View root = menu.getWindow().getDecorView();
        int[] labels = {
            R.string.startup_internet,
            R.string.startup_security,
            R.string.startup_account,
            R.string.startup_cloud,
            R.string.startup_database,
            R.string.startup_service,
            R.string.startup_vps,
            R.string.preview_timeout,
            R.string.new_database,
            R.string.ban_title,
            R.string.region_blocked_title,
            R.string.preview_device_block,
            R.string.preview_debugging,
            R.string.preview_security,
            R.string.preview_maintenance,
            R.string.preview_overload,
            R.string.tutorial_tos_title,
            R.string.praetor_update_title,
            R.string.preview_version
        };
        for (int label : labels) {
            String name = host.getString(label);
            View row = findLabel(root, name);
            assertNotNull(name, row);
            while (!row.isClickable()) row = (View) row.getParent();
            assertTrue(name, row.performClick());
            main.idleFor(Duration.ofMillis(600));
            Dialog sample = ShadowDialog.getLatestDialog();
            assertNotSame(menu, sample);
            assertTrue(name, sample.isShowing());
            View panel = sample.getWindow().getDecorView();
            if (label != R.string.new_database) {
                assertNotNull(name, findLabel(panel, host.getString(R.string.preview_only)));
            }
            if (label == R.string.region_blocked_title) {
                assertEquals(View.GONE, panel.findViewById(R.id.bannedHwidText).getVisibility());
            }
            View close = panel.findViewById(R.id.preview_close);
            if (close != null) assertTrue(close.performClick());
            else sample.dismiss();
            assertFalse(name, sample.isShowing());
            assertTrue(menu.isShowing());
            assertNull(shadowOf(host).getNextStartedActivity());
            assertEquals(original, prefs.getAll());
        }
        menu.dismiss();
    }

    @Test
    public void previewClassic() throws Exception {
        previews(R.layout.activity_settings, R.style.Theme_KodaNetwork, "dark");
    }

    @Test
    public void previewMaterial() throws Exception {
        previews(R.layout.activity_settings_m3, R.style.Theme_KodaNetwork_Material3, "light");
    }
}
