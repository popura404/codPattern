# 主模组地图部署 API

适用环境为 Minecraft 1.20.1、Forge 47.4.0、Java 17。客户端与专服使用同一份主包。本章介绍的部署扩展自 `0.11.1b` 起提供，当前主包版本为 `1.0.0`。旧 `0.11.0b` 有原始包和扩展开发包两类构建，兼容旧包时先检查 `ModeModule.deploymentProviders()` 和所用方法。发布或排查问题时同时列出 Git 提交和分发包摘要。

- [独立示例及构建](../src/test/fixtures/deployment-addon/README.md) · [协议与最低版本](DEPLOYMENT-PROTOCOL.md) · [事务和恢复手册](DEPLOYMENT-RECOVERY.md) · [验证命令](DEPLOYMENT-CHECKS.md)
- [公开数据契约](../src/main/java/com/cdp/codpattern/app/match/deployment/api/) · [公开客户端扩展](../src/main/java/com/cdp/codpattern/client/gui/map/deploy/DeploymentComponents.java) · [示例实现](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/)
- 本章以 `com.cdp.codpattern.app.match` 为根包，`deployment.api` 下的名称省略包前缀。不要绑定内部网络包、工作区、事务类或混入访问器。

## 1. 选择接入方式

|需求|接入点|最低版本行为|
|---|---|---|
|已有初始点和动态点|保留原 `DeploymentContributor`、`DeploymentSchema` 和适配器。主包为旧贡献生成目录项|继续原工具、旧物品及原协议|
|只展示自定义布局|模块提供 `DeploymentProvider`，实现描述和 `DeploymentReader`，动作集为空，授权仅 READ|原有模式照常注册，跳过可选扩展|
|允许建图|提供运行时、ModeMapMutationProvider、空图工厂与存储注册，声明 create 与 CREATE|旧流程可建图时继续原流程|
|修改完整定义|追加 writer、validator、对应动作及 SAVE，使用 `ModeMapMutationProvider` 支持原子替换|缺接口时禁止尝试 V2 写入|
|修改边界|再声明 resize 与 RESIZE，复核所有保留内容，支持新实例替换|使用原有合法路径|
|维护附加文件或设施|实现可选 `DeploymentResources`，返回文件变更与完整布局|新旧包不能交替处理未决日志|
|特殊标记或字段控件|在独立客户端桥注册 `DeploymentComponents.Component`|缺组件的目标层只读|

一个规范模式只能有一个部署来源。原贡献已占用该模式时，不要再声明一份同模式 V2 提供者。现有 FTL 和 TDM 仍走各自 V1 操作，保留工具、NBT、配置结构与旧事务恢复。新模式无需登记主包分支。管理与部署各有独立的按键和物品入口，管理负责目录、详情、结束点、默认值及危险操作，部署负责建图和三维编辑。

## 2. 注册顺序

1. 在 Forge 模组初始化时调用 `ModeModules.contribute(module)`，赶在目录冻结前。已有模块只贡献一次。启用前先探测主包能力。最外层类、静态字段、方法签名、注解、自动订阅器都只能引用最低版本已有的类型。用独立桥类隔离新增 API，桥内故障应显式报告。[引导代码](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/DeploymentFixture.java)
2. `extension.ModeModule.definitions()` 提供规范模式名、别名、TeamPolicy、生命周期、计分板、运行时和持久化端口。无队模式可选 `TeamPolicy.NONE`。在 `RegisterFPSMSaveDataEvent` 注册 `MapStorageRegistration`、原生编解码器和读取回调。注册归属、目录和格式版本必须在存档生命周期内稳定。运行时提供 `roomHandle`、`listRoomHandles`，房间以规范 `RoomId.of(mode,name)` 区分。参见 [PracticeModule](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeModule.java)。
3. 模块的 `deploymentProviders()` 返回固定列表。每个提供者必须实现 `descriptor()` 与 `reader()`。其余入口为 `picking()`、`writer()`、`validator()`、`resources()`。权限按入口分别声明。注册时检查别名冲突、重复模式、重复描述或工具 ID、图层与字段、资源路径和引用。先让主包单装和主包加唯一测试附属分别通过发现测试。
4. 服务端目录基于当前会话授权过滤。客户端以服务端协商结果、模式、修订和描述指纹匹配。注册表描述保持确定性，语言、玩家、当前房间和实时状态不得决定它的字段顺序。改动存档含义时提高提供者版本，并单独制定原生数据迁移。不要将旧 ID 重用于不同实体。

