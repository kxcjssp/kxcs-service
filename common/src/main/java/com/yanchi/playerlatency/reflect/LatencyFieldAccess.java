package com.yanchi.playerlatency.reflect;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 通过候选字段名在玩家对象图中定位“服务端记录的延迟(int)”字段并读写。
 * 覆盖 1.20.x（字段在 ServerPlayer）与 1.21.x（字段在连接处理器）以及 26.x（官方名）。
 */
public final class LatencyFieldAccess {
    private static final Set<String> CANDIDATE_NAMES = Set.of(
            "latency",            // Mojmap / 1.21.x 起的官方命名 / 26.x
            "pingMilliseconds",   // Yarn named（1.20.x 开发环境）
            "field_13967",        // Fabric intermediary 1.20.x
            "field_45019",        // Fabric intermediary 1.21.x
            "f_8943_",            // Forge / NeoForge SRG 1.20.x
            "f_291042_"           // Forge / NeoForge SRG 1.21.x
    );
    private static final int MAX_DEPTH = 3;
    private static final Map<Class<?>, Optional<LatencyFieldAccess>> CACHE = new ConcurrentHashMap<>();

    private record Node(Class<?> type, Field[] path, int depth) {
    }

    private final Field[] ownerPath; // 空数组表示字段就在玩家对象自身
    private final Field field;

    private LatencyFieldAccess(Field[] ownerPath, Field field) {
        this.ownerPath = ownerPath;
        this.field = field;
    }

    public static LatencyFieldAccess forPlayer(Object player) {
        if (player == null) {
            return null;
        }
        return CACHE.computeIfAbsent(player.getClass(), rt -> Optional.ofNullable(resolve(rt))).orElse(null);
    }

    private static LatencyFieldAccess resolve(Class<?> rootType) {
        Set<Class<?>> seen = new HashSet<>();
        seen.add(rootType);
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(rootType, new Field[0], 0));
        int visited = 0;
        while (!queue.isEmpty()) {
            Node cur = queue.poll();
            if (++visited > 600) {
                break;
            }
            for (Class<?> c = cur.type; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    int mod = f.getModifiers();
                    if (Modifier.isStatic(mod) || f.isSynthetic()) {
                        continue;
                    }
                    Class<?> ft = f.getType();
                    if (ft == int.class && CANDIDATE_NAMES.contains(f.getName())) {
                        ObjectGraphLocator.makeAccessible(f);
                        return new LatencyFieldAccess(cur.path, f);
                    }
                    if (cur.depth + 1 < MAX_DEPTH && ObjectGraphLocator.isTraversable(ft) && seen.add(ft)) {
                        ObjectGraphLocator.makeAccessible(f);
                        Field[] next = new Field[cur.path.length + 1];
                        System.arraycopy(cur.path, 0, next, 0, cur.path.length);
                        next[cur.path.length] = f;
                        queue.add(new Node(ft, next, cur.depth + 1));
                    }
                }
            }
        }
        return null;
    }

    private Object ownerOf(Object root) {
        Object cur = root;
        for (Field f : ownerPath) {
            if (cur == null) {
                return null;
            }
            try {
                cur = f.get(cur);
            } catch (Exception e) {
                return null;
            }
        }
        return cur;
    }

    public boolean set(Object playerHandle, int value) {
        Object owner = ownerOf(playerHandle);
        if (owner == null) {
            return false;
        }
        try {
            field.setInt(owner, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public int get(Object playerHandle, int fallback) {
        Object owner = ownerOf(playerHandle);
        if (owner == null) {
            return fallback;
        }
        try {
            return field.getInt(owner);
        } catch (Throwable t) {
            return fallback;
        }
    }
}
