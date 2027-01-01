package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.gametest.DeploymentClientGameTests;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.function.Consumer;

/** Every check starts with the production OPEN / catalog exchange. No direct installation of session state. */
@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentContentGameTests {
    private DeploymentContentGameTests() {}
    private static ResourceLocation id(String name) { return ResourceLocation.parse("deployment_fixture:" + name); }

    private static void denied(Runnable request) {
        rejected("denied", request);
    }

    private static void rejected(String reason, Runnable request) {
        try { request.run(); }
        catch (IllegalStateException expected) {
            if (reason.equals(expected.getMessage())) return;
            throw expected;
        }
        throw new AssertionError("Forbidden request succeeded");
    }

    private static UUID open(DeploymentClientGameTests client, String path, DeploymentView view, String element) {
        var request = new DeploymentPages.Open("practice", id(path), view == null ? null : view.room(),
                view == null ? "" : view.revision(), element);
        return DeploymentPages.id(client.request("page_open", "page_open", UUID.randomUUID(), DeploymentPages.encode(request)));
    }

    private static void close(DeploymentClientGameTests client, UUID id) {
        client.request("page_close", "page_close", UUID.randomUUID(), DeploymentPages.encode(id));
    }

    private static void with(ServerPlayer player, ToolSource source, Consumer<DeploymentClientGameTests> test) {
        try (var client = new DeploymentClientGameTests(player, source)) {
            if (!client.negotiate().containsKey("practice")) throw new AssertionError("Missing practice negotiation");
            test.accept(client);
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
        }
    }

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 120)
    public static void noMapAndUnnegotiatedPages(GameTestHelper h) {
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        for (var kind : List.of(ToolKind.MANAGEMENT, ToolKind.DEPLOYMENT)) {
            try (var client = new DeploymentClientGameTests(player, ToolSource.KEY, kind)) {
                denied(() -> open(client, "global_notes", null, ""));
                h.assertTrue(DeploymentContent.authorize(player, client.session(), id("global_notes"), null, true).isEmpty(),
                        "a tool grant is not a page");
            } finally { DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player)); }
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(FPSMItemRegister.SPAWN_POINT_TOOL.get()));
        try (var legacy = new DeploymentClientGameTests(player, ToolSource.LEGACY_SPAWN)) {
            denied(() -> open(legacy, "global_notes", null, ""));
        } finally { DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player)); }
        if (DeploymentConsumerGameTests.fixtureExpected()) {
            with(player, ToolSource.KEY, client -> {
                denied(() -> open(client, "map_notes", null, ""));
                denied(() -> open(client, "gate_notes", null, "guessed"));
                denied(() -> open(client, "undeclared", null, ""));
                var page = open(client, "global_notes", null, "");
                var context = DeploymentContent.authorize(player, page, id("global_notes"), null, true).orElseThrow();
                h.assertTrue(context.room() == null && context.revision().isEmpty() && context.element() == null,
                        "global action leaked a selected room");
                h.assertTrue(DeploymentContent.authorize(player, page, id("map_notes"), null, true).isEmpty()
                        && DeploymentContent.authorize(player, page, id("global_notes"), RoomId.of("frontline","x"), true).isEmpty()
                        && DeploymentContent.authorize(player, page, id("global_notes"), RoomId.of("practice","missing"), true).isEmpty(),
                        "global action inherited access to a foreign or missing target");
                close(client, page);
                h.assertTrue(DeploymentContent.authorize(player, page, id("global_notes"), null, true).isEmpty(),
                        "closed global action accepted a late write");
            });
            System.out.println("PASS content global without selection and 7 denied actions");
        } else {
            h.assertTrue(ModeModules.catalog().deploymentProvider("practice").isEmpty(), "hidden fixture");
        }
        System.out.println("PASS content 3 rejected grant sources, no implicit page");
        h.succeed();
    }

    private static void rejectedWrite(GameTestHelper h, DeploymentClientGameTests client, DeploymentView view,
                                      List<DeploymentDelta.Edit> edits, String code) {
        var op = UUID.randomUUID();
        var delta = new DeploymentDelta(view.room(), view.revision(), view.fingerprint(), null, edits);
        var queued = client.save(op, delta);
        h.assertTrue("queued".equals(queued.error()), "expected queued proof test " + queued);
        client.flush();
        var receipt = client.status(view.room(), op, DeploymentCommands.digest(delta), false);
        h.assertTrue(code.equals(receipt.error()) && view.equals(client.read(view.room())),
                "expected rejection " + code + " with unchanged map, got " + receipt);
    }

    private static void proofs(GameTestHelper h, ServerPlayer player, RoomId room, BlockPos pad) {
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        var patrol = descriptor.layer("patrol");
        for (var test : List.of("missing", "wrong_position", "different_base", "expired", "repeat", "wrong_layer")) {
            with(player, ToolSource.KEY, client -> {
                var view = client.read(room);
                var sample = client.feet(room, patrol.id(), "pos");
                var state = DeploymentSessionService.find(player).extension;
                h.assertTrue(sample.position().equals(pad.above()) && state.positions.size() == 1,
                        "server did not sample its player's position");
                if (test.equals("different_base")) h.assertTrue(view.equals(client.read(room))
                        && state.positions.isEmpty(), "re-selection retained FEET");
                if (test.equals("expired")) {
                    var previous = state.positions.get(sample.proof());
                    state.positions.put(sample.proof(), new DeploymentGateway.Footprint(previous.base(),
                            previous.layer(), previous.anchor(), previous.pos(), previous.tick() - 36000));
                }
                var feet = Map.of("pos", sample.proof());
                if (test.equals("wrong_layer")) {
                    var old = view.elements().stream().filter(e -> e.layer().equals("target")).findFirst().orElseThrow();
                    var moved = new Element(old.id(), old.layer(), old.scope(), Map.of("pos", pad.above().east()),
                            old.yaw(), old.pitch(), old.fields());
                    var key = DeploymentDelta.Key.of(descriptor.layer("target"), moved);
                    rejectedWrite(h, client, view, List.of(new DeploymentDelta.Edit(Action.MOVE, key, moved, "", -1,
                            Map.of(), feet)), "invalid_target");
                    return;
                }
                var edits = new ArrayList<DeploymentDelta.Edit>();
                for (int i = 0; i < (test.equals("repeat") ? 2 : 1); i++) {
                    var location = test.equals("wrong_position") ? sample.position().east() : sample.position();
                    var elem = new Element("proof-" + i, patrol.id(), "global", Map.of("pos", location), 0, 0, Map.of());
                    edits.add(new DeploymentDelta.Edit(Action.ADD, DeploymentDelta.Key.of(patrol, elem), elem, "", -1,
                            Map.of(), test.equals("missing") ? Map.of() : feet));
                }
                rejectedWrite(h, client, view, edits, test.equals("repeat") ? "invalid_target" : "feet_again");
            });
        }
        with(player, ToolSource.MAIN_HAND, client -> {
            var view = client.read(room);
            for (var layer : List.of("entry", "sector", "power", "target")) {
                try {
                    client.feet(room, layer, descriptor.layer(layer).anchors().keySet().iterator().next());
                    throw new AssertionError("non-FEET proof issued for " + layer);
                } catch (IllegalStateException expected) {
                    h.assertTrue("invalid_target".equals(expected.getMessage()), "unexpected refusal " + expected);
                }
            }
            h.assertTrue(DeploymentSessionService.find(player).extension.positions.isEmpty()
                    && view.equals(client.read(room)), "rejected proofs leaked state");
        });
        with(player, ToolSource.OFF_HAND, client -> {
            var view = client.read(room);
            var entry = view.elements().stream().filter(e -> e.layer().equals("entry")).findFirst().orElseThrow();
            var rotated = new Element(entry.id(), entry.layer(), entry.scope(), entry.anchors(),
                    90, entry.pitch(), entry.fields());
            var original = player.serverLevel().getBlockState(pad);
            try {
                player.serverLevel().setBlock(pad, net.minecraft.world.level.block.Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
                rejectedWrite(h, client, view, List.of(DeploymentDelta.Edit.put(Action.ROTATE, descriptor.layer("entry"),
                        rotated, Map.of())), "unsafe");
            } finally { player.serverLevel().setBlock(pad, original, 2); }
        });
        System.out.println("PASS FEET 6 denied saves, 4 non-FEET sample refusals, 1 unsafe rotation");
    }

    private static void outsidePicks(GameTestHelper h, ServerPlayer player, RoomId room, BlockPos pad) {
        var level = player.serverLevel();
        var outside = pad.west();
        var original = level.getBlockState(outside);
        h.assertTrue(original.isAir(), "expected empty space next to pick pad");
        try {
            level.setBlock(outside, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
            var eye = player.getEyePosition();
            var ray = DeploymentPicking.trace(level, eye, outside.getCenter().add(0, 0.5, 0).subtract(eye));
            h.assertTrue(ray.valid() && ray.block().equals(outside), "expected a real hit outside the map");

            // OPEN through page_target consumes five of the eight requests in a window.
            // Use separate peers for forged requests and the uninterrupted out-of-bounds retry.
            with(player, ToolSource.OFF_HAND, client -> {
                var page = open(client, "pick", client.read(room), "");
                var target = DeploymentPages.id(client.request("page_target", "page_target", UUID.randomUUID(),
                        DeploymentPages.encode(new DeploymentPages.Target(page, room, true))));
                var forged = new DeploymentPicking.Hit(eye, ray.direction(), outside.west(), ray.face(), "");
                denied(() -> client.request("page_pick", "page_pick", UUID.randomUUID(),
                        DeploymentPages.encode(new DeploymentPages.Pick(page, target, forged))));
                denied(() -> client.request("page_pick", "page_pick", UUID.randomUUID(),
                        DeploymentPages.encode(new DeploymentPages.Pick(page, UUID.randomUUID(), ray))));
                h.assertTrue(DeploymentSessionService.find(player).extension.positions.isEmpty(),
                        "forged content picks issued a FEET proof");
            });
            with(player, ToolSource.OFF_HAND, client -> {
                var page = open(client, "pick", client.read(room), "");
                var target = DeploymentPages.id(client.request("page_target", "page_target", UUID.randomUUID(),
                        DeploymentPages.encode(new DeploymentPages.Target(page, room, true))));
                rejected("out_of_bounds", () -> client.request("page_pick", "page_pick", UUID.randomUUID(),
                        DeploymentPages.encode(new DeploymentPages.Pick(page, target, ray))));
                h.assertTrue(DeploymentSessionService.find(player).extension.positions.isEmpty(),
                        "rejected content picks issued a FEET proof");
                var hit = DeploymentPicking.trace(level, player.getEyePosition(), new Vec3(0, -1, 0));
                var args = DeploymentPages.encode(new DeploymentPages.Pick(page, target, hit));
                var pos = DeploymentPayload.unpack(client.request("page_pick", "page_pick", UUID.randomUUID(), args),
                        8, b -> b.readBlockPos());
                h.assertTrue(pos.equals(pad) && DeploymentSessionService.find(player).extension.positions.isEmpty(),
                        "retry must return the requested block without a FEET proof");
            });
        } finally {
            level.setBlock(outside, original, 2);
        }
        System.out.println("PASS content pick denied forged hit and target, out_of_bounds, retry without FEET (2 sessions)");
    }

    static void exercise(GameTestHelper h, ServerPlayer player, RoomId room, BlockPos pad) {
        DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
        proofs(h, player, room, pad);
        outsidePicks(h, player, room, pad);
        with(player, ToolSource.MAIN_HAND, client -> {
            var view = client.read(room);
            var page = open(client, "map_notes", view, "");
            var previous = DeploymentContent.authorize(player, page, id("map_notes"), room, true).orElseThrow();
            var wrong = RoomId.of(room.gameType(), room.mapName() + "-other");
            h.assertTrue(previous.room().equals(room) && previous.revision().equals(view.revision())
                    && DeploymentContent.authorize(player, page, id("map_notes"), wrong, true).isEmpty()
                    && DeploymentContent.authorize(player, page, id("map_notes"), null, true).isEmpty()
                    && DeploymentContent.authorize(player, UUID.randomUUID(), id("map_notes"), room, false).isEmpty(),
                    "map page did not bind selection");
            denied(() -> client.read(wrong));
            denied(() -> client.feet(room, "position", "pos"));
            var storage = ServerMapStorage.get(player.server);
            var root = storage.paths().map(storage.migration().registration(room.gameType()).directory(), room.mapName());
            var extra = root.resolve("test-notes.txt");
            try { Files.writeString(extra, "additional content", StandardOpenOption.CREATE_NEW); }
            catch (IOException e) { throw new AssertionError(e); }
            h.assertTrue(DeploymentContent.committed(player, previous) && !DeploymentContent.committed(player, previous),
                    "own content publication must refresh once");
            var updated = DeploymentContent.authorize(player, page, id("map_notes"), room, false).orElseThrow();
            h.assertTrue(!DeploymentContent.expire(player, previous), "Old timeout canceled a new revision");
            close(client, page);
            var fresh = client.read(room);
            h.assertTrue(!view.revision().equals(fresh.revision()) && updated.revision().equals(fresh.revision())
                    && view.elements().equals(fresh.elements()), "content return did not refresh snapshot");
        });

        with(player, ToolSource.KEY, client -> {
            var provider = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow();
            client.negotiate(List.of(new DeploymentHandshake.Capability(room.gameType(),
                    DeploymentHandshake.fingerprint(provider), Set.of(Access.READ))));
            var view = client.read(room);
            denied(() -> open(client, "map_notes", view, ""));
            var page = open(client, "inspect", view, "");
            h.assertTrue(DeploymentContent.authorize(player, page, id("inspect"), room, false).isPresent()
                    && DeploymentContent.authorize(player, page, id("inspect"), room, true).isEmpty(),
                    "read-only page elevated access");
            denied(() -> client.request("page_target", "page_target", UUID.randomUUID(),
                    DeploymentPages.encode(new DeploymentPages.Target(page, room, true))));
            close(client, page);
        });
        with(player, ToolSource.OFF_HAND, client -> {
            var view = client.read(room);
            var page = open(client, "pick", view, "");
            var target = DeploymentPages.id(client.request("page_target", "page_target", UUID.randomUUID(),
                    DeploymentPages.encode(new DeploymentPages.Target(page, room, true))));
            var hit = DeploymentPicking.trace(player.serverLevel(), player.getEyePosition(), new Vec3(0, -1, 0));
            var args = DeploymentPages.encode(new DeploymentPages.Pick(page, target, hit));
            var pos = DeploymentPayload.unpack(client.request("page_pick", "page_pick", UUID.randomUUID(), args),
                    8, b -> b.readBlockPos());
            h.assertTrue(pos.equals(pad) && DeploymentSessionService.find(player).extension.positions.isEmpty(),
                    "page hit is not a FEET sample");
            client.request("page_stop", "page_stop", UUID.randomUUID(),
                    DeploymentPages.encode(new DeploymentPages.Stop(page, target)));
            denied(() -> client.request("page_pick", "page_pick", UUID.randomUUID(), args));
        });
        with(player, ToolSource.KEY, client -> {
            var page = open(client, "global_notes", null, "");
            h.assertTrue(DeploymentContent.authorize(player, page, id("global_notes"), room, true).isPresent(),
                    "global map checks failed");
            denied(() -> open(client, "global_notes", null, ""));
            for (var kind : List.of(ToolKind.DEPLOYMENT, ToolKind.MANAGEMENT)) {
                DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN,
                        UUID.randomUUID(), 1L, kind, ToolSource.KEY, null));
                h.assertTrue(client.session().equals(DeploymentSessionService.authorizedSession(player))
                        && DeploymentContent.authorize(player, page, id("global_notes"), null, true).isPresent(),
                        "second OPEN replaced active content");
            }
            close(client, page);
        });
        with(player, ToolSource.OFF_HAND, client -> {
            var page = open(client, "map_notes", client.read(room), "");
            player.setItemInHand(InteractionHand.OFF_HAND, player.getOffhandItem().copy());
            h.assertTrue(DeploymentContent.authorize(player, page, id("map_notes"), room, true).isEmpty()
                    && DeploymentSessionService.authorizedSession(player) == null, "revoked page still active");
        });
        with(player, ToolSource.KEY, client -> {
            var view = client.read(room);
            var gate = view.elements().stream().filter(e -> e.layer().equals("checkpoint")).findFirst().orElseThrow();
            var foreign = view.elements().stream().filter(e -> !e.layer().equals("checkpoint")).findFirst().orElseThrow();
            denied(() -> open(client, "gate_notes", view, foreign.id()));
            var page = open(client, "gate_notes", view, gate.id());
            var context = DeploymentContent.authorize(player, page, id("gate_notes"), room, false).orElseThrow();
            h.assertTrue(gate.equals(context.element()), "element lookup did not use the authoritative id and layer");
            close(client, page);
        });
        with(player, ToolSource.KEY, client -> {
            var page = open(client, "map_notes", client.read(room), "");
            var context = DeploymentContent.authorize(player, page, id("map_notes"), room, true).orElseThrow();
            var storage = ServerMapStorage.get(player.server);
            var path = storage.paths().map(storage.migration().registration(room.gameType()).directory(), room.mapName());
            try {
                var file = path.resolve("map.json");
                var original = Files.readString(file);
                var changed = com.google.gson.JsonParser.parseString(original).getAsJsonObject();
                changed.addProperty("unknownTestField", "outside the content writer");
                var external = changed.toString();
                try {
                    Files.writeString(file, external);
                    h.assertTrue(!DeploymentContent.committed(player, context) && Files.readString(file).equals(external)
                            && DeploymentContent.authorize(player, page, id("map_notes"), room, true).isEmpty(),
                            "auxiliary content adopted an external definition");
                } finally {
                    Files.writeString(file, original);
                }
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        });
        System.out.println("PASS content 7 sessions: revision, return, read-only, pick/cancel, global, revocation, stable element");
        System.out.println("PASS content two nested OPEN refusals and one concurrent definition rejection");
        with(player, ToolSource.KEY, client -> {
            var id = open(client, "map_notes", client.read(room), "");
            var token = DeploymentContent.authorize(player, id, id("map_notes"), room, true).orElseThrow();
            var copy = new DeploymentContext(token.id(), token.mode(), token.action(), token.room(),
                    token.revision(), token.element());
            h.assertTrue(!DeploymentContent.expire(player, copy) && DeploymentContent.expire(player, token)
                    && !DeploymentContent.expire(player, token)
                    && DeploymentContent.authorize(player, id, id("map_notes"), room, true).isEmpty()
                    && client.session().equals(DeploymentSessionService.authorizedSession(player)),
                    "Expiry must only close the authorized page, once");
            var next = open(client, "map_notes", client.read(room), "");
            h.assertTrue(!DeploymentContent.expire(player, token)
                    && DeploymentContent.authorize(player, next, id("map_notes"), room, true).isPresent(),
                    "Late timeout closed a subsequent page");
            close(client, next);
        });
        System.out.println("PASS content expiry identity, replay, parent grant and subsequent page");

    }
}
