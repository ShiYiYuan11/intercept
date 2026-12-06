package com.yuan.cenotaph.agent;

import java.lang.instrument.Instrumentation;

/**
 * JVM agent 入口 —— 用 {@code -javaagent:<path>\cenotaph-1.0.jar} 启动时由 JVM 调用。
 *
 * 这是本 mod 现在的**主路径**:premain 比 Forge 的 SERVICE 层更早（早于 mod 发现、早于 mixin 初始化），
 * 拿到的是真 {@link Instrumentation}，门卫在目标类**首次加载**时就织入 —— 不需要自 attach
 * (loadAgent0)、不需要临时 agent jar、不需要 Unsafe 造 Lookup，也不再需要把自己从
 * {@code ModDirTransformerDiscoverer.found} 里摘掉（本 jar 已不再声明 ITransformationService 服务）。
 *
 * {@link #agentmain} 保留，供 {@code VirtualMachine.attach} 动态挂载（例如调试器/测试）复用同一套注册逻辑。
 *
 * 失败策略:fail-open —— agent 安装失败时游戏照常启动（只是拦截失效），由 @Mod 侧日志告警。
 */
public final class CenotaphPremain {

    private CenotaphPremain() {}

    /** @param agentArgs {@code -javaagent:jar=args} 中 '=' 之后的部分，可为 null */
    public static void premain(String agentArgs, Instrumentation inst) {
        String source = "premain" + (agentArgs == null || agentArgs.isBlank() ? "" : ":" + agentArgs);
        CenotaphEarlyAgent.install(inst, source);
    }

    public static void agentmain(String agentArgs, Instrumentation inst) {
        CenotaphEarlyAgent.install(inst, "agentmain");
    }
}
