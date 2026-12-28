# 构建、部署和附属依赖

保留 Java 17、Gradle Wrapper、映射和已锁定的依赖。使用干净检出构建。正式出包前核对 Git 提交、工作树和摘要。源码归档可用 `-PsourceRevision=<完整提交>`，缺少版本依据时标记为 unknown。默认不写入本机打包时间，如需记录统一时间可设置相同的 SOURCE_DATE_EPOCH（Unix 秒）。快照文件名仍保留本地日期。

`gradlew build` 生成单主包分发目录与独立的 `build/compatibility/<版本>/codpattern.json` 和 `codpattern.properties`，其中包括编译用版本、提交、完整重混淆 JAR 的 SHA-256 和 SHA-512。JSON 另含主协议、部署协议和能力。将两个清单与对应分发 JAR 放在同一个可信交付目录。核对交付方提供的摘要，清单本身不能证明来源。

在附属的独立检出中可以显式选择这份主包。将下面两个路径换成实际位置。

```powershell
.\gradlew.bat -I E:/projects/codPattern/tools/addon-host.gradle -PcdpBundle=E:/verified/cdp compileJava
```

脚本校验两个摘要、协议和主包版本，向当前构建传入主包路径与编译用锁定属性。保留附属源码中的运行最低版本、原始包测试和能力协商。未传脚本时附属沿用原有依赖。主仓僵尸与 67 使用同一个模组 ID，应分开测试。

## 主包替换

先停服或退出客户端并备份实例。在主仓运行以下任务，检查预览路径和摘要后再部署。

```powershell
.\gradlew.bat previewSplitMainOnly -PmodsDir=E:/instance/mods
.\gradlew.bat deploySplitMainOnly -PmodsDir=E:/instance/mods
```

`buildAndCopyToMods` 使用相同的替换逻辑。旧主包备份保存在 mods 的同级目录 `.codpattern-backups`。混合声明、多个主包、链接和目标冲突会阻止替换。外部写入阻塞回滚时保留故障现场，停止实例，按输出目录和摘要核对后恢复备份。

## 验证

`gradlew runFullCompatibilitySuite --continue` 汇总主套件、存储迁移、分发夹具隔离和部署故障测试。存储与部分 GameTest 需要可以创建符号链接的环境。队伍、伤害方向、部署夹具各用独立的 build 子目录，同一套件续跑重启测试时可复用自己的目录。基线禁止加载上轮残留夹具。保留历史测试世界与事务记录的副本后再清理 build。另见[部署 API 专项测试](DEPLOYMENT-CHECKS.md)。
