package com.yuan.cenotaph.core;

import com.yuan.cenotaph.log.CenotaphLog;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;

import java.util.List;

/**
 * "mods loaded / ModList" 注册审计。
 *
 * 当前架构：premain 的发现层门卫把第三方 jar 从 SERVICE/GAME 层剔除，它们不会产生真实
 * ModFile/ModInfo；mod 列表里的条目由 {@link ModListReflector} 用提取到的声明补进去。
 * 本类只做**核验与日志**，确认补录结果（显示名/版本/容器状态）。
 */
public final class ModListBootstrap {

    private ModListBootstrap() {}

    /** 记录每个已拦截 mod 在 ModList 中的注册状态。 */
    public static void audit() {
        try {
            ModList list = ModList.get();
            if (list == null) return;
            int present = 0;
            int missing = 0;
            StringBuilder sb = new StringBuilder();
            for (String modid : ExtractedMods.modIds()) {
                ModContainer container = list.getModContainerById(modid).orElse(null);
                if (container == null) {
                    missing++;
                    sb.append(" MISSING:").append(modid);
                    continue;
                }
                present++;
                sb.append(' ').append(modid)
                        .append("=(").append(container.getModInfo().getDisplayName())
                        .append('/').append(container.getModInfo().getVersion())
                        .append('/').append(container.getCurrentState())
                        .append(')');
            }
            CenotaphLog.warn("[CenotaphHost] modlist audit: {} registered, {} missing ->{}",
                    present, missing, sb);
            if (missing > 0) {
                CenotaphLog.warn("[CenotaphHost] modlist audit: missing entries are jars Forge refused to load "
                        + "(broken mods.toml/deps); they are still extracted (items/lang) but not listed.");
            }
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] modlist audit FAILED", t);
        }
    }

    /** 已注册 mod 的 id 列表（诊断用） */
    public static List<String> registeredIds() {
        try {
            ModList list = ModList.get();
            if (list == null) return List.of();
            return list.getMods().stream().map(info -> info.getModId()).toList();
        } catch (Throwable t) {
            return List.of();
        }
    }
}
