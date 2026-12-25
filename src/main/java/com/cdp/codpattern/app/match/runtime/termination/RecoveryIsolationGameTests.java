package com.cdp.codpattern.app.match.runtime.termination;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class RecoveryIsolationGameTests {
    @GameTest(template = "empty", batch = "disconnect_recovery")
    public static void failedExpiryRetriesAndRemainsSaveLocal(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var id = player.getUUID();
        var map = new CodTdmMap(helper.getLevel(), "ledger-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
        var room = RoomTerminationService.id(map);
        var directory = Files.createTempDirectory("cdp-disconnect-");
        var file = directory.resolve("a.json");
        var backup = directory.resolve("a.saved");
        var other = directory.resolve("b.json");
        var store = new RoomRecoveryStore(file);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        try {
            var first = new RoomTerminationService(player.server, store);
            first.capture(room, player);
            first.registerRoundInventory(player);
            player.getInventory().setItem(0, new ItemStack(Items.STICK));
            // Obstruct replacement only in the temporary fixture and keep the previous checkpoint.
            Files.move(file, backup);
            Files.createDirectory(file);
            helper.assertFalse(first.prepareOfflineDeparture(map, id), "cannot evict without a durable checkpoint");
            helper.assertTrue(first.playerPending(id) && !first.canJoin(room, id), "failed departure prevents recapture");
            Files.delete(file);
            Files.move(backup, file);
            helper.assertTrue(store.read().players.get(id).armed && first.prepareOfflineDeparture(map, id),
                    "expiry retries with the same owner");

            var second = new RoomTerminationService(player.server, new RoomRecoveryStore(other));
            helper.assertTrue(!second.recoverOnLogin(player) && player.getInventory().getItem(0).is(Items.STICK),
                    "another save cannot consume a matching UUID");
            var restarted = new RoomTerminationService(player.server, store);
            helper.assertTrue(restarted.terminated(room) && restarted.playerPending(id)
                    && restarted.recoverOnLogin(player) && player.getInventory().isEmpty(), "restart resumes offline recovery");
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            var reopened = new RoomTerminationService(player.server, store);
            helper.assertTrue(!reopened.recoverOnLogin(player) && player.getInventory().getItem(0).is(Items.DIAMOND),
                    "completed recovery stays complete on disk");
            helper.succeed();
        } finally {
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
            Files.deleteIfExists(file);
            Files.deleteIfExists(backup);
            Files.deleteIfExists(other);
            Files.deleteIfExists(directory);
        }
    }
}
