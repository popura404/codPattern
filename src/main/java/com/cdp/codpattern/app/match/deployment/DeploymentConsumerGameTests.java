package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.*;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.*;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentConsumerGameTests {
    private DeploymentConsumerGameTests() {}

    @GameTest(template = "empty", batch = "deployment_consumer", timeoutTicks = 200)
    public static void registeredToolCreatesAndReadsWithoutTeams(GameTestHelper h) {
        var catalog = ModeModules.catalog();
        for (var p : catalog.deploymentProviders().values()) {
            var d = p.descriptor();
            if (!d.create() || catalog.deployment(d.mode()).isPresent()) continue;
            for (var binding : d.tools()) if (binding.access().contains(Access.CREATE)) {
                exercise(h, d, binding);
                break;
            }
        }
        h.succeed();
    }

    private static void save(GameTestHelper h, DeploymentDescriptor d, DeploymentToolBinding tool,
                             RoomId room, DeploymentPicking.Hit first, DeploymentPicking.Hit second) {
        var level = h.getLevel();
        var admins = new ArrayList<net.minecraft.server.level.ServerPlayer>();
        var handles = new ArrayList<DeploymentAccess.Handle>();
        var hand = tool.hands().iterator().next();
        var operations = new ArrayList<UUID>();
        DeploymentDelta delta = null;
        try {
            for (int i=0; i<4; i++) {
                var admin = MapToolGameTests.player(h,true,new ArrayList<>());
                admins.add(admin);
                admin.setItemInHand(hand,new ItemStack(ForgeRegistries.ITEMS.getValue(tool.item())));
                admin.setPos(Vec3.atBottomCenterOf(first.block().above()));
                level.addNewPlayer(admin);
                var handle = DeploymentAccess.open(admin,tool.id(),hand).orElseThrow();
                handles.add(handle);
                var view = DeploymentAccess.read(admin,handle,room);
                if (delta == null) {
                    var changes = new ArrayList<DeploymentDelta.Edit>();
                    for (var l : d.layers()) {
                        if (!l.actions().contains(DeploymentDescriptor.Action.ADD)) continue;
                        if (l.fields().stream().anyMatch(f -> f.kind()!=DeploymentDescriptor.Kind.TEXT)) continue;
                        if (l.anchors().size() > 2 || l.anchors().containsValue(DeploymentDescriptor.Pick.ADJACENT)) continue;
                        for (var scope : l.keys()) {
                            var hits = new LinkedHashMap<String,DeploymentPicking.Hit>();
                            var feet = new HashMap<String,UUID>();
                            var anchors = new LinkedHashMap<String,BlockPos>();
                            for (var entry : l.anchors().entrySet()) {
                                var name = entry.getKey();
                                if (entry.getValue() == DeploymentDescriptor.Pick.FEET) {
                                    var proof = DeploymentAccess.feet(admin,handle,room,l.id(),name);
                                    feet.put(name,proof.proof());
                                    anchors.put(name,proof.position());
                                } else {
                                    var hit = anchors.isEmpty()?first:second;
                                    hits.put(name,hit);
                                    anchors.put(name,DeploymentPicking.target(entry.getValue(),hit,null));
                                }
                            }
                            var fields = new HashMap<String,List<String>>();
                            for (var field : l.fields()) fields.put(field.id(),List.of("区域"));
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
                h.assertTrue(DeploymentAccess.save(admin,handle,op,delta).error().equals("queued"),"save queue");
            }
            var digest = DeploymentAccess.digest(delta);
            for (int i=0;i<admins.size();i++) {
                var admin = admins.get(i);
                var handle = handles.get(i);
                var op = operations.get(i);
                DeploymentSessionService.flushOne(admin.server);
                var result = i == 0 ? DeploymentAccess.save(admin,handle,op,delta)
                        : DeploymentAccess.status(admin,handle,room,op,digest);
                if (i==0) {
                    h.assertTrue(result.success(),"save failed "+result+" "+DeploymentAccess.problems(admin,handle,op));

                    DeploymentAccess.close(admin,handle);
                    var renewed = DeploymentAccess.open(admin,tool.id(),hand).orElseThrow();
                    h.assertTrue(result.equals(DeploymentAccess.status(admin,renewed,room,op,digest)),"durable save replay");
                    var after = DeploymentAccess.read(admin,renewed,room);
                    h.assertTrue(after.revision().equals(result.revision()) && after.elements().size()==delta.edits().size(),
                            "missing deployment data");
                } else h.assertTrue(result.error().equals("stale"),"competing write "+result);
            }
            var facility = delta.edits().stream().filter(e -> e.key().id().equals("facility")).findFirst();
            if (facility.isPresent()) {
                var p = second.block().above();
                var placed = level.getBlockState(p);
                var admin = admins.get(1);
                var handle = handles.get(1);
                var view = DeploymentAccess.read(admin,handle,room);
                h.assertTrue(!placed.isAir() && DeploymentGateway.hasAssets(admin.server,room),"missing resource ownership");
                h.assertTrue(!com.cdp.codpattern.app.match.management.MapMutationService.supportsDelete(admin.server,room),
                        "unsafe deletion while managing facilities");
                var repair = new DeploymentDelta.Edit(DeploymentDescriptor.Action.REPAIR,facility.get().key(),
                        null,"",-1,Map.of(),Map.of());
                var repairDelta = new DeploymentDelta(room,view.revision(),view.fingerprint(),null,List.of(repair));
                level.setBlock(p,Blocks.AIR.defaultBlockState(),2);
                var id = UUID.randomUUID();
                DeploymentAccess.save(admin,handle,id,repairDelta);
                DeploymentSessionService.flushOne(admin.server);
                var receipt = DeploymentAccess.status(admin,handle,room,id,DeploymentAccess.digest(repairDelta));
                h.assertTrue(receipt.success() && level.getBlockState(p).equals(placed),"repair failed " + receipt);
                System.out.println("PASS T11 managed file, world asset, deletion guard and explicit repair " + p);
            }
            System.out.println("PASS external V2 4 writers, 1 publication, 3 stale, reconnect " + delta.edits().size());
        } finally {
            for (var admin : admins) {
                DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(admin));
                level.removePlayerImmediately(admin, Entity.RemovalReason.DISCARDED);
            }
        }
    }

    private static void exercise(GameTestHelper h, DeploymentDescriptor descriptor, DeploymentToolBinding tool) {
        var level = h.getLevel();
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        var hand = tool.hands().iterator().next();
        player.setItemInHand(hand, new ItemStack(ForgeRegistries.ITEMS.getValue(tool.item())));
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
            var token = DeploymentAccess.open(player, tool.id(), hand).orElseThrow();
            var id = UUID.randomUUID();
            var digest = DeploymentAccess.digest(create);
            h.assertTrue(DeploymentCommands.creation(DeploymentCommands.create(create)).equals(create), "creation body");
            var queued = DeploymentAccess.create(player, token, id, create);
            h.assertTrue("queued".equals(queued.error()) && !core.isRegistered(room.gameType(), room.mapName()),
                    "creation must wait for the shared queue " + queued);
            DeploymentSessionService.flushOne(player.server);
            var result = DeploymentAccess.creationStatus(player, token, room, id, digest);
            h.assertTrue(result.success() && result.room().equals(room), "creation failed " + result);
            var view = DeploymentAccess.read(player, token, room);
            h.assertTrue(view.revision().equals(result.revision()) && view.elements().isEmpty()
                    && DeploymentPayload.decode(DeploymentPayload.encode(view)).equals(view), "new baseline mismatch");
            var summary = MapManagementService.deploymentSummary(player.server, room, result.revision());
            h.assertTrue(!summary.counts().isEmpty() && summary.counts().stream().allMatch(c -> c.count() == 0)
                    && summary.equals(DeploymentSummaryWire.decode(DeploymentSummaryWire.encode(summary))),
                    "empty map summary " + summary);
            h.assertTrue(result.equals(DeploymentAccess.create(player, token, id, create)), "creation replay");
            DeploymentAccess.close(player, token);
            var renewed = DeploymentAccess.open(player, tool.id(), hand).orElseThrow();
            h.assertTrue(DeploymentAccess.creationStatus(player, renewed, room, id, digest).equals(result),
                    "reconnect must read durable creation result");
            DeploymentAccess.close(player, renewed);
            if (tool.access().contains(Access.SAVE))
                save(h,descriptor,tool,room,create.first(),create.second());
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