### 声明一个可复用的有序路线

以下方法可放入独立示例的 V2 提供者类。使用 `import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*` 以及 `java.util.*`。图层的 `owner` 是提供者负责合并的定义路径。路径声明用于检测冲突，宿主无法替玩法实现原生字段的无损转换。

```java
static Layer gates() {
    var anchors = new LinkedHashMap<String, Pick>();
    anchors.put("left", Pick.BLOCK);
    anchors.put("right", Pick.BLOCK);
    return new Layer("route", "gate", Scope.GLOBAL, List.of("global"),
        Shape.OBJECT, Cardinality.ORDERED, 256, anchors, List.of(
            new Field("title", Kind.TEXT, true, "", 1, 64, List.of(), ""),
            new Field("optional", Kind.BOOLEAN, false, "false", 0, 1, List.of(), ""),
            new Field("next", Kind.REFERENCES, false, "", 0, 8, List.of(), "gate")),
        EnumSet.of(Action.ADD, Action.MOVE, Action.EDIT, Action.DELETE,
                   Action.REORDER, Action.CLEAR), "layout.gate", "");
}
```

将图层加入 `new DeploymentDescriptor(mode, id, version, create, resize, layers, keyboard, tools)`。上例的双锚点次序由 LinkedHashMap 固定，后继是稳定 ID 的有界列表。玩法若要求无环路线，应在校验器检查环路。另可为赛道设置计时区、为护送任务设置分段停靠点、为解谜设置多个触发器。复用分区、引用和表格即可。完整可运行实现见 [PracticeDeployment](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeDeployment.java)。

## 3. 描述、身份和字段

|构件|约束|
|---|---|
|section、layer|分区供 UI 组织。layer ID 在模式内唯一。键使用字母、数字和 `_./:-`，最多 128 个字符。每模式最多 64 层。可写层需声明非空且互不覆盖的 owner，不能同时拥有父路径和其子路径|
|scope、keys|TEAM 传真实队伍 ID，ROLE 传稳定职责键，SHARED 和 GLOBAL 各只声明一个键。前者表示跨分组共用数据，后者表示地图级数据。每层最多 128 个键。切换攻防和队伍译名不改变键|
|shape、anchors|POINT 一个锚点，BOX 两个具名角点，OBJECT 为 1～32 个具名锚点。保留原角点顺序，判断包含关系时另算规范化范围。若同高区域需要额外覆盖一层，提供者自行校验有效高度和显示语义|
|cardinality、max|SINGLE 上限为 1，MANY 独立多项，ORDERED 允许显式重排。每作用域上限 1～8192，整份可编辑视图最多 8192 个元素|
|Element|参数为 id、layer、scope、anchors、yaw、pitch、fields。方块坐标使用 BlockPos，维度由视图给出。角度为有限度数，偏航范围 ±360°，俯仰范围 ±90°。元素 ID 在整图唯一，同坐标、同名称也必须可区分|
|字段数据|每层最多 32 个字段。值为 `Map<String,List<String>>`，标量一个字符串，引用按列表顺序，表格按行展平。每个字符串最多 512 UTF-8 字节，还须符合单元素、快照和上传字节限制|
|字段条件|Field 的参数依次为 id、kind、required、initial、min、max、options、target，还可追加 unit、visibleWhen、writableWhen。空条件始终满足。Condition 读取另一个字段首值，缺失作空串，按值集合判断，可反转。修改必须同时满足前后状态的可写条件。分步启用依赖字段再编辑它|

