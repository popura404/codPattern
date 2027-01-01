package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.google.gson.JsonParser;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.save.FPSMDataManager;
import com.phasetranscrystal.fpsmatch.core.data.save.SaveHolder;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class MapBatchSaveGameTests {
    private MapBatchSaveGameTests() {}

    @GameTest(template = "empty", batch = "map_batch_save", timeoutTicks = 100)
    public static void corruptMiddleMapDoesNotAbortLaterSaves(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var paths = ServerMapStorage.get(level.getServer()).paths();
        var core = FPSMCore.getInstance();
        var manager = core.getFPSMDataManager();
        var area = new AreaData(BlockPos.ZERO, new BlockPos(5, 5, 5));
        String name = "io-" + UUID.randomUUID().toString().substring(0, 6);
        List<CodTdmMap> maps = List.of(new CodTdmMap(level, name + "A", area),
                new CodTdmMap(level, name + "B", area), new CodTdmMap(level, name + "C", area),
                new CodTacticalTdmMap(level, name + "D", area));
        var files = maps.stream().map(map -> paths.map("builtin/" + map.getGameType(), map.getMapName())
                .resolve("map.json")).toList();
        try {
            for (var map : maps) {
                core.registerMap(map.getGameType(), map);
                ModeMapPersistenceRegistry.find(map.getGameType()).orElseThrow().save(map, manager);
                map.setMatchEndTeleportPoint(new SpawnPointData(Level.NETHER, new BlockPos(4, 70, 2), 12F, 3F));
            }
            Path broken = files.get(1);
            String valid = Files.readString(broken);
            Files.writeString(broken, "{broken");
            var report = manager.saveAll();
            helper.assertTrue(report.savedMaps() >= 3 && report.failures().size() == 1,
                    "expected one isolated map failure: " + report);
            var failure = report.failures().get(0);
            helper.assertTrue("frontline".equals(failure.mode()) && maps.get(1).getMapName().equals(failure.map())
                            && broken.equals(failure.path()) && failure.cause() != null && "save-map".equals(failure.step()),
                    "report must identify the broken file and failure step");
            helper.assertTrue(Files.readString(broken).equals("{broken"), "broken B must be untouched");
            for (int i : new int[] {0, 2, 3}) {
                helper.assertTrue(JsonParser.parseString(Files.readString(files.get(i))).getAsJsonObject()
                        .has("matchEndTeleportPoint"), "missing update for " + maps.get(i).getMapName());
            }
            boolean failed = false;
            try {
                ModeMapPersistenceRegistry.find("frontline").orElseThrow().save(maps.get(1), manager);
            } catch (IllegalStateException expected) {
                failed = true;
            }
            helper.assertTrue(failed, "single-map saves must still propagate failures");
            Files.writeString(broken, valid);
            helper.assertTrue(manager.saveAll().failures().isEmpty(), "successful retry clears failures");
            helper.assertTrue(JsonParser.parseString(Files.readString(broken)).getAsJsonObject()
                    .has("matchEndTeleportPoint"), "B must be retryable after repair");
            // The file is valid, so only the last successful load/save can distinguish this edit.
            var confirmed = Files.readString(broken);
            var external = JsonParser.parseString(confirmed).getAsJsonObject();
            external.remove("matchEndTeleportPoint");
            external.addProperty("future", "keep");
            Files.writeString(broken, external.toString());
            var changed = manager.saveAll();
            helper.assertTrue(changed.failures().size() == 1 && changed.failures().get(0).path().equals(broken)
                    && changed.savedMaps() >= 3 && Files.readString(broken).equals(external.toString()),
                    "a valid external change must also survive shutdown");
            Files.writeString(broken, confirmed);
            helper.assertTrue(manager.saveAll().failures().isEmpty(), "restored source is writable");
            System.out.println("PASS bulk save distinguishes deferred V1 updates from an external end point change");
            helper.succeed();
        } finally {
            for (var map : maps) {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
            for (var file : files) {
                Files.deleteIfExists(file);
                Files.deleteIfExists(file.getParent());
            }
        }
    }

    @GameTest(template = "empty", batch = "map_batch_save", timeoutTicks = 100)
    public static void throwingCallbackDoesNotBlockNextRegistration(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = new FPSMDataManager(server);
        String folder = "callback-" + UUID.randomUUID();
        Path root = ServerMapStorage.get(server).paths().legacy()
                .resolve(FPSMDataManager.fixName(server.getWorldData().getLevelName())).resolve(folder);
        try {
            var error = new IllegalStateException("injected callback failure");
            manager.registerData(String.class, folder, new SaveHolder.Builder<>(Codec.STRING)
                    .withWriteHandler(m -> { throw error; }).build());
            manager.registerData(Integer.class, folder, new SaveHolder.Builder<>(Codec.INT)
                    .withWriteHandler(m -> m.saveData(42, "after")).build());
            var report = manager.saveAll();
            helper.assertTrue(report.failures().size() == 1 && report.failures().get(0).cause() == error
                            && report.completedCallbacks() == 1 && "42".equals(Files.readString(root.resolve("after.json"))),
                    "later callback must still persist its data");
            helper.succeed();
        } finally {
            Files.deleteIfExists(root.resolve("after.json"));
            Files.deleteIfExists(root);
        }
    }
}
