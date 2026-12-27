package com.yanchi.playerlatency.core;

import java.nio.file.Path;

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
}
