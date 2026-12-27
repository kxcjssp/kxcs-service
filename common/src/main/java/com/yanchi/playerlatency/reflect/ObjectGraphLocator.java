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
 * 按“字段类型”而不是字段名在对象图里定位目标实例，避免依赖各版本/加载器的映射名。
 */
public final class ObjectGraphLocator {
    public static final class Path {
        private final Field[] steps;

        Path(Field[] steps) {
            this.steps = steps;
        }

        public Object resolve(Object root) {
            Object cur = root;
            for (Field f : steps) {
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
    }

    private record Node(Class<?> type, Path path, int depth) {
    }

    private final Class<?> targetType;
    private final int maxDepth;
    private final Map<Class<?>, Optional<Path>> cache = new ConcurrentHashMap<>();

    public ObjectGraphLocator(Class<?> targetType, int maxDepth) {
        this.targetType = targetType;
        this.maxDepth = Math.max(1, maxDepth);
    }

    public Object locate(Object root) {
        if (root == null) {
            return null;
        }
        if (targetType.isInstance(root)) {
            return root;
        }
        Path p = cache.computeIfAbsent(root.getClass(), this::search).orElse(null);
        if (p == null) {
            return null;
        }
        Object v = p.resolve(root);
        return targetType.isInstance(v) ? v : null;
    }

    private Optional<Path> search(Class<?> rootType) {
        Set<Class<?>> seen = new HashSet<>();
        seen.add(rootType);
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(rootType, new Path(new Field[0]), 0));
        int visitedClasses = 0;
        while (!queue.isEmpty()) {
            Node cur = queue.poll();
            if (++visitedClasses > 600 || cur.depth >= maxDepth) {
                continue;
            }
            for (Class<?> c = cur.type; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    int mod = f.getModifiers();
                    if (Modifier.isStatic(mod) || f.isSynthetic()) {
                        continue;
                    }
                    Class<?> ft = f.getType();
                    if (targetType.isAssignableFrom(ft)) {
                        makeAccessible(f);
                        return Optional.of(append(cur.path, f));
                    }
                    if (cur.depth + 1 < maxDepth && isTraversable(ft) && seen.add(ft)) {
                        makeAccessible(f);
                        queue.add(new Node(ft, append(cur.path, f), cur.depth + 1));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static Path append(Path p, Field f) {
        Field[] next = new Field[p.steps.length + 1];
        System.arraycopy(p.steps, 0, next, 0, p.steps.length);
        next[p.steps.length] = f;
        return new Path(next);
    }

    static void makeAccessible(Field f) {
        try {
            f.setAccessible(true);
        } catch (Throwable ignored) {
        }
    }

    public static boolean isTraversable(Class<?> t) {
        if (t.isPrimitive() || t.isArray() || t.isEnum() || t.isInterface()) {
            return false;
        }
        if (t == String.class || Number.class.isAssignableFrom(t) || t == Boolean.class || t == Character.class) {
            return false;
        }
        if (java.util.Collection.class.isAssignableFrom(t) || Map.class.isAssignableFrom(t)
                || java.util.Optional.class.isAssignableFrom(t)) {
            return false;
        }
        String n = t.getName();
        if (n.startsWith("java.") || n.startsWith("javax.") || n.startsWith("jdk.") || n.startsWith("sun.")
                || n.startsWith("com.sun.")) {
            return false;
        }
        if (n.startsWith("com.mojang.") || n.startsWith("org.slf4j.") || n.startsWith("io.netty.")
                || n.startsWith("it.unimi.") || n.startsWith("com.google.") || n.startsWith("org.apache.")
                || n.startsWith("net.fabricmc.") || n.startsWith("net.minecraftforge.")
                || n.startsWith("net.neoforged.") || n.startsWith("org.spongepowered.")) {
            return false;
        }
        return true;
    }
}
