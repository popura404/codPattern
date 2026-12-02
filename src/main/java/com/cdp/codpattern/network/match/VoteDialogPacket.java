package com.cdp.codpattern.network.match;

import com.cdp.codpattern.network.handler.ClientPacketBridge;
import com.cdp.codpattern.app.match.model.RoomViewFrame;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class VoteDialogPacket extends RoomViewPacket {
    private final String roomName;
    private final long voteId;
    private final String voteType;
    private final String initiatorName;
    private final int requiredVotes;
    private final int totalVoters;

    public VoteDialogPacket(String roomName, long voteId, String voteType, String initiatorName, int requiredVotes,
            int totalVoters) {
        this.roomName = roomName;
        captureOrigin(roomName);
        this.voteId = voteId;
        this.voteType = voteType;
        this.initiatorName = initiatorName;
        this.requiredVotes = requiredVotes;
        this.totalVoters = totalVoters;
    }

    public VoteDialogPacket(FriendlyByteBuf buf) {
        this.roomName = buf.readUtf();
        this.voteId = buf.readLong();
        this.voteType = buf.readUtf();
        this.initiatorName = buf.readUtf();
        this.requiredVotes = buf.readInt();
        this.totalVoters = buf.readInt();
        readFrame(buf);
    }

    @Override
    protected RoomViewFrame stamp(ServerPlayer player, ServerRoomViews.Source origin) {
        return ServerRoomViews.voteFrame(player, origin, voteId);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(roomName);
        buf.writeLong(voteId);
        buf.writeUtf(voteType);
        buf.writeUtf(initiatorName);
        buf.writeInt(requiredVotes);
        buf.writeInt(totalVoters);
        writeFrame(buf);
    }

    public static VoteDialogPacket decode(FriendlyByteBuf buf) {
        return new VoteDialogPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (acceptFrame("presentation")) ClientPacketBridge.voteDialog(
                roomName,
                voteId,
                voteType,
                initiatorName,
                requiredVotes,
                totalVoters);
        });
        ctx.get().setPacketHandled(true);
    }
}
