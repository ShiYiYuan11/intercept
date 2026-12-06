package com.yuan.cenotaph.classpath;

import com.yuan.cenotaph.log.CenotaphLog;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/**
 * 唯一注册给 Instrumentation 的 transformer —— 只做一件事：
 * 在 fmlloader 的发现/扫描入口把第三方 jar 从 SERVICE 与 GAME 层剔出去（{@link DiscoveryGate}）。
 *
 * 其余一切（@Mod、mixin、coremod、SPI、native、静态块）都依赖"类被加载"这个前提；
 * 只要类永远不加载，就不需要再去拦它们。
 */
public final class DiscoveryTransformer implements ClassFileTransformer {

    @Override
    public byte[] transform(ClassLoader loader, String className,
                            Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
                            byte[] classfileBuffer) {
        if (className == null || classfileBuffer == null) return null;
        try {
            return DiscoveryGate.injectInto(className, classfileBuffer);
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] discovery transform failed for " + className, t);
            return null; // fail-open
        }
    }
}
