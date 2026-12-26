# 独立部署 API 测试模组

此目录可单独复制到其他位置。使用 JDK 17、Gradle 8.8、Forge 47.4.0 与完整主模组分发 JAR。项目不读取主仓 Java 源码、测试类或开发构建输出。首次构建需下载 Forge 和 Parchment 依赖，缓存齐全后可加 `--offline`。

在本目录执行以下 PowerShell 命令。通过主仓包装器构建时可将 `gradle` 改为 `..\..\..\..\gradlew.bat`。

```powershell
$candidate = 'D:\isolated\candidate\codpattern-0.11.0b.jar'
$original = 'D:\isolated\original\codpattern-0.11.0b.jar'
gradle build "-PmainJar=$candidate" "-PbaselineJar=$original"
```

`mainJar` 提供当前接口。`baselineJar` 指向原始 0.11.0b，单独编译 Forge 入口，并运行 `verifyBaselineBootstrap`，用旧包和重混淆后的夹具在独立 JVM 验证降级分支。省略此参数时全部代码按 `mainJar` 编译，跳过最低版本链接验证。该验证不覆盖 Forge 发现、网络握手或实际游戏操作。

只在隔离客户端与专服使用 `build/libs/deployment-fixture-1.jar`。两端各装一份主模组及其正常运行依赖。同名原包和候选包分目录存放，每个实例只保留一份主包。原包上日志应包含 `V1 host, optional practice module disabled`，不会加载可选桥。请勿将夹具放入正式分发目录。

支持 V2 的客户端与专服安装同一夹具后，管理员可手持烈焰棒，潜行并右击空中或方块，打开仅能访问训练场的专用入口。主副手均可，副手使用时请保持主手为空。绑定 ID 为 `deployment_fixture:practice_tool`。同类物品换槽、改动 NBT、切换维度或失去权限会使授权失效。

## 编辑与校验样本

训练场专供编辑测试，不接受玩家入场。可以保存尚未布置完毕的地图。攻守两种角色各有出生点、具名区域至少两个时，摘要显示部署已就绪。部署就绪只表示满足样本的开局校验。

- `entry.attack/defend` 各容纳 32 个点，`roster.red/blue` 各 64 个。共享候选 `reserve.shared` 容纳 128 个，未设置与显式清空分别保存。`wave` 演示权重和资源键，`target` 与 `power` 各限一个。
- `sector` 允许同高度双角，按单层处理。`volume` 的 A、B 两个位置要求双角高度不同。同类区域的水平投影不可重叠。重排和改名均保留 ID。
- `device` 需填价格和关联区域 ID，可附加两列价格表，例如 `["1","50","2","110"]`。等级从 1 至 64 严格递增，费用为 0 至 100000 的整数。`barrier` 同时保留两个边界锚点、一个操作点及关联区域列表。
- `patrol` 是有序巡逻路线。`checkpoint` 由左右立柱定位，支持标签、可选标记和后续检查站列表，演示非战斗用途。

样本读取 `layout` 内的图层，无此键时读取旧版根级图层，写回保持原结构。每个图层按作用域存储记录数组。未带 ID 的记录按修订、图层、作用域和原序号生成临时身份，编辑或新增引用时持久化。隐藏的 `windows` 可含 `pos`、`first`、`second`、`use` 和 `target`，缩图与删除引用时会检查。仅服务端保留隐藏记录、独立规则和未知字段。

`PracticeEditTest.main` 在开发映射环境验证两种存档结构、各图层读回、显式清空、身份、引用、隐藏数据与错误定位。它独立于旧包链接检查，不进入夹具 JAR。
