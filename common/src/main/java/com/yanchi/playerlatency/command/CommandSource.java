package com.yanchi.playerlatency.command;

import java.util.UUID;

/**
 * 命令执行者抽象，屏蔽各加载器命令源差异。
 */
public interface CommandSource {
    boolean hasPermission(int level);

    /** 控制台或非玩家执行者返回 null */
    UUID playerUuid();

    String playerName();

    void reply(String message);
}
