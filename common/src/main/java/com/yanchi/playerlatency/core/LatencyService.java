package com.yanchi.playerlatency.core;

import com.yanchi.playerlatency.config.ConfigManager;
import com.yanchi.playerlatency.config.LatencyConfig;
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
import com.yanchi.playerlatency.permission.CommandPermissionGate;
import com.yanchi.playerlatency.permission.PermissionService;
import com.yanchi.playerlatency.reflect.LatencyFieldAccess;
import com.yanchi.playerlatency.security.AuditLog;
import com.yanchi.playerlatency.security.WebSecurity;
import com.yanchi.playerlatency.web.HttpRequest;
import com.yanchi.playerlatency.web.HttpResponse;
import com.yanchi.playerlatency.web.LocalWebServer;
import com.yanchi.playerlatency.web.WebUi;
import io.netty.channel.Channel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final Map<UUID, TempDelay> tempDelays = new ConcurrentHashMap<>();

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
        PlayerProfile p = s.profile;
        if (p == null || !p.realActive()) {
            return RealDelay.ZERO;
        }
        return new RealDelay(p.delayMs, p.jitterMs);
    }

    /** 每 tick 调用：采样性能指标、清理过期临时延迟，并维持显示层 ping 覆盖 */
    public void tick() {
        metrics.onTick(sessions.size());
        if (!tempDelays.isEmpty()) {
            long now = System.currentTimeMillis();
            for (Map.Entry<UUID, TempDelay> e : tempDelays.entrySet()) {
                if (e.getValue().until <= now) {
                    tempDelays.remove(e.getKey(), e.getValue());
                }
            }
        }
        if (sessions.isEmpty()) {
            return;
        }
        for (PlayerSession s : sessions.values()) {
            PlayerProfile p = s.profile;
            if (s.pingField == null || p == null || !p.displayActive()) {
                continue;
            }
            int v = p.effectiveDisplayPing();
            if (s.pingField.set(s.playerHandle, v)) {
                s.displayOverridden = true;
            }
        }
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
