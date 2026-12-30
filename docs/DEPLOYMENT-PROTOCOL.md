# 部署协议、客户端接入与最低版本兼容

面向 Minecraft 1.20.1、Forge 47.4.0、Java 17 的附属模组开发者。配合[部署 API 指南](DEPLOYMENT-API.md)、[可独立构建的测试消费者](../src/test/fixtures/deployment-addon/README.md)和[隔离检查清单](DEPLOYMENT-CHECKS.md)使用。

**最低依赖可保持 0.11.0b。** `0.11.1b` 和 `1.0.0` 均包含部署扩展。此前原始主包和扩展开发包都曾使用 `0.11.0b`。附属需要先探测本机 Java 能力，再由主模组按每条连接、每个工具会话和每种模式确认实际可用动作。接入已有部署界面时，只需注册提供者和可选的客户端入口。主模组负责组包、鉴权、重试和保存。

## 1. 旧主包也能加载的附属

在附属的 `META-INF/mods.toml` 中用自己的 mod ID 代替 `my_addon`。

```toml
[[dependencies.my_addon]]
modId="codpattern"
mandatory=true
versionRange="[0.11.0b,)"
ordering="AFTER"
side="BOTH"
```

1. 将 `@Mod` 入口和旧版可达代码单独对**原始分发 JAR** 编译。包括构造器、父类、接口、字段、方法签名、注解、静态初始化、Mixin、自动事件订阅和服务发现。不要让这些路径提前解析 V2 类。旧版玩法及工具仍注册。若某项功能仅有 V2 实现，在旧版上明确禁用该功能。
2. 在构造期探测原来就存在的 `ModeModule` 是否有无参方法 `deploymentProviders()`。有此方法才加载独立 V2 桥。只将方法缺失视为旧版，桥本身缺失、链接错误或注册失败应当报错。扩展使用的其他可选功能也应单独确认其存在。
3. 在冻结前通过 `ModeModules.contribute` 注册。已有玩法可以让旧模块或 V2 模块二选一，避免用相同 ID 注册两个实例。主模组会冻结目录，附属只在 FML common setup 完成后读取 `ModeModules.catalog()`。
4. 把所有客户端事件、界面类、组件及渲染依赖放在独立客户端类中，且仅在桥成功加载后由物理客户端安装。运行在物理客户端上的集成服务端仍按逻辑服务端权限检查。

以下方法可放在对原包编译的入口中。假设附属已有 `LegacyModule`，V2 实现 `example.v2.ExtendedModule` 有公开无参构造器并提供相同玩法。

```java
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.extension.ModeModule;

// 在附属 @Mod 构造器中调用一次
private static void registerMode() {
    try {
        ModeModule.class.getMethod("deploymentProviders");
    } catch (NoSuchMethodException absent) {
        ModeModules.contribute(new LegacyModule());
        return;
    }
    try {
        Class<?> bridge = Class.forName("example.v2.ExtendedModule", true,
                LegacyModule.class.getClassLoader());
        ModeModules.contribute(bridge.asSubclass(ModeModule.class).getConstructor().newInstance());
    } catch (ReflectiveOperationException failure) {
        throw new IllegalStateException("Cannot load deployment bridge", failure);
    }
}
```

[实际入口](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/DeploymentFixture.java)演示了没有旧版玩法时的降级。[独立构建配置](../src/test/fixtures/deployment-addon/build.gradle)把启动类和可选桥分开编译。验证最低版本时必须同时传入两个不同 JAR，保持主包为编译期依赖，不把它嵌入附属。

```powershell
# 在复制出的 deployment-addon 工程内运行，使用 Gradle 8.8
$old = 'D:\isolated\original\codpattern-0.11.0b.jar'
$new = 'D:\isolated\candidate\codpattern-1.0.0.jar'
Get-FileHash -Algorithm SHA256 -LiteralPath $old,$new
gradle build "-PbaselineJar=$old" "-PmainJar=$new"
```

原始 0.11.0b 的 SHA-256 为 `270c9c2499151e9486e51a025f6feed9781f83bf827a23d7d0165a6388937713`。`verifyBaselineBootstrap` 验证原包上的 Java 加载。另用同一个重混淆附属 JAR 验证 Forge 双端登录和单人世界。每个实例只放一份主包。

