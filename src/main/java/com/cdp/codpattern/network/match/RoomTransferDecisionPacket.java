package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.service.RoomTransferService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record RoomTransferDecisionPacket(UUID requestId, boolean commit) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(requestId);
        buf.writeBoolean(commit);
    }

    public static RoomTransferDecisionPacket decode(FriendlyByteBuf buf) {
        return new RoomTransferDecisionPacket(buf.readUUID(), buf.readBoolean());
    }

    public void handle(Supplier<NetworkEvent.Context> context) {
        var player = context.get().getSender();
        if (player != null) RoomTransferService.get(player.server).decide(player, requestId, commit);
        context.get().setPacketHandled(true);
    }
}
