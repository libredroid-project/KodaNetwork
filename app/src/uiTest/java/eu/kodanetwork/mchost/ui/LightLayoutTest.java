// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.shape.MaterialShapeDrawable;

import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.ui.widget.SegmentedSlider;
import eu.kodanetwork.mchost.util.KodaVersionWheel;
import eu.kodanetwork.mchost.util.Material3ThemeHelper;
import eu.kodanetwork.mchost.util.ThemeHelper;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, qualifiers = "en-w390dp-h820dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LightLayoutTest {
    private AppCompatActivity host;
    private SharedPreferences prefs;

    @Before public void setup() throws Exception {
        host = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        host.setTheme(R.style.Theme_KodaNetwork);
        var field = App.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        prefs = host.getSharedPreferences("light-test", 0);
        field.set(null, prefs);
        prefs.edit().clear().putString("theme_mode", "light").commit();
    }

    static int surface(View view, int parent) {
        Drawable bg = view.getBackground();
        if (bg != null) bg = bg.getCurrent();
        ColorStateList colors = view.getBackgroundTintList();
        if (view instanceof CardView card) colors = card.getCardBackgroundColor();
        if (colors == null && bg instanceof GradientDrawable shape) colors = shape.getColor();
        if (colors == null && bg instanceof MaterialShapeDrawable shape) colors = shape.getFillColor();
        int fill = Color.TRANSPARENT;
        if (colors != null) fill = colors.getColorForState(view.getDrawableState(), colors.getDefaultColor());
        else if (bg instanceof ColorDrawable swatch) fill = swatch.getColor();
        return ColorUtils.compositeColors(fill, parent);
    }

    private String label(View view) {
        if (view.getId() > 0) {
            try {
                return host.getResources().getResourceEntryName(view.getId());
            } catch (Resources.NotFoundException ignored) {
                // Android also assigns generated IDs to some internal controls.
            }
        }
        return view.getClass().getSimpleName();
    }

    private void check(View view, int backdrop, List<String> failures, String name) {
        // The slider draws its selection on a canvas. MainLayoutTest checks the rendered pixels.
        if (view instanceof SegmentedSlider) return;
        int base = surface(view, backdrop);
        if (view instanceof TextView text) {
            int foreground = text.getCurrentTextColor();
            if (Color.alpha(foreground) > 0 && ColorUtils.calculateContrast(foreground, base) < 4.5) {
                failures.add(String.format(Locale.ROOT, "%s %s: #%08x on #%08x",
                        name, label(view), foreground, base));
            }
        }
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) check(group.getChildAt(i), base, failures, name);
    }

    @Test public void lightLayoutsHaveReadableText() throws Exception {
        File dir = new File("src/main/res/layout");
        if (!dir.exists()) dir = new File("app/src/main/res/layout");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".xml"));
        assertNotNull(dir.getAbsolutePath(), files);
        assertTrue(files.length > 0);
        Arrays.sort(files);
        List<String> failures = new ArrayList<>();
        for (File file : files) {
            String name = file.getName().replace(".xml", "");
            boolean m3 = name.endsWith("_m3");
            prefs.edit().putBoolean("dev_material3_enabled", m3).putString("m3_color_mode", "custom").commit();
            if (m3) Material3ThemeHelper.applyTheme(host);
            else host.setTheme(R.style.Theme_KodaNetwork);
            int layout = R.layout.class.getField(name).getInt(null);
            FrameLayout frame = new FrameLayout(host);
            host.getLayoutInflater().inflate(layout, frame, true);
            ThemeHelper.applyToView(frame, true, 0xffff6b00, false);
            check(frame, 0xfff5f5f5, failures, name);
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    @Test public void serverSettingsKeepTheirTypefaceAndApplyLightImmediately() {
        host.setContentView(R.layout.activity_server_detail);
        TextView label = host.findViewById(R.id.tv_start_jar);
        var originalFont = label.getTypeface();
        ThemeHelper.apply(host);
        int color = label.getCurrentTextColor();
        assertTrue(ColorUtils.calculateContrast(color, Color.WHITE) >= 4.5);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(450));
        assertEquals(color, label.getCurrentTextColor());
        assertEquals(originalFont, label.getTypeface());
        assertEquals(0f, label.getLetterSpacing(), .001f);
    }

    @Test public void consoleMessagesAndSyntaxColorsRemainReadable() {
        int surface = host.getColor(R.color.card_inset_light);
        for (String line : List.of("ERROR", "WARN", "> command", "Done (", "  ─", "INFO")) {
            assertTrue(line, ColorUtils.calculateContrast(ServerDetailActivity.logColor(line, true), surface) >= 4.5);
        }
        SpannableString code = new SpannableString("port: 25565\nflag: true\nname: \"Test\" # comment");
        FileEditorActivity.syntaxHighlight(code, true);
        ForegroundColorSpan[] colors = code.getSpans(0, code.length(), ForegroundColorSpan.class);
        assertEquals(7, colors.length);
        for (ForegroundColorSpan span : colors) {
            assertTrue(ColorUtils.calculateContrast(span.getForegroundColor(), surface) >= 4.5);
        }
    }

    @Test public void versionWheelUsesLightFadesAndReadableRows() throws Exception {
        KodaVersionWheel.show(host, List.of("1.21", "1.20.1", "1.12.2"), Map.of(), "1.20.1", "Version", null);
        Dialog dialog = ShadowDialog.getLatestDialog();
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
            MainLayoutTest images = new MainLayoutTest();
            images.a = host;
            images.save(dialog.getWindow().getDecorView(), 390, 810, "light-version-wheel");
            FrameLayout frame = dialog.findViewById(R.id.vw_wheel_frame);
            RecyclerView wheel = (RecyclerView) frame.getChildAt(0);
            assertEquals(3, wheel.getChildCount());
            for (int i = 0; i < wheel.getChildCount(); i++) {
                TextView row = (TextView) wheel.getChildAt(i);
                assertTrue(ColorUtils.calculateContrast(row.getCurrentTextColor(), Color.WHITE) >= 4.5);
                assertEquals("1.20.1".contentEquals(row.getText()),
                        row.getCurrentTextColor() == host.getColor(R.color.slider_active_light));
            }
            int[] top = ((GradientDrawable) frame.getChildAt(1).getBackground()).getColors();
            int[] bottom = ((GradientDrawable) frame.getChildAt(2).getBackground()).getColors();
            assertEquals(Color.WHITE, top[0]);
            assertEquals(0, Color.alpha(top[1]));
            assertEquals(0, Color.alpha(bottom[0]));
            assertEquals(Color.WHITE, bottom[1]);
        } finally {
            dialog.dismiss();
        }
    }
}