## 2. 主通道 V1 保持协议 26

[`codpattern:main`](../src/main/java/com/cdp/codpattern/adapter/forge/network/ModNetworkChannel.java) 双端严格匹配字符串 `26`。下表为实际消息编号，方向均在 PLAY 阶段。前面的 0～58 号也占有原位置。62～65 是管理与部署之间的既有消息。不要调用主模组的 `nextMessageId()` 注册附属包。

| ID | 方向 | 类名 | 用途 |
|---:|---|---|---|
| 59 | 服务端 → 客户端 | `OpenMapManagementScreenS2CPacket` | 兼容管理入口 |
| 60 | 客户端 → 服务端 | `MapAdminRequestPacket` | 管理请求、地图目录 |
| 61 | 服务端 → 客户端 | `MapAdminResponsePacket` | 管理响应 |
| 62 | 服务端 → 客户端 | `DamageDirectionPacket` | 伤害方向 |
| 63 | 服务端 → 客户端 | `RoomViewChangePacket` | 房间视图变动 |
| 64 | 服务端 → 客户端 | `RoomTransferReadyPacket` | 转移就绪 |
| 65 | 客户端 → 服务端 | `RoomTransferDecisionPacket` | 转移决定 |
| 66 | 客户端 → 服务端 | `MapToolRequest` | OPEN、READ、CLOSE |
| 67 | 服务端 → 客户端 | `MapToolReply` | 工具授权或原因 |
| 68 | 服务端 → 客户端 | `DeploymentPage` | 标准点位读回分页 |
| 69 | 客户端 → 服务端 | `CreateDeployment` | 旧模式建图 |
| 70 | 服务端 → 客户端 | `DeploymentReceipt` | 操作回执 |
| 71 | 客户端 → 服务端 | `DeploymentUpload` | 标准点位增量上传 |
| 72 | 客户端 → 服务端 | `LegacyToolBinding` | 旧出生点工具绑定 |

保持[注册顺序](../src/main/java/com/cdp/codpattern/adapter/forge/network/DeploymentPacketRegistrar.java)、方向、枚举顺序、字节布局和旧工具 NBT。[基线探针](../src/test/java/com/cdp/codpattern/verification/DeploymentBaselineProbe.java)使用固定样本检查部署和管理包、枚举及旧工具数据。`ToolSource` 顺序为 KEY、MAIN_HAND、OFF_HAND、LEGACY_CREATOR、LEGACY_SPAWN，`ToolKind` 为 MANAGEMENT、DEPLOYMENT。专用工具通过绑定 ID 表达，不增添 V1 枚举值。

FTL、TDM 和既有 `DeploymentContributor` 通过标准适配桥进入能力目录。标准地图沿用 V1 点位读取、创建和保存路径。V1 每页最多 128 点，首帧携带边界、修订、队伍等头部，完整快照最多 8192 点。V2 的 create/save 会拒绝已注册旧部署贡献者的模式。扩展图不能通过旧建图、旧上传或旧工具绑定绕过新校验。

## 3. 每次连接的能力协商

| 客户端 | 服务端 | 能力与预期行为 |
|---|---|---|
| 原包 | 原包 | V1。新附属只加载其旧版路径 |
| 扩展包 | 原包 | 主通道 26，远端扩展缺席。保留 V1，不发 V2 |
| 原包 | 扩展包 | 主通道 26，服务端不下发 V2。目录可出现服务端扩展模式，旧端不能据此创建或编辑扩展数据 |
| 扩展包 | 扩展包 | 先检查通道，再按本次授权协商模式。无消费者时内置两模式继续走标准路径 |
| 扩展通道版本不同或缺席 | 主通道匹配 | 扩展通道允许登录，V2 收发关闭。其他必需依赖和通道仍可拒绝登录 |
| 同通道，模式缺失或指纹不同 | 主通道匹配 | 对应模式不进入协商结果，扩展选择返回 unsupported 或功能不可用 |
| 同指纹，客户端缺少声明的组件 | 其余能力一致 | 对应图层提示 component_missing 并禁用编辑。其他可用图层仍可编辑 |
| 主通道不匹配 | 任意 | Forge 拒绝登录。可选通道不会放宽主通道要求 |

