# 部署协议、客户端接入与最低版本兼容

统一部署要求主包 **1.0.1** 及以上，Minecraft 1.20.1、Forge 47.4.0、Java 17。主通道保持 26，扩展通道和目录次版本均为 2，快照与增量正文版本仍为 1。参阅[接入指南](DEPLOYMENT-API.md)、[恢复手册](DEPLOYMENT-RECOVERY.md)和[校验步骤](DEPLOYMENT-CHECKS.md)。

## 1. 构建与升级

1. 双端一起升级。附属在 `mods.toml` 声明必需主包依赖和版本下限。主包对已安装的官方附属也声明版本下限。旧附属二进制在加载前拦截，不能通过反射探测、补装旧工具或把 V2 提交到 V1 绕过。僵尸主线与 67 使用同一模组 ID，两者只选一个。
2. 按[构建说明](MAINTENANCE.md)选择包含完整重混淆 JAR、`codpattern.json` 和 `codpattern.properties` 的独立目录。核对 Manifest、嵌入依赖、版本、基线提交、SHA-256 和 SHA-512。未提交候选另附工作区差异及摘要。`deploymentV2` 与 `unifiedDeployment` 须同时为真。构建脚本检查公开签名和协议常量，禁止只按文件名、版本号或单个类判断。
3. 附属直接调用 `ModeModules.contribute`。专服只装载公共声明与服务端策略。V2 模式声明 `unifiedAccess`。各图层字段、可用动作、组件和内容页均由提供者声明。主仓管理连接、操作队列、结果与续查。第三方范例见[独立工程](../src/test/fixtures/deployment-addon/README.md)。
4. 在完整世界副本演练升级。未决旧事务先由对应旧配套版本恢复并关服。保留世界标识、地图路径、回执和未识别内容。停服备份后统一更新模组，旧物品不映射到统一仪，不运行其 NBT 或未确认的旧草稿。发现未知归属或恢复保护锁时停止写入。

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

保持[注册顺序](../src/main/java/com/cdp/codpattern/adapter/forge/network/DeploymentPacketRegistrar.java)、方向、枚举顺序、字节布局和旧工具 NBT。[基线探针](../src/test/java/com/cdp/codpattern/verification/DeploymentBaselineProbe.java)使用固定样本检查部署和管理包、枚举及旧工具数据。`ToolSource` 顺序为 KEY、MAIN_HAND、OFF_HAND、LEGACY_CREATOR、LEGACY_SPAWN，`ToolKind` 为 MANAGEMENT、DEPLOYMENT。附属不再声明专用工具。两个 LEGACY 来源只处理主包内置旧工具。

管理端清除单图结束点使用 `MapAdminRequestPacket.clearEndPoint(session, requestId, room, revision)`。请求沿用 `SAVE_END_POINT`，在该操作原本空置的 `newName` 文本位写入 `clear_end_point`，位置为空，offset 和指纹为零，generation 为空。服务端只接受明确的单图和非空修订，沿用管理授权、房间检查与幂等回执。缺少标记的空位置、同时携带位置和清除标记、全局默认清除均拒绝。旧服务端按缺少位置拒绝该操作。

FTL、TDM 和既有 `DeploymentContributor` 通过标准适配桥进入能力目录。标准地图沿用 V1 点位读取、创建和保存路径。V1 每页最多 128 点，首帧携带边界、修订、队伍等头部，完整快照最多 8192 点。V2 的 create/save 会拒绝已注册旧部署贡献者的模式。扩展图不能通过旧建图、旧上传或旧工具绑定绕过新校验。

## 3. 每次连接的能力协商

| 客户端 | 服务端 | 能力与预期行为 |
|---|---|---|
| 原包 | 原包 | 仅用于原版本对照或恢复 |
| 扩展包 | 原包 | 主通道 26，远端扩展缺席。保留 V1，不发 V2 |
| 原包 | 扩展包 | 主通道 26，服务端不下发 V2。目录可出现服务端扩展模式，旧端不能据此创建或编辑扩展数据 |
| 扩展包 | 扩展包 | 先检查通道，再按本次授权协商模式。无消费者时内置两模式继续走标准路径 |
| 扩展通道版本不同或缺席 | 主通道匹配 | 扩展通道允许登录，V2 收发关闭。其他必需依赖和通道仍可拒绝登录 |
| 同通道，模式缺失或指纹不同 | 主通道匹配 | 对应模式不进入协商结果，扩展选择返回 unsupported 或功能不可用 |
| 同指纹，客户端缺少声明的组件 | 其余能力一致 | 对应图层提示 component_missing 并禁用编辑。其他可用图层仍可编辑 |
| 主通道不匹配 | 任意 | Forge 拒绝登录。可选通道不会放宽主通道要求 |

