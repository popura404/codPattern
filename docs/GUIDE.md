# COD Pattern Guide

[项目概览](README.md) | [Q&A](QANDA.md) | [更新日志](CHANGES.md)

> 本文适用于主模组 `0.11.1b`，包含地图管理工具和部署仪的操作说明。Zombies 是可选独立附属，具体玩法与部署工具以附属仓库为准。

## 1. 安装与首次开局

### 1.1 运行环境

| 项目 | 要求 |
|---|---|
| Minecraft | 开发与构建目标为 `1.20.1` |
| Forge | 构建版本为 `47.4.0`，模组元数据声明 `47+` |
| Java | `17` |
| TaCZ | 必需，`1.1.6+` |
| Modern UI | Forge 版 `3.12.0.1`，已内置于主模组发行 JAR |
| LR Tactical | 可选，`0.3.0+`；提供近战与投掷物 |
| COD Pattern Zombies | 可选；安装时要求 `0.2.0b+` |

主模组提供 Frontline（FTL）和 TeamDeathMatch（TDM），包含背包预设、改枪、房间大厅、地图工具、对局 HUD 和战绩导出。FPSMatch 的相关代码已经在主模组中。

当前源码使用网络协议 `26`。联机时请同步更新客户端与服务端，确保双方使用同一构建。主模组协议变更后，附属兼容性需由相应附属版本另行确认。

没有 LR Tactical 时，主副武器、房间和对局继续工作；LR 近战、投掷物选择、专用槽和默认投掷物发放不可用。需要 LR 内容时，客户端与服务端应安装一致的依赖。

`tacz-addon` 与 Physics Mod 属于可选联动。背包预设和配件保存由主模组提供，不要求安装 `tacz-addon`。

### 1.2 从安装到开局

1. 将主模组与 TaCZ 放入客户端、服务端的 `mods/`，按需要安装可选模组。
2. 启动世界生成配置。升级旧存档时，先按第 8 节执行迁移检查。
3. 修改武器筛选和对局配置；武器筛选用 `/cdp update` 同步，对局配置修改后重启服务器。
4. 用地图部署仪选择范围，注册 `frontline` 或 `teamdeathmatch` 地图。
5. 在部署仪中给 `kortac`、`specgru` 各添加至少一个 `INITIAL` 点。TDM 可再配置 `DYNAMIC_CANDIDATE` 点。点击「保存部署」并确认。
6. 用地图管理工具给地图设置结束传送点，或在创建地图前设置全局默认结束点。
7. 玩家从暂停菜单进入房间，选队、准备并发起开始投票。

对局发放装备会清空玩家物品栏。进入对局前请存放随身物品；结束对局的恢复流程不提供入房前物品栏备份。

## 2. 背包、武器与投掷物

### 2.1 背包入口与默认内容

暂停菜单底部提供背包设置和模式房间入口。玩家首次登录时生成 3 套背包，默认选择背包 1。

| 背包 | 主武器 | 副武器 |
|---|---|---|
| 1 | `tacz:hk_g3` | `tacz:glock_17` |
| 2 | `tacz:ak47` | `tacz:deagle` |
| 3 | `tacz:m4a1` | `tacz:p320` |
| 新增背包 | `tacz:m4a1` | `tacz:p320` |

每套背包保存主武器、副武器、近战、道具 1 和道具 2 五个独立槽位。安装 LR Tactical 时，新背包的近战默认为 `lrtactical:dagger`，两个道具分别为 `lrtactical:m67` 和 `lrtactical:smoke_grenade`。未安装时，这三个槽位为空。

升级旧存档时，原 `tactical`、`lethal` 分别迁移至道具 1 和道具 2，原先占用枪械槽的近战优先移入近战槽。

背包管理规则：

- ID 使用 `1` 到 `12`，新增和复制优先填补空缺编号，最多 12 套。
- 至少保留一套；删除当前背包后，切换到剩余编号最小的一套。
- 新增背包保留原来的选中项。
- 名称去除首尾空格，拒绝空名称，超过 32 个字符时截断。
- 复制会保留槽位物品、数量、NBT 和配件预设。

在背包列表中悬停可预览五槽。点击背包行会将它设为出战背包，并立即关闭界面。点击行右侧的“编辑”可配置这套背包，当前出战选择会保留。地图开局、复活及管理员发放命令会读取当前出战选择。

在选择背包页按 `D` 可编辑最近预览的背包。刚打开列表时，`D` 会编辑当前出战背包。编辑时左侧背包列表仅供查看，按 `A` 可返回列表继续切换或新建。鼠标移到主副武器卡片或其右侧的同一行区域时，会显示「军械改造」。此时可点击按钮或按 `R` 打开改造界面。

### 2.2 武器选择与服务端校验

主副武器可用分类由 `weapon_filter.json` 决定。默认主武器分类为 `rifle`、`sniper`、`shotgun`、`smg`、`mg`，默认副武器分类为 `pistol`、`rpg`。

选枪列表每屏可显示五张完整武器卡片，可滚动查看更多候选。

服务端会检查背包与槽位是否存在、物品 ID 是否有效、NBT 能否解析、枪械分类是否匹配，以及枪械和已安装配件是否命中黑名单。主副武器接受对应分类的 TaCZ 枪械，近战卡直接打开 LR Tactical 的近战目录。点击候选装备即可保存并返回。按 Esc 或点击返回可取消本次选择。

投掷物选择要求同时满足：

- LR Tactical 已安装。
- `throwablesEnabled` 为 `true`。
- 物品包含 `ThrowableId`，且属于已加载的 LR Tactical 投掷物目录。

校验通过后才保存物品和规范化的 SNBT。配件预设由独立改枪流程管理。

