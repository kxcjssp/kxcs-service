package com.kxcjssp.kxcsservice.forge;

import com.mojang.logging.LogUtils;
import com.kxcjssp.kxcsservice.core.LatencyService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

/**
 * NeoForge 1.20.x 入口（与 Forge 1.20.x 同源，但编译环境使用 SRG 成员名，故单独保留一份）。
 */
@Mod("kxcjsspmcservice")
public class PlayerLatencyForge {
    public static final String MODID = "kxcjsspmcservice";
    private static final Logger LOGGER = LogUtils.getLogger();

    public PlayerLatencyForge(FMLJavaModLoadingContext context) {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        LatencyService.start(new ForgePlatform(event.getServer(), FMLPaths.CONFIGDIR.get(), LOGGER));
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
                svc.onJoin(sp, sp.m_20148_(), sp.m_6302_());
            }
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onQuit(sp.m_20148_());
            }
        }
    }

    @SubscribeEvent
    public void onTick(TickEvent.ServerTickEvent event) {
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.tick();
        }
    }

    @SubscribeEvent
    public void onCommands(RegisterCommandsEvent event) {
        PlayerLatencyForgeCommands.register(event.getDispatcher());
    }
}
