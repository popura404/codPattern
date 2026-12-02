package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class VoteResponsePacket {
    private final RoomViewContext view;
    private final long voteId;
    private final boolean accepted;

    public VoteResponsePacket(long voteId, boolean accepted) {
        this(voteId, accepted, ClientRoomViews.current());
    }

    public VoteResponsePacket(long voteId, boolean accepted, RoomViewContext view) {
        this.view = view;
        this.voteId = voteId;
        this.accepted = accepted;
    }

    public VoteResponsePacket(FriendlyByteBuf buf) {
        this.view = buf.readNullable(RoomViewContext::read);
        this.voteId = buf.readLong();
        this.accepted = buf.readBoolean();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(view, (b, value) -> value.write(b));
        buf.writeLong(voteId);
        buf.writeBoolean(accepted);
    }

    public static VoteResponsePacket decode(FriendlyByteBuf buf) {
        return new VoteResponsePacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player != null && ServerRoomViews.accepts(player, view)) {
                ModeRoomInteractionService.submitVoteResponse(player, voteId, accepted);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
