package com.yanchi.playerlatency.permission;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 命令与子命令的中文功能说明，供权限管理页面在命令名称后展示。
 */
public final class CommandDescriptions {
    private static final Map<String, String> DIRECT = new HashMap<>();
    private static final Map<String, String> CONDITION = new HashMap<>();
    private static final Map<String, String> EXECUTE_SUFFIX = new HashMap<>();

    static {
        // 顶层命令
        put("advancement", "管理玩家的进度（授予或撤销）");
        put("attribute", "查看或修改实体属性（如最大生命值、移动速度）");
        put("execute", "组合条件与执行上下文来运行其他命令");
        put("bossbar", "创建、修改、查询和删除 Boss 血条");
        put("clear", "清空玩家物品栏中的物品");
        put("clone", "复制区域内的方块到目标位置");
        put("damage", "对指定实体造成指定类型的伤害");
        put("data", "读取或修改方块、实体、存储中的 NBT 数据");
        put("datapack", "启用、禁用、列出或创建数据包");
        put("debug", "调试与游戏分析相关命令");
        put("defaultgamemode", "设置新玩家加入时的默认游戏模式");
        put("dialog", "向玩家显示或清除对话框界面");
        put("difficulty", "查看或设置游戏难度");
        put("effect", "给予或清除状态效果");
        put("me", "以动作/表情形式发送聊天消息");
        put("enchant", "为玩家手持物品添加附魔");
        put("experience", "管理玩家经验等级与经验值");
        put("xp", "experience 的简写，管理玩家经验");
        put("fill", "用指定方块填充一个区域");
        put("fillbiome", "用指定生物群系填充一个区域");
        put("forceload", "强制加载或卸载指定区块");
        put("function", "执行数据包中的函数（.mcfunction）");
        put("gamemode", "切换玩家的游戏模式");
        put("gamerule", "查看或修改世界游戏规则");
        put("give", "给予玩家指定物品与数量");
        put("help", "查看可用命令列表与帮助");
        put("item", "修改或替换物品栏、容器中的物品");
        put("kick", "将指定玩家踢出服务器");
        put("kill", "清除或杀死指定实体/玩家");
        put("list", "列出当前在线玩家");
        put("locate", "查找附近的结构、生物群系或兴趣点");
        put("loot", "将战利品表结果给予、放入或生成到目标");
        put("msg", "向指定玩家发送私聊消息");
        put("tell", "向指定玩家发送私聊消息");
        put("w", "向指定玩家发送私聊消息（msg 的别名）");
        put("swing", "让指定实体播放挥手动画");
        put("particle", "在指定位置生成粒子效果");
        put("place", "向世界放置结构、地物、拼图或模板");
        put("playsound", "在指定位置向玩家播放音效");
        put("random", "随机抽取值或管理随机序列");
        put("reload", "重新加载数据包等服务器资源");
        put("recipe", "给予或移除玩家的合成配方");
        put("fetchprofile", "按名称、UUID 或实体查询玩家档案");
        put("return", "在函数或命令执行中返回值/提前退出");
        put("ride", "让实体骑乘其他实体或下马");
        put("rotate", "旋转指定实体");
        put("say", "以服务器公告形式发送聊天消息");
        put("schedule", "安排函数定时执行或清除定时任务");
        put("scoreboard", "管理计分板目标与玩家分数");
        put("seed", "查看当前世界的随机种子");
        put("version", "查看服务端版本与平台信息");
        put("setblock", "在指定位置放置或替换方块");
        put("spawnpoint", "设置或查询玩家的重生点");
        put("setworldspawn", "设置世界的默认出生点");
        put("spectate", "让玩家旁观指定实体");
        put("spreadplayers", "将玩家随机分散到指定区域");
        put("stopsound", "停止播放指定音效");
        put("stopwatch", "创建、查询、重启或删除命名计时器");
        put("summon", "在指定位置生成一个实体");
        put("tag", "给实体添加或移除标签");
        put("team", "管理队伍与队员");
        put("teammsg", "向所在队伍发送消息");
        put("tm", "向所在队伍发送消息（teammsg 的别名）");
        put("teleport", "传送实体或玩家到目标位置/玩家");
        put("tp", "传送实体或玩家（teleport 的别名）");
        put("tellraw", "向玩家发送富文本 JSON 消息");
        put("test", "运行或管理游戏内置测试（GameTest）");
        put("tick", "控制服务端 tick 速率、冻结与步进");
        put("time", "查看或设置世界时间与时间流速");
        put("title", "向玩家显示标题、副标题和动作栏文字");
        put("trigger", "触发计分板触发器命令");
        put("waypoint", "管理玩家的路径点");
        put("weather", "切换天气为晴天、雨天或雷雨");
        put("worldborder", "管理世界边界的大小、位置与伤害");
        put("jfr", "启动或停止 JFR 性能分析录制");
        put("ban-ip", "封禁指定 IP 地址");
        put("banlist", "查看封禁的玩家或 IP 列表");
        put("ban", "封禁指定玩家");
        put("deop", "取消玩家的 OP 权限");
        put("op", "授予玩家 OP 权限");
        put("pardon", "解除指定玩家的封禁");
        put("pardon-ip", "解除指定 IP 的封禁");
        put("perf", "启动或停止性能分析");
        put("save-all", "立即保存整个服务器世界");
        put("save-off", "关闭服务器的自动保存");
        put("save-on", "开启服务器的自动保存");
        put("setidletimeout", "设置无玩家在线后自动踢出前的等待时间");
        put("stop", "保存并关闭服务器");
        put("transfer", "将玩家转移到其他服务器");
        put("whitelist", "管理服务器白名单");
        put("plag", "KXC's service 模组命令（延迟/Web/权限等管理）");

        // 关键子命令
        put("advancement.grant", "授予玩家指定进度");
        put("advancement.revoke", "撤销玩家的指定进度");
        put("bossbar.add", "创建一个新的 Boss 血条");
        put("bossbar.remove", "删除指定 Boss 血条");
        put("bossbar.list", "列出所有 Boss 血条");
        put("bossbar.set", "修改 Boss 血条的名称、颜色或样式");
        put("bossbar.get", "查询 Boss 血条的值或最大/当前值");
        put("clone.from", "指定克隆源区域，复制到目标位置");
        put("data.merge", "将 NBT 合并写入目标数据");
        put("data.get", "读取目标的 NBT 数据");
        put("data.remove", "删除目标 NBT 中的指定路径");
        put("data.modify", "修改目标 NBT 中的指定路径");
        put("datapack.enable", "启用指定数据包");
        put("datapack.disable", "禁用指定数据包");
        put("datapack.list", "列出数据包");
        put("datapack.create", "创建新的数据包");
        put("debug.start", "开始记录调试信息");
        put("debug.stop", "停止记录调试信息");
        put("debug.function", "对函数执行调试/分析");
        put("dialog.show", "向玩家显示指定对话框");
        put("dialog.clear", "清除玩家的对话框");
        put("difficulty.peaceful", "将难度设为和平");
        put("difficulty.easy", "将难度设为简单");
        put("difficulty.normal", "将难度设为普通");
        put("difficulty.hard", "将难度设为困难");
        put("effect.clear", "清除玩家的全部状态效果");
        put("effect.give", "给予玩家指定状态效果、时长与等级");
        put("experience.add", "增加或减少玩家经验值");
        put("experience.set", "设置玩家经验等级或经验值");
        put("experience.query", "查询玩家经验等级或经验值");
        put("forceload.add", "强制加载指定区块");
        put("forceload.remove", "取消强制加载指定区块");
        put("forceload.query", "查询指定位置区块是否被强制加载");
        put("gamerule.immediate_respawn", "修改规则：是否立即重生");
        put("item.replace", "替换容器/实体物品栏中的物品");
        put("item.modify", "修改物品的 NBT 数据");
        put("locate.structure", "查找最近的结构");
        put("locate.biome", "查找最近的生物群系");
        put("locate.poi", "查找最近的兴趣点");
        put("loot.replace", "用战利品表结果替换容器或实体物品栏");
        put("loot.insert", "将战利品表结果插入容器或实体物品栏");
        put("loot.give", "将战利品表结果给予玩家");
        put("loot.spawn", "用战利品表生成掉落物实体");
        put("place.feature", "放置地物");
        put("place.jigsaw", "放置拼图结构");
        put("place.structure", "放置结构");
        put("place.template", "放置模板结构");
        put("random.value", "随机返回指定范围内的数值");
        put("random.roll", "按概率随机返回成功或失败");
        put("random.reset", "重置随机序列");
        put("recipe.give", "给予玩家合成配方");
        put("recipe.take", "移除玩家的合成配方");
        put("fetchprofile.name", "按玩家名称查询档案");
        put("fetchprofile.id", "按 UUID 查询玩家档案");
        put("fetchprofile.entity", "查询指定实体的玩家档案");
        put("return.fail", "返回失败并退出函数");
        put("return.run", "执行一条命令并以其结果返回");
        put("schedule.function", "安排函数在一段时间后执行");
        put("schedule.clear", "清除已安排的定时函数");
        put("scoreboard.objectives", "管理计分板目标（增删改查）");
        put("scoreboard.objectives.list", "列出所有计分板目标");
        put("scoreboard.objectives.add", "添加计分板目标");
        put("scoreboard.objectives.modify", "修改计分板目标属性");
        put("scoreboard.objectives.remove", "删除计分板目标");
        put("scoreboard.objectives.setdisplay", "设置计分板在屏幕上的显示位置");
        put("scoreboard.players", "管理玩家/实体的分数");
        put("scoreboard.players.list", "列出目标上的分数记录");
        put("scoreboard.players.set", "设置玩家/实体的分数");
        put("scoreboard.players.get", "查询玩家/实体的分数");
        put("scoreboard.players.add", "增加或减少分数");
        put("scoreboard.players.remove", "移除分数记录");
        put("scoreboard.players.reset", "重置玩家/实体的所有分数");
        put("scoreboard.players.enable", "启用触发器计分板");
        put("scoreboard.players.operation", "对两个分数执行运算");
        put("scoreboard.players.display", "设置玩家分数的显示方式");
        put("team.list", "列出所有队伍");
        put("team.add", "创建队伍");
        put("team.remove", "删除队伍");
        put("team.empty", "清空队伍成员");
        put("team.join", "让实体加入队伍");
        put("team.leave", "让实体离开队伍");
        put("team.modify", "修改队伍属性");
        put("test.run", "运行指定测试");
        put("test.runmultiple", "运行多个测试");
        put("test.runthese", "运行指定位置的测试");
        put("test.runclosest", "运行最近的测试");
        put("test.runthat", "运行指定测试实例");
        put("test.runfailed", "重新运行失败的测试");
        put("test.create", "在当前位置创建测试");
        put("test.clearall", "清除全部测试");
        put("test.clearthat", "清除指定测试");
        put("test.clearthese", "清除指定位置的测试");
        put("test.locate", "定位测试实例");
        put("test.verify", "验证测试结果");
        put("test.stop", "停止正在运行的测试");
        put("tick.query", "查询当前 tick 速率");
        put("tick.rate", "设置服务端 tick 速率");
        put("tick.step", "让冻结的服务端前进若干 tick");
        put("tick.step.stop", "停止 tick 步进");
        put("tick.sprint", "让服务端快进若干 tick");
        put("tick.sprint.stop", "停止 tick 快进");
        put("tick.freeze", "冻结服务端 tick");
        put("tick.unfreeze", "解冻服务端 tick");
        put("time.set", "设置世界时间");
        put("time.add", "增加或减少世界时间");
        put("time.pause", "暂停世界时间流动");
        put("time.resume", "恢复世界时间流动");
        put("time.rate", "设置世界时间流速");
        put("time.query", "查询世界时间");
        put("time.query.time", "查询当前时刻");
        put("time.query.gametime", "查询世界总游戏时间");
        put("time.of", "按指定时间点查询/换算");
        put("waypoint.list", "列出玩家的路径点");
        put("waypoint.modify", "修改玩家的路径点");
        put("weather.clear", "将天气设为晴天");
        put("weather.rain", "将天气设为雨天");
        put("weather.thunder", "将天气设为雷雨");
        put("worldborder.add", "扩大或缩小世界边界");
        put("worldborder.set", "设置世界边界大小");
        put("worldborder.center", "设置世界边界中心点");
        put("worldborder.damage", "设置世界边界外伤害参数");
        put("worldborder.damage.amount", "设置世界边界每格伤害值");
        put("worldborder.damage.buffer", "设置世界边界伤害缓冲距离");
        put("worldborder.get", "查询世界边界当前参数");
        put("worldborder.warning", "设置世界边界警告距离与时间");
        put("worldborder.warning.distance", "设置世界边界警告距离");
        put("worldborder.warning.time", "设置世界边界警告显示时间");
        put("jfr.start", "开始 JFR 性能录制");
        put("jfr.stop", "停止 JFR 性能录制");
        put("banlist.ips", "查看被封禁的 IP 列表");
        put("banlist.players", "查看被封禁的玩家列表");
        put("perf.start", "开始性能分析");
        put("perf.stop", "停止性能分析");
        put("save-all.flush", "保存世界并刷新保存队列");
        put("whitelist.on", "开启白名单验证");
        put("whitelist.off", "关闭白名单验证");
        put("whitelist.list", "列出白名单中的玩家");
        put("whitelist.add", "将玩家加入白名单");
        put("whitelist.remove", "将玩家移出白名单");
        put("whitelist.reload", "重新加载白名单文件");

        // execute 子命令
        put("execute.run", "在完成上下文/条件处理后运行目标命令");
        put("execute.if", "条件成立时继续执行后续子命令");
        put("execute.unless", "条件不成立时继续执行后续子命令");
        put("execute.as", "切换到指定实体的身份执行");
        put("execute.at", "切换到指定实体/位置为执行坐标与维度");
        put("execute.positioned", "将执行坐标设置为指定坐标");
        put("execute.positioned.as", "将执行坐标设置为指定实体的坐标");
        put("execute.positioned.over", "将执行高度设置为指定高度");
        put("execute.rotated", "设置执行者的朝向角度");
        put("execute.rotated.as", "将执行朝向设置为指定实体的朝向");
        put("execute.facing", "让执行者朝向指定位置");
        put("execute.facing.entity", "让执行者朝向指定实体");
        put("execute.align", "将执行位置对齐到方块网格");
        put("execute.anchored", "切换执行锚点为脚或眼睛");
        put("execute.in", "切换执行的维度");
        put("execute.summon", "在指定位置生成实体");
        put("execute.on", "切换到实体的某个关系方执行");
        put("execute.store", "将命令执行结果保存到目标");
        put("execute.store.result", "保存命令成功结果/数值");
        put("execute.store.success", "保存命令成功次数");
        put("execute.store.result.score", "将结果写入计分板");
        put("execute.store.result.bossbar", "将结果写入 Boss 血条");
        put("execute.store.result.entity", "将结果写入实体数据");
        put("execute.store.result.block", "将结果写入方块数据");
        put("execute.store.result.storage", "将结果写入命令存储");
        put("execute.store.success.score", "将成功次数写入计分板");
        put("execute.store.success.bossbar", "将成功次数写入 Boss 血条");
        put("execute.store.success.entity", "将成功次数写入实体数据");
        put("execute.store.success.block", "将成功次数写入方块数据");
        put("execute.store.success.storage", "将成功次数写入命令存储");
        put("execute.on.owner", "切换到实体的主人执行");
        put("execute.on.leasher", "切换到实体拴绳的主人执行");
        put("execute.on.target", "切换到实体的攻击目标执行");
        put("execute.on.attacker", "切换到攻击该实体的实体执行");
        put("execute.on.vehicle", "切换到该实体乘坐的载具执行");
        put("execute.on.controller", "切换到控制该实体的玩家执行");
        put("execute.on.origin", "切换到实体的来源执行");
        put("execute.on.passengers", "切换到实体的乘客执行");

        // execute 条件与嵌套参数后缀
        CONDITION.put("block", "判断指定位置是否为指定方块");
        CONDITION.put("biome", "判断指定位置是否为指定生物群系");
        CONDITION.put("loaded", "判断指定位置区块是否已加载");
        CONDITION.put("dimension", "判断当前执行维度");
        CONDITION.put("score", "比较计分板分数");
        CONDITION.put("blocks", "比较两个区域的方块是否一致");
        CONDITION.put("entity", "判断是否存在匹配的实体");
        CONDITION.put("predicate", "测试指定谓词");
        CONDITION.put("function", "测试函数返回值");
        CONDITION.put("items", "判断容器/实体物品栏是否匹配");
        CONDITION.put("stopwatch", "判断命名计时器是否运行或达到时间");
        CONDITION.put("data", "判断方块/实体/存储中的 NBT 数据");

        EXECUTE_SUFFIX.put("entity", "实体");
        EXECUTE_SUFFIX.put("block", "方块");
        EXECUTE_SUFFIX.put("storage", "命令存储");
        EXECUTE_SUFFIX.put("score", "计分板");
        EXECUTE_SUFFIX.put("bossbar", "Boss 血条");
    }

