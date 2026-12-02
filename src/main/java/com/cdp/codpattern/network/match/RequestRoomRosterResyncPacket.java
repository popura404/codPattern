package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class RequestRoomRosterResyncPacket {
    private final RoomViewContext view;
    public RequestRoomRosterResyncPacket() {
        this(ClientRoomViews.current());
    }

    public RequestRoomRosterResyncPacket(RoomViewContext view) {
        this.view = view;
    }

    public RequestRoomRosterResyncPacket(FriendlyByteBuf buf) {
        this.view = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(view, (b, value) -> value.write(b));
    }

    public static RequestRoomRosterResyncPacket decode(FriendlyByteBuf buf) {
        return new RequestRoomRosterResyncPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player != null && ServerRoomViews.accepts(player, view)) {
                FpsMatchGatewayProvider.gateway()
                        .findPlayerRosterPort(player)
                        .ifPresent(port -> port.requestRosterResync(player));
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
