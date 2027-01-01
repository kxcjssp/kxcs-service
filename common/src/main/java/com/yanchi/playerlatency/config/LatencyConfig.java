package com.yanchi.playerlatency.config;

import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 磁盘配置文件 player-latency.json 的结构。
 */
public final class LatencyConfig {
    public int configVersion = 2;
    public boolean enabled = true;
    public LatencyMode defaultMode = LatencyMode.BOTH;
    public int maxDelayMs = 5000;
    public int maxJitterMs = 2000;
    public int maxDisplayPingMs = 99999;
    public boolean webEnabled = true;
    public String webToken = "";
    /** 网页服务端终端：测试版本默认开启 */
    public boolean consoleEnabled = true;
    /** 终端是否允许非本机地址访问；默认仅本机回环 */
    public boolean consoleAllowRemote = false;
    /** 实验性功能开关：开启后允许在模组管理页编辑 config/ 下的模组配置文件（方案 C） */
    public boolean experimentalFeatures = false;
    /** Web 会话空闲超时（分钟），0 表示不启用会话过期 */
    public int sessionTimeoutMinutes = 120;
    /** 延迟预设方案：名称 -> 预设参数 */
    public Map<String, Preset> presets = new LinkedHashMap<>();
    /** 按时间 / 世界（维度）自动切换延迟的规则列表 */
    public List<ScheduleRule> schedules = new ArrayList<>();
    /** 定时重启：到点后开始倒计时并广播，倒计时结束执行 stop */
    public boolean autoRestartEnabled = false;
    public String autoRestartTimes = "04:00";
    public int autoRestartWarningMinutes = 5;
    /** 自动世界备份 */
    public boolean autoWorldBackupEnabled = false;
    public int autoWorldBackupIntervalMinutes = 60;
    public int autoWorldBackupKeep = 5;
    /** key 为玩家 UUID 字符串 */
    public Map<String, PlayerProfile> profiles = new LinkedHashMap<>();

    /** 延迟排程规则：按时间段、星期与维度自动套用延迟参数 */
    public static final class ScheduleRule {
        public String id = "";
        public String name = "规则";
        public boolean enabled = true;
        /** 预设名称；非空时优先使用预设的延迟参数 */
        public String preset = "";
        public int delayMs = 0;
        public int jitterMs = 0;
        public Integer displayPingMs = null;
        /** null 表示跟随预设 / 默认模式 */
        public LatencyMode mode = null;
        /** 空 = 所有维度；可逗号分隔多个，如 minecraft:overworld,minecraft:the_nether */
        public String dimension = "";
        /** HH:mm；start 与 end 相同表示全天 */
        public String start = "00:00";
        public String end = "00:00";
        /** 星期 1=周一 … 7=周日，逗号分隔；空表示每天 */
        public String days = "";
        public int priority = 0;

        public ScheduleRule copy() {
            ScheduleRule r = new ScheduleRule();
            r.id = id;
            r.name = name;
            r.enabled = enabled;
            r.preset = preset;
            r.delayMs = delayMs;
            r.jitterMs = jitterMs;
            r.displayPingMs = displayPingMs;
            r.mode = mode;
            r.dimension = dimension;
            r.start = start;
            r.end = end;
            r.days = days;
            r.priority = priority;
            return r;
        }
    }

    public static final class Preset {
        public String name = "默认预设";
        public int delayMs = 100;
        public int jitterMs = 0;
        public Integer displayPingMs = null;
        public LatencyMode mode = LatencyMode.BOTH;

        public Preset copy() {
            Preset p = new Preset();
            p.name = name;
            p.delayMs = delayMs;
            p.jitterMs = jitterMs;
            p.displayPingMs = displayPingMs;
            p.mode = mode;
            return p;
        }
    }

