package com.cdp.codpattern.client.gui.map.shared;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.deployment.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentScreen;
import com.cdp.codpattern.client.gui.map.deploy.LegacyDeployment;
import com.cdp.codpattern.client.gui.screen.MapManagementScreen;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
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
    private record Context(LocalPlayer owner, ClientLevel level, Connection connection, MapToolRequest request,
                           long until, LegacyDeployment legacy) {
        boolean valid() {
            var mc = Minecraft.getInstance();
            if (mc.level != level || mc.player != owner || !owner.isAlive() || !connection.isConnected()
                    || owner.connection.getConnection() != connection) return false;
            return bound != null ? owner.getItemInHand(request.source().hand()) == bound
                    : request.source().matches(owner, request.kind());
        }
    }

    private static Context context;
    private static net.minecraft.world.item.ItemStack bound;
    static long next() { return ++sequence; }

    /** Client hook for an addon item. The server resolves the binding and checks the actual held stack. */
    public static boolean requestBound(net.minecraft.resources.ResourceLocation binding, net.minecraft.world.InteractionHand hand) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.getOverlay() != null
                || mc.getConnection() == null || context != null || hand == null || binding == null) return false;
        var connection = mc.getConnection().getConnection();
        if (!com.cdp.codpattern.adapter.forge.network.DeploymentChannel.present(connection)) return false;
        var request = new MapToolRequest(OPEN, UUID.randomUUID(), next(), ToolKind.DEPLOYMENT, ToolSource.of(hand), null);
        bound = mc.player.getItemInHand(hand);
        context = new Context(mc.player, mc.level, connection, request, System.nanoTime() + 10_000_000_000L, null);
        DeploymentLink.open(connection, request, binding, hand);
        return true;
    }
    private static ToolGrant grant;
    private static long sequence;
    private static long binding;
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
        request(kind, source, null);
    }

    public static void legacy(ToolSource source, BlockPos clicked) {
        request(ToolKind.DEPLOYMENT, source, clicked);
    }

    private static void request(ToolKind kind, ToolSource source, BlockPos clicked) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.getOverlay() != null
                || mc.getConnection() == null || context != null || !source.matches(mc.player, kind)) return;
        bound = null;
        var request = new MapToolRequest(OPEN, UUID.randomUUID(), ++sequence, kind, source, null);
        context = new Context(mc.player, mc.level, mc.getConnection().getConnection(), request,
                System.nanoTime() + 10_000_000_000L, LegacyDeployment.capture(mc.player, source, clicked));
        ModNetworkChannel.sendToServer(request);
    }

    public static UUID world() { return grant == null ? null : grant.world(); }

    public static boolean active(ToolGrant expected) {
        return grant != null && grant.equals(expected) && context != null && context.valid();
    }

    public static void bind(ToolGrant expected, DeploymentSnapshot snapshot, String team, SpawnPointKind kind) {
        if (!active(expected) || expected.source() != ToolSource.LEGACY_SPAWN || writing != null) return;
        binding = ++sequence;
        ModNetworkChannel.sendToServer(new LegacyToolBinding(expected.session(), binding, snapshot.room(),
                snapshot.revision(), team, kind));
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
        if (DeploymentSchema.find(data.mode()).isEmpty()) {
            if (!DeploymentLink.allows(data.mode(),
                    com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access.CREATE)) return false;
            return extended(expected, id, "create", DeploymentCommands.create(data), done);
        }
        var packet = new CreateDeployment(expected.session(), id, ++sequence,
                new DeploymentCreation(data.mode(), data.name().trim(), data.first(), data.second(), data.minY(), data.maxY()));
        return send(id, () -> ModNetworkChannel.sendToServer(packet), done);
    }

    public static boolean extended(ToolGrant expected, UUID id, String action, byte[] data, Consumer<DeploymentResult> done) {
        if (!active(expected) || writing != null) return false;
        long seq = ++sequence;
        var connection = context.connection();
        return send(id, () -> DeploymentLink.submit(connection, expected, id, seq, action, data,
                result -> receipt(connection, new DeploymentReceipt(expected.session(), id, result))), done);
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
        DeploymentLink.clear();
        bound = null;
        context = null;
        grant = null;
        pending = null;
        binding = 0;
        writing = null;
        release(connection, expected);
    }

    private static void release(Connection connection, ToolGrant expected) {
        var listener = Minecraft.getInstance().getConnection();
        if (listener != null && listener.getConnection() == connection && connection.isConnected())
            ModNetworkChannel.sendToServer(new MapToolRequest(CLOSE, expected.session(), ++sequence,
                    expected.kind(), expected.source(), null));
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || context == null) return;
        DeploymentLink.tick();
        if (context == null) return;
        var mc = Minecraft.getInstance();
        if (grant == null) {
            if (mc.screen != null || !context.valid() || context.until() < System.nanoTime()) {
                context = null;
                bound = null;
                DeploymentLink.clear();
            }
        } else if (!(mc.screen instanceof MapManagementScreen || mc.screen instanceof DeploymentScreen)) {
            close(grant);
        } else if (!context.valid()) {
            expireInvalid(grant);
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

    /** Screen.tick can run before the global END handler. Never close a replacement grant. */
    public static boolean expireInvalid(ToolGrant expected) {
        if (grant == null || !grant.equals(expected) || context == null || context.valid()) return false;
        var mc = Minecraft.getInstance();
        String reason = context.level() != mc.level ? "expired_dimension"
                : context.owner() != mc.player || !context.owner().isAlive() ? "expired_death" : "expired_item";
        expire(mc, reason);
        return true;
    }

    private static void expire(Minecraft mc, String error) {
        var screen = mc.screen;
        var previous = context;
        close(grant);
        if (screen instanceof MapManagementScreen || screen instanceof DeploymentScreen) mc.setScreen(null);
        if (mc.player == null || mc.player != previous.owner() || !previous.connection().isConnected()) return;
        // Only select a local translation key. Unknown codes from another build use the V1 fallback.
        String code = java.util.Arrays.stream(DeploymentDiagnostics.Reason.values())
                .map(DeploymentDiagnostics.Reason::key).filter(error::equals).findFirst().orElse("expired");
        var reason = Component.translatable("screen.codpattern.deploy." + code);
        mc.player.displayClientMessage(screen instanceof DeploymentScreen editor
                ? editor.expiryNotice(reason) : reason, true);
    }

    public static void reply(Connection connection, MapToolReply response) {
        // A reply may outlive the opening request when a menu opens or the held item changes.
        // Release only that unclaimed session, never a newer grant or a duplicate of the current one.
        var offered = response.grant();
        if (offered != null) {
            if (grant != null && grant.session().equals(offered.session())) return;
            if (context == null || connection != context.connection() || grant != null
                    || !context.request().token().equals(response.token())
                    || context.request().sequence() != response.sequence()) {
                release(connection, offered);
                return;
            }
        }
        if (context == null || connection != context.connection()) return;
        var mc = Minecraft.getInstance();
        if (grant == null) {
            var request = context.request();
            if (!request.token().equals(response.token()) || response.sequence() != request.sequence()) return;
            if (!context.valid() || mc.screen != null || context.until() < System.nanoTime()) {
                bound = null;
                context = null;
                if (offered != null) release(connection, offered);
                return;
            }
            if (offered == null || offered.kind() != request.kind() || offered.source() != request.source()
                    || !offered.dimension().equals(mc.level.dimension().location().toString())) {
                bound = null;
                context = null;
                if (offered != null) release(connection, offered);
                String error = response.error().isBlank() ? "expired" : response.error();
                mc.player.displayClientMessage(Component.translatable("screen.codpattern.deploy." + error), true);
                return;
            }
            grant = offered;
            DeploymentLink.start(connection, offered);
            mc.setScreen(offered.kind() == ToolKind.MANAGEMENT
                    ? new MapManagementScreen(offered) : new DeploymentScreen(offered, context.legacy()));
        } else if (grant.session().equals(response.token())) {
            if (response.sequence() == 0 || response.error().equals("expired")) {
                expire(mc, response.error());
            } else if (binding == response.sequence() && mc.screen instanceof DeploymentScreen host) {
                binding = 0;
                host.bindingResult(response.error());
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
