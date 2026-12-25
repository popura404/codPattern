# COD Pattern

[中文文档](docs/README.md) | [English README](docs/README.en.md) | [详细 Guide](docs/GUIDE.md) | [Q&A](docs/QANDA.md) | [更新日志](docs/CHANGES.md)

> 当前版本为 `0.11.0b`（Beta）。[查看本版更新](docs/CHANGES.md#v0110b)

COD Pattern 是一个基于 **TaCZ + 内置 FPSM 兼容核心** 的 Forge 模组，提供 COD 风格的背包预设、局内改枪、房间与对局流程，以及对应的服务端存储和客户端 HUD。

主模组独立提供 `frontline`（FTL）与 `teamdeathmatch`（TDM）。Zombies 由可选的独立 addon 提供；LR Tactical 也是可选联动，未安装时自动禁用相关近战、投掷物选择、专用槽位和默认投掷物发放。

地图操作集中在游戏内工具。地图创建工具划定范围，出生点工具按模式能力编辑点位与区域，地图管理工具查看状态、改名、设置结束点、强制结束和处理删除。全局结束点默认值用于后续新建地图，已有地图可单独设置或通过命令批量覆盖。

- 运行环境：Minecraft `1.20.1`、Java `17`、Forge；项目构建使用 Forge `47.4.0`。
- 必需依赖：TaCZ `1.1.6+`。FPSM 兼容核心已内置，无需额外安装 `fpsmatch.jar`。
- 主模组发行 JAR 内置 Forge 版 Modern UI `3.12.0.1`。客户端和服务端的 `mods/` 均安装同版 COD Pattern 和 TaCZ。构建发行 JAR 的命令见 [Guide 的本地构建说明](docs/GUIDE.md#10-本地构建与验证)。
- 地图目录：`<世界>/serverconfig/codpattern/maps/`。旧存储通过 `/cdp map migrate check`、`/cdp map migrate confirm` 手动迁移，完成后重启服务端或重新进入单人世界。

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
