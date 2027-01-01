package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.gametest.DeploymentClientGameTests;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.*;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;
import java.util.*;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentConsumerGameTests {
    private DeploymentConsumerGameTests() {}

    static boolean fixtureExpected() {
        return Boolean.getBoolean("deployment.fixture.required") || net.minecraftforge.fml.ModList.get().isLoaded("deployment_fixture");
    }

    @GameTest(template = "empty", batch = "deployment_consumer", timeoutTicks = 200)
    public static void unifiedEntryCreatesAndReadsWithoutTeams(GameTestHelper h) {
        var catalog = ModeModules.catalog();
        int found = 0;
        for (var p : catalog.deploymentProviders().values()) {
            var d = p.descriptor();
            if (!d.id().getNamespace().equals("deployment_fixture")) continue;
            h.assertTrue(d.create() && d.unifiedAccess().containsAll(EnumSet.allOf(Access.class))
                    && catalog.deployment(d.mode()).isEmpty(), "fixture lacks unified permissions");
            exercise(h, d);
            found++;
        }
        h.assertTrue(found == (fixtureExpected() ? 1 : 0), "wrong fixture provider count " + found);
        if (found == 0) {
            var admin = MapToolGameTests.player(h, true, new ArrayList<>());
            try (var client = new DeploymentClientGameTests(admin, ToolSource.KEY)) {
                var negotiated = client.negotiate();
                h.assertTrue(negotiated.keySet().containsAll(Set.of("frontline", "teamdeathmatch")),
                        "built-in projection not negotiated");
                System.out.println("PASS unified catalog " + negotiated.keySet());
            } finally {
                DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(admin));
            }
        }
        h.succeed();
    }

    private static void save(GameTestHelper h, DeploymentDescriptor d,
                             RoomId room, DeploymentPicking.Hit first, DeploymentPicking.Hit second) {
        var level = h.getLevel();
        var admins = new ArrayList<net.minecraft.server.level.ServerPlayer>();
        var clients = new ArrayList<DeploymentClientGameTests>();
        var operations = new ArrayList<UUID>();
        DeploymentDelta delta = null;
        try {
            for (int i=0; i<4; i++) {
                var admin = MapToolGameTests.player(h,true,new ArrayList<>());
                admins.add(admin);
                admin.setPos(Vec3.atBottomCenterOf(first.block().above()));
                level.addNewPlayer(admin);
                var client = new DeploymentClientGameTests(admin,
                        List.of(ToolSource.KEY, ToolSource.MAIN_HAND, ToolSource.OFF_HAND, ToolSource.KEY).get(i));
                clients.add(client);
                h.assertTrue(client.negotiate().get(d.mode()).access().equals(d.unifiedAccess()), "catalog capabilities");
                var view = client.read(room);
                if (delta == null) {
                    var changes = new ArrayList<DeploymentDelta.Edit>();
                    for (var l : d.layers()) {
                        if (!l.actions().contains(DeploymentDescriptor.Action.ADD)) continue;
                        if (!"checkpoint".equals(l.id())
                                && l.fields().stream().anyMatch(f -> f.kind()!=DeploymentDescriptor.Kind.TEXT)) continue;
                        if (l.anchors().size() > 2 || l.anchors().containsValue(DeploymentDescriptor.Pick.ADJACENT)) continue;
                        for (var scope : l.keys()) {
                            var hits = new LinkedHashMap<String,DeploymentPicking.Hit>();
                            var feet = new HashMap<String,UUID>();
                            var anchors = new LinkedHashMap<String,BlockPos>();
                            for (var entry : l.anchors().entrySet()) {
                                var name = entry.getKey();
                                if (entry.getValue() == DeploymentDescriptor.Pick.FEET) {
                                    var proof = client.feet(room,l.id(),name);
                                    feet.put(name,proof.proof());
                                    anchors.put(name,proof.position());
                                } else {
                                    var hit = anchors.isEmpty()?first:second;
                                    hits.put(name,hit);
                                    anchors.put(name,DeploymentPicking.target(entry.getValue(),hit,null));
                                }
                            }
                            var fields = new HashMap<String,List<String>>();
                            for (var field : l.fields()) if (field.kind() == DeploymentDescriptor.Kind.TEXT)
                                fields.put(field.id(),List.of("区域"));
                            var element = new DeploymentData.Element("item-"+changes.size(),l.id(),scope,anchors,0,0,fields);
                            changes.add(new DeploymentDelta.Edit(DeploymentDescriptor.Action.ADD,
                                    DeploymentDelta.Key.of(l,element),element,"",-1,hits,feet));
                        }
                    }
                    for (var layer : d.layers()) {
                        if (!layer.actions().contains(DeploymentDescriptor.Action.REPAIR) || layer.anchors().size()!=1
                                || !layer.anchors().containsValue(DeploymentDescriptor.Pick.ADJACENT)
                                || layer.fields().stream().noneMatch(f -> f.kind()==DeploymentDescriptor.Kind.REFERENCE)) continue;
                        var fields = new HashMap<String,List<String>>();
                        for (var field : layer.fields()) {
                            if (field.kind()==DeploymentDescriptor.Kind.REFERENCE)
                                fields.put(field.id(),List.of(changes.stream().filter(c -> c.key().layer().equals(field.target()))
                                        .findFirst().orElseThrow().key().id()));
                            else if (field.required()) fields.put(field.id(),List.of(field.initial()));
                        }
                        var name = layer.anchors().keySet().iterator().next();
                        var element = new DeploymentData.Element("facility",layer.id(),layer.keys().get(0),
                                Map.of(name,second.block().above()),0,0,fields);
                        changes.add(DeploymentDelta.Edit.put(DeploymentDescriptor.Action.ADD,layer,element,Map.of(name,second)));
                        break;
                    }
                    delta = new DeploymentDelta(room,view.revision(),view.fingerprint(),null,changes);
                    h.assertTrue(DeploymentDeltaWire.decode(DeploymentDeltaWire.encode(delta)).equals(delta),"Delta roundtrip");
                }
                var op = UUID.randomUUID();
                operations.add(op);
                if (i == 3) {
                    var wrong = new DeploymentDelta(RoomId.of(d.mode(), "wrong"), delta.revision(),
                            delta.fingerprint(), null, delta.edits());
                    h.assertTrue(client.save(UUID.randomUUID(), wrong).error().equals("stale")
                            && DeploymentSessionService.find(admin).writes.pendingOrder() == Long.MAX_VALUE,
                            "wrong room occupied queue");
                }
                h.assertTrue(client.save(op,delta).error().equals("queued"),"save queue");
                if (i == 3) {
                    var before = DeploymentSessionService.find(admin);
                    var sequence = before.sequence;
                    DeploymentSessionService.receive(admin, new MapToolRequest(MapToolRequest.Action.READ,
                            client.session(), 500, ToolKind.DEPLOYMENT, ToolSource.KEY,
                            RoomId.of("frontline", "unrelated")));
                    h.assertTrue(before.sequence == sequence && before.extension.base != null,
                            "V1 read replaced the pending V2 baseline");
                }
            }
            var digest = DeploymentCommands.digest(delta);
            for (int i=0;i<admins.size();i++) {
                var admin = admins.get(i);
                var client = clients.get(i);
                var op = operations.get(i);
                DeploymentSessionService.flushOne(admin.server);
                var result = i == 0 ? client.save(op,delta)
                        : client.status(room,op,digest,false);
                if (i==0) {
                    h.assertTrue(result.success(),"save failed "+result+" "+client.problems(op));

                    client.close();
                    DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(admin));
                    var renewed = new DeploymentClientGameTests(admin, ToolSource.OFF_HAND);
                    clients.set(i, renewed);
                    renewed.negotiate();
                    h.assertTrue(result.equals(renewed.status(room,op,digest,false)),"durable save replay");
                    var after = renewed.read(room);
                    h.assertTrue(after.revision().equals(result.revision()) && after.elements().size()==delta.edits().size(),
                            "missing deployment data");
                } else h.assertTrue(result.error().equals("stale"),"competing write "+result);
            }
            var facility = delta.edits().stream().filter(e -> e.key().id().equals("facility")).findFirst();
            if (facility.isPresent()) {
                var p = second.block().above();
                var placed = level.getBlockState(p);
                var admin = admins.get(1);
                var client = clients.get(1);
                var view = client.read(room);
                h.assertTrue(!placed.isAir() && DeploymentGateway.hasAssets(admin.server,room),"missing resource ownership");
                h.assertTrue(!com.cdp.codpattern.app.match.management.MapMutationService.supportsDelete(admin.server,room),
                        "unsafe deletion while managing facilities");
                var repair = new DeploymentDelta.Edit(DeploymentDescriptor.Action.REPAIR,facility.get().key(),
                        null,"",-1,Map.of(),Map.of());
                var repairDelta = new DeploymentDelta(room,view.revision(),view.fingerprint(),null,List.of(repair));
                level.setBlock(p,Blocks.AIR.defaultBlockState(),2);
                var id = UUID.randomUUID();
                client.save(id,repairDelta);
                DeploymentSessionService.flushOne(admin.server);
                var receipt = client.status(room,id,DeploymentCommands.digest(repairDelta),false);
                h.assertTrue(receipt.success() && level.getBlockState(p).equals(placed),"repair failed " + receipt);
                System.out.println("PASS T11 managed file, world asset, deletion guard and explicit repair " + p);
                var tester = MapToolGameTests.player(h, true, new ArrayList<>());
                admins.add(tester);
                tester.setPos(admin.position());
                level.addNewPlayer(tester);
                var checking = new DeploymentClientGameTests(tester, ToolSource.KEY);
                clients.add(checking);
                checking.negotiate();
                var checkView = checking.read(room);
                var original = checkView.elements().stream().filter(e -> e.id().equals("facility")).findFirst().orElseThrow();
                var layer = d.layer(original.layer());
                var price = layer.fields().stream().filter(f -> f.kind() == DeploymentDescriptor.Kind.TABLE)
                        .findFirst().orElseThrow();
                var fields = new HashMap<>(original.fields());
                fields.put(price.id(), List.of("1", "2", "1", "3"));
                var bad = new DeploymentData.Element(original.id(), original.layer(), original.scope(),
                        original.anchors(), original.yaw(), original.pitch(), fields);
                var invalid = new DeploymentDelta(room, checkView.revision(), checkView.fingerprint(), null,
                        List.of(DeploymentDelta.Edit.put(DeploymentDescriptor.Action.EDIT, layer, bad, Map.of())));
                UUID invalidId = UUID.randomUUID();
                h.assertTrue(checking.save(invalidId, invalid).error().equals("queued"), "duplicate keys sent to provider");
                DeploymentSessionService.flushOne(tester.server);
                var denied = checking.status(room, invalidId, DeploymentCommands.digest(invalid), false);
                var issues = checking.problems(invalidId);
                h.assertTrue(denied.error().equals("invalid_target") && issues.size() == 1
                        && issues.get(0).severity() == DeploymentProblem.Severity.ERROR
                        && issues.get(0).code().equals("price_table") && issues.get(0).element().equals(original.id())
                        && issues.get(0).field().equals(price.id()), "typed input issue " + denied + " " + issues);
                h.assertTrue(checking.read(room).equals(checkView) && level.getBlockState(p).equals(placed),
                        "invalid table input changed saved data or world");
                System.out.println("PASS input diagnostics duplicate table key, stable element, field and unchanged world");
            }
            System.out.println("PASS external V2 4 writers, 1 publication, 3 stale, reconnect " + delta.edits().size());
        } finally {
            clients.forEach(DeploymentClientGameTests::close);
            for (var admin : admins) {
                DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(admin));
                level.removePlayerImmediately(admin, Entity.RemovalReason.DISCARDED);
            }
        }
    }

    private static void exercise(GameTestHelper h, DeploymentDescriptor descriptor) {
        var level = h.getLevel();
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        var a = h.absolutePos(BlockPos.ZERO).atY(level.getMaxBuildHeight()-54);
        var b = a.offset(4, 0, 4);
        var oldA = level.getBlockState(a);
        var oldB = level.getBlockState(b);
        var oldTarget = level.getBlockState(b.above());
        h.assertTrue(oldTarget.isAir() && level.getBlockState(b.above(2)).isAir(),"expected empty test space");
        var room = RoomId.of(descriptor.mode(), "训练-" + UUID.randomUUID().toString().substring(0, 7));
        var core = FPSMCore.getInstance();
        try {
            level.setBlock(a, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(b, Blocks.STONE.defaultBlockState(), 2);
            player.setPos(Vec3.atBottomCenterOf(a.above()));
            level.addNewPlayer(player);
            var down = new Vec3(0,-1,0);
            var create = new DeploymentCreation(room.gameType(), room.mapName(),
                    DeploymentPicking.trace(level, a.getCenter().add(0,2,0), down),
                    DeploymentPicking.trace(level, b.getCenter().add(0,2,0), down), a.getY(), a.getY() + 6);
            var client = new DeploymentClientGameTests(player, ToolSource.MAIN_HAND);
            h.assertTrue(client.negotiate().get(room.gameType()).access().equals(descriptor.unifiedAccess()),
                    "creation catalog");
            var id = UUID.randomUUID();
            var digest = DeploymentCommands.digest(create);
            h.assertTrue(DeploymentCommands.creation(DeploymentCommands.create(create)).equals(create), "creation body");
            DeploymentWrites.create(player, new CreateDeployment(client.session(), UUID.randomUUID(), 499, create));
            h.assertTrue(DeploymentSessionService.find(player).writes.pendingOrder() == Long.MAX_VALUE,
                    "V1 creation must reject an extension before enqueue");
            var queued = client.create(id, create);
            h.assertTrue("queued".equals(queued.error()) && !core.isRegistered(room.gameType(), room.mapName()),
                    "creation must wait for the shared queue " + queued);
            client.submit("open", UUID.randomUUID(), new byte[]{1,2,3});
            client.submit("grant", UUID.randomUUID(), new byte[0]);
            h.assertTrue(client.session().equals(DeploymentSessionService.authorizedSession(player)),
                    "obsolete action replaced queued owner");
            DeploymentSessionService.flushOne(player.server);
            var result = client.status(room, id, digest, true);
            h.assertTrue(result.success() && result.room().equals(room), "creation failed " + result);
            var view = client.read(room);
            h.assertTrue(view.revision().equals(result.revision()) && view.elements().isEmpty()
                    && DeploymentPayload.decode(DeploymentPayload.encode(view)).equals(view), "new baseline mismatch");
            var summary = MapManagementService.deploymentSummary(player.server, room, result.revision());
            h.assertTrue(!summary.counts().isEmpty() && summary.counts().stream().allMatch(c -> c.count() == 0)
                    && summary.equals(DeploymentSummaryWire.decode(DeploymentSummaryWire.encode(summary))),
                    "empty map summary " + summary);
            h.assertTrue(result.equals(client.create(id, create)), "creation replay");
            client.close();
            DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(player));
            try (var renewed = new DeploymentClientGameTests(player, ToolSource.KEY)) {
                renewed.negotiate();
                h.assertTrue(renewed.status(room, id, digest, true).equals(result),
                        "reconnect must read durable creation result");
            }
            save(h,descriptor,room,create.first(),create.second());
            DeploymentContentGameTests.exercise(h, player, room, a);
            System.out.println("PASS external deployment factory, summary, status and replay " + room);
        } finally {
            DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(player));
            core.getMapByTypeWithName(room.gameType(), room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                ((ModeMapMutationProvider) ModeMapPersistenceRegistry.find(room.gameType()).orElseThrow()).retire(map);
            });
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            level.setBlock(a, oldA, 2);
            level.setBlock(b.above(), oldTarget, 2);
            level.setBlock(b, oldB, 2);
        }
    }
}
