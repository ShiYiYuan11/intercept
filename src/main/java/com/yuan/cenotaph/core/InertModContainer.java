package com.yuan.cenotaph.core;

import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * 惰性容器 —— 代注册宿主核心(经 dev 服务器 + 生产实测验证)。
 *
 * 目的:让 Forge 的"mods.toml 声明 N 个 mod 就要建 N 个容器"硬校验通过、
 * mod 列表照常显示,但第三方 @Mod 类**永不实例化**、不挂事件、零逻辑。
 *
 * 原理:ModContainer 基类 {@code acceptEvent} 是空操作 → 构造事件
 * (FMLConstructModEvent)到达时什么都不做,@Mod 构造器不被调用。
 * {@code matches()} 恒 false、{@code getMod()} 返回 null,任何"这是谁实例"的
 * 查询都落空。第三方 native(System.load)只能被 Java 代码主动触发,Java 永不执行
 * → native 是死文件。
 *
 * 基类构造已初始化 modLoadingStage=CONSTRUCT、modId/namespace/modInfo,mod 列表
 * 界面用 getModInfo() 正常显示名字/版本。
 *
 * 坑(实测 NPE):contextExtension 字段基类不初始化,ModLoadingContext.setActiveContainer
 * 会调它 → 构造里必须设非空 supplier。
 */
public class InertModContainer extends ModContainer {

    public InertModContainer(IModInfo info) {
        super(info);
        // ModContainer.buildTransitionHandler → ModLoadingContext.setActiveContainer 会调
        // contextExtension.get();基类不初始化它(FMLModContainer 自己设),这里给个非空 supplier。
        this.contextExtension = () -> this;
    }

    @Override
    public boolean matches(Object object) {
        return false;
    }

    @Override
    public Object getMod() {
        return null;
    }
}
