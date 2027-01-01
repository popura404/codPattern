# 主模组地图部署 API

**最低主包 1.0.1**，Minecraft 1.20.1、Forge 47.4.0、Java 17。客户端和专服须安装同一套分发包。统一入口使用主协议 26、部署通道 2、握手次版本 2。旧附属的物品绑定、预览贡献、直接写入和自定义坐标证明 API 已删除，二进制不兼容。升级前用原配套版本完成未决事务，备份世界，再一起更新主包和全部附属。记录基线提交、未提交差异和 JAR 的 SHA-256、SHA-512。

- [独立示例及构建](../src/test/fixtures/deployment-addon/README.md) · [协议与最低版本](DEPLOYMENT-PROTOCOL.md) · [事务和恢复手册](DEPLOYMENT-RECOVERY.md) · [验证命令](DEPLOYMENT-CHECKS.md)
- [公开数据契约](../src/main/java/com/cdp/codpattern/app/match/deployment/api/) · [公开客户端扩展](../src/main/java/com/cdp/codpattern/client/gui/map/deploy/DeploymentComponents.java) · [示例实现](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/)
- 本章以 `com.cdp.codpattern.app.match` 为根包，`deployment.api` 下的名称省略包前缀。不要绑定内部网络包、工作区、事务类或混入访问器。

## 1. 选择接入方式

|需求|接入点|未满足条件时的处理|
|---|---|---|
|已有初始点和动态点|保留原 `DeploymentContributor`、`DeploymentSchema` 和适配器。主包为旧贡献生成目录项|仅保留内置 V1 的创建、出生点和预览路径|
|只展示自定义布局|模块提供 `DeploymentProvider`，实现描述和 `DeploymentReader`，动作集为空，授权仅 READ|原有模式照常注册，跳过可选扩展|
|允许建图|提供运行时、ModeMapMutationProvider、空图工厂与存储注册，声明 create 与 CREATE|禁用新建|
|修改完整定义|追加 writer、validator、对应动作及 SAVE，使用 `ModeMapMutationProvider` 支持原子替换|缺接口时禁止尝试 V2 写入|
|修改边界|再声明 resize 与 RESIZE，复核所有保留内容，支持新实例替换|禁用范围提交|
|维护附加文件或设施|实现可选 `DeploymentResources`，返回文件变更与完整布局|新旧包不能交替处理未决日志|
|特殊标记或字段控件|在独立客户端桥注册 `DeploymentComponents.Component`|缺组件的目标层只读|

一个规范模式只能有一个部署来源。原贡献已占用该模式时，不要再声明一份同模式 V2 提供者。现有 FTL 和 TDM 仍走各自 V1 操作，保留工具、NBT、配置结构与旧事务恢复。新模式无需登记主包分支。管理与部署各有独立的按键和物品入口，管理负责目录、详情、结束点、默认值及危险操作，部署负责建图和三维编辑。

## 2. 注册顺序

1. 在 Forge 模组初始化时调用 `ModeModules.contribute(module)`，赶在目录冻结前。已有模块只贡献一次。附属在 `mods.toml` 声明必需依赖 `codpattern`，版本范围 `[1.0.1,)`，双端加载。直接引用声明的 API，使用物理端隔离的类注册控件。[引导代码](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/DeploymentFixture.java)
2. `extension.ModeModule.definitions()` 提供规范模式名、别名、TeamPolicy、生命周期、计分板、运行时和持久化端口。无队模式可选 `TeamPolicy.NONE`。在 `RegisterFPSMSaveDataEvent` 注册 `MapStorageRegistration`、原生编解码器和读取回调。注册归属、目录和格式版本必须在存档生命周期内稳定。运行时提供 `roomHandle`、`listRoomHandles`，房间以规范 `RoomId.of(mode,name)` 区分。参见 [PracticeModule](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeModule.java)。
3. 模块的 `deploymentProviders()` 返回固定列表。每个提供者必须实现 `descriptor()` 与 `reader()`。其余入口为 `picking()`、`writer()`、`validator()`、`resources()`、`contentActions()` 与 `contentPolicy()`。主手、副手、按键共用 `unifiedAccess`。注册时检查别名冲突、重复模式、重复描述或内容动作 ID、图层与字段、资源路径和引用。先让主包单装和主包加唯一测试附属分别通过发现测试。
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

