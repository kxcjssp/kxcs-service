package com.yanchi.playerlatency.web;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yanchi.playerlatency.core.LatencyService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 单机（集成服务端）且未开放局域网时使用本地回退 HTTP 控制台。
 * 只监听 127.0.0.1:8082，复用同一套 WebUi 路由与令牌鉴权。
 */
public final class LocalWebServer {
    public static final int PORT = 8082;

    private final HttpServer server;
    private final ExecutorService executor;
    private final LatencyService service;

    private LocalWebServer(HttpServer server, ExecutorService executor, LatencyService service) {
        this.server = server;
        this.executor = executor;
        this.service = service;
    }

    public static LocalWebServer start(LatencyService service) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 8);
        ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "KXCs-service-web");
            t.setDaemon(true);
            return t;
        });
        LocalWebServer lws = new LocalWebServer(http, exec, service);
        http.createContext("/", lws::handle);
        http.setExecutor(exec);
        http.start();
        return lws;
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod() == null ? "GET" : ex.getRequestMethod().toUpperCase(Locale.ROOT);
            URI uri = ex.getRequestURI();
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            String query = uri.getRawQuery() == null ? "" : uri.getRawQuery();

            Map<String, String> headers = new LinkedHashMap<>();
            Headers reqHeaders = ex.getRequestHeaders();
            for (Map.Entry<String, List<String>> e : reqHeaders.entrySet()) {
                if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) {
                    continue;
                }
                headers.putIfAbsent(e.getKey().toLowerCase(Locale.ROOT), e.getValue().get(0));
            }

            int contentLength = 0;
            String cl = headers.get("content-length");
            if (cl != null) {
                try {
                    contentLength = Integer.parseInt(cl.trim());
                } catch (NumberFormatException ignored) {
                }
            }
            if (contentLength > HttpParser.MAX_BODY) {
                send(ex, HttpResponse.json(413, HttpCodec.errorJson("请求体过大")));
                return;
            }

            byte[] body = readBody(ex.getRequestBody());
            String remote = "127.0.0.1";
            if (ex.getRemoteAddress() != null && ex.getRemoteAddress().getAddress() != null) {
                remote = ex.getRemoteAddress().getAddress().getHostAddress();
            }
            HttpRequest req = new HttpRequest(method, path, query, ex.getProtocol(),
                    headers, HttpParser.parseQuery(query), body, remote);
            HttpResponse resp = service.handleWeb(req);
            send(ex, resp);
        } catch (Throwable t) {
            try {
                send(ex, HttpResponse.json(500, HttpCodec.errorJson("服务器内部错误")));
            } catch (Throwable ignored) {
            }
        } finally {
            ex.close();
        }
    }

    private static byte[] readBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() + n > HttpParser.MAX_BODY) {
                break;
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void send(HttpExchange ex, HttpResponse resp) throws IOException {
        Headers rh = ex.getResponseHeaders();
        rh.set("Content-Type", resp.contentType);
        rh.set("Cache-Control", "no-store");
        rh.set("X-Content-Type-Options", "nosniff");
        rh.set("Referrer-Policy", "no-referrer");
        int len = resp.body.length;
        ex.sendResponseHeaders(resp.status, len == 0 ? -1 : len);
        if (len > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp.body);
            }
        }
    }

    public void stop() {
        try {
            server.stop(0);
        } catch (Throwable ignored) {
        }
        try {
            executor.shutdownNow();
        } catch (Throwable ignored) {
        }
    }
}
