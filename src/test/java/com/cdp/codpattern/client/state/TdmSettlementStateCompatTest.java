package com.cdp.codpattern.client.state;

import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.verification.phase7.MainOnlyVerificationBootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class TdmSettlementStateCompatTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Field bootstrapFlag = Bootstrap.class.getDeclaredField("isBootstrapped");
        bootstrapFlag.setAccessible(true);
        bootstrapFlag.setBoolean(null, true);
        if (BuiltInRegistries.REGISTRY.keySet().isEmpty()) throw new AssertionError("missing built-in registries");
        MainOnlyVerificationBootstrap.install();
        long start = 8_000_000_000L;
        List<PlayerInfo> team = new ArrayList<>(List.of(
                new PlayerInfo(UUID.randomUUID(), "Player", true, 10, 3, 5, true, false, 30)));
        TdmSettlementState state = new TdmSettlementState(75, 67, Map.of("kortac", team), TdmSettlementTiming.TOTAL_TICKS, start);
        team.clear();
        if (state.rosters().get("kortac").size() != 1) throw new AssertionError("scoreboard changed after final kill");
        check(.4002, state.elapsedSeconds(start + 400_200_000L, false));
        check(.4008, state.elapsedSeconds(start + 400_800_000L, true));
        check(.4008, state.elapsedSeconds(start + 1_400_800_000L, true));
        check(.4008, state.elapsedSeconds(start + 1_400_800_000L, false));
        check(.4013, state.elapsedSeconds(start + 1_401_300_000L, false));
        check(12.5, state.elapsedSeconds(start + 40_000_000_000L, false));
        TdmSettlementState rejoined = new TdmSettlementState(75, 67, Map.of(), 120, start);
        check(6.5, rejoined.elapsedSeconds(start, false));
        verifyPacketLifecycle();
        verifyForcedWinner();
        verifyTeamStandings();
        verifyCustomResults();
        System.out.println("PASS TDM settlement clock, roster and winner");
    }

    private static void verifyTeamStandings() {
        TeamDescriptor blue = new TeamDescriptor("blue", "team.blue", "team.b", 0xFF4566CC);
        TeamDescriptor amber = new TeamDescriptor("amber", "team.amber", "team.a", 0xFFCC9933);
        List<TeamDescriptor> registered = List.of(blue, amber, new TeamDescriptor("absent", "", "", 0));
        TeamStandings standings = new TeamStandings(registered, Map.of("blue", 9, "amber", 4, "green", 9),
                Set.of("amber", "empty", "spectator"));
        if (!standings.teams().equals(List.of("blue", "amber", "empty", "green"))
                || standings.descriptor("blue") != blue || standings.score("empty") != 0
                || standings.lead("blue") != 0 || standings.lead("amber") >= 0 || standings.lead("spectator") != 0) {
            throw new AssertionError("HUD ordering, missing teams or comparison against best opponent is wrong");
        }
        TeamStandings legacy = new TeamStandings(registered, Map.of("kortac", 9, "specgru", 4), Set.of());
        if (!legacy.teams().equals(List.of("kortac", "specgru")) || legacy.lead("kortac") <= 0) {
            throw new AssertionError("registered defaults must not replace the teams sent by an older server");
        }
        if (!new TeamStandings(registered, Map.of(), Set.of()).teams().isEmpty()) {
            throw new AssertionError("empty room has phantom teams");
        }
    }

    private static void verifyCustomResults() {
        ClientMatchStateStore store = new ClientMatchStateStore();
        PlayerInfo player = new PlayerInfo(UUID.randomUUID(), "Player", false, 10, 2, 5, true, false, 20);
        store.updateTeamPlayers("frontline|custom", 1, Map.of("blue", List.of(player)));
        store.updateScore(Map.of("blue", 4, "amber", 1, "green", 8), 0, 0, 500);
        store.updatePhase("ENDED", 250);
        TdmSettlementState result = store.settlement();
        if (!"green".equals(result.winningTeam()) || !"blue".equals(result.teamOf(player.uuid()))
                || result.standings().teams().size() != 3) throw new AssertionError("third team lost its win");
        store.updatePhase("PLAYING", 400);
        store.updatePhase("ENDED", 250, "amber");
        if (!"amber".equals(store.settlement().winningTeam()) || store.settlement().standings().score("amber") != 1) {
            throw new AssertionError("forced winner must not overwrite scores");
        }
        store.updatePhase("PLAYING", 400);
        store.updatePhase("ENDED", 250, TeamRules.TIE);
        if (!store.settlement().winningTeam().isEmpty()) throw new AssertionError("server draw ignored");
        store.updatePhase("PLAYING", 400);
        store.updateScore(Map.of("blue", 8, "amber", 1, "green", 8), 0, 0, 600);
        store.updatePhase("ENDED", 250, "unknown");
        if (!store.settlement().winningTeam().isEmpty()) throw new AssertionError("tie for first was not a draw");
        if (result.standings().score("blue") != 4) throw new AssertionError("final scores mutated");
        store.updatePhase("WAITING", 0);
        store.setRoomContext("frontline|other");
        if (!store.teamStandings().teams().isEmpty()) throw new AssertionError("previous room leaked into HUD");
    }

    private static void verifyForcedWinner() {
        ClientMatchStateStore store = new ClientMatchStateStore();
        store.setRoomContext("frontline|first");
        store.updateScore(8, 19, 400);
        store.updatePhase("ENDED", 250, "kortac");
        TdmSettlementState result = store.settlement();
        if (!"kortac".equals(result.winningTeam()) || result.kortacScore() != 8 || result.specgruScore() != 19) {
            throw new AssertionError("awarding the trailing team must preserve both scores");
        }
        store.updateScore(0, 0, 0);
        store.updatePhase("ENDED", 120);
        if (store.settlement() != result || !"kortac".equals(result.winningTeam())) {
            throw new AssertionError("duplicate phase lost the awarded win");
        }

        store.updatePhase("WAITING", 0);
        store.updatePhase("ENDED", 250);
        if (!store.settlement().winningTeam().isEmpty()) throw new AssertionError("new draw inherited winner");

        store.setRoomContext("teamdeathmatch|second");
        store.updateScore(7, 7, 200);
        store.updatePhase("ENDED", 100, "specgru");
        TdmSettlementState tied = store.settlement();
        if (!"specgru".equals(tied.winningTeam()) || tied.kortacScore() != 7 || tied.specgruScore() != 7) {
            throw new AssertionError("tied scores overrode the awarded win on rejoin");
        }
        store.setRoomContext("frontline|third");
        store.updateScore(13, 12, 100);
        store.updatePhase("ENDED", 250, "");
        if (!"kortac".equals(store.settlement().winningTeam())) throw new AssertionError("room retained old winner");
        store.updatePhase("PLAYING", 500);
        store.updateScore(3, 4, 120);
        store.updatePhase("ENDED", 250, "spectator");
        if (!"specgru".equals(store.settlement().winningTeam())) throw new AssertionError("invalid winner accepted");
    }

    private static void verifyPacketLifecycle() {
        ClientMatchStateStore store = new ClientMatchStateStore();
        PlayerInfo finalKill = new PlayerInfo(UUID.randomUUID(), "Player", false, 10, 2, 5, true, false, 20);
        store.updateTeamPlayers("frontline|first", 5, Map.of("kortac", List.of(finalKill)));
        store.updateScore(Map.of("kortac", 75, "specgru", 67), 0, 0, 1234);
        store.updatePhase("ENDED", 250);
        TdmSettlementState first = store.settlement();
        store.updatePhase("ENDED", 120);
        if (first != store.settlement()) throw new AssertionError("duplicate ENDED restarted the clock");
        store.updateTeamPlayers("frontline|first", 6, Map.of());
        store.updateScore(0, 0, 0);
        if (first.kortacScore() != 75 || first.specgruScore() != 67
                || !first.rosters().get("kortac").equals(List.of(finalKill))
                || !"kortac".equals(first.teamOf(finalKill.uuid())) || !first.teamOf(null).isEmpty()) {
            throw new AssertionError("live room reset overwrote final scores");
        }
        store.updateTeamPlayers("teamdeathmatch|second", 1, Map.of());
        if (store.settlement() != null) throw new AssertionError("switched rooms with an old result");
        store.updateScore(31, 29, 500);
        store.updatePhase("ENDED", 110);
        if (store.settlement() == first || store.settlement().kortacScore() != 31) {
            throw new AssertionError("new room did not start its own presentation");
        }
        store.clearRoomContext();
        if (store.settlement() != null || !"WAITING".equals(store.currentPhase())) {
            throw new AssertionError("leaving room kept result active");
        }
        store.updatePhase("ENDED", 100);
        if (store.settlement() != null) throw new AssertionError("unknown room started presentation");
        store.updateTeamPlayers("frontline|third", 1, Map.of());
        store.updateScore(50, 49, 400);
        store.updatePhase("ENDED", 98);
        if (store.settlement() == null || store.settlement().specgruScore() != 49) {
            throw new AssertionError("late room identity lost rejoin presentation");
        }
        store.updatePhase("WAITING", 0);
        if (store.settlement() != null) throw new AssertionError("force-end/reset left presentation active");
        store.setRoomContext("external|first");
        store.updatePhase("ENDED", 150);
        if (store.settlement() != null) throw new AssertionError("external mode used built-in settlement");
        store.clearRoomContext();
        if (!"ENDED".equals(store.currentPhase())) throw new AssertionError("external room reset its own phase");
    }

    private static void check(double expected, double actual) {
        if (Math.abs(expected - actual) > 1.0e-10) throw new AssertionError(expected + " != " + actual);
    }
}
