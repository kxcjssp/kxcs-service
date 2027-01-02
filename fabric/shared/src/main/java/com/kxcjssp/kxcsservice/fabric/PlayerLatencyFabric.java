package com.kxcjssp.kxcsservice.fabric;

import com.kxcjssp.kxcsservice.core.LatencyService;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PlayerLatencyFabric implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("PlayerLatency");

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(server ->
                LatencyService.start(new FabricPlatform(server, FabricLoader.getInstance().getConfigDir(), LOGGER)));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> LatencyService.stop());
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.onServerStarted();
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            LatencyService svc = LatencyService.peek();
            if (svc == null) {
                return;
            }
            ServerPlayer player = handler.player;
            svc.onJoin(player, player.getUUID(), player.getScoreboardName());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            LatencyService svc = LatencyService.peek();
            if (svc == null) {
                return;
            }
            svc.onQuit(handler.player.getUUID());
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            LatencyService s = LatencyService.peek();
            if (s != null) {
                s.tick();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            LatencyService s = LatencyService.peek();
            if (s != null) {
                s.tick();
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            FabricPlatform.captureDispatcher(dispatcher);
            PlayerLatencyCommands.register(dispatcher);
            LatencyService svc = LatencyService.peek();
            if (svc != null) {
                svc.permissionGate().install(dispatcher);
            }
        });
    }
}
