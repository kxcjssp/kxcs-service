package com.yanchi.playerlatency.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 读取与修改服务端根目录的 server.properties（默认服务器配置）。
 * 仅允许修改白名单内的常用配置项，保留文件中的注释与其他未知配置行。
 */
public final class ServerPropertiesManager {
    public record Field(String key, String label, String group, String type, String value,
                        String defaultValue, int min, int max, List<String> options,
                        String description, boolean restartRequired) {
    }

    private record Def(String key, String label, String group, String type, String defaultValue,
                       int min, int max, List<String> options, String description, boolean restartRequired) {
    }

    private static final List<Def> DEFS = List.of(
            // 基础设置
            new Def("motd", "服务器标语 (MOTD)", "基础设置", "string", "A Minecraft Server", 0, 512, List.of(),
                    "显示在多人游戏列表中的服务器副标题，支持 § 颜色代码", false),
            new Def("max-players", "最大玩家数", "基础设置", "int", "20", 1, 10000, List.of(),
                    "服务器允许同时在线的最大玩家数量", true),
            new Def("online-mode", "正版验证", "基础设置", "boolean", "true", 0, 0, List.of(),
                    "开启后仅允许正版账号登录；关闭后为离线模式，存在安全风险", true),
            new Def("white-list", "启用白名单", "基础设置", "boolean", "false", 0, 0, List.of(),
                    "开启后只有白名单中的玩家可以进入服务器", true),
            new Def("enforce-whitelist", "强制白名单", "基础设置", "boolean", "false", 0, 0, List.of(),
                    "开启后不在白名单中的在线玩家也会被踢出", true),
            new Def("pvp", "允许 PvP", "基础设置", "boolean", "true", 0, 0, List.of(),
                    "是否允许玩家之间互相造成伤害", false),
            new Def("difficulty", "游戏难度", "基础设置", "enum", "easy", 0, 0,
                    List.of("peaceful", "easy", "normal", "hard"),
                    "新世界的默认难度：和平 / 简单 / 普通 / 困难", false),
            new Def("gamemode", "默认游戏模式", "基础设置", "enum", "survival", 0, 0,
                    List.of("survival", "creative", "adventure", "spectator"),
                    "新玩家加入服务器时的默认游戏模式", false),
            new Def("force-gamemode", "强制默认游戏模式", "基础设置", "boolean", "false", 0, 0, List.of(),
                    "玩家每次进入服务器时强制重置为上面的默认游戏模式", true),
            new Def("hardcore", "极限模式", "基础设置", "boolean", "false", 0, 0, List.of(),
                    "开启后玩家死亡将被切换为旁观者模式；需重启生效", true),
            // 世界设置
            new Def("level-name", "世界名称/存档目录", "世界设置", "string", "world", 0, 100, List.of(),
                    "对应服务端目录下的存档文件夹名；修改前请确认目标世界已存在", true),
            new Def("allow-nether", "允许下界", "世界设置", "boolean", "true", 0, 0, List.of(),
                    "是否允许玩家通过下界传送门前往下界", true),
            new Def("allow-flight", "允许飞行", "世界设置", "boolean", "false", 0, 0, List.of(),
                    "允许玩家在空中飞行而不被反作弊踢出，适合创造模式或飞行模组", false),
            new Def("spawn-protection", "出生点保护半径", "世界设置", "int", "16", 0, 1000, List.of(),
                    "出生点周围以方块为单位的保护半径，0 表示关闭", false),
            new Def("view-distance", "视野距离", "世界设置", "int", "10", 3, 32, List.of(),
                    "服务端向玩家发送的区块视野半径，越大越吃性能", false),
            new Def("simulation-distance", "模拟距离", "世界设置", "int", "10", 3, 32, List.of(),
                    "服务端模拟实体与方块更新的区块半径，越大越吃性能", false),
            new Def("max-world-size", "世界边界上限", "世界设置", "int", "29999984", 1, 29999984, List.of(),
                    "世界边界的最大半径（方块）", true),
            // 玩法与网络
            new Def("enable-command-block", "启用命令方块", "玩法与网络", "boolean", "false", 0, 0, List.of(),
                    "是否允许命令方块执行命令", false),
            new Def("player-idle-timeout", "挂机踢出时间（分钟）", "玩法与网络", "int", "0", 0, 1440, List.of(),
                    "玩家无操作超过该分钟数将被踢出，0 表示关闭", false),
            new Def("server-port", "服务器端口", "玩法与网络", "int", "25565", 1, 65535, List.of(),
                    "专用服监听端口；修改后需重启，并同步调整防火墙/端口转发", true),
            new Def("enable-status", "显示在线状态", "玩法与网络", "boolean", "true", 0, 0, List.of(),
                    "是否在多人游戏列表显示服务器在线人数与图标", false),
            new Def("hide-online-players", "隐藏在线玩家列表", "玩法与网络", "boolean", "false", 0, 0, List.of(),
                    "开启后服务器列表不显示在线玩家名单", false),
            new Def("network-compression-threshold", "网络压缩阈值（字节）", "玩法与网络", "int", "256", -1, 2097152, List.of(),
                    "数据包超过该大小时压缩；-1 表示关闭压缩，0 表示全部压缩", true),
            new Def("max-tick-time", "单 tick 最大耗时（毫秒）", "玩法与网络", "int", "60000", -1, 600000, List.of(),
                    "单个 tick 超过该耗时将被看门狗判定卡死；-1 表示关闭看门狗", true),
            new Def("op-permission-level", "OP 权限等级", "玩法与网络", "enum", "4", 0, 0,
                    List.of("1", "2", "3", "4"),
                    "OP 默认拥有的权限等级（1~4）", true),
            new Def("function-permission-level", "函数命令权限等级", "玩法与网络", "enum", "2", 0, 0,
                    List.of("1", "2", "3", "4"),
                    "执行函数（mcfunction）时的默认权限等级（1~4）", true),
            new Def("require-resource-pack", "强制要求资源包", "玩法与网络", "boolean", "false", 0, 0, List.of(),
                    "开启后玩家必须接受服务器资源包才能进入", false),
            new Def("resource-pack", "资源包地址 (URL)", "玩法与网络", "string", "", 0, 2048, List.of(),
                    "服务器资源包的下载地址，留空表示不使用", false),
            new Def("resource-pack-prompt", "资源包提示文字", "玩法与网络", "string", "", 0, 512, List.of(),
                    "玩家接受资源包时显示的提示文字，留空使用默认提示", false)
    );

