# CDP 队伍与个人混战接口

## 在现有模式增加一支队伍

在附属的构造函数里调用一次 `ModeModules.contribute(...)`。已有 `ModeModule` 的附属只需覆盖 `registerTeams`。只扩展其他模式的模块可以让 `definitions()` 返回 `List.of()`。注册在 Forge common setup 时随模式目录一起完成。客户端和服务端应安装相同的队伍扩展，改动后重启。

```java
import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.team.TeamDefinition;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.match.team.TeamRules;
import net.minecraft.resources.ResourceLocation;

// 放在 ModeModule 实现中
@Override
public void registerTeams(TeamRegistry.Registrar teams) {
    var id = ResourceLocation.fromNamespaceAndPath("example", "amber");
    var descriptor = new TeamDescriptor(
            "amber", "team.example.amber", "team.example.amber.short", 0xFFF7BC55);
    teams.register(id, new TeamDefinition(descriptor, 4));
    teams.add(BuiltInGameModes.TEAM_DEATHMATCH, id);
}
```

这段代码给所有 TDM 地图增加一支默认上限为 4 人的队伍。FTL 保持原样。名称和简称从附属的语言文件读取，颜色使用 ARGB。可将 `Optional.of(ResourceLocation.fromNamespaceAndPath("example", "textures/team/amber.png"))` 作为 `TeamDefinition` 第三个参数，为名单和内置对局 HUD 添加图标。

- **模板 ID** 如 `example:amber`，跨模式复用。引用已有模板只调用 `add`，例如引用 `codpattern:kortac`。模板可以在另一个模块稍后注册。
- **本地队名** 如 `amber`，用于加入、计分、判胜、地图和战绩。新模板使用 1 到 64 位小写字母、数字、点、下划线或连字符。保留 `spectator` 和 `tie`。同一模式内队名必须唯一，不同模式可以重用。
- **顺序** 先保留模式原有的队伍，再按模块的 `order()`、模块 ID 和声明顺序追加。重复模板、未知引用、冲突的本地队名和重复规则会在启动时报告。

## 自定义模式和规则

| TeamPolicy | 用途 |
| --- | --- |
| `NONE` | 无队伍，例如个人混战 |
| `SINGLE_COOP_TEAM` | 单支合作队，只由模式本身声明 |
| `FIXED_TEAMS` | 模式自行决定队伍列表，拒绝外部追加 |
| `DYNAMIC_TEAMS` | 允许其他附属在启动时追加队伍或提供规则，FTL 和 TDM 使用此项 |

新模式可以在 `GameModeDefinition` 传空队伍列表，随后用 `teams.add(gameType, id)` 绑定模板。地图构造时调用 `getMapTeams().createRegisteredTeams()`，取得按注册顺序创建的实例。重复调用复用已有实例。只有开放选队的模式才声明 `TEAM_SELECTION` 并提供 `TeamRoomPort`。旧附属仍可用四参数 `TeamDescriptor` 和手动建队逻辑，大厅按它们声明的本地 ID 发选队请求。

`TeamRegistry.current().forMode(gameType)` 和 `rules(gameType)` 在目录冻结后可用。FTL 与 TDM 已接入下列规则。自有运行时的附属在相应玩法事件中调用这些规则即可。每个模式最多注册一套无状态规则，未覆盖的方法沿用默认行为。

```java
// registerTeams 方法中
teams.rules(BuiltInGameModes.TEAM_DEATHMATCH, new TeamRules() {
    @Override public int killPoints(String killerTeam, String victimTeam) {
        return 3;
    }
});
```

- `autoJoin`、`canJoin` 和 `canSwitch` 决定分队和平衡。服务端仍会检查房间阶段、队伍存在性和人数上限。
- `isEnemy` 供伤害、击杀计分和客户端敌我标记使用。保持双端结果一致。爆破中的攻守身份等临时角色可以由模式单独维护。
- `environmentalPoint` 处理自杀和环境死亡。默认双队时敌队得 1 分，三队以上不赠分。
- `victoryReached` 决定何时结束。`winner` 返回获胜队伍的本地 ID，空串表示平局。默认最高分并列时平局。主动调用 `forceVictory` 优先于自动判胜，不改动比分。

## 房间操作与地图兼容

在服务端主线程获取已注册的 `CodTdmMap`。其他实现 `ModeRoomBackedMap` 并提供队伍端口的地图可使用 `RoomTeamManager.of(map)`。附属模式可覆盖 `TeamRoomPort.addScore` 开放加分。换图或删除后应重新获取房间。

```java
var teams = map.teams();
var result = teams.join(player, "amber");  // 自动分队用 teams.autoJoin(player)
var roster = teams.getPlayers("amber");    // UUID 快照
var current = teams.getPlayerTeam(player);
boolean changed = teams.switchTeam(player, "kortac"); // 等待阶段
boolean enemy = teams.isEnemy(player, anotherPlayer);
boolean scored = teams.addScore("amber", 2);         // 正式阶段
var scores = teams.scores();
```

旧图按本地队名恢复人数上限、初始点和动态候选点，继续读取旧字段 `spawnPoints`。新增队伍沿用模板人数上限，初始点留空，开赛前请设置。缺失附属的队伍资料会随地图保存，但不参与排队、计分或判胜。恢复附属并沿用原本地队名即可重新加载。更新显示名称时应修改语言文件，保留本地队名。

## 个人混战

模式声明 `ModeFamily.PVP_FREE_FOR_ALL`、`TeamPolicy.NONE`、`ScoreboardKind.PLAYER_SCORE` 和空的队伍列表，省略选队与队伍平衡能力。大厅显示个人排名。每个房间持有一个 `FreeForAll` 实例，对局阶段、人数限制、复活和结束流程由该模式控制。

1. 完成模式准入检查后，调用 `map.joinUnteamed(player)`。成功后调用 `scores.join(player.getUUID())`。旁观者不加入计分表。
2. `scores.isEnemy(a, b)` 只接受两个不同的参赛 UUID。`scores.recordKill(a, b)` 同时更新击杀和死亡。自杀或环境死亡单独调用 `scores.recordDeath(b)`，避免重复记死亡。
3. `scores.addScore(id, delta)` 支持额外奖惩。`scores.winner()` 返回唯一领先者的 UUID，并列或空场返回空。使用 `scores.roster(id -> ...)` 生成按分数排序的名单，回调提供 `FreeForAll.Presence`。同步自定义排名时使用 `RoomRosterSyncCoordinator.Settings.fullSnapshotOnly(...)`。名单传输保留击杀和死亡，额外分值可通过模式自己的状态包同步。
4. 永久离场时调用 `map.leave(player)` 和 `scores.leave(id)`，断线保留席位期间保留成绩。下一局使用 `reset()` 清零，清空房间使用 `clear()`。

## 可运行示例

[测试附属](../src/test/java/com/cdp/codpattern/fixture/team/TeamTestAddon.java) 包含第三队和个人赛声明。执行 `./gradlew runGameTestServer -PwithTeamFixture=true`，使用独立的 `build/team-qa/game` 目录。测试代码不会打进主模组发行包。
