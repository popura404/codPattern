package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class ThrowableSyncGameTests {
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
