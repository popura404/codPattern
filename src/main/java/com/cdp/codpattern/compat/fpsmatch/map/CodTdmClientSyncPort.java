package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;

interface CodTdmClientSyncPort {
    boolean hasMembers();

    String roomKey();

    Map<String, List<PlayerInfo>> getTeamPlayers(boolean includeOffline);

    List<ServerPlayer> getJoinedPlayers();

    List<ServerPlayer> getSpectatorPlayers();
}
