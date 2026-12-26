package com.cdp.codpattern.client.gui.map.shared;

import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.DeploymentResult;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.Capability;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentView;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProblem;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.Feet;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import java.util.*;
import java.util.function.BiConsumer;
import static com.cdp.codpattern.network.map.DeploymentPayload.*;

/** Client-thread transfers tied to the actual connection. A late page cannot select a different room. */
public final class DeploymentLink {
    private DeploymentLink() {}
    private static Map<String, Capability> negotiated = Map.of();
    private static final Map<String, Read> pending = new HashMap<>();
    private static Runnable waiting;
    private static ToolGrant current;
    private record Read(Connection connection, UUID token, UUID op, long sequence, DeploymentAssembly pages,
                        long until, BiConsumer<byte[], String> done) {}

    static void clear() {
        pending.clear();
        waiting = null;
        negotiated = Map.of();
        current = null;
    }

    public static boolean allows(String mode, Access access) {
        var c = negotiated.get(mode);
        return c != null && c.access().contains(access);
    }

    static void open(Connection connection, MapToolRequest request, ResourceLocation key, InteractionHand hand) {
        send(connection, request.token(), UUID.randomUUID(), request.sequence(), "open", "grant",
                pack(512, b -> { b.writeResourceLocation(key); b.writeEnum(hand); }),
                (data, error) -> MapToolsClient.reply(connection, data == null
                        ? new MapToolReply(request.token(), request.sequence(), null, error)
                        : unpack(data, 1024, MapToolReply::decode)));
    }

    static void start(Connection connection, ToolGrant grant) {
        clear();
        if (!DeploymentChannel.present(connection)) return;
        current = grant;
        var modes = ModeModules.catalog().deploymentProviders().values().stream()
                .map(p -> new Capability(p.descriptor().mode(), p.descriptor().fingerprint(), EnumSet.allOf(Access.class)))
                .toList();
        if (modes.size() > 128) return;
        send(connection, grant.session(), UUID.randomUUID(), MapToolsClient.next(), "catalog", "catalog",
                DeploymentHandshake.encode(modes), (data, error) -> {
                    if (data != null) negotiated = DeploymentHandshake.decode(data);
                    var next = waiting;
                    waiting = null;
                    if (next != null) next.run();
                });
    }

