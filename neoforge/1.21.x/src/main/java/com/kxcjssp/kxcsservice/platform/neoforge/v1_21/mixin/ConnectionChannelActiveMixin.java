package com.kxcjssp.kxcsservice.platform.neoforge.v1_21.mixin;

import com.kxcjssp.kxcsservice.netty.HttpRouterHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.socket.SocketChannel;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在连接激活时把 HTTP 协议嗅探器放到管道最前面，实现“与游戏同端口”的 Web 控制台。
 * 仅对 TCP 套接字连接（专用服 / LAN 监听 / 客户端远程连接）生效；
 * 单机集成服务端使用本地内存通道且直接传递 Packet 对象而不是字节流，必须跳过，否则会破坏连接。
 */
@Mixin(Connection.class)
public abstract class ConnectionChannelActiveMixin {
    @Inject(method = "channelActive", at = @At("HEAD"), require = 0)
    private void playerlatency$installHttpRouter(ChannelHandlerContext ctx, CallbackInfo ci) {
        try {
            if (!(ctx.channel() instanceof SocketChannel)) {
                return;
            }
            ChannelPipeline p = ctx.pipeline();
            if (p.get(HttpRouterHandler.NAME) == null) {
                p.addFirst(HttpRouterHandler.NAME, new HttpRouterHandler());
            }
        } catch (Throwable ignored) {
        }
    }
}
