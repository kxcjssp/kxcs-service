package com.yanchi.playerlatency.forge;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.yanchi.playerlatency.command.CommandHandler;
import com.yanchi.playerlatency.command.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * NeoForge 1.20.x 命令适配（编译环境为 SRG 成员名）。
 */
public final class PlayerLatencyForgeCommands {
    private PlayerLatencyForgeCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.m_82127_("plag")
                .executes(ctx -> run(ctx.getSource(), ""))
                .then(Commands.m_82129_("args", StringArgumentType.greedyString())
                        .executes(ctx -> run(ctx.getSource(), StringArgumentType.getString(ctx, "args")))));
    }

    private static int run(CommandSourceStack source, String raw) {
        CommandSource src = new CommandSource() {
            @Override
            public boolean hasPermission(int level) {
                return hasPermissionCompat(source, level);
            }

            @Override
            public UUID playerUuid() {
                try {
                    if (source.m_81373_() instanceof ServerPlayer sp) {
                        return sp.m_20148_();
                    }
                } catch (Throwable ignored) {
                }
                return null;
            }

            @Override
            public String playerName() {
                return source.m_81368_();
            }

            @Override
            public void reply(String message) {
                source.m_243053_(Component.m_237113_(message));
            }
        };
        return CommandHandler.execute(raw, src) ? 1 : 0;
    }

    /**
     * 1.20.x ~ 1.21.x 使用 hasPermission(int)；26.x 改为 PermissionSet/Permissions 体系，用反射兼容两套 API。
     */
    private static boolean hasPermissionCompat(CommandSourceStack source, int level) {
        try {
            Method m = source.getClass().getMethod("hasPermission", int.class);
            Object r = m.invoke(source, level);
            if (r instanceof Boolean b) {
                return b;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object perms = source.getClass().getMethod("permissions").invoke(source);
            if (perms == null) {
                return false;
            }
            String field;
            if (level <= 0) {
                return true;
            } else if (level == 1) {
                field = "COMMANDS_MODERATOR";
            } else if (level == 2) {
                field = "COMMANDS_GAMEMASTER";
            } else if (level == 3) {
                field = "COMMANDS_ADMIN";
            } else {
                field = "COMMANDS_OWNER";
            }
            Class<?> permType = Class.forName("net.minecraft.server.permissions.Permission");
            Class<?> permsClass = Class.forName("net.minecraft.server.permissions.Permissions");
            Object perm = permsClass.getField(field).get(null);
            Method has = perms.getClass().getMethod("hasPermission", permType);
            Object r = has.invoke(perms, perm);
            return r instanceof Boolean b && b;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
