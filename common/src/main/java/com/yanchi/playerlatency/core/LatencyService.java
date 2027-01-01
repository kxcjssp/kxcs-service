package com.yanchi.playerlatency.core;

import com.yanchi.playerlatency.config.ConfigManager;
import com.yanchi.playerlatency.config.LatencyConfig;
import com.yanchi.playerlatency.config.LatencyConfig.ScheduleRule;
import com.yanchi.playerlatency.config.ServerPropertiesManager;
import com.yanchi.playerlatency.console.ConsoleService;
import com.yanchi.playerlatency.game.GameRulesService;
import com.yanchi.playerlatency.mod.ModService;
import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;
import com.yanchi.playerlatency.netty.LatencyChannelHandler;
import com.yanchi.playerlatency.netty.NettyAccess;
import com.yanchi.playerlatency.ops.ActionHistory;
import com.yanchi.playerlatency.ops.BackupService;
import com.yanchi.playerlatency.ops.MetricsService;
import com.yanchi.playerlatency.ops.WorldBackupService;
import com.yanchi.playerlatency.permission.CommandPermissionGate;
import com.yanchi.playerlatency.permission.PermissionService;
import com.yanchi.playerlatency.reflect.DimensionAccess;
import com.yanchi.playerlatency.reflect.LatencyFieldAccess;
import com.yanchi.playerlatency.security.AuditLog;
import com.yanchi.playerlatency.security.WebSecurity;
import com.yanchi.playerlatency.web.HttpRequest;
import com.yanchi.playerlatency.web.HttpResponse;
import com.yanchi.playerlatency.web.LocalWebServer;
import com.yanchi.playerlatency.web.WebUi;
import io.netty.channel.Channel;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 延迟功能的总入口：管理在线会话、应用配置、驱动显示覆盖。
 */
public final class LatencyService {
    private static volatile LatencyService instance;

    private final Platform platform;
    private final ConfigManager configs;
    private final GameRulesService gameRules;
    private final Map<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    private final AtomicBoolean warnedNoPingField = new AtomicBoolean(false);
    private final AtomicBoolean warnedNoChannel = new AtomicBoolean(false);
    private LocalWebServer localWeb;
    private ConsoleService console;
    private final PermissionService permissions;
    private final CommandPermissionGate permissionGate;
    private final ModService mods;
    private final ServerPropertiesManager serverProperties;
    private final AuditLog audit;
    private final WebSecurity webSecurity;
    private final BackupService backups;
    private final MetricsService metrics;
    private final ActionHistory history;
    private final WorldBackupService worldBackups;
    private final Map<UUID, TempDelay> tempDelays = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduleOverride> scheduleOverrides = new ConcurrentHashMap<>();
    private final Set<Integer> restartWarnedMinutes = ConcurrentHashMap.newKeySet();
    private final Set<Integer> restartWarnedSeconds = ConcurrentHashMap.newKeySet();
    private volatile long lastSlowTickMs = 0L;
    private volatile long lastWorldBackupBaseline = 0L;
    private volatile long restartAt = 0L;
    private volatile String lastAutoRestartKey = "";

    /** 命中的延迟排程规则解析结果 */
    public static final class ScheduleOverride {
        public final String ruleId;
        public final String ruleName;
        public final int delayMs;
        public final int jitterMs;
        public final Integer displayPingMs;
        public final LatencyMode mode;

        ScheduleOverride(String ruleId, String ruleName, int delayMs, int jitterMs,
                         Integer displayPingMs, LatencyMode mode) {
            this.ruleId = ruleId;
            this.ruleName = ruleName;
            this.delayMs = delayMs;
            this.jitterMs = jitterMs;
            this.displayPingMs = displayPingMs;
            this.mode = mode;
        }
    }

    /** 临时延迟：在指定截止时间前覆盖真实延迟与抖动 */
    public static final class TempDelay {
        public final int delayMs;
        public final int jitterMs;
        public final long until;

        TempDelay(int delayMs, int jitterMs, long until) {
            this.delayMs = delayMs;
            this.jitterMs = jitterMs;
            this.until = until;
        }
    }

