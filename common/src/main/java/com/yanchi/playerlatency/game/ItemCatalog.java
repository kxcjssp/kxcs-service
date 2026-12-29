package com.yanchi.playerlatency.game;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * 服务端物品注册表目录：通过反射读取 BuiltInRegistries.ITEM，支持 1.20.x ~ 26.x 与所有模组物品。
 * 反射失败时回退到内置常见物品列表，保证功能仍可用。
 */
public final class ItemCatalog {
    private static volatile Set<String> cache;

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

    private static Set<String> reflectRegistry() {
        try {
            Class<?> bir = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
            Object reg = null;
            try {
                Field itemField = bir.getDeclaredField("ITEM");
                itemField.setAccessible(true);
                reg = itemField.get(null);
            } catch (Throwable ignored) {
            }
            if (reg != null) {
                Set<String> ids = readRegistryKeys(reg);
                if (!ids.isEmpty()) {
                    return ids;
                }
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
                        return ids;
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return Collections.emptySet();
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
