package com.yanchi.playerlatency.netty;

import com.yanchi.playerlatency.core.LatencyService;
import com.yanchi.playerlatency.web.HttpCodec;
import com.yanchi.playerlatency.web.HttpParser;
import com.yanchi.playerlatency.web.HttpRequest;
import com.yanchi.playerlatency.web.HttpResponse;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.util.ReferenceCountUtil;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 安装在服务端连接管道最前面的协议嗅探器：
 * 首字节符合 HTTP 方法前缀时，摘掉原版处理器并由本处理器响应网页/API；
 * 否则把缓存字节原样交给原版 Minecraft 协议，自己进入直通模式。
 * Minecraft 握手首字节是 VarInt 包长、第二字节必须是 0x00，因此不会与 "GET " 等前缀冲突。
 */
public final class HttpRouterHandler extends ChannelInboundHandlerAdapter {
    public static final String NAME = "plag_http_router";
    private static final String[] HTTP_PREFIXES = {
            "GET ", "POST ", "HEAD ", "PUT ", "DELETE ", "OPTIONS ", "PATCH ", "TRACE ", "CONNECT "
    };

    private enum Mode {
        UNDECIDED, PASSTHROUGH, HTTP
    }

    private Mode mode = Mode.UNDECIDED;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream(256);
    private boolean responded;
    private boolean httpHeadersReady;
    private int expectedHttpTotal = -1;

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        try {
            if (mode == Mode.PASSTHROUGH) {
                ctx.fireChannelRead(msg);
                return;
            }
            if (responded) {
                ReferenceCountUtil.release(msg);
                return;
            }
            if (!(msg instanceof ByteBuf buf)) {
                // 非字节流（例如集成服务端本地通道直接传递 Packet 对象）：进入直通模式，绝不能断开连接
                mode = Mode.PASSTHROUGH;
                if (pending.size() > 0) {
                    byte[] buffered = pending.toByteArray();
                    pending.reset();
                    ctx.fireChannelRead(Unpooled.wrappedBuffer(buffered));
                }
                ctx.fireChannelRead(msg);
                return;
            }
            try {
                byte[] tmp = new byte[buf.readableBytes()];
                buf.readBytes(tmp);
                pending.write(tmp);
            } finally {
                ReferenceCountUtil.release(buf);
            }

            if (mode == Mode.UNDECIDED) {
                byte[] data = pending.toByteArray();
                int decision = decide(data);
                if (decision == 0) {
                    return; // 等待更多字节
                }
                if (decision < 0) {
                    mode = Mode.PASSTHROUGH;
                    pending.reset();
                    ctx.fireChannelRead(Unpooled.wrappedBuffer(data));
                    return;
                }
                mode = Mode.HTTP;
                responded = false;
                detachVanillaHandlers(ctx);
                // 摘掉原版 ReadTimeoutHandler 后补一个精简的空闲关闭，避免连接悬挂
                ctx.executor().schedule(() -> {
                    if (!responded) {
                        ctx.close();
                    }
                }, 60, TimeUnit.SECONDS);
            }
            if (mode == Mode.HTTP && pending.size() > HttpParser.MAX_HEADER + 4 + HttpParser.MAX_BODY) {
                send(ctx, HttpCodec.buildResponse(HttpResponse.json(413, HttpCodec.errorJson("请求体过大"))));
                return;
            }
            processHttp(ctx);
        } catch (Throwable t) {
            ctx.close();
        }
    }

    @Override
    public void channelReadComplete(ChannelHandlerContext ctx) {
        if (mode == Mode.PASSTHROUGH) {
            ctx.fireChannelReadComplete();
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        ctx.close();
    }

    /**
     * @return 1 = 命中 HTTP；-1 = 非 HTTP 放行；0 = 还需更多字节
     */
    private static int decide(byte[] data) {
        if (data.length == 0) {
            return 0;
        }
        int c0 = data[0] & 0xFF;
        boolean startPossible = false;
        for (String p : HTTP_PREFIXES) {
            if (p.charAt(0) == c0) {
                startPossible = true;
                break;
            }
        }
        if (!startPossible) {
            return -1;
        }
        boolean compatible = false;
        for (String p : HTTP_PREFIXES) {
            int n = Math.min(p.length(), data.length);
            boolean same = true;
            for (int i = 0; i < n; i++) {
                if ((data[i] & 0xFF) != p.charAt(i)) {
                    same = false;
                    break;
                }
            }
            if (!same) {
                continue;
            }
            if (data.length >= p.length()) {
                return 1;
            }
            compatible = true;
        }
        if (!compatible) {
            return -1;
        }
        return data.length >= 8 ? -1 : 0;
    }

    private void detachVanillaHandlers(ChannelHandlerContext ctx) {
        ChannelPipeline p = ctx.pipeline();
        List<String> names = new ArrayList<>(p.names());
        for (String n : names) {
            if (NAME.equals(n)) {
                continue;
            }
            try {
                p.remove(n);
            } catch (Throwable ignored) {
            }
        }
    }

    private void processHttp(ChannelHandlerContext ctx) {
        if (!httpHeadersReady) {
            byte[] headerData = pending.toByteArray();
            int headerEnd = indexOfHeaderEnd(headerData);
            if (headerEnd < 0) {
                if (headerData.length > HttpParser.MAX_HEADER) {
                    send(ctx, HttpCodec.buildResponse(HttpResponse.json(431, HttpCodec.errorJson("请求头过大"))));
                }
                return;
            }
            if (headerEnd > HttpParser.MAX_HEADER) {
                send(ctx, HttpCodec.buildResponse(HttpResponse.json(431, HttpCodec.errorJson("请求头过大"))));
                return;
            }
            String head = new String(headerData, 0, headerEnd, java.nio.charset.StandardCharsets.ISO_8859_1);
            long contentLength = 0L;
            boolean badLength = false;
            for (String line : head.split("\\r\\n")) {
                int c = line.indexOf(':');
                if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("content-length")) {
                    try {
                        contentLength = Long.parseLong(line.substring(c + 1).trim());
                        if (contentLength < 0) {
                            badLength = true;
                        }
                    } catch (NumberFormatException e) {
                        badLength = true;
                    }
                }
            }
            if (badLength || contentLength > HttpParser.MAX_BODY) {
                HttpParser.ParseResult bad = HttpParser.parse(headerData);
                if (bad.errorStatus() > 0) {
                    send(ctx, HttpCodec.buildResponse(HttpResponse.json(bad.errorStatus(), HttpCodec.errorJson(bad.errorMessage()))));
                } else {
                    send(ctx, HttpCodec.buildResponse(HttpResponse.json(413, HttpCodec.errorJson("请求体过大"))));
                }
                return;
            }
            expectedHttpTotal = headerEnd + 4 + (int) contentLength;
            httpHeadersReady = true;
            if (pending.size() < expectedHttpTotal) {
                return;
            }
        }
        HttpParser.ParseResult pr = HttpParser.parse(pending.toByteArray());
        if (pr.incomplete()) {
            return;
        }
        if (pr.errorStatus() > 0) {
            send(ctx, HttpCodec.buildResponse(HttpResponse.json(pr.errorStatus(), HttpCodec.errorJson(pr.errorMessage()))));
            return;
        }
        HttpRequest req = pr.request().withRemoteAddress(remoteHost(ctx));
        LatencyService svc = LatencyService.peek();
        HttpResponse resp;
        try {
            if (svc == null || !svc.isWebEnabled()) {
                resp = HttpResponse.json(503, HttpCodec.errorJson("Web 控制台未启用"));
            } else {
                resp = svc.handleWeb(req);
            }
        } catch (Throwable t) {
            resp = HttpResponse.json(500, HttpCodec.errorJson("服务器内部错误: " + t.getClass().getSimpleName()));
        }
        send(ctx, HttpCodec.buildResponse(resp));
    }

    private static int indexOfHeaderEnd(byte[] data) {
        for (int i = 0; i + 3 < data.length; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    private static String remoteHost(ChannelHandlerContext ctx) {
        SocketAddress a = ctx.channel().remoteAddress();
        if (a instanceof InetSocketAddress isa && isa.getAddress() != null) {
            return isa.getAddress().getHostAddress();
        }
        return a == null ? null : a.toString();
    }

    private void send(ChannelHandlerContext ctx, byte[] response) {
        if (responded) {
            return;
        }
        responded = true;
        ctx.writeAndFlush(Unpooled.wrappedBuffer(response)).addListener(ChannelFutureListener.CLOSE);
    }
}
