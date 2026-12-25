package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.tdm.service.ScoreService;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

record CodTdmScoreHooks(CodTdmScoreHooksPort port, CodTdmJoinedPlayerBroadcaster joinedPlayerBroadcaster,
                        TeamRules rules) implements ScoreService.Hooks {

    @Override
    public Optional<String> findTeamNameByPlayer(ServerPlayer player) {
        return port.findTeamNameByPlayer(player);
    }

    @Override
    public void broadcastScoreUpdate(ScoreUpdatePacket packet) {
        joinedPlayerBroadcaster.broadcastPacketToJoinedPlayers(packet);
    }

    @Override
    public void markRoomListDirty() {
        CodTdmRoomManager.getInstance().markRoomListDirty();
    }
}
