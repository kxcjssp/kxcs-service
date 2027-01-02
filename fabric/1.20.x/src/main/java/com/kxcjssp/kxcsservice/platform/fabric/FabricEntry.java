package com.kxcjssp.kxcsservice.platform.fabric;

import com.kxcjssp.kxcsservice.platform.EntrySupport;
import net.fabricmc.api.ModInitializer;

/** Fabric 薄入口：只依赖 Fabric Loader 的稳定接口，具体实现按 MC 版本反射选择。 */
public final class FabricEntry implements ModInitializer {
    @Override
    public void onInitialize() {
        EntrySupport.dispatch("fabric");
    }
}
