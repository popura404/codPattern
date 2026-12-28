# 部署 API 独立示例 · 训练场

这是一个可单独构建的 Forge 测试模组。它注册无队伍玩法 `practice` 和部署提供者 `deployment_fixture:practice`，复用主模组的 3D 部署工具和地图管理页。训练场可建图、编辑、保存和重启读回，拒绝玩家入场及开局。请仅在独立测试实例中使用。

## 1. 从独立目录打包

保留本目录下的 [settings.gradle](settings.gradle)、[build.gradle](build.gradle)、`src/` 和本说明即可。不要复制 `build/`、`.gradle/` 或主仓的类目录。示例不带 Gradle 包装器，可使用已安装的 Gradle 8.8，或在命令中将 `gradle` 换成外部 8.8 包装器的绝对路径。

- 构建环境为 JDK 17、Minecraft 1.20.1、Forge 47.4.0。脚本指定 ForgeGradle 6.0.54、Librarian 1.2.0.7-dev-SNAPSHOT 及 Parchment 2023.09.03-1.20.1。首次解析需可用的插件与依赖仓库，缓存齐备后可加 `--offline`。使用离线缓存时保持相同的 `GRADLE_USER_HOME`。
- `mainJar` 必填，指向含部署 V2 的完整 CodPattern 分发 JAR。它是示例唯一的主模组编译依赖。`baselineJar` 可选，指向未加入部署扩展的原始 0.11.0b 完整分发 JAR。两包同名时分目录保存。不要使用主仓开发类、精简 API 包或单独的 Modern UI 替代分发包。
- 下面的 PowerShell 示例在本目录执行。请按实际位置调整输入路径。仅构建候选包版本时可去掉 `baselineJar` 参数以及原包摘要检查。

```powershell
$candidate = 'D:\isolated\candidate\codpattern-0.11.1b.jar'
$original = 'D:\isolated\original\codpattern-0.11.0b.jar'
$baselineHash = '270c9c2499151e9486e51a025f6feed9781f83bf827a23d7d0165a6388937713'
if ((Get-FileHash -LiteralPath $original -Algorithm SHA256).Hash -ne $baselineHash) {
    throw '原包 SHA-256 与 0.11.0b 基线不一致'
}
gradle --no-daemon build "-PmainJar=$candidate" "-PbaselineJar=$original"
if ($LASTEXITCODE -ne 0) { throw '构建或校验失败' }
Get-FileHash -LiteralPath '.\build\libs\deployment-fixture-1.jar' -Algorithm SHA256
```

交付物为 `build/libs/deployment-fixture-1.jar`。`reobfJar` 完成 Forge 重混淆。`check` 包含 `verifyFixtureJar`，核对入口、桥接类、四语文件和元数据，检查嵌套 JAR、主包或测试类混入，并检查引导类对 V2 和客户端包的直接引用。

提供原包时，`compileBootstrap` 从编译路径排除候选包，单独对原包编译唯一的 `@Mod` 入口。`verifyBaselineBootstrap` 用重混淆后的示例 JAR、原包和 Forge 编译依赖另起 JVM，成功时打印 `Deployment fixture bootstrap loaded on V1`。省略原包时引导层也对候选包编译，跳过 V1 链接验证。此 JVM 检查不覆盖 Forge 发现、握手或游戏操作。

## 2. 在隔离实例运行