将图层加入 `new DeploymentDescriptor(mode, id, version, create, resize, layers, unifiedAccess)`。上例的双锚点次序由 LinkedHashMap 固定，后继是稳定 ID 的有界列表。玩法若要求无环路线，应在校验器检查环路。另可为赛道设置计时区、为护送任务设置分段停靠点、为解谜设置多个触发器。复用分区、引用和表格即可。完整可运行实现见 [PracticeDeployment](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeDeployment.java)。

## 3. 描述、身份和字段

|构件|约束|
|---|---|
|section、layer|分区供 UI 组织。layer ID 在模式内唯一。键使用字母、数字和 `_./:-`，最多 128 个字符。每模式最多 64 层。可写层需声明非空且互不覆盖的 owner，多个根用逗号分隔。不能重复，不能同时拥有父路径和其子路径|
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

## 5. 选点策略与授权

|Pick|目标|额外责任|
|---|---|---|
|BLOCK|射线命中的方块|提供者检查材质、表面类型和业务几何|
|ADJACENT|沿命中面取相邻格|检查替换、占用与设施归属|
|ABOVE|命中格正上方|即使命中侧面也向上取格|
|STANDING|命中格上方的可站立位置|独立检查地面、脚部、头顶、碰撞和地图范围|
|FEET|服务器记录的玩家脚下格|每次记录获取新凭据，失效后重新记录|

`DeploymentPickPolicy.check(level,layer,anchor,target,hit)` 返回空串表示通过，否则返回可显示的原因码。脚下采样及最终世界复核时 hit 可为空。回调应当只读，使用两端可用的共同类型。主包负责相机、视线和目标的复验，策略可以增加玩法限制。已有位置仅改属性时不会重新射线命中，必须在最终状态仍成立的规则交给 validator。地图选角拒绝流体。自由相机水平 112、垂直 96、射线 512 格，沿用原正交偏移约束。服务端检查边界、维度、区块和目标有效性。

主手和副手使用 `codpattern:map_deployment_tool`，按键也由主仓处理。`unifiedAccess` 至少要有 READ 才能使用服务端协商的其他能力。CREATE 要求建图声明、工厂、实例与持久化支持，SAVE 要求写入器、校验器和合法动作，RESIZE 同时需要 SAVE 与范围声明。进入管理界面只提供摘要读取，不能借用其会话布局。失权、换栈、切换世界、连接变化或超时都会使相应凭证失效。

只有 FEET 能使用宿主采样的证明。证明绑定会话、房间基线、层、锚点、服务器脚下方块及有效期。同一批次不得重复使用。其余锚点均需真实射线命中。移动、旋转、显式修复、合并及范围变化仍检查最终位置。内容页的选点结果不产生布局证明。

## 6. 批量变更和完整定义

所有修改均由编辑事务即时持久化的模式，可在 `MapStorageRegistration.DefinitionPolicy` 实现 `public boolean requireUnchangedBatchDefinition()` 并返回 `true`。默认关闭，以保留需要批量落盘的原有模式行为。启用后，批量保存和停服回调只核验已有地图，磁盘缺图或编解码后内容与运行态不符会记入该图的失败报告。核验成功保留原文，包括未建模字段。单图编辑、结束点设置和清除仍走原有授权写入。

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

若转换会掩盖原始错误，如重复等级合并到同一个 JSON 键，在 `DeploymentValidator.validateInput(Base, Candidate)` 返回带定位的错误。此方法在通用校验通过、`prepare` 调用前运行，默认返回空列表。检查期间不得修改 Base、存档或世界。返回错误时阻止转换、资源准备和发布，客户端最多收到 64 条 ERROR。原生转换与后续业务验证仍须单独保证输入合法。

