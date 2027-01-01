### v0.0.1
* 摸鱼。

### v0.0.4a
* 加入了按钮声音。
* 修复了偶现界面打不开的情况。

### v0.0.5a
* 增加了按钮悬停高亮的功能。

### v0.0.6a
* 现在背包可于局内实时切换。

### v0.0.9a
* 实现了武器选择系统。
* 增加了背包局内修改功能。

### v0.1.1a
* 增加了通过配置文件控制装备发放范围的功能。
* 增加了通过选择是否向特定tag玩家发放的功能。
* 增加了在按钮上显示武器名称的功能。
* 重构部分屎山。

### v0.1.2a
* 解决FlatColorButton空指针异常的致命错误。

### v0.1.4a
* 实现了枪包命名空间的显示。
* 枪械分发，背包控制与修改，武器修改现在全部交由服务器处理。

### v0.1.6b
* 添加了自定义分配子弹的数量的功能。
* 兼容服务端，优化代码结构。
* 现在需要对tacz模组进行强制依赖。

### V0.1.8b
* 添加了对背包选择界面的悬浮提示

### v0.1.9b
* 现在可自定义初始化背包与添加自定义背包

### v0.2.0b
* 添加了即时分发背包的命令，优化代码结构

### v0.2.5r
* 优化发包逻辑，优化同步逻辑，重构部分network代码，降低发包量
* 修改了配置文件的保存位置，更加灵活
* 增加了玩家进入服务器自动同步的功能
* 增加了加载武器资源交由同步后的客户端缓存
* 增加了玩家复活时装备武器的速度
* 增加了管理员对所有在线玩家即时同步配置文件的命令
* 优化背包gui界面布局，减少错位可能性
* 修复了玩家在独立服务器环境中修改背包偶现失效或延迟生效的问题

### v0.2.6r
* 为打开背包添加了gui按钮

### v0.2.6r - hotfix
* 彻底修复首次打开背包配置界面并点击添加背包按钮时没有反应的bug
* 修复修改指定背包武器并退出到背包配置界面时未及时正确显示修改对应武器的bug（实际已修改）
* 修复客户端非首次连接独立服务器时并试图打开背包配置界面时出现崩溃的情况

### v0.2.7r
* 这个版本死了

### v0.2.8r
* 优化部分gui外观，提升性能
* 增加了对背包枪械编辑并保存配件的功能
* 增加了对背包的删除，复制，重命名的功能

### v0.2.9r
* 这个版本死了喵

### v0.3.0r
* 基本兼容LR Tactical模组物品，新增刀具与投掷物
* 优化了部分gui

### v0.4.0b
* 项目代码大规模重构
* 兼容fpsmatch，基本实现死斗流程，增加房间系统
* 适配物理模组mob系统
* 优化枪械分发方式，优化配件储存方式
* 实现本地化

### v0.4.1b
* 修复独立服务器环境下的客户端类加载崩溃问题，优化网络包的客户端隔离逻辑

### v0.4.2b
* 修复部分情况下计分板失效的问题

### v0.4.3b
* 增加了在服务端通过枪包命名空间筛选枪械的功能
* 提升服务端-客户端数据同步的稳定性
* 解决/cdp部分命令失效的问题

### v0.4.5b
* 增加了更多结算画面，包括mvp与总览
* 修复了玩家死亡模型异常上跳的问题

### v0.4.5b-fix
* 修复了c-s环境中配件修改界面中无法卸下配件的问题

### v0.4.6b
* 增加了局内敌我标识与敌方血条显示
* 增加了敌方标识样式与判定参数的配置项
* 优化了TaCZ爆头倍率兼容逻辑

### v0.4.7b
* 优化了房间加入，选边与状态同步逻辑
* 调整了复活无敌时间
* 修复了部分情况下的友伤判定异常

### v0.4.8b
* 优化了团队竞技房间界面布局与交互逻辑
* 增加了统一提示弹窗，完善房间内状态提示
* 优化了房间切换，准备与操作反馈

### v0.5.0b
* 大幅优化了背包与武器选择界面的布局
* 优化了长文本与小屏幕下的gui显示效果
* 优化了按钮动效与武器预览区域的表现

### v0.5.1b
* 为背包系列gui与房间系统gui增加了固定文字缩放策略
* 优化了不同gui scale下背包界面与房间界面的文字显示效果
* 修复进入背包重命名界面后需要先点击输入框才能输入的bug

