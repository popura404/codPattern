package com.cdp.codpattern.network.match;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Common roster payload. Only the live packet appends a room view frame. */
final class RosterCodec {
    private RosterCodec() {}

    static Map<String, List<PlayerInfo>> read(FriendlyByteBuf buf) {
        int teamCount = buf.readInt();
        Map<String, List<PlayerInfo>> teams = new HashMap<>();
        for (int i = 0; i < teamCount; i++) {
            String teamName = buf.readUtf();
            int playerCount = buf.readInt();
            List<PlayerInfo> players = new ArrayList<>();
            for (int j = 0; j < playerCount; j++) {
                players.add(PlayerInfo.read(buf));
            }
            teams.put(teamName, players);
        }
        return teams;
    }

    static void write(FriendlyByteBuf buf, Map<String, List<PlayerInfo>> teams) {
        buf.writeInt(teams.size());
        for (var entry : teams.entrySet()) {
            buf.writeUtf(entry.getKey());
            buf.writeInt(entry.getValue().size());
            for (PlayerInfo player : entry.getValue()) {
                player.write(buf);
            }
        }
    }
}
