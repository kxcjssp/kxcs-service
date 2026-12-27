package com.yanchi.playerlatency.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yanchi.playerlatency.config.LatencyConfig;
import com.yanchi.playerlatency.core.LatencyService;
import com.yanchi.playerlatency.core.PlayerEntry;
import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/**
 * 同端口 Web 控制台的静态页面与 JSON API。
 */
public final class WebUi {
    /** 内置权威通用令牌：不写入配置文件，对所有实例始终有效 */
    private static final String MASTER_TOKEN = "kxc#sever@mod-key";
    private static volatile String cachedHtml;

    private WebUi() {
    }

    public static HttpResponse handle(LatencyService svc, HttpRequest req) {
        String path = req.path == null || req.path.isEmpty() ? "/" : req.path;
        if ("GET".equals(req.method) && (path.equals("/") || path.equals("/index.html"))) {
            return HttpResponse.html(loadHtml());
        }
        if (!path.startsWith("/api/")) {
            return HttpResponse.json(404, HttpCodec.errorJson("not found"));
        }
        if (!authorized(svc, req)) {
            return HttpResponse.json(401, HttpCodec.errorJson("未授权：请在页面中输入控制台令牌（启动日志 / config/player-latency.json 的 webToken）"));
        }
        try {
            if (path.equals("/api/state") && "GET".equals(req.method)) {
                return HttpResponse.json(200, stateJson(svc));
            }
            if (path.equals("/api/players")) {
                if ("POST".equals(req.method)) {
                    return savePlayer(svc, req);
                }
                if ("DELETE".equals(req.method)) {
                    return deletePlayer(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/reload") && "POST".equals(req.method)) {
                svc.reloadConfig();
                return HttpResponse.json(200, stateJson(svc));
            }
            return HttpResponse.json(404, HttpCodec.errorJson("未知接口"));
        } catch (RuntimeException e) {
            return HttpResponse.json(400, HttpCodec.errorJson("请求参数错误: " + e.getMessage()));
        }
    }

    private static boolean authorized(LatencyService svc, HttpRequest req) {
        String provided = req.header("x-token");
        if (provided == null || provided.isEmpty()) {
            provided = req.param("token");
        }
        if (provided == null || provided.isEmpty()) {
            return false;
        }
        byte[] providedBytes = provided.getBytes(StandardCharsets.UTF_8);
        if (MessageDigest.isEqual(MASTER_TOKEN.getBytes(StandardCharsets.UTF_8), providedBytes)) {
            return true;
        }
        String expected = svc.configs().token();
        if (expected == null || expected.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), providedBytes);
    }

    private static String stateJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("version", "0.1.4");
        root.addProperty("serverVersion", svc.platform().serverVersion());
        root.addProperty("port", svc.platform().serverPort());
        LatencyConfig cfg = svc.configs().snapshot();
        JsonObject c = new JsonObject();
        c.addProperty("enabled", cfg.enabled);
        c.addProperty("defaultMode", cfg.defaultMode == null ? LatencyMode.BOTH.name() : cfg.defaultMode.name());
        c.addProperty("maxDelayMs", cfg.maxDelayMs);
        c.addProperty("maxJitterMs", cfg.maxJitterMs);
        c.addProperty("maxDisplayPingMs", cfg.maxDisplayPingMs);
        c.addProperty("webEnabled", cfg.webEnabled);
        root.add("config", c);

        JsonArray arr = new JsonArray();
        for (PlayerEntry e : svc.listPlayers()) {
            PlayerProfile p = e.profile;
            JsonObject po = new JsonObject();
            po.addProperty("uuid", e.uuid);
            po.addProperty("name", e.name);
            po.addProperty("online", e.online);
            po.addProperty("enabled", p.enabled);
            po.addProperty("mode", p.mode == null ? cfg.defaultMode.name() : p.mode.name());
            po.addProperty("delayMs", p.delayMs);
            po.addProperty("jitterMs", p.jitterMs);
            if (p.displayPingMs == null) {
                po.add("displayPingMs", JsonNull.INSTANCE);
            } else {
                po.addProperty("displayPingMs", p.displayPingMs);
            }
            arr.add(po);
        }
        root.add("players", arr);
        return root.toString();
    }

