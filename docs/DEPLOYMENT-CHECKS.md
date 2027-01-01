# 部署 API 隔离检查

在 JDK 17、Minecraft 1.20.1、Forge 47.4.0 的独立工作目录运行。记录 Wrapper 版本、实际 JVM、Git 基线和差异，复制原完整分发与双摘要作为对照。不要让对照组引用可变的构建输出。旧图母本保持只读，每个场景从独立副本起步。只有同一重启场景可重复使用原测试路径。

```powershell
.\gradlew.bat runDeploymentApiCompat runDeploymentHandshake runDeploymentFrames runDeploymentPayload
.\gradlew.bat runDeploymentDelta runDeploymentStaging runDeploymentUpload runDeploymentFixtures
.\gradlew.bat runElementDraft runElementProjection runDeploymentComponents runDeploymentWorkspace runDeploymentCamera
.\gradlew.bat runDeploymentBaselineProbe runFullCompatibilitySuite --continue
.\gradlew.bat build verifyMainOnlyDistribution deploymentFixtureJar verifyDeploymentSafety verifyDeploymentFixtureIsolation
$dir = 'build/deployment-qa/' + [Guid]::NewGuid().ToString('N')
.\gradlew.bat runGameTestServer "-PgameTestRunDir=$dir"
$dir = 'build/deployment-qa/' + [Guid]::NewGuid().ToString('N')
.\gradlew.bat runGameTestServer -PwithDeploymentFixture=true -PmeasureDeploymentFixtures=true "-PgameTestRunDir=$dir"
```

检查 `runMapDefaultsCompat` 和 `runMapStorageCompat` 的退出码以及部署安全检查有无跳过链接用例。Windows 无创建链接权限时保留原始失败记录，在支持符号链接的隔离环境复跑相同断言。专服核对 `PASS runtime sync`，覆盖原样替换、维修恢复、空气、未加载区块、越界和非服务端线程。确认启用 `codpattern` 命名空间并记录实际发现数和失败数。性能组至少核对外部 V2 的一次发布和三次过期、T09、T11、四次 T15 与 36 行 P05 combined。内容页的全局、房间、元素、撤权、回执、受控取点和拒绝数单列。

不同运行任务使用独立工作目录，单个 checkout 串行编译。开发夹具用 `-PwithDeploymentFixture=true`，GameTest 指定新的 gameTestRunDir，runClient 和 runServer 各指定不同的 deploymentRunDir，均位于 build/deployment-qa 下。生产验收用[独立工程](../src/test/fixtures/deployment-addon/README.md)的重混淆产物。移除后更换隔离目录。任何工具不得指向用户的游戏安装或真实存档。

在独立目录只依赖候选完整 JAR 构建示例，先启动集成服，再用独立 TCP 客户端和专服检查双端重混淆包。新端和旧端反向测试主协议与扩展通道。升级组合必须另查加载前拒绝。用主包、主包加示例、卸载示例和重装示例依次核对注册数、旧图语义和附属文件。仅看到 Gradle 返回 0 不能代替完成标记、授权记录、地图回读、关服保存统计及实际截图。

| 项目 | 必须保留的证据 |
|---|---|
| T01、T02、T16 | 注册冲突、独立完整分发编译、旧组合拦截及新候选加载、双方互换的 TCP 登录、单装卸载、协议样本和打包检查 |
| T03、T04 | 权限与物品变化、会话、分页和上传边界、伪造包、超时释放 |
| T05、T06 | 空目录创建、失败回退、分区统计、结束点和管理进度 |
| T07、T08、T09 | 命中复算、身份与引用、未知字段、最终边界、实例、计分板、小地图 |
| T10、T11、T12、T13 | 断点前后像、重复重启、外部修改、并发、断线、资源生命周期 |
| T14、T15 | 四语分辨率截图、完整编辑流程、原玩法结算与恢复 |
| P01、P02、P03 | 空闲预热与计时、目录分档、实际渲染拾取和帧时间 |
| P04、P05、P06 | 报文与本地写入、并发保存耗时、关闭切服和内存释放 |

先在磁盘新增、删除或移动结束点，再刷新详情。验证设置、清除、改名均拒绝覆盖，保存回调前的二次外改也应保留。确认临时方块清理时，模拟未刷盘及外来方块占位，核实未加载区块不被加载。卸载测试另从实际区块读取所有受管坐标、类型及朝向。

内容选点先取消一次，再申请新目标。在同一目标下分别发出伪造命中、错误目标和真实越界命中。前两次应拒绝，第三次应显示范围错误。确认越界时没有成功回调，随后在图内重试，核实回调的实际方块坐标和原授权。全过程不应增加 FEET 凭据。用专服明确定位隔离测试玩家，避免登录恢复传送改变测试前提。

管理端单独验证清除单图结束点前的确认、失权、冲突、重复请求和全局文件不变。等高 BOX 在上边界处验证额外一格，检查同点、反向双角、缩放、重排及四语编号。原始双角不得在保存中被替换为有效体积。

每个项目分别记基线、候选、样本数、失败及未测路径。内嵌连接只能证明 Forge 通道判定。模拟管理员、控制器和编解码器测试须与真实联机、渲染和对局分开记录。

## V2 专项

```powershell
.\gradlew.bat runDeploymentApiCompat runDeploymentFrames runDeploymentPayload runDeploymentDelta runDeploymentStaging
.\gradlew.bat runElementDraft runElementProjection runDeploymentComponents runDeploymentWorkspace
$dir = 'build/deployment-qa/' + [Guid]::NewGuid().ToString('N')
.\gradlew.bat runGameTestServer -PwithDeploymentFixture=true -PmeasureDeploymentFixtures=true "-PgameTestRunDir=$dir"
```

检查日志里有 `PASS external V2`、`PASS T09`、`PASS T11`、四次 `PASS T15` 和 36 行 `P05 combined`。额外的投掷物用例只在安装 LR Tactical 的测试副本启用 `codpattern_throwables` 命名空间。仅检查 GameTest 进程退出值无法确认提供者有没有被发现。Windows 缺创建符号链接特权时，原样记录错误并在支持链接的文件系统重跑同一组断言。

组合负载只使用一次性世界。测试配置在消费者声明的费用文件之外注册 13 项索引，使主定义、归属清单和附加文件共达 16 项。按 1、64、256 个方块分别交替放置和移除，每 Tick 至多一次。每组前两次预热，余下十次按最近秩计算。各列单位为微秒，覆盖捕获与读盘、编码校验、资源计划、回执查询、日志准备、文件、世界、移交、复核和最终决策。第一个采样点在构造测试数据之后，最后一个在提交返回后，未包含输入排队、网络往返和完整游戏 Tick。确认每个变更文件只发布一次、读回一致且没有遗留写锁。首次恢复也要用相同的测量配置与资源注册表。

测量时保持机器负载、JVM、世界和磁盘条件可比。避免用会独占打开文件的监测程序读取事务目录。复现故障时保留全部日志、回执和原有世界路径，尤其注意迁移日志绑定了世界绝对路径。
