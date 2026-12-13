// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static eu.kodanetwork.mchost.ui.BootState.Check;

import static org.junit.Assert.*;

import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

import java.io.*;
import java.time.Duration;
import java.util.ArrayList;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BootLayoutTest {
    AppCompatActivity a;
    FrameLayout root;
    boolean online = true, finished;
    StartupGate gate;
    ArrayList<StartupGate.Attempt> attempts = new ArrayList<>();

    void idle(long ms) {
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    @Before
    public void init() throws Exception {
        a = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        a.setTheme(R.style.Theme_KodaNetwork_Launcher);
        var prefs = a.getSharedPreferences("boot-test", 0);
        var f = App.class.getDeclaredField("cachedPrefs");
        f.setAccessible(true);
        f.set(null, prefs);
        prefs.edit().clear().putBoolean("animations_enabled", false).apply();
        View background = new View(a);
        background.setBackgroundColor(Color.MAGENTA);
        a.setContentView(background);
        root = a.findViewById(android.R.id.content);
        gate = new StartupGate(a, () -> online, attempts::add, () -> finished = true);
    }

    void save(View v, String name, int width, int h) throws Exception {
        v.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, width, h);
        Bitmap bm = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(bm));
        try (var stream =
                new FileOutputStream(
                        new File(
                                System.getProperty("koda.preview.dir"), "boot-" + name + ".png"))) {
            bm.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    void send(StartupGate.Attempt target, Check skip) {
        for (Check c : Check.values()) if (c != skip && c != Check.INTERNET) target.report(c, true);
        idle(100);
    }

    @After
    public void cleanup() {
        if (!finished) gate.dispose();
    }

    @Test
    public void responsive() throws Exception {
        gate.resume();
        idle(40);
        save(root, "normal", 390, 820);
        save(root, "small", 320, 630);
        save(root, "wide", 720, 340);
        send(attempts.get(0), Check.VPS);
        idle(4200);
        assertFalse(finished);
        assertEquals(2, root.getChildCount());
        attempts.get(0).report(Check.VPS, true);
        idle(50);
        assertTrue(finished);
        assertEquals(1, root.getChildCount());
    }

    @Test
    public void startsOffline() {
        online = false;
        gate.resume();
        idle(400);
        assertEquals(1, attempts.size());
        assertFalse(finished);
        assertTrue(gate.offline());
        send(attempts.get(0), Check.DEVICE);
        assertFalse(finished);
        attempts.get(0).report(Check.DEVICE, true);
        idle(100);
        assertTrue(finished);
    }

    @Test
    public void reconnectDuringStartup() {
        online = false;
        gate.resume();
        idle(100);
        online = true;
        gate.connectivityChanged();
        idle(50);
        assertEquals(2, attempts.size());
        assertFalse(gate.offline());
        send(attempts.get(0), null);
        assertFalse(finished);
        send(attempts.get(1), Check.ACCOUNT);
        assertFalse(finished);
        attempts.get(1).report(Check.ACCOUNT, true);
        idle(10);
        assertTrue(finished);
    }

    @Test
    public void timeoutAndLateResult() throws Exception {
        gate.resume();
        var old = attempts.get(0);
        send(old, Check.ACCOUNT);
        idle(19000);
        assertFalse(finished);
        Dialog sheet = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(sheet.isShowing());
        View retry = find(sheet.getWindow().getDecorView(), a.getString(R.string.devices_retry));
        assertNotNull(retry);
        retry.performClick();
        idle(50);
        assertEquals(2, attempts.size());
        send(attempts.get(1), Check.ACCOUNT);
        old.report(Check.ACCOUNT, true);
        idle(100);
        assertFalse(finished);
        attempts.get(1).report(Check.ACCOUNT, true);
        idle(10);
        assertTrue(finished);
    }

    @Test
    public void pausedAndDestroyed() throws Exception {
        gate.resume();
        gate.pause();
        send(attempts.get(0), null);
        assertFalse(finished);
        gate.dispose();
        idle(50);
        assertFalse(finished);
    }

    @Test
    public void motionAndReveal() throws Exception {
        gate.dispose();
        BootView view = new BootView(a, true);
        root.addView(view);
        save(root, "initial", 390, 820);
        view.setProgress(R.string.startup_account, 4);
        var phase = BootView.class.getDeclaredField("extension");
        phase.setAccessible(true);
        var motion = BootView.class.getDeclaredField("motion");
        motion.setAccessible(true);
        motion.setBoolean(view, true);
        int n = 0;
        for (float t : new float[] {0f, .5f, 1f, .5f, 0f}) {
            phase.setFloat(view, t);
            save(root, "motion" + (++n), 390, 820);
        }
        var aperture = BootView.class.getDeclaredField("radius");
        aperture.setAccessible(true);
        aperture.setFloat(view, 100f);
        save(root, "opening", 390, 820);
        view.reveal(() -> finished = true);
        idle(550);
        assertTrue(finished);
    }

    private void failure(Check check, int message, boolean canContinue) throws Exception {
        gate.resume();
        var attempt = attempts.get(0);
        send(attempt, check);
        attempt.report(check, false);
        idle(640);
        Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        assertFalse(finished);
        View decor = dialog.getWindow().getDecorView();
        assertNotNull(find(decor, a.getString(message)));
        assertNotNull(find(decor, a.getString(R.string.devices_retry)));
        assertEquals(canContinue, find(decor, a.getString(R.string.startup_continue)) != null);
        save(decor, "failure-" + check.name(), 390, 820);
    }

    @Test
    public void deviceUnavailable() throws Exception {
        failure(Check.DEVICE, R.string.startup_security_help, false);
    }

    @Test
    public void accountUnavailable() throws Exception {
        failure(Check.ACCOUNT, R.string.startup_account_help, false);
    }

    @Test
    public void cloudUnavailable() throws Exception {
        failure(Check.CLOUD, R.string.startup_cloud_help, false);
    }

    @Test
    public void databaseUnavailable() throws Exception {
        failure(Check.DATABASE, R.string.startup_database_help, true);
    }

    @Test
    public void serviceUnavailable() throws Exception {
        failure(Check.SERVICE, R.string.startup_service_help, false);
    }

    @Test
    public void vpsUnavailable() throws Exception {
        failure(Check.VPS, R.string.startup_vps_help, true);
    }

    @Test
    public void optionalFailureRequiresAnExplicitChoice() throws Exception {
        gate.resume();
        var attempt = attempts.get(0);
        send(attempt, Check.VPS);
        attempt.report(Check.VPS, false);
        idle(400);
        assertFalse(finished);
        Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        View proceed =
                find(dialog.getWindow().getDecorView(), a.getString(R.string.startup_continue));
        assertNotNull(proceed);
        proceed.performClick();
        idle(100);
        assertTrue(finished);
    }

    @Test
    public void logoBoundsAndLaunchFrame() throws Exception {
        gate.dispose();
        BootView view = new BootView(a, true);
        view.measure(
                View.MeasureSpec.makeMeasureSpec(384, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 384, 800);
        Bitmap frame = Bitmap.createBitmap(384, 800, Bitmap.Config.ARGB_8888);
        var extension = BootView.class.getDeclaredField("extension");
        extension.setAccessible(true);
        Bitmap first = null;
        for (float t : new float[] {0f, 0.5f, 1f, 0.5f, 0f}) {
            extension.setFloat(view, t);
            view.draw(new Canvas(frame));
            int gold = 0;
            int minX = 384, minY = 800, maxX = 0, maxY = 0;
            for (int y = 0; y < 800; y++)
                for (int x = 0; x < 384; x++) {
                    int c = frame.getPixel(x, y);
                    if (Color.red(c) > Color.blue(c) + 40) {
                        gold++;
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                    }
                }
            if (t == 0f) {
                assertEquals(0, gold);
                if (first == null) first = frame.copy(Bitmap.Config.ARGB_8888, false);
                else assertTrue(first.sameAs(frame));
            } else {
                assertTrue(gold > 0);
                assertTrue(minX >= 107 && minY >= 315 && maxX <= 276 && maxY <= 484);
                if (t == 1f) assertTrue(minX <= 108 && minY <= 316 && maxX >= 275 && maxY >= 483);
                else assertTrue(minX > 110 && minY > 318 && maxX < 273 && maxY < 481);
            }
        }
        var drawable = a.getDrawable(R.drawable.koda_splash_icon);
        drawable.setBounds(48, 256, 336, 544);
        frame.eraseColor(a.getColor(R.color.koda_startup_background));
        drawable.draw(new Canvas(frame));
        for (int x = 0; x < 384; x++)
            for (int y = 0; y < 800; y++) {
                int c = frame.getPixel(x, y);
                assertTrue(Color.red(c) <= Color.blue(c) + 40);
            }
        assertTrue(Color.red(frame.getPixel(192, 400)) > 160);
    }

    @Test
    public void networkLossBeforeCompletion() throws Exception {
        gate.resume();
        send(attempts.get(0), Check.CLOUD);
        online = false;
        gate.connectivityChanged();
        idle(50);
        assertTrue(finished);
    }

    private View find(View v, String text) {
        if (v instanceof TextView tv && tv.getText().toString().equals(text)) return tv;
        if (v instanceof ViewGroup g)
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = find(g.getChildAt(i), text);
                if (r != null) return r;
            }
        return null;
    }
}
