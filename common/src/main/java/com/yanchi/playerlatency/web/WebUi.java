package com.yanchi.playerlatency.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yanchi.playerlatency.config.ConfigManager;
import com.yanchi.playerlatency.config.LatencyConfig;
import com.yanchi.playerlatency.config.ServerPropertiesManager;
import com.yanchi.playerlatency.console.ConsoleService;
import com.yanchi.playerlatency.core.LatencyService;
import com.yanchi.playerlatency.core.PlayerEntry;
import com.yanchi.playerlatency.game.GameRulesService;
import com.yanchi.playerlatency.game.ItemCatalog;
import com.yanchi.playerlatency.mod.ModService;
import com.yanchi.playerlatency.mod.UpdateChecker;
import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;
import com.yanchi.playerlatency.ops.ActionHistory;
import com.yanchi.playerlatency.ops.BackupService;
import com.yanchi.playerlatency.ops.MetricsService;
import com.yanchi.playerlatency.ops.WorldBackupService;
import com.yanchi.playerlatency.permission.CommandDescriptions;
import com.yanchi.playerlatency.permission.CommandPermissionGate;
import com.yanchi.playerlatency.permission.PermissionService;
import com.yanchi.playerlatency.security.AuditLog;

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
        HttpResponse denied = authorize(svc, req);
        if (denied != null) {
            return denied;
        }
        try {
            if (path.equals("/api/state") && "GET".equals(req.method)) {
                return HttpResponse.json(200, stateJson(svc));
            }
            if (path.equals("/api/metrics") && "GET".equals(req.method)) {
                return HttpResponse.json(200, metricsJson(svc));
            }
            if (path.equals("/api/audit") && "GET".equals(req.method)) {
                return HttpResponse.json(200, auditJson(svc, req));
            }
            if (path.equals("/api/backups") || path.startsWith("/api/backups/")) {
                return handleBackups(svc, req, path);
            }
            if (path.equals("/api/presets")) {
                if ("POST".equals(req.method)) {
                    return savePreset(svc, req);
                }
                if ("DELETE".equals(req.method)) {
                    return deletePreset(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/schedules")) {
                if ("GET".equals(req.method)) {
                    return HttpResponse.json(200, schedulesJson(svc));
                }
                if ("POST".equals(req.method)) {
                    return saveSchedule(svc, req);
                }
                if ("DELETE".equals(req.method)) {
                    return deleteSchedule(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/system/restart")) {
                if ("POST".equals(req.method)) {
                    return startRestart(svc, req);
                }
                if ("DELETE".equals(req.method)) {
                    return cancelRestart(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/world-backups") || path.startsWith("/api/world-backups/")) {
                return handleWorldBackups(svc, req, path);
            }
            if (path.equals("/api/player-history/undo") && "POST".equals(req.method)) {
                return undoPlayerAction(svc, req);
            }
            if (path.equals("/api/player-history")) {
                if ("GET".equals(req.method)) {
                    return HttpResponse.json(200, playerHistoryJson(svc));
                }
                if ("DELETE".equals(req.method)) {
                    svc.actionHistory().clear();
                    return HttpResponse.json(200, playerHistoryJson(svc));
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
            }
            if (path.equals("/api/players/temp")) {
                if ("POST".equals(req.method)) {
                    return setTempDelay(svc, req);
                }
                if ("DELETE".equals(req.method)) {
                    return clearTempDelay(svc, req);
                }
                return HttpResponse.json(405, HttpCodec.errorJson("方法不允许"));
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
            if (path.equals("/api/settings/token") && "POST".equals(req.method)) {
                return rotateToken(svc, req);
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

    private static String actorOf(HttpRequest req) {
        return isLoopback(req.remoteAddress) ? "web(本机)" : "web(" + (req.remoteAddress == null ? "未知" : req.remoteAddress) + ")";
    }

    /** 校验令牌、限流与会话超时；通过时返回 null，否则返回错误响应 */
    private static HttpResponse authorize(LatencyService svc, HttpRequest req) {
        String ip = req.remoteAddress;
        long blocked = svc.webSecurity().blockedSeconds(ip);
        if (blocked > 0) {
            return HttpResponse.json(429, HttpCodec.errorJson("登录失败次数过多，请在 " + blocked + " 秒后重试"));
        }
        String provided = tokenFrom(req);
        boolean valid = provided != null && !provided.isEmpty()
                && (tokenEquals(MASTER_TOKEN, provided) || tokenEquals(svc.configs().token(), provided));
        if (!valid) {
            if (provided != null && !provided.isEmpty()) {
                svc.webSecurity().recordFailure(ip);
            }
            return HttpResponse.json(401, HttpCodec.errorJson("未授权：令牌无效或未填写（启动日志 / config/player-latency.json 的 webToken）"));
        }
        svc.webSecurity().recordSuccess(ip);
        if (svc.webSecurity().sessionExpired(svc.configs().sessionTimeoutMinutes())) {
            return HttpResponse.json(401, HttpCodec.errorJson("会话已过期（空闲超过 " + svc.configs().sessionTimeoutMinutes() + " 分钟），请重新输入令牌"));
        }
        svc.webSecurity().touch();
        return null;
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
                String cmdText = o.get("command").getAsString().trim();
                ConsoleService.ExecResult result = console.execute(cmdText);
                svc.audit().record(actorOf(req), "服务端终端", "执行命令", "控制台",
                        cmdText + " -> " + result.message());
                if (!result.ok()) {
                    return HttpResponse.json(200, HttpCodec.errorJson(result.message()));
                }
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("message", result.message());
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/console/export") && "GET".equals(req.method)) {
                String q = req.param("q");
                String keyword = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
                StringBuilder sb = new StringBuilder();
                for (ConsoleService.LogLine line : console.allLines()) {
                    if (!keyword.isEmpty() && !line.text().toLowerCase(Locale.ROOT).contains(keyword)) {
                        continue;
                    }
                    sb.append(line.text()).append("\n");
                }
                return HttpResponse.text(200, sb.toString());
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
        root.addProperty("version", "0.3.10");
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
        c.addProperty("sessionTimeoutMinutes", cfg.sessionTimeoutMinutes);
        root.add("config", c);

        JsonArray presets = new JsonArray();
        for (Map.Entry<String, LatencyConfig.Preset> pe : cfg.presets.entrySet()) {
            presets.add(presetJson(pe.getKey(), pe.getValue()));
        }
        root.add("presets", presets);

        JsonArray schedArr = new JsonArray();
        for (LatencyConfig.ScheduleRule rule : cfg.schedules) {
            schedArr.add(scheduleJson(rule));
        }
        root.add("schedules", schedArr);
        long restartRemain = svc.restartRemainingSeconds();
        root.addProperty("restarting", restartRemain > 0);
        root.addProperty("restartRemainingSeconds", restartRemain);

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
            try {
                LatencyService.TempDelay td = svc.tempDelay(UUID.fromString(e.uuid));
                if (td != null) {
                    po.addProperty("tempDelayMs", td.delayMs);
                    po.addProperty("tempJitterMs", td.jitterMs);
                    po.addProperty("tempRemainingSeconds", Math.max(1L, (td.until - System.currentTimeMillis() + 999L) / 1000L));
                }
            } catch (Exception ignored) {
            }
            try {
                LatencyService.ScheduleOverride so = svc.scheduleOverride(UUID.fromString(e.uuid));
                if (so != null) {
                    po.addProperty("scheduleName", so.ruleName);
                    po.addProperty("scheduleDelayMs", so.delayMs);
                    po.addProperty("scheduleJitterMs", so.jitterMs);
                }
            } catch (Exception ignored) {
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
        JsonArray nums = new JsonArray();
        for (GameRulesService.NumberEntry e : svc.gameRules().listNumbers()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", e.id());
            o.addProperty("label", e.label());
            o.addProperty("group", e.group());
            o.addProperty("value", e.value());
            nums.add(o);
        }
        root.add("numbers", nums);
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
        if (action == null || action.isEmpty()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 action"));
        }
        List<String> names = new ArrayList<>();
        if (o.has("players") && o.get("players").isJsonArray()) {
            for (JsonElement el : o.getAsJsonArray("players")) {
                if (el.isJsonPrimitive()) {
                    String n = el.getAsString().trim();
                    if (!n.isEmpty() && !names.contains(n)) {
                        names.add(n);
                    }
                }
            }
        } else {
            String player = str(o, "player");
            if (player != null && !player.isEmpty()) {
                names.add(player);
            }
        }
        if (names.isEmpty()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少玩家"));
        }
        if (names.size() > 50) {
            return HttpResponse.json(400, HttpCodec.errorJson("单次最多批量操作 50 位玩家"));
        }
        for (String n : names) {
            if (!n.matches("[A-Za-z0-9_]{1,16}")) {
                return HttpResponse.json(400, HttpCodec.errorJson("玩家名称不合法: " + n));
            }
        }
        String actor = actorOf(req);
        JsonArray results = new JsonArray();
        int success = 0;
        String lastError = null;
        String lastCommand = null;
        for (String player : names) {
            JsonObject r = new JsonObject();
            r.addProperty("player", player);
            PlayerEntry target = findOnlinePlayer(svc, player);
            if (target == null) {
                r.addProperty("ok", false);
                r.addProperty("error", "玩家不在线或不存在: " + player);
                lastError = "玩家不在线或不存在: " + player;
                results.add(r);
                continue;
            }
            String targetName = target.name.isEmpty() ? target.uuid : target.name;
            try {
                BuiltCommand bc = buildPlayerCommand(svc, targetName, action, o);
                String command = bc.command();
                svc.platform().executeServerCommand(command).get(8, java.util.concurrent.TimeUnit.SECONDS);
                r.addProperty("ok", true);
                r.addProperty("command", command);
                lastCommand = command;
                success++;
                svc.actionHistory().record(actor, action, targetName, command, bc.undo());
                svc.audit().record(actor, "玩家操作", action, targetName, command);
            } catch (IllegalArgumentException e) {
                if (names.size() == 1) {
                    return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage()));
                }
                r.addProperty("ok", false);
                r.addProperty("error", e.getMessage());
                lastError = e.getMessage();
            } catch (Exception e) {
                if (names.size() == 1) {
                    return HttpResponse.json(500, HttpCodec.errorJson("执行失败: " + e.getMessage()));
                }
                r.addProperty("ok", false);
                r.addProperty("error", "执行失败: " + e.getMessage());
                lastError = "执行失败: " + e.getMessage();
            }
            results.add(r);
        }
        if (success == 0) {
            return HttpResponse.json(400, HttpCodec.errorJson(lastError == null ? "执行失败" : lastError));
        }
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("action", action);
        root.addProperty("count", success);
        if (names.size() == 1) {
            root.addProperty("command", lastCommand);
            root.addProperty("message", "已执行: " + lastCommand);
        } else {
            root.addProperty("message", "批量执行完成：" + success + " / " + names.size() + " 位玩家成功");
        }
        root.add("results", results);
        return HttpResponse.json(200, root.toString());
    }

    private record BuiltCommand(String command, String undo) {
    }

    /** 校验参数并为指定目标玩家构造白名单内的原版命令；参数不合法时抛出 IllegalArgumentException */
    private static BuiltCommand buildPlayerCommand(LatencyService svc, String targetName, String action, JsonObject o) {
        String command;
        String undo = null;
        switch (action) {
            case "gamemode": {
                String mode = str(o, "mode");
                if (!isOneOf(mode, "survival", "creative", "adventure", "spectator")) {
                    throw new IllegalArgumentException("未知的游戏模式");
                }
                command = "gamemode " + mode + " " + targetName;
                break;
            }
            case "effect": {
                String effect = str(o, "effect");
                if (!isOneOf(effect, "speed", "slowness", "strength", "regeneration", "night_vision",
                        "jump_boost", "invisibility", "fire_resistance", "water_breathing", "slow_falling",
                        "haste", "glowing", "absorption", "resistance", "saturation")) {
                    throw new IllegalArgumentException("未知的状态效果");
                }
                Integer duration = intOrNull(o, "seconds");
                Integer amplifier = intOrNull(o, "amplifier");
                if (duration == null || duration < 1 || duration > 7200) {
                    throw new IllegalArgumentException("效果时长不合法");
                }
                if (amplifier == null || amplifier < 0 || amplifier > 254) {
                    throw new IllegalArgumentException("效果等级不合法（1-255）");
                }
                command = "effect give " + targetName + " minecraft:" + effect + " " + duration + " " + amplifier;
                undo = "effect clear " + targetName + " minecraft:" + effect;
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
                    throw new IllegalArgumentException("传送目标不合法");
                }
                PlayerEntry dst = findOnlinePlayer(svc, to);
                if (dst == null) {
                    throw new IllegalArgumentException("传送目标不在线或不存在: " + to);
                }
                String dstName = dst.name.isEmpty() ? dst.uuid : dst.name;
                command = "tp " + targetName + " " + dstName;
                break;
            }
            case "xp": {
                Integer levels = intOrNull(o, "levels");
                if (levels == null || levels < 0 || levels > 10000) {
                    throw new IllegalArgumentException("经验等级不合法");
                }
                command = "experience set " + targetName + " " + levels + " levels";
                break;
            }
            case "give": {
                String item = ItemCatalog.normalize(str(o, "item"));
                if (item == null || !ItemCatalog.ids().contains(item)) {
                    throw new IllegalArgumentException("未知的物品");
                }
                Integer count = intOrNull(o, "count");
                if (count == null || count < 1 || count > 9999) {
                    throw new IllegalArgumentException("物品数量不合法");
                }
                List<String[]> enchants = new ArrayList<>();
                if (o.has("enchants") && !o.get("enchants").isJsonNull()) {
                    if (!o.get("enchants").isJsonArray()) {
                        throw new IllegalArgumentException("附魔参数格式错误");
                    }
                    for (JsonElement el : o.getAsJsonArray("enchants")) {
                        if (!el.isJsonObject()) {
                            throw new IllegalArgumentException("附魔参数格式错误");
                        }
                        JsonObject eo = el.getAsJsonObject();
                        String eid = str(eo, "id");
                        if (eid == null || eid.isEmpty()) {
                            continue;
                        }
                        if (!GIVE_ENCHANTS.containsKey(eid)) {
                            throw new IllegalArgumentException("未知的附魔: " + eid);
                        }
                        Integer lvl = intOrNull(eo, "level");
                        if (lvl == null || lvl < 1 || lvl > 255) {
                            throw new IllegalArgumentException("附魔等级不合法: " + eid + "（1-255）");
                        }
                        final String fid = eid;
                        if (enchants.stream().noneMatch(x -> x[0].equals(fid))) {
                            enchants.add(new String[]{eid, String.valueOf(lvl)});
                        }
                    }
                }
                String customName = str(o, "customName");
                if (customName != null) {
                    customName = customName.replaceAll("[\\p{Cntrl}]", "").trim();
                    if (customName.length() > 64) {
                        throw new IllegalArgumentException("自定义名称不能超过 64 个字符");
                    }
                    if (customName.isEmpty()) {
                        customName = null;
                    }
                }
                List<String> lore = new ArrayList<>();
                if (o.has("lore") && !o.get("lore").isJsonNull() && o.get("lore").isJsonArray()) {
                    for (JsonElement el : o.getAsJsonArray("lore")) {
                        if (!el.isJsonPrimitive()) {
                            continue;
                        }
                        String line = el.getAsString().replaceAll("[\\p{Cntrl}]", "").trim();
                        if (line.isEmpty()) {
                            continue;
                        }
                        if (line.length() > 100) {
                            throw new IllegalArgumentException("每行 Lore 不能超过 100 个字符");
                        }
                        if (lore.size() >= 10) {
                            throw new IllegalArgumentException("Lore 最多 10 行");
                        }
                        lore.add(line);
                    }
                }
                Integer damage = intOrNull(o, "damage");
                if (damage != null && (damage < 0 || damage > 1000000)) {
                    throw new IllegalArgumentException("耐久损耗值不合法");
                }
                command = buildGiveCommand(targetName, item, count, enchants, customName, lore, damage,
                        svc.platform().serverVersion());
                undo = "clear " + targetName + " " + item + " 0";
                break;
            }
            case "op":
                command = "op " + targetName;
                undo = "deop " + targetName;
                break;
            case "deop":
                command = "deop " + targetName;
                undo = "op " + targetName;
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
                    throw new IllegalArgumentException("未知的踢出原因");
                }
                command = "kick " + targetName + " " + reason;
                break;
            }
            default:
                throw new IllegalArgumentException("未知操作: " + action);
        }
        return new BuiltCommand(command, undo);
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
            if (path.equals("/api/permissions/export") && "GET".equals(req.method)) {
                return HttpResponse.json(200, permissionsExportJson(svc));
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
                case "import_templates": {
                    JsonElement levelsEl = o.get("levels");
                    if (levelsEl == null || !levelsEl.isJsonObject()) {
                        return HttpResponse.json(400, HttpCodec.errorJson("缺少 levels 对象"));
                    }
                    int count = 0;
                    for (int i = 0; i <= 4; i++) {
                        JsonElement le = levelsEl.getAsJsonObject().get(String.valueOf(i));
                        if (le == null || !le.isJsonObject()) {
                            continue;
                        }
                        JsonObject lo = le.getAsJsonObject();
                        ps.setLevelTemplate(i, str(lo, "mode"), parseRules(lo.get("rules")), actor);
                        count++;
                    }
                    svc.audit().record(actor, "权限管理", "导入权限模板", "等级模板", "导入 " + count + " 个等级");
                    break;
                }
                case "copy_player": {
                    UUID from = resolvePlayerUuid(svc, str(o, "fromUuid"), str(o, "fromName"));
                    if (from == null) {
                        return HttpResponse.json(400, HttpCodec.errorJson("请选择来源玩家"));
                    }
                    PermissionService.RootData pdata = ps.copyData();
                    PermissionService.PlayerPermission src = pdata.players.get(from.toString());
                    if (src == null) {
                        return HttpResponse.json(400, HttpCodec.errorJson("来源玩家没有已保存的权限配置"));
                    }
                    List<String> targetRaws = new ArrayList<>();
                    if (o.has("targets") && o.get("targets").isJsonArray()) {
                        for (JsonElement el : o.getAsJsonArray("targets")) {
                            if (el.isJsonPrimitive()) {
                                String s = el.getAsString().trim();
                                if (!s.isEmpty()) {
                                    targetRaws.add(s);
                                }
                            }
                        }
                    }
                    if (!targetRaws.isEmpty()) {
                        if (targetRaws.size() > 50) {
                            return HttpResponse.json(400, HttpCodec.errorJson("单次最多批量套用 50 位玩家"));
                        }
                        int ok = 0;
                        List<String> skipped = new ArrayList<>();
                        for (String rawT : targetRaws) {
                            UUID to = resolvePlayerUuid(svc, rawT, rawT);
                            if (to == null || to.equals(from)) {
                                skipped.add(rawT);
                                continue;
                            }
                            String tn = playerDisplayName(svc, ps, to);
                            if (tn == null || tn.isBlank()) {
                                tn = rawT;
                            }
                            ps.setPlayer(to, tn, src.level, src.overrides, actor);
                            ok++;
                        }
                        if (ok == 0) {
                            return HttpResponse.json(400, HttpCodec.errorJson("没有可套用的目标玩家（无法识别或与来源相同）"));
                        }
                        svc.audit().record(actor, "权限管理", "批量复制玩家权限", "共 " + ok + " 位玩家",
                                "来源 " + playerDisplayName(svc, ps, from) + "，等级 " + src.level
                                        + (skipped.isEmpty() ? "" : "，跳过: " + String.join(",", skipped)));
                        break;
                    }
                    UUID to = resolvePlayerUuid(svc, str(o, "toUuid"), str(o, "toName"));
                    if (to == null) {
                        return HttpResponse.json(400, HttpCodec.errorJson("请选择来源和目标玩家"));
                    }
                    if (from.equals(to)) {
                        return HttpResponse.json(400, HttpCodec.errorJson("来源和目标玩家不能相同"));
                    }
                    String toName = str(o, "toName");
                    if (toName == null || toName.isBlank()) {
                        toName = playerDisplayName(svc, ps, to);
                    }
                    ps.setPlayer(to, toName, src.level, src.overrides, actor);
                    svc.audit().record(actor, "权限管理", "复制玩家权限", toName,
                            "来源 " + playerDisplayName(svc, ps, from));
                    break;
                }
                case "batch_set_level": {
                    Integer level = intOrNull(o, "level");
                    if (level == null || level < 0 || level > 4) {
                        return HttpResponse.json(400, HttpCodec.errorJson("权限等级必须在 0~4 之间"));
                    }
                    List<String> raws = new ArrayList<>();
                    if (o.has("players") && o.get("players").isJsonArray()) {
                        for (JsonElement el : o.getAsJsonArray("players")) {
                            if (el.isJsonPrimitive()) {
                                String s = el.getAsString().trim();
                                if (!s.isEmpty()) {
                                    raws.add(s);
                                }
                            }
                        }
                    }
                    if (raws.isEmpty()) {
                        return HttpResponse.json(400, HttpCodec.errorJson("请至少填写一位玩家"));
                    }
                    if (raws.size() > 50) {
                        return HttpResponse.json(400, HttpCodec.errorJson("单次最多批量套用 50 位玩家"));
                    }
                    int ok = 0;
                    List<String> skipped = new ArrayList<>();
                    PermissionService.RootData pdata = ps.copyData();
                    for (String raw : raws) {
                        UUID uuid = resolvePlayerUuid(svc, raw, raw);
                        if (uuid == null) {
                            skipped.add(raw);
                            continue;
                        }
                        PermissionService.PlayerPermission ex = pdata.players.get(uuid.toString());
                        Map<String, String> overrides = ex == null ? new LinkedHashMap<>() : new LinkedHashMap<>(ex.overrides);
                        String nm = playerDisplayName(svc, ps, uuid);
                        if (nm == null || nm.isBlank()) {
                            nm = ex == null ? raw : ex.name;
                        }
                        ps.setPlayer(uuid, nm, level, overrides, actor);
                        ok++;
                    }
                    if (ok == 0) {
                        return HttpResponse.json(400, HttpCodec.errorJson("没有可识别的玩家（请使用在线玩家名或已保存的 UUID）"));
                    }
                    svc.audit().record(actor, "权限管理", "批量套用权限等级", "共 " + ok + " 位玩家",
                            "套用等级 " + level + " 模板，保留各自单独规则"
                                    + (skipped.isEmpty() ? "" : "，跳过: " + String.join(",", skipped)));
                    JsonObject batchOut = JsonParser.parseString(permissionsJson(svc)).getAsJsonObject();
                    batchOut.addProperty("applied", ok);
                    batchOut.addProperty("skipped", skipped.size());
                    batchOut.addProperty("message", "已为 " + ok + " 位玩家套用等级 " + level + " 模板"
                            + (skipped.isEmpty() ? "" : "，跳过无法识别的: " + String.join("、", skipped)));
                    return HttpResponse.json(200, batchOut.toString());
                }
                case "reset_templates": {
                    for (int i = 0; i <= 4; i++) {
                        ps.setLevelTemplate(i, "inherit", new LinkedHashMap<>(), actor);
                    }
                    svc.audit().record(actor, "权限管理", "恢复默认模板", "等级 0~4", "清空全部模板规则");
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
    private static String buildGiveCommand(String target, String item, int count, List<String[]> enchants,
                                           String customName, List<String> lore, Integer damage, String serverVersion) {
        StringBuilder sb = new StringBuilder("give ").append(target).append(" ").append(item);
        int syntax = giveSyntax(serverVersion);
        boolean hasEnchants = !enchants.isEmpty();
        boolean hasDisplay = customName != null || !lore.isEmpty();
        if (syntax == 0) {
            StringBuilder nbt = new StringBuilder();
            if (hasDisplay) {
                nbt.append("display:{");
                boolean first = true;
                if (customName != null) {
                    nbt.append("Name:").append(snbtJsonText(customName));
                    first = false;
                }
                if (!lore.isEmpty()) {
                    if (!first) {
                        nbt.append(",");
                    }
                    nbt.append("Lore:[");
                    for (int i = 0; i < lore.size(); i++) {
                        if (i > 0) {
                            nbt.append(",");
                        }
                        nbt.append(snbtJsonText(lore.get(i)));
                    }
                    nbt.append("]");
                }
                nbt.append("}");
            }
            if (damage != null) {
                if (nbt.length() > 0) {
                    nbt.append(",");
                }
                nbt.append("Damage:").append(damage);
            }
            if (hasEnchants) {
                if (nbt.length() > 0) {
                    nbt.append(",");
                }
                nbt.append("Enchantments:[");
                for (int i = 0; i < enchants.size(); i++) {
                    if (i > 0) {
                        nbt.append(",");
                    }
                    nbt.append("{id:\"minecraft:\"").append(enchants.get(i)[0])
                            .append("\",lvl:").append(enchants.get(i)[1]).append("}");
                }
                nbt.append("]");
            }
            if (nbt.length() > 0) {
                sb.append("{").append(nbt).append("}");
            }
        } else {
            List<String> comps = new ArrayList<>();
            if (customName != null) {
                comps.add("custom_name=" + snbtJsonText(customName));
            }
            if (!lore.isEmpty()) {
                StringBuilder l = new StringBuilder("lore=[");
                for (int i = 0; i < lore.size(); i++) {
                    if (i > 0) {
                        l.append(",");
                    }
                    l.append(snbtJsonText(lore.get(i)));
                }
                l.append("]");
                comps.add(l.toString());
            }
            if (damage != null) {
                comps.add("damage=" + damage);
            }
            if (hasEnchants) {
                boolean book = "minecraft:enchanted_book".equals(item) || item.endsWith(":enchanted_book");
                String key = book ? "stored_enchantments" : "enchantments";
                StringBuilder e = new StringBuilder(key).append("=");
                if (syntax == 1) {
                    e.append("{levels:{");
                } else {
                    e.append("{");
                }
                for (int i = 0; i < enchants.size(); i++) {
                    if (i > 0) {
                        e.append(",");
                    }
                    e.append("\"minecraft:\"").append(enchants.get(i)[0]).append("\":").append(enchants.get(i)[1]);
                }
                if (syntax == 1) {
                    e.append("}");
                }
                e.append("}");
                comps.add(e.toString());
            }
            if (!comps.isEmpty()) {
                sb.append("[").append(String.join(",", comps)).append("]");
            }
        }
        sb.append(" ").append(count);
        return sb.toString();
    }

    private static String snbtJsonText(String raw) {
        String json = "{\"text\":\"" + jsonEscape(raw) + "\"}";
        return "'" + json.replace("'", "") + "'";
    }

    private static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20) {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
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
        List<String> hotApplied = new ArrayList<>();
        try {
            for (Map.Entry<String, String> e : updates.entrySet()) {
                String cmd = null;
                if ("pvp".equals(e.getKey())) {
                    cmd = "gamerule pvp " + e.getValue();
                } else if ("difficulty".equals(e.getKey())) {
                    cmd = "difficulty " + e.getValue();
                }
                if (cmd != null) {
                    svc.platform().executeServerCommand(cmd).get(5, TimeUnit.SECONDS);
                    hotApplied.add(e.getKey());
                }
            }
        } catch (Exception ignored) {
        }
        StringBuilder summary = new StringBuilder();
        for (Map.Entry<String, String> e : updates.entrySet()) {
            if (summary.length() > 0) {
                summary.append(", ");
            }
            summary.append(e.getKey()).append("=").append(e.getValue());
        }
        svc.audit().record(actorOf(req), "服务器配置", "保存 server.properties", "server.properties", summary.toString());
        JsonObject out = JsonParser.parseString(serverPropertiesJson(svc)).getAsJsonObject();
        String savedMsg = "已保存到 server.properties（已生成备份），重启服务端后生效";
        if (!hotApplied.isEmpty()) {
            savedMsg += "；其中 " + String.join("、", hotApplied) + " 已即时生效";
        }
        out.addProperty("message", savedMsg);
        return HttpResponse.json(200, out.toString());
    }

    private static String settingsJson(LatencyService svc) {
        LatencyConfig cfg = svc.configs().snapshot();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("version", "0.3.10");
        root.addProperty("enabled", cfg.enabled);
        root.addProperty("defaultMode", cfg.defaultMode == null ? LatencyMode.BOTH.name() : cfg.defaultMode.name());
        root.addProperty("maxDelayMs", cfg.maxDelayMs);
        root.addProperty("maxJitterMs", cfg.maxJitterMs);
        root.addProperty("maxDisplayPingMs", cfg.maxDisplayPingMs);
        root.addProperty("webEnabled", cfg.webEnabled);
        root.addProperty("consoleEnabled", cfg.consoleEnabled);
        root.addProperty("consoleAllowRemote", cfg.consoleAllowRemote);
        root.addProperty("experimentalFeatures", cfg.experimentalFeatures);
        root.addProperty("sessionTimeoutMinutes", cfg.sessionTimeoutMinutes);
        root.addProperty("autoRestartEnabled", cfg.autoRestartEnabled);
        root.addProperty("autoRestartTimes", cfg.autoRestartTimes);
        root.addProperty("autoRestartWarningMinutes", cfg.autoRestartWarningMinutes);
        root.addProperty("autoWorldBackupEnabled", cfg.autoWorldBackupEnabled);
        root.addProperty("autoWorldBackupIntervalMinutes", cfg.autoWorldBackupIntervalMinutes);
        root.addProperty("autoWorldBackupKeep", cfg.autoWorldBackupKeep);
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
        snap.sessionTimeoutMinutes = intField(o, "sessionTimeoutMinutes", snap.sessionTimeoutMinutes, 0, 10080);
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
        snap.autoRestartEnabled = boolField(o, "autoRestartEnabled", snap.autoRestartEnabled);
        if (o.has("autoRestartTimes") && !o.get("autoRestartTimes").isJsonNull()) {
            String rawTimes = str(o, "autoRestartTimes");
            if (rawTimes == null) {
                return HttpResponse.json(400, HttpCodec.errorJson("重启时间点格式错误"));
            }
            List<String> times = new ArrayList<>();
            for (String part : rawTimes.split(",")) {
                String t = part.trim();
                if (t.isEmpty()) {
                    continue;
                }
                if (!LatencyConfig.validHm(t)) {
                    return HttpResponse.json(400, HttpCodec.errorJson("重启时间点格式应为 HH:mm: " + t));
                }
                if (!times.contains(t)) {
                    times.add(t);
                }
            }
            if (times.isEmpty()) {
                return HttpResponse.json(400, HttpCodec.errorJson("至少填写一个重启时间点"));
            }
            if (times.size() > 24) {
                return HttpResponse.json(400, HttpCodec.errorJson("重启时间点最多 24 个"));
            }
            snap.autoRestartTimes = String.join(",", times);
        }
        snap.autoRestartWarningMinutes = intField(o, "autoRestartWarningMinutes", snap.autoRestartWarningMinutes, 1, 60);
        snap.autoWorldBackupEnabled = boolField(o, "autoWorldBackupEnabled", snap.autoWorldBackupEnabled);
        snap.autoWorldBackupIntervalMinutes = intField(o, "autoWorldBackupIntervalMinutes", snap.autoWorldBackupIntervalMinutes, 5, 1440);
        snap.autoWorldBackupKeep = intField(o, "autoWorldBackupKeep", snap.autoWorldBackupKeep, 1, 50);
        svc.configs().applySettings(snap);
        svc.reloadConfig();
        svc.webSecurity().touch();
        svc.audit().record(actorOf(req), "安全", "修改本模组设置", "config/player-latency.json",
                "enabled=" + snap.enabled + ", webEnabled=" + snap.webEnabled
                        + ", consoleEnabled=" + snap.consoleEnabled
                        + ", consoleAllowRemote=" + snap.consoleAllowRemote
                        + ", experimental=" + snap.experimentalFeatures
                        + ", sessionTimeout=" + snap.sessionTimeoutMinutes
                        + ", autoRestart=" + snap.autoRestartEnabled + "(" + snap.autoRestartTimes + ")"
                        + ", autoWorldBackup=" + snap.autoWorldBackupEnabled
                        + "(" + snap.autoWorldBackupIntervalMinutes + "min/" + snap.autoWorldBackupKeep + ")");
        JsonObject out = JsonParser.parseString(settingsJson(svc)).getAsJsonObject();
        out.addProperty("message", "设置已保存并生效（令牌请使用下方更换访问令牌功能修改）");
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
                String msg = ms.toggle(file, enabled);
                svc.audit().record(actorOf(req), "模组管理", enabled ? "启用模组文件" : "禁用模组文件", file, msg);
                return actionResult(msg);
            }
            if (path.equals("/api/mods/delete") && "POST".equals(req.method)) {
                JsonObject o = parseJsonObject(req);
                String file = str(o, "file");
                String msg = ms.delete(file);
                svc.audit().record(actorOf(req), "模组管理", "删除模组文件", file, msg);
                return actionResult(msg);
            }
            if (path.equals("/api/mods/upload") && "POST".equals(req.method)) {
                String name = req.param("name");
                if (name == null || name.isBlank()) {
                    name = req.header("x-file-name");
                }
                String msg = ms.upload(name, req.body);
                svc.audit().record(actorOf(req), "模组管理", "上传模组", name == null ? "" : name, msg);
                return actionResult(msg);
            }
            if (path.equals("/api/mods/check-updates") && "POST".equals(req.method)) {
                List<UpdateChecker.Result> results = ms.checkUpdates();
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("checkedAt", System.currentTimeMillis());
                JsonArray arr = new JsonArray();
                int updates = 0;
                for (UpdateChecker.Result u : results) {
                    JsonObject jo = new JsonObject();
                    jo.addProperty("file", u.file);
                    jo.addProperty("modId", u.modId);
                    jo.addProperty("name", u.name);
                    jo.addProperty("version", u.version);
                    jo.addProperty("latestVersion", u.latestVersion);
                    jo.addProperty("updateAvailable", u.updateAvailable);
                    jo.addProperty("projectTitle", u.projectTitle);
                    jo.addProperty("url", u.url);
                    jo.addProperty("error", u.error);
                    arr.add(jo);
                    if (u.updateAvailable) {
                        updates++;
                    }
                }
                root.addProperty("updateCount", updates);
                root.addProperty("count", arr.size());
                root.addProperty("source", "Modrinth");
                root.add("results", arr);
                svc.audit().record(actorOf(req), "模组管理", "检查模组更新", "共 " + arr.size() + " 个模组",
                        "发现 " + updates + " 个可更新");
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/mods/config-backups") && "GET".equals(req.method)) {
                if (!svc.configs().isExperimentalEnabled()) {
                    return experimentalLocked();
                }
                String file = req.param("file");
                if (file == null || file.isBlank()) {
                    return HttpResponse.json(400, HttpCodec.errorJson("缺少配置文件路径"));
                }
                String baseName = file.replace('\\', '/');
                int slash = baseName.lastIndexOf('/');
                if (slash >= 0) {
                    baseName = baseName.substring(slash + 1);
                }
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("file", file);
                JsonArray arr = new JsonArray();
                for (BackupService.BackupEntry e : svc.backups().list()) {
                    if (!"config".equals(e.kind())) {
                        continue;
                    }
                    String targetName = e.target();
                    int s2 = targetName == null ? -1 : targetName.lastIndexOf('/');
                    String bt = s2 >= 0 ? targetName.substring(s2 + 1) : targetName;
                    if (baseName.equals(bt)) {
                        JsonObject jo = new JsonObject();
                        jo.addProperty("name", e.name());
                        jo.addProperty("target", e.target());
                        jo.addProperty("size", e.size());
                        jo.addProperty("modifiedAt", e.modifiedAt());
                        arr.add(jo);
                    }
                }
                root.addProperty("count", arr.size());
                root.add("backups", arr);
                return HttpResponse.json(200, root.toString());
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
                    String msg = ms.writeConfigFile(file, o.get("content").getAsString());
                    svc.audit().record(actorOf(req), "模组管理", "编辑模组配置", file, msg);
                    return actionResult(msg);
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
            JsonArray deps = new JsonArray();
            if (e.dependencies() != null) {
                for (String d : e.dependencies()) {
                    deps.add(d);
                }
            }
            mo.add("dependencies", deps);
            JsonArray missing = new JsonArray();
            if (e.missingDeps() != null) {
                for (String d : e.missingDeps()) {
                    missing.add(d);
                }
            }
            mo.add("missingDeps", missing);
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
            JsonElement val = o.get("value");
            String id = o.get("id").getAsString();
            if (val.isJsonPrimitive() && val.getAsJsonPrimitive().isBoolean()) {
                svc.gameRules().set(id, val.getAsBoolean());
            } else if (val.isJsonPrimitive() && val.getAsJsonPrimitive().isNumber()) {
                svc.gameRules().setNumber(id, val.getAsInt());
            } else {
                return HttpResponse.json(400, HttpCodec.errorJson("value 必须是布尔值或数字"));
            }
            svc.audit().record(actorOf(req), "游戏配置", "修改游戏规则", id, String.valueOf(val));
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

    private static JsonObject presetJson(String name, LatencyConfig.Preset p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("delayMs", p.delayMs);
        o.addProperty("jitterMs", p.jitterMs);
        if (p.displayPingMs == null) {
            o.add("displayPingMs", JsonNull.INSTANCE);
        } else {
            o.addProperty("displayPingMs", p.displayPingMs);
        }
        o.addProperty("mode", p.mode == null ? "BOTH" : p.mode.name());
        return o;
    }

    private static HttpResponse savePreset(LatencyService svc, HttpRequest req) {
        JsonObject o = parseJsonObject(req);
        String name = str(o, "name");
        if (name == null || name.isBlank() || name.length() > 40) {
            return HttpResponse.json(400, HttpCodec.errorJson("预设名称不能为空且不超过 40 个字符"));
        }
        name = name.trim();
        LatencyConfig snap = svc.configs().snapshot();
        Integer delay = intOrNull(o, "delayMs");
        Integer jitter = intOrNull(o, "jitterMs");
        if (delay == null || delay < 0 || delay > snap.maxDelayMs) {
            return HttpResponse.json(400, HttpCodec.errorJson("预设延迟超出范围（0 ~ " + snap.maxDelayMs + "）"));
        }
        if (jitter == null || jitter < 0 || jitter > snap.maxJitterMs) {
            return HttpResponse.json(400, HttpCodec.errorJson("预设抖动超出范围（0 ~ " + snap.maxJitterMs + "）"));
        }
        LatencyConfig.Preset p = new LatencyConfig.Preset();
        p.name = name;
        p.delayMs = delay;
        p.jitterMs = jitter;
        p.mode = LatencyMode.parse(str(o, "mode"), snap.defaultMode == null ? LatencyMode.BOTH : snap.defaultMode);
        if (o.has("displayPingMs")) {
            JsonElement d = o.get("displayPingMs");
            if (d == null || d.isJsonNull() || (d.isJsonPrimitive() && d.getAsString().trim().isEmpty())) {
                p.displayPingMs = null;
            } else {
                Integer dp = intOrNull(o, "displayPingMs");
                if (dp == null || dp < 0 || dp > snap.maxDisplayPingMs) {
                    return HttpResponse.json(400, HttpCodec.errorJson("显示 ping 超出范围（0 ~ " + snap.maxDisplayPingMs + "）"));
                }
                p.displayPingMs = dp;
            }
        }
        snap.presets.put(name, p);
        svc.configs().applySettings(snap);
        svc.audit().record(actorOf(req), "延迟管理", "保存预设方案", name,
                "delay=" + p.delayMs + ", jitter=" + p.jitterMs + ", mode=" + p.mode);
        return HttpResponse.json(200, stateJson(svc));
    }

    private static HttpResponse deletePreset(LatencyService svc, HttpRequest req) {
        String name = req.param("name");
        if (name == null || name.isBlank()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少 name 参数"));
        }
        LatencyConfig snap = svc.configs().snapshot();
        if (snap.presets.remove(name) == null) {
            return HttpResponse.json(400, HttpCodec.errorJson("预设不存在: " + name));
        }
        svc.configs().applySettings(snap);
        svc.audit().record(actorOf(req), "延迟管理", "删除预设方案", name, "");
        return HttpResponse.json(200, stateJson(svc));
    }

    private static HttpResponse setTempDelay(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleEnabled()) {
            return HttpResponse.json(403, HttpCodec.errorJson("玩家操作页未启用（consoleEnabled=false）"));
        }
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("临时延迟默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        JsonObject o = parseJsonObject(req);
        String playerName = str(o, "player");
        UUID uuid = resolvePlayerUuid(svc, str(o, "uuid"), playerName);
        if (uuid == null) {
            return HttpResponse.json(400, HttpCodec.errorJson("玩家不存在或不在线"));
        }
        Integer delay = intOrNull(o, "delayMs");
        Integer jitter = intOrNull(o, "jitterMs");
        Integer seconds = intOrNull(o, "seconds");
        if (delay == null || delay < 0) {
            return HttpResponse.json(400, HttpCodec.errorJson("延迟不合法"));
        }
        if (jitter == null) {
            jitter = 0;
        }
        if (jitter < 0) {
            return HttpResponse.json(400, HttpCodec.errorJson("抖动不合法"));
        }
        if (seconds == null || seconds < 1 || seconds > 3600) {
            return HttpResponse.json(400, HttpCodec.errorJson("时长需在 1 ~ 3600 秒之间"));
        }
        try {
            svc.setTemporary(uuid, delay, jitter, seconds);
        } catch (IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage()));
        }
        svc.audit().record(actorOf(req), "延迟管理", "设置临时延迟",
                playerName == null ? uuid.toString() : playerName,
                "delay=" + delay + ", jitter=" + jitter + ", seconds=" + seconds);
        return HttpResponse.json(200, stateJson(svc));
    }

    private static HttpResponse clearTempDelay(LatencyService svc, HttpRequest req) {
        UUID uuid = resolvePlayerUuid(svc, req.param("uuid"), req.param("player"));
        if (uuid == null) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少或无法识别玩家"));
        }
        svc.cancelTemporary(uuid);
        svc.audit().record(actorOf(req), "延迟管理", "取消临时延迟", uuid.toString(), "");
        return HttpResponse.json(200, stateJson(svc));
    }

    private static String playerHistoryJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        JsonArray arr = new JsonArray();
        for (ActionHistory.Entry e : svc.actionHistory().list()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", e.id == null ? "" : e.id);
            o.addProperty("time", e.time);
            o.addProperty("actor", e.actor);
            o.addProperty("action", e.action);
            o.addProperty("target", e.target);
            o.addProperty("command", e.command);
            o.addProperty("undoCommand", e.undoCommand == null ? "" : e.undoCommand);
            o.addProperty("undone", e.undone);
            arr.add(o);
        }
        root.addProperty("count", arr.size());
        root.add("history", arr);
        return root.toString();
    }

    private static String metricsJson(LatencyService svc) {
        MetricsService ms = svc.metrics();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("uptimeSeconds", ms.uptimeSeconds());
        MetricsService.Sample latest = ms.latest();
        if (latest != null) {
            root.add("latest", sampleJson(latest));
        } else {
            root.add("latest", JsonNull.INSTANCE);
        }
        JsonArray arr = new JsonArray();
        for (MetricsService.Sample s : ms.samples()) {
            arr.add(sampleJson(s));
        }
        root.add("samples", arr);
        return root.toString();
    }

    private static JsonObject sampleJson(MetricsService.Sample s) {
        JsonObject o = new JsonObject();
        o.addProperty("time", s.time());
        o.addProperty("tps", s.tps());
        o.addProperty("mspt", s.mspt());
        o.addProperty("usedMb", s.usedMb());
        o.addProperty("maxMb", s.maxMb());
        o.addProperty("online", s.online());
        return o;
    }

    private static String auditJson(LatencyService svc, HttpRequest req) {
        int offset = parseIntParam(req.param("offset"), 0);
        int limit = parseIntParam(req.param("limit"), 100);
        if (limit < 1) {
            limit = 1;
        }
        if (limit > 500) {
            limit = 500;
        }
        if (offset < 0) {
            offset = 0;
        }
        String q = req.param("q");
        String category = req.param("category");
        AuditLog log = svc.audit();
        List<AuditLog.Entry> list = log.query(q, category, offset, limit);
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("total", log.count(q, category));
        root.addProperty("offset", offset);
        root.addProperty("limit", limit);
        JsonArray arr = new JsonArray();
        for (AuditLog.Entry e : list) {
            JsonObject o = new JsonObject();
            o.addProperty("time", e.time == null ? "" : e.time);
            o.addProperty("actor", e.actor == null ? "" : e.actor);
            o.addProperty("category", e.category == null ? "" : e.category);
            o.addProperty("action", e.action == null ? "" : e.action);
            o.addProperty("target", e.target == null ? "" : e.target);
            o.addProperty("detail", e.detail == null ? "" : e.detail);
            arr.add(o);
        }
        root.add("entries", arr);
        return root.toString();
    }

    private static int parseIntParam(String raw, int def) {
        if (raw == null || raw.isBlank()) {
            return def;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static String permissionsExportJson(LatencyService svc) {
        PermissionService.RootData data = svc.permissions().copyData();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("format", "kxcs-permissions");
        root.addProperty("version", 1);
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
        JsonObject players = new JsonObject();
        for (Map.Entry<String, PermissionService.PlayerPermission> e : data.players.entrySet()) {
            JsonObject po = new JsonObject();
            po.addProperty("name", e.getValue().name == null ? "" : e.getValue().name);
            po.addProperty("level", e.getValue().level);
            JsonObject ov = new JsonObject();
            if (e.getValue().overrides != null) {
                for (Map.Entry<String, String> r : e.getValue().overrides.entrySet()) {
                    ov.addProperty(r.getKey(), r.getValue());
                }
            }
            po.add("overrides", ov);
            players.add(e.getKey(), po);
        }
        root.add("players", players);
        return root.toString();
    }

    private static HttpResponse handleBackups(LatencyService svc, HttpRequest req, String path) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("备份管理默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        BackupService bs = svc.backups();
        try {
            if (path.equals("/api/backups") && "GET".equals(req.method)) {
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                JsonArray arr = new JsonArray();
                for (BackupService.BackupEntry e : bs.list()) {
                    JsonObject o = new JsonObject();
                    o.addProperty("name", e.name());
                    o.addProperty("kind", e.kind());
                    o.addProperty("target", e.target());
                    o.addProperty("size", e.size());
                    o.addProperty("modifiedAt", e.modifiedAt());
                    arr.add(o);
                }
                root.addProperty("count", arr.size());
                root.add("backups", arr);
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/backups/diff") && "GET".equals(req.method)) {
                BackupService.DiffResult d = bs.diff(req.param("name"));
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("name", d.name());
                root.addProperty("target", d.target());
                root.addProperty("targetExists", d.targetExists());
                root.addProperty("added", d.added());
                root.addProperty("removed", d.removed());
                root.addProperty("truncated", d.truncated());
                JsonArray arr = new JsonArray();
                for (BackupService.DiffLine l : d.lines()) {
                    JsonObject o = new JsonObject();
                    o.addProperty("type", l.type());
                    o.addProperty("text", l.text());
                    arr.add(o);
                }
                root.add("lines", arr);
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/backups/restore") && "POST".equals(req.method)) {
                JsonObject o = parseJsonObject(req);
                if (!o.has("confirm") || o.get("confirm").isJsonNull()
                        || !o.get("confirm").isJsonPrimitive() || !o.get("confirm").getAsBoolean()) {
                    return HttpResponse.json(400, HttpCodec.errorJson("恢复会覆盖当前文件，需要二次确认（confirm=true）"));
                }
                String name = str(o, "name");
                String msg = bs.restore(name);
                svc.audit().record(actorOf(req), "备份恢复", "恢复备份", name == null ? "" : name, msg);
                JsonObject root = new JsonObject();
                root.addProperty("ok", true);
                root.addProperty("message", msg);
                return HttpResponse.json(200, root.toString());
            }
            return HttpResponse.json(404, HttpCodec.errorJson("未知备份接口"));
        } catch (IOException | IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage() == null ? "备份操作失败" : e.getMessage()));
        }
    }

    private static HttpResponse rotateToken(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("更换令牌默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        JsonObject o = parseJsonObject(req);
        String token = str(o, "token");
        if (token == null || token.isEmpty()) {
            token = ConfigManager.generateToken();
        } else if (token.length() < 8 || token.length() > 64 || !token.matches("[A-Za-z0-9_@#.\\-]+")) {
            return HttpResponse.json(400, HttpCodec.errorJson("自定义令牌需为 8~64 位字母、数字或 _ @ # . -"));
        }
        if (tokenEquals(MASTER_TOKEN, token)) {
            return HttpResponse.json(400, HttpCodec.errorJson("不能使用该令牌"));
        }
        svc.configs().setToken(token);
        svc.webSecurity().resetSession();
        svc.audit().record(actorOf(req), "安全", "更换访问令牌", "webToken", "旧令牌已失效，新令牌已生效");
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("token", token);
        root.addProperty("message", "访问令牌已更新，旧令牌立即失效");
        return HttpResponse.json(200, root.toString());
    }

    private static JsonObject scheduleJson(LatencyConfig.ScheduleRule r) {
        JsonObject o = new JsonObject();
        o.addProperty("id", r.id);
        o.addProperty("name", r.name);
        o.addProperty("enabled", r.enabled);
        o.addProperty("preset", r.preset == null ? "" : r.preset);
        o.addProperty("delayMs", r.delayMs);
        o.addProperty("jitterMs", r.jitterMs);
        if (r.displayPingMs == null) {
            o.add("displayPingMs", JsonNull.INSTANCE);
        } else {
            o.addProperty("displayPingMs", r.displayPingMs);
        }
        if (r.mode == null) {
            o.add("mode", JsonNull.INSTANCE);
        } else {
            o.addProperty("mode", r.mode.name());
        }
        o.addProperty("dimension", r.dimension == null ? "" : r.dimension);
        o.addProperty("start", r.start);
        o.addProperty("end", r.end);
        o.addProperty("days", r.days == null ? "" : r.days);
        o.addProperty("priority", r.priority);
        return o;
    }

    private static String schedulesJson(LatencyService svc) {
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        JsonArray arr = new JsonArray();
        for (LatencyConfig.ScheduleRule r : svc.configs().schedules()) {
            arr.add(scheduleJson(r));
        }
        root.addProperty("count", arr.size());
        root.add("schedules", arr);
        return root.toString();
    }

    private static HttpResponse saveSchedule(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("排程配置默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        LatencyConfig cfgSnap = svc.configs().snapshot();
        JsonObject o = parseJsonObject(req);
        LatencyConfig.ScheduleRule rule = new LatencyConfig.ScheduleRule();
        String id = str(o, "id");
        boolean updating = false;
        if (id != null && !id.isBlank()) {
            for (LatencyConfig.ScheduleRule existing : cfgSnap.schedules) {
                if (id.equals(existing.id)) {
                    rule = existing.copy();
                    updating = true;
                    break;
                }
            }
            if (!updating) {
                return HttpResponse.json(404, HttpCodec.errorJson("排程规则不存在: " + id));
            }
        } else {
            rule.id = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        }
        String name = str(o, "name");
        if (name == null || name.isBlank()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少规则名称"));
        }
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        if (name.length() > 40) {
            return HttpResponse.json(400, HttpCodec.errorJson("规则名称不能超过 40 个字符"));
        }
        rule.name = name;
        rule.enabled = boolField(o, "enabled", true);
        String preset = str(o, "preset");
        preset = preset == null ? "" : preset.trim();
        if (!preset.isEmpty() && !cfgSnap.presets.containsKey(preset)) {
            return HttpResponse.json(400, HttpCodec.errorJson("预设不存在: " + preset));
        }
        rule.preset = preset;
        Integer delay = intOrNull(o, "delayMs");
        if (delay == null) {
            delay = 0;
        }
        if (delay < 0 || delay > cfgSnap.maxDelayMs) {
            return HttpResponse.json(400, HttpCodec.errorJson("延迟不合法（0 ~ " + cfgSnap.maxDelayMs + "）"));
        }
        Integer jitter = intOrNull(o, "jitterMs");
        if (jitter == null) {
            jitter = 0;
        }
        if (jitter < 0 || jitter > cfgSnap.maxJitterMs) {
            return HttpResponse.json(400, HttpCodec.errorJson("抖动不合法（0 ~ " + cfgSnap.maxJitterMs + "）"));
        }
        rule.delayMs = delay;
        rule.jitterMs = jitter;
        if (o.has("displayPingMs") && !o.get("displayPingMs").isJsonNull()) {
            Integer dp = intOrNull(o, "displayPingMs");
            if (dp == null || dp < 0 || dp > cfgSnap.maxDisplayPingMs) {
                return HttpResponse.json(400, HttpCodec.errorJson("显示 ping 不合法（0 ~ " + cfgSnap.maxDisplayPingMs + "）"));
            }
            rule.displayPingMs = dp;
        } else {
            rule.displayPingMs = null;
        }
        String modeRaw = str(o, "mode");
        if (modeRaw == null || modeRaw.isBlank()) {
            rule.mode = null;
        } else {
            LatencyMode m = LatencyMode.parse(modeRaw, null);
            if (m == null) {
                return HttpResponse.json(400, HttpCodec.errorJson("mode 不合法（REAL / DISPLAY / BOTH）"));
            }
            rule.mode = m;
        }
        String dim = str(o, "dimension");
        dim = dim == null ? "" : dim.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        if (dim.length() > 200 || !dim.matches("[a-z0-9_:,\\-]*")) {
            return HttpResponse.json(400, HttpCodec.errorJson("维度列表格式不合法（如 minecraft:overworld,minecraft:the_nether）"));
        }
        rule.dimension = dim;
        String start = str(o, "start");
        String end = str(o, "end");
        start = start == null || start.isBlank() ? "00:00" : start.trim();
        end = end == null || end.isBlank() ? "00:00" : end.trim();
        if (!LatencyConfig.validHm(start) || !LatencyConfig.validHm(end)) {
            return HttpResponse.json(400, HttpCodec.errorJson("生效时间格式应为 HH:mm"));
        }
        rule.start = start;
        rule.end = end;
        rule.days = LatencyConfig.normalizeDays(str(o, "days"));
        Integer prio = intOrNull(o, "priority");
        if (prio == null) {
            prio = 0;
        }
        if (prio < -100 || prio > 100) {
            return HttpResponse.json(400, HttpCodec.errorJson("优先级不合法（-100 ~ 100）"));
        }
        rule.priority = prio;
        final LatencyConfig.ScheduleRule toSave = rule;
        final boolean isUpdate = updating;
        svc.configs().update(c -> {
            c.schedules.removeIf(x -> x == null || toSave.id.equals(x.id));
            c.schedules.add(toSave);
        });
        String actor = actorOf(req);
        svc.audit().record(actor, "延迟排程", isUpdate ? "修改排程规则" : "新建排程规则", toSave.name,
                "预设=" + toSave.preset + ", 延迟=" + toSave.delayMs + "ms, 抖动=" + toSave.jitterMs
                        + "ms, 维度=" + (toSave.dimension.isEmpty() ? "全部" : toSave.dimension)
                        + ", 时间=" + toSave.start + "-" + toSave.end + ", 星期=" + (toSave.days.isEmpty() ? "每天" : toSave.days));
        JsonObject root = JsonParser.parseString(schedulesJson(svc)).getAsJsonObject();
        root.addProperty("id", toSave.id);
        root.addProperty("message", "排程规则已保存");
        return HttpResponse.json(200, root.toString());
    }

    private static HttpResponse deleteSchedule(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("排程配置默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        String id = req.param("id");
        if (id == null || id.isBlank()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少规则 id"));
        }
        final String targetId = id.trim();
        final String[] removedName = {null};
        svc.configs().update(c -> {
            for (LatencyConfig.ScheduleRule r : c.schedules) {
                if (r != null && targetId.equals(r.id)) {
                    removedName[0] = r.name;
                    break;
                }
            }
            c.schedules.removeIf(r -> r == null || targetId.equals(r.id));
        });
        if (removedName[0] == null) {
            return HttpResponse.json(404, HttpCodec.errorJson("排程规则不存在: " + targetId));
        }
        svc.audit().record(actorOf(req), "延迟排程", "删除排程规则", removedName[0], "id=" + targetId);
        JsonObject root = JsonParser.parseString(schedulesJson(svc)).getAsJsonObject();
        root.addProperty("message", "已删除排程规则 " + removedName[0]);
        return HttpResponse.json(200, root.toString());
    }

    private static HttpResponse startRestart(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("重启服务端默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        JsonObject o = parseJsonObject(req);
        if (!o.has("confirm") || o.get("confirm").isJsonNull() || !o.get("confirm").isJsonPrimitive()
                || !o.get("confirm").getAsBoolean()) {
            return HttpResponse.json(400, HttpCodec.errorJson("重启将停止服务端，需要二次确认（confirm=true）"));
        }
        Integer seconds = intOrNull(o, "seconds");
        if (seconds == null || seconds < 1 || seconds > 86400) {
            return HttpResponse.json(400, HttpCodec.errorJson("seconds 需在 1 ~ 86400 之间"));
        }
        svc.startRestart(seconds, "手动重启");
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("restartAt", svc.restartAt());
        root.addProperty("remainingSeconds", svc.restartRemainingSeconds());
        root.addProperty("message", "已开始重启倒计时（" + seconds + " 秒），可通过取消按钮中止");
        return HttpResponse.json(200, root.toString());
    }

    private static HttpResponse cancelRestart(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("重启服务端默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        boolean cancelled = svc.cancelRestart();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("cancelled", cancelled);
        root.addProperty("message", cancelled ? "已取消重启倒计时" : "当前没有进行中的重启倒计时");
        return HttpResponse.json(200, root.toString());
    }

    private static String worldBackupsJson(LatencyService svc) {
        WorldBackupService wb = svc.worldBackups();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("running", wb.isRunning());
        java.nio.file.Path wd = wb.worldDir();
        root.addProperty("worldDir", wd.getFileName() == null ? "world" : wd.getFileName().toString());
        JsonArray arr = new JsonArray();
        for (WorldBackupService.WorldBackup b : wb.list()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", b.name());
            o.addProperty("size", b.size());
            o.addProperty("modifiedAt", b.modifiedAt());
            arr.add(o);
        }
        root.addProperty("count", arr.size());
        root.add("backups", arr);
        return root.toString();
    }

    private static HttpResponse handleWorldBackups(LatencyService svc, HttpRequest req, String path) {
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("世界备份默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        WorldBackupService wb = svc.worldBackups();
        try {
            if (path.equals("/api/world-backups") && "GET".equals(req.method)) {
                return HttpResponse.json(200, worldBackupsJson(svc));
            }
            if (path.equals("/api/world-backups") && "POST".equals(req.method)) {
                String msg = svc.backupWorldNow();
                JsonObject root = JsonParser.parseString(worldBackupsJson(svc)).getAsJsonObject();
                root.addProperty("message", msg);
                return HttpResponse.json(200, root.toString());
            }
            if (path.equals("/api/world-backups/delete") && "POST".equals(req.method)) {
                JsonObject o = parseJsonObject(req);
                String name = str(o, "name");
                boolean deleted = wb.delete(name);
                if (!deleted) {
                    return HttpResponse.json(404, HttpCodec.errorJson("世界备份不存在: " + name));
                }
                svc.audit().record(actorOf(req), "世界备份", "删除世界备份", name, "已删除");
                JsonObject root = JsonParser.parseString(worldBackupsJson(svc)).getAsJsonObject();
                root.addProperty("message", "已删除世界备份 " + name);
                return HttpResponse.json(200, root.toString());
            }
            return HttpResponse.json(404, HttpCodec.errorJson("未知世界备份接口"));
        } catch (IOException | IllegalArgumentException e) {
            return HttpResponse.json(400, HttpCodec.errorJson(e.getMessage() == null ? "世界备份操作失败" : e.getMessage()));
        }
    }

    private static final java.util.regex.Pattern SAFE_UNDO = java.util.regex.Pattern.compile(
            "^(clear [A-Za-z0-9_]{1,16} [a-z0-9_:]+ [0-9]+|effect clear [A-Za-z0-9_]{1,16} minecraft:[a-z0-9_]+"
                    + "|deop [A-Za-z0-9_]{1,16}|op [A-Za-z0-9_]{1,16})$");

    private static HttpResponse undoPlayerAction(LatencyService svc, HttpRequest req) {
        if (!svc.configs().isConsoleEnabled()) {
            return HttpResponse.json(403, HttpCodec.errorJson("玩家操作页未启用（consoleEnabled=false）"));
        }
        if (!svc.configs().isConsoleAllowRemote() && !isLoopback(req.remoteAddress)) {
            return HttpResponse.json(403, HttpCodec.errorJson("玩家操作默认仅允许本机访问（consoleAllowRemote=false）"));
        }
        JsonObject o = parseJsonObject(req);
        String id = str(o, "id");
        if (id == null || id.isBlank()) {
            return HttpResponse.json(400, HttpCodec.errorJson("缺少操作记录 id"));
        }
        ActionHistory.Entry e = svc.actionHistory().find(id);
        if (e == null) {
            return HttpResponse.json(404, HttpCodec.errorJson("操作记录不存在或已被清理"));
        }
        if (e.undone) {
            return HttpResponse.json(400, HttpCodec.errorJson("该操作已经撤销过"));
        }
        String undo = e.undoCommand;
        if (undo == null || undo.isBlank()) {
            return HttpResponse.json(400, HttpCodec.errorJson("该操作不支持撤销"));
        }
        if (!SAFE_UNDO.matcher(undo).matches()) {
            return HttpResponse.json(400, HttpCodec.errorJson("撤销命令不在白名单内"));
        }
        if (findOnlinePlayer(svc, e.target) == null) {
            return HttpResponse.json(400, HttpCodec.errorJson("玩家不在线，无法撤销: " + e.target));
        }
        try {
            svc.platform().executeServerCommand(undo).get(8, TimeUnit.SECONDS);
        } catch (Exception ex) {
            return HttpResponse.json(500, HttpCodec.errorJson("撤销执行失败: " + ex.getMessage()));
        }
        svc.actionHistory().markUndone(id);
        svc.actionHistory().record(actorOf(req), "undo", e.target, undo, null);
        svc.audit().record(actorOf(req), "玩家操作", "撤销操作", e.target,
                "原操作 " + e.action + ": " + e.command + " → " + undo);
        JsonObject root = JsonParser.parseString(playerHistoryJson(svc)).getAsJsonObject();
        root.addProperty("message", "已撤销: " + undo);
        return HttpResponse.json(200, root.toString());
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
            case "/ops":
            case "/ops.html":
                return "ops.html";
            case "/backups":
            case "/backups.html":
                return "backups.html";
            case "/audit":
            case "/audit.html":
                return "audit.html";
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