### 2.3 装备发放

装备发放前会清空整个玩家物品栏和投掷物运行状态，然后按当前背包配置发放：

| 配置槽位 | 发放位置 |
|---|---|
| `primary` | 热键栏第 1 格，内部索引 `0` |
| `secondary` | 热键栏第 2 格，内部索引 `1` |
| `melee` | 热键栏第 3 格，内部索引 `2` |
| `item1` | 投掷物专用槽 1 |
| `item2` | 投掷物专用槽 2 |

TaCZ 枪械按弹匣倍率配置备弹；命中武器黑名单的物品会被跳过，已有的禁用配件会在发放时移除。投掷物只有在 LR 可用且配置启用时发放。

普通发放要求玩家在房间中，并且不是旁观者。管理员命令 `/cdp distribute [target]` 可绕过入房条件，但仍然跳过旁观者。省略 `target` 时发给所有在线玩家，不是只发给执行者。

### 2.4 投掷物专用槽

两个投掷物按键默认都没有绑定。先在游戏控制设置的 COD Pattern 分类中绑定，再在房间内使用。

按住对应按键时，投掷物会临时放到当前手持栏位并开始准备；达到 LR 投掷物自身的准备时间后松开按键，执行投掷。过早松开或用滚轮取消时，会取消使用。结束后恢复原手持物品，剩余投掷物回到专用槽。

两个槽位独立于普通热键栏。专用投掷流程要求玩家有房间上下文，管理员在房间外发放物品不会解除这一限制。

## 3. TaCZ 改枪与配件预设

### 3.1 从背包进入改枪

房间外、候场和开局投票期间，可以用 TaCZ 原生改枪界面更换手持枪的配件。开局倒计时开始时，已打开的原生界面会自动关闭。对局中（包括观战、回合间、波间和结算展示）尝试打开会收到提示。退房或回到候场后即可再次使用。

要编辑背包预设，请打开背包编辑页，将鼠标移到主武器或副武器卡片上，点击「军械改造」或按 `R`。直接点击武器卡片会打开武器选择列表。

打开军械改造页时会显示整枪。点左侧槽位，镜头会平滑移向相应的安装位置。候选列表第一项是「无配件」，点它即可卸下该槽位的配件。点「返回槽位」会恢复全枪视角。

鼠标悬停在候选配件上，或用键盘将焦点移到该行，模型和属性面板会同步预览装配效果。移到「无配件」可预览卸下效果。预览不会修改实际装配，移出候选列表后恢复当前模型和数据。

武器种类、名称和枪包名固定在底部。属性面板的括号内显示相对当前装配的增减量。简易视图优先显示有变化的四项，点「展开数据」可查看完整列表。浏览配件候选时，按 `Esc` 或点击左下角返回会先回到槽位页。从槽位页退出会提交保存并回到背包。

服务端从该槽位的物品数据构造枪械，重新应用已保存的配件预设，卸下禁用配件，并准备候选配件。候选来自玩家物品栏中可安装的配件，以及可选 `tacz-addon` 提供的兼容候选；附属候选会按配件 ID 去重，再执行兼容性与黑名单校验。

已有配件预设的加载和保存不依赖 `tacz-addon`。该联动主要用于补充候选与处理改枪场景中的冲突数据。

### 3.2 改枪会话

每次改枪都会建立服务端编辑会话，记录背包 ID、槽位、物品栏快照与原手持栏位。玩家临时使用待改枪械和候选配件，物理沙盒物品栏至少保留一格空位供卸下配件，改枪操作另有服务端编辑库存。

背包改枪会话没有固定时限。正常退出改枪界面会自动向服务端提交保存。掉线、死亡、切换维度或停服会中止会话。会话结束后会恢复进入改枪前的物品栏与手持栏位。

旁观者不能开启改枪会话，投掷物和近战槽内容也不能作为 TaCZ 枪械改装。

### 3.3 保存内容

保存以服务端编辑会话中的枪械为准。服务端检查会话、背包和槽位是否一致，确认枪械有效且没有禁用配件后，重新生成 `attachmentPreset`。

正常保存保留原槽位的 `item`、`count`、`nbt`，更新配件预设；重新构造装备时再应用该预设。客户端提交的预设文本和枪械 NBT 不是最终保存依据。

保存失败会还原本次修改过的槽位数据并结束会话。改枪成功后的配件不会作为额外物品留在玩家物品栏中。

## 4. 房间与对局

### 4.1 模式与大厅

主模组注册两个模式：

| 模式 | 标识 | 复活方式 |
|---|---|---|
| Frontline / FTL | `frontline` | 开局和死亡后使用本队 `INITIAL` 点 |
| TeamDeathMatch / TDM | `teamdeathmatch` | 开局使用 `INITIAL`，死亡后优先动态候选点，失败时回退 `INITIAL` |

旧标识 `cdptdm`、`cdptacticaltdm` 分别兼容映射到上述模式。默认队伍为 `kortac` 和 `specgru`。

附属可以[注册队伍、扩展队伍规则或接入个人混战](TEAMS.md)。添加队伍后，请先用地图部署仪为各张地图的新队设置初始点。原有队伍的人数上限和复活点继续沿用存档。临时移除附属时，其队伍配置保留，玩家无法加入该队。

大厅展示已注册房间的阶段、人数、队伍、比分、剩余时间与结束点状态。进入大厅后订阅服务端房间快照，变更由服务端继续推送。安装附属后的额外模式通过模式注册接口接入。

### 4.2 入房、选队与投票

FTL／TDM 只在 `WAITING` 阶段接受入房。自动分队会检查人数差；指定队伍还会检查队伍存在、容量和 `maxTeamDiff`。入房后准备状态初始为未准备，房间内启用饱食度锁定。