同一消费者在原包和扩展包混装时，两侧分别执行本地引导。**能够登录、看到模式、打开界面、具备写权限是四次不同的判断。**

1. [DeploymentChannel](../src/main/java/com/cdp/codpattern/adapter/forge/network/DeploymentChannel.java) 注册独立可选通道 `codpattern:deployment_v2`，首版字符串为 `1`。Forge 握手允许缺席和不同版本。实际收发须连接活动、`NetworkHooks.getConnectionData` 中该通道版本严格等于 `1`，并且 `isRemotePresent` 为真。缺少任一条件都不发 V2。单人世界也执行此检查。
2. 通用工具和按键仍用 V1 OPEN 取得授权。专用工具在确认通道后用 V2 open。服务端返回的新 `ToolGrant` 绑定会话、工具类型、来源、维度和世界 UUID。同一玩家只有一个活跃会话，打开另一入口会替换旧授权。关闭用 V1 CLOSE。
3. [DeploymentLink](../src/main/java/com/cdp/codpattern/client/gui/map/shared/DeploymentLink.java) 获得授权后清空旧协商并发送 catalog。包体按 [DeploymentHandshake](../src/main/java/com/cdp/codpattern/network/map/DeploymentHandshake.java) 编解码，顺序为五个 VarInt（次版本 1、元素上限 8192、快照字节上限 4194304、上传字节上限 2097152、模式数），随后逐项写模式 ID、指纹、权限数及权限名。前四项须完全一致。最多 128 个模式，整体不超过 64 KiB，重复模式或重复权限被拒绝。
4. 服务端只接受双方同名且 `DeploymentDescriptor.fingerprint()` 相等的模式，计算双方 `READ / CREATE / SAVE / RESIZE` 与当前来源的交集。缺少 READ 即省略。建图还取决于服务端工厂、存储注册和管理锁。空目录本身不会阻止建图。图层的 ADD、MOVE、REPAIR 等细粒度动作在描述符中声明并受服务端校验。
5. 指纹包含模式、提供者 ID、描述符版本、创建与范围能力、图层和字段、操作、锚点顺序、组件及工具绑定。双端必须以相同顺序构造有序项，多锚点使用 `LinkedHashMap`。不要把翻译结果、临时授权或运行时对象写入声明。语义改变时更新描述符版本，同时考虑草稿和未决事务的兼容性。

## 4. 专用工具与客户端扩展

下例与独立消费者的绑定一致。把绑定加入 `DeploymentDescriptor.tools()`。同一绑定 ID、同一物品与手的组合不可重复。每个绑定至少包含 READ。若只允许专用工具，收紧描述符的 `keyboard` 集合。普通部署物品和按键共用这组权限。

```java
var tool = new DeploymentToolBinding(
        ResourceLocation.fromNamespaceAndPath("deployment_fixture", "practice_tool"),
        ResourceLocation.fromNamespaceAndPath("minecraft", "blaze_rod"),
        EnumSet.allOf(InteractionHand.class),
        EnumSet.of(Access.READ, Access.CREATE, Access.SAVE, Access.RESIZE));
```

`Access` 为 `DeploymentDescriptor.Access`。实际附属应替换为自己的绑定和物品。以下处理器只在 V2 客户端桥安装后接收本机右击事件。通过 Forge 事件总线分别注册 RightClickItem 和 RightClickBlock，见 [PracticeTool](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeTool.java)。

```java
private static void request(PlayerInteractEvent event) {
    if (!event.getLevel().isClientSide || !event.getEntity().isShiftKeyDown()
            || !event.getItemStack().is(Items.BLAZE_ROD)) return;
    var key = ResourceLocation.fromNamespaceAndPath("deployment_fixture", "practice_tool");
    if (MapToolsClient.requestBound(key, event.getHand())) {
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
}
```

