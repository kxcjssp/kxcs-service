package com.kxcjssp.kxcsservice.platform;

/**
 * 通用入口调度（纯 JDK 反射，不直接引用任何 Minecraft / 加载器类型）：
 * 探测当前 Minecraft 版本线，再反射调用对应加载器、对应版本线的 Adapter.init()。
 * 同时供薄入口与 MixinVersionPlugin 使用。
 */
public final class EntrySupport {
    private EntrySupport() {
    }

    private static String cachedVersion;
    private static String cachedLine;

    public static String currentLoader() {
        ClassLoader cl = EntrySupport.class.getClassLoader();
        if (classPresent(cl, "net.fabricmc.loader.api.FabricLoader")) {
            return "fabric";
        }
        if (classPresent(cl, "net.neoforged.fml.common.Mod")) {
            return "neoforge";
        }
        return "forge";
    }

    public static synchronized String detectMcVersion() {
        if (cachedVersion != null) {
            return cachedVersion;
        }
        String v = null;
        for (String key : new String[]{"fml.mcVersion", "neoforge.mcVersion", "minecraft.version", "mc.version"}) {
            try {
                String p = System.getProperty(key);
                if (isMcVersion(p)) {
                    v = p.trim();
                    break;
                }
            } catch (Throwable ignored) {
            }
        }
        if (v == null) {
            v = detectFabric();
        }
        if (v == null) {
            v = detectForgeLike("net.minecraftforge.fml.ModList");
        }
        if (v == null) {
            v = detectForgeLike("net.neoforged.fml.ModList");
        }
        if (v == null) {
            v = detectByClassMarkers();
        }
        cachedVersion = v == null ? "" : v;
        return cachedVersion;
    }

    public static synchronized String versionLine() {
        if (cachedLine != null) {
            return cachedLine;
        }
        String v = detectMcVersion();
        String line = "";
        if (v.startsWith("1.20")) {
            line = "v1_20";
        } else if (v.startsWith("1.21")) {
            line = "v1_21";
        } else if (v.startsWith("26.") || v.equals("26")) {
            line = "v26";
        }
        cachedLine = line;
        return line;
    }

    /** 按加载器与版本线反射调用 platform.<loader>.<line>.Adapter.init() */
    public static void dispatch(String loader) {
        String line = versionLine();
        if (line.isEmpty()) {
            System.err.println("[KXC's service] 无法识别 Minecraft 版本（" + detectMcVersion() + "），跳过初始化");
            return;
        }
        String cls = "com.kxcjssp.kxcsservice.platform." + loader + "." + line + ".Adapter";
        try {
            Class.forName(cls).getMethod("init").invoke(null);
        } catch (Throwable t) {
            System.err.println("[KXC's service] 加载适配器失败: " + cls);
            t.printStackTrace();
        }
    }

    /** 仅检查类资源是否存在，不加载/定义类（避免在 Mixin 配置阶段过早加载被注入目标类） */
    public static boolean classPresent(ClassLoader cl, String name) {
        try {
            ClassLoader c = cl == null ? EntrySupport.class.getClassLoader() : cl;
            return c != null && c.getResource(name.replace('.', '/') + ".class") != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isMcVersion(String s) {
        return s != null && s.trim().matches("(1\\.20|1\\.21|26)(\\..*)?");
    }

    private static String detectFabric() {
        try {
            ClassLoader cl = EntrySupport.class.getClassLoader();
            Class<?> loaderApi = Class.forName("net.fabricmc.loader.api.FabricLoader", false, cl);
            Object loader = loaderApi.getMethod("getInstance").invoke(null);
            Object opt = loaderApi.getMethod("getModContainer", String.class).invoke(loader, "minecraft");
            Object container = unwrapOptional(opt);
            if (container == null) {
                return null;
            }
            Class<?> mcApi = Class.forName("net.fabricmc.loader.api.ModContainer", false, cl);
            Object metadata = mcApi.getMethod("getMetadata").invoke(container);
            Class<?> mdApi = Class.forName("net.fabricmc.loader.api.metadata.ModMetadata", false, cl);
            Object version = mdApi.getMethod("getVersion").invoke(metadata);
            Class<?> verApi = Class.forName("net.fabricmc.loader.api.Version", false, cl);
            Object friendly = verApi.getMethod("getFriendlyString").invoke(version);
            String s = versionString(friendly);
            return isMcVersion(s) ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String detectForgeLike(String modListClass) {
        try {
            ClassLoader cl = EntrySupport.class.getClassLoader();
            Class<?> cls = Class.forName(modListClass, false, cl);
            Object list = cls.getMethod("get").invoke(null);
            if (list == null) {
                return null;
            }
            Object opt;
            try {
                opt = list.getClass().getMethod("getModContainerById", String.class).invoke(list, "minecraft");
            } catch (NoSuchMethodException e) {
                opt = list.getClass().getMethod("getModContainer", String.class).invoke(list, "minecraft");
            }
            Object info = unwrapOptional(opt);
            if (info == null) {
                return null;
            }
            for (String mn : new String[]{"getVersionString", "getVersion"}) {
                try {
                    Object v = info.getClass().getMethod(mn).invoke(info);
                    String s = versionString(v);
                    if (isMcVersion(s)) {
                        return s;
                    }
                } catch (Throwable ignored) {
                }
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String detectByClassMarkers() {
        ClassLoader cl = EntrySupport.class.getClassLoader();
        if (classPresent(cl, "net.minecraft.world.level.gamerules.GameRule")) {
            return "26.0";
        }
        if (classPresent(cl, "net.minecraft.world.level.GameRules")) {
            return "1.21.0";
        }
        if (classPresent(cl, "net.minecraft.server.MinecraftServer")) {
            return "1.20.0";
        }
        return null;
    }

    private static Object unwrapOptional(Object opt) {
        if (opt == null) {
            return null;
        }
        if (opt instanceof java.util.Optional<?> o) {
            return o.orElse(null);
        }
        return opt;
    }

    private static String versionString(Object version) {
        if (version == null) {
            return null;
        }
        if (version instanceof CharSequence cs) {
            return cs.toString().trim();
        }
        for (String mn : new String[]{"getFriendlyString", "getVersionString", "toString"}) {
            try {
                Object r = version.getClass().getMethod(mn).invoke(version);
                if (r instanceof CharSequence cs) {
                    String s = cs.toString().trim();
                    if (!s.isEmpty()) {
                        return s;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
