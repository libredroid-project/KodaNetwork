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
package eu.kodanetwork.mchost.network.supabase;

import android.content.Context;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import eu.kodanetwork.mchost.BuildConfig;
import okhttp3.OkHttpClient;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class SupabaseFunctionsClient {
    private final SupabaseFunctionApi api;
    private final String anonKey;

    public SupabaseFunctionsClient(Context context) {
        String baseUrl = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseUrl();
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            throw new IllegalStateException("SUPABASE_URL missing in BuildConfig");
        }
        if (!baseUrl.endsWith("/")) baseUrl += "/";

        this.anonKey = eu.kodanetwork.mchost.security.PraetorSecurity.getSupabaseKey();
        this.deviceAuth = new HashMap<>();
        this.deviceAuth.put("app_uuid",
                eu.kodanetwork.mchost.App.getPrefs(context).getString("app_uuid", ""));
        this.deviceAuth.put("device_token",
                eu.kodanetwork.mchost.App.getPrefs(context).getString("device_token", ""));
        HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
        logging.setLevel(HttpLoggingInterceptor.Level.BASIC);
        OkHttpClient okHttpClient = new OkHttpClient.Builder().addInterceptor(logging).build();
        Retrofit retrofit = new Retrofit.Builder()
            .baseUrl(baseUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .client(okHttpClient)
            .build();
        this.api = retrofit.create(SupabaseFunctionApi.class);
    }

    /** device auth for the edge functions, since 2026-09-12 the anon key alone is not enough */
    private final Map<String, Object> deviceAuth;

    public ProvisionResponse provisionJava(String userJwt, String arch) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("arch", arch);
        // the function only hands signed URLs to a verified device (and only for
        // allowlisted arch values)
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "provision-java",
            anonKey,
            withBearer(userJwt),
            body
        ).execute();
        if (!response.isSuccessful() || response.body() == null) {
            throw new IOException("provision-java failed: HTTP " + response.code());
        }
        Map<String, Object> map = response.body();
        return new ProvisionResponse(
            str(map.get("signedUrl")),
            str(map.get("checksum")),
            str(map.get("objectPath"))
        );
    }

    /** one short lived signed upload slot for a support chat photo. the bucket no
     *  longer accepts anonymous inserts, this device checked call is the way in. */
    public SupportUploadSlot requestSupportUploadSlot() throws IOException {
        return requestSupportUploadSlot("image/jpeg");
    }

    public SupportUploadSlot requestSupportUploadSlot(String contentType) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("content_type", contentType);
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "support-upload",
            anonKey,
            withBearer(anonKey),
            body
        ).execute();
        if (!response.isSuccessful() || response.body() == null) {
            throw new IOException(extractErrorMsg(response, "support-upload failed: HTTP " + response.code()));
        }
        Map<String, Object> map = response.body();
        return new SupportUploadSlot(str(map.get("upload_url")), str(map.get("public_url")));
    }

    public void createDnsLink(String userJwt, String host, String baseDomain, String target, int port, String type) throws IOException {
        createDnsLink(userJwt, host, baseDomain, target, port, type, "_minecraft");
    }

    public void createDnsLink(String userJwt, String host, String baseDomain, String target, int port, String type, String service) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("host", host);
        body.put("base_domain", baseDomain);
        body.put("target", target);
        body.put("port", port);
        body.put("type", type);
        body.put("service", service);
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "create-dns-link",
            anonKey,
            withBearer(userJwt),
            body
        ).execute();
        if (!response.isSuccessful()) {
            throw new IOException(extractErrorMsg(response, "create-dns-link failed: HTTP " + response.code()));
        }
    }

    /** moves a server to another domain while its own domain is switched off. */
    public void switchDomain(String host, String toDomain, String target, int port, int voicechatPort) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("host", host);
        body.put("to_domain", toDomain);
        body.put("target", target);
        // the device owns these ports, and koda_ports does not know every host
        // (transfers/reinstalls), so hand both over with the request
        if (port > 0) body.put("port", port);
        if (voicechatPort > 0) body.put("voicechat_port", voicechatPort);
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "switch-domain",
            anonKey,
            withBearer(anonKey),
            body
        ).execute();
        if (!response.isSuccessful()) {
            throw new IOException(extractErrorMsg(response, "switch-domain failed: HTTP " + response.code()));
        }
    }

    /** moves a temporarily switched server back to its original domain. */
    public void restoreDomain(String host) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("host", host);
        body.put("restore", true);
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "switch-domain",
            anonKey,
            withBearer(anonKey),
            body
        ).execute();
        if (!response.isSuccessful()) {
            throw new IOException(extractErrorMsg(response, "switch-domain restore failed: HTTP " + response.code()));
        }
    }

    public String deleteDnsLink(String userJwt, String host, String baseDomain) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("host", host);
        body.put("base_domain", baseDomain);
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "delete-dns-link",
            anonKey,
            withBearer(userJwt),
            body
        ).execute();
        
        String result = "HTTP " + response.code();
        if (response.body() != null) {
            result += " Body: " + response.body().toString();
        }
        
        if (!response.isSuccessful()) {
            throw new IOException(extractErrorMsg(response, "delete-dns-link failed: HTTP " + response.code()));
        }
        return result;
    }

    public boolean checkServerName(String userJwt, String host, String baseDomain) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("host", host);
        body.put("base_domain", baseDomain);
        // without the device auth the function answers 401, the checks are free to
        // abuse for anyone with the anon key otherwise
        body.putAll(deviceAuth);
        Response<Map<String, Object>> response = api.callFunction(
            "check-server-name",
            anonKey,
            withBearer(userJwt),
            body
        ).execute();
        
        if (!response.isSuccessful()) {
            throw new IOException(extractErrorMsg(response, "check-server-name failed: HTTP " + response.code()));
        }
        if (response.body() == null) {
            throw new IOException("check-server-name failed: Empty body");
        }
        Map<String, Object> map = response.body();
        return "taken".equals(map.get("status"));
    }

    public int allocatePort(String userJwt, String host, String type) throws IOException {
        Map<String, Object> body = new HashMap<>();
        body.put("host", host);
        body.put("type", type);
        body.putAll(deviceAuth);
        
        Response<Map<String, Object>> response = api.callFunction(
            "allocate-port",
            anonKey,
            withBearer(userJwt),
            body
        ).execute();
        
        if (!response.isSuccessful()) {
            if (response.code() == 409) {
                throw new IOException("ports_exhausted");
            }
            throw new IOException(extractErrorMsg(response, "allocate-port failed: HTTP " + response.code()));
        }
        if (response.body() == null) {
            throw new IOException("allocate-port failed: Empty body");
        }
        
        Number portNum = (Number) response.body().get("port");
        if (portNum == null) throw new IOException("allocate-port returned null port");
        return portNum.intValue();
    }

    private String withBearer(String jwt) {
        if (jwt == null || jwt.isEmpty()) return "Bearer " + anonKey;
        return "Bearer " + jwt;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String extractErrorMsg(Response<?> response, String defaultMsg) {
        try {
            if (response.errorBody() != null) {
                String errorBodyStr = response.errorBody().string();
                org.json.JSONObject errJson = new org.json.JSONObject(errorBodyStr);
                if (errJson.has("error")) {
                    return errJson.getString("error");
                }
                return errorBodyStr;
            }
        } catch (Exception e) {
            // the body did not parse, keep the default message
        }
        return defaultMsg;
    }

    public static class ProvisionResponse {
        public final String signedUrl;
        public final String checksum;
        public final String objectPath;
        public ProvisionResponse(String signedUrl, String checksum, String objectPath) {
            this.signedUrl = signedUrl;
            this.checksum = checksum;
            this.objectPath = objectPath;
        }
    }

    public static class SupportUploadSlot {
        public final String uploadUrl;
        public final String publicUrl;
        public SupportUploadSlot(String uploadUrl, String publicUrl) {
            this.uploadUrl = uploadUrl;
            this.publicUrl = publicUrl;
        }
    }

}
