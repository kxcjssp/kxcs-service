package com.yanchi.playerlatency.command;

import com.yanchi.playerlatency.core.LatencyService;
import com.yanchi.playerlatency.core.PlayerEntry;
import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * /plag 命令业务逻辑。命令参数以原始字符串传入，便于三个加载器共用同一套解析。
 */
public final class CommandHandler {
    private CommandHandler() {
    }

    public static boolean execute(String raw, CommandSource src) {
        LatencyService svc = LatencyService.peek();
        if (svc == null) {
            src.reply("[KXC's service] 服务尚未初始化");
            return false;
        }
        String trimmed = raw == null ? "" : raw.trim();
        String[] parts = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        if (parts.length == 0) {
            help(src);
            return true;
        }
        String sub = parts[0].toLowerCase(Locale.ROOT);
        boolean selfInfo = sub.equals("info") && parts.length <= 1;
        if (!selfInfo && !src.hasPermission(2)) {
            src.reply("[KXC's service] 你没有权限（需要 OP 权限等级 2）");
            return false;
        }
        try {
            switch (sub) {
                case "set":
                    return cmdSet(svc, src, parts);
                case "display":
                    return cmdDisplay(svc, src, parts);
                case "mode":
                    return cmdMode(svc, src, parts);
                case "reset":
                    return cmdReset(svc, src, parts);
                case "list":
                    return cmdList(svc, src);
                case "info":
                    return cmdInfo(svc, src, parts);
                case "reload":
                    svc.reloadConfig();
                    src.reply("[KXC's service] 配置已重新加载");
                    return true;
                case "web":
                    return cmdWeb(svc, src);
                case "help":
                default:
                    help(src);
                    return true;
            }
        } catch (NumberFormatException e) {
            src.reply("[KXC's service] 数字格式不正确");
            return false;
        }
    }

    private static void help(CommandSource src) {
        src.reply("[KXC's service] 用法:");
        src.reply("  /plag set <玩家> <延迟ms> [抖动ms]   设置真实延迟（以及默认显示值）");
        src.reply("  /plag display <玩家> <ping值|reset>  设置或清除显示层 ping");
        src.reply("  /plag mode <玩家> <real|display|both> 切换模式");
        src.reply("  /plag reset <玩家>                   清除该玩家配置");
        src.reply("  /plag info [玩家]                    查看配置");
        src.reply("  /plag list                           列出全部配置");
        src.reply("  /plag reload | web                   重载配置 / 查看 Web 控制台地址");
    }

    private static PlayerProfile loadOrNew(LatencyService svc, PlayerEntry target) {
        UUID uuid = UUID.fromString(target.uuid);
        PlayerProfile p = svc.getProfileCopy(uuid);
        return p != null ? p : new PlayerProfile();
    }

    private static boolean cmdSet(LatencyService svc, CommandSource src, String[] parts) {
        if (parts.length < 3) {
            src.reply("[KXC's service] 用法: /plag set <玩家> <延迟ms> [抖动ms]");
            return false;
        }
        PlayerEntry target = svc.findPlayer(parts[1]);
        if (target == null) {
            src.reply("[KXC's service] 找不到玩家或配置: " + parts[1] + "（可用在线玩家名、已有配置名或 UUID）");
            return false;
        }
        int delay = Integer.parseInt(parts[2]);
        int jitter = parts.length >= 4 ? Integer.parseInt(parts[3]) : 0;
        PlayerProfile p = loadOrNew(svc, target);
        p.enabled = true;
        if (target.name != null && !target.name.isEmpty()) {
            p.name = target.name;
        }
        p.delayMs = delay;
        p.jitterMs = jitter;
        if (p.mode == null) {
            p.mode = LatencyMode.BOTH;
        }
        UUID uuid = UUID.fromString(target.uuid);
        svc.setProfile(uuid, p.name, p);
        PlayerProfile saved = svc.getProfileCopy(uuid);
        int maxDelay = svc.configs().snapshot().maxDelayMs;
        String note = delay > maxDelay ? "（已钳制到上限 " + maxDelay + "ms）" : "";
        src.reply(String.format("[KXC's service] %s 已设置: 模式=%s 延迟=%dms 抖动=%dms 显示ping=%s%s",
                displayName(target), saved.mode, saved.delayMs, saved.jitterMs,
                saved.displayPingMs == null ? "自动(" + saved.delayMs + ")" : String.valueOf(saved.displayPingMs), note));
        return true;
    }

