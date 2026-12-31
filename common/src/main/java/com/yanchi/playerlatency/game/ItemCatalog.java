package com.yanchi.playerlatency.game;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 服务端物品注册表目录：通过反射读取 BuiltInRegistries.ITEM，支持 1.20.x ~ 26.x 与所有模组物品。
 * 反射失败时回退到内置常见物品列表，保证功能仍可用。
 * 中文名称优先读取物品的翻译键（descriptionId），使用内置官方简中语言表与模组自带 lang 文件解析。
 */
public final class ItemCatalog {
    private static volatile Set<String> cache;
    private static volatile Map<String, String> langCache;
    private static volatile Map<String, String> nameCache;

    /** 内置回退物品（反射不可用时使用） */
    private static final String[] FALLBACK = {
            "apple", "bread", "golden_apple", "enchanted_golden_apple", "cooked_beef", "cooked_porkchop",
            "cooked_chicken", "carrot", "baked_potato", "cookie", "cake", "golden_carrot", "honey_bottle",
            "chorus_fruit", "iron_sword", "diamond_sword", "netherite_sword", "bow", "crossbow", "trident",
            "arrow", "spectral_arrow", "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe", "diamond_axe",
            "diamond_shovel", "fishing_rod", "shears", "flint_and_steel", "shield", "leather_helmet",
            "iron_helmet", "iron_chestplate", "diamond_helmet", "diamond_chestplate", "diamond_leggings",
            "diamond_boots", "netherite_chestplate", "elytra", "diamond", "emerald", "gold_ingot", "iron_ingot",
            "netherite_ingot", "netherite_scrap", "coal", "quartz", "redstone", "lapis_lazuli", "amethyst_shard",
            "blaze_rod", "ghast_tear", "phantom_membrane", "slime_ball", "ender_pearl", "totem_of_undying",
            "nether_star", "experience_bottle", "firework_rocket", "end_crystal", "saddle", "name_tag", "lead",
            "compass", "clock", "map", "book", "enchanted_book", "oak_planks", "stone", "cobblestone", "glass",
            "obsidian", "crafting_table", "furnace", "chest", "ender_chest", "shulker_box", "beacon", "bookshelf",
            "glowstone", "sea_lantern", "hay_block", "tnt", "torch", "anvil", "enchanting_table", "respawn_anchor"
    };

