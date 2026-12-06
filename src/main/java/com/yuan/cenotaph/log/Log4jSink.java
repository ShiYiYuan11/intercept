package com.yuan.cenotaph.log;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 唯一允许引用 log4j 的类 —— 只由 {@link CenotaphLog#activate()} 在 Forge 日志系统就绪后加载。
 *
 * 单独抽出来的原因见 {@link CenotaphLog} 的类注释:premain 阶段不能提前初始化 log4j2。
 */
final class Log4jSink {

    static final String LOGGER_NAME = "CenotaphHost";

    private static volatile Logger logger;

    private Log4jSink() {}

    static void install() {
        if (logger == null) {
            logger = LogManager.getLogger(LOGGER_NAME);
        }
    }

    static void write(String msg, boolean err, Throwable t) {
        Logger l = logger;
        if (l == null) return;
        if (t != null) {
            l.error(msg, t);
        } else if (err) {
            l.error(msg);
        } else {
            l.warn(msg);
        }
    }
}
