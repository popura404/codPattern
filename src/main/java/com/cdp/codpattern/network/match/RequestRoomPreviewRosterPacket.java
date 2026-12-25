package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.port.ModeRosterPort;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkEvent;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@Mod.EventBusSubscriber(modid = "codpattern")
public class RequestRoomPreviewRosterPacket {
    private static final Map<MinecraftServer, PreviewRequests> REQUESTS = new IdentityHashMap<>();
    private final String roomKey;

    public RequestRoomPreviewRosterPacket(String roomKey) {
        this.roomKey = roomKey == null ? "" : roomKey;
    }

    public RequestRoomPreviewRosterPacket(FriendlyByteBuf buf) {
        this.roomKey = buf.readUtf();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(roomKey);
    }

    public static RequestRoomPreviewRosterPacket decode(FriendlyByteBuf buf) {
        return new RequestRoomPreviewRosterPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null || roomKey.isBlank()) {
                return;
            }
            RoomId roomId;
            try {
                roomId = RoomId.decode(roomKey);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            FpsMatchGatewayProvider.gateway()
                    .findRoomRosterPort(roomId)
                    .filter(port -> firstRequest(player, roomId, port))
                    .ifPresent(port -> port.requestRosterPreview(player));
        });
        ctx.get().setPacketHandled(true);
    }

    private static boolean firstRequest(ServerPlayer player, RoomId requested, ModeRosterPort port) {
        var room = RoomId.of(GameModeRegistry.canonicalize(requested.gameType()), requested.mapName());
        var generation = RoomTerminationService.get(player.server).existingGeneration(room).orElse(null);
        return REQUESTS.computeIfAbsent(player.server, ignored -> new PreviewRequests())
                .first(player.server.getTickCount(), player.getUUID(), player.getId(), room, generation, port);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        REQUESTS.remove(event.getServer());
    }

    /** Server thread only. Live resync uses a different packet and never shares this gate. */
    static final class PreviewRequests {
        private record Request(UUID player, int entityId, RoomId room, UUID generation) {}
        private final Map<Request, WeakReference<ModeRosterPort>> seen = new HashMap<>();
        private int tick;

        boolean first(int now, UUID player, int entityId, RoomId room, UUID generation, ModeRosterPort port) {
            if (now != tick) {
                seen.clear();
                tick = now;
            }
            var key = new Request(player, entityId, room, generation);
            var previous = seen.get(key);
            if (previous != null && previous.get() == port) return false;
            seen.put(key, new WeakReference<>(port));
            return true;
        }
    }
}