已在房间时，可在房间列表选中目标并点击「切换」。服务端确认目标可加入后，界面显示 3 秒倒计时。再次点击可取消并留在原房间。倒计时结束后，服务端重新检查目标房间，再退出原房间、处理玩家恢复并尝试加入目标。

已提交的换房会等死亡玩家自然复活后再处理。换房中途断线时，服务端可在玩家重新上线后继续已记录的恢复步骤。

开始投票需要：

1. 当前处于 `WAITING`。
2. 参赛人数达到 `minPlayersToStart`。
3. 所有参赛玩家已准备。
4. 地图已有结束传送点。

准备状态只能在等待阶段修改。结束投票只能在 `WARMUP` 或 `PLAYING` 发起。投票最长持续 15 秒，开始和结束的默认通过比例分别为 `60%`、`75%`，人数门槛向上取整。成员离开时会移出投票并重新计算门槛。

### 4.3 阶段流程

| 阶段 | 行为 |
|---|---|
| `WAITING` | 入房、选队、准备和开始投票 |
| `COUNTDOWN` | 开始投票通过后倒计时 100 tick，末段进入黑屏过渡 |
| `WARMUP` | 恢复冒险模式、传送到开局点、静默发放装备并锁定移动，倒计时 300 tick 后开战 |
| `PLAYING` | 解锁移动、从零开始正式计时和计分；不再次传送或发放装备 |
| `ENDED` | 导出战绩，清理本局装备和临时状态。结算展示共 250 tick，结束后重置房间并恢复玩家状态 |

正常 20 TPS 下，前线和团队死斗在投票通过 5 秒后传送，传送后倒计时 15 秒即解锁移动。两个倒计时阶段均禁止开火，进入正式对局后恢复。黑屏在投票通过后第 40 tick 开始，淡入、保持、淡出分别为 60、100、60 tick，均计入这两个阶段。

