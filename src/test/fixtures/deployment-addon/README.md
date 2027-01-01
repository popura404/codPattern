# 部署 API 独立示例 · 训练场

这是一个可单独构建的 Forge 测试模组。它注册无队伍玩法 `practice` 和部署提供者 `deployment_fixture:practice`，复用主模组的 3D 部署工具和地图管理页。训练场可建图、编辑、保存和重启读回，拒绝玩家入场及开局。请仅在独立测试实例中使用。

## 1. 从独立目录打包

保留本目录下的 [settings.gradle](settings.gradle)、[build.gradle](build.gradle)、`src/` 和本说明即可。不要复制 `build/`、`.gradle/` 或主仓的类目录。示例不带 Gradle 包装器，可使用已安装的 Gradle 8.8，或在命令中将 `gradle` 换成外部 8.8 包装器的绝对路径。

- 构建环境为 JDK 17、Minecraft 1.20.1、Forge 47.4.0。脚本指定 ForgeGradle 6.0.54、Librarian 1.2.0.7-dev-SNAPSHOT 及 Parchment 2023.09.03-1.20.1。首次解析需可用的插件与依赖仓库，缓存齐备后可加 `--offline`。使用离线缓存时保持相同的 `GRADLE_USER_HOME`。
- `mainJar` 必填，指向完整的 CodPattern 1.0.1 或更新版本的分发 JAR。独立工程只从该文件映射主模组依赖。请先将文件的 SHA-256 和 SHA-512 与同批发行清单核对。主仓类目录、精简 API 包和单独的 Modern UI 均不满足要求。
- 示例版本 2 对接主协议 `26`、扩展通道 `codpattern:deployment_v2` 版本 `2` 及握手次版本 `2`。客户端与服务端必须安装匹配的主包和示例。旧主包会被依赖范围拦截。
- 下面的 PowerShell 命令在本目录执行，按实际位置调整候选包路径。

```powershell
$candidate = (Resolve-Path '..\candidate\codpattern-1.0.1.jar').Path
gradle --no-daemon build "-PmainJar=$candidate"
if ($LASTEXITCODE -ne 0) { throw '构建或校验失败' }
$fixture = '.\build\libs\deployment-fixture-2.jar'
Get-FileHash -LiteralPath $fixture -Algorithm SHA256
Get-FileHash -LiteralPath $fixture -Algorithm SHA512
```

`reobfJar` 生成重混淆的 `build/libs/deployment-fixture-2.jar`。`check` 运行第 6 节的三个 JVM 测试，并通过 `verifyFixtureJar` 核对直接注册、公共代码的客户端隔离、四语键与参数、类清单和主包依赖，拒绝嵌套 JAR、主包类及测试类混入。实际装卸与联网仍需在隔离实例验证。

## 2. 在隔离实例运行

1. 建立全新的 Forge 47.4.0 客户端和专用服务端实例。两侧 `mods/` 均放同一份示例 JAR、同一份主包和符合主包要求的 TaCZ（至少 1.1.6）及其运行依赖。完整主包已内嵌 Modern UI。每个实例只放一份主包。按 Forge 实例的正常方式启动新世界和客户端。
2. 查看双方日志，应出现一次 `Deployment fixture: practice module contributed`。先尝试以普通玩家打开部署页，确认拒绝访问。再用权限等级至少 2 的管理员进入当前维度。
3. 在控制设置中绑定“打开地图部署”。分别用部署键、主手和副手的通用部署仪 `codpattern:map_deployment_tool` 进入，三次均应列出训练场。副手测试时主手留空。替换物品栈后原物品会话应失效，键盘会话不依赖物品。旧版潜行右击烈焰棒的监听已移除，原版物品及其 NBT 不授予权限。“打开地图管理”和地图管理工具只执行管理操作。
4. 在“地图部署”选“新建地图”，选择“训练场”。右键选两块实心方块作为角点，确保 X、Y、Z 均有跨度，必要时填写高度覆盖值。建议选开阔平坦地面，范围包括地面、脚位和上方空间。命名为 `Drill`，点击“注册并开始部署”。空图此时已独立注册。
5. 切换到“起始点”分区，选择“角色出生点”的攻方、守方和“共享候选点”，分别用“部署”工具左键点一次可站立顶面。在“场地布置”中按提示依次选择两角，创建两个水平不相交的区域，命名为 `A`、`B`。选“设施”，点击空地的顶面，在属性里把“区域”引用设为 `A`，保留默认金块和价格 25。可以试用 Ctrl+Z、Ctrl+Y 和区域上移、下移。
6. 按 Ctrl+S，复核当前地图的改动后确认。等待服务端结果。若提示保存结果不确定，先“核对保存结果”。另开“地图管理”，选择“训练场”与 `Drill`，部署检查应显示攻守各 1、共享 1、区域 2、设施 1，状态为“已满足部署条件”。这个状态只表示满足示例的 `START` 校验条件。缺少任一角色点或不足两个区域时仍允许保存合法草稿，摘要为 `not_ready`。
7. 正常停服，重启同一测试世界。核对区域顺序、设施引用、价格、方块和管理统计。另做一份无未决事务的隔离副本，停服后移除双方示例 JAR 并重启。确认只剩内置模式，训练场原生目录未被接管。停服并装回同版示例后复核原图。