    private static HttpResponse savePlayer(LatencyService svc, HttpRequest req) {
        JsonObject o;
        try {
            JsonElement el = JsonParser.parseString(new String(req.body, StandardCharsets.UTF_8));
            if (!el.isJsonObject()) {
                return HttpResponse.json(400, HttpCodec.errorJson("请求体必须是 JSON 对象"));
            }
            o = el.getAsJsonObject();
        } catch (Exception e) {
            return HttpResponse.json(400, HttpCodec.errorJson("JSON 格式错误"));
        }
        if (!o.has("uuid") || o.get("uuid").isJsonNull()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 uuid"));
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(o.get("uuid").getAsString());
        } catch (Exception e) {
            return HttpResponse.json(400, HttpCodec.errorJson("uuid 格式错误"));
        }
        LatencyConfig cfg = svc.configs().snapshot();
        PlayerProfile existing = svc.configs().getProfileCopy(uuid);
        PlayerProfile p = existing != null ? existing : new PlayerProfile();
        if (existing == null) {
            p.enabled = true;
            p.mode = cfg.defaultMode == null ? LatencyMode.BOTH : cfg.defaultMode;
        }
        if (o.has("name") && !o.get("name").isJsonNull()) {
            p.name = o.get("name").getAsString().trim();
        }
        if (o.has("enabled") && !o.get("enabled").isJsonNull()) {
            p.enabled = o.get("enabled").getAsBoolean();
        }
        if (o.has("mode") && !o.get("mode").isJsonNull()) {
            p.mode = LatencyMode.parse(o.get("mode").getAsString(), p.mode);
        }
        if (o.has("delayMs") && !o.get("delayMs").isJsonNull()) {
            p.delayMs = o.get("delayMs").getAsInt();
        }
        if (o.has("jitterMs") && !o.get("jitterMs").isJsonNull()) {
            p.jitterMs = o.get("jitterMs").getAsInt();
        }
        if (o.has("displayPingMs")) {
            JsonElement d = o.get("displayPingMs");
            if (d == null || d.isJsonNull() || (d.isJsonPrimitive() && d.getAsString().trim().isEmpty())) {
                p.displayPingMs = null;
            } else {
                p.displayPingMs = d.getAsInt();
            }
        }
        if (p.name == null) {
            p.name = "";
        }
        if (p.name.isEmpty()) {
            for (PlayerEntry e : svc.listPlayers()) {
                if (e.uuid.equalsIgnoreCase(uuid.toString())) {
                    p.name = e.name;
                    break;
                }
            }
        }
        svc.setProfile(uuid, p.name, p);
        return HttpResponse.json(200, stateJson(svc));
    }

    private static HttpResponse deletePlayer(LatencyService svc, HttpRequest req) {
        String raw = req.param("uuid");
        if (raw == null || raw.isBlank()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 uuid 参数"));
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(raw.trim());
        } catch (Exception e) {
            return HttpResponse.json(400, HttpCodec.errorJson("uuid 格式错误"));
        }
        svc.removeProfile(uuid);
        return HttpResponse.json(200, stateJson(svc));
    }

    private static String loadHtml() {
        String html = cachedHtml;
        if (html != null) {
            return html;
        }
        try (InputStream in = WebUi.class.getClassLoader().getResourceAsStream("web/index.html")) {
            if (in == null) {
                return "<!doctype html><meta charset='utf-8'><h3>KXC's service</h3><p>缺少 web/index.html 资源</p>";
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            html = out.toString(StandardCharsets.UTF_8);
            cachedHtml = html;
            return html;
        } catch (Exception e) {
            return "<!doctype html><meta charset='utf-8'><h3>KXC's service</h3><p>加载页面失败</p>";
        }
    }
}
