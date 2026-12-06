package com.yuan.cenotaph.core;

import com.yuan.cenotaph.log.CenotaphLog;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;
import net.minecraftforge.registries.RegisterEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 代注册器 —— 把扫描到的第三方物品注册成原版 Item(零逻辑),并为每个第三方 mod 建独立创造栏。
 *
 * 敌人 Java 从未实例化,物品却存在;第三方 assets 不进资源包 → 模型缺失(紫黑块)+ lang
 * 缺失(key 名),但 ModFile 还在 ModList → mod 列表照样显示。名与形俱在,魂已灭。
 *
 * 创造栏标题:直接用第三方 mod 自己的显示名（来自 ModList/ModInfo），不再加"衣冠冢 · "前缀 ——
 * 视觉上与它真身的创造栏一致；取不到显示名时退回 modid。
 *
 * 注意:RegisterEvent 在 Forge 1.20.1 位于 net.minecraftforge.registries 包,实现 IModBusEvent
 * → 走 MOD 总线(@EventBusSubscriber Bus.MOD)。CreativeModeTab 是原版注册表,不是 Forge 注册表
 * → 走 getVanillaRegistry()。
 */
public final class ItemRegistrar {

    private ItemRegistrar() {}

    /** RegisterEvent 入口:ITEMS 占位,CREATIVE_MODE_TAB 建栏,CHUNK_GENERATOR 补世界生成占位 */
    public static void onRegister(RegisterEvent event) {
        if (event.getRegistryKey().equals(ForgeRegistries.Keys.ITEMS)) {
            registerPlaceholderItems(event);
        } else if (event.getRegistryKey().equals(Registries.CREATIVE_MODE_TAB)) {
            registerCenotaphTabs(event);
        } else if (event.getRegistryKey().equals(Registries.CHUNK_GENERATOR)) {
            WorldgenRegistrar.registerPlaceholderChunkGenerators(event);
        }
    }

    /** 代注册:把扫描到的第三方物品注册成占位 Item(零逻辑 + 红色"衣冠冢" tooltip) */
    private static void registerPlaceholderItems(RegisterEvent event) {
        IForgeRegistry<Item> reg = event.getForgeRegistry();
        if (reg == null) return;
        int n = 0;
        int named = 0;
        String sample = null;
        for (String[] pair : ScannedItems.ITEMS) {
            try {
                ResourceLocation key = ResourceLocation.fromNamespaceAndPath(pair[0], pair[1]);
                if (reg.containsKey(key)) continue; // 万一有真身,跳过
                reg.register(key, new PlaceholderItem(new Item.Properties(), pair[0], pair[1]));
                n++;
                String translated = itemNameOf(pair[0], pair[1]);
                if (translated != null) {
                    named++;
                    if (sample == null) sample = pair[0] + ":" + pair[1] + "=" + translated;
                }
            } catch (Throwable ignored) {}
        }
        if (n > 0) {
            CenotaphLog.warn("[CenotaphHost] Registered {} placeholder item(s) ({} named via extracted lang{})",
                    n, named, sample == null ? "" : ", e.g. " + sample);
        }
    }

    /**
     * 占位物品 —— 原版 Item 零逻辑,只加一行红色 tooltip"陷入了时间的牢笼"。
     * 文本可用 -Dcenotaph.tooltip=... 改。
     */
    private static final class PlaceholderItem extends Item {
        private final String modid;
        private final String itemId;

        PlaceholderItem(Properties properties, String modid, String itemId) {
            super(properties);
            this.modid = modid;
            this.itemId = itemId;
        }

        /** 有提取到的 lang 就用真译名（literal），否则保持原版 key 名。 */
        @Override
        public Component getName(ItemStack stack) {
            String name = itemNameOf(modid, itemId);
            return name != null ? Component.literal(name) : super.getName(stack);
        }

        @Override
        public void appendHoverText(ItemStack stack, @Nullable Level level,
                                    List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.literal(CenotaphConfig.TOOLTIP)
                    .withStyle(ChatFormatting.RED));
        }
    }

    /**
     * 独立创造物品栏:每个第三方 mod 一个标签页,放它的占位物品。
     *
     * 标题 = 该 mod 的 displayName（ModList 里那条），没有前缀；title 用 literal 而不是
     * translatable，因为第三方 lang 不进资源包，用 key 会显示成 {@code itemGroup.xxx}。
     */
    private static void registerCenotaphTabs(RegisterEvent event) {
        Registry<CreativeModeTab> tabReg = event.getVanillaRegistry();
        if (tabReg == null) return;

        Map<String, List<String[]>> byMod = new LinkedHashMap<>();
        for (String[] pair : ScannedItems.ITEMS) {
            byMod.computeIfAbsent(pair[0], k -> new ArrayList<>()).add(pair);
        }
        for (Map.Entry<String, List<String[]>> e : byMod.entrySet()) {
            String modid = e.getKey();
            List<String[]> items = e.getValue();
            ResourceLocation tabKey = ResourceLocation.fromNamespaceAndPath(CenotaphConfig.MODID, modid + "_tab");
            if (tabReg.containsKey(tabKey)) continue;

            String title = displayNameOf(modid);
            CreativeModeTab tab = CreativeModeTab.builder()
                    .title(Component.literal(title))
                    .icon(() -> {
                        String[] first = items.get(0);
                        Item it = ForgeRegistries.ITEMS.getValue(
                                ResourceLocation.fromNamespaceAndPath(first[0], first[1]));
                        return it != null ? new ItemStack(it) : new ItemStack(Items.BARRIER);
                    })
                    .displayItems((params, output) -> {
                        for (String[] pair : items) {
                            Item it = ForgeRegistries.ITEMS.getValue(
                                    ResourceLocation.fromNamespaceAndPath(pair[0], pair[1]));
                            if (it != null) output.accept(new ItemStack(it));
                        }
                    })
                    .build();
            Registry.register(tabReg, tabKey, tab);
            CenotaphLog.warn("[CenotaphHost] Registered creative tab '{}' ({}) with {} placeholder item(s)",
                    title, modid, items.size());
        }
    }

    /** 第三方 mod 的显示名：优先 premain 提取的 mods.toml 声明，其次 ModList，最后 modid。 */
    private static String displayNameOf(String modid) {
        String extracted = ExtractedMods.displayName(modid);
        if (extracted != null && !extracted.isBlank()) return extracted;
        try {
            ModContainer container = ModList.get().getModContainerById(modid).orElse(null);
            if (container != null) {
                String name = container.getModInfo().getDisplayName();
                if (name != null && !name.isBlank()) return name;
            }
        } catch (Throwable ignored) {
            // 注册期 ModList 理论上已就绪；失败退回 modid
        }
        return modid;
    }

    /** 物品译名（来自提取到的 lang），没有则 null。 */
    static String itemNameOf(String modid, String item) {
        try {
            return ExtractedMods.itemName(modid, item);
        } catch (Throwable t) {
            return null;
        }
    }
}
