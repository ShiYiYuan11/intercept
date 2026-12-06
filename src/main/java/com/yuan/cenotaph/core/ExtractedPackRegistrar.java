package com.yuan.cenotaph.core;

import com.yuan.cenotaph.log.CenotaphLog;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraftforge.event.AddPackFindersEvent;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 把 premain 阶段提取出来的资源目录，注册成**默认启用**的资源包。
 *
 * 目的：占位物品不再是紫黑块 —— 第三方 jar 里的 `assets/<modid>/models|textures|lang` 已被
 * `EarlyExtractor` 复制到 `config/cenotaph/pack/`，这里让它以资源包形式生效。
 *
 * 自动启用靠两点（缺一不可）：
 *  1. {@code PackSource.BUILT_IN}：其 {@code alwaysSelect} 为 true，不依赖 options.txt 的选择列表；
 *  2. {@code Pack.readMetaAndCreate(..., required = true, ...)}：required 包不可被关闭。
 * 位置用 {@link Pack.Position#TOP}，保证优先于原版/其它包。
 *
 * 时序：{@code AddPackFindersEvent}（MOD 总线，客户端资源加载阶段）—— 晚于 premain 提取，
 * 早于资源管理器构建，正好。
 */
public final class ExtractedPackRegistrar {

    public static final String PACK_ID = "cenotaph_extracted";

    private ExtractedPackRegistrar() {}

    public static void onAddPackFinders(AddPackFindersEvent event) {
        try {
            if (event.getPackType() != PackType.CLIENT_RESOURCES) return;
            String dir = System.getProperty(EarlyPackPaths.PROP_PACK, "");
            if (dir.isBlank()) {
                CenotaphLog.warn("[CenotaphHost] pack: no extracted pack dir (agent not launched?) — textures stay black-box");
                return;
            }
            Path root = Path.of(dir);
            if (!Files.isDirectory(root.resolve("assets"))) {
                CenotaphLog.warn("[CenotaphHost] pack: {} has no assets/, skip", root);
                return;
            }
            event.addRepositorySource(consumer -> {
                try {
                    Pack pack = Pack.readMetaAndCreate(
                            PACK_ID,
                            Component.literal("Cenotaph extracted resources"),
                            true,                              // required：不可关闭
                            id -> new PathPackResources(id, root, false),
                            PackType.CLIENT_RESOURCES,
                            Pack.Position.TOP,
                            PackSource.BUILT_IN);              // always-select
                    if (pack != null) {
                        consumer.accept(pack);
                        CenotaphLog.warn("[CenotaphHost] pack: registered '{}' (required, TOP, always-selected) from {}",
                                PACK_ID, root);
                        System.err.println("[Cenotaph] resource pack registered: " + root);
                    } else {
                        CenotaphLog.warn("[CenotaphHost] pack: readMetaAndCreate returned null for {}", root);
                    }
                } catch (Throwable t) {
                    CenotaphLog.error("[CenotaphHost] pack registration failed (fail-open)", t);
                }
            });
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] AddPackFinders handling failed (fail-open)", t);
        }
    }

    /** 延迟常量：避免 premain 阶段加载带 MC 类型的类。 */
    private static final class EarlyPackPaths {
        static final String PROP_PACK = "cenotaph.extract.pack";
    }
}
