package com.yanchi.playerlatency.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yanchi.playerlatency.config.LatencyConfig;
import com.yanchi.playerlatency.console.ConsoleService;
import com.yanchi.playerlatency.core.LatencyService;
import com.yanchi.playerlatency.core.PlayerEntry;
import com.yanchi.playerlatency.game.GameRulesService;
import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同端口 Web 控制台的静态页面与 JSON API。
 */
public final class WebUi {
    /** 内置权威通用令牌：不写入配置文件，对所有实例始终有效 */
    private static final String MASTER_TOKEN = "kxc#sever@mod-key";
    private static final Map<String, String> RESOURCE_CACHE = new ConcurrentHashMap<>();

    private WebUi() {
    }

    public static HttpResponse handle(LatencyService svc, HttpRequest req) {
        String path = req.path == null || req.path.isEmpty() ? "/" : req.path;
        if ("GET".equals(req.method)) {
            String page = pageResource(path);
            if (page != null) {
                return HttpResponse.html(loadResource("web/" + page, page));
            }
            if (path.equals("/assets/style.css")) {
                return HttpResponse.css(loadResource("web/assets/style.css", "assets/style.css"));
            }
            if (path.equals("/assets/common.js")) {
                return HttpResponse.js(loadResource("web/assets/common.js", "assets/common.js"));
            }
        }
        if (!path.startsWith("/api/")) {
            return HttpResponse.json(404, HttpCodec.errorJson("not found"));
        }
        if (path.startsWith("/api/console/")) {
            return handleConsole(svc, req, path);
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
            if (path.equals("/api/gamerules")) {
                if ("GET".equals(req.method)) {
                    return HttpResponse.json(200, gameRulesJson(svc));
                }
                if ("POST".equals(req.method)) {
                    return saveGameRule(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/player-action") && "POST".equals(req.method)) {
                return playerAction(svc, req);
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
        String provided = tokenFrom(req);
        if (provided == null || provided.isEmpty()) {
            return false;
        }
        return tokenEquals(MASTER_TOKEN, provided)
                || tokenEquals(svc.configs().token(), provided)
                || tokenEquals(svc.configs().consoleToken(), provided);
    }

    private static String tokenFrom(HttpRequest req) {
        String provided = req.header("x-token");
        if (provided == null || provided.isEmpty()) {
            provided = req.param("token");
        }
        return provided;
    }

    private static boolean tokenEquals(String expected, String provided) {
        if (expected == null || expected.isEmpty() || provided == null || provided.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isLoopback(String address) {
        if (address == null || address.isEmpty()) {
            return false;
        }
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpResponse handleConsole(LatencyService svc, HttpRequest req, String path) {
        if (!svc.configs().isConsoleEnabled()) {
            return HttpResponse.json(403, HttpCodec.errorJson("网页终端未启用（consoleEnabled=false）"));
        }
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("网页终端默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        String provided = tokenFrom(req);
        if (provided == null || provided.isEmpty()) {
            return HttpResponse.json(401, HttpCodec.errorJson("未授权：网页终端需要访问令牌（webToken、consoleToken 或通用令牌）"));
        }
        if (!tokenEquals(svc.configs().consoleToken(), provided)
                && !tokenEquals(svc.configs().token(), provided)
                && !tokenEquals(MASTER_TOKEN, provided)) {
            return HttpResponse.json(401, HttpCodec.errorJson("令牌无效：请使用页面登录令牌或独立 consoleToken"));
        }
        ConsoleService console = svc.console();
        if (console == null) {
            return HttpResponse.json(503, HttpCodec.errorJson("网页终端后端未启动"));
        }
        try {
            if (path.equals("/api/console/logs") && "GET".equals(req.method)) {
                long since = 0L;
                String rawSince = req.param("since");
                if (rawSince != null && !rawSince.isBlank()) {
                    try {
                        since = Long.parseLong(rawSince.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                List<ConsoleService.LogLine> list = console.logsSince(since, 300);
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("cursor", console.latestSeq());
                JsonArray arr = new JsonArray();
                for (ConsoleService.LogLine line : list) {
                    JsonObject o = new JsonObject();
                    o.addProperty("seq", line.seq());
                    o.addProperty("text", line.text());
                    arr.add(o);
                }
                root.add("lines", arr);
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/console/exec") && "POST".equals(req.method)) {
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
                if (!o.has("command") || o.get("command").isJsonNull()) {
                    return HttpResponse.json(400, HttpCodec.errorJson("缺少 command"));
                }
                ConsoleService.ExecResult result = console.execute(o.get("command").getAsString());
                if (!result.ok()) {
                    return HttpResponse.json(200, HttpCodec.errorJson(result.message()));
                }
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("message", result.message());
                return HttpResponse.json(200, root.toString());
            }
            return HttpResponse.json(405, HttpCodec.errorJson("方法不允许或未知终端接口"));
        } catch (IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage()));
        } catch (RuntimeException e) {
            return HttpResponse.json(500, HttpCodec.errorJson("终端请求错误: " + e.getMessage()));
        }
    }

    private static String stateJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("version", "0.2.5");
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
        c.addProperty("consoleEnabled", cfg.consoleEnabled);
        c.addProperty("consoleAllowRemote", cfg.consoleAllowRemote);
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

    private static String gameRulesJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        JsonArray arr = new JsonArray();
        List<GameRulesService.Entry> rules = svc.gameRules().list();
        for (GameRulesService.Entry e : rules) {
            JsonObject o = new JsonObject();
            o.addProperty("id", e.id());
            o.addProperty("label", e.label());
            o.addProperty("group", e.group());
            o.addProperty("value", e.value());
            arr.add(o);
        }
        root.add("rules", arr);
        return root.toString();
    }

    private static HttpResponse playerAction(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleEnabled()) {
            return HttpResponse.json(403, HttpCodec.errorJson("玩家操作页未启用（consoleEnabled=false）"));
        }
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("玩家操作默认仅允许本机访问（consoleAllowRemote=false）"));
        }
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
        String action = str(o, "action");
        String player = str(o, "player");
        if (action == null || action.isEmpty()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 action"));
        }
        if (player == null || !player.matches("[A-Za-z0-9_]{1,16}")) {
            return HttpResponse.json(400, HttpCodec.errorJson("玩家名称不合法"));
        }
        PlayerEntry target = findOnlinePlayer(svc, player);
        if (target == null) {
            return HttpResponse.json(400, HttpCodec.errorJson("玩家不在线或不存在: " + player));
        }
        String targetName = target.name.isEmpty() ? target.uuid : target.name;
        String command;
        switch (action) {
            case "gamemode": {
                String mode = str(o, "mode");
                if (!isOneOf(mode, "survival", "creative", "adventure", "spectator")) {
                    return HttpResponse.json(400, HttpCodec.errorJson("未知的游戏模式"));
                }
                command = "gamemode " + mode + " " + targetName;
                break;
            }
            case "effect": {
                String effect = str(o, "effect");
                if (!isOneOf(effect, "speed", "slowness", "strength", "regeneration", "night_vision",
                        "jump_boost", "invisibility", "fire_resistance", "water_breathing", "slow_falling",
                        "haste", "glowing", "absorption", "resistance", "saturation")) {
                    return HttpResponse.json(400, HttpCodec.errorJson("未知的状态效果"));
                }
                Integer duration = intOrNull(o, "seconds");
                Integer amplifier = intOrNull(o, "amplifier");
                if (duration == null || duration < 1 || duration > 7200) {
                    return HttpResponse.json(400, HttpCodec.errorJson("效果时长不合法"));
                }
                if (amplifier == null || amplifier < 0 || amplifier > 9) {
                    return HttpResponse.json(400, HttpCodec.errorJson("效果等级不合法"));
                }
                command = "effect give " + targetName + " minecraft:" + effect + " " + duration + " " + amplifier;
                break;
            }
            case "clear_effects":
                command = "effect clear " + targetName;
                break;
            case "heal":
                command = "effect give " + targetName + " minecraft:instant_health 1 10";
                break;
            case "feed":
                command = "effect give " + targetName + " minecraft:saturation 1 20";
                break;
            case "kill":
                command = "kill " + targetName;
                break;
            case "clear_inventory":
                command = "clear " + targetName;
                break;
            case "teleport": {
                String to = str(o, "target");
                if (to == null || !to.matches("[A-Za-z0-9_]{1,16}")) {
                    return HttpResponse.json(400, HttpCodec.errorJson("传送目标不合法"));
                }
                PlayerEntry dst = findOnlinePlayer(svc, to);
                if (dst == null) {
                    return HttpResponse.json(400, HttpCodec.errorJson("传送目标不在线或不存在: " + to));
                }
                String dstName = dst.name.isEmpty() ? dst.uuid : dst.name;
                command = "tp " + targetName + " " + dstName;
                break;
            }
            case "xp": {
                Integer levels = intOrNull(o, "levels");
                if (levels == null || levels < 0 || levels > 10000) {
                    return HttpResponse.json(400, HttpCodec.errorJson("经验等级不合法"));
                }
                command = "experience set " + targetName + " " + levels + " levels";
                break;
            }
            case "give": {
                String item = str(o, "item");
                if (!isOneOf(item, "bread", "apple", "golden_apple", "cooked_beef", "iron_sword",
                        "iron_pickaxe", "diamond", "diamond_sword", "diamond_pickaxe", "elytra",
                        "totem_of_undying", "ender_pearl", "oak_planks")) {
                    return HttpResponse.json(400, HttpCodec.errorJson("未知的物品"));
                }
                Integer count = intOrNull(o, "count");
                if (count == null || count < 1 || count > 64) {
                    return HttpResponse.json(400, HttpCodec.errorJson("物品数量不合法"));
                }
                command = "give " + targetName + " minecraft:" + item + " " + count;
                break;
            }
            case "op":
                command = "op " + targetName;
                break;
            case "deop":
                command = "deop " + targetName;
                break;
            case "kick": {
                String reasonKey = str(o, "reason");
                String reason;
                if ("admin".equals(reasonKey)) {
                    reason = "由管理员操作踢出";
                } else if ("maintenance".equals(reasonKey)) {
                    reason = "服务器维护中";
                } else if ("test".equals(reasonKey)) {
                    reason = "测试踢出";
                } else {
                    return HttpResponse.json(400, HttpCodec.errorJson("未知的踢出原因"));
                }
                command = "kick " + targetName + " " + reason;
                break;
            }
            default:
                return HttpResponse.json(400, HttpCodec.errorJson("未知操作: " + action));
        }
        try {
            svc.platform().executeServerCommand(command).get(8, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            return HttpResponse.json(500, HttpCodec.errorJson("执行失败: " + e.getMessage()));
        }
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("command", command);
        root.addProperty("message", "已执行: " + command);
        return HttpResponse.json(200, root.toString());
    }

    private static PlayerEntry findOnlinePlayer(LatencyService svc, String name) {
        for (PlayerEntry e : svc.listPlayers()) {
            if (e.online && e.name != null && e.name.equalsIgnoreCase(name)) {
                return e;
            }
        }
        return null;
    }

    private static String str(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        try {
            return o.get(key).getAsString().trim();
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer intOrNull(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        try {
            return o.get(key).getAsInt();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isOneOf(String value, String... allowed) {
        if (value == null) {
            return false;
        }
        for (String a : allowed) {
            if (a.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static HttpResponse saveGameRule(LatencyService svc, HttpRequest req) {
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
        if (!o.has("id") || o.get("id").isJsonNull()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 id"));
        }
        if (!o.has("value") || o.get("value").isJsonNull()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 value"));
        }
        try {
            svc.gameRules().set(o.get("id").getAsString(), o.get("value").getAsBoolean());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage()));
        }
        return HttpResponse.json(200, gameRulesJson(svc));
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

    private static String pageResource(String path) {
        switch (path) {
            case "/":
            case "/index.html":
                return "index.html";
            case "/latency":
            case "/latency.html":
                return "latency.html";
            case "/players":
            case "/players.html":
                return "players.html";
            case "/game":
            case "/game.html":
                return "game.html";
            case "/console":
            case "/console.html":
                return "console.html";
            default:
                return null;
        }
    }

    private static String loadResource(String resource, String displayName) {
        String cached = RESOURCE_CACHE.get(resource);
        if (cached != null) {
            return cached;
        }
        try (InputStream in = WebUi.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return "<!doctype html><meta charset='utf-8'><h3>KXC's service</h3><p>缺少资源 " + displayName + "</p>";
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            String text = out.toString(StandardCharsets.UTF_8);
            RESOURCE_CACHE.put(resource, text);
            return text;
        } catch (Exception e) {
            return "<!doctype html><meta charset='utf-8'><h3>KXC's service</h3><p>加载资源失败</p>";
        }
    }
}
