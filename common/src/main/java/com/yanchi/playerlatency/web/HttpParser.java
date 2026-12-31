package com.yanchi.playerlatency.web;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 不依赖 netty-codec-http 的最小 HTTP/1.1 请求解析器（1.20.x/1.21.x 原版不附带 http codec）。
 */
public final class HttpParser {
    public static final int MAX_HEADER = 32 * 1024;
    /** 允许上传模组 jar（最大 32 MB）；普通接口仍只处理很小的 JSON */
    public static final int MAX_BODY = 32 * 1024 * 1024;

    public record ParseResult(HttpRequest request, int errorStatus, String errorMessage, boolean incomplete) {
        static ParseResult waitMore() {
            return new ParseResult(null, 0, null, true);
        }

        static ParseResult error(int status, String msg) {
            return new ParseResult(null, status, msg, false);
        }

        static ParseResult ok(HttpRequest req) {
            return new ParseResult(req, 0, null, false);
        }
    }

    private HttpParser() {
    }

    public static ParseResult parse(byte[] data) {
        int headerEnd = indexOfHeaderEnd(data);
        if (headerEnd < 0) {
            return data.length > MAX_HEADER ? ParseResult.error(431, "请求头过大") : ParseResult.waitMore();
        }
        if (headerEnd > MAX_HEADER) {
            return ParseResult.error(431, "请求头过大");
        }
        String head = new String(data, 0, headerEnd, StandardCharsets.ISO_8859_1);
        String[] lines = head.split("\r\n");
        if (lines.length == 0 || lines[0].isEmpty()) {
            return ParseResult.error(400, "空请求");
        }
        String[] requestLine = lines[0].split(" ");
        if (requestLine.length != 3 || !requestLine[2].startsWith("HTTP/")) {
            return ParseResult.error(400, "请求行无效");
        }
        String method = requestLine[0].toUpperCase(Locale.ROOT);
        String target = requestLine[1];
        String version = requestLine[2];
        String path = target;
        String query = "";
        int q = target.indexOf('?');
        if (q >= 0) {
            path = target.substring(0, q);
            query = target.substring(q + 1);
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int c = line.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String k = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
            String v = line.substring(c + 1).trim();
            headers.putIfAbsent(k, v);
        }
        int contentLength = 0;
        String cl = headers.get("content-length");
        if (cl != null) {
            try {
                contentLength = Integer.parseInt(cl.trim());
            } catch (NumberFormatException e) {
                return ParseResult.error(400, "Content-Length 无效");
            }
            if (contentLength < 0) {
                return ParseResult.error(400, "Content-Length 无效");
            }
            if (contentLength > MAX_BODY) {
                return ParseResult.error(413, "请求体过大");
            }
        }
        int bodyStart = headerEnd + 4;
        if (data.length < bodyStart + contentLength) {
            return ParseResult.waitMore();
        }
        byte[] body = Arrays.copyOfRange(data, bodyStart, bodyStart + contentLength);
        Map<String, String> params = parseQuery(query);
        return ParseResult.ok(new HttpRequest(method, path, query, version, headers, params, body));
    }

    private static int indexOfHeaderEnd(byte[] data) {
        for (int i = 0; i + 3 < data.length; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            try {
                k = URLDecoder.decode(k, StandardCharsets.UTF_8);
                v = URLDecoder.decode(v, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignored) {
            }
            params.putIfAbsent(k, v);
        }
        return params;
    }
}
