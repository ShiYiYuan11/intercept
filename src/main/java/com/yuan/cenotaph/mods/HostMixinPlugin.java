package com.yuan.cenotaph.mods;

import com.yuan.cenotaph.core.ExtractedMods;
import com.yuan.cenotaph.log.CenotaphLog;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;

/**
 * Cenotaph 的 mixin 配置插件 —— 只作为"宿主 mixin config 的入口"，不做任何拦截。
 *
 * 为什么不需要拦截了：第三方 jar 已被 premain 的发现层门卫从 SERVICE/GAME 层剔除
 * （{@code classpath/DiscoveryGate}），它们的类永远不会被加载，mixin config、coremod、
 * SPI、@Mod、native 都无从谈起。这里只需在 mixin 初始化时激活日志并读取 premain 提取结果。
 */
public class HostMixinPlugin implements IMixinConfigPlugin {

    @Override
    public void onLoad(String mixinPackage) {
        CenotaphLog.activate();
        ExtractedMods.load();
        ExtractedMods.mergeIntoScannedItems();
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(java.util.Set<String> myTargets, java.util.Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, org.objectweb.asm.tree.ClassNode targetClass,
                                   String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, org.objectweb.asm.tree.ClassNode targetClass,
                                    String mixinClassName, IMixinInfo mixinInfo) {}
}
