package com.yanchi.playerlatency.core;

import com.yanchi.playerlatency.model.PlayerProfile;
import com.yanchi.playerlatency.netty.LatencyChannelHandler;
import com.yanchi.playerlatency.reflect.LatencyFieldAccess;
import io.netty.channel.Channel;

import java.util.UUID;

/**
 * 一名在线玩家的运行时状态。
 */
final class PlayerSession {
    final UUID uuid;
    final String name;
    final Object playerHandle;
    final Channel channel;
    final LatencyChannelHandler handler;
    final LatencyFieldAccess pingField;
    volatile PlayerProfile profile = PlayerProfile.disabled();
    volatile boolean displayOverridden;

    PlayerSession(UUID uuid, String name, Object playerHandle, Channel channel,
                  LatencyChannelHandler handler, LatencyFieldAccess pingField) {
        this.uuid = uuid;
        this.name = name;
        this.playerHandle = playerHandle;
        this.channel = channel;
        this.handler = handler;
        this.pingField = pingField;
    }
}
