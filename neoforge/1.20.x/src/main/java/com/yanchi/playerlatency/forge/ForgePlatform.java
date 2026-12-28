package com.yanchi.playerlatency.forge;

import com.yanchi.playerlatency.core.Platform;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.nio.file.Path;

public final class ForgePlatform implements Platform {
    private final MinecraftServer server;
    private final Path configDir;
    private final Logger logger;

    public ForgePlatform(MinecraftServer server, Path configDir, Logger logger) {
        this.server = server;
        this.configDir = configDir;
        this.logger = logger;
    }

    @Override
    public void executeOnServerThread(Runnable task) {
        server.execute(task);
    }

    @Override
    public void info(String message) {
        logger.info(message);
    }

    @Override
    public void warn(String message) {
        logger.warn(message);
    }

    @Override
    public Path configDir() {
        return configDir;
    }

    @Override
    public int serverPort() {
        Object v = invoke(server, "getPort", "getServerPort");
        return v instanceof Number n ? n.intValue() : -1;
    }

    @Override
    public String serverVersion() {
        Object v = invoke(server, "getServerVersion", "getVersion", "getMinecraftVersion");
        return v instanceof String s ? s : "unknown";
    }

    @Override
    public boolean isIntegratedServer() {
        Object dedicated = invoke(server, "isDedicatedServer", "m_129918_");
        return dedicated instanceof Boolean b && !b;
    }

    @Override
    public Object gameRulesHandle() {
        return invoke(server, "getGameRules", "m_129900_");
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> executeServerCommand(String command) {
        java.util.concurrent.CompletableFuture<Boolean> future = new java.util.concurrent.CompletableFuture<>();
        try {
            server.execute(() -> {
                try {
                    // NeoForge 1.20.1 旧版运行在 SRG 名称上，用反射兼容官方名与 SRG 名
                    Object commands = invoke(server, "getCommands", "m_129892_");
                    Object source = invoke(server, "createCommandSourceStack", "m_129893_");
                    if (commands == null || source == null) {
                        throw new IllegalStateException("无法定位服务端命令派发器");
                    }
                    Method perform = null;
                    for (Method m : commands.getClass().getMethods()) {
                        if ((m.getName().equals("performPrefixedCommand") || m.getName().equals("m_230957_"))
                                && m.getParameterCount() == 2) {
                            perform = m;
                            break;
                        }
                    }
                    if (perform == null) {
                        throw new IllegalStateException("无法定位 performPrefixedCommand 方法");
                    }
                    perform.setAccessible(true);
                    perform.invoke(commands, source, command);
                    future.complete(Boolean.TRUE);
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (Throwable t) {
            future.completeExceptionally(t);
        }
        return future;
    }

    private static Object invoke(Object target, String... names) {
        for (String n : names) {
            try {
                Method m = target.getClass().getMethod(n);
                m.setAccessible(true);
                return m.invoke(target);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