    private LatencyService(Platform platform) {
        this.platform = platform;
        this.configs = new ConfigManager(platform.configDir());
        this.gameRules = new GameRulesService(platform);
        this.permissions = new PermissionService(platform);
        this.permissionGate = new CommandPermissionGate(platform, permissions);
        this.mods = new ModService(platform, configs);
        this.serverProperties = new ServerPropertiesManager(platform.configDir());
        this.audit = new AuditLog(platform);
        this.webSecurity = new WebSecurity();
        this.backups = new BackupService(platform);
        this.metrics = new MetricsService();
        this.history = new ActionHistory(platform);
        this.worldBackups = new WorldBackupService(platform);
        this.permissions.setChangeListener(() -> platform.executeOnServerThread(() -> {
            for (PlayerSession s : sessions.values()) {
                platform.resendCommands(s.uuid);
            }
        }));
    }

    public static synchronized void start(Platform platform) {
        if (instance != null) {
            stop();
        }
        LatencyService svc = new LatencyService(platform);
        instance = svc;
        platform.info("KXC's service 已加载，配置目录: " + platform.configDir());
        try {
            svc.console = new ConsoleService(platform, svc.configs);
            svc.console.start();
        } catch (Throwable e) {
            platform.warn("网页服务端终端初始化失败: " + e.getMessage());
        }
        if (svc.configs.isWebEnabled()) {
            int port = platform.serverPort();
            if (port > 0) {
                platform.info("Web 控制台（与游戏同端口）: http://<服务器地址>:" + port + "/");
            } else if (platform.isIntegratedServer()) {
                try {
                    svc.localWeb = LocalWebServer.start(svc);
                    platform.info("Web 控制台（单机本地）: http://127.0.0.1:" + LocalWebServer.PORT + "/");
                } catch (Throwable e) {
                    platform.warn("无法在 127.0.0.1:" + LocalWebServer.PORT + " 启动单机 Web 控制台: " + e.getMessage());
                }
            } else {
                platform.info("Web 控制台（与游戏同端口）: http://<服务器地址>:<游戏端口>/");
            }
            platform.info("Web 控制台与终端访问令牌: " + svc.configs.token() + " （见 config/player-latency.json 的 webToken）");
        }
    }

    public static LatencyService peek() {
        return instance;
    }

    public static synchronized void stop() {
        LatencyService svc = instance;
        if (svc == null) {
            return;
        }
        instance = null;
        if (svc.console != null) {
            svc.console.stop();
            svc.console = null;
        }
        if (svc.localWeb != null) {
            try {
                svc.localWeb.stop();
            } catch (Throwable ignored) {
            }
            svc.localWeb = null;
        }
        for (PlayerSession s : svc.sessions.values()) {
            try {
                s.channel.eventLoop().execute(() -> NettyAccess.removeHandler(s.channel, NettyAccess.HANDLER_NAME));
            } catch (Throwable ignored) {
            }
        }
        svc.sessions.clear();
        try {
            svc.worldBackups.shutdown();
        } catch (Throwable ignored) {
        }
        svc.permissions.shutdown();
        svc.configs.save();
        svc.platform.info("KXC's service 已停止");
    }

    public Platform platform() {
        return platform;
    }

    public ConfigManager configs() {
        return configs;
    }

    public boolean isWebEnabled() {
        return configs.isWebEnabled();
    }

    public ConsoleService console() {
        return console;
    }

    public GameRulesService gameRules() {
        return gameRules;
    }

    public PermissionService permissions() {
        return permissions;
    }

    public CommandPermissionGate permissionGate() {
        return permissionGate;
    }

    public ModService mods() {
        return mods;
    }

    public ServerPropertiesManager serverProperties() {
        return serverProperties;
    }

    public AuditLog audit() {
        return audit;
    }

    public WebSecurity webSecurity() {
        return webSecurity;
    }

    public BackupService backups() {
        return backups;
    }

    public MetricsService metrics() {
        return metrics;
    }

    public ActionHistory actionHistory() {
        return history;
    }

    public WorldBackupService worldBackups() {
        return worldBackups;
    }

