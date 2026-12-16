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
package eu.kodanetwork.mchost.util;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import eu.kodanetwork.mchost.R;

public class PaperMCDownloader {
    private static final String TAG = "PaperMCDownloader";
    private static final String API_BASE_URL = "https://fill.papermc.io/v3/projects/paper";

    public interface DownloadCallback {
        void onProgress(String message);
        void onSuccess(File jarFile);
        void onError(String error);
    }

    public static void downloadLatestPaperMC(Context context,String version,File dir,DownloadCallback callback,
                                             java.util.function.BooleanSupplier active) {
        new Thread(() -> {
            File jar;
            try {
                jar=download(context,version,dir,callback,active);
            } catch (Exception e) {
                if (active.getAsBoolean()) callback.onError(context.getString(R.string.con_paper_error,e.getMessage()));
                return;
            }
            if (active.getAsBoolean()) callback.onSuccess(jar);
        },"PaperDownload").start();
    }

    public static File downloadLatestPaperSync(Context context,String version,File dir,DownloadCallback callback) throws Exception {
        return download(context,version,dir,callback,() -> true);
    }

    private static File download(Context context,String version,File serverDir,DownloadCallback callback,
                                 java.util.function.BooleanSupplier active) throws Exception {
        if (!version.matches("[a-zA-Z0-9._-]+")) throw new java.io.IOException("Invalid Paper version");
        if (callback != null) callback.onProgress(context.getString(R.string.con_version_check, version));
        
        String buildsUrl = API_BASE_URL + "/versions/" + version + "/builds";
        String buildsJson = fetchJson(buildsUrl);
        if (buildsJson == null) {
            throw new Exception(context.getString(R.string.con_paper_error_builds, version));
        }

        JSONArray buildsArray = new JSONArray(buildsJson);
        if (buildsArray.length() == 0) {
            throw new Exception(context.getString(R.string.con_paper_error_no_builds, version));
        }
        
        JSONObject latestBuildObj = buildsArray.getJSONObject(0);
        int latestBuild = latestBuildObj.getInt("id");
        
        String jarFileName = "paper-" + version + "-" + latestBuild + ".jar";
        File targetJar = new File(serverDir, jarFileName);

        if (!active.getAsBoolean()) throw new java.io.InterruptedIOException();
        if (targetJar.isFile() && verify(targetJar,latestBuildObj)) {
            if (callback!=null) callback.onProgress(context.getString(R.string.con_version_current,latestBuild));
            return targetJar;
        }
        if (callback!=null) callback.onProgress(context.getString(R.string.con_paper_download_build,latestBuild));
        String url=latestBuildObj.getJSONObject("downloads").getJSONObject("server:default").getString("url");
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent","KodaHosting/1.0 (contact@kodanetwork.eu)");
        File tmp=File.createTempFile(".paper-",".part",serverDir.getAbsoluteFile().getParentFile());
        try {
            if (conn.getResponseCode()!=200)
                throw new java.io.IOException(context.getString(R.string.con_paper_error_http,conn.getResponseCode()));
            try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(tmp)) {
                byte[] buffer=new byte[65536];
                int n;
                while((n=in.read(buffer))!=-1) {
                    if (!active.getAsBoolean()) throw new java.io.InterruptedIOException();
                    out.write(buffer,0,n);
                }
                out.getFD().sync();
            }
            if (!verify(tmp,latestBuildObj)) throw new java.io.IOException(context.getString(R.string.con_checksum_mismatch));
            commitPaper(tmp,targetJar,active);
        } finally { conn.disconnect(); tmp.delete(); }
        if (callback!=null) callback.onProgress(context.getString(R.string.con_paper_download_done));
        return targetJar;
    }

    static synchronized void commitPaper(File tmp,File target,java.util.function.BooleanSupplier active) throws java.io.IOException {
        if (!active.getAsBoolean()) throw new java.io.InterruptedIOException();
        java.nio.file.Files.move(tmp.toPath(),target.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        File[] obsolete=target.getParentFile().listFiles(f -> !target.equals(f) && f.isFile() &&
                f.getName().matches("paper-[a-zA-Z0-9._-]+-[0-9]+[.]jar"));
        if (obsolete!=null) for (File old:obsolete) old.delete();
    }

    /** sha256 the fill v3 api publishes for the artifact, "" when it is missing. */
    private static String sha256Of(JSONObject build) {
        try {
            JSONObject checksums = build.getJSONObject("downloads")
                    .getJSONObject("server:default").optJSONObject("checksums");
            String sha = checksums != null ? checksums.optString("sha256", "") : "";
            return sha.matches("[0-9a-fA-F]{64}") ? sha.toLowerCase() : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** verifies the finished download against the published sha256. */
    private static boolean verify(File jar, JSONObject build) {
        String expected = sha256Of(build);
        if (expected.isEmpty() || jar.length()==0) return false;
        try {
            return DownloadVerifier.matches(expected, DownloadVerifier.hashHex(jar, "SHA-256"));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * every minecraft version the paper project offers, newest first.
     *
     * this uses the current v3 API (fill.papermc.io). the old api.papermc.io/v2 is sunset and
     * answers HTTP 410, which looked like "no internet" in the UI.
     */
    public static java.util.List<String> fetchPaperVersions() {
        java.util.List<String> versions = new java.util.ArrayList<>();
        String json = fetchJson(API_BASE_URL);
        if (json == null) return versions;
        try {
            // Gson keeps the order of the response, org.json uses a HashMap and would hand the
            // version families back in a random order, old and new mixed together.
            com.google.gson.JsonObject root =
                    com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            com.google.gson.JsonObject families = root.getAsJsonObject("versions");
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> family : families.entrySet()) {
                com.google.gson.JsonArray arr = family.getValue().getAsJsonArray();
                for (int i = 0; i < arr.size(); i++) {
                    String version = arr.get(i).getAsString().trim();
                    // releases only: pre-releases and RCs (1.21.11-rc3) are not what anyone
                    // hosts a world on, and they would land under the "stable" label
                    if (version.isEmpty() || version.contains("-")) continue;
                    versions.add(version);
                }
            }
        } catch (Exception e) {
            return versions;
        }
        // newest first, whatever order the api used for the families
        versions.sort((a, b) -> MinecraftVersion.compare(b, a));
        return versions;
    }

    private static String fetchJson(String urlString) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "KodaHosting/1.0 (contact@kodanetwork.eu)");
            
            if (conn.getResponseCode() != 200) {
                return null;
            }
            
            try (InputStream is = conn.getInputStream()) {
                byte[] buffer = new byte[1024];
                int len;
                StringBuilder sb = new StringBuilder();
                while ((len = is.read(buffer)) != -1) {
                    sb.append(new String(buffer, 0, len));
                }
                return sb.toString();
            }
        } catch (Exception e) {
            Log.e(TAG, "API call failed", e);
            return null;
        }
    }
}