- [MapToolsClient.requestBound](../src/main/java/com/cdp/codpattern/client/gui/map/shared/MapToolsClient.java) 在客户端游戏线程调用，传**绑定 ID**与实际手。存在其他界面、遮罩、待处理会话、缺少玩家或通道时返回 false。此时保留旧版动作或给出不可用提示。true 只说明已发起请求。授权成功后主模组负责打开 3D 界面，附属不要自行构造授权或直接打开屏幕。
- 若客户端扩展需要展示可用动作，可在当前会话内读取 `DeploymentLink.allows(mode, Access.SAVE)` 等协商结果。握手尚未完成、未获得权限或模式未匹配时均可能返回 false。结果不跨连接缓存，仍须检查当前地图的 `blocked`、图层动作和组件可用性。不要并发调用底层的 select、submit 或 status 抢占主界面的待处理响应。
- 专用工具仅能操作绑定模式。服务端核对管理员权限等级 2、存活、当前连接、世界、维度、手、真实注册物品、同一个 `ItemStack` 实例及打开时的 NBT 副本。换槽、改标签、死亡、切维度、断线或失去权限均可能终止会话。客户端不要在提交途中自行更新工具 NBT。
- 管理 MUI 与 3D 部署保持独立。管理授权的 V2 权限只有 READ，可按修订读取摘要。部署会话通过旧管理包只能请求 LIST。管理按键会过滤不向按键开放 READ 的扩展模式。无部署提供者的模式仍可按原有管理规则处理。
- 在物理客户端安装 [DeploymentComponents](../src/main/java/com/cdp/codpattern/client/gui/map/deploy/DeploymentComponents.java)。例如在 [PracticeModule](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeModule.java) 中调用 `DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> PracticeTool::install)`，由客户端类执行 `DeploymentComponents.register(ResourceLocation.parse("deployment_fixture:gate"), new GateComponent())`。组件 ID 必须与图层的 `component` 一致，重复注册会抛异常。不要用旧版也能发现的自动订阅注解加载此桥。
- [GateComponent](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/GateComponent.java) 展示编辑和绘制。编辑通过回调交付字段值给当前草稿，渲染使用 GUI 逻辑坐标的锚点投影。不得直接修改世界、文件或从渲染回调发包。实现 `release()` 释放缓存和编辑器引用。组件异常会使该组件停用。

## 5. 传输格式与预算

扩展通道只有两个鉴别号，`0` 对应 Request（客户端 → 服务端），`1` 对应 Response（服务端 → 客户端）。两者共用 [DeploymentFrame](../src/main/java/com/cdp/codpattern/network/map/DeploymentFrame.java)。以下布局用于联调和诊断。附属调用公开入口即可。

| 顺序 | 字段 | 编码 |
|---:|---|---|
| 1 | 消息 ID | Forge 鉴别号，当前各占 1 字节 |
| 2 | session，operation | 各 16 字节 UUID。open 时 session 字段先放请求令牌，后续使用授权中的会话 UUID |
| 3 | sequence | 8 字节正 long，普通新请求使用递增序号 |
| 4 | action | 1 字节无符号长度 + 1～64 字节 ASCII，仅允许 `[a-zA-Z0-9_.:-]` |
| 5 | offset，total | 各 4 字节 int，单位均为字节，表示本片起点及完整正文长度 |
| 6 | digest | 32 字节，完整正文的 SHA-256。API 传递 64 位小写十六进制字符串 |
| 7 | bytes | 按偏移和总长推导，不再附加长度 |

一个扩展帧连同鉴别号上限为 24 KiB，不计外层 Minecraft 通道封装。令 `n` 为动作名的字节数，正文容量为 `24576 - 82 - n`。偏移从 0 开始，按该容量递增，仅最后一片可短，空正文仍有一个空片。允许同一元素跨片，完整重组和校验后才解码。摘要检查传输完整性，授权另由服务端完成。

[DeploymentAssembly](../src/main/java/com/cdp/codpattern/network/map/DeploymentAssembly.java) 要求同一组的会话、操作、序号、动作、总长及摘要相同。乱序、重复片、缺片后的后续片、越界、尾随数据和摘要不符都会使本次传输失败。服务端每个会话只有一个 V2 上行组装器，不能交错不同请求的分片。客户端按回复动作保留等待项，再比对连接、会话、操作和序号。切图取消旧选择，旧响应不得覆盖新草稿。