    /** 服务器启动后（全部模组命令注册完成）扫描并接管命令树的权限判定 */
    public void onServerStarted() {
        try {
            permissionGate.refresh();
        } catch (Throwable e) {
            platform.warn("命令权限初始化失败: " + e.getMessage());
        }
    }

    // ---------------- 玩家会话 ----------------

    /** 必须在服务器主线程调用 */
    public void onJoin(Object playerHandle, UUID uuid, String name) {
        if (playerHandle == null || uuid == null) {
            return;
        }
        Channel channel = NettyAccess.findChannel(playerHandle);
        if (channel == null) {
            if (warnedNoChannel.compareAndSet(false, true)) {
                platform.warn("无法从玩家对象定位 Netty 通道，真实延迟注入不可用（玩家: " + name + "）");
            }
            return;
        }
        PlayerSession old = sessions.remove(uuid);
        if (old != null) {
            NettyAccess.removeHandler(old.channel, NettyAccess.HANDLER_NAME);
        }
        LatencyChannelHandler handler = new LatencyChannelHandler(() -> realDelay(uuid));
        if (!NettyAccess.installBeforePacketHandler(channel, NettyAccess.HANDLER_NAME, handler)) {
            platform.warn("无法向玩家 " + name + " 的 Netty 管道注入延迟处理器");
            return;
        }
        LatencyFieldAccess pingField = LatencyFieldAccess.forPlayer(playerHandle);
        if (pingField == null && warnedNoPingField.compareAndSet(false, true)) {
            platform.warn("未能定位服务端延迟字段，显示 ping 覆盖在此版本上不可用（真实延迟注入不受影响）");
        }
        PlayerSession session = new PlayerSession(uuid, name == null ? "" : name, playerHandle, channel, handler, pingField);
        sessions.put(uuid, session);
        applyToSession(uuid);
    }

    /** 必须在服务器主线程调用 */
    public void onQuit(UUID uuid) {
        if (uuid == null) {
            return;
        }
        PlayerSession s = sessions.remove(uuid);
        if (s != null) {
            try {
                s.channel.eventLoop().execute(() -> NettyAccess.removeHandler(s.channel, NettyAccess.HANDLER_NAME));
            } catch (Throwable ignored) {
            }
        }
    }

    public RealDelay realDelay(UUID uuid) {
        PlayerSession s = sessions.get(uuid);
        if (s == null) {
            return RealDelay.ZERO;
        }
        TempDelay temp = tempDelays.get(uuid);
        if (temp != null) {
            if (temp.until > System.currentTimeMillis()) {
                return new RealDelay(temp.delayMs, temp.jitterMs);
            }
            tempDelays.remove(uuid, temp);
        }
        ScheduleOverride ov = scheduleOverrides.get(uuid);
        if (ov != null) {
            LatencyMode om = ov.mode == null ? LatencyMode.BOTH : ov.mode;
            if (!om.appliesReal()) {
                return RealDelay.ZERO;
            }
            return new RealDelay(ov.delayMs, ov.jitterMs);
        }
        PlayerProfile p = s.profile;
        if (p == null || !p.realActive()) {
            return RealDelay.ZERO;
        }
        return new RealDelay(p.delayMs, p.jitterMs);
    }

    /** 每 tick 调用：采样性能指标、清理过期临时延迟，并维持显示层 ping 覆盖 */
    public void tick() {
        metrics.onTick(sessions.size());
        long nowMs = System.currentTimeMillis();
        if (!tempDelays.isEmpty()) {
            for (Map.Entry<UUID, TempDelay> e : tempDelays.entrySet()) {
                if (e.getValue().until <= nowMs) {
                    tempDelays.remove(e.getKey(), e.getValue());
                }
            }
        }
        if (nowMs - lastSlowTickMs >= 1000L) {
            lastSlowTickMs = nowMs;
            try {
                slowTick(nowMs);
            } catch (Throwable e) {
                platform.warn("排程任务执行异常: " + e.getMessage());
            }
        }
        if (sessions.isEmpty()) {
            return;
        }
        for (PlayerSession s : sessions.values()) {
            if (s.pingField == null) {
                continue;
            }
            PlayerProfile p = s.profile;
            ScheduleOverride ov = scheduleOverrides.get(s.uuid);
            boolean display = false;
            int v = 0;
            if (ov != null) {
                LatencyMode m = ov.mode == null ? LatencyMode.BOTH : ov.mode;
                if (m.appliesDisplay()) {
                    if (ov.displayPingMs != null) {
                        display = true;
                        v = ov.displayPingMs;
                    } else if (p != null && p.displayActive()) {
                        display = true;
                        v = p.effectiveDisplayPing();
                    }
                }
            } else if (p != null && p.displayActive()) {
                display = true;
                v = p.effectiveDisplayPing();
            }
            if (display) {
                if (s.pingField.set(s.playerHandle, v)) {
                    s.displayOverridden = true;
                }
            } else if (s.displayOverridden) {
                s.pingField.set(s.playerHandle, 0);
                s.displayOverridden = false;
                platform.refreshPingDisplay();
            }
        }
    }

