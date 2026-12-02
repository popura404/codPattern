package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

/** Authoritative room changes outside the request/ack path, such as reconnect and a retained lobby rematch. */
public record RoomViewChangePacket(RoomViewContext previous, RoomViewContext next, long sequence) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(previous, (b, value) -> value.write(b));
        buf.writeNullable(next, (b, value) -> value.write(b));
        buf.writeVarLong(sequence);
    }

    public static RoomViewChangePacket decode(FriendlyByteBuf buf) {
        return new RoomViewChangePacket(buf.readNullable(RoomViewContext::read),
                buf.readNullable(RoomViewContext::read), buf.readVarLong());
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (ClientRoomViews.change(previous, next, sequence)) ClientPacketBridge.roomViewChanged(previous, next);
        });
        ctx.get().setPacketHandled(true);
    }
}
