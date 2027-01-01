package com.yanchi.playerlatency.ops;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 基于服务端主线程 tick 采样 TPS / MSPT / 内存占用，保留最近约 5 分钟采样供图表展示。
 */
public final class MetricsService {
    public record Sample(long time, double tps, double mspt, double usedMb, double maxMb, int online) {
    }

    private static final int MAX_SAMPLES = 300;
    private final Deque<Sample> samples = new ArrayDeque<>();
    private final long startedAt = System.currentTimeMillis();
    private volatile Sample latest;
    private long lastTickNanos;
    private long windowStartNanos;
    private int ticksInWindow;
    private long tickAccumNanos;

    public void onTick(int online) {
        long now = System.nanoTime();
        if (lastTickNanos != 0L) {
            tickAccumNanos += Math.max(0L, now - lastTickNanos);
        }
        lastTickNanos = now;
        if (windowStartNanos == 0L) {
            windowStartNanos = now;
            return;
        }
        ticksInWindow++;
        long elapsed = now - windowStartNanos;
        if (elapsed < 1_000_000_000L) {
            return;
        }
        double seconds = elapsed / 1_000_000_000.0;
        double tps = Math.max(0.0, Math.min(20.0, ticksInWindow / seconds));
        double mspt = (tickAccumNanos / 1_000_000.0) / Math.max(1, ticksInWindow);
        Runtime rt = Runtime.getRuntime();
        double used = (rt.totalMemory() - rt.freeMemory()) / 1048576.0;
        double max = rt.maxMemory() / 1048576.0;
        Sample s = new Sample(System.currentTimeMillis(), round(tps, 2), round(mspt, 2), round(used, 1), round(max, 1), online);
        synchronized (samples) {
            samples.addLast(s);
            while (samples.size() > MAX_SAMPLES) {
                samples.removeFirst();
            }
        }
        latest = s;
        windowStartNanos = now;
        ticksInWindow = 0;
        tickAccumNanos = 0L;
    }

    public List<Sample> samples() {
        synchronized (samples) {
            return new ArrayList<>(samples);
        }
    }

    public Sample latest() {
        return latest;
    }

    public long uptimeSeconds() {
        return (System.currentTimeMillis() - startedAt) / 1000L;
    }

    private static double round(double v, int digits) {
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }
}
