# COD Pattern

[中文文档](docs/README.md) | [English README](docs/README.en.md) | [详细 Guide](docs/GUIDE.md) | [Q&A](docs/QANDA.md) | [更新日志](docs/CHANGES.md)

> 当前主包版本为 [1.0.1](docs/CHANGES.md#v101)。联机协议为 `26`，部署扩展为 `2`，客户端和服务端请使用同一构建。

COD Pattern 是一个基于 **TaCZ + 内置 FPSM 兼容核心** 的 Forge 模组，提供 COD 风格的背包预设、局内改枪、房间与对局流程，以及对应的服务端存储和客户端 HUD。

主模组独立提供 `frontline`（FTL）与 `teamdeathmatch`（TDM）。Zombies 由可选的独立 addon 提供；LR Tactical 也是可选联动，未安装时自动禁用相关近战、投掷物选择、专用槽位和默认投掷物发放。

管理员可以独立打开两种地图工具。**地图部署仪**在实际世界中创建地图、修改范围、配置出生点和复活点，复核后按图保存。**地图管理工具**在 Modern UI 中查看地图、改名、设置结束传送、强制结算和处理删除。右键使用物品，或在控制设置中分别绑定快捷键。两项默认均未绑定。

[建图与部署操作](docs/GUIDE.md#5-创建地图与配置复活点) · [管理与结束传送](docs/GUIDE.md#6-地图管理与结束传送)

- 运行环境：Minecraft `1.20.1`、Java `17`、Forge；项目构建使用 Forge `47.4.0`。
- 必需依赖：TaCZ `1.1.6+`。FPSM 兼容核心已内置，无需额外安装 `fpsmatch.jar`。
- 主模组发行 JAR 内置 Forge 版 Modern UI `3.12.0.1`。客户端和服务端的 `mods/` 均安装同版 COD Pattern 和 TaCZ。构建发行 JAR 的命令见 [Guide 的本地构建说明](docs/GUIDE.md#10-本地构建与验证)。
- 地图目录：`<世界>/serverconfig/codpattern/maps/`。旧存储通过 `/cdp map migrate check`、`/cdp map migrate confirm` 手动迁移，完成后重启服务端或重新进入单人世界。

## 1.0.1 统一地图部署

- 通过部署按键或双手中的地图部署仪选择内置和附属玩法，统一创建、编辑、检查和保存。管理工具仍单独负责地图维护。原有内置建图和出生点物品保留。
- 旧附属部署接口和独立物品已移除。请先用原版本处理未决事务并完整备份，再同步更新双端。配套最低版本为爆破 0.8.0b、热点 0.2.0、僵尸主线 0.4.0b 或僵尸 67 0.4.1b。两种僵尸禁止同装。
- [玩家操作](docs/GUIDE.md#5-创建地图与配置复活点) · [附属开发](docs/DEPLOYMENT-API.md) · [升级和恢复](docs/DEPLOYMENT-RECOVERY.md) · [依赖校验](docs/MAINTENANCE.md)

## 1.0.0 更新亮点

- 背包、改枪、房间、地图部署和战斗 HUD 统一使用 Modern UI 绘制。
- 队友改用蓝色名称和蓝点。敌方血条根据观察角度和时间显示。自己、队友和敌人的血条都能显示刚损失的生命值。
- 生命值降至 35% 及以下时，屏幕随暗红边缘轻微变暗、回亮。回血后效果逐渐消退。
- 使用旧版头顶标识绘制接口的附属需要适配。升级前请确认附属支持 1.0.0。

## 0.11.1b 更新亮点

- 附属模组可通过[部署 API](docs/DEPLOYMENT-API.md)接入统一的三维部署界面，按模式开放点位、区域和设施编辑。
- 管理工具支持地图改名、归档和恢复。已登记的设施可随地图改名，归档时会校验归属。
- 修正 Modern UI 字体许可资源路径，预加载 Arc3D 编译器类，减少客户端启动时的类扫描错误。

## 0.11.0b 更新亮点

- 冲锋团队竞技和战术团队竞技开战后自动显示小地图，退房或对局结束时关闭。
- 减少空房间轮询、重复的大厅同步和未变更数据的写盘，改进断线重连与对局结束时的玩家状态恢复。
- 补齐简体中文、繁体中文、英语和日语的工具提示及管理命令反馈。

## 文档

- [项目功能、依赖与命令](docs/README.md)
- [安装、开图、管理、迁移与构建](docs/GUIDE.md)
- [常见问题](docs/QANDA.md)
- [英文说明](docs/README.en.md)
- [队伍与个人混战接口](docs/TEAMS.md)
- [玩家状态规则](docs/PLAYER-STATE.md)
- [版本历史](docs/CHANGES.md)

本项目采用 [GPL-3.0-only](LICENSE.txt) 许可证，相关致谢见 [CREDITS.txt](CREDITS.txt)。
