package com.kxcjssp.kxcsservice.platform.neoforge.v26;

import com.kxcjssp.kxcsservice.core.Platform;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.UUID;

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

    /** 26.4.1 起 Commands 不再暴露 getDispatcher，改由命令注册事件回调直接缓存派发器。 */
    private static volatile Object capturedDispatcher;

    public static void captureDispatcher(Object dispatcher) {
        if (dispatcher != null) {
            capturedDispatcher = dispatcher;
        }
    }

    @Override
    public Object commandDispatcherHandle() {
        Object captured = capturedDispatcher;
        if (captured != null) {
            return captured;
        }
        try {
            Object cmds = server.getCommands();
            if (cmds == null) {
                return null;
            }
            Object d = invoke(cmds, "getDispatcher", "m_230956_");
            if (d != null) {
                return d;
            }
            for (java.lang.reflect.Method m : cmds.getClass().getMethods()) {
                if (m.getParameterCount() == 0 && m.getName().toLowerCase().contains("dispatcher")) {
                    try {
                        m.setAccessible(true);
                        Object r = m.invoke(cmds);
                        if (r != null) {
                            return r;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            for (java.lang.reflect.Field f : cmds.getClass().getDeclaredFields()) {
                if (f.getType().getName().endsWith("CommandDispatcher")) {
                    f.setAccessible(true);
                    return f.get(cmds);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public UUID permissionPlayerUuid(Object commandSource) {
        try {
            if (commandSource instanceof net.minecraft.commands.CommandSourceStack cs) {
                Object entity = cs.getEntity();
                if (entity instanceof net.minecraft.server.level.ServerPlayer sp) {
                    return sp.getUUID();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public void resendCommands(UUID uuid) {
        try {
            var player = server.getPlayerList().getPlayer(uuid);
            if (player != null) {
                server.getCommands().sendCommands(player);
            }
        } catch (Throwable ignored) {
        }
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
