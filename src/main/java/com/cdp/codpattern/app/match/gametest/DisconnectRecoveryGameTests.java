package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.runtime.player.ModePlayerLoginContributors;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.PlayerRecoveryExecutor;
import com.cdp.codpattern.app.match.runtime.termination.PlayerRecoveryRecord;
import com.cdp.codpattern.app.match.runtime.termination.RoomRecoveryStore;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.online;
import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.player;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DisconnectRecoveryGameTests {
    private static final class Room extends CodTdmMap {
        private boolean usable;
        private int attempts;
        private int kits;

        Room(GameTestHelper helper) {
            super(helper.getLevel(), "grace-" + UUID.randomUUID(), new AreaData(BlockPos.ZERO, new BlockPos(8,8,8)));
            FPSMCore.getInstance().registerMap(getGameType(), this);
        }

        @Override public boolean teleportPlayerToRoundStartPoint(ServerPlayer player) { return true; }
        @Override public boolean teleportPlayerToReSpawnPoint(ServerPlayer player) { attempts++; return usable; }
        @Override public void givePlayerKitsSilently(ServerPlayer player) {
            RoomTerminationService.get(player.server).registerRoundInventory(player);
        }
        @Override public void givePlayerKits(ServerPlayer player) { kits++; }

        void ticks(int count) {
            for (int i = 0; i < count; i++) tick();
        }

        void open() {
            startGame();
            ticks(MatchOpeningTiming.beforeTeleportTicks());
        }

        void close() {
            resetGame();
            FPSMCore.getInstance().unregisterMap(this);
        }
    }

    @GameTest(template = "empty", batch = "disconnect_recovery")
    public static void graceExpiryWhileAnotherMemberKeepsPlaying(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var other = player(helper);
        var service = RoomTerminationService.get(member.server);
        var first = new Room(helper);
        var second = new Room(helper);
        var home = helper.absolutePos(new BlockPos(1, 2, 1));
        UUID id = member.getUUID();
        online(member, true);
        online(other, true);
        try {
            member.setRespawnPosition(helper.getLevel().dimension(), home, 25, true, false);
            first.join(member);
            first.join(other);
            first.open();
            member.setRespawnPosition(helper.getLevel().dimension(), home.above(), 0, true, false);
            member.getInventory().setItem(0, new ItemStack(Items.STICK));
            member.addEffect(new MobEffectInstance(MobEffects.POISON, 5000));
            member.setHealth(4);
            FPSMCore.handlePlayerLogout(member);
            online(member, false);
            first.ticks(3599);
            helper.assertTrue(first.checkGameHasPlayer(id) && !service.playerPending(id), "seat retained at 3599");
            first.tick();
            helper.assertTrue(first.readPort().isPlayingPhase() && first.checkGameHasPlayer(other)
                    && !first.hasRegisteredMember(member), "only the timed-out seat removed at 3600");
            helper.assertTrue(service.playerPending(id) && !service.canJoin(RoomTerminationService.id(second), id),
                    "expiry must arm recovery before another room can capture the player");
            var disk = new RoomRecoveryStore(member.server.getWorldPath(LevelResource.ROOT)
                    .resolve("data/codpattern/room-recovery.json")).read().players.get(id);
            helper.assertTrue(disk.armed && disk.recoveryPending && !disk.recovered
                    && disk.room.equals(RoomTerminationService.id(first).encode())
                    && disk.generation.equals(service.generation(RoomTerminationService.id(first))), "expiry persisted");
            online(member, true);
            helper.assertTrue(service.recoverOnLogin(member) && !service.playerPending(id) && !service.ownsRecovery(id),
                    "login completes the outstanding recovery");
            helper.assertTrue(member.getInventory().isEmpty() && home.equals(member.getRespawnPosition())
                    && member.getHealth() == member.getMaxHealth() && !member.hasEffect(MobEffects.POISON), "exit effects restored");
            second.join(member);
            helper.assertTrue(second.checkGameHasPlayer(member), "another room accepts recovered player");
            member.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            first.actionPort().leaveRoom(member);
            helper.assertTrue(second.checkGameHasPlayer(member) && member.getInventory().getItem(0).is(Items.DIAMOND),
                    "a delayed old-room leave cannot clean the new room");
            FPSMCore.handlePlayerLogout(member);
            helper.assertFalse(second.hasRegisteredMember(member), "waiting-room logout immediately releases seat");
            member.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            member.setRespawnPosition(helper.getLevel().dimension(), home.below(), 70, true, false);
            for (int i = 0; i < 2; i++) {
                helper.assertFalse(service.recoverOnLogin(member), "no duplicate recovery");
                ModePlayerLoginContributors.route(member);
                FPSMCore.handlePlayerLogin(member);
                helper.assertTrue(member.getInventory().getItem(0).is(Items.DIAMOND)
                        && home.below().equals(member.getRespawnPosition()), "later login retains new item and spawn");
            }
            helper.succeed();
        } finally {
            first.close();
            second.close();
            online(member, false);
            online(other, false);
        }
    }

    @GameTest(template = "empty", batch = "disconnect_recovery")
    public static void offlineFinishRecoversOnlyOnce(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var service = RoomTerminationService.get(member.server);
        var id = member.getUUID();
        for (String end : new String[]{"normal", "forced", "expiry"}) {
            var map = new Room(helper);
            var room = RoomTerminationService.id(map);
            online(member, true);
            try {
                map.join(member);
                map.open();
                member.getInventory().setItem(0, new ItemStack(Items.STICK));
                FPSMCore.handlePlayerLogout(member);
                online(member, false);
                switch (end) {
                    case "forced" -> service.forceEnd(member.server.createCommandSourceStack(), room, service.generation(room));
                    case "normal" -> {
                        map.victory();
                        map.ticks(com.cdp.codpattern.app.tdm.service.TdmSettlementTiming.TOTAL_TICKS);
                    }
                    case "expiry" -> map.ticks(3600);
                }
                helper.assertTrue(service.terminated(room) && !map.hasRegisteredMember(member)
                        && service.playerPending(id), "offline work survives " + end);
                online(member, true);
                helper.assertTrue(service.recoverOnLogin(member) && !service.ownsRecovery(id)
                        && member.getInventory().isEmpty(), "one restoration after " + end);
                member.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
                ModePlayerLoginContributors.route(member);
                helper.assertTrue(!service.recoverOnLogin(member) && member.getInventory().getItem(0).is(Items.DIAMOND),
                        "no late UUID action after " + end);
            } finally {
                map.close();
                online(member, false);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "disconnect_recovery")
    public static void verifiedInventorySurvivesCheckpointRetry(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var data = new RoomRecoveryStore.Data();
        var state = new ForceEndCoordinator.State();
        var record = PlayerRecoveryRecord.capture(member, "frontline|checkpoint", state.generation);
        record.armed = record.recoveryPending = record.clearInventory = true;
        data.rooms.put(record.room, state);
        data.players.put(record.player, record);
        var directory = Files.createTempDirectory("cdp-verified-recovery-");
        var path = directory.resolve("room-recovery.json");
        var store = new RoomRecoveryStore(path);
        try {
            store.write(data);
            member.getInventory().setItem(0, new ItemStack(Items.STICK));
            boolean[] fail = {true};
            new PlayerRecoveryExecutor(member.server, () -> {
                if (fail[0] && record.completed.contains("inventory")) {
                    fail[0] = false;
                    throw new IOException("injected post-NBT ledger failure");
                }
                store.write(data);
            }).recover(record, member);
            helper.assertTrue(!record.recovered && record.failures.containsKey("inventory")
                    && member.getInventory().isEmpty(), "failed checkpoint remains retryable");
            member.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            var reloaded = store.read();
            var pending = reloaded.players.get(record.player);
            var executor = new PlayerRecoveryExecutor(member.server, () -> store.write(reloaded));
            executor.recover(pending, member);
            helper.assertTrue(pending.recovered && pending.failures.isEmpty()
                    && member.getInventory().getItem(0).is(Items.DIAMOND), "retry must not repeat verified cleanup");
            helper.succeed();
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(directory);
        }
    }

    @GameTest(template = "empty", batch = "disconnect_recovery")
    public static void reconnectRetriesOnlyForParticipants(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var viewer = player(helper);
        var map = new Room(helper);
        online(member, true);
        online(viewer, true);
        try {
            map.join(member);
            map.joinSpec(viewer);
            map.open();
            int period = Math.max(1, map.teamMatchPolicy().configuration().respawnDelayTicks());
            FPSMCore.handlePlayerLogout(member);
            FPSMCore.handlePlayerLogin(member);
            helper.assertTrue(map.attempts == 1 && member.isSpectator(), "immediate failed reconnect");
            map.usable = true;
            map.ticks(period - 1);
            helper.assertTrue(map.attempts == 1 && map.kits == 0, "retry honors configured interval");
            map.tick();
            helper.assertTrue(map.attempts == 2 && map.kits == 1 && !member.isSpectator(), "retry gives one kit");
            FPSMCore.handlePlayerLogout(viewer);
            FPSMCore.handlePlayerLogin(viewer);
            helper.assertTrue(map.attempts == 2 && viewer.isSpectator(), "independent spectator does not respawn");
            map.usable = false;
            FPSMCore.handlePlayerLogout(member);
            FPSMCore.handlePlayerLogin(member);
            map.ticks(period * 6);
            helper.assertTrue(member.isSpectator() && map.attempts == 7 && map.kits == 1, "five total failed attempts");
            FPSMCore.handlePlayerLogout(member);
            FPSMCore.handlePlayerLogin(member);
            map.joinSpec(member);
            map.usable = true;
            map.ticks(period);
            helper.assertTrue(map.attempts == 8 && map.kits == 1, "spectator transition cancels retry");
            helper.succeed();
        } finally {
            map.close();
            online(member, false);
            online(viewer, false);
        }
    }
}