| 限额 | 生效范围 |
|---|---|
| 上传 2 MiB，快照及管理摘要 4 MiB | 按完整编码后正文计算。具体请求还受各自包体上限约束 |
| 64 层，每层最多 128 个作用域键、32 个锚点、32 个字段 | 每模式最多 64 个工具。单张图合计最多 8192 个元素，ID 在整个视图中唯一 |
| 单元素 24430 字节，含长度前缀 | 快照键最多 128 个 Java 字符，单条文本最多 512 个 UTF-8 字节，每字段最多 512 个值。表格最多 8 列、64 行，引用列表最多 64 项，声明可继续收紧 |
| 每批最多 32768 项编辑 | 同时受上传上限、最终快照大小和各层数量限制。服务端资源发布另限 16 份文件（含主定义和实际使用的归属清单）、256 个方块变更 |
| 每玩家 20 Tick 窗口 8 次 | 工具打开、完整请求等共享的逻辑请求限流。V2 活跃会话另限 20 Tick 内 192 个上行帧，连接上待派发的网络任务最多 192 个 |
| 每玩家排队 192 个下行帧，每服 1536 个 | 同步接纳完整分片组。每个服务端 Tick 末轮转发送，每玩家至多 4 帧，全服至多 16 帧。失去授权、过期或连接变更时丢弃无效队列 |
| 160 Tick | 从首片起算的重组时限，也是下行帧排队寿命。客户端传输等待另有 15 秒实时时限 |
| 36000 Tick | 会话闲置时限。脚下凭据自采集起也只在 36000 Tick 内有效，正常 20 TPS 下约 30 分钟 |
| 每会话 1 个待写，全服每 Tick 至多执行 1 个 | V1 与 V2 共享队列。按到达顺序执行，再次核验权限与序号。排队超过 100 Tick 返回 rate_limited |

## 6. 动作、基线和回执

[DeploymentGateway](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentGateway.java) 在服务端线程处理请求。返回 `error` 时正文只有原因码，最多 256 字节。限速、失效或断线也可能直接丢弃帧。下表中的正文大小不含帧头。

| 请求 → 响应 | 正文与前置条件 |
|---|---|
| open → grant | 最多 512 字节的绑定 ID 和手。授权回复最多 1024 字节，复用 MapToolReply |
| catalog → catalog | 双向 64 KiB 以内的模式、指纹与权限交集 |
| summary → summary | 管理会话，指定 RoomId 和非空修订。返回分层、分作用域计数和状态，最多 8192 行 |
| select → snapshot | 部署会话、READ、同维度。返回修订、指纹、维度、双角、只读原因与元素。只有 blocked 为空才考虑写入 |
| feet → feet | 已选图且允许 SAVE。传 RoomId、层 ID、锚点名，服务端返回凭据 UUID 与实际脚下方块位置 |
| create → queued / result | CREATE，规范化创建参数，含两次原始命中和成对可选的 Y 覆盖。名称去除两端空白后最长 64 个 Java 字符且不超过 100 个 UTF-8 字节。正文最大 1024 字节 |
| save → queued / result | SAVE，修改范围另需 RESIZE。一次提交一张图的完整增量，携带 RoomId、修订、指纹、范围和按顺序执行的编辑 |
| problems → problems | 请求正文为空，帧中使用最后一次保存的操作 ID。最多 64 条、总计 256 KiB，含原因、翻译键、严重性、元素和字段 |
| status → result | 用原 operation 查询。正文包含 RoomId、原写请求摘要及建图标记。需 READ 和相应的 CREATE 或 SAVE。回执最多 2048 字节 |

