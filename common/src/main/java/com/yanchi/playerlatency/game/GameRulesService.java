package com.yanchi.playerlatency.game;

import com.yanchi.playerlatency.core.Platform;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 游戏规则（Gamerule）管理：以开关形式列出并热修改布尔型游戏规则。
 * 1.20.x / 1.21.x 使用旧的 GameRules.Key / getBoolean 结构；
 * 26.x 起改为 GameRules.availableRules() + GameRule.id()/valueClass()/get/set 结构。
 * 全部通过反射按运行时结构适配，不依赖映射名表。
 */
public final class GameRulesService {

    public record Entry(String id, String label, String group, boolean value) {
    }

    public record NumberEntry(String id, String label, String group, int value) {
    }

    private static final Map<String, String[]> NUMBER_META = buildNumberMeta();

    private static final Map<String, String[]> META = buildMeta();

    private final Platform platform;
    private final Object lock = new Object();

    public GameRulesService(Platform platform) {
        this.platform = platform;
    }

    /** 读取当前世界的全部布尔型游戏规则（按分组排序） */
    public List<Entry> list() {
        synchronized (lock) {
            Object rules = platform.gameRulesHandle();
            if (rules == null) {
                return List.of();
            }
            Map<String, Boolean> values = new LinkedHashMap<>();
            try {
                Method available = findMethod(rules.getClass(), "availableRules", 0);
                if (available != null && Stream.class.isAssignableFrom(available.getReturnType())) {
                    collectModern(rules, available, values);
                } else {
                    collectLegacy(rules, values);
                }
            } catch (Throwable ignored) {
                // 解析失败时返回空列表，页面会提示
            }

            List<Entry> out = new ArrayList<>();
            Set<String> used = new HashSet<>();
            for (Map.Entry<String, String[]> meta : META.entrySet()) {
                String id = meta.getKey();
                Boolean value = values.get(id);
                if (value != null) {
                    String[] m = meta.getValue();
                    out.add(new Entry(id, m[0], m[1], value));
                    used.add(id);
                }
            }
            List<String> unknown = new ArrayList<>();
            for (String id : values.keySet()) {
                if (!used.contains(id)) {
                    unknown.add(id);
                }
            }
            Collections.sort(unknown);
            for (String id : unknown) {
                out.add(new Entry(id, id, "其他", values.get(id)));
            }
            return out;
        }
    }

    /** 读取当前世界的数值型游戏规则 */
    public List<NumberEntry> listNumbers() {
        synchronized (lock) {
            Object rules = platform.gameRulesHandle();
            if (rules == null) {
                return List.of();
            }
            Map<String, Integer> values = new LinkedHashMap<>();
            try {
                Method available = findMethod(rules.getClass(), "availableRules", 0);
                if (available != null && Stream.class.isAssignableFrom(available.getReturnType())) {
                    collectModernNumbers(rules, available, values);
                } else {
                    collectLegacyNumbers(rules, values);
                }
            } catch (Throwable ignored) {
            }
            List<NumberEntry> out = new ArrayList<>();
            Set<String> used = new HashSet<>();
            for (Map.Entry<String, String[]> meta : NUMBER_META.entrySet()) {
                String id = meta.getKey();
                Integer value = values.get(id);
                if (value != null) {
                    out.add(new NumberEntry(id, meta.getValue()[0], meta.getValue()[1], value));
                    used.add(id);
                }
            }
            List<String> unknown = new ArrayList<>();
            for (String id : values.keySet()) {
                if (!used.contains(id)) {
                    unknown.add(id);
                }
            }
            Collections.sort(unknown);
            for (String id : unknown) {
                out.add(new NumberEntry(id, id, "其他", values.get(id)));
            }
            return out;
        }
    }

