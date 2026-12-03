package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.network.ModeRoomClientPackets;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record RoomTransferReadyPacket(UUID requestId, RoomViewContext source, String target, boolean serverInitiated) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(requestId);
        source.write(buf);
        buf.writeUtf(target);
        buf.writeBoolean(serverInitiated);
    }

    public static RoomTransferReadyPacket decode(FriendlyByteBuf buf) {
        return new RoomTransferReadyPacket(buf.readUUID(), RoomViewContext.read(buf), buf.readUtf(), buf.readBoolean());
    }

    public void handle(Supplier<NetworkEvent.Context> context) {
        ModeRoomClientPackets.transferReady(requestId, source, target, serverInitiated);
        context.get().setPacketHandled(true);
    }
}