上表中的原包指只有 V1 或部署协议早于 2 的历史版本。混装只用于无不兼容附属的隔离验证。**能够登录、看到模式、打开界面、具备写权限是四次不同的判断。**

1. [DeploymentChannel](../src/main/java/com/cdp/codpattern/adapter/forge/network/DeploymentChannel.java) 注册独立可选通道 `codpattern:deployment_v2`，当前版本字符串为 `2`。Forge 握手允许缺席和不同版本。实际收发须连接活动、`NetworkHooks.getConnectionData` 中该通道版本严格等于 `2`，并且 `isRemotePresent` 为真。缺少任一条件都不发 V2。单人世界也执行此检查。
2. 统一部署仪双手和部署按键均由主通道 OPEN 授权。V1 旧创建器与出生点工具仅获内置权限。服务端返回的新 `ToolGrant` 绑定会话、工具类型、来源、维度和世界 UUID。同一玩家只有一个活跃会话，普通状态下重新打开替换旧授权，活动内容页内的新 OPEN 被拒绝。关闭用 V1 CLOSE。
3. [DeploymentLink](../src/main/java/com/cdp/codpattern/client/gui/map/shared/DeploymentLink.java) 获得授权后清空旧协商并发送 catalog。包体按 [DeploymentHandshake](../src/main/java/com/cdp/codpattern/network/map/DeploymentHandshake.java) 编解码，顺序为五个 VarInt（次版本 2、元素上限 8192、快照字节上限 4194304、上传字节上限 2097152、模式数），随后逐项写模式 ID、指纹、权限数及权限名。前四项须完全一致。最多 128 个模式，整体不超过 64 KiB，重复模式或重复权限被拒绝。
4. 服务端只接受双方同名且 `DeploymentHandshake.fingerprint(provider)` 相等的模式，计算双方 `READ / CREATE / SAVE / RESIZE` 与当前来源的交集。缺少 READ 即省略。建图还取决于服务端工厂、存储注册和管理锁。空目录本身不会阻止建图。图层的 ADD、MOVE、REPAIR 等细粒度动作在描述符中声明并受服务端校验。
5. 指纹包含模式、提供者 ID、描述符版本、创建与范围能力、图层和字段、操作、锚点顺序、组件、修复组及统一权限。内容页声明存在时，协商指纹还包括动作 ID、翻译键、上下文范围、权限、目标层和选点标志。持久事务、草稿、快照与增量使用描述符指纹。双端必须以相同顺序构造有序项，多锚点使用 `LinkedHashMap`。不要把翻译结果、临时授权或运行时对象写入声明。语义改变时更新描述符版本，同时考虑草稿和未决事务的兼容性。

## 4. 入口、内容页与客户端扩展

