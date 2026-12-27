package com.yanchi.playerlatency.model;

/**
 * 延迟工作模式：真实网络延迟注入 / 仅显示 ping 覆盖 / 两者同时。
 */
public enum LatencyMode {
    REAL,
    DISPLAY,
    BOTH;

    public boolean appliesReal() {
        return this == REAL || this == BOTH;
    }

    public boolean appliesDisplay() {
        return this == DISPLAY || this == BOTH;
    }

    public static LatencyMode parse(String raw, LatencyMode fallback) {
        if (raw == null) {
            return fallback;
        }
        for (LatencyMode m : values()) {
            if (m.name().equalsIgnoreCase(raw.trim())) {
                return m;
            }
        }
        return fallback;
    }
}
