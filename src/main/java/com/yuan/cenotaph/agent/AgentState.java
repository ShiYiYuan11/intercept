package com.yuan.cenotaph.agent;

import java.lang.instrument.Instrumentation;

/**
 * Instrumentation 的跨 classloader 交接点。
 *
 * 为什么需要:{@code -javaagent} 让本 jar 同时出现在两个 classloader 里 ——
 *   - **system loader**:premain 从这里跑,拿到真 Instrumentation；
 *   - **TransformingClassLoader**:@Mod 侧从这里跑，看不到 system loader 的静态字段。
 * 于是把 Instrumentation 存在本类里，@Mod 侧用
 * {@code Class.forName("...AgentState", true, ClassLoader.getSystemClassLoader())}
 * 取到 system loader 的那一份，再读 {@link #get()}。
 *
 * 本类只允许出现 java.base 类型（避免在 premain 阶段拉进任何游戏/日志依赖）。
 */
public final class AgentState {

    private static volatile Instrumentation INST;

    private AgentState() {}

    public static void set(Instrumentation inst) {
        INST = inst;
    }

    public static Instrumentation get() {
        return INST;
    }
}
