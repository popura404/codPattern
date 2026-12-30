# 构建、部署和附属依赖

保留 Java 17、Gradle Wrapper、映射和已锁定的依赖。使用干净检出构建。正式出包前核对 Git 提交、工作树和摘要。源码归档可用 `-PsourceRevision=<完整提交>`，缺少版本依据时标记为 unknown。默认不写入本机打包时间，如需记录统一时间可设置相同的 SOURCE_DATE_EPOCH（Unix 秒）。快照文件名仍保留本地日期。

`gradlew build` 生成单主包分发目录与独立的 `build/compatibility/<版本>/codpattern.json` 和 `codpattern.properties`，其中包括编译用版本、提交、完整重混淆 JAR 的 SHA-256 和 SHA-512。JSON 另含主协议、部署协议和能力。将两个清单与对应分发 JAR 放在同一个可信交付目录。核对交付方提供的摘要，清单本身不能证明来源。

在附属的独立检出中可以显式选择这份主包。将下面两个路径换成实际位置。

```powershell
.\gradlew.bat -I E:/projects/codPattern/tools/addon-host.gradle -PcdpBundle=E:/verified/cdp compileJava
```

脚本校验两个摘要、协议和主包版本，向当前构建传入主包路径与编译用锁定属性。保留附属源码中的运行最低版本、原始包测试和能力协商。未传脚本时附属沿用原有依赖。执行原生包专用测试（`-PtestOriginal`、`-PsndLegacyTest`、`-PbaselineGameTests`）时单独运行，省略 `-I` 和 `-PcdpBundle`，按附属原说明提供原生包与扩展包。主仓僵尸与 67 使用同一个模组 ID，应分开测试。

## 主包替换

先停服或退出客户端并备份实例。在主仓运行以下任务，检查预览路径和摘要后再部署。

```powershell
.\gradlew.bat previewSplitMainOnly -PmodsDir=E:/instance/mods
.\gradlew.bat deploySplitMainOnly -PmodsDir=E:/instance/mods
```

`buildAndCopyToMods` 使用相同的替换逻辑。旧主包备份保存在 mods 的同级目录 `.codpattern-backups`。混合声明、多个主包、链接和目标冲突会阻止替换。外部写入阻塞回滚时保留故障现场，停止实例，按输出目录和摘要核对后恢复备份。

## 验证

`gradlew runFullCompatibilitySuite --continue` 汇总主套件、存储迁移、分发夹具隔离和部署故障测试。存储与部分 GameTest 需要可以创建符号链接的环境。队伍、伤害方向、部署夹具各用独立的 build 子目录，同一套件续跑重启测试时可复用自己的目录。基线禁止加载上轮残留夹具。保留历史测试世界与事务记录的副本后再清理 build。另见[部署 API 专项测试](DEPLOYMENT-CHECKS.md)。

## 地图与房间

- 使用 `/cdp doctor` 查看模式模块、部署接口和工具公开的能力、模式存储锁、删除容量、未恢复玩家与实体、部署失败及会话失效统计。权限等级为 2。拒绝入队按请求计数，过期句柄按发生过拒绝的有效会话去重，写入失败只统计出队执行后的失败。会话失效分原因累计，这些统计随服务器关闭清空。能力表列出已注册的接口，每次读写仍受当前玩家、会话与权限校验限制。
- `/cdp doctor frontline "训练场 A"` 查询该名称的内存锁、删除阶段和恢复记录。查询不会创建房间代次、检查磁盘或修复存档。短横线表示没有查到该类锁，unloaded 表示服务未加载。两者均无法确认地图存在或允许编辑。报告仅在服务端主线程采集，不导出玩家名称、令牌、原始错误和 NBT。
- 删除队列最多 128 个未决请求，活动与最近完成的去重记录合计上限 4096。新记录自完成起保留七天，旧记录沿用创建时间。未决、恢复中或外部更改的记录不会按时间回收。仍使用 v1 文件。回退到仅允许加载 128 条记录的旧构建前，需要先核对记录数量与恢复状态。
- 目录每次刷新保留至多 30 秒的只读结果，每个服务端至多 32 份。结构变化或权限失效后需刷新。房间状态可能在翻页期间变化，详情和修改在服务器重新核对。
- 恢复时每名玩家先确认背包及回执，再确认传送、界面和标签。附属自定义动作各自保留检查点。任一批持久化失败会阻止后续批次。多人强制结束仍为同步操作。
- 测量目录开销可在隔离的 GameTest 目录使用 `-PmeasureCatalog=true`。压测按注册的内存地图计数，未覆盖大型落盘设施。多人恢复压测用 `-PwithTeamFixture=true -PmeasureRecovery=true` 并使用独立的队伍测试目录。

## 部署与 HUD

附属可在服务器线程调用 `DeploymentAccess.isCurrent(player, handle)` 判断句柄是否仍有效。支持旧包时先探测方法存在。查询不会续期或重授权限。旧读取接口仍会对失效句柄抛出异常。接到会话失效提示后，恢复权限并使用原工具重新打开原目标，检查草稿冲突和服务器修订再提交。写入结果未知时先查状态，避免重复提交。

若草稿大到无法编码，客户端会保留最近访问的四个超限目标的内存快照。再次进入原世界、原维度和原地图，授权后缩减编辑记录，确认能写入本地草稿。进入第五个超限目标可能淘汰最久未访问的快照，退出游戏会清空内存。旧磁盘文件保留，脚下定位凭据需要重录。

HUD 提供[可选占位查询和登记](HUD-LAYOUT.md)，已接入团队死斗，其他附属保持原有绘制行为。

## Modern UI 绘制与验证

地图管理使用 Modern UI 的 Fragment 和控件。主模组其余二维界面、冲锋团队竞技和战术团队竞技的 HUD 使用 `client/gui/modern` 下的 Modern UI 画布。游戏提供输入、焦点、坐标和字体测量，`CanvasText` 用 `ShapedText` 排版，`ModernLayer` 在渲染线程记录并提交 Arc3D 绘制指令。资源包重载时会清空图像和字形缓存。

在屏幕或 HUD 回调中通过 `UiCanvas.of(graphics)` 绘制，使用 `clipLocal` 裁剪局部坐标，使用 `enableScissor` 裁剪全局 GUI 坐标。两者都应在 `finally` 中调用 `disableScissor`。物品、TaCZ 三维模型和附属自定义绘制回调开始前调用 `UiCanvas.flush()`，保留叠放顺序。取消 Forge 覆盖层时需要主动提交，因为取消会跳过对应的 Post 事件。

在有桌面显卡的环境下运行 `gradlew runModernLayerSmoke`，通过隐藏的 OpenGL 窗口检查连续帧、窗口尺寸变化、文字、贴图、透明混合、裁剪和图形状态恢复。此任务独立于无头兼容性套件。游戏内重点检查背包切换与滚动、枪械预览、房间提示、部署点投影、受击指示、小地图和结算切换。
