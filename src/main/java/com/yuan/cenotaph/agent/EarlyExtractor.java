package com.yuan.cenotaph.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 最高优先级资源提取 —— 在 **premain**（JVM 启动最早阶段，Forge 尚未扫描 mods）直接读 mods 目录里的
 * 第三方 jar，提取三类东西：
 *
 *  1. **mod 声明**：{@code META-INF/mods.toml}（modId / version / displayName / description / authors）；
 *  2. **资源**：{@code assets/<modid>/**}（models / textures / blockstates / sounds / lang …）
 *     复制到一个独立资源包目录（含 pack.mcmeta），供后续启用；
 *  3. **语言文件**：{@code assets/<modid>/lang/en_us.json}、{@code zh_cn.json} → 物品显示名，
 *     不需要等 Forge 加载该 mod、也不需要它进资源包（物品名用 literal 直接给出）。
 *
 * 产出（全部落在 gameDir 下，跨 classloader 用**系统属性**告知 mod 侧）：
 *  - {@code config/cenotaph/extracted.json}  提取清单（mod 声明 + 物品 id + lang 子集）
 *  - {@code config/cenotaph/pack/}            可被注册成资源包的目录（assets + pack.mcmeta）
 *  - 系统属性 {@link #PROP_MANIFEST} / {@link #PROP_PACK}
 *
 * 为什么放在 premain：此时没有任何 Forge/MC 类被加载，读 jar 只是**纯文件 IO**，不会触发任何第三方
 * 代码（不加载类、不执行 native）；也不需要先判断"谁是 Minecraft"——只看 mods 目录，
 * 真 MC/Forge 永远不在这个目录里。
 *
 * ⚠ 只用 java.base（premain 阶段 log4j/Forge 都不可用），日志走 stderr + 清单落盘。
 */
public final class EarlyExtractor {

    public static final String PROP_MANIFEST = "cenotaph.extract.manifest";
    public static final String PROP_PACK = "cenotaph.extract.pack";

    private static final String OWN_MODID = "cenotaph";

    private static volatile boolean done;

    private EarlyExtractor() {}

    public static synchronized void run() {
        if (done) return;
        done = true;
        try {
            Path gameDir = gameDir();
            Path modsDir = gameDir.resolve("mods");
            if (!Files.isDirectory(modsDir)) {
                Path cwdMods = Path.of(System.getProperty("user.dir", ".")).resolve("mods");
                if (Files.isDirectory(cwdMods)) modsDir = cwdMods;
            }
            if (!Files.isDirectory(modsDir)) {
                System.err.println("[Cenotaph] extract: mods dir not found (" + modsDir + ")");
                return;
            }

            Path outDir = gameDir.resolve("config").resolve("cenotaph");
            Path packDir = outDir.resolve("pack");
            Files.createDirectories(packDir);

            List<JarInfo> jars = new ArrayList<>();
            List<Path> files = new ArrayList<>();
            try (var stream = Files.list(modsDir)) {
                stream.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                        .sorted()
                        .forEach(files::add);
            }

            long t0 = System.currentTimeMillis();
            int assetFiles = 0;
            Set<String> skipJars = new LinkedHashSet<>();
            for (Path jarPath : files) {
                try {
                    JarInfo info = scan(jarPath, packDir);
                    if (info != null) {
                        jars.add(info);
                        assetFiles += info.copiedAssets;
                        skipJars.add(jarPath.getFileName().toString().toLowerCase(Locale.ROOT));
                    }
                } catch (Throwable t) {
                    System.err.println("[Cenotaph] extract: " + jarPath.getFileName() + " FAILED: " + t);
                }
            }

            // 发布"需要从 Forge 各层剔除的 jar"名单（发现层门卫读取；keepMods 不列入）
            System.setProperty("cenotaph.skipJars",
                    skipJars.isEmpty() ? "" : ("|" + String.join("|", skipJars) + "|"));

            writePackMeta(packDir);
            Path manifest = outDir.resolve("extracted.json");
            writeManifest(manifest, packDir, jars);

            System.setProperty(PROP_MANIFEST, manifest.toAbsolutePath().toString());
            System.setProperty(PROP_PACK, packDir.toAbsolutePath().toString());
            System.err.println("[Cenotaph] extract: " + jars.size() + " mod jar(s), " + assetFiles
                    + " asset file(s) -> " + packDir
                    + " (" + (System.currentTimeMillis() - t0) + "ms)");
            System.err.println("[Cenotaph] skip (leave all layers): " + skipJars.size() + " jar(s)");
        } catch (Throwable t) {
            System.err.println("[Cenotaph] extract FAILED (fail-open): " + t);
        }
    }

    // ==================== 单个 jar ====================

    private static final class JarInfo {
        String modid;
        String version = "";
        String name = "";
        String description = "";
        String authors = "";
        final List<String> items = new ArrayList<>();
        final Map<String, Map<String, String>> langs = new LinkedHashMap<>();
        int copiedAssets;
    }

    private static JarInfo scan(Path jarPath, Path packDir) throws IOException {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry tomlEntry = jar.getJarEntry("META-INF/mods.toml");
            if (tomlEntry == null) return null;

            String toml = new String(readAll(jar.getInputStream(tomlEntry)), StandardCharsets.UTF_8);
            Map<String, String> decl = parseModsToml(toml);
            String modid = decl.get("modId");
            if (modid == null || modid.isBlank()) return null;
            if (OWN_MODID.equals(modid)) return null;
            if (isKept(modid)) return null;   // 用户显式保留的 mod：不提取、不剔除

            JarInfo info = new JarInfo();
            info.modid = modid;
            info.version = decl.getOrDefault("version", "");
            info.name = decl.getOrDefault("displayName", modid);
            info.description = decl.getOrDefault("description", "");
            info.authors = decl.getOrDefault("authors", "");

            String itemPrefix = "assets/" + modid + "/models/item/";
            String langPrefix = "assets/" + modid + "/lang/";
            String assetPrefix = "assets/" + modid + "/";

            Set<String> seenItems = new LinkedHashSet<>();
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String n = e.getName();
                if (e.isDirectory()) continue;

                if (n.startsWith(itemPrefix) && n.endsWith(".json")) {
                    String item = n.substring(itemPrefix.length(), n.length() - 5);
                    if (!item.isEmpty() && !item.contains("/")) seenItems.add(item);
                } else if (n.startsWith(langPrefix) && n.endsWith(".json")) {
                    String lang = n.substring(langPrefix.length(), n.length() - 5);
                    if ("en_us".equals(lang) || "zh_cn".equals(lang)) {
                        try {
                            Map<String, String> map = parseSimpleJsonStrings(
                                    new String(readAll(jar.getInputStream(e)), StandardCharsets.UTF_8));
                            if (!map.isEmpty()) info.langs.put(lang, map);
                        } catch (Throwable ignored) {}
                    }
                }

                if (n.startsWith(assetPrefix) && !n.endsWith("/")) {
                    // 复制资源（保持相对路径）
                    Path target = packDir.resolve(n);
                    Files.createDirectories(target.getParent());
                    try (InputStream in = jar.getInputStream(e)) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    info.copiedAssets++;
                }
            }
            // 物品清单：优先**代码级扫描**（DeferredRegister.register 的字符串常量 = 真的注册名），
            // 拿不到（老式 Registry.register / 动态注册）才退回 models/item/*.json（会混入 air/bowl 这类
            // 只作 parent 引用的模型名）。
            List<String[]> codeItems = new ArrayList<>();
            try {
                com.yuan.cenotaph.core.ItemCodeScanner.scan(jarPath, modid, codeItems);
            } catch (Throwable ignored) {
                // ASM 不可用等 → 退回模型扫描
            }
            if (!codeItems.isEmpty()) {
                for (String[] pair : codeItems) info.items.add(pair[1]);
            } else {
                info.items.addAll(seenItems);
            }
            return info;
        }
    }

    // ==================== mods.toml（极简解析：只取声明字段） ====================

    static Map<String, String> parseModsToml(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        boolean inMods = false;
        String[] lines = text.split("\\R", -1);

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#")) continue;

            if (line.startsWith("[[")) {
                inMods = line.replace(" ", "").startsWith("[[mods]]");
                continue;
            }
            if (line.startsWith("[")) {
                inMods = false;
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String rest = line.substring(eq + 1).trim();

            // 多行三引号
            if (rest.startsWith("'''") || rest.startsWith("\"\"\"")) {
                String triple = rest.substring(0, 3);
                String body = rest.substring(3);
                if (body.contains(triple)) {
                    out.put(key, body.substring(0, body.indexOf(triple)).trim());
                } else {
                    StringBuilder sb = new StringBuilder(body);
                    while (++i < lines.length) {
                        sb.append('\n').append(lines[i]);
                        if (lines[i].contains(triple)) break;
                    }
                    String v = sb.toString();
                    int end = v.indexOf(triple);
                    out.put(key, (end >= 0 ? v.substring(0, end) : v).trim());
                }
                continue;
            }

            // 单行带引号（注意行尾 # 注释）
            if (rest.startsWith("\"") || rest.startsWith("'")) {
                char q = rest.charAt(0);
                StringBuilder sb = new StringBuilder();
                boolean esc = false;
                for (int j = 1; j < rest.length(); j++) {
                    char c = rest.charAt(j);
                    if (esc) {
                        sb.append(c);
                        esc = false;
                        continue;
                    }
                    if (c == '\\' && q == '"') {
                        esc = true;
                        continue;
                    }
                    if (c == q) break;
                    sb.append(c);
                }
                if (inMods || "license".equals(key) || "modLoader".equals(key) || "loaderVersion".equals(key)) {
                    out.put(key, sb.toString());
                }
                continue;
            }

            // 裸值：去掉行内注释
            int hash = rest.indexOf('#');
            if (hash >= 0) rest = rest.substring(0, hash);
            if (inMods) out.put(key, rest.trim());
        }
        return out;
    }

    // ==================== 极简 JSON 字符串表解析（lang 文件） ====================

    static Map<String, String> parseSimpleJsonStrings(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        int i = 0;
        int n = json.length();
        String lastKey = null;
        while (i < n) {
            // 找 key
            int kq = json.indexOf('"', i);
            if (kq < 0) break;
            int kqEnd = findStringEnd(json, kq + 1);
            if (kqEnd < 0) break;
            String key = unescape(json.substring(kq + 1, kqEnd));
            int colon = json.indexOf(':', kqEnd);
            if (colon < 0) break;
            int vq = json.indexOf('"', colon);
            if (vq < 0) break;
            int vqEnd = findStringEnd(json, vq + 1);
            if (vqEnd < 0) break;
            String value = unescape(json.substring(vq + 1, vqEnd));
            out.put(key, value);
            i = vqEnd + 1;
        }
        return out;
    }

    private static int findStringEnd(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '"') return i;
        }
        return -1;
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char d = s.charAt(++i);
                switch (d) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    default -> sb.append(d);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ==================== 输出 ====================

    private static void writePackMeta(Path packDir) throws IOException {
        String meta = "{\n  \"pack\": {\n    \"description\": \"Cenotaph extracted resources\",\n    \"pack_format\": 15\n  }\n}\n";
        Files.writeString(packDir.resolve("pack.mcmeta"), meta, StandardCharsets.UTF_8);
    }

    private static void writeManifest(Path manifest, Path packDir, List<JarInfo> jars) throws IOException {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\n");
        sb.append("  \"pack\": ").append(quote(packDir.toAbsolutePath().toString())).append(",\n");
        sb.append("  \"mods\": [\n");
        for (int i = 0; i < jars.size(); i++) {
            JarInfo j = jars.get(i);
            sb.append("    {\n");
            sb.append("      \"modid\": ").append(quote(j.modid)).append(",\n");
            sb.append("      \"version\": ").append(quote(j.version)).append(",\n");
            sb.append("      \"name\": ").append(quote(j.name)).append(",\n");
            sb.append("      \"description\": ").append(quote(j.description)).append(",\n");
            sb.append("      \"authors\": ").append(quote(j.authors)).append(",\n");
            sb.append("      \"items\": [");
            for (int k = 0; k < j.items.size(); k++) {
                if (k > 0) sb.append(',');
                sb.append(quote(j.items.get(k)));
            }
            sb.append("],\n");
            sb.append("      \"lang\": {");
            boolean firstLang = true;
            for (Map.Entry<String, Map<String, String>> le : j.langs.entrySet()) {
                if (!firstLang) sb.append(',');
                firstLang = false;
                sb.append('\n').append("        ").append(quote(le.getKey())).append(": {");
                boolean firstEntry = true;
                for (Map.Entry<String, String> e : le.getValue().entrySet()) {
                    if (!firstEntry) sb.append(',');
                    firstEntry = false;
                    sb.append('\n').append("          ").append(quote(e.getKey())).append(": ").append(quote(e.getValue()));
                }
                sb.append('\n').append("        }");
            }
            if (!j.langs.isEmpty()) sb.append('\n').append("      ");
            sb.append("}\n");
            sb.append("    }").append(i + 1 < jars.size() ? "," : "").append('\n');
        }
        sb.append("  ]\n}\n");
        Files.writeString(manifest, sb.toString(), StandardCharsets.UTF_8);
    }

    private static String quote(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream input = in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = input.read(chunk)) >= 0) buf.write(chunk, 0, n);
            return buf.toByteArray();
        }
    }

    // ==================== keepMods ====================

    /** -Dcenotaph.keepMods 里的 mod：保留给 Forge 正常加载，不提取也不踢出层。 */
    private static boolean isKept(String modid) {
        String raw = System.getProperty("cenotaph.keepMods", "");
        if (raw == null || raw.isBlank()) return false;
        for (String s : raw.split(",")) {
            if (modid.equals(s.trim())) return true;
        }
        return false;
    }

    // ==================== gameDir ====================

    /** 从 {@code sun.java.command} 里取 {@code --gameDir <path>}；否则退回 user.dir。 */
    static Path gameDir() {
        try {
            String cmd = System.getProperty("sun.java.command", "");
            String[] parts = cmd.split("\\s+");
            for (int i = 0; i < parts.length - 1; i++) {
                if ("--gameDir".equals(parts[i])) {
                    Path p = Path.of(parts[i + 1]);
                    return p.isAbsolute() ? p : Path.of(System.getProperty("user.dir", ".")).resolve(p);
                }
            }
        } catch (Throwable ignored) {}
        return Path.of(System.getProperty("user.dir", "."));
    }
}
