package com.yuan.cenotaph.log;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 衣冠冢日志门面 —— 在 Forge 配置好 log4j 之前**绝不**触碰 log4j。
 *
 * 为什么需要它:本 mod 现在通过 {@code -javaagent} 在 **premain** 阶段执行，比 Forge 初始化
 * 日志系统更早。若此时调用 {@code LogManager.getLogger(...)}，log4j2 会用默认配置完成一次性
 * 初始化，之后 Forge 的 {@code log4j2.xml}(debug.log/latest.log appender)不再生效 —— 直接
 * 毁掉用户排障要看的日志。
 *
 * 方案:premain/门卫注册期的消息先进内存环形缓冲；等到 Forge 已就绪的第一个时点
 * ({@link #activate()}: mixin 初始化 / @Mod 构造 / 首次类转换)再一次性刷进 log4j。
 *
 * ⚠ 本类**不得** import 任何 log4j 类型:log4j 只允许出现在 {@link Log4jSink} 里，
 *   而 {@code Log4jSink} 仅在 {@link #activate()} 之后才被类加载。
 *
 * 本类会被两个 classloader 各加载一份(agent 的 system loader / mod 的 TransformingClassLoader)，
 * 两份各有独立缓冲、各自 activate —— 这是有意为之:agent 侧在首次类转换时激活，mod 侧在
 * {@code @Mod} 构造时激活。
 */
public final class CenotaphLog {

    private static final int MAX_BUFFER = 300;

    private static final Object LOCK = new Object();
    private static final Deque<String> BUFFER = new ArrayDeque<>();

    private static volatile boolean active;

    private CenotaphLog() {}

    /** Forge 日志系统就绪后调用；可重复调用。 */
    public static void activate() {
        if (active) return;
        synchronized (LOCK) {
            if (active) return;
            try {
                Log4jSink.install();
            } catch (Throwable t) {
                // log4j 不可用(理论上不会发生)——保留缓冲，继续用 stderr 兜底
                return;
            }
            active = true;
            try {
                for (String line : BUFFER) Log4jSink.write(line, false, null);
            } finally {
                BUFFER.clear();
            }
        }
    }

    public static boolean isActive() {
        return active;
    }

    public static void info(String fmt, Object... args) {
        emit(false, fmt, args, null);
    }

    public static void warn(String fmt, Object... args) {
        emit(false, fmt, args, null);
    }

    public static void error(String fmt, Object... args) {
        emit(true, fmt, args, null);
    }

    public static void error(String msg, Throwable t) {
        emit(true, msg, new Object[0], t);
    }

    private static void emit(boolean err, String fmt, Object[] args, Throwable t) {
        String msg = format(fmt, args);
        if (active) {
            Log4jSink.write(msg, err, t);
            return;
        }
        synchronized (LOCK) {
            if (active) {
                Log4jSink.write(msg, err, t);
                return;
            }
            if (BUFFER.size() < MAX_BUFFER) {
                BUFFER.add(msg + (t == null ? "" : " :: " + t));
            }
        }
    }

    /** 极简 {@code {}} 占位符格式化，避免提前引入 log4j 的格式化工具。 */
    static String format(String fmt, Object[] args) {
        if (fmt == null) return "null";
        if (args == null || args.length == 0) return fmt;
        StringBuilder out = new StringBuilder(fmt.length() + 32);
        int arg = 0;
        int i = 0;
        while (i < fmt.length()) {
            int brace = fmt.indexOf("{}", i);
            if (brace < 0 || arg >= args.length) {
                out.append(fmt, i, fmt.length());
                break;
            }
            out.append(fmt, i, brace);
            out.append(args[arg++]);
            i = brace + 2;
        }
        return out.toString();
    }
}