正式阶段默认最多 420 秒，击杀分上限 75。到达胜利条件、结束投票通过或[附属模组指定胜方](#附属模组指定胜方)后进入结算。

### 4.4 复活、无敌与回血

死亡后进入死亡视角和复活倒计时。默认死亡视角 30 tick，复活等待 40 tick，成功复活后的无敌期 30 tick。

成功复活会回到冒险模式，恢复满血和 20 饱食度，清除状态效果，再发放当前背包装备。传送失败时保持旁观并再次尝试；连续失败达到 5 次后停止自动重试，清除死亡视角和倒计时提示，玩家仍保持旁观，需要管理员检查出生点。

TDM 动态点会先做落地、流体、碰撞和危险方块检查，再根据敌我距离、视线等因素评分。没有可用动态点时尝试本队 `INITIAL` 点，所以两种点都应设置在可安全站立的位置。

房间内饱食度固定为 20，自然回血、治疗药水等常规回血被拦截。呼吸回血仅在 `PLAYING` 执行：默认受伤后等待 120 tick，再以每秒 5 个生命值、即 2.5 颗心的速度恢复。

### 4.5 HUD 与战绩

HUD 显示队伍比分、计时、击杀播报、死亡倒计时和结算结果。准备阶段队友高光为白色、敌人为黄色；正式阶段保留队友高光，敌人改用视线与瞄准条件触发血条。

FTL 与 TDM 正式对局中，准星外围的深红色弧线标出此次扣血的来向，上方代表镜头前方。子弹和箭按命中时的弹道，近战按攻击者位置，爆炸按爆心定位，包括自己的手雷。红弧半径为屏幕短边的 30%，覆盖 48.75°，随转头调整。命中后前 4 tick 保持 65% 不透明度，随后用 16 tick 淡出。相近方向的连续命中会刷新，夹击最多显示三个方向。完全格挡、只损失吸收生命值和无明确水平方向的伤害不会点亮红弧。

**附属接入。** 在模式定义中声明 `ModeCapability.DAMAGE_DIRECTION_INDICATOR` 即可使用内置来源和绘制。使用自定义战斗阶段的模式可覆盖房间的 `allowsDamageDirection(ServerPlayer)`。

- 自定义 Forge 伤害可在 `ModeModule.damageDirectionResolvers()` 中返回 `DamageDirectionResolver`。只处理本附属认识的来源，其余返回 `Optional.empty()`。例如炮击命中时可返回 `Optional.of(blastCenter.subtract(victim.position()))`。解析器按 `order()`、`id()` 排序，首个提供方向的结果生效。
- 附属自行结算生命值时，在服务端线程确认扣血后调用 `com.cdp.codpattern.adapter.forge.combat.DamageDirections.reportFromPoint(victim, blastCenter)`。若已掌握来袭方向，可调用 `reportDirection(victim, towardsSource)`，向量从受击者指向来源。这两个入口都会校验房间与参赛状态，再将方向单发给受击者。

敌方玩家的头顶血条为 200 × 8 屏幕像素。默认在 96 格内且没有方块阻挡时，准星直接指到敌人即显示，或在视线中心 30 度半角内连续观察 8 tick 后显示。烟雾遮住观察视线时，从头连续观察 80 tick 才显示，直接瞄准同样适用。烟散后立即恢复普通判定。移出视锥的可见缓冲默认为 3 tick。

结算导出 JSON 战绩，包含地图、起止时间、持续时长、胜队、队伍比分，以及参赛玩家 UUID、名字、队伍、击杀、死亡和 K/D。客户端先展示胜负结果，再显示各队比分和全员战绩。

#### 附属模组指定胜方

在服务端主线程调用 `CodTdmMap.forceVictory(String teamName)`，可以让冲锋团队竞技（`frontline`）或战术团队竞技（`teamdeathmatch`）立即按指定胜方结算。已有 `CodTdmActionPort` 的附属也可以直接调用 `actionPort.forceVictory(teamName)`。

```java
import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;

// modeId 和 mapName 指定目标房间。另一阵营使用 TdmTeamNames.SPECGRU。
boolean accepted = FpsMatchMapRegistry.findByName(modeId, mapName).orElse(null) instanceof CodTdmMap map
        && map.forceVictory(TdmTeamNames.KORTAC);
```

只有 `PLAYING` 阶段首次成功判胜才返回 `true`。传入当前房间已注册的本地队伍 ID，忽略大小写和首尾空格。无效阵营、非服务端主线程、已进入结算或正在恢复的房间均返回 `false`。

例如，比分为 8 比 19 时指定 `kortac` 获胜，结算界面仍显示实际比分，战绩 JSON 中的 `winnerTeam` 为 `kortac`、`terminationReason` 为 `FORCED_VICTORY`，`teamScores` 和玩家统计保持原值。普通 `victory()` 仍按比分结算。服务端与客户端都应使用包含该接口的版本，旧客户端会按比分显示胜负。

### 4.6 玩法模组接入小地图（CDP 0.9.10b 起）

内置冲锋团队竞技和战术团队竞技在 `PLAYING` 阶段自动开启小地图。服务端随阶段包同步赛场维度与水平边界，客户端在当前房间和维度一致时显示地形。对局结束或退房时关闭。基础地图不依赖连杀附属，雷达标记由附属单独提供。

其他玩法默认关闭。玩法模组在**客户端主线程**使用 `com.cdp.codpattern.client.gui.minimap` 包的 `MinimapClient` 和 `MinimapData`。服务端决定何时显示的玩法，可以在现有玩法状态包的客户端处理器里调用。示例中的 `source` 是附属自己的 `ResourceLocation`，`roomKey` 和 `dimension` 来自该次玩法事件。

```java
MinimapClient.currentSession()
        .filter(match -> match.room().equals(roomKey) && match.dimension().equals(dimension))
        .ifPresent(match -> {
            var arena = new MinimapData.Arena(minX, minZ, maxXExclusive, maxZExclusive);
            MinimapClient.show(source, match, arena);
        });
```

- 在阶段结束时调用 `MinimapClient.hide(source, match)`。保存该次请求的 `Session` 给延迟回调使用，重新进入同名房间会得到新的会话。多个来源可以同时请求显示；最早仍有效的来源提供场地边界，最后一个来源撤销时隐藏。
- 调用 `submit(source, match, layer)` 提交该来源的完整标记快照，调用 `clearLayer(source, match)` 清除。仅提交数据不会开启地图。内置类型有 `ALLY`、`ENEMY`、`NPC`、`OBJECTIVE` 和 `TRACKED`。标记坐标使用世界 X/Z，样式指定 ARGB、缩放、绘制顺序、旋转方式和是否跟随扫描。只提交当前玩家可见的数据。
- 在客户端初始化时用 `registerRenderer(type, renderer)` 注册自己的标记类型。回调以标记中心为原点绘制，可用 `visible` 根据当前帧过滤。专用视角可注册 `registerSuppression(source, predicate)`；其他 HUD 可用 `visibleBounds(guiHeight)` 查询当前占位。反制干扰生效时，所有标记都由雪花覆盖。
- 左上角留边 8 个 GUI 逻辑像素，每个方块对应 1 个逻辑像素；越界区域显示暗红斜纹。玩家进入新高度层并稳定 1 秒后切换地形。水平移动、转身和标记更新实时生效。

## 5. 创建地图与配置复活点

### 5.1 打开工具

两种工具都要求服务端权限等级 `2`。可从创造模式物品栏取得，或使用以下命令。

```mcfunction
/give @s codpattern:map_deployment_tool
/give @s codpattern:map_management_tool
```

右键使用地图部署仪进入当前世界的 3D 编辑界面。右键使用地图管理工具打开第 6 节的管理界面。两者共用地图目录和最近选择，关闭当前界面后再打开另一种工具。用物品打开时请保持在原手持有该物品。

在「控制」的按键绑定中找到 **COD Pattern**，分别设置「打开地图管理」与「打开地图部署」。两项初始均未绑定，绑定后可空手打开。建议选择不同的按键，若冲突则优先打开管理界面。快捷键与物品使用相同的权限检查。

### 5.2 创建并注册空图

1. 进入要建图的维度。打开部署仪，从左上角「地图」选择玩法，或点「新建地图」后在侧栏核对玩法。主模组支持 `frontline`（FTL）和 `teamdeathmatch`（TDM）。
2. 用右键依次点选角点 A 和 B。墙面、地面、箱子都按**被命中的方块**记录，水、其他液体和含水方块不可用。选满两角后自动锁定。可拖动角标、点侧栏 A 或 B 指定重选，或重选整个范围。
3. 核对最小、最大坐标及三轴尺寸。X、Y、Z 三个方向都必须有跨度。两角同高时，保留水平范围，填写不同的最小 Y 和最大 Y。点「使用角点 Y」可撤掉手工高度。
4. 填写名称，点「注册并开始部署」。界面上限为 64 个字符，名称去除首尾空格后必须非空，不含控制字符，且 UTF-8 编码最长 100 字节。同玩法下不区分大小写检查重名。注册成功即创建地图，并复制已设置的全局默认结束点。后续点位编辑单独保存。

例如，点中 `(8, 64, -3)` 的侧面或顶面，角点都是 `(8, 64, -3)`。尺寸统计包含两端的方块。有效范围的各轴包含最小值、排除最大值，因此最小 Y 为 64、最大 Y 为 72 时，脚位可用高度是 8 格。

### 5.3 视角与操作

| 操作 | 效果 |
|---|---|
| `1`、`2`、`3` | 自由飞行、正交俯视、从所选点位第一人称预览 |
| 自由飞行时拖动左键 | 转动相机。按住 `Ctrl` 再拖左键可环绕指向位置，拖右键可平移 |
| `WASD`、空格、`Shift` | 移动，自由飞行时上升、下降 |
| 滚轮 | 自由飞行时调速，俯视时围绕指针缩放 |
| `F`、`H` | 聚焦所选点位或地图，复位相机 |
| 拖动侧栏边缘、`Tab` | 调整面板宽度、隐藏或恢复布局 |
| `Esc` | 离开输入框、菜单或第一人称预览，返回工作区后可退出 |

右键单击使用当前工具。输入框有焦点时先按 `Esc`，再使用相机快捷键。右上角导航图只显示已加载区域，点选可定位。相机独立于玩家，遇到未加载或距离过远提示时，请移近目标再试。第一人称预览期间禁止放点。

### 5.4 部署与调整点位

- 先确认地图、队伍和图层。FTL 为每支队伍配置 `INITIAL` 初始点。TDM 另有 `DYNAMIC_CANDIDATE` 动态候选点，缺少候选点时回退到初始点。主模组两种玩法都没有额外的玩法区域图层。
- 选择「部署」，调整新点朝向，右键点击安全的承重顶面。每次有效点击直接增加一个草稿点，可连续放置。命中 `(8, 64, -3)` 的顶面时，脚位记在 `(8, 65, -3)`。侧面、液体、危险支撑、头脚空间不足和超出有效范围的位置都会被拒绝。
- 用「选择」右键点标记，或在「清单」中按编号定位。左键拖动选中的标记，或用「移动」选择点位后右键点新的顶面。选中点位后可修改朝向、预览或删除。按 `Delete` 删除所选点。「清空本层」只影响确认窗口列出的队伍和图层。
- 切到 TDM 动态候选层，至少有两支参赛队伍时可点「合并」。核对各队数量变化后，将当前草稿的动态候选点去重并同步给各队。初始点保持独立。
- `Ctrl + Z` 撤销，`Ctrl + Y` 重做。「历史」可跳到先前步骤。清层或跨队合并也可以整体撤销。

### 5.5 修改已注册地图的范围

在可编辑的地图上点击「修改范围」。侧栏列出服务端原范围，预览从本图当前角点开始。按第 5.2 节的方式调整角点或高度。「取消本次范围调整」只撤掉当前选区操作。

先查看越界数量，点击「部署检查」定位受影响的点。选择「将范围应用到草稿」后，可以继续移动或删除越界点，或重新扩大范围。缩小范围不会自动删除或挪动任何点。存在越界点时不能提交范围。结束传送点可以在地图外。核对完成后，将新范围和相关点位一并保存。

### 5.6 暂存、提交与冲突

「部署检查」按队伍列出初始点与候选点，提示缺失的结束点、重复点、错误维度、越界或站立空间问题。点击问题项可定位。地图可分次配置，能保存的草稿仍可能缺少开局条件。开局与实际复活还要经过服务端检查。

- **暂存**　在建图和调整选区时，`Ctrl + S` 只暂存本地草稿。平时自动合并写入，切图和关闭前也会尝试暂存。目录位于客户端游戏目录的 `codpattern/drafts/`。草稿按账号、服务器、世界及维度隔离，并记录对应玩法或地图与修订。看到「仅保存在内存中」时请先检查本地磁盘和目录权限，退出游戏可能丢失更改。
- **提交**　在点位工作区按 `Ctrl + S` 或点击「保存部署」，核对当前地图全部已修改图层及范围后确认。其他地图的草稿保留。退出时可选择保存、保留草稿、丢弃本图草稿或继续编辑。以服务端确认为准，结果未知时先刷新核对。
- **冲突**　服务端要求地图空闲、无人占用、无待恢复任务，并重新检查权限、地图身份、修订及提交内容。其他管理员先保存后，旧草稿会进入冲突复核。只有仍能明确匹配的草稿才可选择重新应用，核对后需再次保存。请勿用旧序号替代已删除或重建的点。
- **异常**　若服务端提示等待恢复或存储不可用，请保留日志及 `.storage/` 内容，按提示处理并重启。不要删除恢复记录或手工挪动地图目录。

### 5.7 使用已有的旧工具

旧物品保留注册 ID、模型和 NBT，无需替换背包或箱子中的物品。原建图和点位编辑命令已移除。以下操作使用主手。

| 物品 | 主模组玩法的兼容操作 |
|---|---|
| `codpattern:map_creator_tool` | 左键和右键分别记录两个角点，`Ctrl + 右键` 打开部署仪的建图界面 |
| `codpattern:spawn_point_tool` | `Ctrl + 右键` 打开部署仪并核对地图、队伍和图层。目标有效时，左键点击可站立顶面可将这次取点加入草稿 |

旧工具导入的内容仍需复核。若已有本地草稿，优先检查已恢复的输入。旧建图角点被遮挡或无法验证时，请重新选取。旧点位工具没有有效目标时，重新选择地图、队伍和图层，再点「绑定到手中旧工具」保存选择。浏览地图不会重写旧物品的目标，绑定操作也不会发布地图改动。旧工具手持预览按队伍分配名额，总计最多展示 16 个点位。打开部署仪可查看完整清单。

附属玩法的工具和运行兼容性以对应附属说明为准。

### 5.8 开发者接入部署能力

当前主模组提供 FTL 和 TDM 两个实现。可参考 [TdmModeModule](../src/main/java/com/cdp/codpattern/app/tdm/TdmModeModule.java) 与 [TdmDeploymentAdapter](../src/main/java/com/cdp/codpattern/app/tdm/TdmDeploymentAdapter.java)。

1. 在 [ModeModule](../src/main/java/com/cdp/codpattern/app/match/extension/ModeModule.java) 的 `deploymentContributors()` 中声明 `DeploymentContributor`。玩法目录构建时检查贡献 ID、规范玩法名与能力定义。同一玩法只能有一份部署实现。
2. 用 [DeploymentSchema](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentSchema.java) 描述是否支持建图和调整范围，并按现有地图编辑定义声明点位层、站立取点、朝向参数及允许的动作。当前支持按队伍划分的初始点和动态候选点。
3. 在 [DeploymentAdapter](../src/main/java/com/cdp/codpattern/app/match/deployment/DeploymentAdapter.java) 的 `read` 中按实际队伍、图层和原数组顺序生成快照。原点下标只在本次修订和对应图层内有效。`prepare` 接收独立的持久化定义、运行时定义及单图变更，需保留未知字段和未改动图层。默认实现拒绝写入。

接入时还需提供匹配的运行时、地图编辑与持久化服务，验证权限、回读、失败回滚和旧档兼容性。注册能力本身不能替代这些检查。

## 6. 地图管理与结束传送

### 6.1 管理界面

右键使用 `codpattern:map_management_tool` 或按绑定的管理快捷键。Modern UI 管理页左侧按玩法筛选、搜索地图，右侧显示状态、维度、范围、修订、各队点位数量、结束传送及恢复进度。改名、强制结算、删除确认、传送设置及任务跟踪都在同一界面内完成。

管理页只显示服务端已保存的部署结果。改名、本图结束点和全局默认值分别保留输入。离开未保存表单时可保留草稿、丢弃或继续编辑。保留的管理输入在本次客户端运行期间暂存。服务器重启、地图被修改或房间状态变化后，请刷新核对目标再提交。

### 6.2 改名

改名要求地图空闲、无人占用、没有未完成的玩家恢复或模式资源清理，且存储可用。名称使用与创建相同的基本规则，并拒绝当前名称以及同模式中忽略大小写后重复的名称。

服务端会更新地图定义、存储目录和运行时注册。保存或替换失败时执行回滚；不能完整回滚的操作进入恢复状态，需要检查服务端日志并重启完成恢复。

### 6.3 强制结束

管理页的强制结束与以下命令使用同一个结束服务：

```mcfunction
/roomforceend <mode> <map>
```

强制结束终止当前轮次、清理临时状态、处理本轮登记的实体与玩家恢复，保留房间成员。恢复内容包括游戏模式、视角、控制状态、重生位置和需要撤销的属性修改；已登记为对局装备的物品会清空。

传送优先尝试结束点，失败时尝试记录的返回位置，再尝试主世界出生点附近的安全位置。离线玩家、尚未复活的玩家或尚未加载的实体可能需要后续处理，管理页会显示恢复进度，并允许重试。未完成的恢复记录会保留，玩家重新登录或复活时继续处理。

### 6.4 删除

删除支持已有成员或正在运行的地图。确认后先保存删除请求并阻止新的加入、开局和编辑，再依次结束对局、恢复玩家、移出成员与观战者、回收实体并完成模式清理。

全部前置工作完成后，地图目录归档到当前世界的 `serverconfig/codpattern/maps/.storage/trash/`，再从运行时注销。遇到恢复等待或保存失败时不会直接丢弃地图，管理员可查看进度、重试或取消删除。取消停止后续删除，不会重新启动已经结束的对局。

### 6.5 单图结束点与全局默认值

管理页提供两个入口：

- 选中地图后的「结束传送」：修改这张地图使用的结束点。
- 「全局默认结束点」用于设置当前世界以后新建地图的默认结束点。

表单填写维度、方块整数坐标和朝向。当前位置取自服务端记录的玩家位置，与部署相机无关。使用当前位置或全局默认值只会填入草稿，点击保存后才写入。服务端检查维度存在、坐标处于生成范围、建筑高度和世界边界内，朝向会规范化，俯仰角保存为 0。

全局默认值保存在当前世界的 `serverconfig/codpattern/maps/defaults.json`，只在地图首次创建时复制到地图中；修改全局值不会覆盖已有地图，旧地图缺少结束点时也不会自动补上。单图编辑要求地图空闲且没有待恢复状态。

`/cdp map endtp set` 仍保留为批量操作：把命令执行位置及朝向写入所有支持结束点的已有地图。它与 GUI 全局默认设置的作用不同，执行前请确认需要批量覆盖。

## 7. 配置文件

以下路径均相对于当前世界存档。

### 7.1 背包与筛选

| 路径 | 内容 |
|---|---|
| `serverconfig/codpattern/backpack_rules/backpack_config.json` | 所有玩家背包与当前选择 |
| `serverconfig/codpattern/backpack_rules/weapon_filter.json` | 武器分类、黑名单、投掷物开关与弹药倍率 |

背包文件以 `playerData` 保存 UUID 对应数据，玩家数据包含 `selectedBackpack` 和 `backpacks_MAP`，每套背包的 `item_MAP` 中保存 `item`、`count`、`nbt` 与 `attachmentPreset`。

背包仓库使用内存缓存，界面操作后写回文件。手动修改应停服进行；`/cdp update` 读取的是当前背包仓库，不保证重新读取外部修改过的背包 JSON。

武器筛选字段与默认值：

| 字段 | 默认值 | 作用 |
|---|---|---|
| `primaryWeaponTabs` | `rifle, sniper, shotgun, smg, mg` | 主武器允许分类 |
| `secondaryWeaponTabs` | `pistol, rpg, melee` | 副武器允许分类 |
| `blockedItemNamespaces` | `example_gunpack` | 禁用枪包命名空间 |
| `blockedWeaponIds` | `namespace:gunid` | 禁用具体枪械 ID |
| `blockedAttachmentNamespaces` | `example_attachment_pack` | 禁用配件包命名空间 |
| `blockedAttachmentIds` | `namespace:attachmentid` | 禁用具体配件 ID |
| `throwablesEnabled` | `true` | 是否启用投掷物 |
| `ammunitionPerMagazineMultiple` | `6` | 按弹匣容量配置备弹的倍率，发放时负值按 0 处理 |

分类和黑名单字段都是 JSON 字符串数组。黑名单中的默认项是占位示例，请替换为实际的枪械或配件 ID；不需要限制时使用空数组。TaCZ 的枪械与配件内容 ID 不等于通用物品 `tacz:modern_kinetic_gun` 的注册 ID。

修改筛选文件后执行 `/cdp update`，服务端会重新读取、规范化筛选配置，并将筛选配置与每位在线玩家的背包数据同步到客户端。该命令不会重载地图或对局节奏配置。

### 7.2 FTL／TDM 共用配置

路径：`serverconfig/codpattern/maps/builtin/rules/config.json`。服务端启动时加载，修改后重启。

| 字段 | 默认值 | 当前作用 |
|---|---:|---|
| `timeLimitSeconds` | `420` | 正式对局时长，秒 |
| `scoreLimit` | `75` | 击杀分上限 |
| `invincibilityTicks` | `30` | 复活无敌时间 |
| `respawnDelayTicks` | `40` | 复活等待及重试间隔 |
| `deathCamTicks` | `30` | 死亡视角时间 |
| `minPlayersToStart` | `1` | 开始投票所需最少参赛人数 |
| `votePercentageToStart` | `60` | 开始投票通过比例 |
| `votePercentageToEnd` | `75` | 结束投票通过比例 |
| `combatRegenDelayTicks` | `120` | 受伤后回血等待时间 |
| `combatRegenHalfHeartsPerSecond` | `5.0` | 每秒恢复的生命值，1 为半颗心 |
| `maxTeamDiff` | `1` | 自动分队、指定入队和换队允许的最大人数差 |
| `markerFocusHalfAngleDegrees` | `30.0` | 敌方血条判定视锥半角，度 |
| `markerFocusRequiredTicks` | `8` | 持续处于视锥中的判定时间，旧配置中的 20 首次升级时调整为 8 |
| `markerBarMaxDistance` | `96.0` | 敌方血条最大距离，格 |
| `markerVisibleGraceTicks` | `3` | 血条可见缓冲时间 |
| `warmupTimeTicks` | `300` | 兼容字段，当前传送后倒计时固定为 300 tick |
| `preGameCountdownTicks` | `100` | 兼容字段，当前传送前倒计时固定为 100 tick |
| `blackoutStartTicks` | `60` | 字段保留；当前黑屏按第 4.3 节的固定时序执行 |

未标注单位的时间字段为 tick。最后三个字段仍会写入配置，但当前主模组的 PVP 状态机不读取它们来决定准备、倒计时和黑屏长度。

### 7.3 地图与管理数据

| 路径 | 内容 |
|---|---|
| `serverconfig/codpattern/maps/builtin/frontline/m-<名称编码>/map.json` | FTL 地图定义 |
| `serverconfig/codpattern/maps/builtin/teamdeathmatch/m-<名称编码>/map.json` | TDM 地图定义 |
| `serverconfig/codpattern/maps/builtin/frontline/records/` | FTL 战绩 |
| `serverconfig/codpattern/maps/builtin/teamdeathmatch/records/` | TDM 战绩 |
| `serverconfig/codpattern/maps/defaults.json` | 当前世界的新地图默认结束点 |
| `serverconfig/codpattern/maps/.storage/` | 迁移、地图管理与部署恢复日志、删除归档等内部数据 |
| `data/codpattern/room-recovery.json` | 房间轮次、玩家恢复进度及待清理实体记录 |

地图目录名为 `m-` 加地图名 UTF-8 字节的十六进制编码。地图文件保存地图范围、队伍、可用复活点层与结束传送点。优先使用游戏内工具修改，避免手动重命名目录或删除管理日志。

`defaults.json` 的格式版本为 `version: 1`，结束点字段为 `matchEndTeleportPoint`。文件不存在表示未设置默认值，可通过管理页首次保存。损坏的文件不会自动修复，并会阻止全局设置读取、保存及需要读取默认值的新建地图操作；应停服备份后修复文件或恢复有效备份，再打开管理页。

## 8. 旧地图存储迁移与备份

当前地图存储跟随世界存档。程序会检测旧目录，但不会在启动时自动搬迁。

旧数据可能位于运行目录下的 `fpsmatch/<世界名称>/`，以及世界存档中的 `serverconfig/codpattern/tdm_rules/`、`tdm_match_records/`、`tactical_tdm_match_records/`。检测到旧规则、冲突或恢复问题时，相关模式可能处于不可用状态，应先检查迁移报告。

迁移步骤：

1. 停服，完整备份世界存档和运行目录中的 `fpsmatch/`。
2. 启动服务器，确保受影响的地图没有成员、观战者或进行中的对局。
3. 以权限等级 4 执行 `/cdp map migrate check`，查看源目录、目标目录和冲突报告。
4. 确认报告后执行 `/cdp map migrate confirm`。
5. 等待迁移结果，检查报告中的失败项，然后重启服务器。
6. 重启后确认地图列表、规则、复活点和结束点，再试开一局。

迁移按单元处理，先暂存并校验内容，再写入目标，核验目标成功后删除对应旧文件。冲突数据不会直接覆盖，部分失败时可能已有其他单元完成迁移。执行后受影响模式持续锁定到重启；处理失败原因后，可重新检查并继续确认迁移。

世界中的报告位于 `serverconfig/codpattern/maps/.storage/migration.json`，运行目录的迁移标记位于 `fpsmatch/.codpattern-migrations/`。请保留这些记录，不要仅复制地图 JSON 后就删除其余文件。

日常备份应复制完整世界存档。仍保留旧地图或迁移标记的服务器也要备份 `fpsmatch/`，同时记录原世界和运行目录的绝对路径。Zombies 等附属的存储迁移能力由对应附属注册，主模组不会代替未安装的附属解释其全部数据。

**已有迁移记录的存档不能直接搬到任意新路径后使用。** `migration.json` 绑定世界绝对路径，迁移文件清单也记录绝对路径，外部迁移标记按世界路径生成名称。改变路径后可能报 `Invalid or relocated migration journal`，并阻止地图加载或使用。当前 `check`／`confirm` 不会自动修复跨路径搬迁；恢复此类备份时应优先保持原绝对路径和配套目录，不要通过删除日志或标记绕过检查。

## 9. 常用命令

| 命令 | 权限等级 | 作用 |
|---|---:|---|
| `/cdp screen` | 无额外等级要求，限玩家执行 | 打开背包界面 |
| `/cdp update` | 2 | 重读筛选并同步在线玩家配置 |
| `/cdp distribute [target]` | 2 | 强制发放当前预设；省略目标时发给所有在线玩家 |
| `/cdp map list [type]` | 2 | 列出模式，或列出指定模式的地图 |
| `/cdp map delete <type> <map>` | 2 | 提交地图删除请求 |
| `/roomforceend <mode> <map>` | 2 | 强制结束当前轮次并处理恢复 |
| `/cdp map endtp show <map>` | 3 | 查看结束点；不同模式同名时提示歧义 |
| `/cdp map endtp set` | 3 | 用执行位置覆盖所有支持结束点的已有地图 |
| `/cdp map migrate check` | 4 | 检查迁移计划与冲突 |
| `/cdp map migrate confirm` | 4 | 执行迁移 |

命令中的地图名建议统一用双引号包住，例如 `/roomforceend frontline "训练场 A"`，避免中文、空格或特殊字符导致参数解析失败。`/cdp mode debug ...` 和 `/cdp test` 也保留，用于诊断；完整参数和权限见 [项目概览](README.md)。

## 10. 本地构建与验证

本仓库是独立主模组 Gradle 工程，不会自动发现、编译或打包相邻的 Zombies 附属源码。附属应在自己的仓库构建，并按附属说明开展联合开发。

仓库包含 Gradle Wrapper 和构建脚本。安装 JDK 17 后，在仓库根目录运行以下命令。首次构建会下载本机尚未缓存的 Gradle 和构建依赖。

```bash
bash ./gradlew build
bash ./gradlew verifyMainOnlyDistribution
bash ./gradlew runClient
bash ./gradlew runServer
```

以上是 Linux／WSL 的写法。Windows 命令提示符使用 `gradlew.bat`，PowerShell 使用 `.\gradlew.bat`，任务名和参数相同。常规构建产物位于 `build/libs/`，开发运行目录为 `run/`。

`verifyMainOnlyDistribution` 生成并校验主模组发行包及内置的 Modern UI。安装到游戏时，使用 `build/distributions/codpattern-main-<版本>/codpattern-<版本>.jar`。

LR Tactical 默认只加入编译依赖，不加入开发运行环境。需要测试 LR 联动时显式启用：

```bash
bash ./gradlew runClient -PwithLrTactical=true
bash ./gradlew runServer -PwithLrTactical=true
bash ./gradlew runServer -PwithLrTactical=false
```

开发专服 `runServer` 加载与主包相同版本的 Modern UI 网络通道，使开发客户端可以连接。`runGameTestServer` 继续在没有 Modern UI 运行库的条件下测试公共代码。两种服务端任务请分别执行。

非专服开发运行会加入 Physics Mod 与 `tacz-addon`；专服、GameTest 相关入口会排除这些开发运行依赖。默认主模组验证入口为：

```bash
bash ./gradlew runMainCompatibilitySuite
bash ./gradlew runGameTestServer
```

需要独立 GameTest 运行目录时，可加 `-PgameTestRunDir=run-gametest`。这些入口验证主模组拥有的通用能力、FTL／TDM 与 PVP 行为，附属测试在附属仓库执行。

主模组兼容性检查包含地图默认值、改名及强制结束后的恢复检查。另行运行 `runMapStorageCompat` 可验证旧存档迁移。默认值和迁移测试会在临时目录中创建符号链接，需要系统允许此操作。

地图工具的专项检查可按需运行。界面逻辑与网络测试覆盖控制器、草稿及消息处理。相机操作、界面布局、联机冲突和实际对局仍需在隔离的游戏目录中验证。

```bash
bash ./gradlew runMapCatalog runMapCatalogWire runMapAdminController runMapTeleportController
bash ./gradlew runDeploymentWorkspace runDeploymentCamera runCreationDraft runCreationWire
bash ./gradlew runPointDraft runDeploymentUpload runDeploymentFixtures
```

发行包不包含 GameTest 类和测试结构。要在 Forge 正式运行环境中测试改枪流程，请单独运行 `buildGameTestJar`，再按[改枪验收说明](../tools/refit-runtime/README.md)准备隔离的测试目录。