    private ItemCatalog() {
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return null;
        }
        if (s.indexOf(':') < 0) {
            s = "minecraft:" + s;
        }
        if (!s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            return null;
        }
        return s;
    }

    public static Set<String> ids() {
        Set<String> local = cache;
        if (local != null) {
            return local;
        }
        synchronized (ItemCatalog.class) {
            local = cache;
            if (local != null) {
                return local;
            }
            Set<String> found = reflectRegistry();
            if (found.isEmpty()) {
                found = new LinkedHashSet<>();
                for (String id : FALLBACK) {
                    found.add("minecraft:" + id);
                }
            }
            cache = Collections.unmodifiableSet(new TreeSet<>(found));
            return cache;
        }
    }

    public static List<String> sortedIds() {
        return new ArrayList<>(ids());
    }

    public static boolean contains(String raw) {
        String id = normalize(raw);
        return id != null && ids().contains(id);
    }

    /**
     * 返回物品 ID -> 中文名称的映射（尽可能覆盖全部原版物品，并尝试读取模组自带的 zh_cn 语言文件）。
     */
    public static Map<String, String> names() {
        Map<String, String> local = nameCache;
        if (local != null) {
            return local;
        }
        synchronized (ItemCatalog.class) {
            local = nameCache;
            if (local != null) {
                return local;
            }
            Map<String, String> vanillaLang = languageMap();
            Object registry = findItemRegistry();
            Map<String, String> descIds = registry == null
                    ? Collections.emptyMap() : readDescriptionIds(registry);
            Map<String, String> modLang = loadModLanguage(ids());
            Map<String, String> out = new LinkedHashMap<>();
            for (String id : ids()) {
                String name = resolveName(id, descIds, vanillaLang, modLang);
                if (name != null && !name.isBlank()) {
                    out.put(id, name);
                }
            }
            nameCache = Collections.unmodifiableMap(out);
            return nameCache;
        }
    }

    private static String resolveName(String id, Map<String, String> descIds,
                                      Map<String, String> vanillaLang, Map<String, String> modLang) {
        String desc = descIds.get(id);
        if (desc != null) {
            String zh = vanillaLang.get(desc);
            if (zh == null) {
                zh = modLang.get(desc);
            }
            if (zh != null && !zh.isBlank()) {
                return zh;
            }
        }
        int colon = id.indexOf(':');
        if (colon <= 0) {
            return null;
        }
        String ns = id.substring(0, colon);
        String path = id.substring(colon + 1);
        for (String prefix : new String[]{"item.", "block."}) {
            String key = prefix + ns + "." + path;
            String zh = vanillaLang.get(key);
            if (zh == null) {
                zh = modLang.get(key);
            }
            if (zh != null && !zh.isBlank()) {
                return zh;
            }
        }
        return null;
    }

    private static Map<String, String> languageMap() {
        Map<String, String> local = langCache;
        if (local != null) {
            return local;
        }
        synchronized (ItemCatalog.class) {
            local = langCache;
            if (local != null) {
                return local;
            }
            Map<String, String> map = new LinkedHashMap<>();
            try (InputStream in = ItemCatalog.class.getClassLoader()
                    .getResourceAsStream("playerlatency/zh_cn_items.json")) {
                if (in != null) {
                    JsonElement root = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    if (root.isJsonObject()) {
                        JsonObject obj = root.getAsJsonObject();
                        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                            JsonElement v = e.getValue();
                            if (v != null && v.isJsonPrimitive()) {
                                map.put(e.getKey(), v.getAsString());
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            langCache = Collections.unmodifiableMap(map);
            return langCache;
        }
    }

    /** 尝试从类加载器可见的模组资源中读取各命名空间的 zh_cn.json，失败的模组保持未翻译。 */
    private static Map<String, String> loadModLanguage(Set<String> ids) {
        Set<String> namespaces = new LinkedHashSet<>();
        for (String id : ids) {
            int colon = id.indexOf(':');
            if (colon > 0) {
                String ns = id.substring(0, colon);
                if (!"minecraft".equals(ns)) {
                    namespaces.add(ns);
                }
            }
        }
        if (namespaces.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> extra = new LinkedHashMap<>();
        ClassLoader cl = ItemCatalog.class.getClassLoader();
        for (String ns : namespaces) {
            try {
                Enumeration<URL> urls = cl.getResources("assets/" + ns + "/lang/zh_cn.json");
                while (urls.hasMoreElements()) {
                    try (InputStream in = urls.nextElement().openStream()) {
                        JsonElement root = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                        if (root.isJsonObject()) {
                            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject().entrySet()) {
                                JsonElement v = e.getValue();
                                if (v != null && v.isJsonPrimitive()) {
                                    extra.put(e.getKey(), v.getAsString());
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return extra;
    }

    private static Object findItemRegistry() {
        try {
            Class<?> bir = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
            try {
                Field itemField = bir.getDeclaredField("ITEM");
                itemField.setAccessible(true);
                Object reg = itemField.get(null);
                if (reg != null) {
                    return reg;
                }
            } catch (Throwable ignored) {
            }
            for (Field f : bir.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object candidate = f.get(null);
                    if (candidate == null) {
                        continue;
                    }
                    Set<String> ids = readRegistryKeys(candidate);
                    if (looksLikeItemRegistry(ids)) {
                        return candidate;
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Map<String, String> readDescriptionIds(Object registry) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            Method m = registry.getClass().getMethod("entrySet");
            Object res = m.invoke(registry);
            if (!(res instanceof Set<?> set)) {
                return out;
            }
            Class<?> itemClass = Class.forName("net.minecraft.world.item.Item");
            Method getDesc = itemClass.getMethod("getDescriptionId");
            for (Object e : set) {
                if (!(e instanceof Map.Entry<?, ?> entry)) {
                    continue;
                }
                Object key = entry.getKey();
                Object val = entry.getValue();
                if (key == null || val == null) {
                    continue;
                }
                String id = keyId(key);
                if (id == null) {
                    continue;
                }
                try {
                    Object desc = getDesc.invoke(val);
                    if (desc instanceof String s && !s.isBlank()) {
                        out.put(id, s);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String keyId(Object key) {
        for (String name : new String[]{"location", "identifier"}) {
            try {
                Method m = key.getClass().getMethod(name);
                m.setAccessible(true);
                Object loc = m.invoke(key);
                if (loc != null) {
                    String s = String.valueOf(loc);
                    if (s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                        return s;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Set<String> reflectRegistry() {
        Object reg = findItemRegistry();
        return reg == null ? Collections.emptySet() : readRegistryKeys(reg);
    }

    private static Set<String> readRegistryKeys(Object registry) {
        if (registry == null) {
            return Collections.emptySet();
        }
        for (Method m : registry.getClass().getMethods()) {
            if (m.getParameterCount() != 0 || !Set.class.isAssignableFrom(m.getReturnType())) {
                continue;
            }
            try {
                m.setAccessible(true);
                Object res = m.invoke(registry);
                if (!(res instanceof Set<?> set) || set.size() < 50) {
                    continue;
                }
                Set<String> out = new LinkedHashSet<>();
                for (Object o : set) {
                    String s = String.valueOf(o);
                    if (s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                        out.add(s);
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            } catch (Throwable ignored) {
            }
        }
        return Collections.emptySet();
    }

    private static boolean looksLikeItemRegistry(Set<String> ids) {
        return ids.contains("minecraft:bread") && ids.contains("minecraft:diamond_sword")
                && ids.contains("minecraft:air");
    }
}
