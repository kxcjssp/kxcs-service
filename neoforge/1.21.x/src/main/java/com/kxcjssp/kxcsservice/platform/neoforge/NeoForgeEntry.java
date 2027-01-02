package com.kxcjssp.kxcsservice.platform.neoforge;

import com.kxcjssp.kxcsservice.platform.EntrySupport;
import net.neoforged.fml.common.Mod;

/** NeoForge 1.21+ 薄入口：按 MC 版本反射路由到 platform.neoforge.v1_21 / v26。 */
@Mod("kxcjsspmcservice")
public final class NeoForgeEntry {
    public NeoForgeEntry() {
        EntrySupport.dispatch("neoforge");
    }
}
