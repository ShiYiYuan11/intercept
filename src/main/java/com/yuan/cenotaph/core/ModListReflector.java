package com.yuan.cenotaph.core;

import com.yuan.cenotaph.log.CenotaphLog;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ModList 反射操作 —— **拷贝集合 → 改拷贝 → 整体替换字段**（绝不在 Forge 遍历原集合时原地增删）。
 *
 * 两个能力：
 *  1. {@link #injectMissingFromLoadingModList()}：把 Forge **没有**放进 ModList 的第三方 mod 补进去。
 *     补的是 {@link LoadingModList} 里**真实**的 {@link IModInfo}/{@link IModFileInfo}（Forge 已经解析过
 *     mods.toml），因此 {code ModListScreen} 对 {@code getOwningFile()} 的 {@code (ModFileInfo)} 强转、
 *     {@code getConfig()} 调用都安全 —— 绝不构造伪造的 IModInfo。
 *  2. {@link #hideMod(String)}：把指定 mod（默认是宿主自己）从 mod 列表里摘掉，
 *     实现"用户只看见被提取资源的那些 mod"。
 *
 * 调用时机：{@code FMLLoadCompleteEvent}（ModList 已建好、{@code setLoadedMods} 已执行，
 * 且不在 Forge 的事件分发循环内部持有这些集合的迭代器）。
 */
public final class ModListReflector {

    private ModListReflector() {}

    // ==================== 补录 ====================

    /**
     * 用提取到的 mods.toml 声明，把 ModList 里**缺失**的第三方 mod 补进去。
     *
     * 用的 {@link ExtractedModInfo} 以**宿主自己的真实 ModFileInfo** 作为 owningFile —— 保证
     * {@code ModListScreen} 的 {@code (ModFileInfo) getOwningFile()} 强转与 {@code getConfig()} 调用安全。
     *
     * @return 补录数量
     */
    public static int injectExtracted() {
        try {
            ModList modList = ModList.get();
            if (modList == null) return 0;
            net.minecraftforge.forgespi.language.IModFileInfo own = modList.getModFileById(CenotaphConfig.MODID);
            if (!(own instanceof net.minecraftforge.fml.loading.moddiscovery.ModFileInfo ownFile)) {
                CenotaphLog.warn("[CenotaphHost] modlist inject: own ModFileInfo unavailable, skip");
                return 0;
            }
            List<IModInfo> live = modList.getMods();
            if (live == null) return 0;
            java.util.Set<String> present = new java.util.HashSet<>();
            for (IModInfo info : live) {
                if (info != null) present.add(info.getModId());
            }

            List<IModInfo> add = new ArrayList<>();
            List<ModContainer> addContainers = new ArrayList<>();
            Map<String, ModContainer> addIndexed = new LinkedHashMap<>();
            for (String modid : ExtractedMods.modIds()) {
                if (modid == null || present.contains(modid)) continue;
                if (CenotaphConfig.isKeepMod(modid)) continue;
                ExtractedModInfo info = new ExtractedModInfo(modid,
                        ExtractedMods.displayName(modid),
                        ExtractedMods.description(modid),
                        ExtractedMods.authors(modid),
                        ExtractedMods.version(modid),
                        ownFile);
                add.add(info);
                try {
                    ModContainer container = new InertModContainer(info);
                    addContainers.add(container);
                    addIndexed.put(modid, container);
                } catch (Throwable ignored) {}
                present.add(modid);
            }
            if (add.isEmpty()) return 0;

            appendAndSet(modList, "sortedList", add);
            appendAndSet(modList, "mods", addContainers);
            appendAndSet(modList, "sortedContainers", addContainers);
            putMap(modList, "indexedMods", addIndexed);

            CenotaphLog.warn("[CenotaphHost] modlist inject: +{} extracted mod(s) -> {}",
                    add.size(), add.stream().map(IModInfo::getModId).toList());
            return add.size();
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] modlist inject FAILED (fail-open)", t);
            return 0;
        }
    }

    /** 把 LoadingModList 里未出现在 ModList 里的条目（真实对象）补进 ModList。返回补录数量。 */
    public static int injectMissingFromLoadingModList() {
        try {
            ModList modList = ModList.get();
            LoadingModList loading = LoadingModList.get();
            if (modList == null || loading == null) return 0;

            List<IModInfo> currentInfos = readList(modList, "sortedList");
            List<ModContainer> currentContainers = readList(modList, "mods");
            if (currentInfos == null) return 0;

            java.util.Set<String> present = new java.util.HashSet<>();
            for (IModInfo info : currentInfos) {
                if (info != null) present.add(info.getModId());
            }

            List<IModInfo> addInfos = new ArrayList<>();
            List<ModContainer> addContainers = new ArrayList<>();
            Map<String, ModContainer> addIndexed = new LinkedHashMap<>();
            List<IModFileInfo> addFiles = new ArrayList<>();
            Map<String, IModFileInfo> addFileById = new LinkedHashMap<>();

            for (IModFileInfo fileInfo : loading.getModFiles()) {
                if (fileInfo == null) continue;
                List<IModInfo> mods = fileInfo.getMods();
                if (mods == null) continue;
                boolean anyNew = false;
                for (IModInfo info : mods) {
                    if (info == null) continue;
                    if (present.contains(info.getModId())) continue;
                    if (CenotaphConfig.isKeepMod(info.getModId())) continue;   // 用户显式保留的 mod 由 Forge 自己加载
                    addInfos.add(info);
                    try {
                        ModContainer container = new InertModContainer(info);
                        addContainers.add(container);
                        addIndexed.put(info.getModId(), container);
                    } catch (Throwable ignored) {}
                    present.add(info.getModId());
                    anyNew = true;
                }
                if (anyNew) {
                    addFiles.add(fileInfo);
                    addFileById.put(fileInfo.moduleName(), fileInfo);
                }
            }
            if (addInfos.isEmpty()) return 0;

            // 拷贝后整体替换（不在遍历中原位增删）
            appendAndSet(modList, "sortedList", addInfos);
            appendAndSet(modList, "mods", addContainers);
            appendAndSet(modList, "modFiles", addFiles);
            appendAndSet(modList, "sortedContainers", addContainers);
            putMap(modList, "indexedMods", addIndexed);
            putMap(modList, "fileById", addFileById);

            CenotaphLog.warn("[CenotaphHost] modlist inject: +{} mod(s) -> {}", addInfos.size(),
                    addInfos.stream().map(IModInfo::getModId).toList());
            return addInfos.size();
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] modlist inject FAILED (fail-open)", t);
            return 0;
        }
    }

    // ==================== 隐藏 ====================

    /** 从 ModList 各集合/索引里摘掉指定 mod。返回移除条目数。 */
    public static int hideMod(String modId) {
        try {
            ModList modList = ModList.get();
            if (modList == null) return 0;
            int dropped = 0;
            dropped += dropList(modList, "sortedList", v -> modId.equals(((IModInfo) v).getModId()));
            dropped += dropList(modList, "modFiles", v -> ownsMod((IModFileInfo) v, modId));
            dropped += dropList(modList, "sortedContainers", v -> modId.equals(((ModContainer) v).getModId()));
            dropped += dropList(modList, "mods", v -> modId.equals(((ModContainer) v).getModId()));
            dropped += dropMapKey(modList, "fileById", modId);
            dropped += dropMapKey(modList, "indexedMods", modId);
            if (dropped > 0) {
                CenotaphLog.warn("[CenotaphHost] modlist hide '{}': removed {} entry(ies); now mods={}",
                        modId, dropped, modList.getMods() == null ? -1 : modList.getMods().size());
            }
            return dropped;
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] modlist hide FAILED (fail-open)", t);
            return 0;
        }
    }

    // ==================== 反射工具 ====================

    private static boolean ownsMod(IModFileInfo file, String modId) {
        try {
            for (IModInfo info : file.getMods()) {
                if (info != null && modId.equals(info.getModId())) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> readList(ModList owner, String fieldName) {
        try {
            Object v = field(owner.getClass(), fieldName).get(owner);
            return v instanceof List<?> list ? (List<T>) list : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static void appendAndSet(ModList owner, String fieldName, List<?> add) {
        try {
            Field f = field(owner.getClass(), fieldName);
            Object raw = f.get(owner);
            if (add.isEmpty()) return;
            if (raw == null) {
                // 字段尚未初始化（setLoadedMods 还没跑）→ 不创建，留给下一时机；这里只在非空时替换
                return;
            }
            if (!(raw instanceof Collection<?> col)) return;
            List<Object> copy = new ArrayList<>((Collection<Object>) col);
            copy.addAll(add);
            f.set(owner, copy);
        } catch (Throwable t) {
            CenotaphLog.warn("[CenotaphHost] modlist field {} append skipped: {}", fieldName, t.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private static void putMap(ModList owner, String fieldName, Map<String, ?> add) {
        if (add.isEmpty()) return;
        try {
            Field f = field(owner.getClass(), fieldName);
            Object raw = f.get(owner);
            if (!(raw instanceof Map<?, ?> map)) return;
            Map<Object, Object> copy = new HashMap<>((Map<Object, Object>) map);
            copy.putAll(add);
            f.set(owner, copy);
        } catch (Throwable t) {
            CenotaphLog.warn("[CenotaphHost] modlist field {} put skipped: {}", fieldName, t.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private static int dropList(ModList owner, String fieldName, java.util.function.Predicate<Object> drop) {
        try {
            Field f = field(owner.getClass(), fieldName);
            Object raw = f.get(owner);
            if (!(raw instanceof Collection<?> col) || col.isEmpty()) return 0;
            List<Object> copy = new ArrayList<>((Collection<Object>) col);
            int before = copy.size();
            copy.removeIf(drop);
            if (copy.size() == before) return 0;
            f.set(owner, copy);
            return before - copy.size();
        } catch (Throwable t) {
            CenotaphLog.warn("[CenotaphHost] modlist field {} filter skipped: {}", fieldName, t.toString());
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private static int dropMapKey(ModList owner, String fieldName, String key) {
        try {
            Field f = field(owner.getClass(), fieldName);
            Object raw = f.get(owner);
            if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) return 0;
            Map<Object, Object> copy = new HashMap<>((Map<Object, Object>) map);
            if (copy.remove(key) == null) return 0;
            f.set(owner, copy);
            return 1;
        } catch (Throwable t) {
            CenotaphLog.warn("[CenotaphHost] modlist field {} remove skipped: {}", fieldName, t.toString());
            return 0;
        }
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> c = type;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }
}