1. `DeploymentWriter.prepare(Base,Candidate)` 只做纯转换。Base 包含分离的 persisted 和 runtime JSON 以及旧元素。Candidate 包含新双角、最后元素顺序、touchedLayers、repairs、touchedScopes 和 donors。按身份分别合并两份定义，用 `Prepared(persisted,runtime)` 返回完整结果。原生未知字段、独立规则、其他作用域与未触及的缺失字段需逐一保留。遇到无法证明的映射应拒绝写入。[无损转换示例](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeEdit.java)
2. `DeploymentValidator.validate(prepared,candidate,purpose)` 返回 Issue 列表。SAVE 检查文件一致性、隐藏对象、引用闭环约束、有效高度和玩法硬限制。通过后才检查 START，例如尚未放齐起点。Issue 指明 code、translationKey、args、element、field。用空字符串表示不适用的定位项。服务端最多返回 64 项，避免回传秘密或大段异常文本。
3. 运行时端口用 `captureDefinition` 提供当前完整状态，`createRenamed` 等创建可独立验证的候选实例，按持久化端口契约移交和退役。不要在构造器里销毁原队伍、修改原实例或向外发布。范围、结束点、旁观中心、小地图、规则缓存和计分板归属要随新实例同步检查。宿主无法推断附属的私有缓存。
4. 文件与世界资源只由 `DeploymentResources` 描述。提交、自动保存、重启和删除必须能在缺少客户端时运行。具体注册、限制和回退见恢复手册。

### 外部替换与归属失效

会落到世界中的定向设施必须在方块的 `onRemove` 内转发服务端回调。所有变更都交由主仓判断，包括同一方块的状态切换。示例使用 `com.cdp.codpattern.app.match.deployment.DeploymentFacilities`。

```java
@Override
public void onRemove(BlockState previous, Level level, BlockPos pos, BlockState next, boolean moving) {
    if (level instanceof ServerLevel server) {
        DeploymentFacilities.onRemoved(server, pos, previous, next);
    }
    super.onRemove(previous, level, pos, next, moving);
}
```

宿主只豁免当次部署事务在同一世界、坐标、前后状态上的一次写入。改变方块类型或水平朝向会在区块中留下失效记录。电源开关的开闭不改变所有权。外部拆除后同位置放回原方块，或转回原朝向，均不能恢复自动删除的权限。即使 `owned.json` 和模型一致，部署仍会拒绝对替换物执行删除、移动或修复，返回 `unowned`。管理员须核实现场并保全外部对象，原位为空后才可显式 `REPAIR`。管理改名只迁移清单，不会消除失效记录。

失效记录随区块一同保存，按区块实例隔离，并在事务完成前回读。它只能撤销对原设施的信任，不能赋予新归属。旧区块可以没有该字段。遇到无法解析的记录会保留原标签并拒绝认领。离线编辑区域文件、缺少提供者或绕过方块回调的写入无法由该机制追踪，必须另外核对完整备份和现场。

玩法向设施同步物理状态（例如回合通电和重置）时，先校验本房间、维度、地图边界、配置的材质与朝向。紧接着在服务端主线程把实测的完整当前状态（包括当前 `POWERED`）传给 `DeploymentFacilities.matchesForSync(ServerLevel level, BlockPos pos, BlockState expected)`。它只检查当前区块内的实物，没有区块加载、写入或认领副作用。空气、界外、未加载、状态已变、被外部替换或记录损坏时返回 `false`。返回 `true` 也不授予房间权限或设施归属。结果不可缓存。失败时保留现场并跳过这次方块同步，房间电力状态和计费仍按原玩法处理。

### 运行时方块与清理确认

玩法自行维护的临时方块需要独立的归属记录。清理已核明的对象后，可调用 `com.cdp.codpattern.app.match.deployment.DeploymentFacilities.confirmRemoval(ServerLevel level, Block removed, Collection<BlockPos> positions)`。该方法只在服务端主线程接受当前世界已加载的坐标，单次最多 2048 项。它保存脏区块、等待写入并回读区块数据。只有内存和磁盘都没有指定方块时才返回 `true`。返回 `false` 或抛出异常时保留原记录，待区块可用后重试。确认前不得通过改名、删图或移动布局丢失旧坐标。

此方法不改方块、不认领资源、不授予会话。调用方须自行核实原归属，保留无主或外来方块。地图设施继续按 `DeploymentResources` 提交，每批最多 256 个方块变更。

### 管理写入与外部修改

`ModeMapMutationProvider.captureDefinition` 必须返回完整原生投影。改名、归档或修改结束点前，主仓按注册的编解码器核对运行时与磁盘定义，并经 `prepareDefinition` 合并历史默认值及扩展。刷新详情取得新修订仍可能遇到 `stale`。请查明外部写入，按恢复手册重新加载后再操作。结束点回调还会复核所读原文件，清除与另设新点应分别更新内存基线。内置 V1 以每个地图实例最近一次读入或成功发布的原生配置为基线，允许尚未保存的内存队伍编辑。停服批量保存也会核对已落盘的原生字段，发现外部改动时保留现场并报告失败。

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

