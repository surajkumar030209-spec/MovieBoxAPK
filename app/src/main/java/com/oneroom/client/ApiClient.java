package com.oneroom.client;

import android.util.Base64;
import org.json.JSONObject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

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

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private final Map<String, List<Cookie>> cookieStore = new HashMap<>();
    private final OkHttpClient client;

    private String visitorToken = "";
    private String preferredMobileHost = "";
    private String preferredH5Host = "";
    private boolean h5WarmedUp = false;

    public ApiClient() {
        CookieJar jar = new CookieJar() {
            @Override
            public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                String host = url.host();
                List<Cookie> existing = cookieStore.get(host);
                if (existing == null) existing = new ArrayList<>();
                Map<String, Cookie> merged = new HashMap<>();
                for (Cookie c : existing) merged.put(c.name(), c);
                for (Cookie c : cookies) merged.put(c.name(), c);
                cookieStore.put(host, new ArrayList<>(merged.values()));
            }

            @Override
            public List<Cookie> loadForRequest(HttpUrl url) {
                List<Cookie> list = cookieStore.get(url.host());
                return list != null ? list : new ArrayList<>();
            }
        };

        client = new OkHttpClient.Builder()
                .cookieJar(jar)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(18, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
    }

    public void setPreferredHosts(String mobileHost, String h5Host) {
        this.preferredMobileHost = mobileHost == null ? "" : mobileHost;
        this.preferredH5Host = h5Host == null ? "" : h5Host;
    }

    private void warmupH5(String host) {
        if (h5WarmedUp) return;
        try {
            Request req = new Request.Builder()
                    .url(host + "/")
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .get()
                    .build();
            try (Response r = client.newCall(req).execute()) {
                if (r.isSuccessful()) h5WarmedUp = true;
            }
        } catch (Exception ignored) {}
    }

    private String md5Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private String generateSignature(String method, String accept, String contentType,
                                     String pathAndQuery, String body, long ts, boolean decodeSecret) throws Exception {
        String bodyHash = (body != null && !body.isEmpty())
                ? md5Hex(body.getBytes(StandardCharsets.UTF_8))
                : "";
        String canonical = method.toUpperCase() + "\n"
                + accept + "\n"
                + contentType + "\n"
                + bodyHash + "\n"
                + ts + "\n"
                + pathAndQuery;

        byte[] keyBytes = decodeSecret
                ? Base64.decode(GATEWAY_SECRET_ONLINE, Base64.DEFAULT)
                : GATEWAY_SECRET_ONLINE.getBytes(StandardCharsets.UTF_8);

        Mac mac = Mac.getInstance("HmacMD5");
        mac.init(new SecretKeySpec(keyBytes, "HmacMD5"));
        byte[] rawHmac = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        String b64 = Base64.encodeToString(rawHmac, Base64.NO_WRAP);
        return ts + "|2|" + b64;
    }

    private String buildMobileClientInfo() {
        return "{\"package_name\":\"" + PACKAGE_NAME
                + "\",\"version_name\":\"" + VERSION_NAME
                + "\",\"version_code\":" + VERSION_CODE
                + ",\"os\":\"android\",\"app_id\":\"" + APP_ID + "\"}";
    }

    private String requestWithFallback(String[] hosts, String preferred, String method,
                                       String pathAndQuery, String body, boolean isMobile) {
        String lastError = "All hosts failed";
        List<String> order = new ArrayList<>();
        if (preferred != null && !preferred.isEmpty()) order.add(preferred);
        for (String h : hosts) if (!order.contains(h)) order.add(h);

        for (String host : order) {
            if (!isMobile) warmupH5(host);

            boolean[] keyModes = isMobile ? new boolean[]{true, false} : new boolean[]{false};
            for (boolean decodeSecret : keyModes) {
                try {
                    String accept = "application/json";
                    String contentType = "POST".equals(method) ? "application/json; charset=utf-8" : "";
                    long ts = System.currentTimeMillis();

                    Request.Builder rb = new Request.Builder()
                            .url(host + pathAndQuery)
                            .header("Accept", accept)
                            .header("Accept-Language", "en-US,en;q=0.9");

                    if (isMobile) {
                        String sig = generateSignature(method, accept, contentType, pathAndQuery, body, ts, decodeSecret);
                        rb.header("User-Agent", "com.community.oneroom/" + VERSION_NAME + " (Linux; Android 13)")
                          .header("x-tr-signature", sig)
                          .header("x-client-info", buildMobileClientInfo())
                          .header("x-app-id", APP_ID)
                          .header("x-cert", CERT)
                          .header("x-salt", SALT)
                          .header("x-package-name", PACKAGE_NAME)
                          .header("x-version-name", VERSION_NAME)
                          .header("x-version-code", VERSION_CODE);
                        if (!visitorToken.isEmpty()) {
                            rb.header("x-client-token", visitorToken)
                              .header("Authorization", "Bearer " + visitorToken);
                        }
                    } else {
                        rb.header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                          .header("Referer", host + "/")
                          .header("Origin", host)
                          .header("x-client-info", "{\"timezone\":\"Africa/Nairobi\"}")
                          .header("x-source", "");
                    }

                    if ("POST".equals(method)) {
                        rb.post(RequestBody.create(body == null ? "{}" : body, JSON_MEDIA));
                    } else {
                        rb.get();
                    }

                    try (Response resp = client.newCall(rb.build()).execute()) {
                        int code = resp.code();
                        String respBody = resp.body() != null ? resp.body().string() : "";
                        if (code >= 200 && code < 300) {
                            JSONObject wrap = new JSONObject();
                            wrap.put("ok", true);
                            wrap.put("host", host);
                            wrap.put("status", code);
                            wrap.put("raw", respBody);
                            return wrap.toString();
                        } else {
                            lastError = host + " -> HTTP " + code + ": " + respBody;
                            if (code != 407) break;
                        }
                    }
                } catch (Exception e) {
                    lastError = host + " -> " + e.getMessage();
                    break;
                }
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
                        if (data != null) {
                            String tok = data.optString("token", data.optString("accessToken", ""));
                            if (!tok.isEmpty()) visitorToken = tok;
                        }
                    }
                } catch (Exception ignored) {}
                return res;
            }
            case "homeH5": {
                return requestWithFallback(H5_HOSTS, preferredH5Host,
                        "GET", "/wefeed-h5-bff/web/home", null, false);
            }
            case "trendingH5": {
                int page = p.optInt("page", 0);
                return requestWithFallback(H5_HOSTS, preferredH5Host,
                        "GET", "/wefeed-h5-bff/web/subject/trending?page=" + page + "&perPage=24", null, false);
            }
            case "searchMobile": {
                JSONObject body = new JSONObject();
                body.put("keyword", p.optString("keyword", ""));
                body.put("page", p.optInt("page", 1));
                body.put("perPage", p.optInt("perPage", 24));
                body.put("subjectType", p.optInt("subjectType", 0));
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost,
                        "POST", "/wefeed-mobile-bff/subject-api/search/v2", body.toString(), true);
            }
            case "searchH5": {
                JSONObject body = new JSONObject();
                body.put("keyword", p.optString("keyword", ""));
                body.put("page", p.optInt("page", 1));
                body.put("perPage", p.optInt("perPage", 24));
                body.put("subjectType", p.optInt("subjectType", 0));
                return requestWithFallback(H5_HOSTS, preferredH5Host,
                        "POST", "/wefeed-h5-bff/web/subject/search", body.toString(), false);
            }
            case "getSubject": {
                String id = enc(p.optString("subjectId", ""));
                return requestWithFallback(MOBILE_HOSTS, preferredMobileHost,
                        "GET", "/wefeed-mobile-bff/subject-api/get?subjectId=" + id, null, true);
            }
            case "detailH5": {
                String id = enc(p.optString("subjectId", ""));
                return requestWithFallback(H5_HOSTS, preferredH5Host,
                        "GET", "/wefeed-h5-bff/web/subject/detail?subjectId=" + id, null, false);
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
