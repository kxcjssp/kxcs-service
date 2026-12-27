package com.yanchi.playerlatency.netty;

import com.yanchi.playerlatency.reflect.ObjectGraphLocator;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelPipeline;

/**
 * Netty 管道访问工具：通过对象图定位玩家的 Channel，并把处理器挂到 packet_handler 之前。
 */
public final class NettyAccess {
    public static final String HANDLER_NAME = "plag_latency";

    private static final ObjectGraphLocator CHANNEL_LOCATOR = new ObjectGraphLocator(Channel.class, 3);

    private NettyAccess() {
    }

    public static Channel findChannel(Object playerHandle) {
        Object v = CHANNEL_LOCATOR.locate(playerHandle);
        return v instanceof Channel ? (Channel) v : null;
    }

    public static boolean installBeforePacketHandler(Channel channel, String name, ChannelHandler handler) {
        try {
            ChannelPipeline p = channel.pipeline();
            if (p.get(name) != null) {
                p.remove(name);
            }
            if (p.get("packet_handler") != null) {
                p.addBefore("packet_handler", name, handler);
            } else {
                p.addLast(name, handler);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void removeHandler(Channel channel, String name) {
        try {
            ChannelPipeline p = channel.pipeline();
            if (p.get(name) != null) {
                p.remove(name);
            }
        } catch (Throwable ignored) {
        }
    }
}
