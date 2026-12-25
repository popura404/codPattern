package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.gametest.RoomSyncGameTests;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.scores.Team;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.INITIAL;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentReplacementGameTests {
    private DeploymentReplacementGameTests() { }

    @GameTest(template = "empty", batch = "deployment_replacement", timeoutTicks = 300)
    public static void replaceAndPlayWithTransferredTeams(GameTestHelper helper) throws Exception {
        var admin = MapToolGameTests.player(helper, true, new ArrayList<>());
        var level = helper.getLevel();
        var floor = helper.absolutePos(new BlockPos(0, 5, 0));
        var previous = level.getBlockState(floor);
        var names = new HashSet<>(level.getScoreboard().getTeamNames());
        try {
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            admin.setPos(Vec3.atBottomCenterOf(floor.above()));
            level.addNewPlayer(admin);
            var hit = DeploymentPicking.trace(level, floor.getCenter().add(0, 2, 0), new Vec3(0, -1, 0));
            for (String mode : List.of("frontline", "teamdeathmatch")) {
                exercise(helper, admin, mode, hit);
                helper.assertTrue(names.equals(new HashSet<>(level.getScoreboard().getTeamNames())), "team leak after retirement");
            }
        } finally {
            level.removePlayerImmediately(admin, Entity.RemovalReason.DISCARDED);
            level.setBlock(floor, previous, 2);
        }
        helper.succeed();
    }

    private static void exercise(GameTestHelper helper, ServerPlayer admin, String mode,
                                 DeploymentPicking.Hit hit) throws Exception {
        var core = FPSMCore.getInstance();
        var level = helper.getLevel();
        var server = level.getServer();
        var storage = ServerMapStorage.get(server);
        var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var registration = storage.migration().registration(mode);
        String name = "resize-" + UUID.randomUUID().toString().substring(0, 8);
        var room = RoomId.of(mode, name);
        var file = storage.paths().map(registration.directory(), name).resolve("map.json");
        var floor = hit.block();
        var bounds = new AreaData(floor.offset(-2, 0, -2), floor.offset(4, 5, 4));
        var next = new AreaData(floor, floor.offset(4, 7, 4));
        var range = new DeploymentRange(next.pos1(), next.pos2(), hit, null);
        // World-loaded teams may have an existing scoreboard entry. Never claim its retirement rights.
        var borrowed = level.getScoreboard().addPlayerTeam(mode + "_" + name + "_specgru");
        var original = (CodTdmMap) core.getPreBuildGame(mode).apply(level, name, bounds);
        core.registerMap(mode, original);
        try {
            var team = original.getMapTeams().getTeamByName("kortac").orElseThrow();
            team.getPlayerTeam().setNameTagVisibility(Team.Visibility.NEVER);
            var kit = new ItemStack(Items.STONE, 3);
            original.addKits(team, kit);
            var oldPoint = new SpawnPointData(level.dimension(), floor.above().west(), 35, -8);
            var retained = new SpawnPointData(level.dimension(), floor.above(), 10, 12);
            team.restoreSettings(4, new TeamSpawnProfile(List.of(oldPoint), List.of(retained)));
            original.setMatchEndTeleportPoint(new SpawnPointData(level.dimension(), floor.offset(7, 1, 0), -22, 0));
            var patch = PlayerStateRules.inherit().lockFood(15);
            core.playerStateRules().setRoom(original, patch);
            var document = provider.captureDefinition(original);
            document.getAsJsonObject("areaData").addProperty("opaque", "preserve");
            document.getAsJsonObject("matchEndTeleportPoint").addProperty("custom", 5);
            var source = document.getAsJsonObject("teams").getAsJsonObject("kortac")
                    .getAsJsonArray("initialSpawnPoints").get(0).getAsJsonObject();
            source.addProperty("source", 9007199254740995L);
            StorageFiles.create(file, document.toString());
            var base = DeploymentSnapshot.capture(server, room);
            var point = new DeploymentSnapshot.Point(0, "kortac", INITIAL, base.dimension(), floor.above(), 90, -8);
            var layer = new Layer("kortac", INITIAL, List.of(new Entry(point, hit)));
            var changes = new DeploymentChangeSet(room, base.revision(), List.of(layer), range);
            helper.assertTrue("outside_range".equals(DeploymentCommitService.commit(admin, base,
                    new DeploymentChangeSet(room, base.revision(), List.of(), range)).error()), "silent shrink");
            helper.assertTrue("range_invalid".equals(DeploymentCommitService.commit(admin, base,
                    new DeploymentChangeSet(room, base.revision(), List.of(layer),
                            new DeploymentRange(next.pos1(), next.pos2(), null, null))).error()), "unverified XZ");
            var owned = original.getMapTeams().createdScoreboardTeamNames();
            var entries = original.getMapTeams().replacementTeams();
            var oldHandle = original.roomHandle();
            int slot = core.registeredMaps().indexOf(original);
            level.getScoreboard().addPlayerToTeam("foreign-owner", borrowed);
            try {
                var denied = DeploymentCommitService.commit(admin, base, changes);
                helper.assertTrue("save_failed".equals(denied.error()) && borrowed.getPlayers().contains("foreign-owner")
                        && Files.readString(file).equals(document.toString()), "foreign scoreboard member ignored");
            } finally {
                level.getScoreboard().removePlayerFromTeam("foreign-owner", borrowed);
            }
            var stages = List.of(Stage.PREPARED, Stage.BEFORE_WRITE, Stage.PUBLISHED, Stage.SWAPPED, Stage.TRANSFERRED);
            for (Stage trigger : stages) {
                var visited = new ArrayList<Stage>();
                var failed = DeploymentCommitService.commit(admin, base, changes, stage -> {
                    visited.add(stage);
                    if (stage == trigger) throw new IOException("Injected replacement failure " + stage);
                });
                helper.assertTrue("save_failed".equals(failed.error()) && visited.contains(trigger)
                        && original == core.registeredMaps().get(slot) && core.isRegistered(original)
                        && core.getMapByTypeWithName(mode, name).orElseThrow() == original
                        && original.roomHandle() == oldHandle && bounds.equals(original.mapArea)
                        && original.getMapTeams().createdScoreboardTeamNames().equals(owned)
                        && original.getMapTeams().replacementTeams().equals(entries)
                        && team.getPlayerTeam().getNameTagVisibility() == Team.Visibility.NEVER
                        && core.playerStateRules().roomPatch(original).orElseThrow().equals(patch)
                        && base.equals(DeploymentSnapshot.capture(server, room))
                        && Files.readString(file).equals(document.toString()), "rollback failed at " + trigger + ": " + failed);
            }
            var visited = new ArrayList<Stage>();
            var result = DeploymentCommitService.commit(admin, base, changes, visited::add);
            helper.assertTrue(result.success() && visited.equals(stages) && !result.revision().equals(base.revision()),
                    "replacement failed " + result + " " + visited);
            var updated = (CodTdmMap) core.getMapByTypeWithName(mode, name).orElseThrow();
            var updatedKit = updated.getStartKits().get("kortac").get(0);
            helper.assertTrue(updatedKit != kit && ItemStack.matches(kit, updatedKit)
                            && team.getPlayerTeam().getNameTagVisibility() == Team.Visibility.NEVER,
                    "kit configuration or scoreboard visibility lost");
            helper.assertTrue(updated != original && !core.isRegistered(original) && updated == core.registeredMaps().get(slot)
                            && core.getMapByPosition(level, floor.above()).orElseThrow() == updated
                            && core.getMapByPosition(level, oldPoint.getPosition()).orElse(null) != updated
                            && original.roomHandle() == oldHandle && updated.roomHandle() != oldHandle
                            && next.equals(updated.roomHandle().summaryPort().mapArea())
                            && updated.getMapTeams().createdScoreboardTeamNames().equals(owned)
                            && updated.getMapTeams().replacementTeams().equals(entries)
                            && core.playerStateRules().roomPatch(updated).orElseThrow().equals(patch)
                            && core.playerStateRules().roomPatch(original).isEmpty(),
                    "index, rule or ownership exchange failed");
            provider.retire(original);
            helper.assertTrue(entries.equals(updated.getMapTeams().replacementTeams()), "retired old map broke scoreboard");
            var center = BlockPos.containing(next.getAABB().getCenter());
            helper.assertTrue(center.equals(updated.getMapTeams().getSpectatorTeam().getSpawnPointsData().get(0).getPosition())
                    && "stale".equals(DeploymentCommitService.commit(admin, base, changes).error()), "center or stale identity");
            var area = MapDefinitionCodec.encode(AreaData.CODEC, next);
            area.addProperty("opaque", "preserve");
            document.add("areaData", area);
            source.addProperty("Yaw", 90);
            source.add("Position", MapDefinitionCodec.encode(SpawnPointData.CODEC, retained).get("Position"));
            var difference = MapDefinitionComparison.compare(document, registration.readDefinition(Files.readString(file)));
            helper.assertTrue(difference.matches(), "resize modified unrelated fields " + difference.differences());
            RoomSyncGameTests.assertNextRound(helper, updated,
                    MinimapArea.fromBlockBounds(level.dimension().location(), next.getBlockInclusiveAABB()),
                    CodTdmConfig.getConfig().getScoreLimit());
        } finally {
            core.getMapByTypeWithName(mode, name).ifPresent(live -> {
                core.unregisterMap(live);
                provider.retire(live);
            });
            helper.assertTrue(level.getScoreboard().getPlayerTeam(borrowed.getName()) == borrowed, "borrowed team removed");
            level.getScoreboard().removePlayerTeam(borrowed);
        }
    }
}
