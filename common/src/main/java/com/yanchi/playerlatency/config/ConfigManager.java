package com.yanchi.playerlatency.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yanchi.playerlatency.model.PlayerProfile;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * player-latency.json 的读写与内存缓存。所有公开方法同步，允许 Web 线程与主线程并发访问。
 */
public final class ConfigManager {
    private final Path file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private LatencyConfig config = new LatencyConfig();

    public ConfigManager(Path configDir) {
        this.file = configDir.resolve("player-latency.json");
        load();
    }

    public Path file() {
        return file;
    }

    public synchronized void load() {
        boolean existed = Files.exists(file);
        LatencyConfig loaded = null;
        if (existed) {
            try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                loaded = gson.fromJson(r, LatencyConfig.class);
            } catch (Exception e) {
                System.err.println("[KXC's service] 读取配置失败（将使用默认配置）: " + e);
            }
        }
        config = loaded == null ? new LatencyConfig() : loaded;
        config.normalize();
        boolean dirty = !existed;
        if (config.webToken == null || config.webToken.isBlank()) {
            config.webToken = randomToken();
            dirty = true;
        }
        if (existed && !dirty) {
            try {
                if (Files.readString(file, StandardCharsets.UTF_8).contains("\"consoleToken\"")) {
                    dirty = true;
                }
            } catch (Exception ignored) {
            }
        }
        if (dirty) {
            save();
        }
    }

    public synchronized void save() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                gson.toJson(config, w);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            System.err.println("[KXC's service] 保存配置失败: " + e);
        }
    }

    public synchronized LatencyConfig snapshot() {
        return config.copy();
    }

    public synchronized boolean isGloballyEnabled() {
        return config.enabled;
    }

    public synchronized boolean isWebEnabled() {
        return config.webEnabled;
    }

    public synchronized String token() {
        return config.webToken == null ? "" : config.webToken;
    }

    public synchronized boolean isConsoleEnabled() {
        return config.consoleEnabled;
    }

    public synchronized boolean isConsoleAllowRemote() {
        return config.consoleAllowRemote;
    }

    public synchronized boolean isExperimentalEnabled() {
        return config.experimentalFeatures;
    }

    /** 用设置页提交后的配置覆盖当前配置并落盘（保留令牌等未在页面展示的字段） */
    public synchronized void applySettings(LatencyConfig updated) {
        if (updated == null) {
            return;
        }
        LatencyConfig next = updated.copy();
        next.normalize();
        config = next;
        save();
    }

    public synchronized PlayerProfile getProfileCopy(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        PlayerProfile p = config.profiles.get(uuid.toString());
        return p == null ? null : p.copy();
    }

    public synchronized void putProfile(UUID uuid, PlayerProfile profile) {
        if (uuid == null || profile == null) {
            return;
        }
        PlayerProfile copy = profile.copy();
        copy.delayMs = Math.max(0, Math.min(copy.delayMs, config.maxDelayMs));
        copy.jitterMs = Math.max(0, Math.min(copy.jitterMs, config.maxJitterMs));
        if (copy.displayPingMs != null) {
            copy.displayPingMs = Math.max(0, Math.min(copy.displayPingMs, config.maxDisplayPingMs));
        }
        config.profiles.put(uuid.toString(), copy);
        save();
    }

    public synchronized boolean removeProfile(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        boolean removed = config.profiles.remove(uuid.toString()) != null;
        if (removed) {
            save();
        }
        return removed;
    }

    public synchronized List<Map.Entry<String, PlayerProfile>> allProfiles() {
        List<Map.Entry<String, PlayerProfile>> list = new ArrayList<>();
        for (Map.Entry<String, PlayerProfile> e : config.profiles.entrySet()) {
            list.add(Map.entry(e.getKey(), e.getValue().copy()));
        }
        return list;
    }

    /** 在当前配置上做局部修改并落盘（自动 normalize） */
    public synchronized void update(java.util.function.Consumer<LatencyConfig> mutator) {
        if (mutator == null) {
            return;
        }
        mutator.accept(config);
        config.normalize();
        save();
    }

    public synchronized java.util.List<LatencyConfig.ScheduleRule> schedules() {
        java.util.List<LatencyConfig.ScheduleRule> out = new ArrayList<>();
        if (config.schedules != null) {
            for (LatencyConfig.ScheduleRule r : config.schedules) {
                if (r != null) {
                    out.add(r.copy());
                }
            }
        }
        return out;
    }

    public synchronized int sessionTimeoutMinutes() {
        return config.sessionTimeoutMinutes;
    }

    public synchronized void setToken(String token) {
        config.webToken = token == null ? "" : token;
        save();
    }

    public static String generateToken() {
        return randomToken();
    }

    private static String randomToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
