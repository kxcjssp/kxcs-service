package com.kxcjssp.kxcsservice.forge;

import com.mojang.logging.LogUtils;
import com.kxcjssp.kxcsservice.core.LatencyService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

@Mod(PlayerLatencyForge.MODID)
public final class PlayerLatencyForge {
    public static final String MODID = "kxcjsspmcservice";
    private static final Logger LOGGER = LogUtils.getLogger();

    public PlayerLatencyForge(FMLJavaModLoadingContext context) {
        ServerStartingEvent.BUS.addListener(this::onServerStarting);
        ServerStartedEvent.BUS.addListener(this::onServerStarted);
        ServerStoppingEvent.BUS.addListener(this::onServerStopping);
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(this::onLogin);
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(this::onLogout);
        TickEvent.ServerTickEvent.Pre.BUS.addListener(this::onTick);
        TickEvent.ServerTickEvent.Post.BUS.addListener(this::onTick);
        RegisterCommandsEvent.BUS.addListener(this::onCommands);
    }

    private void onServerStarting(ServerStartingEvent event) {
        LatencyService.start(new ForgePlatform(event.getServer(), FMLPaths.CONFIGDIR.get(), LOGGER));
    }

    private void onServerStarted(ServerStartedEvent event) {
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.onServerStarted();
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        LatencyService.stop();
    }

    private void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onJoin(sp, sp.getUUID(), sp.getScoreboardName());
            }
        }
    }

    private void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onQuit(sp.getUUID());
            }
        }
    }

    private void onTick(TickEvent.ServerTickEvent event) {
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.tick();
        }
    }

    private void onCommands(RegisterCommandsEvent event) {
        ForgePlatform.captureDispatcher(event.getDispatcher());
        PlayerLatencyForgeCommands.register(event.getDispatcher());
        LatencyService svc = LatencyService.peek();
        if (svc != null) {
            svc.permissionGate().install(event.getDispatcher());
        }
    }
}
