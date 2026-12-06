package com.yuan.cenotaph.classpath;

import com.yuan.cenotaph.log.CenotaphLog;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * 发现层门卫 —— 让第三方 jar **不进任何模块层**，这是整个 mod 唯一的"拦截"。
 *
 * 为什么只需要这一处：premain 已经把资源 / language / mod 声明读完了（{@code EarlyExtractor}），
 * 之后只要保证这些 jar 不被 Forge 发现，它们的类就永远不会被加载 —— 没有静态块、没有
 * `@Mod`、没有 mixin config、没有 coremod、没有 SPI provider、没有 native 加载，
 * 自然也不需要"拦 mixin / 拦 coremod / 清 clinit / 拦构造器"这些补丁。
 *
 * 两个注入点（fmlloader，premain 时注册，首次加载即织入）：
 *
 *  ① {@code ModDirTransformerDiscoverer.candidates(Path)} → SERVICE 层来源。
 *     返回 `found` 副本前用 {@code ArrayList.removeIf(this)} 剔除目标 jar；
 *     `visitFile` 保持原样，目标 jar 仍在 `found` 里，于是 {@code allExcluded()} 也会让
 *     mods 扫描跳过它们。
 *
 *  ② {@code ModsFolderLocator.scanCandidates()} → GAME 层来源。
 *     在返回的 Stream 上 {@code filter(this)}，目标 jar 不再产生 ModFile。
 *
 * ⚠ 两个 Predicate 语义相反：`removeIf` 用"true = 删除"，`filter` 用"true = 保留"。
 *    因此 {@code test} 生成时按用途决定末尾是否取反。
 *
 * 目标名单由 premain 发布：系统属性 {@code cenotaph.skipJars}（文件名小写，"|a.jar|b.jar|"）；
 * {@code -Dcenotaph.keepMods} 的 mod 不列入。
 *
 * 实现约束：注入代码**无分支**（避免重算 StackMapTable），只依赖 java.base。
 */
public final class DiscoveryGate {

    public static final String PROP_SKIP_JARS = "cenotaph.skipJars";

    private static final String DISCOVERER = "net/minecraftforge/fml/loading/ModDirTransformerDiscoverer";
    private static final String DISC_CANDIDATES = "candidates";
    private static final String DISC_DESC = "(Ljava/nio/file/Path;)Ljava/util/List;";

    private static final String MODS_LOCATOR = "net/minecraftforge/fml/loading/moddiscovery/ModsFolderLocator";
    private static final String SCAN_CANDIDATES = "scanCandidates";
    private static final String SCAN_DESC = "()Ljava/util/stream/Stream;";

    private static final String NAMED_PATH = "cpw/mods/modlauncher/api/NamedPath";
    private static final String PREDICATE = "java/util/function/Predicate";
    private static final String TEST_DESC = "(Ljava/lang/Object;)Z";

    private DiscoveryGate() {}

    public static byte[] injectInto(String className, byte[] bytes) {
        if (className == null || bytes == null) return null;
        if (DISCOVERER.equals(className)) return patchServiceCandidates(bytes);
        if (MODS_LOCATOR.equals(className)) return patchModsScan(bytes);
        return null;
    }

    // ==================== ① SERVICE 层 ====================