交付前至少走一次无图创建、读回、混合编辑、撤销重做、断线核对、同图冲突、正常结束与强制结束、两轮重启、缺提供者隔离及恢复。独立检查未知字段、隐藏对象和附加文件。验证旧主包组合在加载前被拒绝，另行检查新旧两端通道不匹配的行为。性能测试用真实玩家规模和部署磁盘，特别记录最慢 Tick。硬上限是拒绝边界，不代表实时性能保证。Windows 多文件实测存在明显长尾，不建议在运行对局时做大批设施变更。

正式附属还需维护游戏规则、队伍管理、存档迁移、武器与背包、业务脚本和启动判定。示例不注册四个正式模式，移除示例后干净主包仅有两种内置模式。

## 9. 在工作台内打开内容页

提供者覆盖 `contentActions()` 和 `contentPolicy()`。默认动作列表为空且拒绝访问。最多 64 项，每项使用与提供者相同的命名空间，动作 ID 在整个目录中唯一。动作和图层顺序都参与协商。

```java
var notes = new DeploymentAction(ResourceLocation.parse("myaddon:notes"),
        "deployment.myaddon.notes", DeploymentAction.Scope.MAP,
        DeploymentDescriptor.Access.SAVE, "", true);
```

- GLOBAL 只绑定模式，不传房间和修订。先核验全局权限，再逐一核验相关的 `RoomId`。允许无图进入。跨图变更要保留业务的版本检查、全图状态检查和原子事务。
- MAP 要求与服务端已选房间和修订一致。ELEMENT 还必须声明目标层，并通过稳定 ID 解析权威元素。不能用名称或列表序号定位。
- READ 动作只读。SAVE 动作也要复核子页的读写权限。`DeploymentContentPolicy.allows(player, action, target, write)` 须为只读检查。全局请求的 target 为 null，具体操作每张地图时再传目标。默认禁用地图外选点。仅在原玩法需要时覆盖 `allowOutside`，保持目标、奖励等其他坐标的原有限制。
- 子页仍由附属处理其业务数据。逻辑服每次接收业务消息、上传分片以及异步任务回到服务端线程落盘前，调用 `DeploymentContent.authorize(player, pageId, actionId, target, write)`。动作 ID 由处理器确定。返回空则立即拒绝。返回值 `DeploymentContext` 仅适用于当前请求，不应跨会话缓存。还须检查原业务版本、关联房间、上传身份、大小和时限。
- 上传超时后，先移除对应的分片和计时器，再在服务端主线程调用 `DeploymentContent.expire(player, context)`。只为超时清理而保留首次授权返回的上下文实例，不得用它继续读写。方法只结束仍绑定该实例的页面，回调 `closed` 并通知客户端返回。旧超时、复制的对象和已切换修订返回 `false`，不会影响新页面或撤销已提交的事务。
- 授权后同步发布独立文件成功，使用同一服务端 Tick 的上下文调用 `DeploymentContent.committed(player, context)`，以刷新自身发布引起的修订变化。地图定义、布局、边界和指纹必须保持一致。失败时停止继续编辑，按实际业务回执和重读结果处理。未发布、失败或发现外部变更时不得调用它消除冲突。禁止通过子页重写 `map.json`。用策略 `closed` 释放上传和临时状态。
- 客户端在物理客户端初始化后调用 `DeploymentContentPages.register(providerId, actionId, factory)`。由 `Factory.open(page)` 返回 Screen。`page.context()` 提供只读上下文，`page.active()` 只用于客户端生命周期。独立对话框使用 `page.show(screen)`，不暂停集成服。关闭前自行确认未保存内容，调用 `page.finish()` 返回。`Factory.release(page)` 负责回收控件、上传及预览。
- 声明了选点的动作使用 `page.pick(room, inside, callback)`，`Selection` 含位置、主键、确认及取消标志。取消时位置为空，宿主恢复子页。完成时调用 `page.stopPicking()`。每次取点重新核验挑战、房间、修订、距离、视线和策略。子页不能创建会话或改变父地图。返回后主仓重新读图并按稳定 ID 恢复选择，目标丢失会提示。
- 当 `inside` 为真且已核实的命中点在图外时，工作台显示范围提示，保留当前选择目标，等待重试或取消。越界不会触发成功回调。只有通过权限和实际射线检查的命中才可能收到 `out_of_bounds`。内容选点不会产生地图编辑的 FEET 凭据。
- 可运行实现见 [服务端策略与声明](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeContent.java)和[客户端页面](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeClient.java)。参考[服务端校验](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentContent.java)和[客户端接口](../src/main/java/com/cdp/codpattern/client/gui/map/deploy/DeploymentContentPages.java)。