    /** 热修改数值型游戏规则 */
    public void setNumber(String id, int value) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("规则名称不能为空");
        }
        boolean exists = false;
        for (NumberEntry e : listNumbers()) {
            if (e.id().equals(id)) {
                exists = true;
                break;
            }
        }
        if (!exists) {
            throw new IllegalArgumentException("未知或不可修改的数值规则: " + id);
        }
        if (value < -1000000 || value > 1000000000) {
            throw new IllegalArgumentException("数值超出允许范围");
        }
        CompletableFuture<Boolean> future = platform.executeServerCommand("gamerule " + id + " " + value);
        try {
            future.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("执行游戏规则修改超时或失败: " + id);
        }
    }

    private void collectModernNumbers(Object rules, Method available, Map<String, Integer> out) throws Exception {
        Method getId = findMethodByName(rules.getClass().getClassLoader(), "net.minecraft.world.level.gamerules.GameRule", "id", 0);
        Method getValueClass = findMethodByName(rules.getClass().getClassLoader(), "net.minecraft.world.level.gamerules.GameRule", "valueClass", 0);
        if (getId == null || getValueClass == null) {
            return;
        }
        Method get = findMethod(rules.getClass(), "get", 1);
        if (get == null) {
            return;
        }
        Object streamObj = available.invoke(rules);
        if (!(streamObj instanceof Stream<?> stream)) {
            return;
        }
        Iterator<?> it = stream.iterator();
        while (it.hasNext()) {
            Object rule = it.next();
            if (rule == null) {
                continue;
            }
            Object vc = getValueClass.invoke(rule);
            if (vc != Integer.class && vc != int.class) {
                continue;
            }
            String id = String.valueOf(getId.invoke(rule));
            Object v = get.invoke(rules, rule);
            if (v instanceof Number n) {
                out.put(id, n.intValue());
            }
        }
    }

    private void collectLegacyNumbers(Object rules, Map<String, Integer> out) {
        Method intGet = findMethod(rules.getClass(), "getInt", 1);
        if (intGet == null) {
            intGet = findMethodByName(rules.getClass().getClassLoader(), rules.getClass().getName(), "m_46209_", 1);
        }
        if (intGet == null) {
            intGet = findMethodByName(rules.getClass().getClassLoader(), rules.getClass().getName(), "method_46209", 1);
        }
        if (intGet == null) {
            return;
        }
        for (Field f : rules.getClass().getFields()) {
            if (!Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            Object key;
            try {
                key = f.get(null);
            } catch (Throwable ignored) {
                continue;
            }
            if (key == null) {
                continue;
            }
            String id = key.toString();
            if (id == null || id.isEmpty() || out.containsKey(id)) {
                continue;
            }
            try {
                Object v = intGet.invoke(rules, key);
                if (v instanceof Number n) {
                    out.put(id, n.intValue());
                }
            } catch (Throwable ignored) {
                // 布尔规则或其他类型规则，跳过
            }
        }
    }

    /** 热切换一个布尔型游戏规则；通过服务端原版命令生效并通知客户端、写入存档 */
    public void set(String id, boolean value) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("规则名称不能为空");
        }
        boolean exists = false;
        for (Entry e : list()) {
            if (e.id().equals(id)) {
                exists = true;
                break;
            }
        }
        if (!exists) {
            throw new IllegalArgumentException("未知或不可切换的游戏规则: " + id);
        }
        CompletableFuture<Boolean> future = platform.executeServerCommand("gamerule " + id + " " + value);
        try {
            future.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("执行游戏规则修改超时或失败: " + id);
        }
    }

    /** 26.x：GameRules.availableRules() + GameRule.id()/valueClass()/get */
    private void collectModern(Object rules, Method available, Map<String, Boolean> out) throws Exception {
        Method getId = findMethodByName(rules.getClass().getClassLoader(), "net.minecraft.world.level.gamerules.GameRule", "id", 0);
        Method getValueClass = findMethodByName(rules.getClass().getClassLoader(), "net.minecraft.world.level.gamerules.GameRule", "valueClass", 0);
        if (getId == null || getValueClass == null) {
            return;
        }
        Method get = null;
        for (Method m : rules.getClass().getMethods()) {
            if (m.getName().equals("get") && m.getParameterCount() == 1) {
                get = m;
                break;
            }
        }
        if (get == null) {
            return;
        }
        Object streamObj = available.invoke(rules);
        if (!(streamObj instanceof Stream<?> stream)) {
            return;
        }
        Iterator<?> it = stream.iterator();
        while (it.hasNext()) {
            Object rule = it.next();
            if (rule == null) {
                continue;
            }
            Object vc = getValueClass.invoke(rule);
            if (vc != Boolean.class && vc != boolean.class) {
                continue;
            }
            String id = String.valueOf(getId.invoke(rule));
            Object v = get.invoke(rules, rule);
            if (v instanceof Boolean b) {
                out.put(id, b);
            }
        }
    }

    /** 1.20.x / 1.21.x：GameRules 静态 RULE_* 字段 + getBoolean(Key) */
    private void collectLegacy(Object rules, Map<String, Boolean> out) {
        Method boolGet = findMethod(rules.getClass(), "getBoolean", 1);
        if (boolGet == null) {
            boolGet = findMethod(rules.getClass(), "m_46207_", 1);
        }
        if (boolGet == null) {
            boolGet = findMethod(rules.getClass(), "method_46207", 1);
        }
        if (boolGet == null) {
            return;
        }
        for (Field f : rules.getClass().getFields()) {
            if (!Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            Object key;
            try {
                key = f.get(null);
            } catch (Throwable ignored) {
                continue;
            }
            if (key == null) {
                continue;
            }
            try {
                Object v = boolGet.invoke(rules, key);
                if (v instanceof Boolean b) {
                    String id = key.toString();
                    if (id != null && !id.isEmpty()) {
                        out.put(id, b);
                    }
                }
            } catch (Throwable ignored) {
                // 非布尔规则或非 Key 字段，跳过
            }
        }
    }

    private static Method findMethod(Class<?> cls, String name, int paramCount) {
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == paramCount) {
                return m;
            }
        }
        return null;
    }

    private static Method findMethodByName(ClassLoader loader, String className, String name, int paramCount) {
        try {
            Class<?> cls = Class.forName(className, false, loader);
            for (Method m : cls.getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == paramCount) {
                    return m;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Map<String, String[]> buildMeta() {
        Map<String, String[]> m = new LinkedHashMap<>();
        // 玩家与生存
        meta(m, "死亡不掉落", "玩家与生存", "keepInventory", "keep_inventory");
        meta(m, "自然回血", "玩家与生存", "naturalRegeneration", "natural_health_regeneration");
        meta(m, "立即重生", "玩家与生存", "doImmediateRespawn", "immediate_respawn");
        meta(m, "摔落伤害", "玩家与生存", "fallDamage", "fall_damage");
        meta(m, "火焰伤害", "玩家与生存", "fireDamage", "fire_damage");
        meta(m, "溺水伤害", "玩家与生存", "drowningDamage", "drowning_damage");
        meta(m, "冰冻伤害", "玩家与生存", "freezeDamage", "freeze_damage");
        meta(m, "玩家互相伤害", "玩家与生存", "pvp");
        meta(m, "允许下界传送门", "玩家与生存", "allow_entering_nether_using_portals");
        meta(m, "末影珍珠死亡消失", "玩家与生存", "enderPearlsVanishOnDeath", "ender_pearls_vanish_on_death");
        meta(m, "定位条", "玩家与生存", "locatorBar", "locator_bar");
        meta(m, "精简调试信息", "玩家与生存", "reducedDebugInfo", "reduced_debug_info");
        meta(m, "旁观者加载区块", "玩家与生存", "spectatorsGenerateChunks", "spectators_generate_chunks");
        // 世界与时间
        meta(m, "昼夜更替", "世界与时间", "doDaylightCycle", "advance_time");
        meta(m, "天气变化", "世界与时间", "doWeatherCycle", "advance_weather");
        meta(m, "火焰蔓延", "世界与时间", "doFireTick");
        meta(m, "藤蔓蔓延", "世界与时间", "doVinesSpread", "spread_vines");
        meta(m, "水源转换", "世界与时间", "waterSourceConversion", "water_source_conversion");
        meta(m, "熔岩源转换", "世界与时间", "lavaSourceConversion", "lava_source_conversion");
        // 生物与生成
        meta(m, "生成生物", "生物与生成", "doMobSpawning", "spawn_mobs");
        meta(m, "生成怪物", "生物与生成", "spawn_monsters");
        meta(m, "灾厄巡逻队", "生物与生成", "doPatrolSpawning", "spawn_patrols");
        meta(m, "幻翼生成", "生物与生成", "doInsomnia", "spawn_phantoms");
        meta(m, "流浪商人", "生物与生成", "doTraderSpawning", "spawn_wandering_traders");
        meta(m, "监守者生成", "生物与生成", "doWardenSpawning", "spawn_wardens");
        meta(m, "禁用袭击", "生物与生成", "disableRaids");
        meta(m, "允许袭击", "生物与生成", "raids");
        meta(m, "生物破坏方块", "生物与生成", "mobGriefing", "mob_griefing");
        meta(m, "原谅死亡玩家", "生物与生成", "forgiveDeadPlayers", "forgive_dead_players");
        meta(m, "普遍愤怒", "生物与生成", "universalAnger", "universal_anger");
        // 掉落与爆炸
        meta(m, "实体掉落", "掉落与爆炸", "doEntityDrops", "entity_drops");
        meta(m, "生物掉落", "掉落与爆炸", "doMobLoot", "mob_drops");
        meta(m, "方块掉落", "掉落与爆炸", "doTileDrops", "block_drops");
        meta(m, "TNT 爆炸", "掉落与爆炸", "tntExplodes", "tnt_explodes");
        meta(m, "弹射物破坏方块", "掉落与爆炸", "projectilesCanBreakBlocks", "projectiles_can_break_blocks");
        meta(m, "方块爆炸掉落衰减", "掉落与爆炸", "blockExplosionDropDecay", "block_explosion_drop_decay");
        meta(m, "生物爆炸掉落衰减", "掉落与爆炸", "mobExplosionDropDecay", "mob_explosion_drop_decay");
        meta(m, "TNT 爆炸掉落衰减", "掉落与爆炸", "tntExplosionDropDecay", "tnt_explosion_drop_decay");
        // 命令与信息
        meta(m, "启用命令方块", "命令与信息", "command_blocks_work");
        meta(m, "命令方块输出", "命令与信息", "commandBlockOutput", "command_block_output");
        meta(m, "命令反馈", "命令与信息", "sendCommandFeedback", "send_command_feedback");
        meta(m, "记录管理员命令", "命令与信息", "logAdminCommands", "log_admin_commands");
        meta(m, "进度消息", "命令与信息", "announceAdvancements", "show_advancement_messages");
        meta(m, "死亡消息", "命令与信息", "showDeathMessages", "show_death_messages");
        meta(m, "全局音效", "命令与信息", "globalSoundEvents", "global_sound_events");
        // 移动与限制
        meta(m, "限制合成", "移动与限制", "doLimitedCrafting", "limited_crafting");
        meta(m, "鞘翅移动检查", "移动与限制", "disableElytraMovementCheck", "elytra_movement_check");
        meta(m, "玩家移动检查", "移动与限制", "player_movement_check");
        meta(m, "启用刷怪笼", "移动与限制", "spawner_blocks_work");
        return m;
    }

    private static Map<String, String[]> buildNumberMeta() {
        Map<String, String[]> m = new LinkedHashMap<>();
        meta(m, "随机刻速度", "世界与时间", "randomTickSpeed", "random_tick_speed");
        meta(m, "出生点保护半径", "玩家与生存", "spawnRadius", "respawn_radius");
        meta(m, "实体挤压上限", "生物与生成", "maxEntityCramming", "max_entity_cramming");
        meta(m, "最大连锁命令数", "命令与信息", "maxCommandChainLength", "max_command_sequence_length");
        meta(m, "最大命令分支数", "命令与信息", "maxCommandForkCount", "max_command_forks");
        meta(m, "命令方块修改方块上限", "命令与信息", "commandModificationBlockLimit", "max_block_modifications");
        meta(m, "睡眠玩家百分比", "玩家与生存", "playersSleepingPercentage", "players_sleeping_percentage");
        meta(m, "积雪高度", "世界与时间", "snowAccumulationHeight", "max_snow_accumulation_height");
        meta(m, "火焰蔓延半径", "世界与时间", "fireSpreadRadius", "fire_spread_radius_around_player");
        meta(m, "矿车最大速度", "移动与限制", "minecartMaxSpeed", "minecart_max_speed");
        meta(m, "下界传送门冷却（创造）", "移动与限制", "playersNetherPortalCreativeDelay", "players_nether_portal_creative_delay");
        meta(m, "下界传送门冷却（默认）", "移动与限制", "playersNetherPortalDefaultDelay", "players_nether_portal_default_delay");
        return m;
    }

    private static void meta(Map<String, String[]> map, String label, String group, String... ids) {
        for (String id : ids) {
            map.put(id, new String[]{label, group});
        }
    }
}
