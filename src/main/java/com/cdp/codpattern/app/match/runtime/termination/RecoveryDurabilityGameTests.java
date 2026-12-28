package com.cdp.codpattern.app.match.runtime.termination;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class RecoveryDurabilityGameTests {
    private RecoveryDurabilityGameTests() {}

    @GameTest(template = "empty", batch = "recovery_durability")
    public static void entityCheckpointsRollBackAndRetry(GameTestHelper helper) throws Exception {
        var directory = Files.createTempDirectory("cdp-entity-checkpoint-");
        var file = directory.resolve("ledger.json");
        var backup = directory.resolve("previous");
        var room = RoomId.of("frontline", "checkpoint");
        var store = new RoomRecoveryStore(file);
        var level = helper.getLevel();
        var service = new RoomTerminationService(level.getServer(), store);
        try {
            var denied = EntityType.ARMOR_STAND.create(level);
            Files.createDirectory(file);
            try {
                service.registerEntity(room, denied);
                throw new AssertionError("Spawn allowed with unwritable ledger");
            } catch (IllegalStateException expected) {
                helper.assertTrue(denied.isRemoved() && !denied.getPersistentData().hasUUID("codpattern_match_generation")
                        && service.existingGeneration(room).isEmpty() && service.progress(room).pendingEntities() == 0,
                        "failed registration must leave no tag, active room or pending entity");
            }
            var generation = service.generation(room);
            try {
                service.registerEntity(room, EntityType.ARMOR_STAND.create(level));
                throw new AssertionError("Inactive state accepted a failed registration");
            } catch (IllegalStateException expected) {
                helper.assertFalse(service.valid(room, generation), "inactive state must remain inactive");
            }
            Files.delete(file);
            var owned = EntityType.ARMOR_STAND.create(level);
            var id = owned.getUUID();
            service.registerEntity(room, owned);
            var original = store.read().entities.get(id);
            helper.assertTrue(original.generation().equals(generation) && service.valid(room, generation),
                    "registration must be durable before spawning");
            var collision = EntityType.ARMOR_STAND.create(level);
            collision.setUUID(id);
            try {
                service.registerEntity(RoomId.of("frontline", "other"), collision);
                throw new AssertionError("overwrote another room's recovery evidence");
            } catch (IllegalStateException expected) {
                helper.assertTrue(collision.isRemoved() && original.equals(store.read().entities.get(id)),
                        "conflicting registration changed the owner");
            }
            owned.discard();
            Files.move(file, backup);
            Files.createDirectory(file);
            try {
                service.acknowledgeEntity(id);
                throw new AssertionError("acknowledgement succeeded despite failed write");
            } catch (IllegalStateException expected) {
                helper.assertTrue(service.progress(room).pendingEntities() == 1
                        && new RoomRecoveryStore(backup).read().entities.containsKey(id), "lost removal evidence");
            }
            Files.delete(file);
            Files.move(backup, file);
            for (int i = 0; i < 100; i++) service.tick();
            helper.assertTrue(service.progress(room).pendingEntities() == 0 && store.read().entities.isEmpty(),
                    "confirmed removal must retry even without another entity leave");
            helper.succeed();
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(backup);
            Files.deleteIfExists(directory);
        }
    }

    @GameTest(template = "empty", batch = "recovery_durability")
    public static void inspectionIsReadOnlyAndRedactsFailureDetails(GameTestHelper helper) throws Exception {
        var directory = Files.createTempDirectory("cdp-recovery-summary-");
        var file = directory.resolve("ledger.json");
        var member = MapDeletionGameTests.player(helper);
        var store = new RoomRecoveryStore(file);
        var data = new RoomRecoveryStore.Data();
        var state = new ForceEndCoordinator.State();
        state.startCleanup("admin", "ADMIN_FORCE_END");
        state.failures.put("tick.private-message", "private details");
        var player = PlayerRecoveryRecord.capture(member, "frontline|private-room", state.generation);
        player.armed = player.recoveryPending = true;
        player.failures.put("custom:private-key", member.getStringUUID());
        data.players.put(player.player, player);
        data.rooms.put(player.room, state);
        try {
            store.write(data);
            var service = new RoomTerminationService(member.server, store);
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1234567890000L));
            var originalTime = Files.getLastModifiedTime(file);
            var original = Files.readString(file);
            var report = service.diagnostics();
            helper.assertTrue(!report.loadFailed() && report.pendingRooms() == 1 && report.onlinePending() == 0
                    && report.offlinePending() == 1 && report.failedRooms() == 1 && report.failedPlayers() == 1
                    && report.pendingEntities() == 0 && report.pendingTransfers() == 0
                    && report.failureStages().equals(java.util.Map.of("room.tick", 1, "player.custom", 1))
                    && !report.toString().contains("private") && !report.toString().contains(member.getStringUUID()),
                    "summary must expose only aggregate counts and fixed keys");
            MapDeletionGameTests.online(member, true);
            var online = service.diagnostics();
            helper.assertTrue(online.onlinePending() == 1 && online.offlinePending() == 0
                    && service.playerPending(player.player) && originalTime.equals(Files.getLastModifiedTime(file))
                    && original.equals(Files.readString(file)), "inspection must not checkpoint or run recovery");
            helper.succeed();
        } finally {
            MapDeletionGameTests.online(member, false);
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    @GameTest(template = "empty", batch = "recovery_durability")
    public static void retryOnlyCheckpointsVerifiedBatches(GameTestHelper helper) {
        var player = MapDeletionGameTests.player(helper);
        var record = PlayerRecoveryRecord.capture(player, "frontline|verified-batches", java.util.UUID.randomUUID());
        record.clearInventory = true;
        record.persistentTags.add("recovery-test");
        player.getPersistentData().putInt("recovery-test", 1);
        player.getInventory().setItem(0, new ItemStack(Items.STICK));
        int[] saves = {0}, commits = {0};
        java.util.function.Consumer<PlayerEvent.SaveToFile> observer = event -> {
            if (event.getEntity() == player) saves[0]++;
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, PlayerEvent.SaveToFile.class, observer);
        try {
            var executor = new PlayerRecoveryExecutor(player.server, () -> {
                int checkpoint = ++commits[0];
                helper.assertTrue(saves[0] == Math.min(checkpoint, 2), "durable player writes must precede checkpoints");
                if (checkpoint == 1) {
                    helper.assertTrue(record.inventoryCleared(player) && record.completed.contains("inventory")
                            && !record.completed.contains("teleport"), "verify inventory before teleport callbacks");
                } else if (checkpoint == 2) {
                    throw new java.io.IOException("interrupted final batch ledger write");
                }
            });
            executor.recover(record, player);
            helper.assertTrue(!record.recovered && !record.inventoryCleared(player)
                    && record.failures.keySet().equals(java.util.Set.of("teleport", "client", "tag:recovery-test"))
                    && record.completed.containsAll(record.failures.keySet()) && !player.getPersistentData().contains("recovery-test")
                    && saves[0] == 2 && commits[0] == 2, "second checkpoint must remain pending after its NBT write");
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            player.getPersistentData().putInt("recovery-test", 2);
            player.setPos(player.getX() + 2, player.getY(), player.getZ());
            var beforeRetry = player.position();
            executor.recover(record, player);
            helper.assertTrue(record.recovered && record.failures.isEmpty() && saves[0] == 2 && commits[0] == 3
                    && beforeRetry.equals(player.position()) && player.getInventory().getItem(0).is(Items.DIAMOND)
                    && player.getPersistentData().getInt("recovery-test") == 2,
                    "retry replayed verified actions or the player save event");
            helper.succeed();
        } finally {
            MinecraftForge.EVENT_BUS.unregister(observer);
        }
    }

    // Lazy, scoped to the GameTest JVM. No listener holds a reference to a player or world.
    private static final class ActionProbe {
        static final String KEY = "fixture:recovery-" + java.util.UUID.randomUUID();
        static {
            PlayerRecoveryExecutor.register(KEY, (player, ignored) -> {
                var data = player.getPersistentData();
                data.putInt(KEY, data.getInt(KEY) + 1);
            });
        }
    }

    @GameTest(template = "empty", batch = "recovery_durability")
    public static void failedFirstCheckpointBlocksTeleportAndExternalActions(GameTestHelper helper) {
        var player = MapDeletionGameTests.player(helper);
        var destination = player.position();
        var record = PlayerRecoveryRecord.capture(player, "frontline|checkpoint-failure", java.util.UUID.randomUUID());
        record.clearInventory = true;
        record.customActions.put(ActionProbe.KEY, "");
        player.setPos(player.getX() + 3, player.getY(), player.getZ());
        var departure = player.position();
        player.getInventory().setItem(0, new ItemStack(Items.STICK));
        int[] checkpoints = {0};
        var executor = new PlayerRecoveryExecutor(player.server, () -> {
            if (++checkpoints[0] == 1) throw new java.io.IOException("fixture ledger unavailable");
        });
        executor.recover(record, player);
        helper.assertTrue(!record.recovered && record.completed.contains("inventory")
                && record.failures.containsKey("inventory") && record.inventoryCleared(player)
                && !record.completed.contains("teleport") && departure.equals(player.position())
                && player.getPersistentData().getInt(ActionProbe.KEY) == 0 && checkpoints[0] == 1,
                "ledger failure allowed teleport or an external action");
        player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
        executor.recover(record, player);
        executor.recover(record, player);
        helper.assertTrue(record.recovered && record.failures.isEmpty() && !record.inventoryCleared(player)
                && player.position().distanceToSqr(destination) < .01 && player.getInventory().getItem(0).is(Items.DIAMOND)
                && player.getPersistentData().getInt(ActionProbe.KEY) == 1 && checkpoints[0] == 4,
                "retry must checkpoint the receipt and complete each later batch exactly once");
        helper.succeed();
    }

    private static final class InterruptedAfterPlayerWrite extends Error {}

    @GameTest(template = "empty", batch = "recovery_durability")
    public static void failedPlayerFileNeverAcknowledgesTheLedger(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var record = PlayerRecoveryRecord.capture(player, "frontline|blocked", java.util.UUID.randomUUID());
        record.clearInventory = true;
        record.customActions.put(ActionProbe.KEY, "");
        var destination = player.position();
        player.setPos(player.getX() + 3, player.getY(), player.getZ());
        var departure = player.position();
        var root = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Files.createDirectories(root);
        // This unique synthetic player has no prior file in the disposable GameTest world.
        var blocked = Files.createDirectory(root.resolve(player.getStringUUID() + ".dat"));
        int[] saves = {0};
        var executor = new PlayerRecoveryExecutor(player.server, () -> saves[0]++);
        try {
            player.getInventory().setItem(0, new ItemStack(Items.STICK));
            executor.recover(record, player);
            helper.assertTrue(departure.equals(player.position()) && player.getPersistentData().getInt(ActionProbe.KEY) == 0
                    && record.inventoryCleared(player), "player write failure allowed teleport or external effects");
            helper.assertTrue(!record.recovered && record.completed.isEmpty() && saves[0] == 0
                    && record.failures.containsKey("inventory"), "failed player writes cannot commit progress");
        } finally {
            Files.deleteIfExists(blocked);
            Files.deleteIfExists(root.resolve(player.getStringUUID() + ".dat_old"));
        }
        player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
        executor.recover(record, player);
        helper.assertTrue(player.position().distanceToSqr(destination) < .01 && player.getPersistentData().getInt(ActionProbe.KEY) == 1
                && !record.inventoryCleared(player), "successful retry must finish teleport and external actions");
        helper.assertTrue(record.recovered && saves[0] > 0 && record.failures.isEmpty()
                && player.getInventory().getItem(0).is(Items.DIAMOND), "save retry repeated inventory clear");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "recovery_durability")
    public static void inventoryReceiptBridgesInterruptedLedger(GameTestHelper helper) throws Exception {
        var directory = Files.createTempDirectory("cdp-inventory-checkpoint-");
        var path = directory.resolve("ledger.json");
        var store = new RoomRecoveryStore(path);
        var member = MapDeletionGameTests.player(helper);
        var spawn = helper.absolutePos(new BlockPos(2, 2, 2));
        member.setRespawnPosition(Level.OVERWORLD, spawn, 24, true, false);
        var state = new ForceEndCoordinator.State();
        var record = PlayerRecoveryRecord.capture(member, "frontline|checkpoint", state.generation);
        record.armed = record.recoveryPending = record.clearInventory = true;
        var data = new RoomRecoveryStore.Data();
        data.rooms.put(record.room, state);
        data.players.put(record.player, record);
        try {
            store.write(data);
            member.setRespawnPosition(Level.OVERWORLD, null, 0, false, false);
            member.getInventory().setItem(0, new ItemStack(Items.STICK));
            try {
                new PlayerRecoveryExecutor(member.server, () -> {
                    if (record.completed.contains("inventory")) throw new InterruptedAfterPlayerWrite();
                    store.write(data);
                }).recover(record, member);
                throw new AssertionError("missing interruption point");
            } catch (InterruptedAfterPlayerWrite expected) {
                helper.assertTrue(member.getInventory().isEmpty(), "first recovery must remove round items");
            }
            var reloaded = store.read();
            var pending = reloaded.players.get(record.player);
            helper.assertFalse(pending.completed.contains("inventory"), "the ledger should predate the inventory step");
            var file = member.server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(member.getStringUUID() + ".dat");
            var loaded = MapDeletionGameTests.player(helper, member.getGameProfile());
            loaded.load(NbtIo.readCompressed(file.toFile()));
            helper.assertTrue(loaded.getUUID().equals(record.player) && spawn.equals(loaded.getRespawnPosition())
                    && loaded.isRespawnForced(), "player NBT must retain original respawn after restart");
            var returning = MapDeletionGameTests.player(helper, member.getGameProfile());
            var persisted = net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG;
            loaded.getPersistentData().getCompound(persisted).putInt("unrelated", 17);
            returning.restoreFrom(loaded, false);
            helper.assertTrue(pending.inventoryCleared(returning), "receipt lost on replacement");
            returning.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            var executor = new PlayerRecoveryExecutor(member.server, () -> store.write(reloaded));
            executor.recover(pending, returning);
            helper.assertTrue(pending.recovered && returning.getInventory().getItem(0).is(Items.DIAMOND)
                    && store.read().players.get(record.player).completed.contains("inventory")
                    && !pending.inventoryCleared(returning)
                    && returning.getPersistentData().getCompound(persisted).getInt("unrelated") == 17,
                    "a crash after player save must not clear new inventory");
            var next = PlayerRecoveryRecord.capture(returning, pending.room, pending.generation);
            next.armed = next.recoveryPending = next.clearInventory = true;
            reloaded.players.put(next.player, next);
            executor.recover(next, returning);
            helper.assertTrue(next.recovered && returning.getInventory().isEmpty(),
                    "another admission to the same match requires its own cleanup");
            helper.succeed();
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(directory);
        }
    }
}
