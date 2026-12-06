package com.yuan.cenotaph.mods;

import com.yuan.cenotaph.agent.CenotaphEarlyAgent;
import com.yuan.cenotaph.core.CenotaphConfig;
import com.yuan.cenotaph.core.ExtractedMods;
import com.yuan.cenotaph.core.ExtractedPackRegistrar;
import com.yuan.cenotaph.core.ItemRegistrar;
import com.yuan.cenotaph.core.ModListBootstrap;
import com.yuan.cenotaph.core.ModListReflector;
import com.yuan.cenotaph.core.ScannedItems;
import com.yuan.cenotaph.log.CenotaphLog;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.RegisterEvent;

/**
 * Cenotaph（衣冠冢）主类 —— @Mod 侧。
 *
 * 拦截在 premain 已由发现层门卫完成（第三方 jar 不进任何模块层，类永不加载）；
 * 本类只负责把 premain 提取出来的资源"变现"：
 *  - 占位物品 + 每 mod 独立创造栏（{@link ItemRegistrar}）；
 *  - 自动启用的资源包（{@link ExtractedPackRegistrar}）；
 *  - mod 列表反射补录 + 隐藏宿主（{@link ModListReflector}）；
 *  - 世界生成占位 codec（{@link com.yuan.cenotaph.core.WorldgenRegistrar}）。
 */
@Mod(CenotaphConfig.MODID)
@Mod.EventBusSubscriber(modid = CenotaphConfig.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public class Cenotaph {

    public Cenotaph() {
        CenotaphLog.activate();
        ExtractedMods.load();
        ExtractedMods.mergeIntoScannedItems();

        String agent = System.getProperty(CenotaphEarlyAgent.PROP_STATUS, "none");
        CenotaphLog.warn("[CenotaphHost] Starting with {} extracted item id(s) (agent={})",
                ScannedItems.ITEMS.size(), agent);
        if ("none".equals(agent) || agent.isEmpty()) {
            CenotaphLog.warn("[CenotaphHost] WARNING: no -javaagent detected — "
                    + "extraction/discovery filters are OFF and this jar behaves as a plain mod. "
                    + "Launch with -javaagent:<path>/cenotaph-1.0.jar to enable it.");
            System.err.println("[Cenotaph] WARNING: no agent detected (interception OFF)");
        }
    }

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        ItemRegistrar.onRegister(event);
    }

    /** 把 premain 提取的资源目录注册成默认启用的资源包（纹理/模型/lang 生效）。 */
    @SubscribeEvent
    public static void onAddPackFinders(net.minecraftforge.event.AddPackFindersEvent event) {
        ExtractedPackRegistrar.onAddPackFinders(event);
    }

    /** ModList 建好之后核验"第三方 mod 确实注册进了 mods loaded/ModList"。 */
    @SubscribeEvent
    public static void onCommonSetup(net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent event) {
        ModListBootstrap.audit();
    }

    /**
     * 加载完成（ModList 已定型）：
     *  1. 把被踢出层的 jar 用提取到的声明补进 ModList（借宿主真实 ModFileInfo，UI 安全）；
     *  2. 按配置把宿主自己从 mod 列表隐藏。
     */
    @SubscribeEvent
    public static void onLoadComplete(net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent event) {
        ModListReflector.injectExtracted();
        if (CenotaphConfig.HIDE_SELF) {
            ModListReflector.hideMod(CenotaphConfig.MODID);
        }
        ModListBootstrap.audit();
    }
}
