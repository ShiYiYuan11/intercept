# Cenotaph（衣冠冢）— 只留资源与名号的宿主（Forge 1.20.1）

单 jar，用 `-javaagent` 启动。第三方 mod 的 **Java 一行不跑**：它的 jar 在 Forge 发现阶段就被
从 **SERVICE 层和 GAME 层**同时剔出去；而它的 **mods.toml 声明、assets、lang、物品清单**
已经在更早的 premain 阶段被直接读出来。物品照常注册成占位 Item、创造栏照常出现、
资源包自动启用、mod 列表照常显示。**名与形俱在，魂已灭。**

---

## 1. 启动（唯一支持的形态）

```bat
java -javaagent:<游戏目录>\mods\cenotaph-1.0.jar ...（其余 Forge 启动参数不变）
```

- jar 同时在 **mods 文件夹**里（提供 `@Mod` 侧的注册逻辑）。
- `-javaagent` 让同一个 jar 在 JVM 启动最早期拿到真 `Instrumentation`；不自 attach，也没有 native。
- **不带 `-javaagent`**：jar 退化成普通 mod（不提取、不剔除），日志会明确告警。

## 2. 核心机制：把第三方 jar 从所有模块层扔出去

premain 阶段装一个 `ClassFileTransformer`（{@code classpath/DiscoveryGate}），给 fmlloader 的两个入口打补丁：

| 入口 | 作用 |
|---|---|
| `ModDirTransformerDiscoverer.candidates(Path)` | 从 `found` 副本里 `removeIf` 掉目标 jar → **不进 SERVICE 层**，其 `ITransformationService` / `ImmediateWindowProvider` / `IModLocator` / `ITransformerDiscoveryService` 全部不会被实例化 |
| `ModsFolderLocator.scanCandidates()` | 在返回的 Stream 上 `filter` 掉目标 jar → **不进 GAME 层**，不产生 ModFile / ModInfo / mixin config / coremod |

目标 jar 仍在 `found` 里，所以 `allExcluded()` 也会让 mods 扫描跳过它们 —— 双保险。
**它们没有进任何层，就没有类被加载**，因此不需要拦 mixin、拦 coremod、清 clinit、拦构造器这些补丁；
"静态块先于构造器执行"这类弱点天生不存在。

目标名单由 `EarlyExtractor` 用文件名发布（`cenotaph.skipJars`）；`-Dcenotaph.keepMods` 的 mod 不列入。

## 3. 最高优先级提取（premain，纯文件 IO）

`EarlyExtractor` 遍历 `mods/*.jar`（跳过自己与 keepMods）：

| 提取物 | 来源 | 用途 |
|---|---|---|
| mod 声明 | `META-INF/mods.toml` | modId / version / displayName / description / authors |
| 物品清单 | `DeferredRegister.register(...)` 字节码常量（ASM 只读）；无则退回 `assets/<modid>/models/item/*.json` | 代注册占位 Item |
| 资源 | `assets/<modid>/**` | 复制成资源包目录 |
| 语言 | `assets/<modid>/lang/*.json` | 占位物品显示真译名 |

产出（gameDir 下，mod 侧用系统属性读取）：

```
config/cenotaph/extracted.json     # 清单（声明 + 物品 + lang 子集）
config/cenotaph/pack/              # assets + pack.mcmeta（自动注册、默认启用）
```

## 4. 注册与显示

- **物品 / 创造栏**：`ItemRegistrar` 按提取清单注册原版 Item（零逻辑，红色 tooltip），
  每个 mod 一个标签页，标题用它自己的 displayName（无前缀）。
- **资源包**：`ExtractedPackRegistrar` 在 `AddPackFindersEvent` 注册，
  `PackSource.BUILT_IN`（always-select）+ `required=true` + `Position.TOP`，**无需手动勾选**。
  有模型/贴图的物品正常显示；没有模型文件的代码级物品仍是黑框（预期）。
- **mod 列表**：真实 ModInfo 已不存在（jar 不进 GAME 层），由 `ModListReflector.injectExtracted()`
  用提取到的声明构造 `IModInfo` 补进 ModList；**owningFile 借宿主自己的真实 `ModFileInfo`**，
  保证 `ModListScreen` 的 `(ModFileInfo)` 强转与 `getConfig()` 安全。
- **宿主隐藏**：默认把自己从 mod 列表摘掉，只留下被提取资源的那些 mod。

## 5. 开关（系统属性）

| 属性 | 默认 | 作用 |
|---|---|---|
| `-Dcenotaph.hideSelf=false` | true | 不隐藏宿主 |
| `-Dcenotaph.keepMods=modid1,modid2` | 空 | 显式放行：不提取、不剔除，交给 Forge 正常加载 |
| `-Dcenotaph.resourceOnly=false` | true | 总开关 |
| `-Dcenotaph.tooltip=...` | 陷入了时间的牢笼 | 占位物品红色 tooltip |

## 6. 构建

```bat
set JAVA_HOME=<JDK 17>
gradlew.bat build
```

产物 `build/libs/cenotaph-1.0.jar`（reobf，生产用），manifest 含
`Premain-Class: com.yuan.cenotaph.agent.CenotaphPremain`。
dev 冒烟测试：用 `build/classes/java/main` + `build/resources/main` 打一个未混淆 jar 放 `run/mods/`，
再 `gradlew.bat runServer -PcenotaphAgentJar=run/mods/cenotaph-1.0.jar`。

## 7. 验证要点（已实测通过）

```
[Cenotaph] extract: N mod jar(s), M asset file(s) -> .../config/cenotaph/pack
[Cenotaph] skip (leave all layers): N jar(s)
[Cenotaph] discovery gate installed: SERVICE layer (ModDirTransformerDiscoverer.candidates)
[Cenotaph] discovery gate installed: GAME layer (ModsFolderLocator.scanCandidates)
[CenotaphHost] extracted declarations: N mod(s), X item(s), Y lang entrie(s)
[CenotaphHost] Registered X placeholder item(s) (K named via extracted lang)
[CenotaphHost] Registered creative tab '<displayName>' (<modid>) with X placeholder item(s)
[CenotaphHost] modlist inject: +N extracted mod(s) -> [<modid>]
[CenotaphHost] modlist hide 'cenotaph': removed 6 entry(ies); now mods=<M>
Done (<t>s)!          ← 目标 jar 的类零加载、零静态块、零重启
```

负向判据：日志里不出现目标 mod 自己的任何输出（例如其 native 加载、JVMTI、
`MOD CONSTRUCTOR RAN` 之类），也没有 `Restart`/`halt`。

## 8. 已知边界

- 目标 jar 被整体剔除后，它自带的 **Access Transformer** 也不会被应用（这是"完全扔出去"的代价）。
- 没有模型文件的代码级物品仍显示黑框；要显示需要它提供 model/texture。
- 资源包里会复制到少量非资源文件（如 `font/LICENSE.txt`），客户端会打一条
  `Invalid path in pack` 的日志，无害。
- 只处理 mods 文件夹里的 jar；从其它 locator（如 `-Dmods=` 参数、classpath）进来的 mod 不在剔除范围。
- 目标 mod 的数据包（data/）不会进入游戏，因此**已经用它建过的世界里若有它的自定义维度，会无法加载**；新世界不受影响。
- 不放行（不写 `keepMods`）时，该 mod 的 native / 数据包 / AT 全部不会生效。
