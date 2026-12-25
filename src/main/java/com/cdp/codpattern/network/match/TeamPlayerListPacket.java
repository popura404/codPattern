package com.cdp.codpattern.network.match;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class TeamPlayerListPacket extends RoomViewPacket {
    private final String roomKey;
    private final int rosterVersion;
    private final Map<String, List<PlayerInfo>> teamPlayers;

    public TeamPlayerListPacket(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        this.roomKey = roomKey;
        captureOrigin(roomKey);
        this.rosterVersion = rosterVersion;
        this.teamPlayers = teamPlayers;
    }

    public TeamPlayerListPacket(FriendlyByteBuf buf) {
        this.roomKey = buf.readUtf();
        this.rosterVersion = buf.readInt();
        this.teamPlayers = RosterCodec.read(buf);
        readFrame(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(roomKey);
        buf.writeInt(rosterVersion);
        RosterCodec.write(buf, teamPlayers);
        writeFrame(buf);
    }

    public static TeamPlayerListPacket decode(FriendlyByteBuf buf) {
        return new TeamPlayerListPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (acceptFrame("roster")) ClientPacketBridge.teamPlayerList(roomKey, rosterVersion, teamPlayers);
        });
        ctx.get().setPacketHandled(true);
    }
}