BOOLEAN 接受 true 或 false。INTEGER 使用十进制整数，DECIMAL 必须可转换为有限数，两者校验上下限。TEXT 检查必填、控制符与最大码点数。最短长度由附属校验。缺失或空列表在字段可见且必填时会被拒绝。ENUM、RESOURCE 只允许 options 中的值，资源键还须符合命名空间格式，提供者负责候选真实可用。REFERENCE 与 REFERENCES 的 target 指定目标层，列表去重，上限为声明 max 与 64 中较小值，max 为 0 时取全局上限。TABLE 的 options 给出 1～8 个列键，最多 64 行，max 可降低行数。列的数值范围、跨行唯一性、价格曲线等由校验器保证。

有原生身份时沿用它。旧数组没有 ID 时，可按修订、分区、图层 ID、作用域和源序号建立服务器端身份表，在这一基线的全部操作中保持稳定。保存后重读。禁止按坐标或重排后的下标合并隐藏字段。分清缺失、显式空数组和零值。已下发的隐藏字段依然对客户端可见，保密数据必须留在服务端。

## 4. 建图、目录和摘要

建图和编辑是两次独立事务。空目录中，拥有 CREATE 的模式可以新建。工厂用原生默认值创建合法空定义，包含地图名、模式、维度、双角和必要规则。结束传送点可选，由注册流程应用已有默认值。不得将构造过程变成主动保存、发包或放置设施。使用原存储注册的规范目录，不能把玩家输入拼接成路径。成功后刷新目录并读回新地图，只有收到新基线才能编辑。失败时按操作号查询，不能按名称猜测本次是否创建成功。

`DeploymentReader.Context` 提供 room、revision、dimension、map。只在服务端线程借用 map，不能跨请求缓存该对象。替换后旧引用失效。

- `read(context)` 返回完整可编辑视图。省略服务端秘密，返回稳定的实际顺序。由服务端明确拒绝超限的视图，不能截掉远端内容后再提交。
- `summary(context)` 返回 `DeploymentSummary(List<Count>, status)`。每个 Count 的 layer 和 scope 必须存在，数量不超过图层上限，同一组合仅一次。空分区返回 0，未提供与读取失败分别处理。共享项只计一次。示例的状态为 `ready` 或 `not_ready`。目录不逐行生成编辑视图，管理详情才请求授权摘要。用原生索引计算计数，在切换房间或修订后放弃旧结果。
- 让摘要和启动入口复用同一套开局条件。保存校验通过只表示定义可持久化，START 警告不自动为附属实现开局拦截。无队模式不得借用固定双队的开局逻辑。

## 5. 选点策略、工具与服务器调用

|Pick|目标|额外责任|
|---|---|---|
|BLOCK|射线命中的方块|提供者检查材质、表面类型和业务几何|
|ADJACENT|沿命中面取相邻格|检查替换、占用与设施归属|
|ABOVE|命中格正上方|即使命中侧面也向上取格|
|STANDING|命中格上方的可站立位置|独立检查地面、脚部、头顶、碰撞和地图范围|
|FEET|服务器记录的玩家脚下格|每次记录获取新凭据，失效后重新记录|

`DeploymentPickPolicy.check(level,layer,anchor,target,hit)` 返回空串表示通过，否则返回可显示的原因码。脚下点的 hit 可为空。回调应当只读，使用两端可用的共同类型。主包负责相机、视线和目标的复验，策略可以增加玩法限制。已有位置仅改属性时不会重新射线命中，必须在最终状态仍成立的规则交给 validator。地图选角拒绝流体。自由相机水平 112、垂直 96、射线 512 格，沿用原正交偏移约束。服务端检查边界、维度、区块和目标有效性。

`DeploymentToolBinding(id,item,hands,access)` 分离绑定 ID 和注册物品 ID。hands 只列允许的手。专用工具通过绑定授权，按键使用 descriptor.keyboard。READ 是其他授权的基础，RESIZE 还需要 SAVE。物品的客户端入口见 [PracticeTool](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeTool.java)。普通界面由宿主管理网络和会话。服务端不会采信客户端传入的管理员身份、物品或任意模式权限。

若实现附属自己的服务端管理操作，使用 `DeploymentAccess`。所有调用均在服务端线程上执行，调用前确保玩家拥有管理员权限、存活并实际持有已注册的工具。一个玩家同时只保留一个会话。

