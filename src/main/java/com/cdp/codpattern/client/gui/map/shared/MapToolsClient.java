package com.cdp.codpattern.client.gui.map.shared;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.deployment.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentScreen;
import com.cdp.codpattern.client.gui.screen.MapManagementScreen;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

import static com.cdp.codpattern.network.map.MapToolRequest.Action.*;

@Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT)
public final class MapToolsClient {
    private record Context(LocalPlayer owner, ClientLevel level, Connection connection, MapToolRequest request, long until) {
        boolean valid() {
            var mc = Minecraft.getInstance();
            if (mc.level != level || mc.player != owner || !owner.isAlive() || !connection.isConnected()
                    || owner.connection.getConnection() != connection) return false;
            if (request.source() == ToolSource.KEY) return true;
            return owner.getItemInHand(request.source().hand()).is(request.kind() == ToolKind.MANAGEMENT
                    ? FPSMItemRegister.MAP_MANAGEMENT_TOOL.get() : FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get());
        }
    }

    private static Context context;
    private static ToolGrant grant;
    private static long sequence;
    private static Read pending;
    private static Write writing;
    private record Write(UUID id, Runnable send, Consumer<DeploymentResult> callback, long until, boolean retried) {}
    private static final class Read {
        final RoomId room;
        final long id;
        final long until = System.nanoTime() + 15_000_000_000L;
        final ArrayList<DeploymentSnapshot.Point> points = new ArrayList<>();
        DeploymentPage.Header header;
        int total;

        Read(RoomId room, long id) { this.room = room; this.id = id; }
    }

    private MapToolsClient() {}