    public LatencyConfig copy() {
        LatencyConfig c = new LatencyConfig();
        c.configVersion = configVersion;
        c.enabled = enabled;
        c.defaultMode = defaultMode;
        c.maxDelayMs = maxDelayMs;
        c.maxJitterMs = maxJitterMs;
        c.maxDisplayPingMs = maxDisplayPingMs;
        c.webEnabled = webEnabled;
        c.webToken = webToken;
        c.consoleEnabled = consoleEnabled;
        c.consoleAllowRemote = consoleAllowRemote;
        c.experimentalFeatures = experimentalFeatures;
        c.sessionTimeoutMinutes = sessionTimeoutMinutes;
        c.schedules = new ArrayList<>();
        if (schedules != null) {
            for (ScheduleRule r : schedules) {
                if (r != null) {
                    c.schedules.add(r.copy());
                }
            }
        }
        c.autoRestartEnabled = autoRestartEnabled;
        c.autoRestartTimes = autoRestartTimes;
        c.autoRestartWarningMinutes = autoRestartWarningMinutes;
        c.autoWorldBackupEnabled = autoWorldBackupEnabled;
        c.autoWorldBackupIntervalMinutes = autoWorldBackupIntervalMinutes;
        c.autoWorldBackupKeep = autoWorldBackupKeep;
        c.presets = new LinkedHashMap<>();
        if (presets != null) {
            for (Map.Entry<String, Preset> e : presets.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    c.presets.put(e.getKey(), e.getValue().copy());
                }
            }
        }
        c.profiles = new LinkedHashMap<>();
        if (profiles != null) {
            for (Map.Entry<String, PlayerProfile> e : profiles.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    c.profiles.put(e.getKey(), e.getValue().copy());
                }
            }
        }
        return c;
    }

    private void normalizeSchedules() {
        if (schedules == null) {
            schedules = new ArrayList<>();
        }
        List<ScheduleRule> clean = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (ScheduleRule r : schedules) {
            if (r == null || clean.size() >= 50) {
                continue;
            }
            if (r.id == null || r.id.isBlank() || !r.id.matches("[A-Za-z0-9_-]{1,24}") || !ids.add(r.id)) {
                String nid = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
                while (!ids.add(nid)) {
                    nid = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
                }
                r.id = nid;
            }
            if (r.name == null || r.name.isBlank()) {
                r.name = "规则 " + (clean.size() + 1);
            }
            r.name = r.name.trim();
            if (r.name.length() > 40) {
                r.name = r.name.substring(0, 40);
            }
            r.preset = r.preset == null ? "" : r.preset.trim();
            r.dimension = r.dimension == null ? "" : r.dimension.trim().toLowerCase(Locale.ROOT).replace(" ", "");
            if (r.dimension.length() > 200) {
                r.dimension = r.dimension.substring(0, 200);
            }
            if (!validHm(r.start)) {
                r.start = "00:00";
            }
            if (!validHm(r.end)) {
                r.end = "00:00";
            }
            r.days = normalizeDays(r.days);
            r.delayMs = Math.max(0, Math.min(r.delayMs, maxDelayMs));
            r.jitterMs = Math.max(0, Math.min(r.jitterMs, maxJitterMs));
            if (r.displayPingMs != null) {
                r.displayPingMs = Math.max(0, Math.min(r.displayPingMs, maxDisplayPingMs));
            }
            r.priority = Math.max(-100, Math.min(r.priority, 100));
            clean.add(r);
        }
        schedules = clean;
    }

    public static boolean validHm(String s) {
        return s != null && s.matches("([01]\\d|2[0-3]):[0-5]\\d");
    }

    public static String normalizeTimes(String raw) {
        if (raw == null) {
            return "04:00";
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String t = part.trim();
            if (validHm(t) && !out.contains(t)) {
                out.add(t);
            }
        }
        if (out.isEmpty()) {
            return "04:00";
        }
        out.sort(String::compareTo);
        return String.join(",", out);
    }

    public static String normalizeDays(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Set<Integer> days = new HashSet<>();
        for (String part : raw.split(",")) {
            String t = part.trim();
            if (t.matches("[1-7]")) {
                days.add(Integer.parseInt(t));
            }
        }
        if (days.isEmpty() || days.size() == 7) {
            return "";
        }
        List<Integer> sorted = new ArrayList<>(days);
        sorted.sort(Integer::compareTo);
        StringBuilder sb = new StringBuilder();
        for (int d : sorted) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(d);
        }
        return sb.toString();
    }

    public void normalize() {
        if (defaultMode == null) {
            defaultMode = LatencyMode.BOTH;
        }
        if (maxDelayMs <= 0) {
            maxDelayMs = 5000;
        }
        if (maxJitterMs < 0) {
            maxJitterMs = 2000;
        }
        if (maxDisplayPingMs <= 0) {
            maxDisplayPingMs = 99999;
        }
        if (webToken == null) {
            webToken = "";
        }
        if (profiles == null) {
            profiles = new LinkedHashMap<>();
        }
        if (sessionTimeoutMinutes < 0) {
            sessionTimeoutMinutes = 0;
        }
        if (sessionTimeoutMinutes > 10080) {
            sessionTimeoutMinutes = 10080;
        }
        if (presets == null) {
            presets = new LinkedHashMap<>();
        }
        for (Map.Entry<String, Preset> e : new LinkedHashMap<>(presets).entrySet()) {
            Preset p = e.getValue();
            if (e.getKey() == null || e.getKey().isBlank() || p == null || e.getKey().length() > 40) {
                presets.remove(e.getKey());
                continue;
            }
            p.name = e.getKey();
            p.delayMs = Math.max(0, Math.min(p.delayMs, maxDelayMs));
            p.jitterMs = Math.max(0, Math.min(p.jitterMs, maxJitterMs));
            if (p.displayPingMs != null) {
                p.displayPingMs = Math.max(0, Math.min(p.displayPingMs, maxDisplayPingMs));
            }
            if (p.mode == null) {
                p.mode = defaultMode;
            }
        }
        normalizeSchedules();
        autoRestartTimes = normalizeTimes(autoRestartTimes);
        autoRestartWarningMinutes = Math.max(1, Math.min(autoRestartWarningMinutes, 60));
        autoWorldBackupIntervalMinutes = Math.max(5, Math.min(autoWorldBackupIntervalMinutes, 1440));
        autoWorldBackupKeep = Math.max(1, Math.min(autoWorldBackupKeep, 50));
        for (Map.Entry<String, PlayerProfile> e : new LinkedHashMap<>(profiles).entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                profiles.remove(e.getKey());
                continue;
            }
            PlayerProfile p = e.getValue();
            if (p.mode == null) {
                p.mode = defaultMode;
            }
            if (p.name == null) {
                p.name = "";
            }
            p.delayMs = Math.max(0, Math.min(p.delayMs, maxDelayMs));
            p.jitterMs = Math.max(0, Math.min(p.jitterMs, maxJitterMs));
            if (p.displayPingMs != null) {
                p.displayPingMs = Math.max(0, Math.min(p.displayPingMs, maxDisplayPingMs));
            }
        }
    }
}