[快照](../src/main/java/com/cdp/codpattern/network/map/DeploymentPayload.java)和[增量](../src/main/java/com/cdp/codpattern/network/map/DeploymentDeltaWire.java)正文各自以版本字节 1 开头。快照坐标按三个 int 写入。增量通过分区、图层、作用域及元素 ID 寻址。ADD 和 REORDER 的 relative 指向下一个同级元素，空值表示末尾。MERGE 指向提供数据的对象。CLEAR 和 MERGE 的 expected 是执行到该步时的作用域数量，其他动作设为 -1。仅 ADD、MOVE 可以携带命中或脚下凭据，每个变化的锚点按选点策略提供对应证明，不给未变化锚点附加证明。

服务端在当前世界重新检查命中、可放置性、范围、字段、引用和提供者约束。脚下凭据绑定读取基线、图层、锚点和位置。同批不可复用同一个凭据。每个会话最多缓存 8192 个，切图、重读、重新授权或过期后须重新采集。收到 `feet_again` 时可在相同位置重录。

### 服务端附属直接调用

[`DeploymentAccess`](../src/main/java/com/cdp/codpattern/app/match/deployment/api/DeploymentAccess.java) 供服务端游戏线程调用。必须使用真实玩家和实际持有的已注册工具。它会建立独立授权并替换原会话，不能与正在使用的客户端工作区并行打开。无需附属自行发送 catalog 包。服务器代码通过 `catalog(player, handle)` 查询本次能力，通过 `read` 建立基线。

```java
// 放在已加载的服务端 V2 桥中
static void inspect(ServerPlayer player, ResourceLocation binding, InteractionHand hand, RoomId room) {
    var opened = DeploymentAccess.open(player, binding, hand);
    if (opened.isEmpty()) return;
    var handle = opened.get();
    try {
        boolean readable = DeploymentAccess.catalog(player, handle).stream()
                .anyMatch(c -> c.mode().equals(room.gameType())
                        && c.access().contains(DeploymentDescriptor.Access.READ));
        if (!readable) return;
        var view = DeploymentAccess.read(player, handle, room);
        com.mojang.logging.LogUtils.getLogger().info("revision={} count={} blocked={}",
                view.revision(), view.elements().size(), view.blocked());
    } finally {
        DeploymentAccess.close(player, handle);
    }
}
```

此例只读。写入时保持会话至结果明确，禁止在服务端线程同步等待下一 Tick。过期句柄、无权限和非法目标可能抛异常。调用方应停止使用失效句柄并提示重新授权。

1. 提交前持久保存世界、玩家、维度、RoomId、操作类型、随机 UUID 和 `DeploymentAccess.digest(request)`。对原始创建参数或原始增量计算摘要，不能用地图修订或 status 包自身的摘要代替。
2. 调用 `create(player, handle, operation, request)` 或 `save(player, handle, operation, delta)`。`queued` 表示正在排队。网络客户端等待最终 result，服务端直接调用方在后续 Tick 通过 `creationStatus` 或 `status` 核对，参数依次为玩家、句柄、RoomId、原操作 UUID、原摘要。只有 `DeploymentResult.success()` 才表示成功。成功后重新读取地图取得新基线。
3. [写队列](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentWrites.java)按操作 ID 保存会话内结果。同 ID 同内容可得到原结果或 queued，换内容返回 replay。会话内最多记录 1024 个结果。建图与保存的已关闭持久回执合计最多保留 4096 条，按最早关闭时间清理，通常最长 24 小时。未完成恢复的日志独立保留。不要假定所有早期校验失败都生成磁盘回执。
4. 主客户端打开请求最多等待 10 秒。写入等待 10 秒后会复用原操作和载荷重试一次。收到 `unknown_result` 或断线后，保留草稿及操作身份，重新获得同一世界与模式的授权后只查询原操作。结果仍未知时核对地图修订和持久状态，不要换新 ID 自动重放。遇到 `recovery_required` 时保留日志，恢复同一提供者与注册信息后再核对。
5. 遇到 `stale` 时先保留本地修改、重新读图并比较差异。遇到 `denied`、`expired`、`wrong_dimension` 时检查工具、权限及所在世界。遇到 `rate_limited` 时降低请求频率，避免逐帧查询。遇到 `too_large` 时检查单元素和完整载荷预算，不能把依赖同一事务的关联改动拆成不可恢复的半次发布。