1. `open(player,binding,hand)` 返回可选 Handle。用 `catalog(player,handle)` 获取 Capability 的模式、指纹和动作交集。只展示已授权项。切换物品、换维、死亡或撤权后旧授权不能继续写。
2. 已有图用 `read(player,handle,room)` 获取 DeploymentView。检查 blocked 为空并确认动作授权。新图调用 `create(player,handle,operation,request)`，使用父包的 DeploymentCreation。建图完成后重读。
3. 新放置或移动锚点提供真实的 DeploymentPicking.Hit。脚下模式调用 `feet(player,handle,room,layer,anchor)`，用其 position 和 proof。省略层与锚点的重载只适用于唯一脚下锚点，多个候选时必须显式指定。凭据限本次选图、图层、锚点与位置，36000 Tick 过期，同批不得复用。
4. 在发送前保存 operation UUID、房间和 `digest(delta)` 或 `digest(request)`。使用 `save(player,handle,operation,delta)`。收到 queued 表示已入队，留待后续 Tick 查询。通过 `status(player,handle,room,operation,digest)` 或 `creationStatus` 查询。控制查询频率，禁止在服务器线程自旋等待。
5. `problems(player,handle,operation)` 取得当前最近操作的问题。成功后重读服务端视图再进行下一批。离开时调用 `close(player,handle)`。断线后须获新授权再查旧回执。查询不到结果时暂停写入，按[恢复手册](DEPLOYMENT-RECOVERY.md)处理。

## 6. 批量变更和完整定义

所有修改均由编辑事务即时持久化的模式，可在 `MapStorageRegistration.DefinitionPolicy` 实现 `public boolean requireUnchangedBatchDefinition()` 并返回 `true`。默认关闭，以保留需要批量落盘的原有模式行为。启用后，批量保存和停服回调只核验已有地图，磁盘缺图或编解码后内容与运行态不符会记入该图的失败报告。核验成功保留原文，包括未建模字段。单图编辑、结束点设置和清除仍走原有授权写入。兼容不含该默认方法的旧主包时，附属需在旧包批量回调中自行保持相同的只读约束。

`DeploymentDelta(room, revision, fingerprint, range, edits)` 绑定整份视图。range 可空，非空为带选角依据的 DeploymentRange。先模拟有序操作，最后检查身份、基数、引用和边界，允许同批移走越界对象再缩图。每个 Edit 的 Key 为 section、layer、scope、id。以下操作仍受图层 actions 约束。

|动作|输入与语义|
|---|---|
|ADD|新 ID 与完整元素，提供锚点证据。有序层可用 relative 指定后继，空串表示末尾|
|MOVE|同 ID，提供完整移动后元素，仅变动锚点附证据。其余数据保持原值|
|ROTATE、EDIT|仅允许修改朝向或字段，保持其他部分。属性按完整字段集合提交|
|REORDER|relative 为同一组的下一元素或空串。位置与身份不变|
|DELETE|移除指定元素，必须处理残留引用|
|CLEAR|Key.id 为空，expected 给出当前作用域清空前数量|
|MERGE|从同层另一作用域复制，relative 为来源 ID，新身份和目标作用域，内容必须一致。expected 是当前目标数量。通过 donors 追溯原生来源，若要移走来源需另行删除|
|REPAIR|只对声明支持的元素发出显式修复意图。不得覆盖第三方已经改写的目标|

除 CLEAR、MERGE 外 expected 为 -1。没有 value 的操作不要传空壳对象。引用目标被删除时，必须在同批删除引用或指向新目标。整个 delta 最多 32768 项，仍受 2 MiB 编码预算约束。即使工作集可读也可能无法在一次提交中重写全部内容。

**数据写入的分工**

