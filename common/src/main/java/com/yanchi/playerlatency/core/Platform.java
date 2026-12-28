package com.yanchi.playerlatency.core;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CompletableFuture;

/**
 * 加载器侧需要提供的最小能力集合。
 */
public interface Platform {
    void executeOnServerThread(Runnable task);

    void info(String message);

    void warn(String message);

    Path configDir();

    /** 服务器监听端口；单机未开放局域网时返回 -1 */
    int serverPort();

    String serverVersion();

    /** 立即向客户端广播一次玩家延迟信息，让显示 ping 覆盖立刻生效（原版默认 30 秒才刷新一次） */
    default void refreshPingDisplay() {
    }

    /** 服务端日志文件 latest.log 的位置（默认位于 config 目录上一级的 logs 下） */
    default Path logFile() {
        Path cfg = configDir();
        Path gameDir = cfg == null ? null : cfg.getParent();
        return gameDir == null ? Paths.get("logs", "latest.log") : gameDir.resolve("logs").resolve("latest.log");
    }

    /** 是否单人集成的内置服务端 */
    default boolean isIntegratedServer() {
        return false;
    }

    /** 当前世界的游戏规则( GameRules )句柄；由各加载器平台直接返回，供通用反射层按版本解析 */
    default Object gameRulesHandle() {
        return null;
    }

    /** 在主线程执行一条服务端控制台命令 */
    default CompletableFuture<Boolean> executeServerCommand(String command) {
        CompletableFuture<Boolean> f = new CompletableFuture<>();
        f.completeExceptionally(new UnsupportedOperationException("当前平台不支持服务端命令执行"));
        return f;
    }
}