    /** 每秒执行一次：延迟排程切换、定时重启倒计时、自动世界备份 */
    private void slowTick(long nowMs) {
        LatencyConfig cfg = configs.snapshot();
        Set<UUID> online = new HashSet<>();
        for (PlayerSession s : sessions.values()) {
            online.add(s.uuid);
        }
        scheduleOverrides.keySet().retainAll(online);
        if (online.isEmpty()) {
            // 没有在线玩家时不需要计算规则，但继续执行定时任务
        } else {
            LocalDateTime now = LocalDateTime.now();
            int minuteOfDay = now.getHour() * 60 + now.getMinute();
            int dow = now.getDayOfWeek().getValue();
            for (PlayerSession s : sessions.values()) {
                String dim = DimensionAccess.dimensionId(s.playerHandle);
                ScheduleRule best = null;
                if (cfg.schedules != null) {
                    for (ScheduleRule r : cfg.schedules) {
                        if (r == null || !r.enabled) {
                            continue;
                        }
                        if (!dayMatches(r.days, dow) || !timeMatches(r.start, r.end, minuteOfDay)) {
                            continue;
                        }
                        if (!dimensionMatches(r.dimension, dim)) {
                            continue;
                        }
                        if (best == null || r.priority > best.priority) {
                            best = r;
                        }
                    }
                }
                if (best == null) {
                    scheduleOverrides.remove(s.uuid);
                    continue;
                }
                ScheduleOverride ov = toScheduleOverride(best, cfg, s);
                ScheduleOverride prev = scheduleOverrides.put(s.uuid, ov);
                if (prev == null || !prev.ruleId.equals(ov.ruleId) || prev.delayMs != ov.delayMs
                        || prev.jitterMs != ov.jitterMs) {
                    platform.info("[延迟排程] 玩家 " + s.name + " 应用规则「" + best.name + "」"
                            + "（延迟 " + ov.delayMs + "ms，抖动 " + ov.jitterMs + "ms）");
                }
            }
        }
        slowRestart(cfg, nowMs);
        if (cfg.autoWorldBackupEnabled) {
            if (lastWorldBackupBaseline == 0L) {
                lastWorldBackupBaseline = nowMs;
            }
            long intervalMs = Math.max(5, cfg.autoWorldBackupIntervalMinutes) * 60000L;
            if (nowMs - lastWorldBackupBaseline >= intervalMs) {
                lastWorldBackupBaseline = nowMs;
                triggerWorldBackup("自动世界备份", cfg.autoWorldBackupKeep);
            }
        } else {
            lastWorldBackupBaseline = 0L;
        }
    }

    private ScheduleOverride toScheduleOverride(ScheduleRule r, LatencyConfig cfg, PlayerSession s) {
        int delay = r.delayMs;
        int jitter = r.jitterMs;
        Integer display = r.displayPingMs;
        LatencyMode mode = r.mode;
        if (r.preset != null && !r.preset.isEmpty() && cfg.presets != null) {
            LatencyConfig.Preset pr = cfg.presets.get(r.preset);
            if (pr != null) {
                delay = pr.delayMs;
                jitter = pr.jitterMs;
                if (display == null) {
                    display = pr.displayPingMs;
                }
                if (mode == null) {
                    mode = pr.mode;
                }
            }
        }
        if (mode == null) {
            PlayerProfile p = s.profile;
            mode = (p != null && p.mode != null) ? p.mode
                    : (cfg.defaultMode == null ? LatencyMode.BOTH : cfg.defaultMode);
        }
        return new ScheduleOverride(r.id, r.name, delay, jitter, display, mode);
    }

