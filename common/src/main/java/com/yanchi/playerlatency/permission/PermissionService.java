package com.yanchi.playerlatency.permission;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yanchi.playerlatency.core.Platform;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 按权限等级精确管理可用命令：玩家等级 0~4 对应五套命令模板，可附加玩家单独覆盖。
 * 所有判定读取不可变内存快照，配置变更时原子落盘并通知平台刷新命令树。
 */
public final class PermissionService {
    public static final int INHERIT = 0;
    public static final int ALLOW = 1;
    public static final int DENY = 2;

    private final Path file;
    private final Platform platform;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Object lock = new Object();
    private final List<AuditEntry> audit = new ArrayList<>();
    private RootData data = new RootData();
    private volatile CompiledState compiled = CompiledState.empty();
    private volatile boolean active = true;
    private volatile Runnable changeListener;

    public PermissionService(Platform platform) {
        this.platform = platform;
        this.file = platform.configDir().resolve("player-latency-permissions.json");
        loadInternal(false);
    }

    public void setChangeListener(Runnable listener) {
        this.changeListener = listener;
    }

    public void shutdown() {
        active = false;
    }

    public boolean isActive() {
        return active;
    }

    public Path file() {
        return file;
    }

    public boolean isEnabled() {
        return compiled.enabled;
    }

    public int decide(UUID uuid, String path) {
        if (uuid == null || path == null || path.isEmpty() || !active) {
            return INHERIT;
        }
        CompiledState st = compiled;
        if (!st.enabled) {
            return INHERIT;
        }
        PlayerState ps = st.players.get(uuid);
        int level = ps == null ? 0 : clamp(ps.level, 0, 4);
        LevelState tpl = st.levels[level];
        Map<String, String> merged = tpl.rules;
        if (ps != null && !ps.overrides.isEmpty()) {
            Map<String, String> m = new LinkedHashMap<>(tpl.rules);
            m.putAll(ps.overrides);
            merged = Collections.unmodifiableMap(m);
        }
        String exact = merged.get(path);
        if (exact == null) {
            String parent = parentPath(path);
            while (parent != null && exact == null) {
                exact = merged.get(parent);
                parent = parentPath(parent);
            }
        }
        boolean childAllow = hasDescendantAllow(merged, path);
        if ("allow".equals(exact)) {
            return ALLOW;
        }
        if ("deny".equals(exact)) {
            // 父命令被禁止时，若子命令被显式允许，需要放行父节点以便进入子命令解析
            return childAllow ? ALLOW : DENY;
        }
        if (childAllow) {
            return ALLOW;
        }
        return "strict".equals(tpl.mode) ? DENY : INHERIT;
    }