1. `DeploymentWriter.prepare(Base,Candidate)` 只做纯转换。Base 包含分离的 persisted 和 runtime JSON 以及旧元素。Candidate 包含新双角、最后元素顺序、touchedLayers、repairs、touchedScopes 和 donors。按身份分别合并两份定义，用 `Prepared(persisted,runtime)` 返回完整结果。原生未知字段、独立规则、其他作用域与未触及的缺失字段需逐一保留。遇到无法证明的映射应拒绝写入。[无损转换示例](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeEdit.java)
2. `DeploymentValidator.validate(prepared,candidate,purpose)` 返回 Issue 列表。SAVE 检查文件一致性、隐藏对象、引用闭环约束、有效高度和玩法硬限制。通过后才检查 START，例如尚未放齐起点。Issue 指明 code、translationKey、args、element、field。用空字符串表示不适用的定位项。服务端最多返回 64 项，避免回传秘密或大段异常文本。
3. 运行时端口用 `captureDefinition` 提供当前完整状态，`createRenamed` 等创建可独立验证的候选实例，按持久化端口契约移交和退役。不要在构造器里销毁原队伍、修改原实例或向外发布。范围、结束点、旁观中心、小地图、规则缓存和计分板归属要随新实例同步检查。宿主无法推断附属的私有缓存。
4. 文件与世界资源只由 `DeploymentResources` 描述。提交、自动保存、重启和删除必须能在缺少客户端时运行。具体注册、限制和回退见恢复手册。

## 7. 客户端控件、渲染与本地草稿

通用界面自动生成分区、作用域切换、对象清单、属性、表格和引用选择。需要专门交互时，为图层填写 component 资源 ID。[GateComponent](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/GateComponent.java) 演示了编辑按钮和锚点标记。示例实际使用 checkpoint、label 和 deployment_fixture:gate。如果采用前文的 gate、title 命名，请自行实现同名组件，并将图层构造函数末尾的空串改为 myaddon:gate。只在物理客户端确认扩展存在后注册。

```java
DeploymentComponents.register(ResourceLocation.parse("myaddon:gate"), new GateComponent());
```

- `edit(layer,element,accept)` 返回是否接管。复制原值，修改后将字段映射交给本地草稿。不要直接改地图、发写包或缓存旧会话。
- `render(layer,element,graphics,anchors,selected)` 接收屏幕逻辑坐标和选中状态。屏外锚点可能缺失。返回是否接管。避免每帧读盘或创建大型列表，保持图形状态平衡。
- `release()` 释放临时引用和缓存，允许重复调用。同一 ID 禁止重复注册。缺失或异常组件停止编辑，服务端仍独立检查授权和数据。
- 在附属资源下提供 zh_cn、zh_tw、en_us 和 ja_jp，保持参数类型一致。参照[示例语言文件](../src/test/fixtures/deployment-addon/src/main/resources/assets/deployment_fixture/lang/)。问题参数最多 8 个，每个不超过 128 个字符。code、元素 ID 与字段 ID 各不超过 128，translationKey 不超过 256。

**实际流程**

1. 在部署入口选择地图，未建图时先提交名称与双角。地图管理入口独立展示摘要，不能借用管理授权提交部署。
2. 左键依次选取锚点，右键或 Esc 取消未完成步骤。普通放置可连续操作，单例替换和清空需确认。重叠时轮换目标，跨层先明确选中再拖动或删除。
3. 当前地图共用 256 步历史，包括范围和跨层操作。撤销后新编辑会截断重做分支。提交时先解析当前输入，再按分区审查变更。
4. 在实例下的 `codpattern/drafts` 保存本地草稿，按玩家、服务器或本地世界路径、世界身份、维度和目标隔离。新旧格式分别读取，V2 还检查修订和描述指纹。约 750 ms 防抖。脚下凭据恢复后需要重录。内存暂存警告出现时保留当前界面，排查磁盘空间、权限或过大的编辑记录。
5. 收到 stale 时保留草稿，核对服务端新基线再决定重做或丢弃。出现 unknown_result 时查询原操作，禁止自动换 ID 重发。草稿不可替代服务器备份。

## 8. 接入检查与适用范围

|数据类型|先实现的接口|适配器需自己验证的内容|
|---|---|---|
|生存波次和设施|GLOBAL 点、OBJECT 多锚点、TABLE、REFERENCE、DeploymentResources|波次引用、隐藏设施、关卡分组、费用表、开门条件。受控材质以外的方块需要另行设计安全执行器|
|攻守交换和目标点|ROLE、SINGLE、BOX、可站立策略|职责键与队伍换边分离，目标、拾取物和双区几何按原规则核准|
|动态阵营与共用点|ROLE、SHARED、GLOBAL、MERGE|原生阵营、共享候选、结束点和边界。空配置与默认生成分开处理|
|轮转区域|ORDERED BOX、TEXT、REORDER|顺序、稳定身份、重名、反角与有效高度。不能按名称重建数组|
|巡逻、竞速、分支路线|FEET、ORDERED OBJECT、REFERENCES、客户端组件|多锚点顺序、后继存在性、环、分支与必经点规则|

