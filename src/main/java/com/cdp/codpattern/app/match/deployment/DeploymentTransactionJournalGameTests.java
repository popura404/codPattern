package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;
import com.cdp.codpattern.app.match.deployment.DeploymentTransactionJournal.Boundary;
import com.cdp.codpattern.app.match.deployment.api.DeploymentView;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.gametest.DeploymentClientGameTests;
import com.cdp.codpattern.network.map.DeploymentCommands;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.resources.ResourceLocation;
import com.cdp.codpattern.config.storage.MapStoragePaths;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentTransactionJournalGameTests {
    private DeploymentTransactionJournalGameTests() {}

    private static ServerPlayer admin(GameTestHelper h) {
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                1, ToolKind.DEPLOYMENT, ToolSource.KEY, null));
        return player;
    }

    private static BaseMap createFixture(GameTestHelper h, RoomId room, BlockPos first, BlockPos second) {
        var level = h.getLevel();
        var admin = MapToolGameTests.player(h, true, new ArrayList<>());
        var a = level.getBlockState(first);
        var b = level.getBlockState(second);
        h.assertTrue(a.isAir() && b.isAir(), "test corners occupied");
        admin.setPos(Vec3.atBottomCenterOf(first.above()));
        level.addNewPlayer(admin);
        try (var client = new DeploymentClientGameTests(admin, ToolSource.KEY)) {
            client.negotiate();
            var bypass = MapCreationService.instance().createMap(admin, room.gameType(), room.mapName(), first, second);
            h.assertTrue("denied".equals(bypass.code()), "unjournaled creation was accepted");
            level.setBlock(first, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(second, Blocks.STONE.defaultBlockState(), 2);
            var down = new Vec3(0, -1, 0);
            var request = new DeploymentCreation(room.gameType(), room.mapName(),
                    DeploymentPicking.trace(level, first.getCenter().add(0, 1, 0), down),
                    DeploymentPicking.trace(level, second.getCenter().add(0, 1, 0), down), null, null);
            var id = UUID.randomUUID();
            h.assertTrue("queued".equals(client.create(id, request).error()), "expected queued creation");
            DeploymentSessionService.flushOne(level.getServer());
            var created = client.status(room, id, DeploymentCommands.digest(request), true);
            h.assertTrue(created.success(), "fixture creation " + created);
            return FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName()).orElseThrow();
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(admin));
            level.removePlayerImmediately(admin, Entity.RemovalReason.DISCARDED);
            level.setBlock(first, a, 2);
            level.setBlock(second, b, 2);
        }
    }

    private static final class PowerLoss extends Error {}

    @GameTest(template = "empty", batch = "deployment_resources", timeoutTicks = 300)
    public static void fileAndWorldFaultsRestoreRegisteredResources(GameTestHelper h) throws IOException {
        boolean exercised = false;
        for (var provider : ModeModules.catalog().deploymentProviders().values()) {
            var resources = provider.resources();
            if (resources.isEmpty() || !resources.get().files().containsKey("fees")
                    || !resources.get().blocks().containsKey("device")) continue;
            exerciseResources(h, provider);
            exercised = true;
            if (Boolean.getBoolean("deployment.fixture.measure")) {
                measureCombined(h, provider);
                return;
            }
        }
        h.assertTrue(exercised || !DeploymentConsumerGameTests.fixtureExpected(), "missing fixture resources");
        h.succeed();
    }

    /** Opt-in profile, always using a disposable world. Each callback executes only one transaction. */
    private static void measureCombined(GameTestHelper h, DeploymentProvider provider) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof net.minecraft.gametest.framework.GameTestServer,
                "Dedicated GameTest world required");
        var origin = DeploymentBlockGameTests.findAirVolume(h);
        var first = origin.offset(-1,-1,-1);
        var second = origin.offset(4,16,4);
        var player = admin(h);
        var server = player.server;
        var storage = ServerMapStorage.get(server);
        var mode = provider.descriptor().mode();
        var room = RoomId.of(mode, "bulk-" + UUID.randomUUID().toString().substring(0,8));
        var registration = storage.migration().registration(mode);
        var codec = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var root = storage.paths().map(registration.directory(), room.mapName());
        var definition = root.resolve("map.json");
        var core = FPSMCore.getInstance();
        h.assertTrue(core.isRegistered(createFixture(h, room, first, second)), "bulk creation failed");
        int tick = 0;
        for (int cells : List.of(1,64,256)) for (int i=0; i<12; i++) {
            final int iteration = i;
            h.runAfterDelay(++tick, () -> {
                boolean add = iteration % 2 == 0;
                try {
                    var map = core.getMapByTypeWithName(mode,room.mapName()).orElseThrow();
                    var elements = new ArrayList<DeploymentData.Element>();
                    if (add) {
                        elements.add(new DeploymentData.Element("sec","sector","global",
                                Map.of("first",first,"second",second),0,0,Map.of("name",List.of("Zone"))));
                        for (int k=0;k<cells;k++) {
                            var pos = origin.offset(k % 4,k / 16,(k / 4) % 4);
                            elements.add(new DeploymentData.Element(k==0 ? "benchmark" : "obj-"+k,"device","global",
                                    Map.of("pos",pos),0,0,Map.of("sector",List.of("sec"),"price",List.of("25"),
                                    "material",List.of("gold"))));
                        }
                    }
                    var t = new long[11];
                    int[] writes = {0};
                    t[0] = System.nanoTime();
                    var view = DeploymentGateway.capture(DeploymentSessionService.find(player),room);
                    var original = Files.readString(definition);
                    var source = new DeploymentWriter.Base(room,view.revision(),view.dimension(),
                            registration.readDefinition(original),codec.captureDefinition(map),view.elements());
                    t[1] = System.nanoTime();
                    var candidate = new DeploymentWriter.Candidate(first,second,List.copyOf(elements),
                            Set.of("sector","device"),Set.of());
                    var prepared = provider.writer().orElseThrow().prepare(source,candidate);
                    var problems = provider.validator().orElseThrow().validate(prepared,candidate,
                            com.cdp.codpattern.app.match.deployment.api.DeploymentValidator.Purpose.SAVE);
                    h.assertTrue(problems.isEmpty(),"bulk validation " + problems);
                    var publication = new DeploymentPublication(definition,registration,original,
                            prepared.persisted().toString(),prepared.persisted(),prepared.runtime());
                    t[2] = System.nanoTime();
                    var plan = DeploymentResourcesPlan.prepare(provider,level,source,candidate,root);
                    h.assertTrue(plan.blocks().size()==cells && plan.after().size()==15,"incomplete plan");
                    t[3] = System.nanoTime();
                    try (var guard = storage.beginManagement(mode)) {
                        var result = DeploymentTransactionJournal.commit(storage,guard,player,UUID.randomUUID(),
                                "f".repeat(64),view,publication,new DeploymentReplacement(map,codec,publication),
                                stage -> {
                                    if (stage==Stage.BEFORE_WRITE) t[5] = System.nanoTime();
                                    if (stage==Stage.TRANSFERRED) t[8] = System.nanoTime();
                                },plan,boundary -> {
                                    switch (boundary) {
                                        case BEFORE_PREPARE -> t[4] = System.nanoTime();
                                        case AFTER_FILE -> writes[0]++;
                                        case BEFORE_WORLD -> t[6] = System.nanoTime();
                                        case AFTER_WORLD -> t[7] = System.nanoTime();
                                        case BEFORE_DECISION -> t[9] = System.nanoTime();
                                    }
                                });
                        h.assertTrue(result.success(),"bulk publication " + result);
                    }
                    t[10] = System.nanoTime();
                    h.assertTrue(writes[0]==16 && !storage.blocked(mode),"expected one publication per file");
                    for (var id : plan.after().keySet()) {
                        var file = root.resolve(plan.paths().get(id));
                        h.assertTrue(add ? Files.readString(file).equals(plan.after().get(id).orElseThrow())
                                : Files.notExists(file),"after image " + id);
                    }
                    var out = new StringBuilder("P05 combined files=16 cells=").append(cells)
                            .append(" round=").append(iteration).append(" add=").append(add);
                    var labels = List.of("read","encode","resources","status","journal","files","world",
                            "transfer","verify","decision");
                    for (int j=1;j<t.length;j++) out.append(' ').append(labels.get(j-1)).append("Us=")
                            .append((t[j]-t[j-1])/1000);
                    System.out.println(out.append(" totalUs=").append((t[10]-t[0])/1000));
                    if (iteration==11 && cells==256) {
                        var current = core.getMapByTypeWithName(mode,room.mapName()).orElseThrow();
                        core.unregisterMap(current);
                        codec.retire(current);
                        DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
                        h.succeed();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
    }

    private static void exerciseResources(GameTestHelper h, DeploymentProvider provider) throws IOException {
        var player = admin(h);
        var level = player.serverLevel();
        var server = player.server;
        var storage = ServerMapStorage.get(server);
        var core = FPSMCore.getInstance();
        var mode = provider.descriptor().mode();
        var room = RoomId.of(mode, "multi-" + UUID.randomUUID().toString().substring(0, 8));
        var codec = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var registration = storage.migration().registration(mode);
        var root = storage.paths().map(registration.directory(), room.mapName());
        var paths = DeploymentResourcesPlan.paths(mode);
        var definition = root.resolve("map.json");
        var attachment = root.resolve(paths.get("fees"));
        var owners = root.resolve(paths.get(DeploymentResourcesPlan.OWNERS));
        var cell = h.absolutePos(new BlockPos(1, 6, 1)).atY(level.getMaxBuildHeight()-36);
        var first = cell.offset(-1, -1, -1);
        var second = cell.offset(2, 2, 2);
        var original = level.getBlockState(cell);
        h.assertTrue(original.isAir(), "occupied test cell");
        var created = createFixture(h, room, first, second);
        h.assertTrue(core.isRegistered(created), "multi-file fixture failed");
        try {
            var view = DeploymentGateway.capture(DeploymentSessionService.find(player), room);
            String before = Files.readString(definition);
            var runtime = codec.captureDefinition(created);
            var source = new DeploymentWriter.Base(room, view.revision(), view.dimension(),
                    registration.readDefinition(before), runtime, view.elements());
            var sector = new DeploymentData.Element("sec", "sector", "global", Map.of("first", first, "second", second),
                    0, 0, Map.of("name", List.of("Zone")));
            var device = new DeploymentData.Element("unit", "device", "global", Map.of("pos", cell), 0, 0,
                    Map.of("price", List.of("25"), "sector", List.of("sec"), "material", List.of("gold")));
            var candidate = new DeploymentWriter.Candidate(first, second, List.of(sector, device),
                    Set.of("device", "sector"), Set.of());
            var prepared = provider.writer().orElseThrow().prepare(source, candidate);
            var publication = new DeploymentPublication(definition, registration, before, prepared.persisted().toString(),
                    prepared.persisted(), prepared.runtime());
            var plan = DeploymentResourcesPlan.prepare(provider, level, source, candidate, root);
            h.assertTrue(plan.after().size() == 2 && plan.blocks().size() == 1, "missing fixture resources");
            String digest = "e".repeat(64);
            var empty = new DeploymentResourcesPlan(paths, Map.of("fees", Optional.empty()),
                    Map.of("fees", Optional.of("")), List.of());
            var detached = DeploymentTransactionJournal.begin(storage, player, UUID.randomUUID(), digest, view, publication, empty);
            StorageFiles.create(attachment, "different");
            try {
                detached.recoverOne(server);
                throw new AssertionError("overwrote unrelated attachment");
            } catch (IOException expected) {
                h.assertTrue("different".equals(Files.readString(attachment)), "attachment lost");
            }
            StorageFiles.write(attachment, "");
            detached.recoverOne(server);
            h.assertTrue(Files.notExists(attachment), "absent and empty collapsed");
            for (var stage : List.of(Boundary.BEFORE_FILE, Boundary.AFTER_FILE,
                    Boundary.BEFORE_WORLD, Boundary.AFTER_WORLD, Boundary.BEFORE_DECISION)) {
                int files = stage == Boundary.BEFORE_FILE || stage == Boundary.AFTER_FILE ? 3 : 1;
                for (int number = 1; number <= files; number++) {
                    int stop = number;
                    int[] seen = {0};
                    var operation = UUID.randomUUID();
                    try (var guard = storage.beginManagement(mode)) {
                        var result = DeploymentTransactionJournal.commit(storage, guard, player, operation, digest, view,
                                publication, new DeploymentReplacement(created, codec, publication), at -> {},
                                plan, at -> {
                                    if (at == stage && ++seen[0] == stop) {
                                        if (at == Boundary.BEFORE_DECISION) throw new IOException("rollback after transfer");
                                        throw new PowerLoss();
                                    }
                                });
                        h.assertTrue(stage == Boundary.BEFORE_DECISION && result.error().equals("save_failed"),
                                "expected resource interruption at " + stage + " " + result);
                    } catch (PowerLoss expected) {
                        h.assertTrue(seen[0] == stop, "fault not reached");
                        if (stage == Boundary.BEFORE_FILE && number == 1) {
                            h.assertTrue(Files.notExists(owners), "Expected only a pending after-image");
                            missingGold(h, storage, player.getUUID(), operation);
                        }
                    }
                    for (int i = 0; i < 2; i++)
                        h.assertTrue(DeploymentTransactionJournal.recover(server), "restart " + stage);
                    h.assertTrue(before.equals(Files.readString(definition)) && Files.notExists(attachment)
                            && Files.notExists(owners) && original.equals(level.getBlockState(cell))
                            && core.isRegistered(created) && !storage.blocked(mode)
                            && "save_failed".equals(DeploymentTransactionJournal.status(player, room, operation, digest).error()),
                            "transaction not rolled back at " + stage + " #" + stop);
                }
            }
            var id = UUID.randomUUID();
            try (var guard = storage.beginManagement(mode)) {
                var result = DeploymentTransactionJournal.commit(storage, guard, player, id, digest, view, publication,
                        new DeploymentReplacement(created, codec, publication), at -> {}, plan, at -> {
                            if (at == Boundary.COMMITTED) throw new PowerLoss();
                        });
                throw new AssertionError("did not interrupt after decision " + result);
            } catch (PowerLoss expected) {
                // Reproduce independently persisted images, with an old chunk and missing fee attachment.
                Files.delete(attachment);
                level.setBlock(cell, original, 2);
            }
            for (int i = 0; i < 2; i++) h.assertTrue(DeploymentTransactionJournal.recover(server), "committed restart");
            publication.verify();
            h.assertTrue(DeploymentTransactionJournal.status(player, room, id, digest).success()
                    && level.getBlockState(cell).is(net.minecraft.world.level.block.Blocks.GOLD_BLOCK)
                    && plan.after().get("fees").orElseThrow().equals(Files.readString(attachment))
                    && plan.after().get(DeploymentResourcesPlan.OWNERS).orElseThrow().equals(Files.readString(owners))
                    && !storage.blocked(mode), "committed resources failed to converge");
            var current = core.getMapByTypeWithName(mode, room.mapName()).orElseThrow();
            var after = DeploymentGateway.capture(DeploymentSessionService.find(player), room);
            var reverse = new DeploymentPublication(definition, registration, publication.updated(), before,
                    registration.readDefinition(before), runtime);
            var remove = new DeploymentResourcesPlan(paths, plan.after(), plan.before(),
                    List.of(DeploymentBlocks.prepare(level, cell, "unit", "minecraft:gold_block", "minecraft:air", false)));
            var removal = UUID.randomUUID();
            try (var guard = storage.beginManagement(mode)) {
                var result = DeploymentTransactionJournal.commit(storage, guard, player, removal, digest, after,
                        reverse, new DeploymentReplacement(current, codec, reverse), at -> {}, remove, at -> {
                            if (at == Boundary.BEFORE_CLEANUP) throw new IOException("delayed durability proof");
                        });
                h.assertTrue(result.success() && Files.notExists(owners) && Files.notExists(attachment)
                        && original.equals(level.getBlockState(cell)), "resource removal failed " + result);
            }
            missingGold(h, storage, player.getUUID(), removal); // only the pending before-image remains
            h.assertTrue(storage.blocked(mode) && DeploymentTransactionJournal.reserved(server, after.dimension(), cell),
                    "pending world write accepted another edit");
            var secondLock = UUID.randomUUID();
            storage.holdDeployment(mode, secondLock);
            try {
                DeploymentTransactionJournal.retry(server);
                h.assertTrue(storage.blocked(mode) && !DeploymentTransactionJournal.reserved(server, after.dimension(), cell),
                        "durability verification interfered with another lock");
            } finally { storage.releaseDeployment(mode, secondLock); }
            h.assertTrue(!storage.blocked(mode), "confirmed deployment still pending");
            DeploymentWorldGuard.check(isolatedRecord(storage, player.getUUID(), removal, ".result"),
                    Set.of(ResourceLocation.parse("minecraft:gold_block")));
            System.out.println("PASS missing block guard checks both pending images and ignores closed receipts");
            System.out.println("PASS V2 3 files, 9 rollback points, durable commit, two recovery passes and removal");
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
            core.getMapByTypeWithName(mode, room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                codec.retire(map);
            });
            level.setBlock(cell, original, 2);
        }
    }

    // Other fixture maps in this same server legitimately own gold. Copy the exact interrupted
    // record into its own save so the refusal can only have come from that specific operation.
    private static MapStoragePaths isolatedRecord(
            ServerMapStorage storage, UUID player, UUID operation, String suffix) throws IOException {
        var sandbox = storage.paths().world().resolve("guard-" + UUID.randomUUID());
        var paths = new MapStoragePaths(sandbox, sandbox);
        var key = "deployment-v2/transactions/" + player + "-" + operation + suffix;
        var source = storage.paths().metadata().resolve(key);
        var copy = paths.metadata().resolve(key);
        Files.createDirectories(copy.getParent());
        Files.copy(source, copy);
        if (Files.mismatch(source, copy) != -1) throw new IOException("Changed journal copy");
        return paths;
    }

    private static void missingGold(GameTestHelper h, ServerMapStorage storage, UUID player, UUID operation)
            throws IOException {
        var isolated = isolatedRecord(storage, player, operation, ".pending");
        DeploymentWorldGuard.check(isolated, Set.of(ResourceLocation.parse("other:missing")));
        try {
            DeploymentWorldGuard.check(isolated,
                    Set.of(ResourceLocation.parse("minecraft:gold_block")));
            throw new AssertionError("Ignored pending world change");
        } catch (IOException expected) {
            h.assertTrue(expected.getMessage().contains("Missing facility minecraft:gold_block")
                    && expected.getMessage().contains(".pending"), "Wrong preflight refusal " + expected);
        }
    }

    @GameTest(template = "empty", batch = "deployment_transaction", timeoutTicks = 300)
    public static void preDecisionFailuresRestoreSlotRulesFilesAndAuthority(GameTestHelper h) throws IOException {
        exercise(h, false);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_transaction", timeoutTicks = 300)
    public static void interruptedPreparationAndCommitRecoverTwice(GameTestHelper h) throws IOException {
        exercise(h, true);
        h.succeed();
    }

    private static void exercise(GameTestHelper h, boolean interrupted) throws IOException {
        String mode = interrupted ? "frontline" : "teamdeathmatch";
        var a = admin(h);
        var b = admin(h);
        var core = FPSMCore.getInstance();
        var storage = ServerMapStorage.get(a.server);
        var room = RoomId.of(mode, "tx-" + UUID.randomUUID().toString().substring(0, 8));
        var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var created = MapCreationService.instance().createMap(a, mode, room.mapName(), BlockPos.ZERO, new BlockPos(8, 8, 8));
        h.assertTrue(created.success(), "initial map");
        try {
            var original = created.map();
            var owned = original.getMapTeams().createdScoreboardTeamNames();
            var teams = original.getMapTeams().replacementTeams();
            int slot = core.registeredMaps().indexOf(original);
            var base = DeploymentSnapshot.capture(a.server, room);
            var descriptor = ModeModules.catalog().deploymentProvider(mode).orElseThrow().descriptor();
            var view = new DeploymentView(room, base.revision(), descriptor.fingerprint(), base.dimension(),
                    base.first(), base.second(), base.blocked(), List.of());
            var range = new DeploymentRange(base.first(), base.second().above(3), null, null);
            var changes = new DeploymentChangeSet(room, base.revision(), List.of(), range);
            var file = DeploymentPublication.prepare(storage, ModeModules.catalog().deployment(mode).orElseThrow()
                    .adapter(), provider.captureDefinition(original), changes);
            String digest = "1".repeat(64);
            if (!interrupted) {
                for (var point : List.of(Boundary.BEFORE_PREPARE, Stage.PREPARED, Stage.BEFORE_WRITE,
                        Stage.PUBLISHED, Stage.SWAPPED, Stage.TRANSFERRED, Boundary.BEFORE_DECISION)) {
                    var op = UUID.randomUUID();
                    var seen = new ArrayList<Object>();
                    try (var reservation = storage.beginManagement(mode)) {
                        var result = DeploymentTransactionJournal.commit(storage, reservation, a, op, digest, view,
                                file, new DeploymentReplacement(original, provider, file), stage -> {
                                    seen.add(stage);
                                    if (stage == point) throw new IOException("Injected " + point);
                                }, at -> {
                                    seen.add(at);
                                    if (at == point) throw new IOException("Injected " + point);
                                });
                        h.assertTrue(result.error().equals("save_failed") && seen.contains(point), "checkpoint " + point + result);
                    }
                    h.assertTrue(file.original().equals(Files.readString(file.path()))
                            && original == core.registeredMaps().get(slot)
                            && teams.equals(original.getMapTeams().replacementTeams())
                            && owned.equals(original.getMapTeams().createdScoreboardTeamNames())
                            && base.equals(DeploymentSnapshot.capture(a.server, room)), "restore at " + point);
                }
            } else {
                var abandoned = UUID.randomUUID();
                var j = DeploymentTransactionJournal.begin(storage, a, abandoned, digest, view, file);
                var path = storage.paths().metadata().resolve("deployment-v2/transactions")
                        .resolve(a.getUUID() + "-" + abandoned + ".pending");
                var valid = Files.readString(path);
                // Detached old-provider fixture. Never rewrite a recovery record to make it eligible.
                var legacyOp = UUID.randomUUID();
                var fixture = com.google.gson.JsonParser.parseString(valid.substring(65)).getAsJsonObject();
                fixture.getAsJsonObject("key").addProperty("operation", legacyOp.toString());
                fixture.getAsJsonObject("key").addProperty("transaction", UUID.randomUUID().toString());
                fixture.addProperty("fingerprint", "7".repeat(64));
                var payload = new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(fixture);
                var text = com.cdp.codpattern.network.map.DeploymentFrame.digest(
                        payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "\n" + payload;
                var prior = path.resolveSibling(a.getUUID() + "-" + legacyOp + ".pending");
                Files.writeString(prior, text, java.nio.file.StandardOpenOption.CREATE_NEW);
                try {
                    DeploymentTransactionJournal.load(storage, prior).recoverOne(a.server);
                    throw new AssertionError("Previous provider fingerprint accepted");
                } catch (IOException expected) {
                    h.assertTrue(expected.getMessage().startsWith("Changed deployment registration")
                            && text.equals(Files.readString(prior)) && file.original().equals(Files.readString(file.path()))
                            && !Files.exists(prior.resolveSibling(a.getUUID() + "-" + legacyOp + ".result")),
                            "old fingerprint was rewritten, accepted or disguised as damaged data " + expected);
                }
                Files.move(prior, storage.paths().metadata().resolve("test-legacy-definition-" + legacyOp + ".copy"));
                System.out.println("PASS legacy definition PREPARED rejected without changes");
                StorageFiles.write(path, valid.substring(0, valid.length() - 1));
                try {
                    DeploymentTransactionJournal.load(storage, path);
                    throw new AssertionError("damaged journal accepted");
                } catch (IOException expected) {
                    h.assertTrue(file.original().equals(Files.readString(file.path())), "corrupt journal changed map");
                } finally { StorageFiles.write(path, valid); }
                StorageFiles.write(file.path(), "third party");
                try {
                    j.recoverOne(a.server);
                    throw new AssertionError("unrelated change was accepted");
                } catch (IOException expected) {
                    h.assertTrue("third party".equals(Files.readString(file.path())), "third party overwritten");
                }
                StorageFiles.write(file.path(), file.updated());
                for (int i = 0; i < 2; i++) h.assertTrue(DeploymentTransactionJournal.recover(a.server), "rollback pass " + i);
                h.assertTrue(file.original().equals(Files.readString(file.path()))
                        && DeploymentTransactionJournal.status(a, room, abandoned, digest).error().equals("save_failed"),
                        "wrong interrupted rollback");
            }
            var id = UUID.randomUUID();
            try (var reservation = storage.beginManagement(mode)) {
                var result = DeploymentTransactionJournal.commit(storage, reservation, a, id, digest, view, file,
                        new DeploymentReplacement(original, provider, file), stage -> {}, at -> {
                            if (interrupted && at == Boundary.BEFORE_CLEANUP) throw new PowerLoss();
                        });
                h.assertTrue(!interrupted && result.success(), "commit " + result);
            } catch (PowerLoss lost) {
                // Simulate a durable decision with the map file still at its old value.
                StorageFiles.write(file.path(), file.original());
            }
            for (int i = 0; i < 2; i++) h.assertTrue(DeploymentTransactionJournal.recover(a.server), "commit pass " + i);
            var result = DeploymentTransactionJournal.status(a, room, id, digest);
            h.assertTrue(file.updated().equals(Files.readString(file.path())) && result.success()
                    && core.registeredMaps().get(slot) != original && !core.isRegistered(original)
                    && DeploymentTransactionJournal.status(b, room, id, digest).error().equals("unknown_result")
                    && DeploymentTransactionJournal.status(a, room, id, "2".repeat(64)).error().equals("replay")
                    && DeploymentCreationJournal.status(a, room, id, digest).error().equals("replay"), "receipt ownership " + result);
            try (var reservation = storage.beginManagement(mode)) {
                h.assertTrue(result.equals(DeploymentTransactionJournal.commit(storage, reservation, a, id, digest, view,
                        file, null, step -> { throw new AssertionError("repeated mutation"); })), "replay");
                h.assertTrue(DeploymentTransactionJournal.commit(storage, reservation, b, UUID.randomUUID(), digest, view,
                        file, null, step -> { throw new AssertionError("stale author"); }).error().equals("stale"), "old revision");
            }
        } finally {
            for (var p : List.of(a, b)) DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(p));
            core.getMapByTypeWithName(mode, room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                provider.retire(map);
            });
        }
    }
}
