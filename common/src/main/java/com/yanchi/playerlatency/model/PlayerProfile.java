package com.yanchi.playerlatency.model;

/**
 * 单个玩家的延迟配置。默认关闭，避免误伤未配置的玩家。
 */
public final class PlayerProfile {
    public boolean enabled = false;
    public LatencyMode mode = LatencyMode.BOTH;
    /** 期望额外增加的往返延迟（毫秒），出站/入站各承担一半 */
    public int delayMs = 0;
    /** 随机抖动范围（毫秒），按包在 0..jitterMs 内随机叠加 */
    public int jitterMs = 0;
    /** 显示层强制 ping 值；null 表示使用 delayMs */
    public Integer displayPingMs = null;
    /** 最近一次已知玩家名，用于离线配置展示与按名查找 */
    public String name = "";

    public static PlayerProfile disabled() {
        return new PlayerProfile();
    }

    public boolean realActive() {
        return enabled && mode != null && mode.appliesReal() && (delayMs > 0 || jitterMs > 0);
    }

    public boolean displayActive() {
        return enabled && mode != null && mode.appliesDisplay();
    }

    public int effectiveDisplayPing() {
        Integer v = displayPingMs;
        if (v != null) {
            return Math.max(0, v);
        }
        return Math.max(0, delayMs);
    }

    public PlayerProfile copy() {
        PlayerProfile p = new PlayerProfile();
        p.enabled = enabled;
        p.mode = mode;
        p.delayMs = delayMs;
        p.jitterMs = jitterMs;
        p.displayPingMs = displayPingMs;
        p.name = name == null ? "" : name;
        return p;
    }
}
