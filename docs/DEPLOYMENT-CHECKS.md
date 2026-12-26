# 部署 API 隔离检查

在 JDK 17、Forge 47.4.0 的独立工作目录运行。先复制原分发包，确认 SHA-256 为 `270c9c2499151e9486e51a025f6feed9781f83bf827a23d7d0165a6388937713`，对照组不得指向即将重建的 build。保留旧地图只读母本和文件摘要。每轮从母本复制，运行前解除副本的只读属性。

```powershell
.\gradlew.bat runDeploymentBaselineProbe deploymentFixtureJar
.\gradlew.bat build verifyDeploymentFixtureIsolation
.\gradlew.bat runMainCompatibilitySuite --continue
.\gradlew.bat runMapStorageCompat
$dir = 'build/deployment-qa/' + [Guid]::NewGuid().ToString('N')
.\gradlew.bat runGameTestServer "-PgameTestRunDir=$dir"
```

不同运行任务使用独立工作目录，单个 checkout 串行编译。开发夹具用 `-PwithDeploymentFixture=true`，GameTest 指定新的 gameTestRunDir，runClient 和 runServer 各指定不同的 deploymentRunDir，均位于 build/deployment-qa 下。生产验收用[独立工程](../src/test/fixtures/deployment-addon/README.md)的重混淆产物。移除后更换隔离目录。任何工具不得指向用户的游戏安装或真实存档。

| 项目 | 必须保留的证据 |
|---|---|
| T01、T02、T16 | 注册冲突、原分发包和候选包的外部编译与加载、双方互换的 TCP 登录、单装卸载、协议样本和打包检查 |
| T03、T04 | 权限与物品变化、会话、分页和上传边界、伪造包、超时释放 |
| T05、T06 | 空目录创建、失败回退、分区统计、结束点和管理进度 |
| T07、T08、T09 | 命中复算、身份与引用、未知字段、最终边界、实例、计分板、小地图 |
| T10、T11、T12、T13 | 断点前后像、重复重启、外部修改、并发、断线、资源生命周期 |
| T14、T15 | 四语分辨率截图、完整编辑流程、原玩法结算与恢复 |
| P01、P02、P03 | 空闲预热与计时、目录分档、实际渲染拾取和帧时间 |
| P04、P05、P06 | 报文与本地写入、并发保存耗时、关闭切服和内存释放 |

每个项目分别记基线、候选、样本数、失败及未测路径。内嵌连接只能证明 Forge 通道判定。模拟管理员、控制器和编解码器测试须与真实联机、渲染和对局分开记录。