    public static void request(ToolKind kind, ToolSource source) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.getOverlay() != null
                || mc.getConnection() == null || context != null) return;
        var request = new MapToolRequest(OPEN, UUID.randomUUID(), ++sequence, kind, source, null);
        context = new Context(mc.player, mc.level, mc.getConnection().getConnection(), request,
                System.nanoTime() + 10_000_000_000L);
        ModNetworkChannel.sendToServer(request);
    }

    public static UUID world() { return grant == null ? null : grant.world(); }

    public static boolean active(ToolGrant expected) {
        return grant != null && grant.equals(expected) && context != null && context.valid();
    }

    public static long read(ToolGrant expected, RoomId room) {
        if (!active(expected)) return -1;
        pending = new Read(room, ++sequence);
        ModNetworkChannel.sendToServer(new MapToolRequest(READ, grant.session(), sequence, grant.kind(), grant.source(), room));
        return sequence;
    }

    public static boolean create(ToolGrant expected, DeploymentCreation data, Consumer<DeploymentResult> done) {
        if (!active(expected) || writing != null || !data.validate().isEmpty()) return false;
        var id = UUID.randomUUID();
        var packet = new CreateDeployment(expected.session(), id, ++sequence,
                new DeploymentCreation(data.mode(), data.name().trim(), data.first(), data.second(), data.minY(), data.maxY()));
        return send(id, () -> ModNetworkChannel.sendToServer(packet), done);
    }

    public static boolean save(ToolGrant expected, DeploymentChangeSet data, Consumer<DeploymentResult> done) {
        if (!active(expected) || writing != null) return false;
        var id = UUID.randomUUID();
        try {
            var fragments = DeploymentUpload.split(expected.session(), id, ++sequence, data);
            return send(id, () -> fragments.forEach(ModNetworkChannel::sendToServer), done);
        } catch (IndexOutOfBoundsException | IllegalArgumentException limit) {
            done.accept(DeploymentResult.fail("too_large"));
            return true;
        }
    }

    private static boolean send(UUID id, Runnable sender, Consumer<DeploymentResult> done) {
        writing = new Write(id, sender, done, System.nanoTime() + 10_000_000_000L, false);
        try {
            sender.run();
            return true;
        } catch (RuntimeException error) {
            writing = null;
            return false;
        }
    }

    public static void receipt(Connection connection, DeploymentReceipt receipt) {
        if (writing == null || !active(grant) || connection != context.connection()
                || !receipt.session().equals(grant.session()) || !receipt.operation().equals(writing.id())) return;
        var finished = writing;
        writing = null;
        finished.callback().accept(receipt.result());
    }

    public static void close(ToolGrant expected) {
        if (grant == null || !grant.equals(expected)) return;
        var connection = context.connection();
        context = null;
        grant = null;
        pending = null;
        writing = null;
        var listener = Minecraft.getInstance().getConnection();
        if (listener != null && listener.getConnection() == connection && connection.isConnected())
            ModNetworkChannel.sendToServer(new MapToolRequest(CLOSE, expected.session(), ++sequence,
                    expected.kind(), expected.source(), null));
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || context == null) return;
        var mc = Minecraft.getInstance();
        if (grant == null) {
            if (mc.screen != null || !context.valid() || context.until() < System.nanoTime()) context = null;
        } else if (!context.valid() || !(mc.screen instanceof MapManagementScreen || mc.screen instanceof DeploymentScreen)) {
            close(grant);
        } else if (writing != null && writing.until() < System.nanoTime()) {
            var previous = writing;
            writing = new Write(previous.id(), previous.send(), previous.callback(), System.nanoTime() + 10_000_000_000L, true);
            if (!previous.retried()) {
                try {
                    previous.send().run();
                    return;
                } catch (RuntimeException ignored) {
                    // Do not claim failure if the server may have accepted the first request.
                }
            }
            writing = null;
            previous.callback().accept(DeploymentResult.fail("unknown_result"));
        } else if (pending != null && pending.until < System.nanoTime()) {
            finish(null, "error");
        }
    }

    public static void reply(Connection connection, MapToolReply response) {
        if (context == null || connection != context.connection()) return;
        var mc = Minecraft.getInstance();
        if (grant == null) {
            var request = context.request();
            if (!request.token().equals(response.token()) || response.sequence() != request.sequence()) return;
            if (!context.valid() || mc.screen != null || context.until() < System.nanoTime()) { context = null; return; }
            var received = response.grant();
            if (received == null || received.kind() != request.kind() || received.source() != request.source()
                    || !received.dimension().equals(mc.level.dimension().location().toString())) {
                context = null;
                mc.player.displayClientMessage(Component.translatable("screen.codpattern.deploy." + response.error()), true);
                return;
            }
            grant = received;
            mc.setScreen(received.kind() == ToolKind.MANAGEMENT
                    ? new MapManagementScreen(received) : new DeploymentScreen(received));
        } else if (grant.session().equals(response.token())) {
            if (response.sequence() == 0 || response.error().equals("expired")) {
                close(grant);
                if (mc.screen instanceof MapManagementScreen || mc.screen instanceof DeploymentScreen) mc.setScreen(null);
                if (mc.player != null) mc.player.displayClientMessage(Component.translatable("screen.codpattern.deploy.expired"), true);
            } else if (pending != null && pending.id == response.sequence()) finish(null, response.error());
        }
    }

    public static void page(Connection connection, DeploymentPage page) {
        var read = pending;
        if (read == null || !active(grant) || context.connection() != connection || !grant.session().equals(page.session())
                || page.sequence() != read.id || !page.room().equals(read.room)) return;
        if (read.points.size() != page.offset() || (read.header != null && read.total != page.total())) {
            finish(null, "stale");
            return;
        }
        if (page.header() != null) {
            read.header = page.header();
            read.total = page.total();
        }
        read.points.addAll(page.points());
        if (read.points.size() < read.total) return;
        var h = read.header;
        finish(new DeploymentSnapshot(read.room, h.revision(), h.dimension(), h.first(), h.second(),
                h.teams(), read.points, h.blocked(), h.endConfigured()), "");
    }

    private static void finish(DeploymentSnapshot snapshot, String error) {
        var read = pending;
        pending = null;
        if (Minecraft.getInstance().screen instanceof DeploymentScreen host && active(host.grant()))
            host.snapshot(read.id, read.room, snapshot, error);
    }
}
