package com.yuan.cenotaph.agent;

import com.yuan.cenotaph.classpath.DiscoveryTransformer;
import com.yuan.cenotaph.log.CenotaphLog;

import java.lang.instrument.Instrumentation;

/**
 * premain 入口的安装器 —— 只做两件事：
 *
 *  1. **最高优先级资源提取**：{@link EarlyExtractor} 直接读 mods 目录的 jar（纯文件 IO），
 *     拿到 mod 声明 / 物品清单 / assets / lang，并发布"需要从 Forge 层剔除的 jar 名单"；
 *  2. **发现层门卫**：注册 {@link DiscoveryTransformer}，让那些 jar 不进 SERVICE 层、
 *     也不进 GAME 层 —— 它们的类永远不会被加载。
 *
 * 没有自 attach（不需要 `loadAgent0`/Unsafe/临时 agent jar），没有 native，
 * 也不再需要对 mixin/coremod/事件/静态块做任何拦截：因为根本没有第三方类会跑。
 *
 * 失败策略：fail-open —— 安装失败时游戏照常启动（只是退化成"普通 mod"）。
 */
public final class CenotaphEarlyAgent {

    /** 供 @Mod 侧读取的 agent 状态（系统属性 = 跨 classloader 可见） */
    public static final String PROP_STATUS = "cenotaph.agent.status";

    /** 本 jar 路径（premain 发布；@Mod 侧识别"自己"用） */
    public static final String PROP_AGENT_JAR = "cenotaph.agentJar";

    private static volatile Instrumentation INST;
    private static volatile boolean installed;

    private CenotaphEarlyAgent() {}

    /** 幂等安装。source 仅用于日志。 */
    public static synchronized void install(Instrumentation inst, String source) {
        if (inst == null) {
            System.setProperty(PROP_STATUS, "none");
            return;
        }
        INST = inst;
        AgentState.set(inst);
        publishOwnJar();
        if (installed) {
            System.setProperty(PROP_STATUS, source + "-reuse");
            return;
        }

        long t0 = System.currentTimeMillis();
        try {
            // 先把资源读出来，并发布 skipJars 名单
            EarlyExtractor.run();
        } catch (Throwable t) {
            System.err.println("[Cenotaph] extractor failed (fail-open): " + t);
        }
        try {
            inst.addTransformer(new DiscoveryTransformer(), true);
            System.err.println("[Cenotaph] discovery transformer registered");
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] register DiscoveryTransformer failed", t);
            System.err.println("[Cenotaph] register DiscoveryTransformer FAILED: " + t);
        }

        installed = true;
        System.setProperty(PROP_STATUS, source);
        CenotaphLog.warn("[CenotaphHost] agent active via {} ({}ms); third-party jars stay out of every module layer",
                source, System.currentTimeMillis() - t0);
        System.err.println("[Cenotaph] agent active via " + source);
    }

    /** 发布本 jar 路径 —— @Mod 侧据此识别"自己"。 */
    private static void publishOwnJar() {
        try {
            java.net.URL loc = CenotaphEarlyAgent.class.getProtectionDomain().getCodeSource().getLocation();
            if (loc == null) return;
            java.nio.file.Path p = new java.io.File(loc.toURI()).toPath().toAbsolutePath().normalize();
            System.setProperty(PROP_AGENT_JAR, p.toString());
        } catch (Throwable t) {
            CenotaphLog.warn("[CenotaphHost] cannot determine own jar path: {}", t.toString());
        }
    }

    /** 是否已安装（诊断用） */
    public static boolean areGatesRegistered() {
        return installed;
    }

    /**
     * 取真 Instrumentation。
     *
     * @Mod 侧与 agent 侧可能是两个 classloader 下的两份静态字段：先读本类，
     * 再回退到 system loader 里的 {@link AgentState}。
     */
    public static Instrumentation getInstrumentation() {
        Instrumentation i = INST;
        if (i != null) return i;
        try {
            Class<?> state = Class.forName("com.yuan.cenotaph.agent.AgentState", true,
                    ClassLoader.getSystemClassLoader());
            Object v = state.getMethod("get").invoke(null);
            if (v instanceof Instrumentation in) return in;
        } catch (Throwable ignored) {
            // 非 agent 启动
        }
        return null;
    }
}
