package com.yanchi.playerlatency.web;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/**
 * 极简 HTTP 请求对象（同一端口嗅探后解析得到）。
 */
public final class HttpRequest {
    public final String method;
    public final String path;
    public final String query;
    public final String version;
    public final Map<String, String> headers;
    public final Map<String, String> queryParams;
    public final byte[] body;
    /** 客户端地址（用于判断是否本机回环访问）；可能为 null */
    public final String remoteAddress;

    public HttpRequest(String method, String path, String query, String version,
                       Map<String, String> headers, Map<String, String> queryParams, byte[] body) {
        this(method, path, query, version, headers, queryParams, body, null);
    }

    public HttpRequest(String method, String path, String query, String version,
                       Map<String, String> headers, Map<String, String> queryParams, byte[] body,
                       String remoteAddress) {
        this.method = method;
        this.path = path;
        this.query = query == null ? "" : query;
        this.version = version;
        this.headers = headers == null ? Collections.emptyMap() : headers;
        this.queryParams = queryParams == null ? Collections.emptyMap() : queryParams;
        this.body = body == null ? new byte[0] : body;
        this.remoteAddress = remoteAddress;
    }

    public HttpRequest withRemoteAddress(String remoteAddress) {
        return new HttpRequest(method, path, query, version, headers, queryParams, body, remoteAddress);
    }

    public String header(String name) {
        return headers.get(name.toLowerCase(Locale.ROOT));
    }

    public String param(String name) {
        return queryParams.get(name);
    }
}
