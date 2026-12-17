package com.cdp.codpattern.app.tdm.service;

import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class ScoreService {
    public interface Hooks {
        Optional<String> findTeamNameByPlayer(ServerPlayer player);

        void broadcastScoreUpdate(ScoreUpdatePacket packet);

        void markRoomListDirty();

        default TeamRules rules() {
            return TeamRules.DEFAULT;
        }
    }

    private ScoreService() {
    }

    public static boolean hasReachedVictoryGoal(TdmGamePhase phase,
            int gameTimeTicks,
            Map<String, Integer> teamScores,
            CodTdmConfig config) {
        return hasReachedVictoryGoal(phase, gameTimeTicks, teamScores, config, TeamRules.DEFAULT);
    }

    public static boolean hasReachedVictoryGoal(TdmGamePhase phase, int gameTimeTicks,
            Map<String, Integer> teamScores, CodTdmConfig config, TeamRules rules) {
        return phase == TdmGamePhase.PLAYING && rules.victoryReached(Collections.unmodifiableMap(teamScores),
                gameTimeTicks, config.getTimeLimitSeconds() * 20, config.getScoreLimit());
    }

    public static int tickPlaying(int gameTimeTicks,
            Map<String, Integer> teamScores,
            Consumer<ScoreUpdatePacket> scoreBroadcaster) {
        int nextGameTimeTicks = gameTimeTicks + 1;
        if (nextGameTimeTicks % 20 == 0) {
            scoreBroadcaster.accept(new ScoreUpdatePacket(teamScores, nextGameTimeTicks));
        }
        return nextGameTimeTicks;
    }

    public static void onPlayerKill(ServerPlayer killer,
            ServerPlayer victim,
            TdmGamePhase phase,
            Map<UUID, Integer> playerKills,
            Map<UUID, Integer> playerDeaths,
            Map<UUID, Integer> currentKillStreaks,
            Map<UUID, Integer> maxKillStreaks,
            Map<String, Integer> teamScores,
            int gameTimeTicks,
            Hooks hooks) {
        if (phase != TdmGamePhase.PLAYING || killer == null || victim == null) {
            return;
        }
        String killerTeam = hooks.findTeamNameByPlayer(killer).orElse(null);
        String victimTeam = hooks.findTeamNameByPlayer(victim).orElse(null);
        if (killerTeam == null || victimTeam == null || killer.getUUID().equals(victim.getUUID())
                || !teamScores.containsKey(killerTeam) || !teamScores.containsKey(victimTeam)
                || !hooks.rules().isEnemy(killerTeam, victimTeam)) return;

        playerKills.merge(killer.getUUID(), 1, Integer::sum);
        playerDeaths.merge(victim.getUUID(), 1, Integer::sum);

        int killerStreak = currentKillStreaks.merge(killer.getUUID(), 1, Integer::sum);
        int currentMax = maxKillStreaks.getOrDefault(killer.getUUID(), 0);
        if (killerStreak > currentMax) {
            maxKillStreaks.put(killer.getUUID(), killerStreak);
        }
        currentKillStreaks.put(victim.getUUID(), 0);

        addScore(killerTeam, hooks.rules().killPoints(killerTeam, victimTeam), teamScores, gameTimeTicks, hooks);
        hooks.markRoomListDirty();
    }

    public static void onNonPlayerDeath(ServerPlayer victim,
            ServerPlayer killer,
            TdmGamePhase phase,
            Map<UUID, Integer> playerDeaths,
            Map<UUID, Integer> currentKillStreaks,
            Map<String, Integer> teamScores,
            int gameTimeTicks,
            Hooks hooks) {
        if (phase != TdmGamePhase.PLAYING || victim == null) {
            return;
        }

        // 仅在“非其他玩家击杀”的死亡场景触发：
        // killer 为空（环境伤害）或 killer 就是死者本人（自杀/反伤等）。
        if (killer != null && !killer.getUUID().equals(victim.getUUID())) {
            return;
        }

        playerDeaths.merge(victim.getUUID(), 1, Integer::sum);
        currentKillStreaks.put(victim.getUUID(), 0);

        hooks.findTeamNameByPlayer(victim)
                .flatMap(victimTeam -> hooks.rules().environmentalPoint(victimTeam, Set.copyOf(teamScores.keySet())))
                .ifPresent(team -> addScore(team, 1, teamScores, gameTimeTicks, hooks));

        hooks.markRoomListDirty();
    }

    public static boolean addScore(String team, int amount, Map<String, Integer> scores, int ticks, Hooks hooks) {
        if (team == null || amount == 0 || !scores.containsKey(team)) return false;
        long updated = (long) scores.get(team) + amount;
        if (updated < Integer.MIN_VALUE || updated > Integer.MAX_VALUE) return false;
        scores.put(team, (int) updated);
        hooks.broadcastScoreUpdate(new ScoreUpdatePacket(scores, ticks));
        return true;
    }
}
