package com.yanchi.playerlatency.security;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Web 控制台登录保护：按来源地址限制连续失败次数，并维护会话空闲超时。
 */
public final class WebSecurity {
    private static final int MAX_FAILURES = 5;
    private static final long FAIL_WINDOW_MS = 10L * 60_000L;
    private static final long LOCK_MS = 60_000L;

    private static final class Attempt {
        int failures;
        long firstAt;
        long lockedUntil;
    }

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();
    private final AtomicLong lastActivity = new AtomicLong(0L);

    public long blockedSeconds(String ip) {
        String key = ip == null || ip.isBlank() ? "unknown" : ip;
        Attempt a = attempts.get(key);
        if (a == null) {
            return 0L;
        }
        long now = System.currentTimeMillis();
        synchronized (a) {
            if (a.lockedUntil > now) {
                return Math.max(1L, (a.lockedUntil - now + 999L) / 1000L);
            }
        }
        return 0L;
    }

    public void recordFailure(String ip) {
        String key = ip == null || ip.isBlank() ? "unknown" : ip;
        Attempt a = attempts.computeIfAbsent(key, k -> new Attempt());
        long now = System.currentTimeMillis();
        synchronized (a) {
            if (now - a.firstAt > FAIL_WINDOW_MS) {
                a.failures = 0;
                a.firstAt = now;
            }
            a.failures++;
            if (a.failures >= MAX_FAILURES) {
                a.lockedUntil = now + LOCK_MS;
                a.failures = 0;
                a.firstAt = now;
            }
        }
    }

    public void recordSuccess(String ip) {
        String key = ip == null || ip.isBlank() ? "unknown" : ip;
        Attempt a = attempts.get(key);
        if (a == null) {
            return;
        }
        synchronized (a) {
            a.failures = 0;
            a.firstAt = 0L;
            a.lockedUntil = 0L;
        }
    }

    /** 令牌有效时调用：空闲超时返回 true 并重置会话起点，以便下一次请求重新登录 */
    public boolean sessionExpired(int timeoutMinutes) {
        if (timeoutMinutes <= 0) {
            lastActivity.set(System.currentTimeMillis());
            return false;
        }
        long now = System.currentTimeMillis();
        long last = lastActivity.get();
        if (last == 0L) {
            lastActivity.compareAndSet(0L, now);
            return false;
        }
        if (now - last > timeoutMinutes * 60_000L) {
            lastActivity.set(now);
            return true;
        }
        return false;
    }

    public void touch() {
        lastActivity.set(System.currentTimeMillis());
    }

    public void resetSession() {
        lastActivity.set(System.currentTimeMillis());
    }
}
