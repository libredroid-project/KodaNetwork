/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.AnimHelper;

/**
 * Remembers which home icon opened a screen and, when that screen closes,
 * collapses its snapshot back into the very same icon. The launch is the
 * symmetric scale-up animation; the exit runs in a tiny translucent activity
 * so the home screen is visible underneath while the card shrinks.
 */
public final class OriginTransition {

    private static final String EXTRA_LEFT = "koda_origin_left";
    private static final String EXTRA_TOP = "koda_origin_top";
    private static final String EXTRA_RIGHT = "koda_origin_right";
    private static final String EXTRA_BOTTOM = "koda_origin_bottom";
    private static final String EXTRA_KIND = "koda_origin_kind";

    public interface HomeReturn {
        void onOriginReturn(String kind, View origin);
    }

    private static final WeakHashMap<Activity, Boolean> EXITING = new WeakHashMap<>();
    private static WeakReference<HomeReturn> home = new WeakReference<>(null);
    private static WeakReference<View> originView = new WeakReference<>(null);

    private static Bitmap pendingBitmap;
    private static Rect pendingOrigin;
    private static String pendingKind = "generic";

    private OriginTransition() {
    }

    public static void attachHome(HomeReturn listener) {
        home = new WeakReference<>(listener);
    }

    /** stores the source icon rectangle (screen coordinates) on the launch intent. */
    public static void putOrigin(Intent intent, View source,
                                 int startX, int startY, int width, int height) {
        if (intent == null || source == null || width <= 0 || height <= 0) return;
        if (!source.isAttachedToWindow() || source.getWindowToken() == null) return;
        int[] loc = new int[2];
        source.getLocationOnScreen(loc);
        int left = loc[0] + startX;
        int top = loc[1] + startY;
        intent.putExtra(EXTRA_LEFT, left);
        intent.putExtra(EXTRA_TOP, top);
        intent.putExtra(EXTRA_RIGHT, left + width);
        intent.putExtra(EXTRA_BOTTOM, top + height);
        intent.putExtra(EXTRA_KIND, originKind(source));
        originView = new WeakReference<>(source);
    }

    private static String originKind(View source) {
        int id = source.getId();
        if (id == R.id.btn_notifications) return "bell";
        if (id == R.id.btn_settings) return "gear";
        if (id == R.id.btn_more) return "more";
        if (id == R.id.fab_add) return "dock";
        if (id == R.id.iv_server_icon) return "server";
        return "generic";
    }

    /** called from Activity.finish(); returns true when the exit overlay is taking over. */
    public static boolean beginExit(Activity activity) {
        if (activity == null) return false;
        if (EXITING.containsKey(activity)) return false;
        Intent intent = activity.getIntent();
        if (intent == null || !intent.hasExtra(EXTRA_LEFT)) return false;
        if (activity.isFinishing() || activity.isDestroyed()) return false;
        if (!AnimHelper.isAnimationsEnabled(activity)) return false;
        int left = intent.getIntExtra(EXTRA_LEFT, 0);
        int top = intent.getIntExtra(EXTRA_TOP, 0);
        int right = intent.getIntExtra(EXTRA_RIGHT, 0);
        int bottom = intent.getIntExtra(EXTRA_BOTTOM, 0);
        if (right <= left || bottom <= top) return false;
        Rect origin = new Rect(left, top, right, bottom);
        String kind = intent.getStringExtra(EXTRA_KIND);
        if (kind == null) kind = "generic";
        EXITING.put(activity, Boolean.TRUE);
        captureAndLaunch(activity, origin, kind);
        return true;
    }

    private static void captureAndLaunch(Activity activity, Rect origin, String kind) {
        View decor = activity.getWindow().getDecorView();
        int w = decor.getWidth();
        int h = decor.getHeight();
        if (w <= 0 || h <= 0) {
            finishPlain(activity);
            return;
        }
        final Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            finishPlain(activity);
            return;
        }
        try {
            PixelCopy.request(activity.getWindow(), bitmap, result -> {
                if (result != PixelCopy.SUCCESS) {
                    bitmap.recycle();
                    finishPlain(activity);
                    return;
                }
                pendingBitmap = bitmap;
                pendingOrigin = origin;
                pendingKind = kind;
                try {
                    Intent overlay = new Intent(activity, OriginExitActivity.class);
                    overlay.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    activity.startActivity(overlay);
                    activity.overridePendingTransition(0, 0);
                } catch (Throwable t) {
                    bitmap.recycle();
                    pendingBitmap = null;
                    pendingOrigin = null;
                }
                finishPlain(activity);
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) {
            bitmap.recycle();
            if (pendingBitmap == bitmap) pendingBitmap = null;
            finishPlain(activity);
        }
    }

    private static void finishPlain(Activity activity) {
        activity.finish();
        activity.overridePendingTransition(0, 0);
    }

    static Bitmap takePendingBitmap() {
        Bitmap b = pendingBitmap;
        pendingBitmap = null;
        return b;
    }

    static Rect takePendingOrigin() {
        Rect r = pendingOrigin;
        pendingOrigin = null;
        return r;
    }

    static String takePendingKind() {
        String k = pendingKind;
        pendingKind = "generic";
        return k;
    }

    static void notifyExitFinished(String kind) {
        HomeReturn listener = home != null ? home.get() : null;
        View origin = originView != null ? originView.get() : null;
        originView = new WeakReference<>(null);
        if (listener != null) listener.onOriginReturn(kind == null ? "generic" : kind, origin);
    }
}
