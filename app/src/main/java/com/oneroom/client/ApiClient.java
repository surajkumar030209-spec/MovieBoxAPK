package com.oneroom.client;

import android.util.Base64;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class ApiClient {

    public static final String[] MOBILE_HOSTS = {
        "https://apig.inmoviebox.com",
        "https://api6.aoneroom.com",
        "https://api5.aoneroom.com",
        "https://api4.aoneroom.com",
        "https://api.inmoviebox.com"
    };

    public static final String[] H5_HOSTS = {
        "https://h5.aoneroom.com",
        "https://moviebox.ng",
        "https://moviebox.ph"
    };

    private static final String GATEWAY_SECRET_ONLINE = "76iRl07s0xSN9jqmEWAt79EBJZuLIQIsV64FZr20";
    private static final String CERT = "03d4b741632d136bc23e2de4c6adcdb7712f1980b619c183221801730bbd0410";
    private static final String SALT = "oneroom";
    private static final String APP_ID = "4U01pxRu278GqCZKY9";
    private static final String PACKAGE_NAME = "com.community.oneroom";
    private static final String VERSION_NAME = "4.0.01.0813.03";
    private static final String VERSION_CODE = "50020121";

    private String visitorToken = "";
    private String preferredMobileHost = "";
    private String preferredH5Host = "";

    public void setPreferredHosts(String mobileHost, String h5Host) {
        this.preferredMobileHost = mobileHost == null ? "" : mobileHost;
        this.preferredH5Host = h5Host == null ? "" : h5Host;
    }

    private String md5Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private String generateSignature(String method, String accept, String contentType,
                                     String pathAndQuery, String body, long ts) throws Exception {
        String bodyHash = (body != null && !body.isEmpty())
                ? md5Hex(body.getBytes(StandardCharsets.UTF_8))
                : "";
        String canonical = method.toUpperCase() + "\n"
                + accept + "\n"
                + contentType + "\n"
                + bodyHash + "\n"
                + ts + "\n"
                + pathAndQuery;

        Mac mac = Mac.getInstance("HmacMD5");
        SecretKeySpec keySpec = new SecretKeySpec(
                GATEWAY_SECRET_ONLINE.getBytes(StandardCharsets.UTF_8), "HmacMD5");
        mac.init(keySpec);
        byte[] rawHmac = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        String b64 = Base64.encodeToString(rawHmac, Base64.NO_WRAP);
        return ts + "|2|" + b64;
    }

    private String buildClientInfo() {
        return "{\"package_name\":\"" + PACKAGE_NAME
                + "\",\"version_name\":\"" + VERSION_NAME
                + "\",\"version_code\":" + VERSION_CODE
                + ",\"os\":\"android\",\"app_id\":\"" + APP_ID + "\"}";
    }

    private String requestWithFallback(String[] hosts, String preferred, String method,
                                       String pathAndQuery, String body, boolean isMobile) {
        String lastError = "All hosts failed";
        java.util.List<String> order = new java.util.ArrayList<>();
        if (preferred != null && !preferred.isEmpty()) order.add(preferred);
        for (String h : hosts) {
            if (!order.contains(h)) order.add(h);
        }

        for (String host : order) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(host + pathAndQuery);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod(method);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);

                String accept = "application/json";
                String contentType = "application/json; charset=utf-8";
                long ts = System.currentTimeMillis();

                conn.setRequestProperty("Accept", accept);
                conn.setRequestProperty("User-Agent", isMobile
                        ? "com.community.oneroom/" + VERSION_NAME + " (Linux; Android 13)"
                        : "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");

                if (isMobile) {
                    String sig = generateSignature(method, accept,
                            "POST".equals(method) ? contentType : "",
                            pathAndQuery, body, ts);
                    conn.setRequestProperty("x-tr-signature", sig);
                    conn.setRequestProperty("x-client-info", buildClientInfo());
                    conn.setRequestProperty("x-app-id", APP_ID);
                    conn.setRequestProperty("x-cert", CERT);
                    conn.setRequestProperty("x-salt", SALT);
                    conn.setRequestProperty("x-package-name", PACKAGE_NAME);
                    conn.setRequestProperty("x-version-name", VERSION_NAME);
                    conn.setRequestProperty("x-version-code", VERSION_CODE);
                    if (!visitorToken.isEmpty()) {
                        conn.setRequestProperty("x-client-token", visitorToken);
                        conn.setRequestProperty("Authorization", "Bearer " + visitorToken);
                    }
                } else {
                    conn.setRequestProperty("Referer", host + "/");
                    conn.setRequestProperty("Origin", host);
                    conn.setRequestProperty("x-client-info", "{\"timezone\":\"Asia/Kolkata\"}");
                }

                if ("POST".equals(method)) {
                    conn.setRequestProperty("Content-Type", contentType);
                    conn.setDoOutput(true);
                    byte[] out = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(out);
                    }
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder resp = new StringBuilder();
                if (is != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) resp.append(line);
                    }
                }

                if (code >= 200 && code < 300) {
                    JSONObject wrap = new JSONObject();
                    wrap.put("ok", true);
                    wrap.put("host", host);
                    wrap.put("status", code);
                    wrap.put("raw", resp.toString());
                    return wrap.toString();
                } else {
                    lastError = host + " -> HTTP " + code + ": " + resp;
                }
            } catch (Exception e) {
                lastError = host + " -> " + e.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        try {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("error", lastError);
            return err.toString();
        } catch (Exception ignored) {
            return "{\"ok\":false,\"error\":\"Unknown error\"}";
        }
    }

    private String enc(String v) {
        try { return URLEncoder.encode(v == null ? "" : v, "UTF-8"); }
        catch (Exception e) { return v == null ? "" : v; }
    }

    public String handleAction(String action, JSONObject p) throws Exception {
        switch (action) {
            case "setHosts": {
                setPreferredHosts(p.optString("mobileHost", ""), p.optString("h5Host", ""));
                return "{\"ok\":true}";
            }
            case "visitorLogin": {
                String res = requestWithFallback(MOBILE_HOSTS, preferredMobileHost,
                        "POST", "/wefeed-mobile-bff/user-api/visitor-login", "{}", true);
                try {
                    JSONObject outer = new JSONObject(res);
                    if (outer.optBoolean("ok")) {
                        JSONObject raw = new JSONObject(outer.optString("raw", "{}"));
                        JSONObject data = raw.optJSONObject("data");
                        if (data != null && data.has("token")) {
                            visitorToken = data.optString("token", "");
                        }
                    }
                } catch (Exception ignored) {}
                return res;
            }
            case "searchMobile": {
                JSONObject body = new JSONObject();
                body.put("keyword", p.optString("keyword", ""));
                body.put("page", p.optInt("page", 1));
                body.put("perPage", p.optInt("perPage", 20));
                body.put("subjectType", p.optInt("subjectType", 0));
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost,
                        "POST", "/wefeed-mobile-bff/subject-api/search/v2", body.toString(), true);
            }
            case "getSubject": {
                String id = enc(p.optString("subjectId", ""));
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost,
                        "GET", "/wefeed-mobile-bff/subject-api/get?subjectId=" + id, null, true);
            }
            case "playInfoV2": {
                String path = "/wefeed-mobile-bff/subject-api/play-info/v2?subjectId="
                        + enc(p.optString("subjectId"))
                        + "&se=" + p.optInt("se", 0)
                        + "&ep=" + p.optInt("ep", 0);
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost, "GET", path, null, true);
            }
            case "playInfoV1": {
                String path = "/wefeed-mobile-bff/subject-api/play-info?subjectId="
                        + enc(p.optString("subjectId"))
                        + "&se=" + p.optInt("se", 0)
                        + "&ep=" + p.optInt("ep", 0);
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost, "GET", path, null, true);
            }
            case "resourceV2": {
                int ep = p.optInt("ep", 1);
                String path = "/wefeed-mobile-bff/subject-api/resource/v2?subjectId="
                        + enc(p.optString("subjectId"))
                        + "&se=" + p.optInt("se", 0)
                        + "&epFrom=" + ep
                        + "&epTo=" + ep
                        + "&isVip=" + p.optBoolean("isVip", false)
                        + "&page=1&perPage=20&all=0&startPosition=1&endPosition=1&pagerMode=2&resolution=0";
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost, "GET", path, null, true);
            }
            case "searchH5": {
                JSONObject body = new JSONObject();
                body.put("keyword", p.optString("keyword", ""));
                body.put("page", p.optInt("page", 1));
                body.put("perPage", p.optInt("perPage", 20));
                body.put("subjectType", p.optInt("subjectType", 0));
                return requestWithFallback(H5_HOSTS, preferredH5Host,
                        "POST", "/wefeed-h5-bff/web/subject/search", body.toString(), false);
            }
            case "playH5": {
                String path = "/wefeed-h5-bff/web/subject/play?subjectId="
                        + enc(p.optString("subjectId"))
                        + "&se=" + p.optInt("se", 0)
                        + "&ep=" + p.optInt("ep", 0)
                        + "&detail_path=" + enc(p.optString("detailPath", ""));
                return requestWithFallback(H5_HOSTS, preferredH5Host, "GET", path, null, false);
            }
            case "downloadH5": {
                String path = "/wefeed-h5-bff/web/subject/download?subjectId="
                        + enc(p.optString("subjectId"))
                        + "&se=" + p.optInt("se", 0)
                        + "&ep=" + p.optInt("ep", 0)
                        + "&detail_path=" + enc(p.optString("detailPath", ""));
                return requestWithFallback(H5_HOSTS, preferredH5Host, "GET", path, null, false);
            }
            default:
                return "{\"ok\":false,\"error\":\"Unknown action\"}";
        }
    }
}