## 10. 历史高度与设施归属

- 有效区域与标记方块不同的双角层，可在第 13 个参数传空字符串，第 14 个参数传 `DeploymentDescriptor.BoxHeight.EXTEND_FLAT_UP`。仅适用于两个 BLOCK 锚点的 BOX。同高时预览、提交边界和缩放检查向上多算一格，原坐标不变。不同高度及默认 `EXACT` 取双角的完整方块范围。此项参与指纹，不能与成对高度修复共用。提供者还需执行玩法与世界校验。
- ORDERED 层可按语言设置 `deployment.<命名空间>.<描述路径>.<层 ID>.ordinal`，例如 `P%s`。工作台在同层同分区内按当前顺序编号。未提供翻译时使用 `#1` 等默认标记。编号不进入地图名称或元素 ID。
- `DeploymentDescriptor.Layer` 常规构造保持 12 个参数。旧版成对区域的增量修复需在末尾额外传相同的非空 `heightRepairGroup`。组内恰好两个 GLOBAL、SINGLE、BOX 层，锚点均为 BLOCK，需明确开启 `floorBelow`。仅允许在范围不变、组内一层高度确实修好时，另一层原样暂留其原有高度问题。水平越界、新越界、其他层、范围修改及开局均无豁免。未修完时仍提示不可开局。
- DeploymentPickPolicy.floorBelow(layer) 默认关闭。仅 BOX 的 BLOCK 锚点可明确声明位于地图下界正下一层的支撑面，水平方向仍在图内。实际有效区域由提供者复核。
- DeploymentResources.horizontalFacings() 可为非原版、无方块实体的设施声明 kind 到 north、south、east、west 的固定映射。blocks() 按每个方向提供对应 kind。只允许水平朝向及可选的未激活 powered，不支持任意 NBT。恢复时校验注册、归属和朝向。不得声明具有额外放置或移除副作用的方块。变更这些规则时提高提供者版本。
- 实现 `DeploymentResources.managementLayout()` 可让地图管理接管已登记的水平朝向设施。返回类型为 `Optional<Function<JsonObject, List<DeploymentResources.Placement>>>`，默认返回空，保留先移除设施再操作的限制。函数接收已校验的原生地图定义，必须像部署的 `Plan` 一样还原完整布局，每个设施有唯一原生 ID、已登记的朝向类别和方块坐标。只读取传入的定义，恢复时可能尚无运行实例。
- 改名时宿主核对磁盘、运行态、清单、维度及其他地图的归属，只更新新目录的地图名与所有权清单。删除要求布局与清单完整一致、区块已加载、世界原像相符、相邻方块安全、最多 256 个非相邻设施。提交后由宿主清理、回读区块并发出完成回执。出现区块不可用时自动重试，遇到第三方改动时保留归档和保护锁，详见[恢复手册](DEPLOYMENT-RECOVERY.md)。旧图没有归属清单时仍不会代为删除世界方块。
- 单图结束点在管理界面确认后通过 `EndTeleportService.clear(player, room, revision)` 清除。附属保留接受空值的对象端口和原生写入，部署草稿不重新发布结束点。
- 客户端的 `CombatMarkerWorldRenderer.drawEnemy(viewProjection, relative, entity)` 可批量绘制已通过可见性和视线校验的生物目标。收集完成调用 `drawLabels()`。实体名由该实体的显示名决定。
- 客户端 TdmHudOverlay.renderSharedThrowableSlots 供附属 HUD 调用。大厅自动查找 displayNameKey 加 .subtitle 的翻译，副标题和已加入提示各自独立。
