package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.network.map.*;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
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

    private static Handle handle(Session s) {
        return new Handle(s.grant.session(), s.grant.world(), s.grant.dimension());
    }

    /** Does not renew or grant access. A subsequent action still checks the current session. */
    public static boolean isCurrent(ServerPlayer player, Handle token) {
        if (player == null || token == null || !player.server.isSameThread()) return false;
        var current = DeploymentSessionService.find(player);
        return current != null && handle(current).equals(token);
    }

    private static Session require(ServerPlayer player, Handle token) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Off server thread");
        var s = DeploymentSessionService.find(player);
        if (s == null || !handle(s).equals(token)) {
            if (s != null) DeploymentDiagnostics.record(player.server, DeploymentDiagnostics.Reason.OLD_HANDLE);
            throw new SecurityException("expired");
        }
        return s;
    }

    public static Optional<Handle> open(ServerPlayer player, ResourceLocation binding, InteractionHand hand) {
        if (player == null || !player.server.isSameThread() || !DeploymentSessionService.limit(player))
            return Optional.empty();
        return Optional.ofNullable(DeploymentSources.open(player, binding, hand)).map(DeploymentGateway::handle);
    }

    public static List<Capability> catalog(ServerPlayer player, Handle token) {
        var s = require(player, token);
        var result = new ArrayList<Capability>();
        for (var entry : ModeModules.catalog().deploymentProviders().entrySet()) {
            String mode = entry.getKey();
            if (!DeploymentSources.allows(s, mode, Access.READ)) continue;
            var d = entry.getValue().descriptor();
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
            result.add(new Capability(mode, d.fingerprint(), access));
        }
        return List.copyOf(result);
    }

    public static void close(ServerPlayer player, Handle token) {
        var s = require(player, token);
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.CLOSE, token.session(),
                s.sequence + 1, s.grant.kind(), s.grant.source(), null));
    }

    public static DeploymentView read(ServerPlayer player, Handle token, RoomId room) {
        var s = require(player, token);
        if (!DeploymentSessionService.limit(player)) throw new IllegalStateException("rate_limited");
        return select(s, room);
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
        var server = s.owner.server;
        var provider = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow();
        var d = provider.descriptor();
        if (!d.mode().equals(room.gameType())) throw new SecurityException("denied");
        var detail = MapManagementService.detail(server, room).orElseThrow();
        if (!s.grant.dimension().equals(detail.dimensionId())) throw new SecurityException("wrong_dimension");
        var map = FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName()).orElseThrow();
        if (map.getServerLevel() != s.owner.serverLevel()) throw new SecurityException("wrong_dimension");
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
        return current != null && ("grant".equals(frame.action()) || current.grant.session().equals(frame.session()));
    }

    private static void error(ServerPlayer player, DeploymentFrame frame, String reason) {
        respond(player, frame, "error", pack(256, buf -> buf.writeUtf(reason, 64)));
    }

    private record Identity(String kind, RoomId room, String digest) {}

    public static Feet feet(ServerPlayer player, Handle handle, RoomId room) {
        return feet(player,handle,room,"","");
    }

    public static Feet feet(ServerPlayer player, Handle handle, RoomId room, String layer, String anchor) {
        var s = require(player,handle);
        if (!DeploymentSessionService.limit(player)) throw new SecurityException("rate_limited");
        return feet(s,room,layer,anchor);
    }

    private static Feet feet(Session s, RoomId room, String layer, String anchor) {
        if (s.extension.base == null || !s.extension.base.room().equals(room) || !s.extension.base.blocked().isEmpty()
                || !DeploymentSources.allows(s,room.gameType(),Access.SAVE))
            throw new SecurityException("denied");
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        if (layer.isEmpty() && anchor.isEmpty()) {
            for (var candidate : descriptor.layers()) for (var entry : candidate.anchors().entrySet()) {
                if (entry.getValue() != DeploymentDescriptor.Pick.FEET) continue;
                if (!layer.isEmpty()) throw new IllegalArgumentException("Ambiguous feet anchor");
                layer = candidate.id();
                anchor = entry.getKey();
            }
        }
        if (layer.isEmpty() || descriptor.layer(layer).anchors().get(anchor) != DeploymentDescriptor.Pick.FEET)
            throw new IllegalArgumentException("Invalid feet anchor");
        return recordPosition(s, layer, anchor, s.owner.blockPosition());
    }

    public static Feet toolPoint(ServerPlayer player, Handle handle, RoomId room, String layer, String anchor,
                                 net.minecraft.core.BlockPos position) {
        var s = require(player, handle);
        var base = s.extension.base;
        if (s.binding == null || base == null || !base.room().equals(room) || !base.blocked().isEmpty()
                || !DeploymentSources.allows(s, room.gameType(), Access.SAVE)) throw new SecurityException("denied");
        var provider = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow();
        var pick = provider.descriptor().layer(layer).anchors().get(anchor);
        if (pick == null || pick == DeploymentDescriptor.Pick.FEET)
            throw new IllegalArgumentException("Use feet for a player position");
        return recordPosition(s, layer, anchor, position);
    }

    private static Feet recordPosition(Session s, String layer, String anchor, net.minecraft.core.BlockPos position) {
        int tick = s.owner.server.getTickCount();
        if (s.extension.positions.size() >= 8192) {
            s.extension.positions.values().removeIf(p -> p.expired(tick));
            if (s.extension.positions.size() >= 8192) throw new SecurityException("denied");
        }
        var pos = position.immutable();
        if (!DeploymentPicking.destination(s.owner,pos,false).isEmpty()) throw new IllegalArgumentException("feet");
        var proof = UUID.randomUUID();
        s.extension.positions.put(proof,new Footprint(s.extension.base,layer,anchor,pos,tick));
        return new Feet(proof,pos);
    }

    public static List<DeploymentProblem> problems(ServerPlayer player, Handle handle, UUID operation) {
        var s = require(player,handle);
        return operation.equals(s.extension.lastOperation) ? s.extension.problems : List.of();
    }

    public static DeploymentResult save(ServerPlayer player, Handle handle, UUID operation, DeploymentDelta delta) {
        return save(player,handle,operation,delta,ignored -> {});
    }

    public static DeploymentResult save(ServerPlayer player, Handle handle, UUID operation, DeploymentDelta delta,
            java.util.function.Consumer<DeploymentResult> callback) {
        var s = require(player,handle);
        if (!DeploymentSessionService.limit(player)) return DeploymentResult.fail("rate_limited");
        return save(s,operation,s.sequence + 1,delta,DeploymentAccess.digest(delta),safe(callback));
    }

    private static java.util.function.Consumer<DeploymentResult> safe(java.util.function.Consumer<DeploymentResult> reply) {
        Objects.requireNonNull(reply);
        return result -> {
            try { reply.accept(result); }
            catch (RuntimeException | LinkageError failure) {
                LogUtils.getLogger().error("Deployment result callback failed", failure);
            }
        };
    }

    private static DeploymentResult save(Session s, UUID op, long seq, DeploymentDelta data, String digest,
            java.util.function.Consumer<DeploymentResult> callback) {
        var room = data.room();
        if (op == null || ModeModules.catalog().deployment(room.gameType()).isPresent()
                || !DeploymentSources.allows(s, room.gameType(), Access.SAVE)
                || data.range() != null && !DeploymentSources.allows(s,room.gameType(),Access.RESIZE))
            return DeploymentResult.fail("denied");
        return DeploymentWrites.enqueue(s.owner,s.grant.session(),op,seq,new Identity("save",room,digest),
                () -> DeploymentDefinitionCommit.execute(s,op,digest,data),callback);
    }

    public static DeploymentResult create(ServerPlayer player, Handle token, UUID operation, DeploymentCreation data) {
        return create(player,token,operation,data,ignored -> {});
    }

    public static DeploymentResult create(ServerPlayer player, Handle token, UUID operation, DeploymentCreation data,
            java.util.function.Consumer<DeploymentResult> callback) {
        var s = require(player, token);
        if (!DeploymentSessionService.limit(player)) return DeploymentResult.fail("rate_limited");
        return create(s, operation, s.sequence + 1, data, DeploymentFrame.digest(DeploymentCommands.create(data)),
                safe(callback));
    }

    private static DeploymentResult create(Session s, UUID op, long seq, DeploymentCreation data, String digest,
            java.util.function.Consumer<DeploymentResult> callback) {
        var room = RoomId.of(data.mode(), data.name());
        if (op == null || ModeModules.catalog().deployment(room.gameType()).isPresent()
                || !DeploymentSources.allows(s, room.gameType(), Access.CREATE))
            return DeploymentResult.fail("denied");
        return DeploymentWrites.enqueue(s.owner, s.grant.session(), op, seq, new Identity("create", room, digest), () -> {
            if (!DeploymentSources.allows(s, room.gameType(), Access.CREATE)) return DeploymentResult.fail("denied");
            return DeploymentCreationService.createExtended(s.owner, data, op, digest);
        }, callback);
    }

    public static DeploymentResult status(ServerPlayer player, Handle token, RoomId room, UUID operation,
                                           String digest, boolean creation) {
        var s = require(player, token);
        if (!DeploymentSessionService.limit(player)) return DeploymentResult.fail("rate_limited");
        return status(s, operation, new DeploymentCommands.Status(room, digest, creation));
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

    public static void receive(ServerPlayer player, DeploymentFrame f) {
        if (!player.server.isSameThread() || !DeploymentChannel.present(player.connection.connection)) return;
        try {
            if ("open".equals(f.action())) {
                if (f.total() > 512 || f.offset() != 0 || !DeploymentSessionService.limit(player)) return;
                var input = new DeploymentAssembly().accept(f, player.server.getTickCount(), 512);
                var source = unpack(input, 512, buf -> Map.entry(buf.readResourceLocation(),
                        buf.readEnum(InteractionHand.class)));
                var session = DeploymentSources.open(player, source.getKey(), source.getValue());
                if (session == null) throw new SecurityException("denied");
                respond(player, f, "grant", pack(1024, buf ->
                        new MapToolReply(f.session(), f.sequence(), session.grant, "").encode(buf)));
                return;
            }
            var s = DeploymentSessionService.find(player);
            if (s == null || !s.grant.session().equals(f.session())) {
                if (f.offset() == 0 && DeploymentSessionService.limit(player)) error(player, f, "expired");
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
            byte[] complete = state.upload.accept(f, tick, DeploymentFrame.MAX_UPLOAD);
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
                ensure(s, target.room().gameType(), Access.READ);
                var status = status(s, f.operation(), target);
                respond(player, f, "result", pack(2048, b ->
                        new DeploymentReceipt(f.session(), f.operation(), status).encode(b)));
                return;
            }
            if (f.sequence() <= s.sequence) { error(player, f, "stale"); return; }
            s.touched = tick;
            s.sequence = f.sequence();
            switch (f.action()) {
                case "feet" -> {
                    record Request(RoomId room, String layer, String anchor) {}
                    var r = unpack(complete,2048,b -> {
                        var room = MapAdminData.readRoom(b);
                        return b.isReadable() ? new Request(room,b.readUtf(128),b.readUtf(128)) : new Request(room,"","");
                    });
                    ensure(s,r.room().gameType(),Access.SAVE);
                    var feet = feet(s,r.room(),r.layer(),r.anchor());
                    respond(player,f,"feet",pack(24,b -> { b.writeUUID(feet.proof()); b.writeBlockPos(feet.position()); }));
                }
                case "problems" -> {
                    if (complete.length != 0) throw new IllegalArgumentException("Unexpected body");
                    respond(player,f,"problems",DeploymentDeltaWire.problems(problems(player,handle(s),f.operation())));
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
                    var offered = DeploymentHandshake.decode(complete);
                    Map<String, Capability> accepted = new LinkedHashMap<>();
                    for (var option : catalog(player, handle(s))) {
                        var remote = offered.get(option.mode());
                        if (remote == null || !remote.fingerprint().equals(option.fingerprint())) continue;
                        Set<Access> permissions = new HashSet<>(option.access());
                        permissions.retainAll(remote.access());
                        if (permissions.contains(Access.READ))
                            accepted.put(option.mode(), new Capability(option.mode(), option.fingerprint(), permissions));
                    }
                    state.negotiated = Map.copyOf(accepted);
                    state.base = null;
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
        var granted = s.extension.negotiated.get(mode);
        if (granted == null || !granted.access().contains(access) || !DeploymentSources.allows(s, mode, access))
            throw new SecurityException("denied");
    }
}