    private static boolean timeMatches(String start, String end, int minuteOfDay) {
        if (!LatencyConfig.validHm(start) || !LatencyConfig.validHm(end) || start.equals(end)) {
            return true;
        }
        int s = parseHm(start);
        int e = parseHm(end);
        if (s < e) {
            return minuteOfDay >= s && minuteOfDay < e;
        }
        return minuteOfDay >= s || minuteOfDay < e;
    }

    private static int parseHm(String hm) {
        return Integer.parseInt(hm.substring(0, 2)) * 60 + Integer.parseInt(hm.substring(3, 5));
    }

    private static boolean dayMatches(String days, int dow) {
        if (days == null || days.isBlank()) {
            return true;
        }
        for (String part : days.split(",")) {
            if (part.trim().equals(String.valueOf(dow))) {
                return true;
            }
        }
        return false;
    }

    private static boolean dimensionMatches(String ruleDim, String playerDim) {
        if (ruleDim == null || ruleDim.isBlank()) {
            return true;
        }
        if (playerDim == null || playerDim.isEmpty()) {
            return false;
        }
        for (String part : ruleDim.split(",")) {
            String d = part.trim().toLowerCase(java.util.Locale.ROOT);
            if (d.isEmpty()) {
                continue;
            }
            if (playerDim.equalsIgnoreCase(d) || playerDim.equalsIgnoreCase("minecraft:" + d)) {
                return true;
            }
        }
        return false;
    }

    // ---------------- 定时重启 ----------------

    private void slowRestart(LatencyConfig cfg, long nowMs) {
        if (restartAt > 0L) {
            long remain = restartAt - nowMs;
            if (remain <= 0L) {
                restartAt = 0L;
                restartWarnedMinutes.clear();
                restartWarnedSeconds.clear();
                platform.info("[定时重启] 倒计时结束，执行服务端停止（需由启动脚本自动拉起）");
                audit.record("system", "定时重启", "执行重启", "server", "倒计时结束，发送 stop 命令");
                platform.executeServerCommand("stop");
                return;
            }
            int mins = (int) Math.ceil(remain / 60000.0);
            if (mins <= cfg.autoRestartWarningMinutes && restartWarnedMinutes.add(mins)) {
                broadcast("服务器将在 " + mins + " 分钟后重启");
            }
            long sec = remain / 1000L;
            if ((sec == 10 || sec == 5) && restartWarnedSeconds.add((int) sec)) {
                broadcast("服务器将在 " + sec + " 秒后重启");
            }
        } else if (cfg.autoRestartEnabled) {
            LocalDateTime dt = LocalDateTime.now();
            String hm = String.format("%02d:%02d", dt.getHour(), dt.getMinute());
            String key = dt.toLocalDate() + " " + hm;
            if (!key.equals(lastAutoRestartKey) && containsTime(cfg.autoRestartTimes, hm)) {
                lastAutoRestartKey = key;
                int seconds = Math.max(1, cfg.autoRestartWarningMinutes) * 60;
                startRestart(seconds, "定时重启");
            }
        }
    }

    private static boolean containsTime(String times, String hm) {
        if (times == null || hm == null) {
            return false;
        }
        for (String part : times.split(",")) {
            if (part.trim().equals(hm)) {
                return true;
            }
        }
        return false;
    }

    /** 开始重启倒计时（秒），结束时发送 stop；返回重启时间戳 */
    public long startRestart(int seconds, String source) {
        if (seconds < 1 || seconds > 86400) {
            throw new IllegalArgumentException("倒计时秒数需在 1 ~ 86400 之间");
        }
        long now = System.currentTimeMillis();
        restartAt = now + seconds * 1000L;
        restartWarnedMinutes.clear();
        restartWarnedSeconds.clear();
        int mins = (int) Math.ceil(seconds / 60.0);
        restartWarnedMinutes.add(mins);
        String msg = seconds >= 60 ? ("服务器将在 " + mins + " 分钟后重启") : ("服务器将在 " + seconds + " 秒后重启");
        broadcast(msg);
        audit.record("system", "定时重启", source == null ? "开始倒计时" : source, "server", "倒计时 " + seconds + " 秒");
        return restartAt;
    }

