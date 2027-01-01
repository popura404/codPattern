package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDelta.Edit;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.gametest.DeploymentClientGameTests;
import com.cdp.codpattern.network.map.DeploymentCommands;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

/** End-to-end coverage for the independently compiled consumer's native, non-editable windows. */
@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentMixedRangeGameTests {
    private DeploymentMixedRangeGameTests() {}

    @GameTest(template = "empty", batch = "deployment_mixed_range", timeoutTicks = 300)
    public static void hiddenWindowBlocksShrinkUntilWholeLayoutFits(GameTestHelper helper) throws IOException {
        var practice = ModeModules.catalog().deploymentProvider("practice");
        if (DeploymentConsumerGameTests.fixtureExpected()) {
            var descriptor = practice.orElseThrow().descriptor();
            helper.assertTrue(descriptor.unifiedAccess().contains(DeploymentDescriptor.Access.RESIZE),
                    "fixture cannot resize");
            exercise(helper, descriptor);
        } else {
            helper.assertTrue(practice.isEmpty(), "unexpected fixture");
            helper.assertTrue(DeploymentSchema.find("frontline").orElseThrow().resize()
                    && DeploymentSchema.find("teamdeathmatch").orElseThrow().resize(), "missing built-in resize");
        }
        helper.succeed();
    }

    private record Attempt(DeploymentResult receipt, List<DeploymentProblem> issues, DeploymentView view) {}

    private static Attempt submit(GameTestHelper helper, RoomId room,
                                  BlockPos pad, DeploymentRange range, List<Edit> edits) {
        var player = MapToolGameTests.player(helper, true, new ArrayList<>());
        var level = helper.getLevel();
        player.setPos(Vec3.atBottomCenterOf(pad.above()));
        level.addNewPlayer(player);
        try (var client = new DeploymentClientGameTests(player, ToolSource.OFF_HAND)) {
            helper.assertTrue(client.negotiate().get(room.gameType()).access().contains(DeploymentDescriptor.Access.RESIZE),
                    "off-hand negotiation lost resize");
            var view = client.read(room);
            var delta = new DeploymentDelta(room, view.revision(), view.fingerprint(), range, edits);
            var op = UUID.randomUUID();
            var queued = client.save(op, delta);
            helper.assertTrue("queued".equals(queued.error()), "mixed save queue " + queued);
            DeploymentSessionService.flushOne(player.server);
            var result = client.status(room, op, DeploymentCommands.digest(delta), false);
            var issues = client.problems(op);
            var after = client.read(room);
            helper.assertTrue(result.success() ? after.revision().equals(result.revision()) : after.equals(view),
                    "revision or rejected baseline " + result);
            return new Attempt(result, issues, after);
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }

    private static void exercise(GameTestHelper h, DeploymentDescriptor d) throws IOException {
        var level = h.getLevel();
        var core = FPSMCore.getInstance();
        var storage = ServerMapStorage.get(level.getServer());
        var registration = storage.migration().registration(d.mode());
        var codec = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(d.mode()).orElseThrow();
        var room = RoomId.of(d.mode(), "range-" + UUID.randomUUID().toString().substring(0, 8));
        var dir = storage.paths().map(registration.directory(), room.mapName());
        var file = dir.resolve("map.json");
        var paths = DeploymentResourcesPlan.paths(d.mode());
        var owners = dir.resolve(paths.get(DeploymentResourcesPlan.OWNERS));
        var fees = dir.resolve(paths.get("fees"));
        var a = h.absolutePos(BlockPos.ZERO).atY(level.getMaxBuildHeight() - 57);
        var b = a.offset(8, 0, 8);
        var window = a.offset(2, 0, 2);
        var inner = a.offset(4, 0, 4);
        var device = a.offset(1, 0, 2);
        var moved = a.offset(5, 0, 6);
        var pads = List.of(a, b, window, inner, device, moved);
        for (var p : pads) h.assertTrue(level.hasChunkAt(p) && level.isEmptyBlock(p)
                && level.isEmptyBlock(p.above()) && level.isEmptyBlock(p.above(2)), "occupied test pad " + p);
        try {
            var hits = new HashMap<BlockPos, DeploymentPicking.Hit>();
            for (var p : pads) {
                level.setBlock(p, Blocks.STONE.defaultBlockState(), 2);
                hits.put(p, DeploymentPicking.trace(level, p.getCenter().add(0, 2, 0), new Vec3(0, -1, 0)));
            }
            var area = new AreaData(a, b.above(6));
            var source = core.getPreBuildGame(d.mode()).apply(level, room.mapName(), area);
            JsonObject doc;
            try {
                doc = codec.captureDefinition(source);
            } finally {
                codec.retire(source);
            }
            var windows = new JsonArray();
            var hidden = new JsonObject();
            hidden.add("use", BlockPos.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, window).result().orElseThrow());
            hidden.addProperty("nativeMetadata", 9007199254740995L);
            windows.add(hidden);
            doc.add("windows", windows);
            var end = MapDefinitionCodec.encode(SpawnPointData.CODEC, new SpawnPointData(Level.NETHER, BlockPos.ZERO, 12, 0));
            doc.add("matchEndTeleportPoint", end);
            var original = codec.createRenamed(level, doc, room.mapName());
            core.registerMap(d.mode(), original);
            StorageFiles.create(file, doc.toString());
            int slot = core.registeredMaps().indexOf(original);
            var shared = new Element("spawn", "reserve", "shared", Map.of("pos", a.above()), 27, 0, Map.of());
            var sector = new Element("zone", "sector", "global", Map.of("first", b, "second", a), 0, 0,
                    Map.of("name", List.of("Zone")));
            var gate = new Element("gate", "checkpoint", "global", Map.of("left", a, "right", b), 0, 0,
                    Map.of("label", List.of("Gate")));
            var unit = new Element("unit", "device", "global", Map.of("pos", device.above()), 0, 0,
                    Map.of("price", List.of("25"), "sector", List.of(sector.id())));
            var seed = submit(h, room, inner, null, List.of(
                    Edit.put(Action.ADD, d.layer(shared.layer()), shared, Map.of("pos", hits.get(a))),
                    Edit.put(Action.ADD, d.layer(sector.layer()), sector, Map.of("first", hits.get(b), "second", hits.get(a))),
                    Edit.put(Action.ADD, d.layer(gate.layer()), gate, Map.of("left", hits.get(a), "right", hits.get(b))),
                    Edit.put(Action.ADD, d.layer(unit.layer()), unit, Map.of("pos", hits.get(device)))));
            h.assertTrue(seed.receipt.success() && seed.view.elements().size() == 4
                    && level.getBlockState(device.above()).is(Blocks.GOLD_BLOCK), "seed " + seed);
            var oldMap = core.registeredMaps().get(slot);
            var before = List.of(Files.readString(file), Files.readString(owners), Files.readString(fees));
            var resize = new DeploymentRange(window, area.pos2(), hits.get(window), null);
            var refused = submit(h, room, inner, resize, List.of());
            h.assertTrue("outside_range".equals(refused.receipt.error()) && !refused.issues.isEmpty()
                    && refused.issues.get(0).element().equals(shared.id()) && "pos".equals(refused.issues.get(0).field()),
                    "missing out-of-bounds location " + refused);
            var changes = new ArrayList<Edit>();
            for (var old : seed.view.elements()) {
                var next = new LinkedHashMap<>(old.anchors());
                var rays = new LinkedHashMap<String, DeploymentPicking.Hit>();
                old.anchors().forEach((key, pos) -> {
                    if (pos.equals(b)) return;
                    var to = pos.equals(device.above()) ? moved : inner;
                    next.put(key, pos.getY() == a.getY() ? to : to.above());
                    rays.put(key, hits.get(to));
                });
                changes.add(Edit.put(Action.MOVE, d.layer(old.layer()),
                        new Element(old.id(), old.layer(), old.scope(), next, old.yaw(), old.pitch(), old.fields()), rays));
            }
            var excluded = submit(h, room, inner,
                    new DeploymentRange(inner, area.pos2(), hits.get(inner), null), changes);
            h.assertTrue(!excluded.receipt.success() && excluded.issues.stream().anyMatch(problem ->
                    "hidden_bounds".equals(problem.code()) && "windows.0".equals(problem.field())),
                    "hidden element not validated " + excluded);
            h.assertTrue(before.equals(List.of(Files.readString(file), Files.readString(owners), Files.readString(fees)))
                    && core.registeredMaps().get(slot) == oldMap && oldMap.mapArea.equals(area)
                    && level.getBlockState(device.above()).is(Blocks.GOLD_BLOCK) && level.isEmptyBlock(moved.above()),
                    "rejected shrink changed an image");
            var accepted = submit(h, room, inner, resize, changes);
            var next = core.registeredMaps().get(slot);
            var saved = registration.readDefinition(Files.readString(file));
            var expected = new AreaData(window, area.pos2());
            var center = BlockPos.containing(expected.getAABB().getCenter());
            h.assertTrue(accepted.receipt.success() && !accepted.view.revision().equals(seed.view.revision())
                    && accepted.view.elements().equals(changes.stream().map(Edit::value).toList())
                    && next != oldMap && !core.isRegistered(oldMap) && next.mapArea.equals(expected)
                    && center.equals(next.getMapTeams().getSpectatorTeam().getSpawnPointsData().get(0).getPosition())
                    && level.isEmptyBlock(device.above()) && level.getBlockState(moved.above()).is(Blocks.GOLD_BLOCK)
                    && saved.get("windows").equals(windows) && saved.get("matchEndTeleportPoint").equals(end),
                    "mixed shrink did not publish the final frame " + accepted);
            var delete = new Edit(Action.DELETE, DeploymentDelta.Key.of(d.layer(unit.layer()), unit),
                    null, "", -1, Map.of(), Map.of());
            var cleared = submit(h, room, inner, null, List.of(delete));
            h.assertTrue(cleared.receipt.success() && level.isEmptyBlock(moved.above())
                    && !DeploymentGateway.hasAssets(level.getServer(), room), "resource release " + cleared);
            System.out.println("PASS T09 V2 hidden window and visible anchor rejected, four edits and shrink in one save, "
                    + "reversed box, checkpoint, shared spawn, managed block, external endpoint and spectator center");
        } finally {
            core.getMapByTypeWithName(d.mode(), room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                codec.retire(map);
            });
            for (var p : List.of(device.above(), moved.above()))
                if (level.getBlockState(p).is(Blocks.GOLD_BLOCK)) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
            for (var pad : pads) level.setBlock(pad, Blocks.AIR.defaultBlockState(), 2);
        }
    }
}
