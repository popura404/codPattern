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
    static final class State {
        final DeploymentAssembly upload = new DeploymentAssembly();
        Map<String, Capability> negotiated = Map.of();
        DeploymentView base;
        int start, frames;
    }

    private static Handle handle(Session s) {
        return new Handle(s.grant.session(), s.grant.world(), s.grant.dimension());
    }

    private static Session require(ServerPlayer player, Handle token) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Off server thread");
        var s = DeploymentSessionService.find(player);
        if (s == null || !handle(s).equals(token)) throw new SecurityException("expired");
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
            if (f.sequence() <= s.sequence) { error(player, f, "stale"); return; }
            s.touched = tick;
            s.sequence = f.sequence();
            switch (f.action()) {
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
