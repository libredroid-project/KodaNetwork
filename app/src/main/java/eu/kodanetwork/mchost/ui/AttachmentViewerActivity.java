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
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import eu.kodanetwork.mchost.R;

/**
 * opens a support attachment inside the app: images, videos, text and logs,
 * PDFs and zip/jar listings. no browser, no external player.
 */
public class AttachmentViewerActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "ATTACH_URL";
    public static final String EXTRA_NAME = "ATTACH_NAME";
    public static final String EXTRA_MIME = "ATTACH_MIME";

    private static final long MAX_BYTES = 20L * 1024L * 1024L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String url;
    private String name;
    private String mime;
    private FrameLayout content;

    public static void open(Activity from, String url, String name, String mime) {
        if (from == null || url == null || url.isEmpty()) return;
        Intent intent = new Intent(from, AttachmentViewerActivity.class);
        intent.putExtra(EXTRA_URL, url);
        intent.putExtra(EXTRA_NAME, name == null ? "" : name);
        intent.putExtra(EXTRA_MIME, mime == null ? "" : mime);
        from.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        url = getIntent().getStringExtra(EXTRA_URL);
        name = getIntent().getStringExtra(EXTRA_NAME);
        mime = getIntent().getStringExtra(EXTRA_MIME);
        if (url == null || url.isEmpty()) {
            finish();
            return;
        }
        if (mime == null || mime.isEmpty()) mime = guessMime(url);
        if (name == null || name.isEmpty()) name = lastSegment(url);

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
        }
        androidx.core.view.WindowInsetsControllerCompat bars =
                androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF050505);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF050505);
        top.setPadding(dp(8), dp(6), dp(16), dp(6));
        ImageButton back = new ImageButton(this);
        back.setBackgroundResource(resolveRipple());
        back.setImageResource(R.drawable.ic_back_custom);
        back.setColorFilter(0xFFFFFFFF);
        back.setContentDescription(getString(R.string.back));
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(14f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        title.setPadding(dp(10), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        if (mime.startsWith("video/")) {
            playVideo();
        } else {
            showLoading();
            new Thread(this::downloadAndRender, "KodaAttachment").start();
        }
    }

    private void playVideo() {
        VideoView video = new VideoView(this);
        video.setBackgroundColor(Color.BLACK);
        MediaController controls = new MediaController(this);
        controls.setAnchorView(video);
        video.setMediaController(controls);
        ProgressBar spinner = spinner();
        content.addView(video, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(spinner, centered());
        video.setOnPreparedListener(mp -> {
            spinner.setVisibility(View.GONE);
            video.start();
        });
        video.setOnErrorListener((mp, what, extra) -> {
            spinner.setVisibility(View.GONE);
            showError();
            return true;
        });
        try {
            video.setVideoURI(Uri.parse(url));
        } catch (Exception e) {
            showError();
        }
    }

    private void downloadAndRender() {
        byte[] data = download(url);
        main.post(() -> {
            if (data == null) {
                showError();
            } else {
                render(data);
            }
        });
    }

    private void render(byte[] data) {
        content.removeAllViews();
        String cleanMime = mime == null ? "" : mime.toLowerCase(java.util.Locale.ROOT);
        if (cleanMime.startsWith("image/")) {
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bitmap == null) {
                showError();
                return;
            }
            ImageView image = new ImageView(this);
            image.setImageBitmap(bitmap);
            image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ScrollView scroll = new ScrollView(this);
            scroll.setBackgroundColor(Color.BLACK);
            FrameLayout holder = new FrameLayout(this);
            holder.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scroll.addView(holder);
            content.addView(scroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        if (cleanMime.contains("pdf")) {
            renderPdf(data);
            return;
        }
        if (cleanMime.contains("zip") || cleanMime.contains("java-archive")) {
            showText(zipListing(data), false);
            return;
        }
        if (cleanMime.contains("gzip") || cleanMime.endsWith(".gz")) {
            showText(gunzip(data), false);
            return;
        }
        if (cleanMime.startsWith("text/") || cleanMime.contains("json")
                || cleanMime.contains("xml")) {
            showText(new String(data, StandardCharsets.UTF_8), true);
            return;
        }
        showText(getString(R.string.chat_attachment) + "\n" + name + "\n"
                + (data.length / 1024) + " KB", false);
    }

    private void renderPdf(byte[] data) {
        File file = new File(getCacheDir(), "koda_attachment_" + System.currentTimeMillis() + ".pdf");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        } catch (Exception e) {
            showError();
            return;
        }
        try {
            ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                    file, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer = new PdfRenderer(descriptor);
            int pages = Math.min(renderer.getPageCount(), 30);
            int width = getResources().getDisplayMetrics().widthPixels - dp(24);
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(dp(12), dp(12), dp(12), dp(12));
            for (int i = 0; i < pages; i++) {
                PdfRenderer.Page page = renderer.openPage(i);
                int height = (int) (width * (page.getHeight() / (float) page.getWidth()));
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();
                ImageView image = new ImageView(this);
                image.setImageBitmap(bitmap);
                image.setAdjustViewBounds(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(10);
                column.addView(image, lp);
            }
            renderer.close();
            descriptor.close();
            ScrollView scroll = new ScrollView(this);
            scroll.addView(column);
            content.addView(scroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Exception e) {
            showError();
        }
    }

    private void showText(String text, boolean monospace) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(0xFFE8E0D8);
        view.setTextSize(12f);
        view.setTextIsSelectable(true);
        if (monospace) view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setPadding(dp(14), dp(14), dp(14), dp(24));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        content.removeAllViews();
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private String zipListing(byte[] data) {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            int count = 0;
            while ((entry = zip.getNextEntry()) != null && count < 300) {
                out.append(entry.getName());
                if (entry.getSize() > 0) out.append("  ·  ").append(entry.getSize() / 1024).append(" KB");
                out.append('\n');
                count++;
            }
        } catch (Exception e) {
            return getString(R.string.chat_attachment) + "\n" + name;
        }
        return out.toString();
    }

    private String gunzip(byte[] data) {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(data));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            int total = 0;
            while ((read = gz.read(buffer)) > 0 && total < 1024 * 1024) {
                out.write(buffer, 0, read);
                total += read;
            }
            return out.toString("UTF-8");
        } catch (Exception e) {
            return getString(R.string.chat_attachment) + "\n" + name;
        }
    }

    private byte[] download(String rawUrl) {
        try {
            URL parsed = new URL(rawUrl);
            String protocol = parsed.getProtocol();
            if (!"https".equalsIgnoreCase(protocol) && !"http".equalsIgnoreCase(protocol)) return null;
            String host = parsed.getHost();
            if (host == null || host.isEmpty()) return null;
            if (host.equalsIgnoreCase("localhost") || host.endsWith(".local")) return null;
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isLoopbackAddress() || address.isSiteLocalAddress()
                        || address.isLinkLocalAddress() || address.isAnyLocalAddress()
                        || address.isMulticastAddress()) {
                    return null;
                }
            }
            HttpURLConnection conn = (HttpURLConnection) parsed.openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in == null) return null;
                byte[] buffer = new byte[8192];
                int read;
                long total = 0;
                while ((read = in.read(buffer)) > 0) {
                    total += read;
                    if (total > MAX_BYTES) return null;
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private ProgressBar spinner() {
        ProgressBar bar = new ProgressBar(this);
        bar.setIndeterminate(true);
        return bar;
    }

    private FrameLayout.LayoutParams centered() {
        return new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER);
    }

    private void showLoading() {
        content.removeAllViews();
        ProgressBar bar = spinner();
        content.addView(bar, centered());
    }

    private void showError() {
        content.removeAllViews();
        TextView error = new TextView(this);
        error.setText(getString(R.string.attach_viewer_error));
        error.setTextColor(0xFFB7AE9F);
        error.setTextSize(14f);
        error.setGravity(Gravity.CENTER);
        error.setPadding(dp(24), dp(24), dp(24), dp(24));
        content.addView(error, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private int resolveRipple() {
        android.util.TypedValue value = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true);
        return value.resourceId;
    }

    private String guessMime(String location) {
        String lower = location.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains(".jpg") || lower.contains(".jpeg")) return "image/jpeg";
        if (lower.contains(".png")) return "image/png";
        if (lower.contains(".webp")) return "image/webp";
        if (lower.contains(".mp4")) return "video/mp4";
        if (lower.contains(".mov")) return "video/quicktime";
        if (lower.contains(".webm")) return "video/webm";
        if (lower.contains(".pdf")) return "application/pdf";
        if (lower.contains(".zip")) return "application/zip";
        if (lower.contains(".jar")) return "application/java-archive";
        if (lower.contains(".gz")) return "application/gzip";
        if (lower.contains(".json")) return "application/json";
        if (lower.contains(".xml")) return "application/xml";
        return "text/plain";
    }

    private String lastSegment(String location) {
        try {
            String path = Uri.parse(location).getLastPathSegment();
            return path == null || path.isEmpty() ? getString(R.string.chat_attachment) : path;
        } catch (Exception e) {
            return getString(R.string.chat_attachment);
        }
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
