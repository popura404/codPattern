package com.cdp.codpattern.app.match.runtime;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.event.RoomTerminationEvents;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class EntityOwnershipGameTests {
    private EntityOwnershipGameTests() {}

    @GameTest(template = "empty", batch = "ownership_indexes")
    public static void repeatedMultiDimensionAudit(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var ownership = ModeEntityOwnershipRegistry.forServer(server);
        var dimensions = List.of(Level.OVERWORLD, Level.NETHER, Level.END);
        var room = RoomId.of("frontline", "qa-" + UUID.randomUUID());
        var initial = ownership.entries().size();
        var entities = new ArrayList<Entity>();
        for (int i = 0; i < 90; i++)
            entities.add(EntityType.ARMOR_STAND.create(server.getLevel(dimensions.get(i % 3))));
        int[] visits = {0};
        try {
            for (int round = 1; round <= 100; round++) {
                for (int i = 0; i < entities.size(); i++) {
                    var entity = entities.get(i);
                    entity.setUUID(new UUID(round, i));
                    entity.getPersistentData().putString("codpattern_room_key", room.encode());
                    helper.assertTrue(ownership.roomIdOf(entity).orElseThrow().equals(room), "legacy tag restoration");
                }
                for (var dimension : dimensions) {
                    ownership.missingEntities(dimension, id -> {
                        if (id.getMostSignificantBits() >= 1 && id.getMostSignificantBits() <= 100) {
                            helper.assertTrue(dimensions.get((int) id.getLeastSignificantBits() % 3).equals(dimension),
                                    "inspected another dimension");
                            visits[0]++;
                        }
                        return false;
                    });
                }
                helper.assertTrue(visits[0] == round * 90, "each entry must be inspected once per audit");
                helper.assertTrue(ownership.clearRoom(room).size() == 90, "room index");
                helper.assertTrue(ownership.entries().size() == initial && ownership.entitiesInRoom(room).isEmpty()
                        && (initial != 0 || ownership.isEmpty()), "retained runtime indexes after clear");
                helper.assertTrue(ownership.entryOf(entities.get(0)).isEmpty(), "UUID unregister restored tag");
            }
            LogUtils.getLogger().info("Ownership audit rounds=100 dimensions=3 perRound=90 visits={} baseline={} retained={}",
                    visits[0], initial, ownership.entries().size() - initial);
            helper.succeed();
        } finally {
            ownership.clearRoom(room);
        }
    }

    @GameTest(template = "empty", batch = "ownership_lifecycle")
    public static void missingUnloadTransferAndStaleGeneration(GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        var ownership = ModeEntityOwnershipRegistry.forServer(server);
        var service = RoomTerminationService.get(server);
        var map = new CodTdmMap(level, "transfer-" + UUID.randomUUID().toString().substring(0, 8),
                new AreaData(BlockPos.ZERO, new BlockPos(10, 10, 10)));
        var room = RoomTerminationService.id(map);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        try {
            map.startGame();
            var cancelled = EntityType.ARMOR_STAND.create(level);
            ownership.register(room, cancelled);
            cancelled.discard();
            ownership.clearMissingEntities(level);
            helper.assertTrue(service.progress(room).pendingEntities() == 0, "discard before join lost its acknowledgement");
            var source = EntityType.ARMOR_STAND.create(level);
            var id = source.getUUID();
            ownership.register(room, source);
            var tags = source.getPersistentData().copy();
            ownership.clearMissingEntities(level);
            helper.assertTrue(ownership.entryOf(id).isEmpty() && service.progress(room).pendingEntities() == 1,
                    "missing before spawn lost the durable record");
            RoomTerminationEvents.entityLoad(new EntityJoinLevelEvent(source, level));
            helper.assertTrue(ownership.entryOf(id).isPresent(), "missing registration did not restore on join");
            source.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            MinecraftForge.EVENT_BUS.post(new EntityLeaveLevelEvent(source, level));
            helper.assertTrue(ownership.entryOf(id).isEmpty() && service.progress(room).pendingEntities() == 1
                    && source.getPersistentData().contains("codpattern_room_key"), "unload removed durable identity");

            var nether = server.getLevel(Level.NETHER);
            var moved = EntityType.ARMOR_STAND.create(nether);
            moved.setUUID(id);
            moved.getPersistentData().merge(tags);
            RoomTerminationEvents.entityLoad(new EntityJoinLevelEvent(moved, nether, true));
            MinecraftForge.EVENT_BUS.post(new EntityLeaveLevelEvent(source, level));
            helper.assertTrue(ownership.entryOf(id).orElseThrow().dimension().equals(Level.NETHER)
                    && ownership.entitiesInRoom(room).size() == 1, "late leave detached destination");

            var stale = EntityType.ARMOR_STAND.create(level);
            stale.setUUID(id);
            stale.getPersistentData().merge(tags).putUUID("codpattern_match_generation", UUID.randomUUID());
            var staleJoin = new EntityJoinLevelEvent(stale, level, true);
            RoomTerminationEvents.entityLoad(staleJoin);
            helper.assertTrue(staleJoin.isCanceled() && stale.isRemoved() && service.progress(room).pendingEntities() == 1
                    && ownership.entryOf(id).isPresent(), "old generation displaced current recovery record");
            moved.discard();
            MinecraftForge.EVENT_BUS.post(new EntityLeaveLevelEvent(moved, nether));
            helper.assertTrue(ownership.entryOf(id).isEmpty() && service.progress(room).pendingEntities() == 0,
                    "discard must acknowledge only the current generation");
            service.forceEnd(server.createCommandSourceStack(), room, service.generation(room));
            map.startGame();
            var late = EntityType.ARMOR_STAND.create(level);
            late.setUUID(id);
            late.getPersistentData().merge(tags);
            var lateJoin = new EntityJoinLevelEvent(late, level, true);
            RoomTerminationEvents.entityLoad(lateJoin);
            helper.assertTrue(lateJoin.isCanceled() && late.isRemoved() && ownership.entryOf(id).isEmpty(),
                    "old entity entered a new match");
            service.forceEnd(server.createCommandSourceStack(), room, service.generation(room));
            helper.succeed();
        } finally {
            ownership.clearRoom(room);
            FPSMCore.getInstance().unregisterMap(map);
        }
    }
}
