# 玩家状态规则

在当前服务器主线程调用。规则只存在于当前服务器内存中，旧图无需修改。按内置默认、模式、当前房间、当前成员的顺序逐字段覆盖。`effective(player)` 在房外、离线或没有可用房间句柄时返回空。独立观战、临时观战和未分队参赛沿用原来的入房判断。

默认锁定饱食度 20、饱和度 0、消耗度 0，并拦截普通 LivingHealEvent。战斗回血继续使用原冷却与频率。`allowCustomHeal` 只在当前玩家的同步回调内有效，允许嵌套，抛出异常后自动收回。`blockHealing(false)` 允许普通治疗。已有准备阶段移动限制仍通过 `WarmupMovementLockService.lock(player)` 和 `unlock(player)` 显式操作。复活设置生命和一次性补给不会登记长期规则。

## 示例

以下示例假设调用方独占所示覆盖层，且玩家已在线并加入 room。实际使用时可把设置和清除分别放在事件开始与结束处。

```java
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRuleService;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import com.cdp.codpattern.app.tdm.service.RoomFoodLockService;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.level.ServerPlayer;

final class RuleExample {
    static void example(BaseMap room, ServerPlayer player) {
        var service = PlayerStateRuleService.get(player.server);
        var defaults = PlayerStateRules.defaults();
        var current = service.effective(player).orElse(defaults);
        var patch = PlayerStateRules.inherit();

        service.setMode(room.getGameType(), patch.lockSaturation(2f));
        service.setRoom(room, patch.unlockFood());
        service.setPlayer(room, player, patch.lockExhaustion(0f).lockFood(12));
        try {
            RoomFoodLockService.enforce(player);
            RoomFoodLockService.allowCustomHeal(player, () -> player.heal(1f));
        } finally {
            service.clearPlayer(room, player);
            service.clearRoom(room);
            service.clearMode(room.getGameType());
        }
    }
}
```

- `inherit()` 留空所有字段。`defaults()` 提供完整内置目标。每次 set 替换该层的整份覆盖，组合多个字段请链式调用。clear 只删除指明的层。
- `unlockFood()`、`unlockSaturation()`、`unlockExhaustion()` 分别停止纠偏。`lockFood(0)` 会持续锁到零。允许的数值范围依次为整数 0–20、有限浮点数 0–20、有限浮点数 0–40。
- 有效策略立即可读，治疗事件即时判定，数值在玩家 Tick 末尾校正。需要当场校正可调用 `enforce`。规则不保存玩家修改前的数值。
- 玩家覆盖随换队、转观战、离房、换房或掉线清除。同一成员的原地复活保留覆盖。房间覆盖以注册实例及局次为界，空等待房可预先设置，首次入房后绑定局次。注销、重建和局次结束会使旧覆盖失效。旧实例和错误成员的设置请求抛出 IllegalArgumentException。模式覆盖在本次服务运行期间有效。