    private static final Map<String, Def> DEF_MAP = new LinkedHashMap<>();
    static {
        for (Def d : DEFS) {
            DEF_MAP.put(d.key(), d);
        }
    }

    private final Path file;
    private final Path backupsDir;

    public ServerPropertiesManager(Path configDir) {
        Path parent = configDir == null ? null : configDir.toAbsolutePath().getParent();
        this.file = (parent == null ? configDir : parent).resolve("server.properties");
        this.backupsDir = configDir.resolve(".kxcs-backups");
    }

    public Path file() {
        return file;
    }

    public List<Field> list() {
        Map<String, String> values = readValues();
        List<Field> out = new ArrayList<>();
        for (Def d : DEFS) {
            String v = values.get(d.key());
            if (v == null) {
                v = d.defaultValue();
            }
            out.add(new Field(d.key(), d.label(), d.group(), d.type(), v, d.defaultValue(),
                    d.min(), d.max(), d.options(), d.description(), d.restartRequired()));
        }
        return out;
    }

    public List<Field> apply(Map<String, String> updates) throws IOException {
        if (updates == null || updates.isEmpty()) {
            throw new IllegalArgumentException("没有可保存的配置项");
        }
        Map<String, String> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : updates.entrySet()) {
            Def d = DEF_MAP.get(e.getKey());
            if (d == null) {
                throw new IllegalArgumentException("不支持修改的配置项: " + e.getKey());
            }
            normalized.put(d.key(), validate(d, e.getValue()));
        }
        List<String> lines = Files.exists(file)
                ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8))
                : new ArrayList<>();
        for (Map.Entry<String, String> e : normalized.entrySet()) {
            String key = e.getKey();
            String newLine = key + "=" + e.getValue();
            boolean replaced = false;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                    continue;
                }
                int sep = separatorIndex(line);
                if (sep <= 0) {
                    continue;
                }
                if (line.substring(0, sep).trim().equals(key)) {
                    lines.set(i, newLine);
                    replaced = true;
                }
            }
            if (!replaced) {
                lines.add(newLine);
            }
        }
        backup();
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append("\n");
        }
        Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception atomicFailed) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return list();
    }

    private void backup() {
        if (!Files.exists(file)) {
            return;
        }
        try {
            Files.createDirectories(backupsDir);
            Path bak = backupsDir.resolve("server.properties." + System.currentTimeMillis() + ".bak");
            Files.copy(file, bak, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
        }
    }

    private Map<String, String> readValues() {
        Map<String, String> out = new LinkedHashMap<>();
        if (!Files.exists(file)) {
            return out;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                    continue;
                }
                int sep = separatorIndex(line);
                if (sep <= 0) {
                    continue;
                }
                String key = line.substring(0, sep).trim();
                String value = line.substring(sep + 1).trim();
                out.put(key, value);
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private static int separatorIndex(String line) {
        int eq = line.indexOf('=');
        int colon = line.indexOf(':');
        if (eq < 0) {
            return colon;
        }
        if (colon < 0) {
            return eq;
        }
        return Math.min(eq, colon);
    }

    private static String validate(Def d, String raw) {
        String v = raw == null ? "" : raw.trim();
        switch (d.type()) {
            case "boolean": {
                String lower = v.toLowerCase(Locale.ROOT);
                if (!lower.equals("true") && !lower.equals("false")) {
                    throw new IllegalArgumentException(d.label() + " 必须是 true 或 false");
                }
                return lower;
            }
            case "int": {
                int n;
                try {
                    n = Integer.parseInt(v);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(d.label() + " 必须是整数");
                }
                if (n < d.min() || n > d.max()) {
                    throw new IllegalArgumentException(d.label() + " 超出范围（" + d.min() + " ~ " + d.max() + "）");
                }
                return String.valueOf(n);
            }
            case "enum": {
                String lower = v.toLowerCase(Locale.ROOT);
                if (!d.options().contains(lower)) {
                    throw new IllegalArgumentException(d.label() + " 只能是: " + String.join(" / ", d.options()));
                }
                return lower;
            }
            default: {
                if (v.contains("\n") || v.contains("\r")) {
                    throw new IllegalArgumentException(d.label() + " 不能包含换行符");
                }
                if (v.length() > d.max()) {
                    throw new IllegalArgumentException(d.label() + " 长度不能超过 " + d.max() + " 个字符");
                }
                if (d.key().equals("level-name")) {
                    if (v.isEmpty() || v.equals(".") || v.equals("..") || v.contains("/") || v.contains("\\")
                            || !v.matches("[A-Za-z0-9._\\-\\u4e00-\\u9fa5 ]+")) {
                        throw new IllegalArgumentException("世界名称不合法：仅允许字母、数字、中文、空格、点、下划线和连字符，且不能包含路径");
                    }
                }
                if (d.key().equals("resource-pack") && !v.isEmpty()
                        && !v.startsWith("http://") && !v.startsWith("https://")) {
                    throw new IllegalArgumentException("资源包地址必须以 http:// 或 https:// 开头");
                }
                if (d.key().equals("motd")) {
                    return raw == null ? "" : raw.replace("\r", "").replace("\n", "").trim();
                }
                if (d.key().equals("resource-pack-prompt")) {
                    return raw == null ? "" : raw.replace("\r", "").replace("\n", "").trim();
                }
                return v;
            }
        }
    }
}
