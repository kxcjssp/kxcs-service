package com.yanchi.playerlatency.neoforge;

import com.mojang.logging.LogUtils;
import com.yanchi.playerlatency.core.LatencyService;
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
    public static final String MODID = "playerlatency";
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
        if (event.getEntity() instanceof ServerPlayer sp) {
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onJoin(sp, sp.getUUID(), sp.getScoreboardName());
            }
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onQuit(sp.getUUID());
            }
        }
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
        PlayerLatencyNeoForgeCommands.register(event.getDispatcher());
    }
}