    private static boolean cmdDisplay(LatencyService svc, CommandSource src, String[] parts) {
        if (parts.length < 3) {
            src.reply("[KXC's service] 用法: /plag display <玩家> <ping值|reset>");
            return false;
        }
        PlayerEntry target = svc.findPlayer(parts[1]);
        if (target == null) {
            src.reply("[KXC's service] 找不到玩家或配置: " + parts[1]);
            return false;
        }
        PlayerProfile p = loadOrNew(svc, target);
        if (parts[2].equalsIgnoreCase("reset") || parts[2].equalsIgnoreCase("auto")) {
            p.displayPingMs = null;
        } else {
            p.displayPingMs = Integer.parseInt(parts[2]);
            if (p.mode == null || p.mode == LatencyMode.REAL) {
                p.mode = LatencyMode.BOTH;
            }
        }
        p.enabled = true;
        if (target.name != null && !target.name.isEmpty()) {
            p.name = target.name;
        }
        UUID uuid = UUID.fromString(target.uuid);
        svc.setProfile(uuid, p.name, p);
        PlayerProfile saved = svc.getProfileCopy(uuid);
        src.reply("[KXC's service] " + displayName(target) + " 显示 ping=" + (saved.displayPingMs == null ? "自动(" + saved.delayMs + ")" : saved.displayPingMs) + "，模式=" + saved.mode);
        return true;
    }

    private static boolean cmdMode(LatencyService svc, CommandSource src, String[] parts) {
        if (parts.length < 3) {
            src.reply("[KXC's service] 用法: /plag mode <玩家> <real|display|both>");
            return false;
        }
        PlayerEntry target = svc.findPlayer(parts[1]);
        if (target == null) {
            src.reply("[KXC's service] 找不到玩家或配置: " + parts[1]);
            return false;
        }
        LatencyMode mode = LatencyMode.parse(parts[2], null);
        if (mode == null) {
            src.reply("[KXC's service] 模式只能是 real / display / both");
            return false;
        }
        PlayerProfile p = loadOrNew(svc, target);
        p.enabled = true;
        p.mode = mode;
        if (target.name != null && !target.name.isEmpty()) {
            p.name = target.name;
        }
        UUID uuid = UUID.fromString(target.uuid);
        svc.setProfile(uuid, p.name, p);
        src.reply("[KXC's service] " + displayName(target) + " 模式已设为 " + mode);
        return true;
    }

    private static boolean cmdReset(LatencyService svc, CommandSource src, String[] parts) {
        if (parts.length < 2) {
            src.reply("[KXC's service] 用法: /plag reset <玩家>");
            return false;
        }
        PlayerEntry target = svc.findPlayer(parts[1]);
        if (target == null) {
            src.reply("[KXC's service] 找不到玩家或配置: " + parts[1]);
            return false;
        }
        svc.removeProfile(UUID.fromString(target.uuid));
        src.reply("[KXC's service] 已清除 " + displayName(target) + " 的延迟配置");
        return true;
    }

    private static boolean cmdList(LatencyService svc, CommandSource src) {
        List<PlayerEntry> all = svc.listPlayers();
        if (all.isEmpty()) {
            src.reply("[KXC's service] 当前没有任何配置或在线玩家");
            return true;
        }
        src.reply("[KXC's service] 共 " + all.size() + " 项:");
        for (PlayerEntry e : all) {
            PlayerProfile p = e.profile;
            src.reply(String.format("  %s (%s)%s enabled=%s mode=%s delay=%dms jitter=%dms display=%s",
                    e.name.isEmpty() ? "?" : e.name, e.uuid, e.online ? " [在线]" : "",
                    p.enabled, p.mode, p.delayMs, p.jitterMs,
                    p.displayPingMs == null ? "自动" : p.displayPingMs));
        }
        return true;
    }

    private static boolean cmdInfo(LatencyService svc, CommandSource src, String[] parts) {
        String query = parts.length >= 2 ? parts[1] : src.playerName();
        if (query == null || query.isBlank()) {
            src.reply("[KXC's service] 用法: /plag info <玩家>");
            return false;
        }
        if (parts.length <= 1) {
            // 玩家查自己：优先按 UUID 匹配，避免重名
            UUID self = src.playerUuid();
            if (self != null) {
                for (PlayerEntry e : svc.listPlayers()) {
                    if (e.uuid.equalsIgnoreCase(self.toString())) {
                        replyInfo(src, e);
                        return true;
                    }
                }
            }
        }
        PlayerEntry target = svc.findPlayer(query);
        if (target == null) {
            src.reply("[KXC's service] 找不到玩家或配置: " + query);
            return false;
        }
        replyInfo(src, target);
        return true;
    }

    private static void replyInfo(CommandSource src, PlayerEntry e) {
        PlayerProfile p = e.profile;
        src.reply("[KXC's service] " + displayName(e) + " 在线=" + e.online + " 启用=" + p.enabled
                + " 模式=" + p.mode + " 延迟=" + p.delayMs + "ms 抖动=" + p.jitterMs + "ms 显示ping="
                + (p.displayPingMs == null ? "自动(" + p.delayMs + ")" : p.displayPingMs));
    }

    private static boolean cmdWeb(LatencyService svc, CommandSource src) {
        int port = svc.platform().serverPort();
        if (port > 0) {
            src.reply("[KXC's service] Web 控制台与游戏同端口，请访问 http://<服务器地址>:" + port + "/");
        } else {
            src.reply("[KXC's service] Web 控制台（单机本地）: http://127.0.0.1:8082/");
        }
        src.reply("[KXC's service] 访问令牌: " + svc.configs().token());
        return true;
    }

    private static String displayName(PlayerEntry e) {
        return e.name == null || e.name.isEmpty() ? e.uuid : e.name;
    }
}
