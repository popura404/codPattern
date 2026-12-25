package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.deployment.DeploymentCreationService;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.management.EndTeleportService;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentCreationGameTests {
    private DeploymentCreationGameTests() { }

    @GameTest(template = "empty", batch = "deployment_creation", timeoutTicks = 300)
    public static void createAndReloadTwoModesWithServerRays(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        var admin = MapToolGameTests.player(helper, true, new ArrayList<>());
        var denied = MapToolGameTests.player(helper, false, new ArrayList<>());
        var storage = ServerMapStorage.get(server);
        var defaults = storage.paths().defaults();
        byte[] before = Files.exists(defaults) ? Files.readAllBytes(defaults) : null;
        var a = helper.absolutePos(new BlockPos(0, 5, 0));
        var b = a.offset(2, 0, 2);
        var previousA = level.getBlockState(a);
        var previousB = level.getBlockState(b);
        String name = "Build-" + UUID.randomUUID().toString().substring(0, 7);
        try {
            level.setBlock(a, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(b, Blocks.CHEST.defaultBlockState(), 2);
            admin.setPos(Vec3.atBottomCenterOf(a.above()));
            level.addNewPlayer(admin);
            var first = DeploymentPicking.trace(level, a.getCenter().add(0, 2, 0), new Vec3(0, -1, 0));
            var second = DeploymentPicking.trace(level, b.getCenter().add(0, 2, 0), new Vec3(0, -1, 0));
            var invalid = new DeploymentCreation("frontline", name, first, second, null, null);
            helper.assertTrue("zero_y".equals(DeploymentCreationService.create(admin, invalid).error()), "same-height area");
            var input = new DeploymentCreation("frontline", name, first, second, a.getY(), a.getY() + 5);
            helper.assertTrue("denied".equals(DeploymentCreationService.create(denied, input).error()), "non-admin");
            level.setBlock(a, Blocks.WATER.defaultBlockState(), 2);
            helper.assertTrue("fluid".equals(DeploymentCreationService.create(admin, input).error()),
                    "server must detect changed water occlusion");
            level.setBlock(a, Blocks.STONE.defaultBlockState(), 2);
            Files.createDirectories(defaults.getParent());
            Files.writeString(defaults, "{broken");
            assertFailure(helper, admin, input, "defaults_unavailable");
            helper.assertTrue(Files.readString(defaults).equals("{broken"), "invalid defaults must remain intact");
            Files.delete(defaults);
            var endpoint = new SpawnPointData(level.dimension(), a.offset(7, 2, 7), 42, 0);
            EndTeleportService.save(admin, null, storage.defaults().read().revision(), endpoint);
            String defaultHash = StorageFiles.digest(defaults);
            testResourceAndStorageFailures(helper, admin, input);
            for (String mode : List.of("frontline", "teamdeathmatch")) {
                var request = new DeploymentCreation(mode, " " + name + " ", first, second, input.minY(), input.maxY());
                assertReload(helper, admin, request, endpoint);
            }
            helper.assertTrue(defaultHash.equals(StorageFiles.digest(defaults)), "creation must not rewrite defaults");
        } finally {
            level.removePlayerImmediately(admin, Entity.RemovalReason.DISCARDED);
            level.setBlock(a, previousA, 2);
            level.setBlock(b, previousB, 2);
            if (before == null) Files.deleteIfExists(defaults);
            else Files.write(defaults, before);
        }
        helper.succeed();
    }

    private static void assertReload(GameTestHelper helper, ServerPlayer player, DeploymentCreation request,
                                     SpawnPointData endpoint) throws Exception {
        var storage = ServerMapStorage.get(player.server);
        var core = FPSMCore.getInstance();
        String mode = request.mode();
        String name = request.name().trim();
        var registration = storage.migration().registration(mode);
        var file = storage.paths().map(registration.directory(), name).resolve("map.json");
        var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var result = DeploymentCreationService.create(player, request);
        helper.assertTrue(result.success() && result.room().mapName().equals(name), "create " + mode + ": " + result);
        try {
            var base = DeploymentSnapshot.capture(player.server, result.room());
            helper.assertTrue(base.revision().equals(result.revision()) && base.points().isEmpty() && base.endConfigured(),
                    "new empty maps must have a confirmed baseline");
            var collision = new DeploymentCreation(mode, name.toUpperCase(Locale.ROOT), request.first(), request.second(),
                    request.minY(), request.maxY());
            helper.assertTrue(DeploymentCreationService.create(player, collision).error().equals("duplicate_map"),
                    "case-only duplicate");
            String hash = StorageFiles.digest(file);
            for (int pass = 0; pass < 2; pass++) {
                var map = core.getMapByTypeWithName(mode, name).orElseThrow();
                core.unregisterMap(map);
                provider.retire(map);
                var json = registration.readDefinition(Files.readString(file));
                var reloaded = provider.createRenamed(player.serverLevel(), json, name);
                core.registerMap(mode, reloaded);
                var detail = MapManagementService.detail(player.server, result.room()).orElseThrow();
                helper.assertTrue(detail.pos1().equals(request.a()) && detail.pos2().equals(request.b())
                                && detail.endPoint().orElseThrow().equals(endpoint) && StorageFiles.digest(file).equals(hash),
                        "reload changed bounds, copied default or source");
            }
        } finally {
            core.getMapByTypeWithName(mode, name).ifPresent(map -> { core.unregisterMap(map); provider.retire(map); });
        }
    }

    private static void testResourceAndStorageFailures(GameTestHelper helper, ServerPlayer admin,
                                                       DeploymentCreation input) throws Exception {
        var scoreboard = helper.getLevel().getScoreboard();
        var existing = scoreboard.addPlayerTeam("frontline_" + input.name() + "_kortac");
        try {
            assertFailure(helper, admin, input, "create_failed");
            helper.assertTrue(scoreboard.getPlayerTeam(existing.getName()) == existing, "unrelated team lost");
        } finally {
            scoreboard.removePlayerTeam(existing);
        }
        var core = FPSMCore.getInstance();
        var factory = core.getPreBuildGame(input.mode());
        var target = ServerMapStorage.get(admin.server).paths().map("builtin/frontline", input.name()).resolve("map.json");
        try {
            core.registerGameType(input.mode(), (level, name, area) -> {
                // Force the real storage adapter to reject the destination after player/team registration.
                try { Files.createDirectory(target); }
                catch (IOException failure) { throw new UncheckedIOException(failure); }
                return factory.apply(level, name, area);
            });
            assertFailure(helper, admin, input, "create_failed");
        } finally {
            core.registerGameType(input.mode(), factory);
        }
    }

    private static void assertFailure(GameTestHelper helper, ServerPlayer player, DeploymentCreation input, String error) {
        var before = new HashSet<>(helper.getLevel().getScoreboard().getTeamNames());
        var result = DeploymentCreationService.create(player, input);
        var target = ServerMapStorage.get(player.server).paths().map("builtin/frontline", input.name());
        helper.assertTrue(error.equals(result.error()) && !FPSMCore.getInstance().isRegistered(input.mode(), input.name())
                        && !Files.exists(target) && before.equals(new HashSet<>(helper.getLevel().getScoreboard().getTeamNames())),
                "creation rollback failed: " + result);
    }
}
