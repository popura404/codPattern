# 主模组服务端回归记录

起点为 `4e02d3a`，Minecraft 1.20.1、Forge 47.4.0、TaCZ 1.1.6-hotfix、CDP 0.10.5b，协议 20。所有故障和迁移使用一次性目录。默认的 GameTest 只加载主模组和必要依赖，第三队、个人赛和采样使用主仓内的 team_fixture。

## 复测

```powershell
.\gradlew.bat runMainCompatibilitySuite runMapStorageCompat --continue
.\gradlew.bat runGameTestServer -PgameTestRunDir=build/qa/main
.\gradlew.bat runGameTestServer -PwithTeamFixture=true -PmeasureRooms -PgameTestRunDir=build/qa/team
.\gradlew.bat build verifyMainOnlyDistribution
```

每轮换用空目录。同种子对比时只向新测试世界预置同一份 GameTest 的 `world/level.dat`。不要复制正式世界、玩家、迁移或恢复文件。静态入口检查会只读访问相邻的 ZombiesAddon.java。Windows 若无符号链接权限，默认值、存储迁移和改名测试需在允许创建符号链接的文件系统运行。此次使用 Debian WSL、Temurin 17.0.21.1、相同 Gradle 编译类和 Forge 专服启动参数，在独立 Linux 目录执行原断言。Windows 原始入口的权限失败单列。

性能对比用 Windows Oracle JDK 17.0.11，堆 1–3 GiB，种子 1254037719546217457，GameTest 平坦世界，视距和模拟距离读数均为 0。使用专服任务的运行时依赖和测试夹具，检索日志中的 `CDP-QA`。每组预热 20 Tick，3 轮各 40 Tick，记录 MinecraftServer.tickTimes 已完成的 Tick、服务器线程分配和假连接的自定义有效载荷字节。每轮 P99 为最大值。GameTest 加速运行，tps 是实际循环速度，不能推算正式服 TPS。JIT、区块生成、系统负载和 GC 可影响短样本。

测试顺序为 0、10、50 个等待房，50 房加 1 名订阅者，8 房加 24 名队员和 8 个观战席位。假玩家通过 PlayerList 的 UUID 表登记，观战者未加入维度实体表，因此常规比分包实际发往 24 名队员。最后分别测单次操作耗时，预热 1 轮，正式 3 轮。查询每轮含 2 万次末房命中、2 万次房外未命中，食物纠偏每轮 2 万次。保存为 50 张已落盘地图的无编辑显式保存。另用测试类 ConfigSaveBenchmark 改写 16 人背包，预热 100 次，3 轮各 100 次。上述采样没有真实客户端或公网传输。

## 阶段 0

原版通过 28 个主 GameTest 和 2 个队伍夹具。旧代码新增反例均复现，分别为保存丢扩展、坏图中断保存、编码失败残留空文件、3600 Tick 清退未登记恢复、重连出生点失败后没有补发装备。修复后专服 36 项通过，另有第三队、个人赛与性能夹具。两个旧模式同路径迁移后运行四次独立 Forge 进程，验证编辑、关服保存、改名、再次启动，缺席队伍、嵌套 null、26 位整数和附带规则均保留。损坏 B 图时 A、C、D 写入成功，修复后 4/4。恢复测试含双账本同 UUID、故障重试与重复登录。

主配置同目录临时写入并优先原子替换。明确不支持原子移动时校验备份、替换和回滚。此保证不涵盖整机断电。16 人背包 45,440 字节，单次显式写平均由 1.983 ms 升至 7.015 ms。玩家恢复 NBT 及账本保持独立持久化保证。

## 阶段 1

新增 512 次变更、4,096 次逐人对照，以及冲突、同名重建、管理锁、虚拟成员和换房回滚。主 GameTest 39/39，队伍与性能 3/3。内置模式下末房命中和房外未命中原本各扫描 8 房，索引后分别校验 1 房和 0 房。4 万次查询平均 26.682 → 1.897 ms，三轮分别为 2.860、1.438、1.394 ms。注册变更时重建顺序快照，成员冲突时回到按注册顺序扫描，定制成员判定的房间始终补查。阶段 0 的 50 张无编辑保存同种子三轮均值为 210.410 → 48.657 ms。

## 阶段 2

[规则 API 和可编译示例](PLAYER-STATE.md)。默认纠偏只解析一次有效房间，未变化的 20,000 次调用实际 setter 次数为 0，旧版每次固定写 3 项。只有消耗度变化时实测 1 次。缓存命中不重新合成规则。食物事件 2 万次三轮均值 5.741 → 5.820 ms。主 GameTest 42/42，队伍与性能 3/3，PVP 12/12。示例经 javac 编译。

## 阶段 3

FPSMCore 的 END 回调执行普通规则、胜利检查和地图同步。ModeRoomTickEventHandler 在另一个 END 回调运行专属 Tick 端口，随后处理状态清理与每 10 Tick 的视角同步。带专属端口时普通规则让出执行权。空等待房只跳过无接收者的展示工作，离线、投票和阶段时钟继续推进。主 GameTest 45/45，夹具 3/3。200 组空房 tick+sync 采集 400 → 0 次，接收列表读取 800 → 0 次。50 空房 3×40 Tick 的线程分配 1,261,436 → 829,999 B/Tick，同期平均 MSPT 3.119 → 3.903。部分采样和 WSL 回归并行，不能从短样本推断稳定的耗时收益。