### v0.5.2b
* 进一步统一背包、武器配置与 TDM 房间界面的固定文字缩放与省略策略，改善不同 GUI Scale 下的可读性。
* 重构 TDM 房间列表、信息面板与玩家列表的布局与尺寸逻辑，优化小屏幕与低分辨率下的显示层次。
* 优化背包卡片、操作按钮与武器预览的文本渲染，减少长文本溢出与错位。

### v0.5.3b
* 新增 TDM 局内击杀播报，支持显示击杀者、被击杀者与武器图标/物品图标。
* 房间或对局上下文中会过滤原版死亡消息，减少聊天栏刷屏，统一战斗信息到 HUD。
* 为误杀或自灭场景补充专用文案与回退显示逻辑，完善播报同步。

### v0.5.5b
* 全面补齐界面、提示、错误信息与系统消息的本地化资源，减少硬编码文本。
* 新增 `ja_jp` 与 `zh_tw` 语言文件，并完善 `zh_cn` 与 `en_us` 的缺失文本。
* 默认背包名、背包复制后缀、装备提示等内容现支持随语言自动本地化。
* 优化击杀播报的行高、间距、背景渐变与文本比例，提升 HUD 观感与信息密度。

### v0.5.6b
* 重构服务端存档下的配置目录结构，简化，统一整理背包规则与 TDM 规则的保存位置
* 将背包配件预设直接并入背包配置，不再单独生成预设文件

### v0.5.7b
* 增加局内呼吸回血机制，默认受伤后 6 秒开始回血，回血期间再次受伤会重新计时，新增团队竞技回血延迟与回血速度配置项
* 调整击杀播报布局

### v0.5.8b
* 优化统一房间系统界面布局交互

### v0.5.9b
* 增加武器黑名单配置
* 增加配件黑名单配置，并在背包改枪流程中对黑名单配件做安装过滤与保存拦截
* 全局禁用 TaCZ 原生改枪界面，统一改为使用 COD Pattern 背包改枪流程

### v0.6.5b
* 迁入并整合 FPSM 核心、地图工具与复活点工具，地图与对局流程现可由模组内部统一维护
* 增加 `frontline` 与 `teamdeathmatch` 双模式支持，战术团队竞技加入动态复活点候选与出生安全校验
* 增加 `/cdp map` 地图管理命令链，支持地图创建删除、出生点管理、结束传送点设置与持久化保存
* 优化房间加入、离开、选边、观战回战斗、房间列表与玩家名单同步逻辑，并重构房间界面交互
* 调整局内 HUD 与对局表现，优化击杀播报、结算显示、敌我高光与敌方血条规则
* 增加房间内饱食度锁定机制与配件黑名单配置，改枪流程会拦截黑名单配件并彻底屏蔽 TaCZ 原生改枪界面

### v0.6.7b
* 增加动态复活点合并能力。
* 开始投票前会强制检查地图是否已配置 `endtp`，缺失时会直接阻止开局并提示管理员先补配置。

### v0.6.9b
* 重绘敌方血条表现

### v0.6.10b
* 优化出生点与结束传送点。
* `/cdp map endtp set` 改为直接使用命令执行位置与朝向，批量写入全部地图，不再要求输入地图名。

### v0.6.12b
* 优化血条显示，敌我识别等显示内容
* 为投掷物加入快捷键（默认未指定），现在lr的投掷物会被发放于特殊物品栏，长按可进行投掷动作
* 复活点工具和命令为动态复活点新加入“合并复活点功能”，即为当前地图双方的动态复活点设置目前设置的所有动态复活点的并集
* 修复部分已知问题

### v0.6.13b
* 优化团队竞技流程，增加准备阶段锁定、死亡黑屏与回合提示
* 增加模式选择界面与模式预览图，优化房间界面
* 优化TaCZAddon兼容与背包改枪流程
* 优化局内 HUD、倒计时音效与原版HUD屏蔽
* 修复部分已知问题

