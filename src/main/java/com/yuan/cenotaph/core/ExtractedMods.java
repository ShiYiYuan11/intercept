package com.yuan.cenotaph.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yuan.cenotaph.log.CenotaphLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读取 {@code -javaagent} 早期（{@code EarlyExtractor}，premain 阶段）从 mods 目录 jar 里直接提取的清单。
 *
 * 为什么要有这一层：第三方 mod 的 Java 不会加载，所以拿不到它自己的 {@code IModInfo} 类；
 * 而"名字/物品/语言"这些数据在 jar 里都有 —— 在**最高优先级**读文件即可（不执行任何第三方代码），
 * 落盘成 {@code config/cenotaph/extracted.json}，再用系统属性把路径交给 mod 侧。
 *
 * 这里提供:
 *  - {@link #items()}：物品 id（[modid,item]），与 {@code HostMixinPlugin} 扫描结果合并去重；
 *  - {@link #displayName(String)}：mod 声明里的 displayName（创造栏标题用，无前缀）；
 *  - {@link #itemName(String, String)}：从 {@code lang/zh_cn.json} / {@code en_us.json} 取物品译名，
 *    让占位物品显示真名而不是 {@code item.modid.xxx} key。
 */
public final class ExtractedMods {

    public static final String PROP_MANIFEST = "cenotaph.extract.manifest";

    private static final Map<String, Decl> MODS = new LinkedHashMap<>();
    private static final List<String[]> ITEMS = new ArrayList<>();
    private static volatile boolean loaded;

    private ExtractedMods() {}

    public static synchronized void load() {
        if (loaded) return;
        loaded = true;
        String manifestPath = System.getProperty(PROP_MANIFEST, "");
        if (manifestPath.isBlank()) {
            // 没走 agent / 没提取到 → 正常（退化为旧行为）
            return;
        }
        try {
            Path p = Path.of(manifestPath);
            if (!Files.isRegularFile(p)) {
                CenotaphLog.warn("[CenotaphHost] extracted manifest not found: {}", p);
                return;
            }
            String json = Files.readString(p, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonArray mods = root.getAsJsonArray("mods");
            if (mods == null) return;
            int langCount = 0;
            for (JsonElement el : mods) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String modid = str(o, "modid");
                if (modid == null || modid.isBlank()) continue;
                Decl d = new Decl(modid);
                d.version = str(o, "version");
                d.name = str(o, "name");
                d.description = str(o, "description");
                d.authors = str(o, "authors");

                JsonArray items = o.getAsJsonArray("items");
                if (items != null) {
                    for (JsonElement it : items) {
                        if (it.isJsonPrimitive()) d.items.add(it.getAsString());
                    }
                }
                JsonObject lang = o.getAsJsonObject("lang");
                if (lang != null) {
                    for (String langKey : lang.keySet()) {
                        JsonObject entries = lang.getAsJsonObject(langKey);
                        if (entries == null) continue;
                        Map<String, String> m = new LinkedHashMap<>();
                        for (String k : entries.keySet()) {
                            m.put(k, entries.get(k).getAsString());
                        }
                        d.langs.put(langKey, m);
                        langCount += m.size();
                    }
                }
                MODS.put(modid, d);
            }
            mergeItems();
            CenotaphLog.warn("[CenotaphHost] extracted declarations: {} mod(s), {} item(s), {} lang entrie(s); manifest={}",
                    MODS.size(), ITEMS.size(), langCount, p);
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] ExtractedMods.load FAILED (falling back to jar scanning)", t);
        }
    }

    /** 已提取声明的 mod 数量 */
    public static int modCount() {
        return MODS.size();
    }

    /** 已提取声明的 modid 列表（ModList 审计用） */
    public static java.util.List<String> modIds() {
        return new ArrayList<>(MODS.keySet());
    }

    /** 合并后的物品列表（manifest + 扫描，去重） */
    public static List<String[]> items() {
        return ITEMS;
    }

    /** mod 声明的 displayName；没有则 null（调用方回退 modid/ModList） */
    public static String displayName(String modid) {
        Decl d = MODS.get(modid);
        if (d == null || d.name == null || d.name.isBlank()) return null;
        return d.name;
    }

    public static String version(String modid) {
        Decl d = MODS.get(modid);
        return d == null ? null : d.version;
    }

    public static String description(String modid) {
        Decl d = MODS.get(modid);
        return d == null ? null : d.description;
    }

    public static String authors(String modid) {
        Decl d = MODS.get(modid);
        return d == null ? null : d.authors;
    }

    /** 物品译名（优先 zh_cn，其次 en_us），没有则 null。 */
    public static String itemName(String modid, String item) {
        Decl d = MODS.get(modid);
        if (d == null) return null;
        for (String lang : new String[]{"zh_cn", "en_us"}) {
            Map<String, String> m = d.langs.get(lang);
            if (m == null) continue;
            for (String key : new String[]{
                    "item." + modid + "." + item,
                    "block." + modid + "." + item,
                    "item." + modid + "." + item + ".name"}) {
                String v = m.get(key);
                if (v != null && !v.isBlank()) return v;
            }
        }
        return null;
    }

    /** 把提取出的物品并入 {@link ScannedItems}（去重，保留先到者）。 */
    private static synchronized void mergeItems() {
        List<String[]> target = ScannedItems.ITEMS;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String[] p : target) {
            if (p != null && p.length >= 2) seen.add(p[0] + "\u0000" + p[1]);
        }
        for (Decl d : MODS.values()) {
            for (String item : d.items) {
                String key = d.modid + "\u0000" + item;
                if (seen.add(key)) {
                    target.add(new String[]{d.modid, item});
                }
            }
        }
        ITEMS.clear();
        ITEMS.addAll(target);
    }

    /** 让 ExtractedMods 的清单先进入 ScannedItems（在 HostMixinPlugin 扫描之前调用）。 */
    public static synchronized void mergeIntoScannedItems() {
        mergeItems();
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static final class Decl {
        final String modid;
        String version = "";
        String name = "";
        String description = "";
        String authors = "";
        final List<String> items = new ArrayList<>();
        final Map<String, Map<String, String>> langs = new LinkedHashMap<>();

        Decl(String modid) {
            this.modid = modid;
        }
    }
}