    public boolean cancelRestart() {
        if (restartAt <= 0L) {
            return false;
        }
        restartAt = 0L;
        restartWarnedMinutes.clear();
        restartWarnedSeconds.clear();
        broadcast("服务器重启已取消");
        audit.record("system", "定时重启", "取消重启倒计时", "server", "已取消");
        return true;
    }

    public long restartAt() {
        return restartAt;
    }

    public long restartRemainingSeconds() {
        long r = restartAt;
        if (r <= 0L) {
            return 0L;
        }
        return Math.max(0L, (r - System.currentTimeMillis() + 999L) / 1000L);
    }

    public void broadcast(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        String clean = message.replace('\n', ' ').replace('\r', ' ').trim();
        if (clean.length() > 200) {
            clean = clean.substring(0, 200);
        }
        platform.executeServerCommand("say [KXC's service] " + clean);
    }

    // ---------------- 世界备份 ----------------

    private void triggerWorldBackup(String reason, int keep) {
        if (worldBackups.isRunning()) {
            return;
        }
        audit.record("system", "世界备份", reason == null ? "世界备份" : reason, "world",
                "开始备份，保留最近 " + Math.max(1, keep) + " 份");
        worldBackups.backupAsync(keep, msg ->
                audit.record("system", "世界备份", reason == null ? "世界备份" : reason, "world", msg));
    }

    /** 手动立即备份世界（异步执行） */
    public String backupWorldNow() {
        if (worldBackups.isRunning()) {
            return "已有世界备份正在进行，请稍候";
        }
        int keep = configs.snapshot().autoWorldBackupKeep;
        triggerWorldBackup("手动备份", keep);
        return "已开始备份世界目录，较大存档需要一些时间，稍后刷新查看结果";
    }

    public ScheduleOverride scheduleOverride(UUID uuid) {
        return uuid == null ? null : scheduleOverrides.get(uuid);
    }

    private void applyToSession(UUID uuid) {
        PlayerSession s = sessions.get(uuid);
        if (s == null) {
            return;
        }
        LatencyConfig cfg = configs.snapshot();
        PlayerProfile p = configs.getProfileCopy(uuid);
        if (p == null || !cfg.enabled) {
            p = PlayerProfile.disabled();
        }
        if (p.mode == null) {
            p.mode = cfg.defaultMode == null ? LatencyMode.BOTH : cfg.defaultMode;
        }
        s.profile = p;
        boolean display = s.pingField != null && p.displayActive();
        if (display) {
            s.pingField.set(s.playerHandle, p.effectiveDisplayPing());
            s.displayOverridden = true;
            platform.refreshPingDisplay();
        } else if (s.displayOverridden && s.pingField != null) {
            s.pingField.set(s.playerHandle, 0);
            s.displayOverridden = false;
            platform.refreshPingDisplay();
        }
    }

    // ---------------- 临时延迟 ----------------

    public TempDelay setTemporary(UUID uuid, int delayMs, int jitterMs, int seconds) {
        if (uuid == null) {
            throw new IllegalArgumentException("缺少玩家");
        }
        if (seconds < 1 || seconds > 3600) {
            throw new IllegalArgumentException("临时延迟时长需在 1 ~ 3600 秒之间");
        }
        LatencyConfig cfg = configs.snapshot();
        int d = clamp(delayMs, 0, cfg.maxDelayMs);
        int j = clamp(jitterMs, 0, cfg.maxJitterMs);
        TempDelay t = new TempDelay(d, j, System.currentTimeMillis() + seconds * 1000L);
        tempDelays.put(uuid, t);
        return t;
    }

    public boolean cancelTemporary(UUID uuid) {
        return uuid != null && tempDelays.remove(uuid) != null;
    }

