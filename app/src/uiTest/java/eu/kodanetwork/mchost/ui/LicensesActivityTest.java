// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import static org.junit.Assert.*;
import android.app.Application;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class LicensesActivityTest {
    @Test @Config(qualifiers="en-rUS")
    public void englishStandard() throws Exception { checkAll(false); }

    @Test @Config(qualifiers="de-rDE")
    public void germanMaterial() throws Exception { checkAll(true); }

    @Test @Config(qualifiers="de-rDE")
    public void welcomeLinksOpenBundledDocumentsBeforeConsent() {
        try (var welcome = Robolectric.buildActivity(WelcomeActivity.class).setup()) {
            var activity = welcome.get();
            TextView summary = activity.findViewById(R.id.tv_legal_text);
            android.text.Spanned text = (android.text.Spanned) summary.getText();
            var links = text.getSpans(0, text.length(), android.text.style.ClickableSpan.class);
            assertEquals(2, links.length);
            Set<String> expected = new HashSet<>(Arrays.asList("tos.txt", "privacy.txt"));
            for (var link : links) {
                link.onClick(summary);
                var intent = Shadows.shadowOf(activity).getNextStartedActivity();
                assertEquals(LicensesActivity.class.getName(), intent.getComponent().getClassName());
                String key = intent.getStringExtra(LicensesActivity.EXTRA_DOCUMENT);
                assertTrue(expected.remove(key));
                try (var licenses = Robolectric.buildActivity(LicensesActivity.class, intent).setup()) {
                    ViewGroup top = licenses.get().findViewById(R.id.ll_legal_top_container);
                    View body = top.findViewWithTag(key.replace(".txt", "_de.txt"));
                    assertNotNull(body);
                    assertEquals(View.VISIBLE, body.getVisibility());
                }
            }
            assertFalse(activity.findViewById(R.id.btn_legal_accept).isEnabled());
        }
    }

    private void checkAll(boolean german) throws Exception {
        App.getPrefs(RuntimeEnvironment.getApplication()).edit()
                .putBoolean("dev_material3_enabled", german).commit();
        try (var controller = Robolectric.buildActivity(LicensesActivity.class).setup()) {
            var host = controller.get();
            Set<String> missing = new HashSet<>(Arrays.asList(host.getAssets().list("licenses")));
            for (String key : new String[]{"impressum", "privacy", "tos"})
                assertTrue(missing.remove(key + (german ? ".txt" : "_de.txt")));
            for (int id : new int[]{R.id.ll_legal_top_container, R.id.ll_licenses_container}) {
                ViewGroup group = host.findViewById(id);
                for (int i = 0; i < group.getChildCount(); i++) {
                    ViewGroup row = (ViewGroup)((ViewGroup)group.getChildAt(i)).getChildAt(0);
                    if (row.getChildCount() != 2 || !(row.getChildAt(1) instanceof TextView)) continue;
                    View title = row.getChildAt(0);
                    TextView body = (TextView)row.getChildAt(1);
                    assertTrue(title.performClick());
                    String file = (String)body.getTag();
                    assertTrue(file, missing.remove(file));
                    long end = System.nanoTime() + 5_000_000_000L;
                    while (body.length() == 0 && System.nanoTime() < end) {
                        Thread.sleep(5);
                        Shadows.shadowOf(Looper.getMainLooper()).idle();
                    }
                    assertTrue(file, body.length() > 0);
                    assertFalse(file, body.getText().toString().startsWith("Failed to load"));
                    assertEquals(View.VISIBLE, body.getVisibility());
                    title.performClick();
                    assertEquals(View.GONE, body.getVisibility());
                }
            }
            assertTrue(missing.toString(), missing.isEmpty());
        }
    }
}