交付前至少走一次无图创建、读回、混合编辑、撤销重做、断线核对、同图冲突、正常结束与强制结束、两轮重启、缺提供者隔离及恢复。独立检查未知字段、隐藏对象和附加文件。先用旧包及本次分发包分别启动同一个附属 JAR，再验证两个方向混装。性能测试用真实玩家规模和部署磁盘，特别记录最慢 Tick。硬上限是拒绝边界，不代表实时性能保证。Windows 多文件实测存在明显长尾，不建议在运行对局时做大批设施变更。

正式附属还需维护游戏规则、队伍管理、存档迁移、武器与背包、业务脚本和启动判定。示例不注册四个正式模式，移除示例后干净主包仅有两种内置模式。

## 9. 专用工具和附属兼容补充

- 原版 0.11.0b 没有 V2。A8 至本次补充之间的开发包也没有以下新增方法。采用这些能力前再检查 DeploymentAccess.toolPoint 等所需方法。不要只比较版本号。
- 专用工具在服务器完成原生取点、距离、命中与操作权限检查后，调用 DeploymentAccess.toolPoint(player,handle,room,layer,anchor,position)。只接受已绑定专用工具的同图写会话。将返回的 proof 放入对应 Edit.feet，不能同时传同一锚点的 hits。凭据与读取基线绑定，提交时重新检查位置、站立、流体及替换条件。FEET 仍用原方法。策略 check 在工具凭据路径的 hit 可空。此入口不提供网络消息，禁止直接转发未经验证的客户端坐标。
- DeploymentAccess.save 和 create 可多传一个 Consumer<DeploymentResult>。只有新入队且执行的请求触发服务端线程回调，立即错误和历史结果通过返回值处理。会话失效会取消排队，旧工具应保留待核对状态和超时机制。提交前不要改动物品 NBT。
- DeploymentPickPolicy.floorBelow(layer) 默认关闭。仅 BOX 的 BLOCK 锚点可明确声明位于地图下界正下一层的支撑面，水平方向仍在图内。实际有效区域由提供者复核。
- DeploymentResources.horizontalFacings() 可为非原版、无方块实体的设施声明 kind 到 north、south、east、west 的固定映射。blocks() 按每个方向提供对应 kind。只允许水平朝向及可选的未激活 powered，不支持任意 NBT。恢复时校验注册、归属和朝向。不得声明具有额外放置或移除副作用的方块。变更这些规则时提高提供者版本。
- 实现 `DeploymentResources.managementLayout()` 可让地图管理接管已登记的水平朝向设施。返回类型为 `Optional<Function<JsonObject, List<DeploymentResources.Placement>>>`，默认返回空，保留先移除设施再操作的限制。函数接收已校验的原生地图定义，必须像部署的 `Plan` 一样还原完整布局，每个设施有唯一原生 ID、已登记的朝向类别和方块坐标。只读取传入的定义，恢复时可能尚无运行实例。
- 改名时宿主核对磁盘、运行态、清单、维度及其他地图的归属，只更新新目录的地图名与所有权清单。删除要求布局与清单完整一致、区块已加载、世界原像相符、相邻方块安全、最多 256 个非相邻设施。提交后由宿主清理、回读区块并发出完成回执。出现区块不可用时自动重试，遇到第三方改动时保留归档和保护锁，详见[恢复手册](DEPLOYMENT-RECOVERY.md)。旧图没有归属清单时仍不会代为删除世界方块。
- EndTeleportService.clear(player, room, revision) 仅清空单图结束点。客户端 TdmHudOverlay.renderSharedThrowableSlots 供附属 HUD 调用。大厅自动查找 displayNameKey 加 .subtitle 的翻译，副标题和已加入提示各自独立。
