package com.yanchi.playerlatency.netty;

import com.yanchi.playerlatency.core.RealDelay;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.ReferenceCountUtil;
import io.netty.util.concurrent.ScheduledFuture;

import java.nio.channels.ClosedChannelException;
import java.util.ArrayDeque;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 每玩家一份的真实延迟注入处理器。
 * 入站与出站分别维护 FIFO 延迟队列，按 due 时间在事件循环上放行，保证同方向包序不变。
 * 延迟按一次往返拆分：出站承担一半、入站承担一半，因此 ping 增加量约等于 delayMs。
 */
public final class LatencyChannelHandler extends ChannelDuplexHandler {
    private static final class Pending {
        final Object msg;
        final ChannelPromise promise; // 仅出站使用
        final long dueNanos;

        Pending(Object msg, ChannelPromise promise, long dueNanos) {
            this.msg = msg;
            this.promise = promise;
            this.dueNanos = dueNanos;
        }
    }

    private final Supplier<RealDelay> settings;
    private final ArrayDeque<Pending> inbound = new ArrayDeque<>();
    private final ArrayDeque<Pending> outbound = new ArrayDeque<>();
    private long lastInboundDue;
    private long lastOutboundDue;
    private ScheduledFuture<?> inboundTask;
    private ScheduledFuture<?> outboundTask;
    private boolean closed;

    public LatencyChannelHandler(Supplier<RealDelay> settings) {
        this.settings = settings;
    }

    private static long outboundAddNanos(RealDelay d) {
        int base = d.delayMs() / 2;
        int jit = d.jitterMs() / 2;
        int r = jit > 0 ? ThreadLocalRandom.current().nextInt(jit + 1) : 0;
        return (long) (base + r) * 1_000_000L;
    }

    private static long inboundAddNanos(RealDelay d) {
        int base = d.delayMs() - d.delayMs() / 2;
        int jitAll = d.jitterMs();
        int jit = jitAll - jitAll / 2;
        int r = jit > 0 ? ThreadLocalRandom.current().nextInt(jit + 1) : 0;
        return (long) (base + r) * 1_000_000L;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (closed) {
            ReferenceCountUtil.release(msg);
            return;
        }
        RealDelay d = settings.get();
        if (d == null || !d.active()) {
            ctx.fireChannelRead(msg);
            return;
        }
        long now = System.nanoTime();
        // 固定基础延迟 + 随机抖动；仅在抖动导致乱序时钳制到上一包的放行时间，避免成批数据包延迟累加
        long due = now + inboundAddNanos(d);
        if (due < lastInboundDue) {
            due = lastInboundDue;
        }
        lastInboundDue = due;
        inbound.addLast(new Pending(msg, null, due));
        scheduleInbound(ctx);
    }

    private void scheduleInbound(ChannelHandlerContext ctx) {
        if (closed || inboundTask != null || inbound.isEmpty()) {
            return;
        }
        long wait = inbound.peekFirst().dueNanos - System.nanoTime();
        if (wait < 0) {
            wait = 0;
        }
        inboundTask = ctx.executor().schedule(() -> {
            inboundTask = null;
            drainInbound(ctx);
        }, wait, TimeUnit.NANOSECONDS);
    }

    private void drainInbound(ChannelHandlerContext ctx) {
        if (closed) {
            return;
        }
        long now = System.nanoTime();
        boolean fired = false;
        while (!inbound.isEmpty() && inbound.peekFirst().dueNanos <= now) {
            Pending p = inbound.pollFirst();
            ctx.fireChannelRead(p.msg);
            fired = true;
        }
        if (fired) {
            ctx.fireChannelReadComplete();
        }
        scheduleInbound(ctx);
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        if (closed) {
            ctx.write(msg, promise);
            return;
        }
        RealDelay d = settings.get();
        if (d == null || !d.active()) {
            ctx.write(msg, promise);
            return;
        }
        long now = System.nanoTime();
        // 固定基础延迟 + 随机抖动；仅在抖动导致乱序时钳制到上一包的放行时间，避免成批数据包延迟累加
        long due = now + outboundAddNanos(d);
        if (due < lastOutboundDue) {
            due = lastOutboundDue;
        }
        lastOutboundDue = due;
        outbound.addLast(new Pending(msg, promise, due));
        scheduleOutbound(ctx);
    }

    private void scheduleOutbound(ChannelHandlerContext ctx) {
        if (closed || outboundTask != null || outbound.isEmpty()) {
            return;
        }
        long wait = outbound.peekFirst().dueNanos - System.nanoTime();
        if (wait < 0) {
            wait = 0;
        }
        outboundTask = ctx.executor().schedule(() -> {
            outboundTask = null;
            drainOutbound(ctx);
        }, wait, TimeUnit.NANOSECONDS);
    }

    private void drainOutbound(ChannelHandlerContext ctx) {
        if (closed) {
            return;
        }
        long now = System.nanoTime();
        boolean wrote = false;
        while (!outbound.isEmpty() && outbound.peekFirst().dueNanos <= now) {
            Pending p = outbound.pollFirst();
            if (p.promise != null) {
                ctx.write(p.msg, p.promise);
            } else {
                ctx.write(p.msg);
            }
            wrote = true;
        }
        if (wrote) {
            ctx.flush();
        }
        scheduleOutbound(ctx);
    }

    private void cleanup() {
        if (closed) {
            return;
        }
        closed = true;
        if (inboundTask != null) {
            inboundTask.cancel(false);
            inboundTask = null;
        }
        if (outboundTask != null) {
            outboundTask.cancel(false);
            outboundTask = null;
        }
        Pending p;
        while ((p = inbound.pollFirst()) != null) {
            ReferenceCountUtil.release(p.msg);
        }
        while ((p = outbound.pollFirst()) != null) {
            if (p.promise != null && !p.promise.isDone()) {
                p.promise.tryFailure(new ClosedChannelException());
            }
            ReferenceCountUtil.release(p.msg);
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        cleanup();
        super.channelInactive(ctx);
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
        cleanup();
        super.handlerRemoved(ctx);
    }
}