### v0.8.6b
* 重构模式注册与房间系统，统一模式扩展、地图编辑与数据同步接口
* 将僵尸模式拆分为独立附属模组，主模组保留团队竞技与战术团队竞技，可单独构建与运行
* 增加地图管理工具，支持查看地图信息、重命名、删除与强制结束对局
* 统一地图创建、复活点与区域编辑的工具操作，移除对应的旧编辑命令
* 增加图形化结束传送点设置，支持单张地图编辑与新建地图默认结束点配置
* 统一地图与规则的存档目录，增加旧地图存储检查与手动迁移命令
* 完善强制结束、玩家状态恢复与实体清理流程，支持离线玩家重新登录后继续恢复
* 优化地图删除流程，先结束对局并恢复、移出成员，再归档地图，增加删除进度查看、重试与取消
* 重写项目说明、操作指南与常见问题，同步至当前版本

### v0.9.0b · 自 v0.8.8b 以来 / Since v0.8.8b

#### 中文

- 重做大厅和房间界面，更新四种语言的文案。
- 房间详情随窗口宽度展开。统一背包与选枪页的卡片排布和返回按钮位置，武器列表支持平滑滚动。
- 选择背包与编辑背包之间增加双向过渡，切换期间屏蔽操作以避免误触。
- 支持最多 12 套五槽背包，旧背包自动迁移。
- TaCZ 改枪取消超时，配件列表支持分页，连续换装和调色按顺序保存。
- 优化了两个团队竞技模式的结算 UI。

联机时请同步更新客户端与服务端。

#### English

- Redesigned the lobby and room screens and updated translations in four languages.
- Room details now use the available window width. Loadout and weapon selection screens share a card layout and back button position, and weapon lists scroll smoothly.
- The loadout overview and editor now animate in both directions and ignore input during the transition to prevent accidental selections.
- Save up to 12 five-slot loadouts. Existing loadouts migrate automatically.
- TaCZ gunsmith sessions no longer time out. Attachment lists are paginated, and attachment swaps and laser color edits save in order.
- Improved the match results UI for Frontline and Team Deathmatch.

For multiplayer, update both the client and the server.

### v0.9.3b

#### 中文

- 从背包编辑页进入军械改造。选择左侧槽位时，镜头平滑移向对应的安装位置。
- 配件候选列表支持平滑滚动。首项「无配件」可卸下当前配件，悬停候选时，简易和详细面板直接显示相对当前装配的属性差值。

#### English

- Open the gunsmith from the loadout editor. Selecting a slot on the left moves the camera smoothly to its mounting point.
- Scroll through compatible attachments or choose “No attachment” at the top to remove the fitted one. Hover over an option to see how its stats compare with the current loadout in either the compact or detailed view.

### v0.9.4b

#### 中文

- 修正选配件后回到槽位页的行为。编辑背包时，左侧背包列表改为只读，避免误切换。
- 调整 TDM 动态复活点的距离权重，从评分最高的最多十个可用点中随机选择复活位置。

#### English

- Fixed returning to the attachment slots after selecting an attachment. The loadout list is read-only while editing to prevent accidental switches.
- Adjusted distance weights for dynamic TDM spawns. Respawns are chosen at random from up to ten of the highest-scoring valid points.

### v0.9.5b

#### 中文

- 前线和团队死斗加入受伤方向提示。附属可使用内置提示，也可为自定义伤害来源提供方向。

#### English

- Added directional damage indicators to Frontline and Team Deathmatch. Addons can use the built-in indicator and supply directions for custom damage sources.

### v0.9.6b

#### 中文

- 将玩家屏幕特效和本机玩家状态栏提取为可供其他玩法复用的绘制组件。

#### English

- Made player screen effects and the local player status HUD reusable by other modes.

### v0.9.7b

#### 中文

- 提供可独立复用的武器与弹药 HUD 卡片布局。

#### English

- Added a reusable weapon and ammo HUD card layout.

### v0.9.8b

#### 中文

- 开放共用房间页的开始投票按钮规则。附属可根据房间状态调整按钮的可用性与提示。

#### English

- Addons can control the availability and tooltip of the start-vote button in the shared room screen based on room state.

### v0.9.9b

#### 中文

- 统一返回与军械改造按钮的快捷键提示样式。

#### English

- Unified the keyboard shortcut styling for the back and gunsmith buttons.

### v0.9.10b

#### 中文

- 新增默认关闭的小地图 HUD。玩法模组可开启地图、提交标记并注册自定义标记类型。

#### English

- Added a minimap HUD that is off by default. Gameplay mods can show it, submit markers, and register custom marker types.

### v0.9.11b

#### 中文

- 统一房间开局申请、逐房调度和对局恢复流程。服务端防止同一局重复开局，并隔离单个房间的故障。

#### English