1. 建立全新的 Forge 47.4.0 客户端和专用服务端实例。两侧 `mods/` 均放同一份示例 JAR、同一份主包和符合主包要求的 TaCZ（至少 1.1.6）及其运行依赖。完整主包已内嵌 Modern UI。每个实例只放一份主包。按 Forge 实例的正常方式启动新世界和客户端。
2. 查看双方日志。候选包应出现 `Deployment fixture: practice module contributed`。切换到原包验证时使用另一对实例和全新世界，沿用同一示例 JAR，预期 `Deployment fixture: V1 host, optional practice module disabled`，原有 FTL、TDM 和旧工具照常使用。原包没有训练场。不要在含训练场或未完成事务的世界上卸载示例或降级。
3. 在候选包实例以权限等级至少 2 的管理员进入当前维度。控制设置中的“打开地图部署”和“打开地图管理”默认未绑定，分别设键。也可以右击主包的地图部署仪或地图管理工具。专用入口使用 `minecraft:blaze_rod`，潜行并右击空中或方块，只列出训练场。支持双手，测试副手时主手留空。
4. 在“地图部署”选“新建地图”，选择“训练场”。右键选两块实心方块作为角点，确保 X、Y、Z 均有跨度，必要时填写高度覆盖值。建议选开阔平坦地面，范围包括地面、脚位和上方空间。命名为 `Drill`，点击“注册并开始部署”。空图此时已独立注册。
5. 切换到“起始点”分区，选择“角色出生点”的攻方、守方和“共享候选点”，分别用“部署”工具左键点一次可站立顶面。在“场地布置”中按提示依次选择两角，创建两个水平不相交的区域，命名为 `A`、`B`。选“设施”，点击空地的顶面，在属性里把“区域”引用设为 `A`，保留默认金块和价格 25。可以试用 Ctrl+Z、Ctrl+Y 和区域上移、下移。
6. 按 Ctrl+S，复核当前地图的改动后确认。等待服务端结果。若提示保存结果不确定，先“核对保存结果”。另开“地图管理”，选择“训练场”与 `Drill`，部署检查应显示攻守各 1、共享 1、区域 2、设施 1，状态为“已满足部署条件”。这个状态只表示满足示例的 `START` 校验条件。缺少任一角色点或不足两个区域时仍允许保存合法草稿，摘要为 `not_ready`。
7. 正常停服，在同一测试世界重启。核对区域顺序、设施引用、价格、方块和管理统计。若要验证卸载，请另用干净世界移除双方的示例 JAR，再检查主包仅提供原有内置玩法。

## 3. 源码索引和调用顺序

| 文件 | 在自己的附属中对应的工作 |
| --- | --- |
| [mods.toml](src/main/resources/META-INF/mods.toml) · [pack.mcmeta](src/main/resources/pack.mcmeta) | 模组 ID 为 `deployment_fixture`，主包依赖 `[0.11.0b,)`，两端安装。兼容范围只解决依赖解析。 |
| [DeploymentFixture.java](src/main/java/dev/cdp/fixture/DeploymentFixture.java) | 唯一 Forge 入口。反射探测 `ModeModule.deploymentProviders()`，存在时才按字符串加载桥接类并调用 `ModeModules.contribute`。 |
| [PracticeModule.java](src/main/java/dev/cdp/fixture/v2/PracticeModule.java) | 实现 `ModeModule`、`GameModeRuntimeProvider`、`ModeMapMutationProvider`。贡献玩法定义、空图工厂、房间查询、完整定义、改名、保存、删除、退役及存储事件。 |
| [PracticeMap.java](src/main/java/dev/cdp/fixture/v2/PracticeMap.java) | `BaseMap`、房间句柄、结束传送和清理。`TeamPolicy.NONE` 下的角色不会创建队伍。 |
| [PracticeData.java](src/main/java/dev/cdp/fixture/v2/PracticeData.java) | 原生完整定义、Codec、边界与维度、结束点、加载校验、自动保存保护及缓存的摘要。 |
| [PracticeDeployment.java](src/main/java/dev/cdp/fixture/v2/PracticeDeployment.java) | 提供者及读取器。`descriptor()` 冻结分区、图层、字段、动作与工具权限，`read()` 投影元素，`summary()` 返回分作用域计数。 |
| [PracticeEdit.java](src/main/java/dev/cdp/fixture/v2/PracticeEdit.java) | `prepare` 分别合并磁盘与运行定义。`validate` 校验候选，`inspect` 也用于原生读回。问题携带元素 ID、字段和翻译键。 |
| [PracticeResources.java](src/main/java/dev/cdp/fixture/v2/PracticeResources.java) | 声明文件与方块白名单，生成文件差异及完整设施前后清单。 |
| [PracticeTool.java](src/main/java/dev/cdp/fixture/v2/PracticeTool.java) · [GateComponent.java](src/main/java/dev/cdp/fixture/v2/GateComponent.java) | 仅客户端安装交互监听和组件。请求绑定工具、切换检查站属性、在所选锚点绘制旗标。 |
| [语言文件](src/main/resources/assets/deployment_fixture/lang/) | `zh_cn.json`、`zh_tw.json`、`en_us.json`、`ja_jp.json`。模式名使用 `mode.deployment_fixture.practice`，图层和字段使用 `deployment.deployment_fixture.practice.<id>`，错误增加 `error.`。 |

