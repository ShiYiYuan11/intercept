package com.yuan.cenotaph.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.yuan.cenotaph.agent.CenotaphEarlyAgent;
import com.yuan.cenotaph.log.CenotaphLog;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DebugLevelSource;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.registries.RegisterEvent;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 世界生成占位 —— 第三方 mod 的 Java 死了,它数据包里的 dimension JSON 引用的自定义
 * chunk generator codec 也没了 → 建世界时 RegistryDataLoader 崩("Failed to load registries")。
 *
 * 这里直接扫 **mods 文件夹里的 jar**（不看 Forge 的 ModFile 列表，因为这些 jar 已被踢出各层）:
 * 读 {@code data/{modid}/dimension/*.json} 的 {@code generator.type}，给缺失的 key 注册
 * {@code Codec.unit(...)} 占位 codec（忽略输入 JSON，返回原版调试生成器）→ 数据包能解码，世界能建。
 */
public final class WorldgenRegistrar {

    private WorldgenRegistrar() {}

    /** RegisterEvent 入口:CHUNK_GENERATOR 注册占位 codec */
    public static void registerPlaceholderChunkGenerators(RegisterEvent event) {
        CenotaphLog.activate();
        if (!event.getRegistryKey().equals(Registries.CHUNK_GENERATOR)) return;
        try {
            Set<String> needed = scanDimensionTypes();
            if (needed.isEmpty()) return;

            CenotaphLog.warn("[CenotaphHost] worldgen: placeholder codecs needed for {}", needed);
            int n = 0;
            for (String key : needed) {
                ResourceLocation rl = ResourceLocation.tryParse(key);
                if (rl == null) continue;
                if (event.getVanillaRegistry().containsKey(rl)) continue;
                Registry.register(event.getVanillaRegistry(), rl, makePlaceholderCodec());
                n++;
            }
            if (n > 0) CenotaphLog.warn("[CenotaphHost] Registered {} placeholder chunk generator codec(s)", n);
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] WorldgenRegistrar failed (fail-open)", t);
        }
    }

    /** 扫描 mods 目录里所有 jar 的 data/{ns}/dimension/*.json，提取 generator.type */
    private static Set<String> scanDimensionTypes() {
        Set<String> out = new HashSet<>();
        Path modsDir;
        try {
            modsDir = FMLPaths.MODSDIR.get();
        } catch (Throwable t) {
            return out;
        }
        if (modsDir == null || !Files.isDirectory(modsDir)) return out;
        try (var stream = Files.list(modsDir)) {
            List<Path> jars = stream
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .toList();
            for (Path jarPath : jars) {
                if (isOwnJar(jarPath)) continue;
                scanJarDimensions(jarPath, out);
            }
        } catch (Throwable t) {
            CenotaphLog.warn("[CenotaphHost] worldgen scan skipped: {}", t.toString());
        }
        return out;
    }

    private static boolean isOwnJar(Path jarPath) {
        try {
            String own = System.getProperty(CenotaphEarlyAgent.PROP_AGENT_JAR, "");
            if (own.isBlank()) return false;
            return jarPath.toAbsolutePath().normalize().equals(Path.of(own).toAbsolutePath().normalize());
        } catch (Throwable t) {
            return false;
        }
    }

    private static void scanJarDimensions(Path jarPath, Set<String> out) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String name = e.getName();
                if (!name.startsWith("data/") || !name.contains("/dimension/") || !name.endsWith(".json")) continue;
                String rest = name.substring("data/".length());
                int slash = rest.indexOf('/');
                if (slash <= 0) continue;
                String ns = rest.substring(0, slash);
                if (CenotaphConfig.isKeepMod(ns)) continue;
                try (InputStreamReader r = new InputStreamReader(jar.getInputStream(e), StandardCharsets.UTF_8)) {
                    JsonElement root = JsonParser.parseReader(r);
                    if (!root.isJsonObject()) continue;
                    JsonObject gen = root.getAsJsonObject().getAsJsonObject("generator");
                    if (gen == null || !gen.has("type")) continue;
                    String type = gen.get("type").getAsString();
                    if (type.contains(":")) out.add(type);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Codec<ChunkGenerator> makePlaceholderCodec() {
        return (Codec<ChunkGenerator>) (Codec) DebugLevelSource.CODEC;
    }
}