- Unified room start requests, per-room ticking, and match recovery. The server guards against duplicate starts for the same match and isolates failures to the affected room.

### v0.9.12b

#### 中文

- 前线和团队死斗的投票开局与直接开局共用一次部署，并接入统一的开局和结算流程。

#### English

- Frontline and Team Deathmatch now use the same deployment path for voted and direct starts, with shared match start and results handling.

### v0.9.13b

#### 中文

- 房间状态和操作按本次入房的成员身份、局次和消息顺序校验，避免旧房间或旧对局的数据干扰当前界面。联机协议升级至 `19`。

#### English

- Room updates and actions are checked against current membership, match, and message order so stale updates do not affect the current room screen. Updated the network protocol to `19`.

### v0.9.14b

#### 中文

- 修复同批房间状态更新误关闭搜摧附属投票弹窗的问题，按收到的顺序应用已通过校验的房间数据。

#### English

- Fixed the Search and Destroy addon's vote dialog closing when room updates arrived in the same batch. Validated room updates are applied in arrival order.

### v0.9.15b

#### 中文

- 修复房间成员重连后首次请求完整名册时的同步问题。

#### English

- Fixed synchronization of the first full room roster requested by a reconnecting member.

### v0.9.16b

#### 中文

- 前线和团队死斗的房间页根据服务端状态更新准备、换队与投票操作的可用性。

#### English

- Frontline and Team Deathmatch room screens now use server state to determine whether players can ready up, switch teams, or vote.

### v0.9.17b

#### 中文

- 前线和团队死斗在开始投票通过 5 秒后传送，再准备 15 秒后开战。客户端与服务端在两个倒计时阶段均禁止开火。
- 移除这两个模式开场时左下角的模式名。

#### English

- Frontline and Team Deathmatch teleport players five seconds after a start vote passes, followed by 15 seconds of preparation. Both client and server block firing during both countdowns.
- Removed the mode name from the lower-left corner during the opening sequence in both modes.

### v0.9.18b

#### 中文

- 服务端统一处理换房。目标房间通过检查后显示可取消的 3 秒倒计时，提交后的换房恢复可以在玩家重新上线后从已记录的步骤继续。
- 联机协议升级至 `20`，客户端与服务端需同步更新。

#### English

- The server manages room transfers. Once the target room passes validation, a cancellable three-second countdown starts. If a committed transfer is interrupted, recovery can resume from the recorded step when the player reconnects.
- Updated the network protocol to `20`. Update both client and server.

### v0.9.19b

#### 中文

- TaCZ 原生改枪在房间外、候场和开局投票期间可用，从开局倒计时开始到结算完成期间关闭。背包预设通过「军械改造」编辑。
- 调整敌方头顶血条的位置与尺寸。普通视锥判定默认为 8 tick，烟雾遮住视线时需连续观察 80 tick。

#### English

- TaCZ's native refit screen is available outside rooms, while waiting, and during start votes. It closes when the start countdown begins and becomes available again when players return to the waiting phase or leave the room. Use the gunsmith to edit loadout presets.
- Adjusted the position and size of enemy health bars. Detection in the focus cone takes eight ticks by default. Smoke obscuring the line of sight requires 80 ticks of continuous focus.

### v0.10.0b

#### 中文

- 主模组发行 JAR 内置 Forge 版 Modern UI `3.12.0.1`。构建任务 `verifyMainOnlyDistribution` 生成并校验发行包。
- 统一背包、选枪和军械改造界面的缩放与卡片布局。选枪列表可显示五张完整卡片，两个道具按钮对齐到装备卡的左右边缘。
- 调整军械改造的枪模透视与面板绘制层级。缩放后「展开数据」按钮仍显示完整文字，控件在实际显示的位置响应点击。

#### English

- The main mod's distribution JAR bundles Modern UI `3.12.0.1` for Forge. Run `verifyMainOnlyDistribution` to build and verify the distribution.
- Unified scaling and card layout across the loadout editor, weapon picker, and gunsmith. The weapon list fits five complete cards, and the two equipment buttons align with the left and right edges of the equipment card.
- Adjusted the gunsmith's weapon perspective and panel layering. After scaling, the stats toggle keeps its full label, and controls respond to clicks where they are drawn.

### v0.10.5b

#### 中文

