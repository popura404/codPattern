package com.cdp.codpattern.adapter.forge.network;

import com.cdp.codpattern.app.match.deployment.DeploymentGateway;
import com.cdp.codpattern.network.map.DeploymentAssembly;
import com.cdp.codpattern.network.map.DeploymentFrame;
import com.cdp.codpattern.network.map.DeploymentPayload;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import io.netty.util.AttributeKey;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;

/** The V1 discriminator counter and channel are never used by this transport. */
@Mod.EventBusSubscriber(modid = "codpattern")
public final class DeploymentChannel {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("codpattern", "deployment_v2");
    private static final String VERSION = "2";
    private static final AttributeKey<AtomicInteger> IN_FLIGHT = AttributeKey.valueOf("codpattern:deployment_in_flight");
    private static final Map<MinecraftServer, Outbox<ServerPlayer>> QUEUES = new IdentityHashMap<>();
    private static SimpleChannel channel;

    private record Request(DeploymentFrame frame) {}
    private record Response(DeploymentFrame frame) {}

    private DeploymentChannel() {}

    public static void register() {
        // A different extension version does not prevent login on the strict V1 channel.
        // Sending and receiving both require exact channel versions on this connection.
        channel = NetworkRegistry.newSimpleChannel(ID, () -> VERSION, ignored -> true, ignored -> true);
        channel.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p, b) -> p.frame().encode(b))
                .decoder(b -> new Request(DeploymentFrame.decode(b, DeploymentFrame.MAX_UPLOAD)))
                .consumerNetworkThread((packet, context) -> {
                    var ctx = context.get();
                    enqueue(ctx, () -> {
                        var player = ctx.getSender();
                        if (player != null && player.connection != null && player.connection.connection == ctx.getNetworkManager())
                            DeploymentGateway.receive(player, packet.frame());
                    });
                }).add();
        channel.messageBuilder(Response.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p, b) -> p.frame().encode(b))
                .decoder(b -> new Response(DeploymentFrame.decode(b, DeploymentFrame.MAX_SNAPSHOT)))
                .consumerNetworkThread((packet, context) -> {
                    var ctx = context.get();
                    enqueue(ctx, () -> {
                        if (FMLEnvironment.dist == Dist.CLIENT) ClientDelivery.accept(ctx.getNetworkManager(), packet.frame());
                    });
                }).add();
    }

    private static final class ClientDelivery {
        static void accept(Connection connection, DeploymentFrame frame) {
            com.cdp.codpattern.client.gui.map.shared.DeploymentLink.receive(connection, frame);
        }
    }

    public static boolean present(Connection connection) {
        if (channel == null || connection == null || connection.channel() == null || !connection.channel().isActive())
            return false;
        var remote = NetworkHooks.getConnectionData(connection);
        return remote != null && VERSION.equals(remote.getChannels().get(ID)) && channel.isRemotePresent(connection);
    }

    /** Bound queued work on the network thread before allocating tasks on a stalled game thread. */
    private static void enqueue(NetworkEvent.Context ctx, Runnable work) {
        ctx.setPacketHandled(true);
        var connection = ctx.getNetworkManager();
        if (!present(connection)) return;
        var attr = connection.channel().attr(IN_FLIGHT);
        if (attr.get() == null) attr.setIfAbsent(new AtomicInteger());
        var pending = attr.get();
        if (pending.incrementAndGet() > 192) {
            pending.decrementAndGet();
            return;
        }
        ctx.enqueueWork(() -> {
            if (present(connection)) work.run();
        }).whenComplete((ignored, error) -> pending.decrementAndGet());
    }

    public static boolean send(Connection connection, DeploymentFrame frame) {
        if (!present(connection) || frame.total() > DeploymentFrame.MAX_UPLOAD) return false;
        channel.sendTo(new Request(frame), connection, NetworkDirection.PLAY_TO_SERVER);
        return true;
    }

    public static boolean reply(ServerPlayer player, DeploymentFrame frame) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Deployment reply off server thread");
        if (player.connection == null || !present(player.connection.connection)) return false;
        var queue = QUEUES.computeIfAbsent(player.server, ignored -> new Outbox<>());
        int tick = player.server.getTickCount();
        if (queue.offer(player, frame, tick)) return true;
        // A refused multi-page transfer can still report backpressure in one small frame.
        if (frame.offset() == 0 && frame.total() > frame.size()) {
            var error = DeploymentPayload.pack(256, b -> b.writeUtf("rate_limited", 64));
            queue.offer(player, DeploymentFrame.split(frame.session(), frame.operation(), frame.sequence(),
                    "error", error).get(0), tick);
        }
        return false;
    }

    public static void cancel(ServerPlayer player) {
        var queue = QUEUES.get(player.server);
        if (queue != null) queue.cancel(player);
    }

    public static void cancelSelection(ServerPlayer player) {
        var queue = QUEUES.get(player.server);
        if (queue != null) queue.cancelSelection(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || QUEUES.isEmpty()) return;
        var server = event.getServer();
        var queue = QUEUES.get(server);
        if (queue == null) return;
        queue.drain(server.getTickCount(), (player, frame) -> {
            if (player.isRemoved() || !player.isAlive() || player.connection == null
                    || !present(player.connection.connection) || !DeploymentGateway.mayDeliver(player, frame)) return false;
            // Failed authorization has no session and may receive only the bounded reason code.
            if (!ToolAccessHelper.hasAdminAccess(player)
                    && !("error".equals(frame.action()) && frame.total() <= 256)) return false;
            channel.sendTo(new Response(frame), player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
            return true;
        });
        if (queue.empty()) QUEUES.remove(server);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent event) { QUEUES.remove(event.getServer()); }

    /** Server-thread FIFO per connection. Rotate after four frames, even across tick boundaries. */
    static final class Outbox<P> {
        private static final int MAX_PAGES = 8 * 192;
        private record Page(DeploymentFrame frame, int tick) {}
        private final LinkedHashMap<P, ArrayDeque<Page>> pending = new LinkedHashMap<>();
        private int pages;

        boolean empty() { return pending.isEmpty(); }

        boolean offer(P owner, DeploymentFrame frame, int tick) {
            var stream = pending.get(owner);
            // A producer enqueues each split list synchronously. Admit a complete stream or none.
            if (frame.offset() == 0) {
                int count = frame.size() == 0 ? 1 : (frame.total() + frame.size() - 1) / frame.size();
                if (pages + count > MAX_PAGES || (stream == null ? 0 : stream.size()) + count > 192) return false;
                if (stream == null) {
                    stream = new ArrayDeque<>();
                    pending.put(owner, stream);
                }
            } else {
                if (stream == null || stream.isEmpty()) return false;
                var previous = stream.getLast().frame();
                if (frame.offset() != previous.offset() + previous.size() || frame.sequence() != previous.sequence()
                        || !frame.operation().equals(previous.operation()) || !frame.session().equals(previous.session())
                        || !frame.action().equals(previous.action()) || !frame.digest().equals(previous.digest())
                        || frame.total() != previous.total() || pages >= MAX_PAGES || stream.size() >= 192) return false;
            }
            stream.addLast(new Page(frame, tick));
            pages++;
            return true;
        }

        void cancel(P owner) {
            var stream = pending.remove(owner);
            if (stream != null) pages -= stream.size();
        }

        void cancelSelection(P owner) {
            var stream = pending.get(owner);
            if (stream == null) return;
            int before = stream.size();
            stream.removeIf(p -> "snapshot".equals(p.frame().action()) || "summary".equals(p.frame().action()));
            pages -= before - stream.size();
            if (stream.isEmpty()) pending.remove(owner);
        }

        void drain(int tick, BiPredicate<P, DeploymentFrame> send) {
            int budget = 16;
            for (int owners = pending.size(); owners > 0 && budget > 0 && !pending.isEmpty(); owners--) {
                var owner = pending.keySet().iterator().next();
                var stream = pending.remove(owner);
                pages -= stream.size();
                for (int i = 0; i < 4 && budget > 0 && !stream.isEmpty(); i++) {
                    var page = stream.removeFirst();
                    if (tick - page.tick() >= DeploymentAssembly.TIMEOUT || !send.test(owner, page.frame())) {
                        stream.clear();
                        break;
                    }
                    budget--;
                }
                if (!stream.isEmpty()) {
                    pending.put(owner, stream);
                    pages += stream.size();
                }
            }
        }
    }
}
