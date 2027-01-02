package com.kxcjssp.kxcsservice.platform;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * 全版本单 jar 的 Mixin 守卫：每个 Mixin 配置只对当前加载器与当前 MC 版本线对应的 Mixin 类生效。
 * 该插件在 Mixin 配置加载早期执行，只使用纯 JDK 反射探测（见 EntrySupport）。
 */
public final class MixinVersionPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        try {
            String loader = EntrySupport.currentLoader();
            String line = EntrySupport.versionLine();
            if (line.isEmpty()) {
                return false;
            }
            // NeoForge 1.20.1 复用 Forge 1.20.x 的入口与 Mixin
            if ("neoforge".equals(loader) && "v1_20".equals(line)) {
                loader = "forge";
            }
            String prefix = "com.kxcjssp.kxcsservice.platform." + loader + "." + line + ".mixin.";
            return mixinClassName != null && mixinClassName.startsWith(prefix);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
