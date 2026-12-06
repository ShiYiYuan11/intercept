package com.yuan.cenotaph.core;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 代码级物品扫描 —— 用 ASM 只读解析第三方 jar 的 class 字节码,提取
 * {@code DeferredRegister.register("name", ...)} 的物品名。
 *
 * 为什么需要:只扫 {@code assets/{modid}/models/item/*.json} 会漏掉没有独立模型文件的物品
 * (实测：注册 113 个物品时只有 60 个带独立模型，53 个食物类物品会被漏扫)。物品名是代码里的
 * 字符串常量,ASM 读字节码就能拿到 —— 只读不执行,不触发任何代码/native。
 *
 * 只处理顶层类(跳过 $ 内部类),按物品名去重(与 models/item 已扫到的合并)。
 */
public final class ItemCodeScanner {

    private static final String DEFERRED_REGISTER = "net/minecraftforge/registries/DeferredRegister";

    private ItemCodeScanner() {}

    /** 扫描 jar 里所有 DeferredRegister.register 的物品名,追加到 out。返回新增数。 */
    public static int scan(Path jarPath, String modid, List<String[]> out) {
        if (jarPath == null || modid == null) return 0;
        Set<String> seen = new HashSet<>();
        for (String[] p : out) {
            if (modid.equals(p[0])) seen.add(p[1]);
        }
        int count = 0;
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String n = e.getName();
                if (!n.endsWith(".class") || n.contains("$")) continue; // 跳过内部类
                try (InputStream in = jar.getInputStream(e)) {
                    count += scanClass(in.readAllBytes(), modid, seen, out);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return count;
    }

    private static int scanClass(byte[] bytes, String modid, Set<String> seen, List<String[]> out) {
        final String[] pending = {null};
        final int[] found = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitLdcInsn(Object cst) {
                        if (cst instanceof String s && s.indexOf('/') < 0 && s.indexOf('.') < 0) {
                            pending[0] = s;
                        }
                        super.visitLdcInsn(cst);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname,
                                                String mdesc, boolean itf) {
                        if (DEFERRED_REGISTER.equals(owner)
                                && "register".equals(mname)
                                && pending[0] != null
                                && !pending[0].isEmpty()
                                && seen.add(pending[0])) {
                            out.add(new String[]{modid, pending[0]});
                            found[0]++;
                        }
                        // 非 register 的方法调用会中断 ldc 与 register 的关联(防陈旧值)
                        if (!DEFERRED_REGISTER.equals(owner) || !"register".equals(mname)) {
                            pending[0] = null;
                        }
                        super.visitMethodInsn(opcode, owner, mname, mdesc, itf);
                    }
                };
            }
        };
        try {
            new ClassReader(bytes).accept(cv, 0);
        } catch (Throwable ignored) {}
        return found[0];
    }
}