    private static byte[] patchServiceCandidates(byte[] bytes) {
        try {
            ClassNode cn = parse(bytes);
            addPredicate(cn, true);   // NamedPath 参数；removeIf 语义（true = 删除）
            MethodNode m = find(cn, DISC_CANDIDATES, DISC_DESC);
            if (m == null) return null;

            int base = Math.max(m.maxLocals, 1);
            m.maxLocals = base + 1;

            int injected = 0;
            for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn.getOpcode() == Opcodes.ARETURN) {
                    InsnList block = new InsnList();
                    block.add(new VarInsnNode(Opcodes.ASTORE, base));
                    block.add(new TypeInsnNode(Opcodes.NEW, "java/util/ArrayList"));
                    block.add(new InsnNode(Opcodes.DUP));
                    block.add(new VarInsnNode(Opcodes.ALOAD, base));
                    block.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/util/ArrayList",
                            "<init>", "(Ljava/util/Collection;)V", false));
                    block.add(new InsnNode(Opcodes.DUP));
                    block.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    block.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/ArrayList",
                            "removeIf", "(Ljava/util/function/Predicate;)Z", false));
                    block.add(new InsnNode(Opcodes.POP));
                    m.instructions.insertBefore(insn, block);
                    injected++;
                }
                insn = next;
            }
            if (injected == 0) return null;
            return finish(cn, "SERVICE layer (ModDirTransformerDiscoverer.candidates)");
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] SERVICE layer filter FAILED (fail-open)", t);
            return null;
        }
    }

    // ==================== ② GAME 层 ====================

    private static byte[] patchModsScan(byte[] bytes) {
        try {
            ClassNode cn = parse(bytes);
            addPredicate(cn, false);   // Path 参数；filter 语义（true = 保留）
            MethodNode m = find(cn, SCAN_CANDIDATES, SCAN_DESC);
            if (m == null) return null;

            int injected = 0;
            for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn.getOpcode() == Opcodes.ARETURN) {
                    InsnList block = new InsnList();
                    // 栈上已有 Stream；filter(this) 返回新 Stream
                    block.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    block.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/stream/Stream",
                            "filter", "(Ljava/util/function/Predicate;)Ljava/util/stream/Stream;", true));
                    m.instructions.insertBefore(insn, block);
                    injected++;
                }
                insn = next;
            }
            if (injected == 0) return null;
            return finish(cn, "GAME layer (ModsFolderLocator.scanCandidates)");
        } catch (Throwable t) {
            CenotaphLog.error("[CenotaphHost] GAME layer filter FAILED (fail-open)", t);
            return null;
        }
    }

    // ==================== 公共部分 ====================

    /**
     * 给目标类加 Predicate 接口 + 无分支 test(Object)。
     *
     * <p>removeIf 与 Stream.filter 的语义相反：前者"true = 删除"，后者"true = 保留"。
     * 这里统一先算出 {@code match = skip.contains("|" + name + "|") & !skip.isEmpty()}，
     * 然后：removeIf 直接返回 match；filter 返回 !match。
     */
    private static void addPredicate(ClassNode cn, boolean namedPathArg) {
        if (!cn.interfaces.contains(PREDICATE)) cn.interfaces.add(PREDICATE);
        if (find(cn, "test", TEST_DESC) != null) return;

        boolean removeSemantics = namedPathArg;   // 只有 ModDirTransformerDiscoverer 用 removeIf
        String argType = namedPathArg ? NAMED_PATH : "java/nio/file/Path";
        MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, "test", TEST_DESC, null, null);
        InsnList l = m.instructions;

        int arg = 2, name = 3, skip = 4, key = 5;
        // Path p = (Path) o; 或 NamedPath np = (NamedPath) o; Path p = np.paths()[0];
        l.add(new VarInsnNode(Opcodes.ALOAD, 1));
        l.add(new TypeInsnNode(Opcodes.CHECKCAST, argType));
        l.add(new VarInsnNode(Opcodes.ASTORE, arg));
        if (namedPathArg) {
            l.add(new VarInsnNode(Opcodes.ALOAD, arg));
            l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, NAMED_PATH,
                    "paths", "()[Ljava/nio/file/Path;", false));
            l.add(new InsnNode(Opcodes.ICONST_0));
            l.add(new InsnNode(Opcodes.AALOAD));
            l.add(new VarInsnNode(Opcodes.ASTORE, arg));
        }
        // String name = p.getFileName().toString().toLowerCase();
        l.add(new VarInsnNode(Opcodes.ALOAD, arg));
        l.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/nio/file/Path",
                "getFileName", "()Ljava/nio/file/Path;", true));
        l.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/nio/file/Path",
                "toString", "()Ljava/lang/String;", true));
        l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                "toLowerCase", "()Ljava/lang/String;", false));
        l.add(new VarInsnNode(Opcodes.ASTORE, name));
        // String skip = System.getProperty("cenotaph.skipJars", "");
        l.add(new LdcInsnNode(PROP_SKIP_JARS));
        l.add(new LdcInsnNode(""));
        l.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "getProperty",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false));
        l.add(new VarInsnNode(Opcodes.ASTORE, skip));
        // key = "|" + name + "|"
        l.add(new LdcInsnNode("|"));
        l.add(new VarInsnNode(Opcodes.ALOAD, name));
        l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
        l.add(new LdcInsnNode("|"));
        l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
        l.add(new VarInsnNode(Opcodes.ASTORE, key));
        // match = skip.contains(key) & !skip.isEmpty()
        l.add(new VarInsnNode(Opcodes.ALOAD, skip));
        l.add(new VarInsnNode(Opcodes.ALOAD, key));
        l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                "contains", "(Ljava/lang/CharSequence;)Z", false));
        l.add(new VarInsnNode(Opcodes.ALOAD, skip));
        l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "isEmpty", "()Z", false));
        l.add(new InsnNode(Opcodes.ICONST_1));
        l.add(new InsnNode(Opcodes.IXOR));   // !empty
        l.add(new InsnNode(Opcodes.IAND));   // match
        if (!removeSemantics) {
            l.add(new InsnNode(Opcodes.ICONST_1));
            l.add(new InsnNode(Opcodes.IXOR)); // filter: true = 保留
        }
        l.add(new InsnNode(Opcodes.IRETURN));
        m.maxStack = 4;
        m.maxLocals = key + 1;
        cn.methods.add(m);
    }

    private static byte[] finish(ClassNode cn, String what) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        CenotaphLog.activate();
        CenotaphLog.warn("[CenotaphHost] discovery gate: {}", what);
        System.err.println("[Cenotaph] discovery gate installed: " + what);
        return cw.toByteArray();
    }

    private static ClassNode parse(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static MethodNode find(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) {
            if (name.equals(m.name) && desc.equals(m.desc)) return m;
        }
        return null;
    }
}
