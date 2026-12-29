package com.yanchi.playerlatency.forge;

import com.yanchi.playerlatency.core.Platform;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Collection;
import java.util.UUID;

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

    @Override
    public Object commandDispatcherHandle() {
        Object commands = invoke(server, "getCommands", "m_129892_");
        if (commands == null) {
            return null;
        }
        Object d = invoke(commands, "getDispatcher", "m_230956_");
        if (d != null) {
            return d;
        }
        try {
            for (Method m : commands.getClass().getMethods()) {
                if (m.getParameterCount() == 0 && m.getName().startsWith("m_")) {
                    Object r = null;
                    try {
                        m.setAccessible(true);
                        r = m.invoke(commands);
                    } catch (Throwable ignored) {
                    }
                    if (r != null && r.getClass().getName().endsWith("CommandDispatcher")) {
                        return r;
                    }
                }
            }
            for (Field f : commands.getClass().getDeclaredFields()) {
                if (f.getType().getName().endsWith("CommandDispatcher")) {
                    f.setAccessible(true);
                    return f.get(commands);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public UUID permissionPlayerUuid(Object commandSource) {
        try {
            if (!commandSource.getClass().getName().endsWith("CommandSourceStack")) {
                return null;
            }
            Object entity = invoke(commandSource, "getEntity", "m_81373_");
            if (entity == null || !entity.getClass().getName().endsWith("ServerPlayer")) {
                return null;
            }
            Object uuid = invoke(entity, "getUUID", "m_20148_");
            return uuid instanceof UUID u ? u : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void resendCommands(UUID uuid) {
        try {
            Object commands = invoke(server, "getCommands", "m_129892_");
            Object player = findOnlinePlayer(uuid);
            if (commands == null || player == null) {
                return;
            }
            for (Method m : commands.getClass().getMethods()) {
                if (m.getParameterCount() != 1) {
                    continue;
                }
                Class<?> pt = m.getParameterTypes()[0];
                if (!pt.isInstance(player)) {
                    continue;
                }
                String name = m.getName();
                if (name.equals("sendCommands") || name.equals("sendPlayerCommands")
                        || (m.getReturnType() == void.class && pt.getName().endsWith("ServerPlayer")
                        && !name.contains("perform"))) {
                    m.setAccessible(true);
                    m.invoke(commands, player);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private Object findOnlinePlayer(UUID uuid) {
        try {
            Object list = invoke(server, "getPlayerList", "m_129925_");
            if (list == null) {
                return null;
            }
            Object direct = invoke(list, "getPlayer", "m_112142_");
            if (direct == null) {
                try {
                    for (Method m : list.getClass().getMethods()) {
                        if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == UUID.class
                                && (m.getName().equals("getPlayer") || m.getName().startsWith("m_"))) {
                            m.setAccessible(true);
                            Object r = m.invoke(list, uuid);
                            if (r != null && r.getClass().getName().endsWith("ServerPlayer")) {
                                return r;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (direct != null) {
                return direct;
            }
            Object players = invoke(list, "getPlayers", "m_11314_");
            if (players instanceof Collection<?> col) {
                for (Object p : col) {
                    Object pu = invoke(p, "getUUID", "m_20148_");
                    if (uuid.equals(pu)) {
                        return p;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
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
