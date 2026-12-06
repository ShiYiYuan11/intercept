package com.yuan.cenotaph.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Cenotaph 的少量配置。设计上**没有**"拦截开关"——拦截只有一处（发现层门卫），
 * 是否启用完全取决于是否用 `-javaagent` 启动。
 */
public final class CenotaphConfig {

    public static final String MODID = "cenotaph";

    /** 总开关：false 时不提取、不注册（jar 退化成普通 mod） */
    public static final boolean RESOURCE_ONLY = Boolean.parseBoolean(
            System.getProperty("cenotaph.resourceOnly", "true"));

    /** 是否把宿主自己从 mod 列表隐藏 */
    public static final boolean HIDE_SELF = Boolean.parseBoolean(
            System.getProperty("cenotaph.hideSelf", "true"));

    /** 显式放行的 mod（不放行就提取+踢出层） */
    private static final Set<String> KEEP_MODS = parseSet("cenotaph.keepMods");

    /** 占位物品 tooltip 文本（红色） */
    public static final String TOOLTIP =
            System.getProperty("cenotaph.tooltip", "陷入了时间的牢笼");

    private CenotaphConfig() {}

    public static boolean isKeepMod(String modid) {
        return modid != null && KEEP_MODS.contains(modid);
    }

    private static Set<String> parseSet(String key) {
        String val = System.getProperty(key, "");
        if (val == null || val.isBlank()) return new HashSet<>();
        return Arrays.stream(val.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }
}
