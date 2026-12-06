package com.yuan.cenotaph.core;

import com.yuan.cenotaph.log.CenotaphLog;

import java.nio.file.Path;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 静态物品扫描器 —— 只读第三方 jar 的 {@code assets/{modid}/models/item/*.json} 文件名。
 *
 * 这是 Minecraft 物品模型的硬约定(普通物品与方块物品的模型都在这里)。
 * 只读文件名、不加载任何类、不触发 native → 安全。动态模型/自定义 IRenderer 的物品
 * 没有独立 json,会漏(可接受,覆盖 90%+)。
 */
public final class ItemScanner {

    private ItemScanner() {}

    /**
     * 扫描一个 jar 里某个 modid 的物品模型,追加 [modid, itemname] 到 out。
     *
     * @return 本次扫描到的数量
     */
    public static int scan(Path jarPath, String modid, List<String[]> out) {
        int count = 0;
        if (jarPath == null || modid == null) return 0;
        // dev 环境里 Forge 自己的 ModFile 可能把路径写成 "/"（非普通文件）→ 跳过
        try {
            if (!java.nio.file.Files.isRegularFile(jarPath)) return 0;
        } catch (Throwable t) {
            return 0;
        }
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            String prefix = "assets/" + modid + "/models/item/";
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String name = e.getName();
                if (name.startsWith(prefix) && name.endsWith(".json")) {
                    String item = name.substring(prefix.length(), name.length() - 5);
                    if (!item.isEmpty() && !item.contains("/")) { // 排除子目录/特殊模型
                        out.add(new String[]{modid, item});
                        count++;
                    }
                }
            }
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] scanItemModels failed for " + modid + " (" + jarPath + ")", t);
        }
        return count;
    }
}
