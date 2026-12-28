package com.yanchi.playerlatency.neoforge;

import com.yanchi.playerlatency.core.Platform;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.EnumSet;

public final class NeoForgePlatform implements Platform {
    private final MinecraftServer server;
    private final Path configDir;
    private final Logger logger;

    public NeoForgePlatform(MinecraftServer server, Path configDir, Logger logger) {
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
    public void refreshPingDisplay() {
        try {
            var list = server.getPlayerList();
            var packet = new ClientboundPlayerInfoUpdatePacket(
                    EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY),
                    list.getPlayers());
            list.broadcastAll(packet);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean isIntegratedServer() {
        return !server.isDedicatedServer();
    }

    @Override
    public Object gameRulesHandle() {
        return server.getGameRules();
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> executeServerCommand(String command) {
        java.util.concurrent.CompletableFuture<Boolean> future = new java.util.concurrent.CompletableFuture<>();
        try {
            server.execute(() -> {
                try {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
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
