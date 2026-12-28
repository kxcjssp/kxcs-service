package com.yanchi.playerlatency.web;

import java.nio.charset.StandardCharsets;

/**
 * 极简 HTTP 响应对象。
 */
public final class HttpResponse {
    public final int status;
    public final String contentType;
    public final byte[] body;

    public HttpResponse(int status, String contentType, byte[] body) {
        this.status = status;
        this.contentType = contentType;
        this.body = body == null ? new byte[0] : body;
    }

    public static HttpResponse json(int status, String json) {
        return new HttpResponse(status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse html(String html) {
        return new HttpResponse(200, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse css(String css) {
        return new HttpResponse(200, "text/css; charset=utf-8", css.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse js(String js) {
        return new HttpResponse(200, "application/javascript; charset=utf-8", js.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse text(int status, String text) {
        return new HttpResponse(status, "text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8));
    }
}