`DeploymentFixture` 只把 `NoSuchMethodException` 当作旧宿主。V2 桥接失败会报错。可选桥不使用自动发现的 `@EventBusSubscriber`，客户端类由 `DistExecutor` 限制加载。已有玩法接入时保留原模式和旧工具入口，仅隔离新增的 API 调用，避免在旧入口的字段、签名、静态初始化、Mixin 或服务发现中提前解析 V2 类型。网络能力按实际连接协商，不能依据版本号或本地反射结果直接发包。

## 4. 图层与原生定义

描述符版本为 3，样本地图存档 `schemaVersion` 为 1。`layout.<图层>.<作用域>` 保存记录数组。未写作用域时读取空列表，显式清空会写入 `[]`。旧定义无 `layout` 时使用根级图层并保持原结构。下表中未标明作用域的图层均为 `global`。

| 分区和图层 | 容量与锚点 | 字段和约束 |
| --- | --- | --- |
| `start / entry` | `attack`、`defend` 各 32，`pos` | 角色站立点，允许旋转 |
| `start / roster` | `red`、`blue` 各 64，`pos` | 第二组角色站立点 |
| `start / reserve` | `shared` 128，`pos` | 跨角色共享，只统计一次 |
| `start / wave` | 256，`pos` | `weight` 为 0.01 至 1000，`marker` 仅允许 `minecraft:torch` 或 `minecraft:soul_torch` |
| `course / sector` | 有序 64，`first`、`second` | `name` 必填，最多 64 码点。同高表示单层，保留角点原顺序 |
| `course / target` | 单例，`pos` | 命中块正上方。已有目标时再次点击同一位置确认替换 |
| `course / volume` | 2，`first`、`second` | `slot` 为 `a` 或 `b`，不得重复。双角高度不同。同层 `volume` 之间及同层 `sector` 之间分别禁止水平投影重叠 |
| `course / barrier` | 128，`first`、`second`、`use` | 双角取命中块，交互点取命中面的相邻空格，`groups` 最多引用 8 个不同区域 |
| `course / power` | 单例，`pos` | 相邻空格放置铁块，可显式修复 |
| `course / device` | 256，`pos` | 相邻空格，`material` 为 `gold` 或 `barrel`。`price` 和单个 `sector` 引用必填，`prices` 为可选的分级价格表 |
| `route / patrol` | 有序 8192，`pos` | 取玩家脚下位置。恢复的脚下选点需重新记录 |
| `route / checkpoint` | 有序 256，`left`、`right` | `label` 必填，最多 64 码点。`optional` 为布尔值，`next` 最多引用 8 个不同检查站 |

单图总量仍受主包 8192 个元素及数据大小限制。`id` 在同一张图内唯一，引用保存目标 ID。`anchors` 使用整型方块坐标，`yaw`、`pitch` 缺省为 0，`fields` 每项为字符串数组。下面是 `layout` 内的局部数据，需与地图身份、范围等字段共同使用。

```json
{
  "sector": {
    "global": [
      {"id":"zone-a","anchors":{"first":[1,64,1],"second":[4,64,4]},"fields":{"name":["A"]}}
    ]
  },
  "device": {
    "global": [
      {"id":"station","anchors":{"pos":[2,65,2]},"fields":{
        "material":["gold"],"price":["25"],"prices":["1","50","2","110"],"sector":["zone-a"]
      }}
    ]
  }
}
```

`prices` 逐行展开为等级、费用两列。等级在 1 至 64 内严格递增，单价和每级费用为 0 至 100000 的整数。旧记录没有 `id` 时，读取器按修订、图层、作用域和序号生成临时 ID。编辑该作用域或首次被引用时才写入身份。改名、重排和移动复用已有记录，保留未知字段。根级或 `layout` 内隐藏的 `windows` 可含 `pos`、`first`、`second`、`use`、`target`，范围收缩和删除目标时仍需校验。

## 5. 受管资源与修复