**升级保护**　描述符与指纹已改变。若存在旧版未决事务，先保全现场并用原配套版本完成恢复和重启复核，再停服备份整个世界、主包及示例。仅在副本上配套升级。保留原有日志，重新读取旧草稿对应的地图并检查差异。不要改写指纹或自动重放旧草稿。

## 3. 源码索引和调用顺序

| 文件 | 在自己的附属中对应的工作 |
| --- | --- |
| [mods.toml](src/main/resources/META-INF/mods.toml) · [pack.mcmeta](src/main/resources/pack.mcmeta) | 模组 ID 为 `deployment_fixture`，主包依赖 `[1.0.1,)`，两端安装。 |
| [DeploymentFixture.java](src/main/java/dev/cdp/fixture/DeploymentFixture.java) | 唯一 Forge 入口，直接调用 `ModeModules.contribute(new PracticeModule())`。 |
| [PracticeModule.java](src/main/java/dev/cdp/fixture/v2/PracticeModule.java) | 实现 `ModeModule`、`GameModeRuntimeProvider`、`ModeMapMutationProvider`。贡献玩法定义、空图工厂、房间查询、完整定义、改名、保存、删除、退役及存储事件。 |
| [PracticeMap.java](src/main/java/dev/cdp/fixture/v2/PracticeMap.java) | `BaseMap`、房间句柄、结束传送和清理。`TeamPolicy.NONE` 下的角色不会创建队伍。 |
| [PracticeData.java](src/main/java/dev/cdp/fixture/v2/PracticeData.java) | 原生完整定义、Codec、边界与维度、结束点、加载校验、自动保存保护及缓存的摘要。 |
| [PracticeDeployment.java](src/main/java/dev/cdp/fixture/v2/PracticeDeployment.java) | 提供者及读取器。`descriptor()` 声明分区、图层、字段、动作和统一权限。`read()` 投影元素，`summary()` 返回分作用域计数。 |
| [PracticeEdit.java](src/main/java/dev/cdp/fixture/v2/PracticeEdit.java) | `validateInput` 在转换前定位重复或乱序价格等级。`prepare` 分别合并磁盘与运行定义。`validate` 校验候选，`inspect` 也用于原生读回。问题携带元素 ID、字段和翻译键。 |
| [PracticeResources.java](src/main/java/dev/cdp/fixture/v2/PracticeResources.java) | 声明文件与方块白名单，生成文件差异及完整设施前后清单。 |
| [PracticeContent.java](src/main/java/dev/cdp/fixture/v2/PracticeContent.java) | 声明五个内容动作。服务端额外核对管理员、动作声明、读写权限及目标模式。 |
| [PracticeClient.java](src/main/java/dev/cdp/fixture/v2/PracticeClient.java) · [PracticeDraft.java](src/main/java/dev/cdp/fixture/v2/PracticeDraft.java) | 物理客户端注册页面回调。演示临时笔记、选点取消、丢弃确认、返回与清理。 |
| [GateComponent.java](src/main/java/dev/cdp/fixture/v2/GateComponent.java) | 切换检查站属性，在所选锚点绘制旗标。 |
| [语言文件](src/main/resources/assets/deployment_fixture/lang/) | `zh_cn.json`、`zh_tw.json`、`en_us.json`、`ja_jp.json`。模式名使用 `mode.deployment_fixture.practice`，图层和字段使用 `deployment.deployment_fixture.practice.<id>`，错误增加 `error.`。 |

