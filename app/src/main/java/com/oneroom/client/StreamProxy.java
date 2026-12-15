package com.oneroom.client;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class StreamProxy {
    private ServerSocket serverSocket;
    private int port = 0;
    private volatile boolean running = false;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final OkHttpClient client = new OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    public void start() {
        if (running) return;
        running = true;
        pool.execute(() -> {
            try {
                serverSocket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
                port = serverSocket.getLocalPort();
                while (running) {
                    Socket sock = serverSocket.accept();
                    pool.execute(() -> handleClient(sock));
                }
            } catch (Exception ignored) {}
        });
    }

    public void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
    }

    public String buildProxyUrl(String targetUrl, String referer) {
        if (port == 0 || targetUrl == null || targetUrl.isEmpty()) return targetUrl;
        try {
            return "http://127.0.0.1:" + port + "/stream?url="
                    + URLEncoder.encode(targetUrl, "UTF-8")
                    + "&ref=" + URLEncoder.encode(referer == null ? "https://h5.aoneroom.com/" : referer, "UTF-8");
        } catch (Exception e) {
            return targetUrl;
        }
    }

    private void handleClient(Socket sock) {
        try (Socket s = sock) {
            BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String reqLine = br.readLine();
            if (reqLine == null || !reqLine.contains(" ")) return;

            String rangeHeader = null;
            String line;
            while ((line = br.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("range:")) {
                    rangeHeader = line.substring(6).trim();
                }
            }

            String path = reqLine.split(" ")[1];
            Map<String, String> q = parseQuery(path);
            String targetUrl = q.get("url");
            String ref = q.get("ref");
            if (targetUrl == null || targetUrl.isEmpty()) return;

            Request.Builder rb = new Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                    .header("Referer", ref != null && !ref.isEmpty() ? ref : "https://h5.aoneroom.com/")
                    .header("Origin", "https://h5.aoneroom.com");

            if (rangeHeader != null) rb.header("Range", rangeHeader);

            try (Response resp = client.newCall(rb.build()).execute()) {
                OutputStream os = s.getOutputStream();
                int code = resp.code();
                String cType = resp.header("Content-Type", "application/octet-stream");
                String cRange = resp.header("Content-Range");
                String cLen = resp.header("Content-Length");

                StringBuilder hdr = new StringBuilder();
                hdr.append("HTTP/1.1 ").append(code).append(code == 206 ? " Partial Content\r\n" : " OK\r\n");
                hdr.append("Access-Control-Allow-Origin: *\r\n");
                hdr.append("Accept-Ranges: bytes\r\n");
                hdr.append("Content-Type: ").append(cType).append("\r\n");
                if (cRange != null) hdr.append("Content-Range: ").append(cRange).append("\r\n");
                if (cLen != null) hdr.append("Content-Length: ").append(cLen).append("\r\n");
                hdr.append("Connection: close\r\n\r\n");

                os.write(hdr.toString().getBytes(StandardCharsets.UTF_8));
                if (resp.body() != null) {
                    InputStream is = resp.body().byteStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        os.write(buf, 0, n);
                    }
                }
                os.flush();
            }
        } catch (Exception ignored) {}
    }

    private Map<String, String> parseQuery(String path) {
        Map<String, String> map = new HashMap<>();
        int idx = path.indexOf('?');
        if (idx < 0) return map;
        String[] pairs = path.substring(idx + 1).split("&");
        for (String p : pairs) {
            int eq = p.indexOf('=');
            if (eq > 0) {
                try {
                    map.put(URLDecoder.decode(p.substring(0, eq), "UTF-8"),
                            URLDecoder.decode(p.substring(eq + 1), "UTF-8"));
                } catch (Exception ignored) {}
            }
        }
        return map;
    }
}
