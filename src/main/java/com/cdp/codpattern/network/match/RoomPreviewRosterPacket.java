package com.cdp.codpattern.network.match;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class RoomPreviewRosterPacket {
    private final String roomKey;
    private final int rosterVersion;
    private final Map<String, List<PlayerInfo>> teamPlayers;

    public RoomPreviewRosterPacket(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        this.roomKey = roomKey == null ? "" : roomKey;
        this.rosterVersion = rosterVersion;
        this.teamPlayers = teamPlayers == null ? Map.of() : teamPlayers;
    }

    public RoomPreviewRosterPacket(FriendlyByteBuf buf) {
        this.roomKey = buf.readUtf();
        this.rosterVersion = buf.readInt();
        this.teamPlayers = RosterCodec.read(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(roomKey);
        buf.writeInt(rosterVersion);
        RosterCodec.write(buf, teamPlayers);
    }

    public static RoomPreviewRosterPacket decode(FriendlyByteBuf buf) {
        return new RoomPreviewRosterPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> ClientPacketBridge.roomPreviewRoster(roomKey, rosterVersion, teamPlayers));
        ctx.get().setPacketHandled(true);
    }
}
