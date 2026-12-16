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
package eu.kodanetwork.mchost;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import eu.kodanetwork.mchost.ui.ScreensaverActivity;

public class App extends Application implements Application.ActivityLifecycleCallbacks {
    private static App instance;
    private Handler afkHandler = new Handler(Looper.getMainLooper());
    private int activeActivities = 0;
    private Activity currentActivity;
    private final java.util.Map<Activity, eu.kodanetwork.mchost.ui.OnlineFeatures> onlineFeatures =
            new java.util.IdentityHashMap<>();

    private static SharedPreferences cachedPrefs;

    /**
     * app extensions can bring language packs. wrapping the base context here
     * makes every resource lookup resolve through the active pack, with the app
     * language as fallback.
     */
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(widgetProcess() ? base : eu.kodanetwork.mchost.extension.ExtensionLanguagePacks.wrap(base));
    }

    private static boolean widgetProcess() {
        return android.os.Build.VERSION.SDK_INT >= 28 && Application.getProcessName().endsWith(":widgetProvider");
    }

    public static SharedPreferences getPrefs(Context context) {
        if (cachedPrefs != null) {
            return cachedPrefs;
        }
        try {
            MasterKey masterKey = new MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build();
            cachedPrefs = EncryptedSharedPreferences.create(
                    context,
                    "koda_settings_enc",
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            );
            return cachedPrefs;
        } catch (java.security.GeneralSecurityException se) {
            // a keystore error here is usually a broken rom or storage, not tampering,
            // so it only gets logged and the fallback prefs below carry on
            android.util.Log.e("KodaNetwork", "Security Warning: Falling back to unencrypted SharedPreferences (KeyStore error)", se);
            if (Looper.myLooper() == Looper.getMainLooper()) {
                android.widget.Toast.makeText(context, "Security Warning: Device does not support encrypted storage.", android.widget.Toast.LENGTH_LONG).show();
            }
            cachedPrefs = context.getSharedPreferences("koda_settings_enc_fallback", Context.MODE_PRIVATE);
            return cachedPrefs;
        } catch (Exception e) {
            android.util.Log.e("KodaNetwork", "Security Warning: Falling back to unencrypted SharedPreferences", e);
            if (Looper.myLooper() == Looper.getMainLooper()) {
                android.widget.Toast.makeText(context, "Security Warning: Device does not support encrypted storage.", android.widget.Toast.LENGTH_LONG).show();
            }
            cachedPrefs = context.getSharedPreferences("koda_settings_enc_fallback", Context.MODE_PRIVATE);
            return cachedPrefs;
        }
    }

    private Runnable afkRunnable = new Runnable() {
        @Override
        public void run() {
            if (activeActivities > 0 && currentActivity != null && !(currentActivity instanceof ScreensaverActivity) 
                && !(currentActivity instanceof eu.kodanetwork.mchost.ui.CreateServerActivity)) {
                SharedPreferences prefs = getPrefs(App.this);
                String style = prefs.getString("afk_style", "squares");
                if (!"off".equals(style)) {
                    Intent intent = new Intent(currentActivity, ScreensaverActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    startActivity(intent);
                }
            }
        }
    };

    private boolean isColdStart = true;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        if (widgetProcess()) return;
        
        SharedPreferences prefs = getPrefs(this);
        applyLanguage(this, prefs.getString("language", "system"));
        
        registerActivityLifecycleCallbacks(this);
        eu.kodanetwork.mchost.util.DevOverlayManager.getInstance().init(this);

        androidx.lifecycle.ProcessLifecycleOwner.get().getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
            @Override
            public void onStart(@NonNull androidx.lifecycle.LifecycleOwner owner) {
                boolean wasCold = isColdStart;
                isColdStart = false;

                if (wasCold) {
                    if (eu.kodanetwork.mchost.util.BiometricHelper.isBioEnabledFor(App.this, "bio_on_cold_start")) {
                        eu.kodanetwork.mchost.util.BiometricHelper.startAuthStandalone(App.this, true);
                    }
                } else {
                    if (eu.kodanetwork.mchost.util.BiometricHelper.isBioEnabledFor(App.this, "bio_on_resume")) {
                        eu.kodanetwork.mchost.util.BiometricHelper.startAuthStandalone(App.this, true);
                    }
                }
            }
        });
    }

    public static void resetAfkTimer() {
        if (instance != null) instance.doResetAfkTimer();
    }

    private void doResetAfkTimer() {
        afkHandler.removeCallbacks(afkRunnable);
        SharedPreferences prefs = getPrefs(App.this);
        String style = prefs.getString("afk_style", "squares");
        if (!"off".equals(style)) {
            int timeoutMins = prefs.getInt("afk_timeout", 1);
            afkHandler.postDelayed(afkRunnable, timeoutMins * 60 * 1000L);
        }
    }

    public static void applyLanguage(Context context, String languageCode) {
        if ("system".equals(languageCode) || languageCode == null || languageCode.isEmpty()) {
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.getEmptyLocaleList());
            return;
        }
        androidx.core.os.LocaleListCompat appLocale = androidx.core.os.LocaleListCompat.forLanguageTags(languageCode);
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(appLocale);
    }

    @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        eu.kodanetwork.mchost.util.ButtonMetrics.install(activity);
    }
    @Override public void onActivityStarted(@NonNull Activity activity) {
        eu.kodanetwork.mchost.ui.ActionMotion.install(activity.getWindow());
        activeActivities++;
        onlineFeatures.put(activity, new eu.kodanetwork.mchost.ui.OnlineFeatures(activity));
        eu.kodanetwork.mchost.service.KodaServerService.appIsForeground = true;
        if (activeActivities == 1) doResetAfkTimer();
        // These layouts own their system bar insets, colors and typography.
        if (eu.kodanetwork.mchost.ui.WebsiteDesign.isActive(activity)) return;
        if (eu.kodanetwork.mchost.util.MonoSkinHelper.isMonoEnabled(activity)) {
            android.view.View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (decor != null) {
                decor.postDelayed(() -> eu.kodanetwork.mchost.util.MonoSkinHelper.applyToView(
                        activity, decor, false), 250);
            }
        }

        try {
            android.view.View root = ((android.view.ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
            if (root != null && root.getBackground() instanceof android.graphics.drawable.ColorDrawable) {
                int color = ((android.graphics.drawable.ColorDrawable) root.getBackground()).getColor();
                android.view.Window w = activity.getWindow();
                w.setBackgroundDrawable(root.getBackground());
                w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
                
                boolean isLight = androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.5;
                androidx.core.view.WindowInsetsControllerCompat controller = new androidx.core.view.WindowInsetsControllerCompat(w, w.getDecorView());
                controller.setAppearanceLightStatusBars(isLight);
                controller.setAppearanceLightNavigationBars(isLight);
                
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false);
                
                androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                    androidx.core.graphics.Insets sysBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
                    androidx.core.graphics.Insets tappable = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.tappableElement());
                    
                    boolean isGesture = sysBars.bottom > 0 && tappable.bottom < sysBars.bottom;
                    
                    if (android.os.Build.VERSION.SDK_INT >= 28) {
                        w.setNavigationBarDividerColor(android.graphics.Color.TRANSPARENT);
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        // no grey system scrim behind the gesture handle
                        w.setNavigationBarContrastEnforced(false);
                    }
                    if (isGesture) {
                        w.setNavigationBarColor(0xFF241C18);
                        android.view.View bottomBar = activity.findViewById(activity.getResources().getIdentifier("main_bottom_bar", "id", activity.getPackageName()));
                        if (bottomBar != null) {
                            bottomBar.setPadding(bottomBar.getPaddingLeft(), 0, bottomBar.getPaddingRight(), sysBars.bottom);
                            v.setPadding(0, sysBars.top, 0, 0);
                        } else {
                            v.setPadding(0, sysBars.top, 0, sysBars.bottom);
                        }
                    } else {
                        w.setNavigationBarColor(0xFF241C18);
                        v.setPadding(0, sysBars.top, 0, sysBars.bottom);
                    }
                    return insets;
                });
            }
        } catch (Exception ignored) {}
    }
    @Override public void onActivityResumed(@NonNull Activity activity) {
        currentActivity = activity;
        doResetAfkTimer();
        eu.kodanetwork.mchost.util.ChineseDictionaryHelper.applyToActivity(activity);
        // extension contributions: language pack texts + contributed UI tweaks
        eu.kodanetwork.mchost.extension.ExtensionLanguagePacks.overlay(activity);
        eu.kodanetwork.mchost.extension.ExtensionUiTweaks.applyToActivity(activity);
    }
    @Override public void onActivityPaused(@NonNull Activity activity) {
        if (currentActivity == activity) currentActivity = null;
        if (!getPrefs(activity).getBoolean("animations_enabled", true)) {
            activity.overridePendingTransition(0, 0);
        }
    }
    @Override public void onActivityStopped(@NonNull Activity activity) {
        eu.kodanetwork.mchost.ui.OnlineFeatures controls = onlineFeatures.remove(activity);
        if (controls != null) controls.stop();
        activeActivities--;
        if (activeActivities == 0) {
            eu.kodanetwork.mchost.service.KodaServerService.appIsForeground = false;
            afkHandler.removeCallbacks(afkRunnable);
        }
    }
    @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {}
    @Override public void onActivityDestroyed(@NonNull Activity activity) {}
}
