package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.*;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.*;
import com.cdp.codpattern.network.map.DeploymentHandshake.Capability;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.network.NetworkHooks;

import java.util.*;

import static com.cdp.codpattern.network.map.DeploymentPayload.*;

/**
 * Isolated GameTest peer. Only Forge login metadata is simulated. OPEN, negotiation, frame
 * decoding, grants, request limits, queueing and the actual response outbox remain in use.
 * This source can also be compiled in an addon's test namespace. Excluded from player jars.
 */
public final class DeploymentClientGameTests implements AutoCloseable {
    private static final ResourceLocation CHANNEL = ResourceLocation.parse("codpattern:deployment_v2");
    private final ServerPlayer player;
    private final ServerGamePacketListenerImpl original;
    private final EmbeddedChannel channel = new EmbeddedChannel();
    private final List<DeploymentFrame> replies = new ArrayList<>();
    private final ToolSource source;
    private final ToolKind kind;
    private final UUID session;
    private long sequence = 1;
    private Map<String, Capability> catalog = Map.of();

    public DeploymentClientGameTests(ServerPlayer player, ToolSource source) {
        this(player, source, ToolKind.DEPLOYMENT);
    }

    public DeploymentClientGameTests(ServerPlayer player, ToolSource source, ToolKind kind) {
        this.player = player;
        this.source = source;
        this.kind = kind;
        original = player.connection;
        var connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public Channel channel() { return DeploymentClientGameTests.this.channel; }
            @Override public boolean isConnected() { return channel().isActive(); }
            @Override public void send(Packet<?> packet) { capture(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener callback) { capture(packet); }
        };
        try {
            var append = NetworkHooks.class.getDeclaredMethod("appendConnectionData", Connection.class, Map.class, Map.class);
            append.setAccessible(true);
            append.invoke(null, connection, Map.of(), Map.of(CHANNEL, "2"));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        if (!DeploymentChannel.present(connection)) throw new AssertionError("Forge V2 channel unavailable");
        player.connection = new ServerGamePacketListenerImpl(player.server, connection, player) {
            @Override public void send(Packet<?> packet) { capture(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener callback) { capture(packet); }
        };
        if (source == ToolSource.MAIN_HAND || source == ToolSource.OFF_HAND)
            player.setItemInHand(source.hand(), new ItemStack(kind == ToolKind.DEPLOYMENT
                    ? FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get() : FPSMItemRegister.MAP_MANAGEMENT_TOOL.get()));
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN,
                UUID.randomUUID(), sequence, kind, source, null));
        session = DeploymentSessionService.authorizedSession(player);
        if (session == null) throw new AssertionError("OPEN denied for " + source);
    }

    public UUID session() { return session; }
    public Map<String, Capability> negotiate() {
        return negotiate(ModeModules.catalog().deploymentProviders().values().stream()
                .map(p -> new Capability(p.descriptor().mode(), DeploymentHandshake.fingerprint(p),
                        p.descriptor().unifiedAccess())).toList());
    }

    public Map<String, Capability> negotiate(List<Capability> offered) {
        catalog = DeploymentHandshake.decode(request("catalog", "catalog", UUID.randomUUID(),
                DeploymentHandshake.encode(offered)));
        return catalog;
    }

    public DeploymentView read(RoomId room) {
        var view = decode(request("select", "snapshot", UUID.randomUUID(),
                pack(1024, b -> MapAdminData.writeRoom(b, room))));
        if (!room.equals(view.room()) || !ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow()
                                .descriptor().fingerprint().equals(view.fingerprint()))
            throw new AssertionError("Wrong snapshot");
        return view;
    }

    public DeploymentCommands.Feet feet(RoomId room, String layer, String anchor) {
        var data = request("feet", "feet", UUID.randomUUID(), pack(2048, b -> {
            MapAdminData.writeRoom(b, room);
            b.writeUtf(layer, 128);
            b.writeUtf(anchor, 128);
        }));
        return unpack(data, 24, b -> new DeploymentCommands.Feet(b.readUUID(), b.readBlockPos()));
    }

    public DeploymentResult create(UUID op, DeploymentCreation data) {
        return write("create", op, DeploymentCommands.create(data));
    }

    public DeploymentResult save(UUID op, DeploymentDelta delta) {
        return write("save", op, DeploymentDeltaWire.encode(delta));
    }

    public DeploymentResult status(RoomId room, UUID op, String digest, boolean creation) {
        return write("status", op, DeploymentCommands.query(new DeploymentCommands.Status(room, digest, creation)));
    }

    public List<DeploymentProblem> problems(UUID op) {
        return DeploymentDeltaWire.problems(request("problems", "problems", op, new byte[0]));
    }

    private DeploymentResult write(String action, UUID op, byte[] body) {
        long seq = submit(action, op, body);
        return receipt(op, seq);
    }

    public DeploymentResult receipt(UUID op, long seq) {
        var data = receive(Set.of("queued", "result"), op, seq);
        var receipt = unpack(data, 2048, DeploymentReceipt::decode);
        if (!op.equals(receipt.operation()) || !session.equals(receipt.session()))
            throw new AssertionError("Receipt lost correlation");
        return receipt.result();
    }

    public byte[] request(String action, String response, UUID op, byte[] body) {
        return receive(Set.of(response), op, submit(action, op, body));
    }

    public long submit(String action, UUID op, byte[] body) {
        var seq = ++sequence;
        for (var frame : DeploymentFrame.split(session, op, seq, action, body)) {
            var wire = pack(DeploymentFrame.LIMIT, frame::encode);
            DeploymentGateway.receive(player, unpack(wire, DeploymentFrame.LIMIT,
                    b -> DeploymentFrame.decode(b, DeploymentFrame.MAX_UPLOAD)));
        }
        return seq;
    }

    public void flush() {
        DeploymentSessionService.tick(tick());
        drain();
    }

    public void drain() {
        DeploymentChannel.tick(tick());
    }

    private TickEvent.ServerTickEvent tick() {
        return new TickEvent.ServerTickEvent(TickEvent.Phase.END, () -> true, player.server);
    }

    private byte[] receive(Set<String> expected, UUID op, long seq) {
        var assembly = new DeploymentAssembly();
        for (int i = 0; i < 192; i++) {
            drain();
            for (var it = replies.iterator(); it.hasNext();) {
                var frame = it.next();
                if (!frame.session().equals(session) || !op.equals(frame.operation()) || seq != frame.sequence()) continue;
                it.remove();
                byte[] data = assembly.accept(frame, player.server.getTickCount(), DeploymentFrame.MAX_SNAPSHOT);
                if (data == null) continue;
                if (frame.action().equals("error"))
                    throw new IllegalStateException(unpack(data, 256, b -> b.readUtf(64)).toString());
                if (!expected.contains(frame.action())) throw new AssertionError("Unexpected reply " + frame.action());
                return data;
            }
        }
        throw new AssertionError("Missing " + expected + " reply for " + op + " #" + seq);
    }

    private void capture(Packet<?> packet) {
        if (!(packet instanceof ClientboundCustomPayloadPacket payload) || !CHANNEL.equals(payload.getIdentifier())) return;
        var data = payload.getData();
        try {
            if (data.readVarInt() != 1) throw new AssertionError("Unexpected response discriminator");
            replies.add(DeploymentFrame.decode(data, DeploymentFrame.MAX_SNAPSHOT));
        } finally {
            data.release();
        }
    }

    @Override public void close() {
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.CLOSE,
                session, ++sequence, kind, source, null));
        player.connection = original;
        channel.finishAndReleaseAll();
    }
}
