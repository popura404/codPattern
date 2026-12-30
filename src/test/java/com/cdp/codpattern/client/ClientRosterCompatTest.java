package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.client.ClientMatchState.RosterDeltaApplyResult;
import com.cdp.codpattern.client.TdmCombatMarkerTracker.TeamVisionSnapshot;
import com.cdp.codpattern.client.state.ClientMatchStateStore;
import com.cdp.codpattern.client.state.KillFeedEntry;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.RoomRosterDelta;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ClientRosterCompatTest {
    public static void main(String[] args) {
        ClientMatchStateStore store = new ClientMatchStateStore();
        String room = "frontline|one";
        UUID viewer = UUID.randomUUID(), ally = UUID.randomUUID(), enemy = UUID.randomUUID();
        var local = player(viewer, "Local", true, true);
        var teammate = player(ally, "Ally", true, true);
        var opponent = player(enemy, "Enemy", true, false);
        store.updateTeamPlayers(room, 1, Map.of("blue", List.of(local, teammate), "red", List.of(opponent)));
        var index = store.rosterIndex();
        var copy = store.teamPlayersSnapshot();
        copy.get("blue").clear();
        copy.clear();
        check(index == store.rosterIndex() && store.teamPlayersSnapshot().get("blue").size() == 2,
                "legacy snapshot remains a detached mutable copy");
        check("blue".equals(index.firstTeamOf(viewer)) && "red".equals(index.teamOfName("Enemy"))
                && index.teamOfName("enemy").isEmpty() && index.teamOfName(null).isEmpty(), "HUD lookup");
        try {
            index.teamByPlayer().clear();
            throw new AssertionError("mutable marker index");
        } catch (UnsupportedOperationException expected) {
            // The tracker exposes this map to add-ons.
        }

        var initial = TeamVisionSnapshot.empty().update(viewer, index, TeamRules.DEFAULT, false);
        check(initial == initial.update(viewer, index, TeamRules.DEFAULT, false)
                && initial.isTeammate(ally) && initial.isInvincible(ally) && initial.isEnemy(enemy),
                "unchanged roster reuses marker classification");
        check(initial.invincibilityMarkers().equals(List.of(ally)) && initial.highlightColor(viewer, true) == null
                && initial.highlightColor(ally, true) == null && initial.highlightColor(ally, false) == null
                && initial.highlightColor(enemy, true) == ChatFormatting.YELLOW
                && initial.highlightColor(enemy, false) == null, "only living opponents glow, during warmup only");
        var ffa = initial.update(viewer, index, TeamRules.DEFAULT, true);
        check(ffa.enemyPlayers().equals(Set.of(ally, enemy)) && ffa.highlightColor(ally, false) == null
                && ffa.invincibilityMarkers().equals(List.of(ally)), "FFA keeps enemy protection markers without glow");
        var truce = new TeamRules() {
            @Override public boolean isEnemy(String first, String second) { return false; }
        };
        check(initial.update(viewer, index, truce, false).isTeammate(enemy), "changed rules");
        check(initial.update(enemy, index, TeamRules.DEFAULT, false).isEnemy(viewer), "changed local player");

        var fallen = player(ally, "Ally", false, false);
        var death = new RoomRosterDelta(ally, "blue", RoomRosterDelta.CHANGE_LIFE, fallen);
        var unknown = new RoomRosterDelta(UUID.randomUUID(), "blue", RoomRosterDelta.CHANGE_LIFE, fallen);
        long revision = store.rosterRevision();
        check(store.applyTeamPlayerDelta(room, 2, List.of(death, unknown)) == RosterDeltaApplyResult.PLAYER_MISSING
                && store.applyTeamPlayerDelta(room, 3, List.of(death)) == RosterDeltaApplyResult.VERSION_GAP
                && store.rosterIndex() == index && index.isLiving(ally)
                && store.rosterRevision() == revision, "rejected delta must be atomic");
        check(store.applyTeamPlayerDelta(room, 2, List.of(death)) == RosterDeltaApplyResult.APPLIED
                && store.rosterRevision() != revision, "valid delta publishes a fresh roster");
        var after = initial.update(viewer, store.rosterIndex(), TeamRules.DEFAULT, false);
        check(!after.isLiving(ally) && !after.isInvincible(ally) && initial.isLiving(ally)
                && after.invincibilityMarkers().isEmpty() && after.highlightColor(ally, true) == null,
                "isolated life changes");
        store.updateTeamPlayers(room, 2, Map.of("green", List.of(local)));
        check("green".equals(store.rosterIndex().firstTeamOf(viewer)) && store.rosterIndex().teamOfName("Ally").isEmpty(),
                "same version full replacement");
        store.setRoomContext("frontline|two");
        check(store.rosterIndex().isEmpty(), "cross-room stale index");
        store.updateTeamPlayers("frontline|two", 2, Map.of("red", List.of(opponent)));
        store.clearRoomContext();
        check(store.rosterIndex().isEmpty(), "leave room");

        for (int i = 0; i < 7; i++) store.pushKillFeed("killer" + i, "victim", ItemStack.EMPTY, false);
        check(store.killFeedSnapshot(3).stream().map(KillFeedEntry::killerName).toList()
                .equals(List.of("killer6", "killer5", "killer4")) && store.killFeedSnapshot().size() == 6,
                "visible HUD rows keep feed order without truncating the public snapshot");
    }

    private static PlayerInfo player(UUID id, String name, boolean alive, boolean invincible) {
        return new PlayerInfo(id, name, false, 0, 0, 0, alive, invincible, 0);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
