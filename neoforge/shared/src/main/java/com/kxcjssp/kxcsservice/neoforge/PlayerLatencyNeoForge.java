package com.kxcjssp.kxcsservice.neoforge;

import com.mojang.logging.LogUtils;
import com.kxcjssp.kxcsservice.core.LatencyService;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

@Mod(PlayerLatencyNeoForge.MODID)
public class PlayerLatencyNeoForge {
    public static final String MODID = "kxcjsspmcservice";
    private static final Logger LOGGER = LogUtils.getLogger();

    public PlayerLatencyNeoForge() {
        NeoForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        LatencyService.start(new NeoForgePlatform(event.getServer(), FMLPaths.CONFIGDIR.get(), LOGGER));
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.onServerStarted();
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        LatencyService.stop();
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        try {
            ServerPlayer sp = playerOf(event);
            if (sp == null) {
                return;
            }
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onJoin(sp, sp.getUUID(), sp.getScoreboardName());
            }
        } catch (Throwable t) {
            LOGGER.warn("处理玩家登录事件失败: {}", t.toString());
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        try {
            ServerPlayer sp = playerOf(event);
            if (sp == null) {
                return;
            }
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onQuit(sp.getUUID());
            }
        } catch (Throwable t) {
            LOGGER.warn("处理玩家退出事件失败: {}", t.toString());
        }
    }

    /**
     * NeoForge 26.3 与 26.4 的 PlayerEvent#getEntity() 返回类型不同（Player 与 ServerPlayer），
     * 直接调用会在另一小版本上触发 NoSuchMethodError；这里用反射按方法名取值并做类型判断。
     */
    private static ServerPlayer playerOf(Object event) {
        if (event == null) {
            return null;
        }
        for (String name : new String[]{"getEntity", "getPlayer"}) {
            try {
                Object v = event.getClass().getMethod(name).invoke(event);
                if (v instanceof ServerPlayer sp) {
                    return sp;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    @SubscribeEvent
    public void onTickPre(ServerTickEvent.Pre event) {
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.tick();
        }
    }

    @SubscribeEvent
    public void onTickPost(ServerTickEvent.Post event) {
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.tick();
        }
    }

    @SubscribeEvent
    public void onCommands(RegisterCommandsEvent event) {
        NeoForgePlatform.captureDispatcher(event.getDispatcher());
        PlayerLatencyNeoForgeCommands.register(event.getDispatcher());
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.permissionGate().install(event.getDispatcher());
        }
    }
}