- 服务端核对管理员权限等级 2、存活、当前连接、世界和维度。物品入口还校验手、注册物品、同一个 `ItemStack` 实例以及打开时的标签。换栈、换手、改标签、失权、死亡、过期、断线和重载均可能终止会话。按键不要求持有物品。
- 单独的开屏、授权帧已移除。未知动作在分片组装与会话续期前拒绝。管理 MUI 的扩展能力限 READ 和指定修订的摘要，不能执行部署写或打开内容页。部署会话只可向管理接口请求目录。主通道管理写须关联当前管理窗口，旧窗口请求不能复用后续会话。
- 在物理客户端注册 [DeploymentComponents](../src/main/java/com/cdp/codpattern/client/gui/map/deploy/DeploymentComponents.java) 与 [DeploymentContentPages](../src/main/java/com/cdp/codpattern/client/gui/map/deploy/DeploymentContentPages.java)。动作只能由声明它的提供者注册。例见 [PracticeClient](../src/test/fixtures/deployment-addon/src/main/java/dev/cdp/fixture/v2/PracticeClient.java)。
- 内容请求均在已协商部署会话内，单帧编码见 [DeploymentPages](../src/main/java/com/cdp/codpattern/network/map/DeploymentPages.java)。每次只有一个活动页面和一个取点目标。业务数据及版本仍走附属协议，每次接收与发布前调用 [DeploymentContent](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentContent.java) 复核页面和权限。详见[内容页接入步骤](DEPLOYMENT-API.md#9-在工作台内打开内容页)。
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
| 64 层，每层最多 128 个作用域键、32 个锚点、32 个字段 | 每模式最多 64 个内容动作。单张图合计最多 8192 个元素，ID 在整个视图中唯一 |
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
| catalog → catalog | 双向 64 KiB 以内的模式、指纹与权限交集 |
| summary → summary | 管理会话，指定 RoomId 和非空修订。返回分层、分作用域计数和状态，最多 8192 行 |
| select → snapshot | 部署会话、READ、同维度。返回修订、指纹、维度、双角、只读原因与元素。只有 blocked 为空才考虑写入 |
| feet → feet | 已选图且允许 SAVE。传 RoomId、层 ID、锚点名，服务端返回凭据 UUID 与实际脚下方块位置 |
| create → queued / result | CREATE，规范化创建参数，含两次原始命中和成对可选的 Y 覆盖。名称去除两端空白后最长 64 个 Java 字符且不超过 100 个 UTF-8 字节。正文最大 1024 字节 |
| save → queued / result | SAVE，修改范围另需 RESIZE。一次提交一张图的完整增量，携带 RoomId、修订、指纹、范围和按顺序执行的编辑 |
| problems → problems | 请求正文为空，帧中使用最后一次保存的操作 ID。最多 64 条、总计 256 KiB，含原因、翻译键、严重性、元素和字段 |
| page_open → page_open | 规范模式与已声明动作。地图级须有已选图及修订，元素级另带稳定 ID，全局级传空目标。服务端返回随机页面 UUID |
| page_target → page_target | 页面 UUID、目标 RoomId、图内限制。要求选点能力，返回本次选择 UUID |
| page_pick → page_pick | 两个 UUID 和实际命中。复核当前基线、维度、眼位误差至多 1 格、玩家至目标中心至多 256 格、视线及图内限制，成功才返回方块位置。要求图内时，已授权的真实命中越界返回 `out_of_bounds`，保留同一目标供重试。伪造目标或命中仍拒绝。取点不产生脚下凭据 |
| page_stop → page_stop | 页面与当次选择 UUID 均需匹配，释放选点 |
| page_close → page_close | 关闭当前页面、清理上传和旧基线，父工作台重新读图 |
| 服务端通知 page_end | 页面失效，按会话和页面 UUID 验证后释放，拒绝迟到消息 |
| status → result | 用原 operation 查询。正文包含 RoomId、原写请求摘要及建图标记。需 READ 和相应的 CREATE 或 SAVE。回执最多 2048 字节 |

[快照](../src/main/java/com/cdp/codpattern/network/map/DeploymentPayload.java)和[增量](../src/main/java/com/cdp/codpattern/network/map/DeploymentDeltaWire.java)正文各自以版本字节 1 开头。快照坐标按三个 int 写入。增量通过分区、图层、作用域及元素 ID 寻址。ADD 和 REORDER 的 relative 指向下一个同级元素，空值表示末尾。MERGE 指向提供数据的对象。CLEAR 和 MERGE 的 expected 是执行到该步时的作用域数量，其他动作设为 -1。仅 ADD、MOVE 可以携带命中或脚下凭据，每个变化的锚点按选点策略提供对应证明，不给未变化锚点附加证明。

服务端在当前世界重新检查命中、可放置性、范围、字段、引用和提供者约束。脚下凭据绑定读取基线、图层、锚点和位置。同批不可复用同一个凭据。每个会话最多缓存 8192 个，切图、重读、重新授权或过期后须重新采集。收到 `feet_again` 时可在相同位置重录。

### 写入结果

1. 主工作台按世界、玩家、维度、RoomId、操作类型、随机 UUID 和原始写请求摘要关联结果。建图和保存摘要由 `DeploymentCommands.digest` 基于相应原始正文计算，不能用地图修订或状态查询本身的摘要代替。
2. `queued` 仅表示排队。等待最终 `result` 后以 `DeploymentResult.success()` 判断发布结果，重新读取当前地图。切图、进入内容页或关闭工作台之前先处理未提交变更，不能依据排队回执释放写入后的跳转。
3. [写队列](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentWrites.java)按操作 ID 保存会话内结果。同 ID 同内容可得到原结果或 queued，换内容返回 replay。会话内最多记录 1024 个结果。建图与保存的已关闭持久回执合计最多保留 4096 条，按最早关闭时间清理，通常最长 24 小时。未完成恢复的日志独立保留。不要假定所有早期校验失败都生成磁盘回执。
4. 主客户端打开请求最多等待 10 秒。写入等待 10 秒后会复用原操作和载荷重试一次。收到 `unknown_result` 或断线后，保留草稿及操作身份，重新获得同一世界与模式的授权后只查询原操作。结果仍未知时核对地图修订和持久状态，不要换新 ID 自动重放。遇到 `recovery_required` 时保留日志，恢复同一提供者与注册信息后再核对。
5. 遇到 `stale` 时先保留本地修改、重新读图并比较差异。遇到 `denied`、`expired`、`wrong_dimension` 时检查工具、权限及所在世界。遇到 `rate_limited` 时降低请求频率，避免逐帧查询。遇到 `too_large` 时检查单元素和完整载荷预算，不能把依赖同一事务的关联改动拆成不可恢复的半次发布。