`Drill` 的目录为 `<世界>/serverconfig/codpattern/maps/deployment_practice/m-4472696c6c/`，后缀取地图名 UTF-8 字节的小写十六进制。

- `map.json` 由主包发布完整定义。`deployment/fees.json` 对应提供者文件 ID `fees`，使用 `devices.<设施 ID>` 保存数值单价和分级价格。按原有数据核对后合并，保留未修改记录与扩展字段。空图不会创建空费用文件。最后一条删除时，若顶层仍有扩展字段则保留文件。
- `deployment/owned.json` 由主包管理。设施和供电设施合计至多 256 个位置，单次提交最多变更 256 格，移动可能同时涉及旧格和新格。选择已加载且周围安全的空格，避开红石、液体、其他容器和重力方块。改名或删除地图前先在部署工具移除受管设施并保存。
- 在隔离副本中，移除已保存的设施方块，选择原对象，保持 ID、类型和位置不变，单独提交“修复设施”。旧图无归属凭证时仅可在空格显式补建。费用文件和相同材质均不能证明归属。可用其他方块占位或向木桶放入物品，验证服务端拒绝覆盖。遇到恢复阻断时保留整个测试世界、日志及事务文件，核对提供者和原始文件后按主包恢复指南处理。
- `deployment.fixture.measure` 是一次性 GameTest 压测开关。开启后额外注册 13 个索引文件，供 `benchmark` 设施测试。正常构建和运行保持关闭，不要对同一存档来回切换注册表。

## 6. 扩展与验证

新增一个纯数据图层时，先在 `PracticeDeployment` 的描述符添加 `layer(...)`，明确 ID、作用域、基数、锚点顺序和服务端动作。为新字段指定类型、默认值和限制，补齐四语键。当前读取与写回代码能遍历这种标准记录。若使用不同原生结构，请同时修改 `decode`、`counts`、`PracticeEdit.prepare` 和存储策略。用 `touchedScopes` 区分未发送的作用域与显式清空，分别生成 `Prepared.persisted` 和 `Prepared.runtime`，在 `validate` 中分开处理合法保存与开局条件。

- 选点可覆盖 `DeploymentProvider.picking()`，在内置检查后增加约束。`check` 成功返回空串，失败返回原因码。脚下选点允许 `hit` 为空。客户端预览与服务端校验共用约束，以服务端结果为准。
- 专用工具声明 `DeploymentToolBinding`，示例绑定 `deployment_fixture:practice_tool`。通用键和示例工具均开放 `READ`、`CREATE`、`SAVE`、`RESIZE`。若只允许专用工具执行某动作，从 `keyboard` 移除对应权限。客户端调用 `MapToolsClient.requestBound(binding, hand)`，其返回值仅表示发送请求。服务端按真实手别、注册物品、物品栈引用、NBT、维度和管理员权限持续检查。
- `checkpoint` 声明组件 `deployment_fixture:gate`。客户端经 `DeploymentComponents.register` 注册。“扩展编辑器”通过回调切换 `optional`，其他字段仍用通用表单。`render` 绘制旗标后返回 `false`，保留主包绘制。组件缺失或异常时相关编辑受限。有缓存的组件应实现 `release()`。
- 扩展世界设施时在 `PracticeResources` 声明固定文件路径与方块类型。`Plan.files` 省略键表示不动，`Optional.empty()` 表示删除。`before`、`after` 均需列出全部设施。提供者只返回变更计划，主包负责权限、归属、写盘及恢复。

[BaselineBootstrapCheck](src/test/java/dev/cdp/fixture/BaselineBootstrapCheck.java) 随双包构建执行。[PracticeEditTest](src/test/java/dev/cdp/fixture/v2/PracticeEditTest.java) 与 [PracticeResourcesTest](src/test/java/dev/cdp/fixture/v2/PracticeResourcesTest.java) 是带 `main` 的开发映射测试，分别覆盖两种布局的读写与校验，以及费用文件、修复和冲突计划。独立 `build` 编译这两个测试，但不自动执行它们。在已有的同映射 Forge 开发环境中，将映射后的主包、Forge 运行依赖及本例的 main、bootstrap、test 输出放到同一类路径后，可分别运行这两个入口。请用上面的隔离实例流程另行验证重混淆 JAR、客户端交互和世界持久化。
