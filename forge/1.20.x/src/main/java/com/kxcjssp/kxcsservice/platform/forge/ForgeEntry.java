package com.kxcjssp.kxcsservice.platform.forge;

import com.kxcjssp.kxcsservice.platform.EntrySupport;
import net.minecraftforge.fml.common.Mod;

/** Forge 薄入口（也用于 NeoForge 1.20.1）：构造签名不引用任何版本特定类型，按 MC 版本反射路由。 */
@Mod("kxcjsspmcservice")
public final class ForgeEntry {
    public ForgeEntry() {
        EntrySupport.dispatch("forge");
    }
}
