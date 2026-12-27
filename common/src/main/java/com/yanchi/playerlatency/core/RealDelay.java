package com.yanchi.playerlatency.core;

/**
 * 真实延迟注入参数（单次往返合计）。
 */
public record RealDelay(int delayMs, int jitterMs) {
    public static final RealDelay ZERO = new RealDelay(0, 0);

    public boolean active() {
        return delayMs > 0 || jitterMs > 0;
    }
}
