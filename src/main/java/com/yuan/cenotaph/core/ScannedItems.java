package com.yuan.cenotaph.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 扫描到的第三方物品 id 共享池:[modid, itemname]。
 *
 * 写入方:
 *  - mods 模式:HostMixinPlugin.onLoad 遍历第三方 ModFile 时经 {@link ItemScanner} 填。
 *  - classpath 模式:HostModFileFactory 创建第三方 ModFile 时同样可填。
 * 读取方:ItemRegistrar 在 RegisterEvent 里消费(占位物品 + 创造栏)。
 *
 * 无锁:写入发生在加载期主线程扫描阶段,读取发生在注册阶段,天然有序。
 */
public final class ScannedItems {

    public static final List<String[]> ITEMS = new ArrayList<>();

    private ScannedItems() {}
}