    public TempDelay tempDelay(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        TempDelay t = tempDelays.get(uuid);
        if (t != null && t.until <= System.currentTimeMillis()) {
            tempDelays.remove(uuid, t);
            return null;
        }
        return t;
    }

    // ---------------- 配置更新 ----------------

    public void setProfile(UUID uuid, String name, PlayerProfile raw) {
        if (uuid == null || raw == null) {
            return;
        }
        LatencyConfig cfg = configs.snapshot();
        PlayerProfile p = raw.copy();
        if (p.mode == null) {
            p.mode = cfg.defaultMode == null ? LatencyMode.BOTH : cfg.defaultMode;
        }
        if (name != null && !name.isBlank()) {
            p.name = name.trim();
        }
        p.delayMs = clamp(p.delayMs, 0, cfg.maxDelayMs);
        p.jitterMs = clamp(p.jitterMs, 0, cfg.maxJitterMs);
        if (p.displayPingMs != null) {
            p.displayPingMs = clamp(p.displayPingMs, 0, cfg.maxDisplayPingMs);
        }
        configs.putProfile(uuid, p);
        platform.executeOnServerThread(() -> applyToSession(uuid));
    }

    public boolean removeProfile(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        boolean removed = configs.removeProfile(uuid);
        platform.executeOnServerThread(() -> applyToSession(uuid));
        return removed;
    }

    public void reloadConfig() {
        configs.load();
        try {
            permissions.reload();
        } catch (Throwable e) {
            platform.warn("重新加载权限配置失败: " + e.getMessage());
        }
        platform.executeOnServerThread(() -> {
            for (UUID u : new ArrayList<>(sessions.keySet())) {
                applyToSession(u);
            }
        });
        platform.info("配置已重新加载");
    }

    // ---------------- 查询 ----------------

    public PlayerProfile getProfileCopy(UUID uuid) {
        return configs.getProfileCopy(uuid);
    }

    public List<PlayerEntry> listPlayers() {
        LatencyConfig cfg = configs.snapshot();
        Map<UUID, PlayerEntry> map = new LinkedHashMap<>();
        for (Map.Entry<String, PlayerProfile> e : cfg.profiles.entrySet()) {
            UUID u;
            try {
                u = UUID.fromString(e.getKey());
            } catch (Exception ex) {
                continue;
            }
            PlayerSession s = sessions.get(u);
            String name = s != null ? s.name : (e.getValue().name == null ? "" : e.getValue().name);
            map.put(u, new PlayerEntry(u.toString(), name, s != null, e.getValue().copy()));
        }
        for (PlayerSession s : sessions.values()) {
            if (!map.containsKey(s.uuid)) {
                PlayerProfile def = new PlayerProfile();
                def.enabled = false;
                def.mode = cfg.defaultMode;
                def.name = s.name;
                map.put(s.uuid, new PlayerEntry(s.uuid.toString(), s.name, true, def));
            }
        }
        List<PlayerEntry> list = new ArrayList<>(map.values());
        list.sort((a, b) -> {
            if (a.online != b.online) {
                return a.online ? -1 : 1;
            }
            return a.name.compareToIgnoreCase(b.name);
        });
        return list;
    }

    public PlayerEntry findPlayer(String nameOrUuid) {
        if (nameOrUuid == null || nameOrUuid.isBlank()) {
            return null;
        }
        String q = nameOrUuid.trim();
        List<PlayerEntry> all = listPlayers();
        // 在线玩家优先匹配名字
        for (PlayerEntry e : all) {
            if (e.online && e.name.equalsIgnoreCase(q)) {
                return e;
            }
        }
        for (PlayerEntry e : all) {
            if (!e.name.isEmpty() && e.name.equalsIgnoreCase(q)) {
                return e;
            }
        }
        try {
            UUID u = UUID.fromString(q);
            for (PlayerEntry e : all) {
                if (e.uuid.equalsIgnoreCase(u.toString())) {
                    return e;
                }
            }
            return new PlayerEntry(u.toString(), "", false, PlayerProfile.disabled());
        } catch (Exception ignored) {
        }
        return null;
    }

    // ---------------- Web ----------------

    public HttpResponse handleWeb(HttpRequest req) {
        return WebUi.handle(this, req);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(v, max));
    }
}
