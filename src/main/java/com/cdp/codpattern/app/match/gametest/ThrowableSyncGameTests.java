package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.termination.PlayerRecoveryExecutor;
import com.cdp.codpattern.app.match.runtime.termination.PlayerRecoveryRecord;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.core.throwable.ThrowableInventoryState;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class ThrowableSyncGameTests {
    @GameTest(template = "empty", batch = "throwable_sync")
    public static void recoverySendsOneClearedInventory(GameTestHelper helper) {
        var sent = new ArrayList<Packet<?>>();
        var player = MapToolGameTests.player(helper, false, sent);
        var state = ThrowableInventoryService.getState(player).orElseThrow();
        player.getInventory().setItem(0, new ItemStack(Items.STONE));
        state.setActiveSlot(0);
        var record = PlayerRecoveryRecord.capture(player, "frontline|sync-test", UUID.randomUUID());
        record.clearInventory = true;
        // Resume with just the inventory checkpoint left to persist.
        record.completed.addAll(List.of("mode", "control", "respawn", "teleport", "client"));
        var recovery = new PlayerRecoveryExecutor(player.server, () -> {});
        sent.clear();
        recovery.recover(record, player);
        helper.assertTrue(record.recovered && record.completed.contains("inventory") && player.getInventory().isEmpty()
                        && state.getActiveSlot() == ThrowableInventoryState.ACTIVE_SLOT_NONE && !state.isDirty(),
                "inventory cleanup must be persisted and synchronized: " + record.failures);
        recovery.recover(record, player);
        ThrowableInventoryService.serverTick(player);
        helper.assertTrue(sent.stream().filter(ClientboundCustomPayloadPacket.class::isInstance).count() == 1,
                "recovery, replay and the next tick must send one throwable snapshot in total");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "throwable_sync")
    public static void immediateSyncConsumesOnlySentChanges(GameTestHelper helper) {
        var sent = new ArrayList<Packet<?>>();
        var player = MapToolGameTests.player(helper, false, sent);
        var state = ThrowableInventoryService.getState(player).orElseThrow();
        sent.clear();
        ThrowableInventoryService.clearRuntime(player, true);
        ThrowableInventoryService.serverTick(player);
        helper.assertTrue(sent.size() == 1 && sent.get(0) instanceof ClientboundCustomPayloadPacket,
                "an immediate update must not be repeated on the following tick");
        state.setActiveSlot(0);
        ThrowableInventoryService.serverTick(player);
        ThrowableInventoryService.serverTick(player);
        helper.assertTrue(sent.size() == 2 && !state.isDirty(), "a later change sends exactly once");
        ThrowableInventoryService.sync(player);
        helper.assertTrue(sent.size() == 3, "explicit resync still works on clean state");
        helper.succeed();
    }
}
