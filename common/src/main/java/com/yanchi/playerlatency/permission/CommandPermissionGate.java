package com.yanchi.playerlatency.permission;

import com.yanchi.playerlatency.core.Platform;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 遍历 Brigadier 命令树并包装各命令节点的 requirement，使每个命令/子命令按玩家等级模板精确放行或拦截。
 * 仅依赖 Brigadier 公共结构与反射，不直接引用 Minecraft 版本类，便于三加载器跨版本复用。
 */
public final class CommandPermissionGate {
    private final Platform platform;
    private final PermissionService permissions;
    private final Object installLock = new Object();
    private final Set<Object> wrappedNodes = Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile Object dispatcher;
    private volatile List<CommandEntry> catalog = Collections.emptyList();
    private volatile int nodeCount = 0;
    private volatile boolean warnedInstall;

    public CommandPermissionGate(Platform platform, PermissionService permissions) {
        this.platform = platform;
        this.permissions = permissions;
    }

    public int nodeCount() {
        return nodeCount;
    }

    public List<CommandEntry> catalog() {
        return catalog;
    }

    public void refresh() {
        Object d = dispatcher;
        if (d == null) {
            d = platform.commandDispatcherHandle();
        }
        install(d);
    }

    public void install(Object dispatcher) {
        if (dispatcher == null) {
            warnOnce("未能获取服务端命令派发器，按命令权限管理暂不可用");
            return;
        }
        synchronized (installLock) {
            this.dispatcher = dispatcher;
            try {
                Object root = invokeNoArg(dispatcher, "getRoot");
                if (root == null) {
                    warnOnce("命令派发器缺少 getRoot，无法接管命令权限");
                    return;
                }
                List<CommandEntry> tree = new ArrayList<>();
                int[] count = new int[]{0};
                walkChildren(root, "", tree, count);
                catalog = Collections.unmodifiableList(tree);
                nodeCount = count[0];
                platform.info("命令权限节点已接管，共扫描 " + nodeCount + " 条命令/子命令");
            } catch (Throwable t) {
                warnOnce("扫描命令树失败: " + t);
            }
        }
    }

    private void walkChildren(Object parent, String parentPath, List<CommandEntry> out, int[] count) {
        Collection<?> children = childrenOf(parent);
        if (children == null) {
            return;
        }
        for (Object child : children) {
            if (!isLiteral(child)) {
                continue;
            }
            String name = nameOf(child);
            if (name == null || name.isEmpty()) {
                continue;
            }
            String path = parentPath.isEmpty() ? name : parentPath + "." + name;
            wrapNode(child, path);
            count[0]++;
            CommandEntry entry = new CommandEntry();
            entry.path = path;
            entry.name = name;
            walkChildren(child, path, entry.children, count);
            out.add(entry);
        }
    }

    private void wrapNode(Object node, String path) {
        if (!wrappedNodes.add(node)) {
            return;
        }
        try {
            Field field = requirementField(node.getClass());
            if (field == null) {
                warnOnce("未找到 Brigadier 命令节点的 requirement 字段，按命令权限管理不可用");
                return;
            }
            Object current = field.get(node);
            Predicate<Object> original;
            if (current instanceof RequirementWrapper wrapper) {
                original = wrapper.original;
            } else if (current instanceof Predicate<?> p) {
                @SuppressWarnings("unchecked")
                Predicate<Object> cast = (Predicate<Object>) p;
                original = cast;
            } else {
                original = s -> true;
            }
            field.set(node, new RequirementWrapper(this, path, original));
        } catch (Throwable t) {
            warnOnce("包装命令节点失败: " + t);
        }
    }

    private static Field requirementField(Class<?> nodeClass) {
        Class<?> c = nodeClass;
        while (c != null) {
            try {
                Field f = c.getDeclaredField("requirement");
                if (Predicate.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    return f;
                }
            } catch (NoSuchFieldException ignored) {
            }
            for (Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (Predicate.class.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        return f;
                    } catch (Throwable ignored) {
                    }
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Collection<?> childrenOf(Object node) {
        try {
            Method m = node.getClass().getMethod("getChildren");
            m.setAccessible(true);
            Object r = m.invoke(node);
            return r instanceof Collection<?> c ? c : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isLiteral(Object node) {
        return node != null && node.getClass().getName().contains("LiteralCommandNode");
    }

    private static String nameOf(Object node) {
        try {
            Object r = invokeNoArg(node, "getName");
            return r instanceof String s ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeNoArg(Object target, String name) throws Exception {
        Method m = target.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(target);
    }

    private void warnOnce(String message) {
        if (!warnedInstall) {
            warnedInstall = true;
            platform.warn(message);
        }
    }

    public static final class CommandEntry {
        public String path;
        public String name;
        public List<CommandEntry> children = new ArrayList<>();
    }

    private static final class RequirementWrapper implements Predicate<Object> {
        final CommandPermissionGate gate;
        final String path;
        final Predicate<Object> original;

        RequirementWrapper(CommandPermissionGate gate, String path, Predicate<Object> original) {
            this.gate = gate;
            this.path = path;
            this.original = original;
        }

        @Override
        public boolean test(Object source) {
            PermissionService ps = gate.permissions;
            if (!ps.isActive()) {
                return evalOriginal(source);
            }
            UUID uuid;
            try {
                uuid = gate.platform.permissionPlayerUuid(source);
            } catch (Throwable t) {
                uuid = null;
            }
            if (uuid == null) {
                return evalOriginal(source);
            }
            int decision = ps.decide(uuid, path);
            if (decision == PermissionService.ALLOW) {
                return true;
            }
            if (decision == PermissionService.DENY) {
                return false;
            }
            return evalOriginal(source);
        }

        private boolean evalOriginal(Object source) {
            try {
                return original == null || original.test(source);
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
