package com.kxcjssp.kxcsservice.neoforge;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.kxcjssp.kxcsservice.command.CommandHandler;
import com.kxcjssp.kxcsservice.command.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Method;
import java.util.UUID;

public final class PlayerLatencyNeoForgeCommands {
    private PlayerLatencyNeoForgeCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        registerWith(dispatcher, resolveArgType());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> void registerWith(CommandDispatcher<CommandSourceStack> dispatcher, ArgumentType<T> argType) {
        dispatcher.register(Commands.literal("plag")
                .executes(ctx -> run(ctx.getSource(), ""))
                .then(Commands.argument("args", argType)
                        .executes(ctx -> run(ctx.getSource(), rawArgs(ctx)))));
    }

    /**
     * 26.4.1 起命令建议序列化要求参数类型实现 SerializableArgument（StringArgumentType 会触发 Invalid argument type: string()）；
     * 26.1.x 没有 MessageArgument#message()，1.20/1.21 没有 SerializableArgument，此时回退到 StringArgumentType.greedyString()。
     */
    private static ArgumentType<?> resolveArgType() {
        try {
            Class.forName("net.minecraft.commands.arguments.SerializableArgument");
            Class<?> ma = Class.forName("net.minecraft.commands.arguments.MessageArgument");
            java.lang.reflect.Method m = ma.getMethod("message");
            Object r = m.invoke(null);
            if (r instanceof ArgumentType<?> at) {
                return at;
            }
        } catch (Throwable ignored) {
        }
        return StringArgumentType.greedyString();
    }

    private static String rawArgs(CommandContext<CommandSourceStack> ctx) {
        try {
            Object v = ctx.getArgument("args", Object.class);
            if (v instanceof String s) {
                return s;
            }
            for (String mn : new String[]{"text", "getContents", "getString"}) {
                try {
                    Object r = v.getClass().getMethod(mn).invoke(v);
                    if (r instanceof String s) {
                        return s;
                    }
                } catch (Throwable ignored) {
                }
            }
            return String.valueOf(v);
        } catch (Throwable ignored) {
            return "";
        }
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
                    if (source.getEntity() instanceof ServerPlayer sp) {
                        return sp.getUUID();
                    }
                } catch (Throwable ignored) {
                }
                return null;
            }

            @Override
            public String playerName() {
                return source.getTextName();
            }

            @Override
            public void reply(String message) {
                source.sendSystemMessage(Component.literal(message));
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