`PracticeModule.deploymentProviders()` 返回一个提供者。客户端注册限于 `Dist.CLIENT` 的 `FMLClientSetupEvent`。工作台按授权、协商结果和描述符指纹筛选可用动作，示例没有独立开屏入口、部署快捷键或地图写入包。

### 3.1 内容页与权限验证

动作均使用 `deployment_fixture` 命名空间。创建者在工作台中选择训练场模式，先在空目录测试全局动作，再用已保存的 `Drill` 复核其他入口。若主地图有未提交改动，先测试取消切页保留草稿，再选择保存或放弃。

| 动作路径 | 范围和权限 | 操作与期望 |
| --- | --- | --- |
| `global_notes` | 全局 · SAVE | 无地图时可进入，页面无房间和修订。访问任一地图还须逐图复核。 |
| `map_notes` | 地图 · SAVE | 显示当前地图和修订，输入笔记后返回。取消丢弃应保留原文，确认丢弃后重开应为空。 |
| `gate_notes` | 元素 · SAVE | 保存并选中一个检查站，核对页面显示的稳定 ID。切换至其他层后不可复用此跳转。 |
| `pick` | 地图 · SAVE | 在图内选方块，检查坐标。再次取点后取消，应保留上一次坐标。越界点击不得产生结果。 |
| `inspect` | 地图 · READ | 只显示地图和修订，不能改笔记、取点或获得写入授权。 |

笔记与取点结果仅存于当前页面。取点调用 `Page.pick(room, true, callback)`，收到服务端核实的方块后用 `stopPicking()` 返回。取消由宿主恢复子屏。取点不产生地图差量的脚下证明。确认框通过 `Page.show` 切换，`Page.finish` 返回父工作台。撤权、断线或正常退出时由 `Factory.release` 清理草稿和未完成请求。不要在 `Screen.removed()` 中丢弃草稿，临时切页也会触发它。

若附属另有独立内容文件，收到每条业务消息及异步落盘前都要在逻辑服使用 `DeploymentContent.authorize(player, page, action, target, write)` 复核，并自行检查业务权限和文件版本。全局动作先传空目标，再逐图核验。独立文件成功发布后在同一调用栈中用 `DeploymentContent.committed(player, previous)` 请求刷新，失败立即停止继续编辑。本例不发布独立文件，也不向地图写入笔记或坐标。

## 4. 图层与原生定义

描述符版本为 4，样本地图存档 `schemaVersion` 为 1。`layout.<图层>.<作用域>` 保存记录数组。未写作用域时读取空列表，显式清空会写入 `[]`。旧定义无 `layout` 时使用根级图层并保持原结构。下表中未标明作用域的图层均为 `global`。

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
- `unifiedAccess()` 显式声明 `READ`、`CREATE`、`SAVE` 和 `RESIZE`。宿主对部署键及通用仪的两手来源统一校验。只读提供者只声明 `READ` 时，不能由目录可见性推断写入权限。
- `checkpoint` 声明组件 `deployment_fixture:gate`。客户端经 `DeploymentComponents.register` 注册。“扩展编辑器”通过回调切换 `optional`，其他字段仍用通用表单。`render` 绘制旗标后返回 `false`，保留主包绘制。组件缺失或异常时相关编辑受限。有缓存的组件应实现 `release()`。
- 扩展世界设施时在 `PracticeResources` 声明固定文件路径与方块类型。`Plan.files` 省略键表示不动，`Optional.empty()` 表示删除。`before`、`after` 均需列出全部设施。提供者只返回变更计划，主包负责权限、归属、写盘及恢复。

独立构建的三个测试使用指定分发 JAR 的开发映射，执行日志应分别出现以下结果。

- [PracticeContentTest](src/test/java/dev/cdp/fixture/v2/PracticeContentTest.java) 输出 `PracticeContentTest OK`，覆盖统一描述符、五个动作、只读伪造、无图及跨模式边界、检查站组件、取消和迟到回调。
- [PracticeEditTest](src/test/java/dev/cdp/fixture/v2/PracticeEditTest.java) 输出 `PracticeEditTest OK`，覆盖两种原生布局、未知字段、稳定引用、保存和开局校验。
- [PracticeResourcesTest](src/test/java/dev/cdp/fixture/v2/PracticeResourcesTest.java) 输出 `PracticeResourcesTest OK`，覆盖费用文件、设施修复、占位和冲突计划。

真实玩家授权、跨房间复用、撤权、工作台挂起与返回、世界持久化和重混淆包加载需要宿主 GameTest 和隔离客户端、专服分别验证。