    public static long select(ToolGrant grant, RoomId room, BiConsumer<DeploymentView, String> done) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || !MapToolsClient.active(grant)
                || !DeploymentChannel.present(connection.getConnection())) return -1;
        long request = MapToolsClient.next();
        Runnable action = () -> {
            if (!allows(room.gameType(), Access.READ)) { done.accept(null, "unsupported"); return; }
            send(connection.getConnection(), grant.session(), UUID.randomUUID(), request, "select", "snapshot",
                    pack(1024, b -> MapAdminData.writeRoom(b, room)), (data, error) -> {
                        if (data == null) { done.accept(null, error); return; }
                        var view = decode(data);
                        if (!room.equals(view.room()) || !grant.dimension().equals(view.dimension())
                                || !negotiated.get(room.gameType()).fingerprint().equals(view.fingerprint()))
                            done.accept(null, "stale");
                        else done.accept(view, "");
                    });
        };
        if (pending.containsKey("catalog")) waiting = action;
        else if (!allows(room.gameType(), Access.READ)) return -1;
        else action.run();
        return request;
    }

    public static boolean summary(RoomId room, String revision, BiConsumer<DeploymentSummary, String> done) {
        var grant = current;
        if (grant == null || !MapToolsClient.active(grant) || revision == null || revision.isBlank()
                || ModeModules.catalog().deployment(room.gameType()).isPresent()) return false;
        Runnable action = () -> {
            var listener = Minecraft.getInstance().getConnection();
            if (listener == null || !MapToolsClient.active(grant)) return;
            if (!allows(room.gameType(), Access.READ)) { done.accept(null, "unsupported"); return; }
            send(listener.getConnection(), grant.session(), UUID.randomUUID(), MapToolsClient.next(),
                    "summary", "summary", DeploymentCommands.query(room, revision),
                    (data, error) -> done.accept(data == null ? null : DeploymentSummaryWire.decode(data), error));
        };
        if (pending.containsKey("catalog")) waiting = action;
        else if (!allows(room.gameType(), Access.READ)) return false;
        else action.run();
        return true;
    }

    static void submit(Connection connection, ToolGrant grant, UUID id, long seq, String action,
                       byte[] data, java.util.function.Consumer<DeploymentResult> done) {
        send(connection, grant.session(), id, seq, action, "result", data, (bytes, error) -> {
            if (bytes == null) {
                done.accept(DeploymentResult.fail(error.equals("timeout") ? "unknown_result" : error));
                return;
            }
            var receipt = unpack(bytes, 2048, DeploymentReceipt::decode);
            if (!receipt.operation().equals(id) || !receipt.session().equals(grant.session()))
                done.accept(DeploymentResult.fail("unknown_result"));
            else done.accept(receipt.result());
        });
    }

    public static void cancelFeet(ToolGrant grant) {
        var read = pending.get("feet");
        if (read != null && read.token().equals(grant.session())) pending.remove("feet",read);
    }

    public static boolean feet(ToolGrant grant, RoomId room, String layer, String anchor, BiConsumer<Feet,String> done) {
        var listener = Minecraft.getInstance().getConnection();
        if (!MapToolsClient.active(grant) || listener == null || !allows(room.gameType(),Access.SAVE)
                || pending.containsKey("feet")) return false;
        send(listener.getConnection(),grant.session(),UUID.randomUUID(),MapToolsClient.next(),"feet","feet",
                pack(2048,b -> {
                    MapAdminData.writeRoom(b,room);
                    b.writeUtf(layer,128);
                    b.writeUtf(anchor,128);
                }),(data,error) ->
                        done.accept(data == null ? null : unpack(data,24,b -> new Feet(b.readUUID(),b.readBlockPos())),error));
        return true;
    }

    public static boolean problems(ToolGrant grant, UUID operation, java.util.function.Consumer<List<DeploymentProblem>> done) {
        var listener = Minecraft.getInstance().getConnection();
        if (!MapToolsClient.active(grant) || listener == null) return false;
        send(listener.getConnection(),grant.session(),operation,MapToolsClient.next(),"problems","problems",
                new byte[0],(data,error) -> done.accept(data == null ? List.of() : DeploymentDeltaWire.problems(data)));
        return true;
    }

    public static boolean status(ToolGrant grant, RoomId room, UUID operation, String digest, boolean creation,
                                 java.util.function.Consumer<DeploymentResult> done) {
        var listener = Minecraft.getInstance().getConnection();
        if (!MapToolsClient.active(grant) || listener == null || !allows(room.gameType(), Access.READ)) return false;
        submit(listener.getConnection(), grant, operation, MapToolsClient.next(), "status",
                DeploymentCommands.query(new DeploymentCommands.Status(room, digest, creation)), done);
        return true;
    }

    static void send(Connection connection, UUID token, UUID op, long seq, String action, String reply,
                     byte[] body, BiConsumer<byte[], String> done) {
        if (!DeploymentChannel.present(connection) || body.length > DeploymentFrame.MAX_UPLOAD)
            throw new IllegalArgumentException("Unavailable deployment transfer");
        var frames = DeploymentFrame.split(token, op, seq, action, body);
        pending.put(reply, new Read(connection, token, op, seq, new DeploymentAssembly(),
                System.nanoTime() + 15_000_000_000L, done));
        for (var f : frames) DeploymentChannel.send(connection, f);
    }

    static void tick() {
        long now = System.nanoTime();
        for (var e : List.copyOf(pending.entrySet())) {
            var r = e.getValue();
            if (r.until() < now && pending.remove(e.getKey(), r)) r.done().accept(null, "timeout");
        }
    }

    public static void receive(Connection connection, DeploymentFrame frame) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != connection || mc.player == null) return;
        for (var e : pending.entrySet()) {
            var r = e.getValue();
            if (r.connection() != connection || !r.token().equals(frame.session()) || r.sequence() != frame.sequence()
                    || !r.op().equals(frame.operation())) continue;
            boolean error = "error".equals(frame.action());
            if (!error && !frame.action().equals(e.getKey())) return;
            try {
                var data = r.pages().accept(frame, mc.player.tickCount, DeploymentFrame.MAX_SNAPSHOT);
                if (data == null) return;
                pending.remove(e.getKey());
                if (error) r.done().accept(null, unpack(data, 256, b -> b.readUtf(64)));
                else r.done().accept(data, "");
            } catch (RuntimeException malformed) {
                pending.remove(e.getKey(), r);
                r.done().accept(null, "error");
            }
            return;
        }
    }
}
