package com.yanchi.playerlatency.reflect;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 通过反射读取玩家所在维度 ID（如 minecraft:overworld），兼容 1.20 / 1.21 / 26.x 内部方法名差异。
 */
public final class DimensionAccess {
    private DimensionAccess() {
    }

    public static String dimensionId(Object playerHandle) {
        if (playerHandle == null) {
            return null;
        }
        try {
            Object level = invokeAny(playerHandle, "level", "getLevel", "serverLevel", "getServerLevel",
                    "getCommandSenderWorld", "getWorld");
            if (level == null) {
                level = fieldAny(playerHandle, "level", "world");
            }
            if (level == null) {
                return null;
            }
            Object dim = invokeAny(level, "dimension", "getDimension");
            if (dim == null) {
                return null;
            }
            return parseDimension(dim);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String parseDimension(Object dim) {
        String s = String.valueOf(dim);
        int slash = s.lastIndexOf("/ ");
        if (slash >= 0) {
            int end = s.indexOf(']', slash);
            return (end > slash ? s.substring(slash + 2, end) : s.substring(slash + 2)).trim();
        }
        int bracket = s.indexOf('[');
        if (bracket >= 0 && s.endsWith("]")) {
            String inner = s.substring(bracket + 1, s.length() - 1).trim();
            int comma = inner.indexOf(',');
            if (comma >= 0) {
                inner = inner.substring(comma + 1).trim();
            }
            return inner;
        }
        return s.trim();
    }

    private static Object invokeAny(Object target, String... names) {
        for (String n : names) {
            try {
                Method m = target.getClass().getMethod(n);
                m.setAccessible(true);
                Object r = m.invoke(target);
                if (r != null) {
                    return r;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Object fieldAny(Object target, String... names) {
        for (String n : names) {
            try {
                Field f = target.getClass().getDeclaredField(n);
                f.setAccessible(true);
                Object r = f.get(target);
                if (r != null) {
                    return r;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