    private CommandDescriptions() {
    }

    private static void put(String path, String desc) {
        DIRECT.put(path, desc);
    }

    public static String describe(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        String d = DIRECT.get(path);
        if (d != null) {
            return d;
        }
        if (path.startsWith("gamerule.")) {
            String rule = path.substring("gamerule.".length());
            int idx = rule.indexOf(':');
            if (idx >= 0) {
                rule = rule.substring(idx + 1);
            }
            return "查看或修改游戏规则：" + rule;
        }
        if (path.startsWith("execute.if.") || path.startsWith("execute.unless.")) {
            boolean isIf = path.startsWith("execute.if.");
            String rest = path.substring(path.indexOf('.', 10) + 1);
            String first = rest.contains(".") ? rest.substring(0, rest.indexOf('.')) : rest;
            String cond = CONDITION.getOrDefault(first, "判断条件");
            String nested = rest.contains(".") ? rest.substring(rest.indexOf('.') + 1) : "";
            String suffix = "";
            if (!nested.isEmpty()) {
                String[] parts = nested.split("\\.");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String mapped = EXECUTE_SUFFIX.get(parts[i]);
                    if (mapped != null) {
                        suffix = mapped;
                        break;
                    }
                }
            }
            String target = suffix.isEmpty() ? "目标" : suffix;
            return (isIf ? "条件成立时继续：" : "条件不成立时继续：") + cond + "（对象：" + target + "）";
        }
        if (path.startsWith("execute.")) {
            String rest = path.substring("execute.".length());
            String first = rest.contains(".") ? rest.substring(0, rest.indexOf('.')) : rest;
            String base = DIRECT.get("execute." + first);
            String tail = rest.contains(".") ? rest.substring(rest.indexOf('.') + 1) : "";
            String suffix = "";
            if (!tail.isEmpty()) {
                String[] parts = tail.split("\\.");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String mapped = EXECUTE_SUFFIX.get(parts[i]);
                    if (mapped != null) {
                        suffix = mapped;
                        break;
                    }
                }
            }
            if (base != null) {
                return suffix.isEmpty() ? base : base + "（对象：" + suffix + "）";
            }
            return "execute 的子命令";
        }
        int dot = path.indexOf('.');
        if (dot > 0) {
            String root = path.substring(0, dot);
            String top = DIRECT.get(root);
            if (top != null) {
                return top + " 的子命令";
            }
            return "服务端命令子项";
        }
        return "服务端命令";
    }
}
