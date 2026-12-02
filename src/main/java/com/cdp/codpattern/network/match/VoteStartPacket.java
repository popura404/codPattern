package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class VoteStartPacket {
    private final RoomViewContext view;
    public VoteStartPacket() {
        this(ClientRoomViews.current());
    }

    public VoteStartPacket(RoomViewContext view) {
        this.view = view;
    }

    public VoteStartPacket(FriendlyByteBuf buf) {
        this.view = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(view, (b, value) -> value.write(b));
    }

    public static VoteStartPacket decode(FriendlyByteBuf buf) {
        return new VoteStartPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player != null && ServerRoomViews.accepts(player, view)) {
                ModeRoomInteractionService.initiateStartVote(player);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
