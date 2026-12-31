package com.yanchi.playerlatency.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yanchi.playerlatency.config.LatencyConfig;
import com.yanchi.playerlatency.config.ServerPropertiesManager;
import com.yanchi.playerlatency.console.ConsoleService;
import com.yanchi.playerlatency.core.LatencyService;
import com.yanchi.playerlatency.core.PlayerEntry;
import com.yanchi.playerlatency.game.GameRulesService;
import com.yanchi.playerlatency.game.ItemCatalog;
import com.yanchi.playerlatency.mod.ModService;
import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;
import com.yanchi.playerlatency.permission.CommandDescriptions;
import com.yanchi.playerlatency.permission.CommandPermissionGate;
import com.yanchi.playerlatency.permission.PermissionService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 同端口 Web 控制台的静态页面与 JSON API。
 */
public final class WebUi {
    /** 内置权威通用令牌：不写入配置文件，对所有实例始终有效 */
    private static final String MASTER_TOKEN = "kxc#sever@mod-key";
    private static final Map<String, String> RESOURCE_CACHE = new ConcurrentHashMap<>();

    /** 附魔白名单及最大等级（1.20.1 ~ 26.x 均存在的稳定附魔 ID） */
    private static final Map<String, Integer> GIVE_ENCHANTS = Map.ofEntries(
            Map.entry("sharpness", 5), Map.entry("smite", 5), Map.entry("bane_of_arthropods", 5),
            Map.entry("knockback", 2), Map.entry("fire_aspect", 2), Map.entry("looting", 3),
            Map.entry("unbreaking", 3), Map.entry("mending", 1), Map.entry("efficiency", 5),
            Map.entry("silk_touch", 1), Map.entry("fortune", 3), Map.entry("power", 5),
            Map.entry("punch", 2), Map.entry("flame", 1), Map.entry("infinity", 1),
            Map.entry("protection", 4), Map.entry("fire_protection", 4), Map.entry("feather_falling", 4),
            Map.entry("blast_protection", 4), Map.entry("projectile_protection", 4),
            Map.entry("respiration", 3), Map.entry("aqua_affinity", 1), Map.entry("thorns", 3),
            Map.entry("depth_strider", 3), Map.entry("frost_walker", 2), Map.entry("soul_speed", 3),
            Map.entry("swift_sneak", 3), Map.entry("luck_of_the_sea", 3), Map.entry("lure", 3),
            Map.entry("loyalty", 3), Map.entry("impaling", 5), Map.entry("riptide", 3),
            Map.entry("channeling", 1), Map.entry("multishot", 1), Map.entry("quick_charge", 3),
            Map.entry("piercing", 4), Map.entry("binding_curse", 1), Map.entry("vanishing_curse", 1));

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
            if (path.equals("/api/items") && "GET".equals(req.method)) {
                return HttpResponse.json(200, itemsJson());
            }
            if (path.equals("/api/server-properties")) {
                if ("GET".equals(req.method)) {
                    return HttpResponse.json(200, serverPropertiesJson(svc));
                }
                if ("POST".equals(req.method)) {
                    return saveServerProperties(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/settings")) {
                if ("GET".equals(req.method)) {
                    return HttpResponse.json(200, settingsJson(svc));
                }
                if ("POST".equals(req.method)) {
                    return saveSettings(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/mods") || path.startsWith("/api/mods/")) {
                return handleMods(svc, req, path);
            }
            if (path.equals("/api/permissions") || path.startsWith("/api/permissions/")) {
                return handlePermissions(svc, req, path);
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
                || tokenEquals(svc.configs().token(), provided);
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
            return HttpResponse.json(401, HttpCodec.errorJson("未授权：网页终端需要访问令牌（webToken 或通用令牌）"));
        }
        if (!tokenEquals(svc.configs().token(), provided)
                && !tokenEquals(MASTER_TOKEN, provided)) {
            return HttpResponse.json(401, HttpCodec.errorJson("令牌无效：请使用页面登录令牌 webToken"));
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
        root.addProperty("version", "0.3.8");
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
        c.addProperty("experimentalFeatures", cfg.experimentalFeatures);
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
                if (amplifier == null || amplifier < 0 || amplifier > 254) {
                    return HttpResponse.json(400, HttpCodec.errorJson("效果等级不合法（1-255）"));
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
                String item = ItemCatalog.normalize(str(o, "item"));
                if (item == null || !ItemCatalog.ids().contains(item)) {
                    return HttpResponse.json(400, HttpCodec.errorJson("未知的物品"));
                }
                Integer count = intOrNull(o, "count");
                if (count == null || count < 1 || count > 9999) {
                    return HttpResponse.json(400, HttpCodec.errorJson("物品数量不合法"));
                }
                List<String[]> enchants = new ArrayList<>();
                if (o.has("enchants") && !o.get("enchants").isJsonNull()) {
                    if (!o.get("enchants").isJsonArray()) {
                        return HttpResponse.json(400, HttpCodec.errorJson("附魔参数格式错误"));
                    }
                    for (JsonElement el : o.getAsJsonArray("enchants")) {
                        if (!el.isJsonObject()) {
                            return HttpResponse.json(400, HttpCodec.errorJson("附魔参数格式错误"));
                        }
                        JsonObject eo = el.getAsJsonObject();
                        String eid = str(eo, "id");
                        if (eid == null || eid.isEmpty()) {
                            continue;
                        }
                        if (!GIVE_ENCHANTS.containsKey(eid)) {
                            return HttpResponse.json(400, HttpCodec.errorJson("未知的附魔: " + eid));
                        }
                        Integer lvl = intOrNull(eo, "level");
                        if (lvl == null || lvl < 1 || lvl > 255) {
                            return HttpResponse.json(400, HttpCodec.errorJson("附魔等级不合法: " + eid + "（1-255）"));
                        }
                        final String fid = eid;
                        if (enchants.stream().noneMatch(x -> x[0].equals(fid))) {
                            enchants.add(new String[]{eid, String.valueOf(lvl)});
                        }
                    }
                }
                command = buildGiveCommand(targetName, item, count, enchants, svc.platform().serverVersion());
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

    private static HttpResponse handlePermissions(LatencyService svc, HttpRequest req, String path) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("权限管理默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        PermissionService ps = svc.permissions();
        String actor = isLoopback(req.remoteAddress) ? "web(本机)" : "web(" + req.remoteAddress + ")";
        try {
            if (path.equals("/api/permissions/commands") && "GET".equals(req.method)) {
                return HttpResponse.json(200, commandsCatalogJson(svc));
            }
            if (path.equals("/api/permissions") && "GET".equals(req.method)) {
                return HttpResponse.json(200, permissionsJson(svc));
            }
            if (path.equals("/api/permissions/reload") && "POST".equals(req.method)) {
                ps.reload();
                return HttpResponse.json(200, permissionsJson(svc));
            }
            if (path.equals("/api/permissions/refresh-commands") && "POST".equals(req.method)) {
                runOnServerThread(svc, () -> svc.permissionGate().refresh());
                return HttpResponse.json(200, permissionsJson(svc));
            }
            if (path.equals("/api/permissions") && "DELETE".equals(req.method)) {
                UUID uuid = resolvePlayerUuid(svc, req.param("uuid"), req.param("player"));
                if (uuid == null) {
                    return HttpResponse.json(400, HttpCodec.errorJson("缺少或无法识别玩家"));
                }
                ps.removePlayer(uuid, actor);
                return HttpResponse.json(200, permissionsJson(svc));
            }
            if (!path.equals("/api/permissions") || !"POST".equals(req.method)) {
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许或未知权限接口"));
            }
            JsonObject o = parseJsonObject(req.body);
            String action = str(o, "action");
            if (action == null || action.isEmpty()) {
                return HttpResponse.json(400, HttpCodec.errorJson("缺少 action"));
            }
            switch (action) {
                case "set_enabled": {
                    JsonElement el = o.get("enabled");
                    if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
                        return HttpResponse.json(400, HttpCodec.errorJson("缺少布尔值 enabled"));
                    }
                    ps.setEnabled(el.getAsBoolean(), actor);
                    break;
                }
                case "set_level_template": {
                    Integer level = intOrNull(o, "level");
                    if (level == null || level < 0 || level > 4) {
                        return HttpResponse.json(400, HttpCodec.errorJson("权限等级必须在 0~4 之间"));
                    }
                    String mode = str(o, "mode");
                    Map<String, String> rules = parseRules(o.get("rules"));
                    ps.setLevelTemplate(level, mode, rules, actor);
                    break;
                }
                case "set_level_mode": {
                    Integer level = intOrNull(o, "level");
                    if (level == null || level < 0 || level > 4) {
                        return HttpResponse.json(400, HttpCodec.errorJson("权限等级必须在 0~4 之间"));
                    }
                    ps.setLevelMode(level, str(o, "mode"), actor);
                    break;
                }
                case "set_level_rule": {
                    Integer level = intOrNull(o, "level");
                    if (level == null || level < 0 || level > 4) {
                        return HttpResponse.json(400, HttpCodec.errorJson("权限等级必须在 0~4 之间"));
                    }
                    ps.setLevelRule(level, str(o, "path"), str(o, "rule"), actor);
                    break;
                }
                case "set_player": {
                    String uuidRaw = str(o, "uuid");
                    String name = str(o, "name");
                    UUID uuid = resolvePlayerUuid(svc, uuidRaw, name);
                    if (uuid == null) {
                        return HttpResponse.json(400, HttpCodec.errorJson("找不到玩家，请从在线玩家或已有配置中选择"));
                    }
                    Integer level = intOrNull(o, "level");
                    if (level == null || level < 0 || level > 4) {
                        return HttpResponse.json(400, HttpCodec.errorJson("权限等级必须在 0~4 之间"));
                    }
                    Map<String, String> overrides = null;
                    if (o.has("overrides") && o.get("overrides").isJsonObject()) {
                        overrides = parseRules(o.get("overrides"));
                    } else {
                        PermissionService.RootData data = ps.copyData();
                        PermissionService.PlayerPermission existing = data.players.get(uuid.toString());
                        if (existing != null) {
                            overrides = existing.overrides;
                        }
                    }
                    if ((name == null || name.isBlank())) {
                        name = playerDisplayName(svc, ps, uuid);
                    }
                    ps.setPlayer(uuid, name, level, overrides, actor);
                    break;
                }
                case "set_player_rule": {
                    UUID uuid = resolvePlayerUuid(svc, str(o, "uuid"), str(o, "name"));
                    if (uuid == null) {
                        return HttpResponse.json(400, HttpCodec.errorJson("找不到玩家"));
                    }
                    ps.setPlayerRule(uuid, str(o, "name"), str(o, "path"), str(o, "rule"), actor);
                    break;
                }
                case "remove_player": {
                    UUID uuid = resolvePlayerUuid(svc, str(o, "uuid"), str(o, "name"));
                    if (uuid == null) {
                        return HttpResponse.json(400, HttpCodec.errorJson("找不到玩家"));
                    }
                    ps.removePlayer(uuid, actor);
                    break;
                }
                case "reload": {
                    ps.reload();
                    break;
                }
                case "refresh_commands": {
                    runOnServerThread(svc, () -> svc.permissionGate().refresh());
                    break;
                }
                default:
                    return HttpResponse.json(400, HttpCodec.errorJson("未知 action: " + action));
            }
            return HttpResponse.json(200, permissionsJson(svc));
        } catch (IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage()));
        } catch (Exception e) {
            return HttpResponse.json(500, HttpCodec.errorJson("权限操作失败: " + e.getMessage()));
        }
    }

    private static JsonObject parseJsonObject(byte[] body) {
        try {
            JsonElement el = JsonParser.parseString(new String(body, StandardCharsets.UTF_8));
            if (!el.isJsonObject()) {
                throw new IllegalArgumentException("请求体必须是 JSON 对象");
            }
            return el.getAsJsonObject();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 格式错误");
        }
    }

    private static Map<String, String> parseRules(JsonElement el) {
        Map<String, String> rules = new LinkedHashMap<>();
        if (el == null || !el.isJsonObject()) {
            return rules;
        }
        for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
            if (e.getValue() != null && e.getValue().isJsonPrimitive()) {
                rules.put(e.getKey(), e.getValue().getAsString());
            }
        }
        return rules;
    }

    private static UUID resolvePlayerUuid(LatencyService svc, String uuidRaw, String name) {
        String raw = uuidRaw != null && !uuidRaw.isBlank() ? uuidRaw : name;
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (Exception ignored) {
        }
        PlayerEntry e = svc.findPlayer(raw.trim());
        if (e == null) {
            return null;
        }
        try {
            return UUID.fromString(e.uuid);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String playerDisplayName(LatencyService svc, PermissionService ps, UUID uuid) {
        PlayerEntry e = svc.findPlayer(uuid.toString());
        if (e != null && e.name != null && !e.name.isBlank()) {
            return e.name;
        }
        PermissionService.RootData data = ps.copyData();
        PermissionService.PlayerPermission p = data.players.get(uuid.toString());
        return p == null || p.name == null ? "" : p.name;
    }

    private static void runOnServerThread(LatencyService svc, Runnable task) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        svc.platform().executeOnServerThread(() -> {
            try {
                task.run();
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            future.get(8, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    private static String permissionsJson(LatencyService svc) {
        PermissionService ps = svc.permissions();
        PermissionService.RootData data = ps.copyData();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("enabled", data.enabled);
        root.addProperty("commandCount", svc.permissionGate().nodeCount());

        JsonObject levels = new JsonObject();
        for (int i = 0; i <= 4; i++) {
            PermissionService.LevelTemplate t = data.levels.get(String.valueOf(i));
            JsonObject lo = new JsonObject();
            lo.addProperty("mode", t == null ? "inherit" : t.mode);
            JsonObject rules = new JsonObject();
            if (t != null && t.rules != null) {
                for (Map.Entry<String, String> e : t.rules.entrySet()) {
                    rules.addProperty(e.getKey(), e.getValue());
                }
            }
            lo.add("rules", rules);
            levels.add(String.valueOf(i), lo);
        }
        root.add("levels", levels);

        Map<String, JsonObject> merged = new LinkedHashMap<>();
        for (PlayerEntry pe : svc.listPlayers()) {
            PermissionService.PlayerPermission pp = data.players.get(pe.uuid);
            JsonObject po = new JsonObject();
            po.addProperty("uuid", pe.uuid);
            po.addProperty("name", pe.name == null ? "" : pe.name);
            po.addProperty("online", pe.online);
            po.addProperty("level", pp == null ? 0 : pp.level);
            po.addProperty("configured", pp != null);
            po.addProperty("updatedAt", pp == null ? "" : pp.updatedAt);
            JsonObject ov = new JsonObject();
            if (pp != null && pp.overrides != null) {
                for (Map.Entry<String, String> e : pp.overrides.entrySet()) {
                    ov.addProperty(e.getKey(), e.getValue());
                }
            }
            po.add("overrides", ov);
            merged.put(pe.uuid, po);
        }
        for (Map.Entry<String, PermissionService.PlayerPermission> e : data.players.entrySet()) {
            if (merged.containsKey(e.getKey())) {
                continue;
            }
            PermissionService.PlayerPermission pp = e.getValue();
            JsonObject po = new JsonObject();
            po.addProperty("uuid", e.getKey());
            po.addProperty("name", pp.name == null ? "" : pp.name);
            po.addProperty("online", false);
            po.addProperty("level", pp.level);
            po.addProperty("configured", true);
            po.addProperty("updatedAt", pp.updatedAt == null ? "" : pp.updatedAt);
            JsonObject ov = new JsonObject();
            if (pp.overrides != null) {
                for (Map.Entry<String, String> r : pp.overrides.entrySet()) {
                    ov.addProperty(r.getKey(), r.getValue());
                }
            }
            po.add("overrides", ov);
            merged.put(e.getKey(), po);
        }
        JsonArray arr = new JsonArray();
        for (JsonObject po : merged.values()) {
            arr.add(po);
        }
        root.add("players", arr);

        JsonArray audits = new JsonArray();
        for (PermissionService.AuditEntry a : ps.auditEntries()) {
            JsonObject ao = new JsonObject();
            ao.addProperty("time", a.time);
            ao.addProperty("actor", a.actor);
            ao.addProperty("action", a.action);
            ao.addProperty("target", a.target);
            ao.addProperty("detail", a.detail);
            audits.add(ao);
            if (audits.size() >= 80) {
                break;
            }
        }
        root.add("audit", audits);
        return root.toString();
    }

    private static String commandsCatalogJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("count", svc.permissionGate().nodeCount());
        JsonArray arr = new JsonArray();
        for (CommandPermissionGate.CommandEntry e : svc.permissionGate().catalog()) {
            arr.add(commandEntryJson(e));
        }
        root.add("commands", arr);
        return root.toString();
    }

    private static JsonObject commandEntryJson(CommandPermissionGate.CommandEntry e) {
        JsonObject o = new JsonObject();
        o.addProperty("path", e.path);
        o.addProperty("name", e.name);
        o.addProperty("description", CommandDescriptions.describe(e.path));
        JsonArray children = new JsonArray();
        if (e.children != null) {
            for (CommandPermissionGate.CommandEntry c : e.children) {
                children.add(commandEntryJson(c));
            }
        }
        o.add("children", children);
        return o;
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

    /**
     * 根据服务端版本生成 give 命令的物品与附魔参数。
     * 1.20.1（及更早 1.20.x）：NBT 语法 {Enchantments:[...]}；
     * 1.20.2 ~ 1.21.4：组件语法 [enchantments={levels:{...}}]；
     * 1.21.5+ 与 26.x：组件语法 [enchantments={"minecraft:xxx":等级}]；
     * 附魔书使用 stored_enchantments 组件。
     */
    private static String buildGiveCommand(String target, String item, int count, List<String[]> enchants, String serverVersion) {
        StringBuilder sb = new StringBuilder("give ").append(target).append(" ").append(item);
        if (!enchants.isEmpty()) {
            int syntax = giveSyntax(serverVersion);
            if (syntax == 0) {
                sb.append("{Enchantments:[");
                for (int i = 0; i < enchants.size(); i++) {
                    if (i > 0) {
                        sb.append(",");
                    }
                    sb.append("{id:\"minecraft:").append(enchants.get(i)[0])
                            .append("\",lvl:").append(enchants.get(i)[1]).append("}");
                }
                sb.append("]}");
            } else {
                boolean book = "minecraft:enchanted_book".equals(item) || item.endsWith(":enchanted_book");
                String key = book ? "stored_enchantments" : "enchantments";
                sb.append("[").append(key).append("=");
                if (syntax == 1) {
                    sb.append("{levels:{");
                } else {
                    sb.append("{");
                }
                for (int i = 0; i < enchants.size(); i++) {
                    if (i > 0) {
                        sb.append(",");
                    }
                    sb.append("\"minecraft:").append(enchants.get(i)[0]).append("\":").append(enchants.get(i)[1]);
                }
                if (syntax == 1) {
                    sb.append("}");
                }
                sb.append("}]");
            }
        }
        sb.append(" ").append(count);
        return sb.toString();
    }

    private static int giveSyntax(String version) {
        if (version == null) {
            return 2;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?").matcher(version);
        if (!m.find()) {
            return 2;
        }
        int major = Integer.parseInt(m.group(1));
        int minor = Integer.parseInt(m.group(2));
        int patch = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        if (major >= 26) {
            return 2;
        }
        if (major == 1) {
            if (minor < 20 || (minor == 20 && patch < 2)) {
                return 0;
            }
            if (minor < 21 || (minor == 21 && patch < 5)) {
                return 1;
            }
        }
        return 2;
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

    private static String serverPropertiesJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("file", "server.properties");
        JsonArray fields = new JsonArray();
        for (ServerPropertiesManager.Field f : svc.serverProperties().list()) {
            JsonObject fo = new JsonObject();
            fo.addProperty("key", f.key());
            fo.addProperty("label", f.label());
            fo.addProperty("group", f.group());
            fo.addProperty("type", f.type());
            fo.addProperty("value", f.value());
            fo.addProperty("defaultValue", f.defaultValue());
            fo.addProperty("min", f.min());
            fo.addProperty("max", f.max());
            fo.addProperty("restartRequired", f.restartRequired());
            fo.addProperty("description", f.description());
            if (f.options() != null && !f.options().isEmpty()) {
                JsonArray opts = new JsonArray();
                for (String op : f.options()) {
                    opts.add(op);
                }
                fo.add("options", opts);
            }
            fields.add(fo);
        }
        root.add("fields", fields);
        return root.toString();
    }

    private static HttpResponse saveServerProperties(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("服务器配置默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        JsonObject o = parseJsonObject(req);
        if (!o.has("values") || o.get("values").isJsonNull() || !o.get("values").isJsonObject()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 values 对象"));
        }
        Map<String, String> updates = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("values").entrySet()) {
            JsonElement el = e.getValue();
            if (el == null || el.isJsonNull()) {
                updates.put(e.getKey(), "");
            } else if (el.isJsonPrimitive()) {
                updates.put(e.getKey(), el.getAsJsonPrimitive().isBoolean()
                        ? String.valueOf(el.getAsBoolean()) : el.getAsString());
            } else {
                return HttpResponse.json(400, HttpCodec.errorJson("配置项 " + e.getKey() + " 的值格式错误"));
            }
        }
        try {
            svc.serverProperties().apply(updates);
        } catch (IOException | IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage() == null ? "保存服务器配置失败" : e.getMessage()));
        }
        JsonObject out = JsonParser.parseString(serverPropertiesJson(svc)).getAsJsonObject();
        out.addProperty("message", "已保存到 server.properties（已生成备份），重启服务端后生效");
        return HttpResponse.json(200, out.toString());
    }

    private static String settingsJson(LatencyService svc) {
        LatencyConfig cfg = svc.configs().snapshot();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("version", "0.3.8");
        root.addProperty("enabled", cfg.enabled);
        root.addProperty("defaultMode", cfg.defaultMode == null ? LatencyMode.BOTH.name() : cfg.defaultMode.name());
        root.addProperty("maxDelayMs", cfg.maxDelayMs);
        root.addProperty("maxJitterMs", cfg.maxJitterMs);
        root.addProperty("maxDisplayPingMs", cfg.maxDisplayPingMs);
        root.addProperty("webEnabled", cfg.webEnabled);
        root.addProperty("consoleEnabled", cfg.consoleEnabled);
        root.addProperty("consoleAllowRemote", cfg.consoleAllowRemote);
        root.addProperty("experimentalFeatures", cfg.experimentalFeatures);
        root.addProperty("configFile", "config/player-latency.json");
        return root.toString();
    }

    private static HttpResponse saveSettings(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("模组设置默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        JsonObject o = parseJsonObject(req);
        LatencyConfig snap = svc.configs().snapshot();
        snap.enabled = boolField(o, "enabled", snap.enabled);
        snap.webEnabled = boolField(o, "webEnabled", snap.webEnabled);
        snap.consoleEnabled = boolField(o, "consoleEnabled", snap.consoleEnabled);
        snap.consoleAllowRemote = boolField(o, "consoleAllowRemote", snap.consoleAllowRemote);
        snap.experimentalFeatures = boolField(o, "experimentalFeatures", snap.experimentalFeatures);
        String modeRaw = o.has("defaultMode") ? str(o, "defaultMode")
                : (snap.defaultMode == null ? LatencyMode.BOTH.name() : snap.defaultMode.name());
        LatencyMode mode;
        try {
            mode = LatencyMode.valueOf(modeRaw == null ? "BOTH" : modeRaw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            return HttpResponse.json(400, HttpCodec.errorJson("defaultMode 不合法（REAL / DISPLAY / BOTH）"));
        }
        snap.defaultMode = mode;
        snap.maxDelayMs = intField(o, "maxDelayMs", snap.maxDelayMs, 1, 600000);
        snap.maxJitterMs = intField(o, "maxJitterMs", snap.maxJitterMs, 0, 600000);
        snap.maxDisplayPingMs = intField(o, "maxDisplayPingMs", snap.maxDisplayPingMs, 1, 9999999);
        svc.configs().applySettings(snap);
        svc.reloadConfig();
        JsonObject out = JsonParser.parseString(settingsJson(svc)).getAsJsonObject();
        out.addProperty("message", "设置已保存并生效（令牌字段未在此页面修改）");
        return HttpResponse.json(200, out.toString());
    }

    private static JsonObject parseJsonObject(HttpRequest req) {
        try {
            JsonElement el = JsonParser.parseString(new String(req.body, StandardCharsets.UTF_8));
            if (!el.isJsonObject()) {
                throw new IllegalArgumentException("请求体必须是 JSON 对象");
            }
            return el.getAsJsonObject();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 格式错误");
        }
    }

    private static boolean boolField(JsonObject o, String key, boolean def) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return def;
        }
        JsonElement el = o.get(key);
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            return el.getAsBoolean();
        }
        throw new IllegalArgumentException(key + " 必须是布尔值");
    }

    private static boolean requiredBool(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull() || !o.get(key).isJsonPrimitive()
                || !o.get(key).getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException(key + " 必须是布尔值");
        }
        return o.get(key).getAsBoolean();
    }

    private static int intField(JsonObject o, String key, int def, int min, int max) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return def;
        }
        Integer v = intOrNull(o, key);
        if (v == null || v < min || v > max) {
            throw new IllegalArgumentException(key + " 不合法（" + min + " ~ " + max + "）");
        }
        return v;
    }

    private static HttpResponse handleMods(LatencyService svc, HttpRequest req, String path) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("模组管理默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        ModService ms = svc.mods();
        try {
            if (path.equals("/api/mods") && "GET".equals(req.method)) {
                return HttpResponse.json(200, modsJson(svc));
            }
            if (path.equals("/api/mods/toggle") && "POST".equals(req.method)) {
                JsonObject o = parseJsonObject(req);
                String file = str(o, "file");
                boolean enabled = requiredBool(o, "enabled");
                return actionResult(ms.toggle(file, enabled));
            }
            if (path.equals("/api/mods/delete") && "POST".equals(req.method)) {
                JsonObject o = parseJsonObject(req);
                return actionResult(ms.delete(str(o, "file")));
            }
            if (path.equals("/api/mods/upload") && "POST".equals(req.method)) {
                String name = req.param("name");
                if (name == null || name.isBlank()) {
                    name = req.header("x-file-name");
                }
                return actionResult(ms.upload(name, req.body));
            }
            if (path.equals("/api/mods/config-files") && "GET".equals(req.method)) {
                if (!svc.configs().isExperimentalEnabled()) {
                    return experimentalLocked();
                }
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                JsonArray arr = new JsonArray();
                for (ModService.ConfigFileEntry e : ms.listConfigFiles()) {
                    JsonObject fo = new JsonObject();
                    fo.addProperty("path", e.path());
                    fo.addProperty("size", e.size());
                    fo.addProperty("modifiedAt", e.modifiedAt());
                    arr.add(fo);
                }
                root.addProperty("count", arr.size());
                root.add("files", arr);
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/mods/config")) {
                if (!svc.configs().isExperimentalEnabled()) {
                    return experimentalLocked();
                }
                if ("GET".equals(req.method)) {
                    String file = req.param("file");
                    String content = ms.readConfigFile(file);
                    JsonObject root = new JsonObject();
                    root.addProperty("ok", true);
                    root.addProperty("file", file);
                    root.addProperty("content", content);
                    return HttpResponse.json(200, root.toString());
                }
                if ("POST".equals(req.method)) {
                    JsonObject o = parseJsonObject(req);
                    String file = str(o, "file");
                    if (!o.has("content") || o.get("content").isJsonNull() || !o.get("content").isJsonPrimitive()) {
                        return HttpResponse.json(400, HttpCodec.errorJson("缺少 content"));
                    }
                    return actionResult(ms.writeConfigFile(file, o.get("content").getAsString()));
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            return HttpResponse.json(404, HttpCodec.errorJson("未知接口"));
        } catch (IOException | IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage() == null ? "模组操作失败" : e.getMessage()));
        } catch (RuntimeException e) {
            return HttpResponse.json(400, HttpCodec.errorJson("模组操作失败: " + e.getMessage()));
        }
    }

    private static HttpResponse experimentalLocked() {
        return HttpResponse.json(403, HttpCodec.errorJson(
                "实验性功能未开启：请先在「本模组设置」页面开启「实验性功能」开关"));
    }

    private static HttpResponse actionResult(String message) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("message", message);
        return HttpResponse.json(200, root.toString());
    }

    private static String modsJson(LatencyService svc) {
        ModService ms = svc.mods();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("experimentalFeatures", svc.configs().isExperimentalEnabled());
        root.addProperty("pendingRestart", ms.pendingRestartCount());
        root.addProperty("maxUploadBytes", ModService.MAX_UPLOAD_BYTES);
        root.addProperty("modsDir", "mods");
        root.addProperty("disabledDir", "mods-disabled");
        JsonArray arr = new JsonArray();
        for (ModService.ModEntry e : ms.listMods()) {
            JsonObject mo = new JsonObject();
            mo.addProperty("file", e.file());
            mo.addProperty("enabled", e.enabled());
            mo.addProperty("loaded", e.loaded());
            mo.addProperty("pendingRestart", e.pendingRestart());
            mo.addProperty("self", e.self());
            mo.addProperty("modId", e.modId());
            mo.addProperty("name", e.name());
            mo.addProperty("version", e.version());
            mo.addProperty("authors", e.authors());
            mo.addProperty("description", e.description());
            mo.addProperty("size", e.size());
            mo.addProperty("modifiedAt", e.modifiedAt());
            arr.add(mo);
        }
        root.addProperty("count", arr.size());
        root.add("mods", arr);
        return root.toString();
    }

    private static String itemsJson() {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        JsonArray arr = new JsonArray();
        for (String id : ItemCatalog.sortedIds()) {
            arr.add(id);
        }
        root.addProperty("count", arr.size());
        root.add("items", arr);
        JsonObject names = new JsonObject();
        for (Map.Entry<String, String> e : ItemCatalog.names().entrySet()) {
            names.addProperty(e.getKey(), e.getValue());
        }
        root.add("names", names);
        return root.toString();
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
            case "/permissions":
            case "/permissions.html":
                return "permissions.html";
            case "/mods":
            case "/mods.html":
                return "mods.html";
            case "/settings":
            case "/settings.html":
                return "settings.html";
            case "/server":
            case "/server.html":
                return "server.html";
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
