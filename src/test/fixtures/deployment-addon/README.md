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