- 在「军械改造」中悬停候选配件或用键盘移动焦点，模型和属性对比会同步预览。移到「无配件」可预览卸下效果，当前装配保持不变。
- 调整背包和改装界面的配色、边框与详情布局，区分选中、鼠标悬停和键盘焦点。改装详情新增枪械介绍。
- 冲锋团队竞技和战术团队竞技的 HUD 按目标分数显示双方进度。结算背景淡入更缓，比分区域保留更多留白。
- 附属模组可在服务端调用 [`forceVictory(teamName)`](GUIDE.md#附属模组指定胜方)，让指定阵营立即获胜。玩家和观战者都会看到对应结果。战绩 JSON 用 `winnerTeam` 记录胜方，`terminationReason` 为 `FORCED_VICTORY`，实际比分和玩家统计保持不变。
- 使用指定胜方功能时，请将服务端和客户端同步更新至 `0.10.5b`，旧客户端仍会按比分显示胜负。

#### English

- Hover over an attachment or focus it with the keyboard to preview the model and stat changes together in the gunsmith. The empty slot option previews removal without changing the current loadout.
- Updated colors, borders, and detail panels in the loadout editor and gunsmith. Selection, hover, and keyboard focus now have distinct visual cues. The gunsmith also displays weapon descriptions.
- The Frontline and Team Deathmatch HUD shows each team's progress toward the score limit. The results backdrop fades in more gradually and leaves more space around the scores.
- Server addons can call [`forceVictory(teamName)`](GUIDE.md#附属模组指定胜方) to award an immediate win. Players and spectators see the result. The JSON export records the winning side in `winnerTeam` and sets `terminationReason` to `FORCED_VICTORY`, preserving the actual scores and player stats.
- Update both server and clients to `0.10.5b` when using this feature. Older clients still determine the winner from the scores.

### v0.11.0b

#### 中文

- 冲锋团队竞技和战术团队竞技在正式对局中显示场地小地图。结束对局或退出房间后，小地图自动关闭。
- 减少空房间轮询、重复的大厅同步和未变更数据的写盘。改进断线重连、换房和对局结束时的状态恢复。
- 补齐四种语言的工具界面、地图管理和命令反馈文本。

#### English

- Frontline and Team Deathmatch now show a minimap during active play. It closes when the match ends or the player leaves the room.
- Reduced idle room polling, redundant lobby updates and writes of unchanged data. Improved player state recovery after reconnects, room transfers and match endings.
- Completed translations for editing tools, map management and command feedback across all four supported languages.

### v0.11.1b

#### 中文

- 地图管理工具使用 Modern UI。搜索与详情、改名、单图结束传送、全局默认值、强制结算、删除确认和恢复进度集中在同一界面。
- 新增地图部署仪。可在真实世界中用自由飞行、正交俯视或第一人称预览检查 FTL／TDM 地图。支持建图、调整范围、分队编辑点位、合并 TDM 动态候选点、撤销和重做。
- 切图前暂存本地草稿。保存时按当前地图复核范围和各队图层，遇到越界、冲突或恢复问题时保留输入并提示处理。
- 管理和部署各有一个默认未绑定的快捷键。旧建图和出生点物品保留 ID、模型与 NBT，主手持有并按 `Ctrl + 右键` 可打开对应部署流程。见[使用指南](GUIDE.md#5-创建地图与配置复活点)。
- 主包包含[部署 API 扩展](DEPLOYMENT-API.md)，支持附属模式的多锚点对象、批量保存和设施归属校验。修复空闲地图改回原名时的冲突，改名回滚时保留外部同名文件。
- 主协议保持 `26`，部署扩展协议为 `1`。客户端和服务端请同步更新。旧 `0.11.0b` 有多种构建，附属应继续检测可用接口。

#### English

- Map Management now uses Modern UI for search, details, renaming, map and global end destinations, Force End, deletion confirmation and recovery progress.
- The Map Deployment Tool supports live free flight, a top-down orthographic view and first-person spawn previews. Create FTL and TDM maps, resize them, edit team spawns, merge TDM candidates, and undo or redo changes.
- Switching maps preserves local drafts. Review bounds and team layers together before saving a map. Out-of-bounds points, conflicts and pending recovery can block a save.
- Management and Deployment have separate, initially unbound shortcuts. Legacy tools keep their item IDs, models and NBT. Hold one in the main hand and press `Ctrl + right-click` to open the corresponding deployment workflow.
- The [deployment API](DEPLOYMENT-API.md) supports multi-anchor objects, batch saves and facility ownership checks for addon modes. Idle maps can reclaim their former names. Rename rollback preserves unrelated files with the same name.
- The main protocol remains at `26`. The deployment extension uses protocol `1`. Keep client and server builds in sync. Addons should check API availability because earlier `0.11.0b` builds differ.

### v1.0.0

#### 中文

- 背包、改枪、房间、地图部署和战斗 HUD 改用 Modern UI 画布。新增投票窗口及比赛提示。
- 队友高光改为蓝名和蓝点。队友在视野内且无遮挡时，连续观察 3 tick 后显示蓝色血条。敌方血条默认在中心 30° 内观察 3 tick、外围至 75° 观察 8 tick 后显示。
- 掉血后，浅色损失段停留 3 tick，再用 8 tick 收回。受击时屏幕边缘短暂泛红。生命值不高于 35% 时，画面随呼吸轻微变暗，回血后渐亮。
- 旧版 `CombatMarkerWorldRenderer` 静态绘制方法已移除。依赖这些方法或注入其实现的附属需要适配。主协议保持 `26`，部署扩展协议保持 `1`。

#### English

- Loadouts, gunsmith, rooms, map deployment and the combat HUD now use the Modern UI canvas. Added a voting dialog and match notices.
- A blue name and dot replace the teammate outline. A clear view for 3 ticks reveals the blue health bar. By default, enemy bars appear after 3 ticks within 30° of the crosshair or 8 ticks in the outer cone up to 75°.
- All health bars hold the lost portion for 3 ticks and retract it over 8 ticks. Hits briefly tint the screen edges red. At or below 35% health, the screen dims gently with each breath and brightens on recovery.
- Addons that call or inject into the removed static methods of `CombatMarkerWorldRenderer` need updates. The main and deployment protocols remain at `26` and `1` respectively.

### v1.0.1

#### 简体中文

- 附属统一接入地图部署仪和部署按键，移除附属专用工具绑定、预览和直接部署 API。保留内置 V1 物品、管理界面和主协议 `26`。部署通道与目录次版本均升至 `2`。
- 工作台支持受限内容页、房间和元素跳转、场景选点、独立回执和返回后重读。脚下证明限定实际采样，旧图成对区域可按声明逐项修复。
- 顺序区域支持分区编号及同高双角的额外一格预览和边界校验。地图管理可在确认后清除单图结束点。
- 保护外部修改过的结束点和被替换的设施。区块记录设施失效位置，拒绝用旧归属自动删除原样重放的方块。附属同步玩法状态前可核对实物，避免修改外部替换的设施。已归属的设施缺少注册时会在读档阶段提示恢复配套附属。
- 管理操作会核对运行时与磁盘定义，避免刷新后覆盖外部修改。临时方块清理可在保留归属期间确认区块已写入。
- 内容页只允许图内取点时，管理员点到图外会看到范围提示，可以直接重试。服务端仍会拒绝伪造的命中和已失效的授权。
- 升级前须在原版本下处理未决事务、停服并完整备份。主包和附属同步更新，旧附属物品及其 NBT 不自动迁移。僵尸两版互斥。见[升级说明](DEPLOYMENT-RECOVERY.md)。

#### English

- Addons now use the shared deployment item or key. Removed dedicated addon tool bindings, preview hooks and direct deployment calls. Built-in V1 tools and map administration remain available. The main protocol stays at 26. The deployment channel and handshake minor version are both 2.
- Added scoped content pages, server-checked picking, stable selection on return and guarded repair of paired legacy zones.
- Map-only content picks now show a bounds error for a verified hit outside the map. Administrators can retry on the same target. The server still rejects forged hits and expired grants.
- Ordered areas support localized numbering and an optional extra block above flat selections. Map administrators can confirm removal of a single map’s exit point.
- Management checks the live map against the saved definition, even after a refresh. Runtime updates can check for physical replacements before changing a block, including an identical replacement. Cleanup can verify that a removed block is absent on disk before releasing its recovery record.
- Complete pending transactions on the original release, stop the server and back up the full world before upgrading both sides together. Retired addon items and their NBT do not migrate automatically. Install only one Zombies variant.

###### _**注意：0.5.5b 与其旧版本配置文件不再适用于新版本，需要手动移除，否则有可能导致崩溃。自 0.6.5b 及以后版本起，不再需要安装 fpsmatch 模组作为前置依赖。**_
