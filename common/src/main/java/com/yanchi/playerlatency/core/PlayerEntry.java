package com.yanchi.playerlatency.core;

import com.yanchi.playerlatency.model.PlayerProfile;

/**
 * 供命令与 Web UI 展示的玩家视图。
 */
public final class PlayerEntry {
    public final String uuid;
    public final String name;
    public final boolean online;
    public final PlayerProfile profile;

    public PlayerEntry(String uuid, String name, boolean online, PlayerProfile profile) {
        this.uuid = uuid;
        this.name = name == null ? "" : name;
        this.online = online;
        this.profile = profile;
    }
}
