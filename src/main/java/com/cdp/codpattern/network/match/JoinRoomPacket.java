package com.cdp.codpattern.network.match;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class JoinRoomPacket {
    private final String roomKey;
    private final String teamName;
    private final UUID requestId;
    private static final AtomicLong REQUEST_SEQUENCE = new AtomicLong();
    private final long sequence;
    private final RoomViewContext previous;

    public JoinRoomPacket(String roomKey, String teamName) {
        this(roomKey, teamName, ClientRoomViews.beginJoin(roomKey));
    }

    public JoinRoomPacket(String roomKey, String teamName, UUID requestId) {
        this.roomKey = roomKey;
        this.teamName = teamName;
        this.requestId = requestId;
        this.sequence = REQUEST_SEQUENCE.incrementAndGet();
        this.previous = ClientRoomViews.current();
    }

    public JoinRoomPacket(FriendlyByteBuf buf) {
        this.roomKey = buf.readUtf();
        this.teamName = buf.readBoolean() ? buf.readUtf() : null;
        this.requestId = buf.readUUID();
        this.sequence = buf.readVarLong();
        this.previous = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(roomKey);
        buf.writeBoolean(teamName != null);
        if (teamName != null) {
            buf.writeUtf(teamName);
        }
        buf.writeUUID(requestId);
        buf.writeVarLong(sequence);
        buf.writeNullable(previous, (b, value) -> value.write(b));
    }

    public static JoinRoomPacket decode(FriendlyByteBuf buf) {
        return new JoinRoomPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) {
                return;
            }
            if (!ServerRoomViews.acceptsJoin(player, previous, sequence)) {
                ModNetworkChannel.sendToPlayer(new JoinRoomResultPacket(false, roomKey, "STALE",
                        net.minecraft.network.chat.Component.translatable("message.codpattern.room.stale_action").getString(),
                        requestId, null), player);
                return;
            }
            ServerRoomViews.request(player, () -> {
                var result = ModeRoomInteractionService.joinRoom(player, roomKey, teamName);
                var view = ServerRoomViews.refresh(player);
                boolean admitted = result.success() && view != null && view.room().encode().equals(result.roomKey());
                CodTdmRoomManager.getInstance().markRoomListDirty();
                ModNetworkChannel.sendToPlayer(new JoinRoomResultPacket(admitted, roomKey, result.code(),
                        result.message(), requestId, admitted ? view : null), player);
                return admitted;
            });
        });
        ctx.get().setPacketHandled(true);
    }

}
