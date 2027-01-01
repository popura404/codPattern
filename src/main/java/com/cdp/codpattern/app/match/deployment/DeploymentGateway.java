package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.network.map.DeploymentHandshake.Capability;
import com.cdp.codpattern.network.map.DeploymentCommands.Feet;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.network.map.*;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;
import static com.cdp.codpattern.network.map.DeploymentPayload.*;

/** V2 uses the same server-thread owner, session, queue, and monotonic sequence as the standard editor. */
public final class DeploymentGateway {
    private DeploymentGateway() {}
    record Footprint(DeploymentView base, String layer, String anchor, net.minecraft.core.BlockPos pos, int tick) {
        boolean expired(int now) { return now - tick >= 20 * 60 * 30; }
    }
    static final class State {
        final DeploymentAssembly upload = new DeploymentAssembly();
        Map<String, Capability> negotiated = Map.of();
        DeploymentView base;
        DeploymentContent.Active page;
        final Map<UUID,Footprint> positions = new HashMap<>();
        UUID lastOperation;
        List<DeploymentProblem> problems = List.of();
        int start, frames;
    }

    /** Presence check only. Mutations require a separately validated ownership manifest. */
    public static boolean hasAssets(net.minecraft.server.MinecraftServer server, RoomId room) {
        try {
            var storage = com.cdp.codpattern.config.storage.ServerMapStorage.get(server);
            var registration = storage.migration().registration(room.gameType());
            if (registration == null) return true;
            var path = storage.paths().map(registration.directory(),room.mapName()).resolve(DeploymentResourcesPlan.MANIFEST);
            com.cdp.codpattern.config.storage.StorageFiles.checkPath(path);
            return !java.nio.file.Files.notExists(path,java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (java.io.IOException | RuntimeException unavailable) { return true; }
    }

    private static List<Capability> catalog(Session s) {
        var player = s.owner;
        var result = new ArrayList<Capability>();
        for (var entry : ModeModules.catalog().deploymentProviders().entrySet()) {
            String mode = entry.getKey();
            if (!DeploymentSources.allows(s, mode, Access.READ)) continue;
            var access = EnumSet.of(Access.READ);
            for (var a : Access.values()) if (DeploymentSources.allows(s, mode, a)) access.add(a);
            if (access.contains(Access.CREATE)) {
                try {
                    var core = FPSMCore.getInstance();
                    var storage = com.cdp.codpattern.config.storage.ServerMapStorage.get(player.server);
                    if (core.getServer() != player.server || !core.checkGameType(mode)
                            || core.getPreBuildGame(mode) == null || storage.migration().registration(mode) == null
                            || storage.blocked(mode) || storage.managementUnavailable(mode)) access.remove(Access.CREATE);
                } catch (RuntimeException unavailable) { access.remove(Access.CREATE); }
            }
            result.add(new Capability(mode, DeploymentHandshake.fingerprint(entry.getValue()), access));
        }
        return List.copyOf(result);
    }

    private static DeploymentView select(Session s, RoomId room) {
        DeploymentChannel.cancelSelection(s.owner);
        s.writes.fragments.reset();
        s.extension.positions.clear();
        s.extension.problems = List.of();
        s.baseline = null;
        s.extension.base = null;
        if (s.grant.kind() != ToolKind.DEPLOYMENT || !DeploymentSources.allows(s, room.gameType(), Access.READ))
            throw new SecurityException("denied");
        var view = capture(s, room);
        s.extension.base = view;
        return view;
    }

    static DeploymentView capture(Session s, RoomId room) {
        return capture(s, room, false);
    }

    static DeploymentView capture(Session s, RoomId room, boolean global) {
        var server = s.owner.server;
        var provider = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow();
        var d = provider.descriptor();
        if (!d.mode().equals(room.gameType())) throw new SecurityException("denied");
        var detail = MapManagementService.detail(server, room).orElseThrow();
        if (!global && !s.grant.dimension().equals(detail.dimensionId())) throw new SecurityException("wrong_dimension");
        var map = FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName()).orElseThrow();
        if (map.getServerLevel().getServer() != server
                || !map.getServerLevel().dimension().location().toString().equals(detail.dimensionId())
                || !global && map.getServerLevel() != s.owner.serverLevel()) throw new SecurityException("wrong_dimension");
        String reason = MapManagementService.editBlockedReason(server, room, detail.summary().status(),
                RoomTerminationService.get(server).progress(room).offlinePending() > 0);
        if (reason.isEmpty() && map.getMapTeams().hasMembers()) reason = "occupied";
        if (reason.isEmpty() && (detail.revision().isBlank() || Set.of("unsupported","unpersisted").contains(detail.revision())
                || com.cdp.codpattern.config.storage.ServerMapStorage.get(server).migration()
                .blocksMap(room.gameType(), room.mapName()))) reason = "storage_unavailable";
        if (reason.isEmpty() && !DeploymentSources.allows(s, d.mode(), Access.SAVE)) reason = "unsupported";
        var elements = provider.reader().read(new DeploymentReader.Context(room, detail.revision(), detail.dimensionId(), map));
        for (var e : elements) {
            var layer = d.layer(e.layer());
            if (!layer.keys().contains(e.scope()) || !layer.anchors().keySet().equals(e.anchors().keySet())
                    || !layer.fields().stream().map(DeploymentDescriptor.Field::id).toList().containsAll(e.fields().keySet()))
                throw new IllegalArgumentException("Undeclared deployment data");
        }
        return new DeploymentView(room, detail.revision(), d.fingerprint(), detail.dimensionId(),
                detail.pos1(), detail.pos2(), reason, elements);
    }

    private static void respond(ServerPlayer player, DeploymentFrame frame, String action, byte[] value) {
        for (var page : DeploymentFrame.split(frame.session(), frame.operation(), frame.sequence(), action, value))
            DeploymentChannel.reply(player, page);
    }

    public static boolean mayDeliver(ServerPlayer player, DeploymentFrame frame) {
        if ("error".equals(frame.action())) return true;
        var current = DeploymentSessionService.find(player);
        return current != null && current.grant.session().equals(frame.session());
    }

    private static void error(ServerPlayer player, DeploymentFrame frame, String reason) {
        respond(player, frame, "error", pack(256, buf -> buf.writeUtf(reason, 64)));
    }

    private record Identity(String kind, RoomId room, String digest) {}

    private static Feet feet(Session s, RoomId room, String layer, String anchor) {
        if (s.extension.base == null || !s.extension.base.room().equals(room) || !s.extension.base.blocked().isEmpty()
                || !DeploymentSources.allows(s,room.gameType(),Access.SAVE))
            throw new SecurityException("denied");
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        if (layer.isEmpty() || descriptor.layer(layer).anchors().get(anchor) != DeploymentDescriptor.Pick.FEET)
            throw new IllegalArgumentException("Invalid feet anchor");
        int tick = s.owner.server.getTickCount();
        if (s.extension.positions.size() >= 8192) {
            s.extension.positions.values().removeIf(p -> p.expired(tick));
            if (s.extension.positions.size() >= 8192) throw new SecurityException("denied");
        }
        if (!s.extension.base.equals(capture(s, room))) throw new SecurityException("denied");
        var pos = s.owner.blockPosition().immutable();
        if (!DeploymentPicking.destination(s.owner,pos,false).isEmpty()) throw new IllegalArgumentException("feet");
        var proof = UUID.randomUUID();
        s.extension.positions.put(proof,new Footprint(s.extension.base,layer,anchor,pos,tick));
        return new Feet(proof,pos);
    }

    private static DeploymentResult save(Session s, UUID op, long seq, DeploymentDelta data, String digest,
            java.util.function.Consumer<DeploymentResult> callback) {
        var room = data.room();
        if (op == null || ModeModules.catalog().deployment(room.gameType()).isPresent()
                || !DeploymentSources.allows(s, room.gameType(), Access.SAVE)
                || data.range() != null && !DeploymentSources.allows(s,room.gameType(),Access.RESIZE))
            return DeploymentResult.fail("denied");
        var identity = new Identity("save", room, digest);
        var base = s.extension.base;
        if (base == null || !base.room().equals(room) || !base.revision().equals(data.revision())
                || !base.fingerprint().equals(data.fingerprint())) {
            var previous = s.writes.lookup(op, identity);
            if (!previous.error().equals("unknown_result")) return previous;
            previous = DeploymentTransactionJournal.status(s.owner, room, op, digest);
            return previous.error().equals("unknown_result") ? DeploymentResult.fail("stale") : previous;
        }
        return DeploymentWrites.enqueue(s.owner, s.grant.session(), op, seq, identity, () -> {
            if (!base.blocked().isEmpty()) return "write_blocked";
            var live = capture(s, room);
            return !live.blocked().isEmpty() ? "write_blocked" : base.equals(live) ? "" : "stale";
        }, () -> DeploymentDefinitionCommit.execute(s, op, digest, data), callback);
    }

    private static DeploymentResult create(Session s, UUID op, long seq, DeploymentCreation data, String digest,
            java.util.function.Consumer<DeploymentResult> callback) {
        var room = RoomId.of(data.mode(), data.name());
        if (op == null || ModeModules.catalog().deployment(room.gameType()).isPresent()
                || !DeploymentSources.allows(s, room.gameType(), Access.CREATE))
            return DeploymentResult.fail("denied");
        return DeploymentWrites.enqueue(s.owner, s.grant.session(), op, seq, new Identity("create", room, digest), data::validate, () -> {
            if (!allowed(s, room.gameType(), Access.CREATE)) return DeploymentResult.fail("denied");
            return DeploymentCreationService.createExtended(s.owner, data, op, digest);
        }, callback);
    }

    private static DeploymentResult status(Session s, UUID operation, DeploymentCommands.Status request) {
        var room = request.room();
        if (s.grant.kind() != ToolKind.DEPLOYMENT || !DeploymentSources.allows(s, room.gameType(), Access.READ)
                || !DeploymentSources.allows(s, room.gameType(), request.creation() ? Access.CREATE : Access.SAVE)
                || !request.digest().matches("[0-9a-f]{64}")) return DeploymentResult.fail("denied");
        var known = s.writes.lookup(operation, new Identity(request.creation() ? "create" : "save", room, request.digest()));
        if (!known.error().equals("unknown_result")) return known;
        return request.creation() ? DeploymentCreationService.status(s.owner, room, operation, request.digest())
                : DeploymentTransactionJournal.status(s.owner,room,operation,request.digest());
    }

    private static void result(ServerPlayer player, DeploymentFrame f, DeploymentResult result) {
        respond(player, f, result.error().equals("queued") ? "queued" : "result",
                pack(2048, b -> new DeploymentReceipt(f.session(), f.operation(), result).encode(b)));
    }

    private static final Set<String> PAGE_REQUESTS = Set.of("page_target", "page_pick", "page_stop", "page_close");
    private static final Set<String> REQUESTS = Set.of("catalog", "select", "feet", "problems",
            "summary", "create", "save", "status", "page_open");

    public static void receive(ServerPlayer player, DeploymentFrame f) {
        if (player == null || !player.server.isSameThread() || player.connection == null
                || !DeploymentChannel.present(player.connection.connection)) return;
        // Reject unknown actions before touching the current grant, sequence, or partial upload.
        if (!REQUESTS.contains(f.action()) && !PAGE_REQUESTS.contains(f.action())) return;
        try {
            var s = DeploymentSessionService.find(player);
            if (s == null || !s.grant.session().equals(f.session())) {
                if (s != null) DeploymentDiagnostics.oldHandle(s);
                if (f.offset() == 0 && DeploymentSessionService.limit(player)) error(player, f, "expired");
                return;
            }
            if ((s.extension.page != null) != PAGE_REQUESTS.contains(f.action())
                    || s.grant.source() == ToolSource.LEGACY_CREATOR || s.grant.source() == ToolSource.LEGACY_SPAWN
                    || s.grant.kind() == ToolKind.MANAGEMENT && !Set.of("catalog", "summary").contains(f.action())
                    || s.grant.kind() == ToolKind.DEPLOYMENT && "summary".equals(f.action())) {
                if (f.offset() == 0 && DeploymentSessionService.limit(player)) error(player, f, "denied");
                return;
            }
            int tick = player.server.getTickCount();
            var state = s.extension;
            if (tick - state.start >= 20) { state.start = tick; state.frames = 0; }
            if (++state.frames > 192) {
                state.upload.reset();
                if (state.frames == 193) error(player, f, "rate_limited");
                return;
            }
            if (s.writes.pendingOrder() != Long.MAX_VALUE && !Set.of("save", "create", "status").contains(f.action())) {
                if (f.offset() == 0 && DeploymentSessionService.limit(player)) error(player, f, "rate_limited");
                return;
            }
            int limit = "catalog".equals(f.action()) ? DeploymentHandshake.MAX
                    : "save".equals(f.action()) ? DeploymentFrame.MAX_UPLOAD : 2048;
            byte[] complete = state.upload.accept(f, tick, limit);
            if (complete == null) return;
            if (!DeploymentSessionService.limit(player)) {
                if (state.frames <= 9) error(player, f, "rate_limited");
                return;
            }
            if ("save".equals(f.action())) {
                var delta = DeploymentDeltaWire.decode(complete);
                ensure(s,delta.room().gameType(),Access.SAVE);
                if (delta.range() != null) ensure(s,delta.room().gameType(),Access.RESIZE);
                var queued = save(s,f.operation(),f.sequence(),delta,f.digest(),receipt -> result(player,f,receipt));
                result(player,f,queued);
                return;
            }
            if ("create".equals(f.action())) {
                var data = DeploymentCommands.creation(complete);
                ensure(s, data.mode(), Access.CREATE);
                var queued = create(s, f.operation(), f.sequence(), data, f.digest(), receipt -> result(player, f, receipt));
                result(player, f, queued);
                return;
            }
            if ("status".equals(f.action())) {
                var target = DeploymentCommands.status(complete);
                ensure(s, target.room().gameType(), target.creation() ? Access.CREATE : Access.SAVE);
                var status = status(s, f.operation(), target);
                respond(player, f, "result", pack(2048, b ->
                        new DeploymentReceipt(f.session(), f.operation(), status).encode(b)));
                return;
            }
            if (f.sequence() <= s.sequence) { error(player, f, "stale"); return; }
            s.touched = tick;
            s.sequence = f.sequence();
            switch (f.action()) {
                case "page_open" -> respond(player, f, "page_open",
                        DeploymentPages.encode(DeploymentContent.open(s, DeploymentPages.open(complete))));
                case "page_target" -> respond(player, f, "page_target",
                        DeploymentPages.encode(DeploymentContent.start(s, DeploymentPages.target(complete))));
                case "page_pick" -> {
                    var pos = DeploymentContent.pick(s, DeploymentPages.pick(complete));
                    pos.ifPresentOrElse(
                            block -> respond(player, f, "page_pick", pack(8, b -> b.writeBlockPos(block))),
                            () -> error(player, f, "out_of_bounds"));
                }
                case "page_stop" -> {
                    DeploymentContent.stop(s, DeploymentPages.stop(complete));
                    respond(player, f, "page_stop", new byte[0]);
                }
                case "page_close" -> {
                    DeploymentContent.close(s, DeploymentPages.id(complete));
                    respond(player, f, "page_close", new byte[0]);
                }
                case "feet" -> {
                    record Request(RoomId room, String layer, String anchor) {}
                    var r = unpack(complete,2048,b -> {
                        var room = MapAdminData.readRoom(b);
                        return new Request(room,b.readUtf(128),b.readUtf(128));
                    });
                    ensure(s,r.room().gameType(),Access.SAVE);
                    var feet = feet(s,r.room(),r.layer(),r.anchor());
                    respond(player,f,"feet",pack(24,b -> { b.writeUUID(feet.proof()); b.writeBlockPos(feet.position()); }));
                }
                case "problems" -> {
                    if (complete.length != 0) throw new IllegalArgumentException("Unexpected body");
                    respond(player,f,"problems",DeploymentDeltaWire.problems(
                            f.operation().equals(state.lastOperation) ? state.problems : List.of()));
                }
                case "summary" -> {
                    var target = DeploymentCommands.detail(complete);
                    var room = target.room();
                    if (s.grant.kind() != ToolKind.MANAGEMENT || target.revision().isBlank())
                        throw new SecurityException("denied");
                    ensure(s, room.gameType(), Access.READ);
                    var summary = MapManagementService.deploymentSummary(player.server, room, target.revision());
                    respond(player, f, "summary", DeploymentSummaryWire.encode(summary));
                }
                case "catalog" -> {
                    // Even a malformed re-negotiation must not leave stale write rights in effect.
                    state.negotiated = Map.of();
                    state.base = null;
                    state.positions.clear();
                    state.problems = List.of();
                    state.lastOperation = null;
                    var offered = DeploymentHandshake.decode(complete);
                    Map<String, Capability> accepted = new LinkedHashMap<>();
                    for (var option : catalog(s)) {
                        var remote = offered.get(option.mode());
                        if (remote == null || !remote.fingerprint().equals(option.fingerprint())) continue;
                        Set<Access> permissions = new HashSet<>(option.access());
                        permissions.retainAll(remote.access());
                        if (permissions.contains(Access.READ))
                            accepted.put(option.mode(), new Capability(option.mode(), option.fingerprint(), permissions));
                    }
                    state.negotiated = Map.copyOf(accepted);
                    respond(player, f, "catalog", DeploymentHandshake.encode(List.copyOf(accepted.values())));
                }
                case "select" -> {
                    RoomId room = unpack(complete, 1024, MapAdminData::readRoom);
                    ensure(s, room.gameType(), Access.READ);
                    var view = select(s, room);
                    respond(player, f, "snapshot", encode(view));
                }
                default -> error(player, f, "unsupported");
            }
        } catch (SecurityException denied) {
            error(player, f, "wrong_dimension".equals(denied.getMessage()) ? "wrong_dimension" : "denied");
        } catch (IndexOutOfBoundsException tooLarge) {
            error(player, f, "too_large");
        } catch (IllegalArgumentException bad) {
            error(player, f, "invalid_target");
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Deployment request {} failed", f.operation(), failure);
            error(player, f, "error");
        }
    }

    static void ensure(Session s, String mode, Access access) {
        if (!allowed(s, mode, access)) throw new SecurityException("denied");
    }

    static boolean allowed(Session s, String mode, Access access) {
        var granted = s.extension.negotiated.get(mode);
        return granted != null && granted.access().contains(access) && DeploymentSources.allows(s, mode, access);
    }
}