    private static boolean hasDescendantAllow(Map<String, String> rules, String path) {
        String prefix = path + ".";
        for (Map.Entry<String, String> e : rules.entrySet()) {
            if (e.getKey().startsWith(prefix) && "allow".equals(e.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static String parentPath(String path) {
        int i = path.lastIndexOf('.');
        return i <= 0 ? null : path.substring(0, i);
    }

    public static boolean validPath(String path) {
        if (path == null) {
            return false;
        }
        String p = path.trim();
        if (p.isEmpty() || p.length() > 200 || p.startsWith(".") || p.endsWith(".") || p.contains("..")) {
            return false;
        }
        return p.matches("[A-Za-z0-9_][A-Za-z0-9_.:-]*");
    }

    public static String sanitizeRule(String rule) {
        if (rule == null) {
            return null;
        }
        String r = rule.trim().toLowerCase(Locale.ROOT);
        if ("allow".equals(r) || "deny".equals(r)) {
            return r;
        }
        return null;
    }

    public static String sanitizeMode(String mode) {
        return mode != null && "strict".equalsIgnoreCase(mode.trim()) ? "strict" : "inherit";
    }

    // ---------------- 配置变更 ----------------

    public boolean setEnabled(boolean enabled, String actor) {
        synchronized (lock) {
            if (data.enabled == enabled) {
                return false;
            }
            data.enabled = enabled;
            rebuildAndSave();
            addAudit(actor, "切换权限接管", "-", enabled ? "已开启" : "已关闭");
        }
        fireChanged();
        return true;
    }

    public boolean setLevelTemplate(int level, String mode, Map<String, String> rules, String actor) {
        if (level < 0 || level > 4) {
            throw new IllegalArgumentException("权限等级必须在 0~4 之间");
        }
        String m = sanitizeMode(mode);
        Map<String, String> clean = sanitizeRules(rules);
        synchronized (lock) {
            LevelTemplate tpl = data.levels.computeIfAbsent(String.valueOf(level), k -> new LevelTemplate());
            tpl.mode = m;
            tpl.rules = clean;
            rebuildAndSave();
            addAudit(actor, "修改等级模板", "等级 " + level, "模式=" + m + "，规则 " + clean.size() + " 条");
        }
        fireChanged();
        return true;
    }

    public boolean setLevelMode(int level, String mode, String actor) {
        if (level < 0 || level > 4) {
            throw new IllegalArgumentException("权限等级必须在 0~4 之间");
        }
        return setLevelTemplate(level, mode, new LinkedHashMap<>(dataLevelRules(level)), actor);
    }

    public boolean setLevelRule(int level, String path, String rule, String actor) {
        if (level < 0 || level > 4) {
            throw new IllegalArgumentException("权限等级必须在 0~4 之间");
        }
        String p = normalizePath(path);
        Map<String, String> rules = new LinkedHashMap<>(dataLevelRules(level));
        applyRule(rules, p, rule);
        return setLevelTemplate(level, dataLevelMode(level), rules, actor);
    }

    public boolean setPlayer(UUID uuid, String name, int level, Map<String, String> overrides, String actor) {
        if (uuid == null) {
            throw new IllegalArgumentException("缺少玩家 UUID");
        }
        if (level < 0 || level > 4) {
            throw new IllegalArgumentException("权限等级必须在 0~4 之间");
        }
        Map<String, String> clean = sanitizeRules(overrides);
        synchronized (lock) {
            PlayerPermission pp = data.players.computeIfAbsent(uuid.toString(), k -> new PlayerPermission());
            if (name != null && !name.isBlank()) {
                pp.name = name.trim();
            }
            pp.level = level;
            pp.overrides = clean;
            pp.updatedAt = now();
            rebuildAndSave();
            addAudit(actor, "设置玩家等级", displayName(uuid.toString(), pp.name),
                    "等级=" + level + "，单独规则 " + clean.size() + " 条");
        }
        fireChanged();
        return true;
    }

    public boolean setPlayerRule(UUID uuid, String name, String path, String rule, String actor) {
        if (uuid == null) {
            throw new IllegalArgumentException("缺少玩家 UUID");
        }
        String p = normalizePath(path);
        synchronized (lock) {
            PlayerPermission pp = data.players.computeIfAbsent(uuid.toString(), k -> new PlayerPermission());
            if (name != null && !name.isBlank()) {
                pp.name = name.trim();
            }
            Map<String, String> rules = new LinkedHashMap<>(pp.overrides);
            applyRule(rules, p, rule);
            pp.overrides = rules;
            pp.updatedAt = now();
            rebuildAndSave();
            addAudit(actor, "设置玩家单独规则", displayName(uuid.toString(), pp.name),
                    p + "=" + (sanitizeRule(rule) == null ? "inherit" : sanitizeRule(rule)));
        }
        fireChanged();
        return true;
    }

    public boolean removePlayer(UUID uuid, String actor) {
        if (uuid == null) {
            return false;
        }
        synchronized (lock) {
            PlayerPermission removed = data.players.remove(uuid.toString());
            if (removed == null) {
                return false;
            }
            rebuildAndSave();
            addAudit(actor, "移除玩家权限配置", displayName(uuid.toString(), removed.name), "-");
        }
        fireChanged();
        return true;
    }

    private Map<String, String> dataLevelRules(int level) {
        LevelTemplate tpl = data.levels.get(String.valueOf(level));
        return tpl == null ? Collections.emptyMap() : tpl.rules;
    }

    private String dataLevelMode(int level) {
        LevelTemplate tpl = data.levels.get(String.valueOf(level));
        return tpl == null ? "inherit" : tpl.mode;
    }

    private static void applyRule(Map<String, String> rules, String path, String rule) {
        String r = sanitizeRule(rule);
        if (r == null) {
            rules.remove(path);
        } else {
            rules.put(path, r);
        }
    }

    private static String normalizePath(String path) {
        if (path == null) {
            throw new IllegalArgumentException("缺少命令路径");
        }
        String p = path.trim();
        if (!validPath(p)) {
            throw new IllegalArgumentException("命令路径不合法: " + path);
        }
        return p;
    }

    private static Map<String, String> sanitizeRules(Map<String, String> rules) {
        Map<String, String> clean = new LinkedHashMap<>();
        if (rules == null) {
            return clean;
        }
        for (EntryLike e : toEntries(rules)) {
            String p = e.key == null ? "" : e.key.trim();
            String r = sanitizeRule(e.value);
            if (r != null && validPath(p)) {
                clean.put(p, r);
            }
        }
        return clean;
    }

    private static final class EntryLike {
        final String key;
        final String value;

        EntryLike(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }

    private static List<EntryLike> toEntries(Map<String, String> rules) {
        List<EntryLike> list = new ArrayList<>();
        for (Map.Entry<String, String> e : rules.entrySet()) {
            list.add(new EntryLike(e.getKey(), e.getValue()));
        }
        return list;
    }

    // ---------------- 读取与持久化 ----------------

    public void reload() {
        synchronized (lock) {
            loadInternal(true);
            addAudit("system", "重新加载权限配置", "-", file.getFileName().toString());
        }
        fireChanged();
    }

    private void loadInternal(boolean keepAudit) {
        RootData loaded = null;
        boolean existed = Files.exists(file);
        if (existed) {
            try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                loaded = gson.fromJson(r, RootData.class);
            } catch (Exception e) {
                platform.warn("读取权限配置失败（将使用默认配置）: " + e.getMessage());
            }
        }
        RootData next = loaded == null ? new RootData() : loaded;
        next.normalize();
        data = next;
        compiled = CompiledState.compile(data);
        if (!keepAudit) {
            audit.clear();
        }
        if (!existed) {
            saveInternal();
        }
    }

    private void rebuildAndSave() {
        data.normalize();
        compiled = CompiledState.compile(data);
        saveInternal();
    }

    private void saveInternal() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                gson.toJson(data, w);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            platform.warn("保存权限配置失败: " + e.getMessage());
        }
    }

    private void fireChanged() {
        Runnable cb = changeListener;
        if (cb != null) {
            try {
                cb.run();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------- 查询与审计 ----------------

    public RootData copyData() {
        synchronized (lock) {
            RootData copy = new RootData();
            copy.enabled = data.enabled;
            for (Map.Entry<String, LevelTemplate> e : data.levels.entrySet()) {
                LevelTemplate t = new LevelTemplate();
                t.mode = e.getValue().mode;
                t.rules = new LinkedHashMap<>(e.getValue().rules);
                copy.levels.put(e.getKey(), t);
            }
            for (Map.Entry<String, PlayerPermission> e : data.players.entrySet()) {
                PlayerPermission p = new PlayerPermission();
                p.name = e.getValue().name;
                p.level = e.getValue().level;
                p.updatedAt = e.getValue().updatedAt;
                p.overrides = new LinkedHashMap<>(e.getValue().overrides);
                copy.players.put(e.getKey(), p);
            }
            return copy;
        }
    }

    public int playerLevel(UUID uuid) {
        if (uuid == null) {
            return 0;
        }
        PlayerState ps = compiled.players.get(uuid);
        return ps == null ? 0 : clamp(ps.level, 0, 4);
    }

    public boolean hasPlayerRecord(UUID uuid) {
        return uuid != null && compiled.players.containsKey(uuid);
    }

    public List<AuditEntry> auditEntries() {
        synchronized (lock) {
            List<AuditEntry> list = new ArrayList<>(audit);
            Collections.reverse(list);
            return list;
        }
    }

    public void addAudit(String actor, String action, String target, String detail) {
        AuditEntry e = new AuditEntry();
        e.time = now();
        e.actor = actor == null ? "system" : actor;
        e.action = action;
        e.target = target;
        e.detail = detail;
        synchronized (lock) {
            audit.add(e);
            while (audit.size() > 200) {
                audit.remove(0);
            }
        }
        platform.info("[权限审计] " + e.actor + " " + e.action + " " + e.target + " " + e.detail);
    }

    private static String displayName(String uuid, String name) {
        return name == null || name.isBlank() ? uuid : name + " (" + uuid + ")";
    }

    private static String now() {
        return OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(v, max));
    }

    // ---------------- 数据结构 ----------------

    public static final class RootData {
        public boolean enabled = false;
        public Map<String, LevelTemplate> levels = new LinkedHashMap<>();
        public Map<String, PlayerPermission> players = new LinkedHashMap<>();

        public void normalize() {
            if (levels == null) {
                levels = new LinkedHashMap<>();
            }
            if (players == null) {
                players = new LinkedHashMap<>();
            }
            for (int i = 0; i <= 4; i++) {
                LevelTemplate t = levels.computeIfAbsent(String.valueOf(i), k -> new LevelTemplate());
                if (t.rules == null) {
                    t.rules = new LinkedHashMap<>();
                }
                t.mode = sanitizeMode(t.mode);
                t.rules = sanitizeRules(t.rules);
            }
            for (PlayerPermission p : players.values()) {
                if (p == null) {
                    continue;
                }
                p.level = clamp(p.level, 0, 4);
                if (p.name == null) {
                    p.name = "";
                }
                if (p.overrides == null) {
                    p.overrides = new LinkedHashMap<>();
                }
                p.overrides = sanitizeRules(p.overrides);
            }
        }
    }

    public static final class LevelTemplate {
        public String mode = "inherit";
        public Map<String, String> rules = new LinkedHashMap<>();
    }

    public static final class PlayerPermission {
        public String name = "";
        public int level = 0;
        public Map<String, String> overrides = new LinkedHashMap<>();
        public String updatedAt = "";
    }

    public static final class AuditEntry {
        public String time;
        public String actor;
        public String action;
        public String target;
        public String detail;
    }

    private static final class PlayerState {
        final String name;
        final int level;
        final Map<String, String> overrides;

        PlayerState(String name, int level, Map<String, String> overrides) {
            this.name = name;
            this.level = level;
            this.overrides = overrides;
        }
    }

    private static final class LevelState {
        final String mode;
        final Map<String, String> rules;

        LevelState(String mode, Map<String, String> rules) {
            this.mode = mode;
            this.rules = rules;
        }
    }

    private static final class CompiledState {
        final boolean enabled;
        final LevelState[] levels;
        final Map<UUID, PlayerState> players;

        CompiledState(boolean enabled, LevelState[] levels, Map<UUID, PlayerState> players) {
            this.enabled = enabled;
            this.levels = levels;
            this.players = players;
        }

        static CompiledState empty() {
            LevelState[] ls = new LevelState[5];
            for (int i = 0; i < 5; i++) {
                ls[i] = new LevelState("inherit", Collections.emptyMap());
            }
            return new CompiledState(false, ls, Collections.emptyMap());
        }

        static CompiledState compile(RootData data) {
            LevelState[] ls = new LevelState[5];
            for (int i = 0; i < 5; i++) {
                LevelTemplate t = data.levels.get(String.valueOf(i));
                Map<String, String> rules = t == null || t.rules == null || t.rules.isEmpty()
                        ? Collections.emptyMap()
                        : Collections.unmodifiableMap(new HashMap<>(t.rules));
                ls[i] = new LevelState(t == null ? "inherit" : sanitizeMode(t.mode), rules);
            }
            Map<UUID, PlayerState> psMap = new HashMap<>();
            for (Map.Entry<String, PlayerPermission> e : data.players.entrySet()) {
                UUID u;
                try {
                    u = UUID.fromString(e.getKey());
                } catch (Exception ex) {
                    continue;
                }
                PlayerPermission p = e.getValue();
                Map<String, String> ov = p.overrides == null || p.overrides.isEmpty()
                        ? Collections.emptyMap()
                        : Collections.unmodifiableMap(new HashMap<>(p.overrides));
                psMap.put(u, new PlayerState(p.name, clamp(p.level, 0, 4), ov));
            }
            return new CompiledState(data.enabled, ls, Collections.unmodifiableMap(psMap));
        }
    }
}
