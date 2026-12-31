package com.yanchi.playerlatency.config;

import com.yanchi.playerlatency.model.LatencyMode;
import com.yanchi.playerlatency.model.PlayerProfile;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 磁盘配置文件 player-latency.json 的结构。
 */
public final class LatencyConfig {
    public int configVersion = 1;
    public boolean enabled = true;
    public LatencyMode defaultMode = LatencyMode.BOTH;
    public int maxDelayMs = 5000;
    public int maxJitterMs = 2000;
    public int maxDisplayPingMs = 99999;
    public boolean webEnabled = true;
    public String webToken = "";
    /** 网页服务端终端：测试版本默认开启 */
    public boolean consoleEnabled = true;
    public String consoleToken = "";
    /** 终端是否允许非本机地址访问；默认仅本机回环 */
    public boolean consoleAllowRemote = false;
    /** 实验性功能开关：开启后允许在模组管理页编辑 config/ 下的模组配置文件（方案 C） */
    public boolean experimentalFeatures = false;
    /** key 为玩家 UUID 字符串 */
    public Map<String, PlayerProfile> profiles = new LinkedHashMap<>();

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
        c.consoleToken = consoleToken;
        c.consoleAllowRemote = consoleAllowRemote;
        c.experimentalFeatures = experimentalFeatures;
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
        if (consoleToken == null) {
            consoleToken = "";
        }
        if (profiles == null) {
            profiles = new LinkedHashMap<>();
        }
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
