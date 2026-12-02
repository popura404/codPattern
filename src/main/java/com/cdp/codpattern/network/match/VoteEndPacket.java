package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class VoteEndPacket {
    private final RoomViewContext view;
    public VoteEndPacket() {
        this(ClientRoomViews.current());
    }

    public VoteEndPacket(RoomViewContext view) {
        this.view = view;
    }

    public VoteEndPacket(FriendlyByteBuf buf) {
        this.view = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(view, (b, value) -> value.write(b));
    }

    public static VoteEndPacket decode(FriendlyByteBuf buf) {
        return new VoteEndPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player != null && ServerRoomViews.accepts(player, view)) {
                ModeRoomInteractionService.initiateEndVote(player);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
