package com.cdp.codpattern.client.state;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.DamageDirectionClient;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.RoomRosterDelta;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ClientMatchStateStore {
    private static final int SCORE_PULSE_DURATION = 12;
    private static final int PHASE_FLASH_DURATION = 20;
    private static final int KILL_FEED_ENTRY_DURATION = 250;
    private static final int KILL_FEED_FADE_TICKS = 10;
    private static final int MAX_KILL_FEED_ENTRIES = 6;
    private static final Comparator<PlayerInfo> PLAYER_ORDER = Comparator
            .comparingInt(PlayerInfo::kills).reversed()
            .thenComparingInt(PlayerInfo::deaths)
            .thenComparing(PlayerInfo::name, String.CASE_INSENSITIVE_ORDER);
    private static final int BLACKOUT_INFO_FADE_IN_TICKS = 50;
    private static final SoundEvent COUNTDOWN_20S_SOUND = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(CodPatternConstants.MOD_ID, "tdm.countdown_20s"));

    private String currentPhase = "WAITING";
    private int remainingTimeTicks = 0;
    private int team1Score = 0;
    private int team2Score = 0;
    private final Map<String, Integer> teamScores = new HashMap<>();
    private TeamStandings standings;
    private int gameTimeTicks = 0;
    private int countdown = 0;
    private boolean blackout = false;
    private ClientMatchState.BlackoutPhase blackoutPhase = ClientMatchState.BlackoutPhase.NONE;
    private int blackoutTicksRemaining = 0;
    private int blackoutTotalTicks = 0;
    private int blackoutFadeTicks = 0;
    private int blackoutHoldTicks = 0;
    private boolean playCountdownTickSound = false;
    private boolean playWarmupCountdownSound = false;
    private boolean playTeleportSound = false;
    private int lastWarmupCountdownSoundSecond = -1;
    private String previousPhase = "WAITING";
    private String pendingPhaseCue = "";
    private int scorePulseTicks = 0;
    private int phaseFlashTicks = 0;
    private String announcementKey = "";
    private int announcementTicks = 0;
    private int announcementTotalTicks = 0;
    private int endSummaryTicks = 0;
    private TdmSettlementState settlement;
    private boolean dead = false;
    private String killerName = "";
    private int deathCamTicks = 0;
    private boolean deathCamViewLocked = false;
    private float deathCamLockedYaw = 0.0f;
    private float deathCamLockedPitch = 0.0f;
    private String roomContextName = "";
    private String syncedMapName = "";
    private int rosterVersion = 0;
    // Local revisions survive room changes. A full correction may reuse both the wire version and timestamp.
    private long rosterRevision;
    private long scoreRevision;
    private long lastPhaseSyncAtMs = 0L;
    private long lastScoreSyncAtMs = 0L;
    private long lastRosterSyncAtMs = 0L;
    private final Map<String, List<PlayerInfo>> teamPlayers = new HashMap<>();
    private ClientRosterIndex rosterIndex;
    private final List<ActiveKillFeedEntry> killFeedEntries = new ArrayList<>();

    public String currentPhase() {
        return currentPhase;
    }

    public int remainingTimeTicks() {
        return remainingTimeTicks;
    }

    public int team1Score() {
        return team1Score;
    }

    public int team2Score() {
        return team2Score;
    }

    public int gameTimeTicks() {
        return gameTimeTicks;
    }

    public int countdown() {
        return countdown;
    }

    public boolean blackout() {
        return blackout;
    }

    public ClientMatchState.BlackoutPhase blackoutPhase() {
        return blackoutPhase;
    }

    public String announcementKey() {
        return announcementKey;
    }

    public int announcementTicks() {
        return announcementTicks;
    }

    public boolean isDead() {
        return dead;
    }

    public String killerName() {
        return killerName;
    }

    public int deathCamTicks() {
        return deathCamTicks;
    }

    public boolean isDeathCamViewLocked() {
        return dead && deathCamViewLocked;
    }

    public float deathCamLockedYaw() {
        return deathCamLockedYaw;
    }

    public float deathCamLockedPitch() {
        return deathCamLockedPitch;
    }

    public void enforceDeathCamViewLock() {
        if (dead && deathCamViewLocked) {
            applyDeathCamViewLock(Minecraft.getInstance().player);
        }
    }

    public int endSummaryPageIndex() {
        if (!"ENDED".equals(currentPhase)) {
            return 0;
        }
        int pageTicks = Math.max(1, PhaseStateMachine.END_SUMMARY_PAGE_TICKS);
        int page = endSummaryTicks / pageTicks;
        return Math.max(0, Math.min(PhaseStateMachine.END_SUMMARY_PAGE_COUNT - 1, page));
    }

    public TdmSettlementState settlement() {
        return settlement;
    }

    public int endSummaryPageTick() {
        int pageTicks = Math.max(1, PhaseStateMachine.END_SUMMARY_PAGE_TICKS);
        return endSummaryTicks % pageTicks;
    }

    public int endSummaryPageDurationTicks() {
        return Math.max(1, PhaseStateMachine.END_SUMMARY_PAGE_TICKS);
    }

    public String syncedMapName() {
        return syncedMapName;
    }

    public String roomContextName() {
        return roomContextName;
    }

    public int rosterVersion() {
        return rosterVersion;
    }

    public long rosterRevision() {
        return rosterRevision;
    }

    public long scoreRevision() {
        return scoreRevision;
    }

    public long lastPhaseSyncAtMs() {
        return lastPhaseSyncAtMs;
    }

    public long lastScoreSyncAtMs() {
        return lastScoreSyncAtMs;
    }

    public long lastRosterSyncAtMs() {
        return lastRosterSyncAtMs;
    }

    public boolean hasRoomContext() {
        return !roomContextName.isBlank() || !syncedMapName.isBlank() || !teamPlayers.isEmpty();
    }

    public Map<String, List<PlayerInfo>> teamPlayersSnapshot() {
        Map<String, List<PlayerInfo>> snapshot = new HashMap<>();
        for (Map.Entry<String, List<PlayerInfo>> entry : teamPlayers.entrySet()) {
            snapshot.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return snapshot;
    }

    public ClientRosterIndex rosterIndex() {
        if (rosterIndex == null) rosterIndex = ClientRosterIndex.of(teamPlayers);
        return rosterIndex;
    }

    private void clearRoster() {
        rosterRevision++;
        teamPlayers.clear();
        rosterIndex = null;
        standings = null;
    }

    public Map<String, Integer> teamScoresSnapshot() {
        return new HashMap<>(teamScores);
    }

    public TeamStandings teamStandings() {
        if (standings == null) {
            List<TeamDescriptor> registered;
            try {
                registered = GameModeRegistry.getOrDefault(RoomId.decode(roomContextName).gameType()).teams();
            } catch (IllegalArgumentException ignored) {
                // Legacy callers may supply just a map name.
                registered = List.of();
            }
            standings = new TeamStandings(registered, teamScores, teamPlayers.keySet());
        }
        return standings;
    }

    public List<KillFeedEntry> killFeedSnapshot() {
        return killFeedSnapshot(killFeedEntries.size());
    }

    public List<KillFeedEntry> killFeedSnapshot(int limit) {
        int count = Math.min(killFeedEntries.size(), Math.max(0, limit));
        List<KillFeedEntry> snapshot = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            snapshot.add(killFeedEntries.get(index).snapshot());
        }
        return snapshot;
    }

    public void updateTeamPlayers(String mapName, int latestRosterVersion, Map<String, List<PlayerInfo>> latestTeamPlayers) {
        long now = System.currentTimeMillis();
        String roomKey = mapName == null ? "" : mapName;
        if (!roomKey.isBlank()) {
            setRoomContext(roomKey);
        }
        syncedMapName = roomKey;
        rosterVersion = Math.max(0, latestRosterVersion);
        lastRosterSyncAtMs = now;
        clearRoster();
        if (latestTeamPlayers == null || latestTeamPlayers.isEmpty()) {
            return;
        }

        for (Map.Entry<String, List<PlayerInfo>> entry : latestTeamPlayers.entrySet()) {
            List<PlayerInfo> players = entry.getValue() == null
                    ? List.of()
                    : new ArrayList<>(entry.getValue());
            teamPlayers.put(entry.getKey(), players);
        }
    }

    public ClientMatchState.RosterDeltaApplyResult applyTeamPlayerDelta(
            String roomKey,
            int nextRosterVersion,
            List<? extends RoomRosterDelta> updates
    ) {
        if (roomKey == null || roomKey.isBlank()) {
            return ClientMatchState.RosterDeltaApplyResult.ROOM_MISMATCH;
        }
        if (!syncedMapName.isBlank() && !syncedMapName.equals(roomKey)
                && !roomContextName.isBlank() && !roomContextName.equals(roomKey)) {
            return ClientMatchState.RosterDeltaApplyResult.ROOM_MISMATCH;
        }
        if (rosterVersion <= 0 || nextRosterVersion != rosterVersion + 1) {
            return ClientMatchState.RosterDeltaApplyResult.VERSION_GAP;
        }

        Map<String, List<PlayerInfo>> snapshot = teamPlayersSnapshot();
        for (RoomRosterDelta update : updates) {
            if (!applyPlayerDelta(snapshot, update)) {
                return ClientMatchState.RosterDeltaApplyResult.PLAYER_MISSING;
            }
        }
        for (List<PlayerInfo> players : snapshot.values()) {
            players.sort(PLAYER_ORDER);
        }

        syncedMapName = roomKey;
        if (!roomContextName.equals(roomKey)) {
            MinimapClient.endMatch(roomContextName);
            DamageDirectionClient.clear();
        }
        roomContextName = roomKey;
        rosterVersion = nextRosterVersion;
        lastRosterSyncAtMs = System.currentTimeMillis();
        clearRoster();
        teamPlayers.putAll(snapshot);
        return ClientMatchState.RosterDeltaApplyResult.APPLIED;
    }

    public void updatePhase(String phase, int time) {
        updatePhase(phase, time, "");
    }

    public void updatePhase(String phase, int time, String forcedWinnerTeam) {
        lastPhaseSyncAtMs = System.currentTimeMillis();
        String oldPhase = currentPhase;
        if (!phase.equals(oldPhase)) {
            if ("ENDED".equals(phase) || "WAITING".equals(phase)) MinimapClient.endMatch(roomContextName);
            DamageDirectionClient.clear();
            if (!"PLAYING".equals(phase)) {
                clearDeathCam();
            }
            if (!isKillFeedPhase(phase)) {
                clearKillFeed();
            }
            if ("WARMUP".equals(phase)) {
                playTeleportSound = true;
                lastWarmupCountdownSoundSecond = -1;
            } else {
                playWarmupCountdownSound = false;
                lastWarmupCountdownSoundSecond = -1;
            }
            phaseFlashTicks = PHASE_FLASH_DURATION;
            triggerPhaseAnnouncement(phase);
            queuePhaseCue(phase);
            endSummaryTicks = 0;
        }
        if (!"ENDED".equals(phase)) {
            settlement = null;
        } else if (settlement == null && BuiltInGameModes.isTeamMatchRoom(roomContextName)) {
            settlement = new TdmSettlementState(teamStandings(), teamPlayers, time, System.nanoTime(),
                    forcedWinnerTeam);
        }
        previousPhase = oldPhase;
        currentPhase = phase;
        remainingTimeTicks = time;
    }

    public void updateScore(int t1, int t2, int time) {
        updateScore(Map.of(TdmTeamNames.KORTAC, t1, TdmTeamNames.SPECGRU, t2), t1, t2, time);
    }

    public void updateScore(Map<String, Integer> scores, int legacyTeam1, int legacyTeam2, int time) {
        lastScoreSyncAtMs = System.currentTimeMillis();
        int oldTeam1 = team1Score;
        int oldTeam2 = team2Score;

        if (scores == null || scores.isEmpty()) {
            scores = legacyTeam1 == 0 && legacyTeam2 == 0 ? Map.of()
                    : Map.of(TdmTeamNames.KORTAC, legacyTeam1, TdmTeamNames.SPECGRU, legacyTeam2);
        }
        boolean changed = !teamScores.equals(scores);
        if (changed) {
            scoreRevision++;
            standings = null;
            teamScores.clear();
            teamScores.putAll(scores);
        }

        team1Score = teamScores.getOrDefault(TdmTeamNames.KORTAC, legacyTeam1);
        team2Score = teamScores.getOrDefault(TdmTeamNames.SPECGRU, legacyTeam2);

        if (changed || team1Score != oldTeam1 || team2Score != oldTeam2) {
            scorePulseTicks = SCORE_PULSE_DURATION;
        }
        gameTimeTicks = time;
    }

    public int getTeamScore(String teamName, int fallback) {
        return teamScores.getOrDefault(teamName, fallback);
    }

    public void pushKillFeed(String killerName, String victimName, ItemStack weaponStack, boolean blunder) {
        killFeedEntries.add(0, new ActiveKillFeedEntry(killerName, victimName, weaponStack, blunder,
                KILL_FEED_ENTRY_DURATION));
        while (killFeedEntries.size() > MAX_KILL_FEED_ENTRIES) {
            killFeedEntries.remove(killFeedEntries.size() - 1);
        }
    }

    public void clearKillFeed() {
        killFeedEntries.clear();
    }

    public void setRoomContext(String roomName) {
        String nextRoom = roomName == null ? "" : roomName;
        if (roomContextName.equals(nextRoom)) return;
        if (settlement != null && !roomContextName.isEmpty()) {
            resetMatchState();
        } else {
            standings = null;
            MinimapClient.endMatch(roomContextName);
            DamageDirectionClient.clear();
            if (!roomContextName.isEmpty()) clearTeamData();
        }
        roomContextName = nextRoom;
    }

    public void clearRoomContext() {
        if (settlement != null) {
            resetMatchState();
            return;
        }
        MinimapClient.endMatch(roomContextName);
        DamageDirectionClient.clear();
        roomContextName = "";
        clearTeamData();
        clearKillFeed();
    }

    private void clearTeamData() {
        syncedMapName = "";
        rosterVersion = 0;
        lastRosterSyncAtMs = 0L;
        clearRoster();
        lastScoreSyncAtMs = 0L;
        team1Score = 0;
        team2Score = 0;
        scoreRevision++;
        teamScores.clear();
    }

    public void resetMatchState() {
        MinimapClient.endMatch(roomContextName);
        DamageDirectionClient.clear();
        currentPhase = "WAITING";
        remainingTimeTicks = 0;
        clearTeamData();
        gameTimeTicks = 0;
        countdown = 0;
        blackout = false;
        blackoutPhase = ClientMatchState.BlackoutPhase.NONE;
        blackoutTicksRemaining = 0;
        blackoutTotalTicks = 0;
        blackoutFadeTicks = 0;
        blackoutHoldTicks = 0;
        playCountdownTickSound = false;
        playWarmupCountdownSound = false;
        playTeleportSound = false;
        lastWarmupCountdownSoundSecond = -1;
        previousPhase = "WAITING";
        pendingPhaseCue = "";
        scorePulseTicks = 0;
        phaseFlashTicks = 0;
        announcementKey = "";
        announcementTicks = 0;
        announcementTotalTicks = 0;
        endSummaryTicks = 0;
        settlement = null;
        roomContextName = "";
        lastPhaseSyncAtMs = 0L;
        clearKillFeed();
        clearDeathCam();
    }

    private boolean applyPlayerDelta(
            Map<String, List<PlayerInfo>> snapshot,
            RoomRosterDelta update
    ) {
        if (update == null || update.snapshot() == null) {
            return false;
        }
        String hintedTeam = update.teamName() == null ? "" : update.teamName();
        if (!hintedTeam.isBlank()) {
            List<PlayerInfo> hintedPlayers = snapshot.get(hintedTeam);
            if (replacePlayer(hintedPlayers, update)) {
                return true;
            }
        }
        for (List<PlayerInfo> players : snapshot.values()) {
            if (replacePlayer(players, update)) {
                return true;
            }
        }
        return false;
    }

    private boolean replacePlayer(List<PlayerInfo> players, RoomRosterDelta update) {
        if (players == null) {
            return false;
        }
        for (int index = 0; index < players.size(); index++) {
            if (players.get(index).uuid().equals(update.playerId())) {
                players.set(index, update.snapshot());
                return true;
            }
        }
        return false;
    }

    public void updateCountdown(int count, boolean black) {
        countdown = count;
        blackout = black;

        if (black && count > 0) {
            startBlackoutSequence(count);
        }

        if (!black && count > 0) {
            playCountdownTickSound = true;
        }
    }

    public void setDeathCam(String killer, int duration, boolean updateViewLock, float lockedYaw, float lockedPitch) {
        DamageDirectionClient.clear();
        dead = true;
        if (killer != null && !killer.isBlank()) {
            killerName = killer;
        } else if (killerName == null || killerName.isBlank()) {
            killerName = Component.translatable("common.codpattern.unknown_player").getString();
        }
        deathCamTicks = Math.max(0, duration);
        boolean hasLockedRotation = !Float.isNaN(lockedYaw) && !Float.isNaN(lockedPitch);
        if ((updateViewLock || hasLockedRotation) && hasLockedRotation) {
            deathCamViewLocked = true;
            deathCamLockedYaw = lockedYaw;
            deathCamLockedPitch = lockedPitch;
            applyDeathCamViewLock(Minecraft.getInstance().player);
        }
    }

    public void clearDeathCam() {
        dead = false;
        killerName = "";
        deathCamTicks = 0;
        deathCamViewLocked = false;
        deathCamLockedYaw = 0.0f;
        deathCamLockedPitch = 0.0f;
    }

    public float getBlackoutAlpha() {
        switch (blackoutPhase) {
            case FADE_IN -> {
                if (blackoutTicksRemaining <= 0 || blackoutTotalTicks <= 0) {
                    return 0.0f;
                }
                return smoothstep(phaseProgress());
            }
            case HOLD -> {
                return 1.0f;
            }
            case FADE_OUT -> {
                if (blackoutTicksRemaining <= 0 || blackoutTotalTicks <= 0) {
                    return 0.0f;
                }
                return smoothstep(phaseRemainingProgress());
            }
            default -> {
                return 0.0f;
            }
        }
    }

    public float getBlackoutInfoAlpha() {
        return switch (blackoutPhase) {
            case FADE_IN -> 0.0f;
            case HOLD -> smoothstep(blackoutInfoHoldProgress());
            case FADE_OUT -> smoothstep(phaseRemainingProgress());
            default -> 0.0f;
        };
    }

    public boolean isBlackoutActive() {
        return blackoutPhase != ClientMatchState.BlackoutPhase.NONE;
    }

    public float getAnnouncementAlpha() {
        if (announcementTicks <= 0 || announcementTotalTicks <= 0) {
            return 0.0f;
        }
        int fadeTicks = Math.min(10, announcementTotalTicks / 3);
        int elapsed = announcementTotalTicks - announcementTicks;
        if (elapsed < fadeTicks) {
            return (float) elapsed / Math.max(1, fadeTicks);
        }
        if (announcementTicks < fadeTicks) {
            return (float) announcementTicks / Math.max(1, fadeTicks);
        }
        return 1.0f;
    }

    public float getScorePulseStrength() {
        if (scorePulseTicks <= 0) {
            return 0.0f;
        }
        return (float) scorePulseTicks / SCORE_PULSE_DURATION;
    }

    public float getPhaseFlashStrength() {
        if (phaseFlashTicks <= 0) {
            return 0.0f;
        }
        return (float) phaseFlashTicks / PHASE_FLASH_DURATION;
    }

    public void clientTick() {
        if (remainingTimeTicks > 0) {
            remainingTimeTicks--;
        }
        if (scorePulseTicks > 0) {
            scorePulseTicks--;
        }
        if (phaseFlashTicks > 0) {
            phaseFlashTicks--;
        }
        if (announcementTicks > 0) {
            announcementTicks--;
        } else if (!announcementKey.isEmpty()) {
            announcementKey = "";
            announcementTotalTicks = 0;
        }
        if ("ENDED".equals(currentPhase)
                && endSummaryTicks < PhaseStateMachine.END_PHASE_TOTAL_TICKS) {
            endSummaryTicks++;
        }
        if (settlement != null) {
            settlement.elapsedSeconds(System.nanoTime(), Minecraft.getInstance().isPaused());
        }
        if (deathCamTicks > 0) {
            deathCamTicks--;
        }
        if (dead && deathCamViewLocked) {
            applyDeathCamViewLock(Minecraft.getInstance().player);
        }
        tickKillFeed();

        switch (blackoutPhase) {
            case FADE_IN -> {
                ClientMatchState.BlackoutPhase nextPhase = blackoutHoldTicks > 0
                        ? ClientMatchState.BlackoutPhase.HOLD
                        : ClientMatchState.BlackoutPhase.FADE_OUT;
                int nextDuration = blackoutHoldTicks > 0
                        ? blackoutHoldTicks
                        : PhaseStateMachine.PREPARE_BLACKOUT_FADE_OUT_TICKS;
                tickBlackoutPhase(nextPhase, nextDuration);
            }
            case HOLD -> tickBlackoutPhase(ClientMatchState.BlackoutPhase.FADE_OUT,
                    PhaseStateMachine.PREPARE_BLACKOUT_FADE_OUT_TICKS);
            case FADE_OUT -> tickBlackoutPhase(ClientMatchState.BlackoutPhase.NONE, 0);
            default -> {
            }
        }

        queueWarmupCountdownSound();
        playPendingSounds();

        if ("COUNTDOWN".equals(currentPhase)
                && remainingTimeTicks > 0
                && remainingTimeTicks % 20 == 0
                && !isBlackoutActive()) {
            playCountdownTickSound = true;
        }
    }

    private void triggerPhaseAnnouncement(String phase) {
        switch (phase) {
            case "COUNTDOWN" -> showAnnouncement("hud.codpattern.tdm.announce.countdown", 52);
            case "WARMUP" -> showAnnouncement("hud.codpattern.tdm.announce.warmup", 46);
            case "PLAYING" -> showAnnouncement("hud.codpattern.tdm.announce.playing", 58);
            case "ENDED" -> showAnnouncement("hud.codpattern.tdm.announce.ended", 90);
            default -> {
            }
        }
    }

    private void showAnnouncement(String key, int durationTicks) {
        announcementKey = key;
        announcementTicks = Math.max(0, durationTicks);
        announcementTotalTicks = announcementTicks;
    }

    private void queuePhaseCue(String phase) {
        pendingPhaseCue = switch (phase) {
            case "COUNTDOWN" -> "countdown";
            case "PLAYING" -> "playing";
            case "ENDED" -> "ended";
            default -> "";
        };
    }

    private void queueWarmupCountdownSound() {
        if (!"WARMUP".equals(currentPhase) || remainingTimeTicks <= 0) {
            return;
        }

        int secondsLeft = Math.max(1, (remainingTimeTicks + 19) / 20);
        if (secondsLeft == lastWarmupCountdownSoundSecond) {
            return;
        }

        lastWarmupCountdownSoundSecond = secondsLeft;
        playWarmupCountdownSound = true;
    }

    private void startBlackoutSequence(int totalTicks) {
        int sanitizedTotalTicks = Math.max(0, totalTicks);
        if (sanitizedTotalTicks <= 0) {
            blackoutPhase = ClientMatchState.BlackoutPhase.NONE;
            blackoutTotalTicks = 0;
            blackoutTicksRemaining = 0;
            blackoutFadeTicks = 0;
            blackoutHoldTicks = 0;
            blackout = false;
            return;
        }

        blackoutFadeTicks = Math.max(1, PhaseStateMachine.PREPARE_BLACKOUT_FADE_IN_TICKS);
        blackoutHoldTicks = Math.max(0,
                sanitizedTotalTicks - blackoutFadeTicks - Math.max(1, PhaseStateMachine.PREPARE_BLACKOUT_FADE_OUT_TICKS));
        setBlackoutPhase(ClientMatchState.BlackoutPhase.FADE_IN, blackoutFadeTicks);
    }

    private void tickBlackoutPhase(ClientMatchState.BlackoutPhase nextPhase, int nextDurationTicks) {
        if (blackoutTicksRemaining > 0) {
            blackoutTicksRemaining--;
        }
        if (blackoutTicksRemaining > 0) {
            return;
        }

        if (nextPhase == ClientMatchState.BlackoutPhase.NONE) {
            blackoutPhase = ClientMatchState.BlackoutPhase.NONE;
            blackoutTotalTicks = 0;
            blackoutTicksRemaining = 0;
            blackoutFadeTicks = 0;
            blackoutHoldTicks = 0;
            blackout = false;
            return;
        }

        setBlackoutPhase(nextPhase, nextDurationTicks);
    }

    private void setBlackoutPhase(ClientMatchState.BlackoutPhase phase, int durationTicks) {
        blackoutPhase = phase;
        blackoutTotalTicks = Math.max(0, durationTicks);
        blackoutTicksRemaining = blackoutTotalTicks;
    }

    private float phaseProgress() {
        if (blackoutTotalTicks <= 0) {
            return 0.0f;
        }
        return 1.0f - ((float) blackoutTicksRemaining / blackoutTotalTicks);
    }

    private float phaseRemainingProgress() {
        if (blackoutTotalTicks <= 0) {
            return 0.0f;
        }
        return (float) blackoutTicksRemaining / blackoutTotalTicks;
    }

    private float blackoutInfoHoldProgress() {
        if (blackoutTotalTicks <= 0) {
            return 0.0f;
        }
        int fadeTicks = Math.max(1, Math.min(BLACKOUT_INFO_FADE_IN_TICKS, blackoutTotalTicks));
        int elapsedTicks = Math.max(0, blackoutTotalTicks - blackoutTicksRemaining);
        return Math.min(1.0f, (float) elapsedTicks / fadeTicks);
    }

    private void tickKillFeed() {
        for (int i = killFeedEntries.size() - 1; i >= 0; i--) {
            ActiveKillFeedEntry entry = killFeedEntries.get(i);
            entry.tick();
            if (entry.expired()) {
                killFeedEntries.remove(i);
            }
        }
    }

    private void applyDeathCamViewLock(LocalPlayer player) {
        if (player == null) {
            return;
        }
        player.setYRot(deathCamLockedYaw);
        player.yRotO = deathCamLockedYaw;
        player.setYHeadRot(deathCamLockedYaw);
        player.yHeadRotO = deathCamLockedYaw;
        player.setYBodyRot(deathCamLockedYaw);
        player.yBodyRotO = deathCamLockedYaw;
        player.setXRot(deathCamLockedPitch);
        player.xRotO = deathCamLockedPitch;
    }

    private void playPendingSounds() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }

        if (playCountdownTickSound) {
            playCountdownTickSound = false;
            int secondsLeft = remainingTimeTicks / 20;
            if (secondsLeft <= 5 && secondsLeft > 0) {
                float pitch = 1.0f + (5 - secondsLeft) * 0.15f;
                player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.8f, pitch);
            } else {
                player.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.get(), SoundSource.PLAYERS, 0.5f, 1.2f);
            }
        }

        if (playWarmupCountdownSound) {
            playWarmupCountdownSound = false;
            player.playNotifySound(COUNTDOWN_20S_SOUND, SoundSource.PLAYERS, 0.85f, 1.0f);
        }

        if (!pendingPhaseCue.isEmpty()) {
            switch (pendingPhaseCue) {
                case "countdown" -> player.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.get(), SoundSource.PLAYERS, 0.7f,
                        0.9f);
                case "playing" -> player.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.get(), SoundSource.PLAYERS, 0.9f,
                        1.15f);
                case "ended" -> {
                    player.playNotifySound(SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.45f, 1.3f);
                    player.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.get(), SoundSource.PLAYERS, 0.8f, 0.7f);
                }
                default -> {
                }
            }
            pendingPhaseCue = "";
        }

        if (playTeleportSound) {
            playTeleportSound = false;
            player.playNotifySound(SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6f, 1.0f);
        }
    }

    private float smoothstep(float t) {
        t = Math.max(0.0f, Math.min(1.0f, t));
        return t * t * (3.0f - 2.0f * t);
    }

    private boolean isKillFeedPhase(String phase) {
        return "WARMUP".equals(phase) || "PLAYING".equals(phase);
    }

    private static final class ActiveKillFeedEntry {
        private final String killerName;
        private final String victimName;
        private final ItemStack weaponStack;
        private final boolean blunder;
        private final int totalTicks;
        private int ticksRemaining;

        private ActiveKillFeedEntry(String killerName, String victimName, ItemStack weaponStack, boolean blunder, int totalTicks) {
            this.killerName = killerName;
            this.victimName = victimName;
            this.weaponStack = weaponStack == null ? ItemStack.EMPTY : weaponStack.copy();
            this.blunder = blunder;
            this.totalTicks = Math.max(1, totalTicks);
            this.ticksRemaining = this.totalTicks;
        }

        private void tick() {
            if (ticksRemaining > 0) {
                ticksRemaining--;
            }
        }

        private boolean expired() {
            return ticksRemaining <= 0;
        }

        private KillFeedEntry snapshot() {
            int fadeTicks = Math.min(KILL_FEED_FADE_TICKS, totalTicks);
            float alpha = ticksRemaining >= fadeTicks
                    ? 1.0f
                    : (float) ticksRemaining / Math.max(1, fadeTicks);
            return new KillFeedEntry(killerName, victimName, weaponStack, blunder, alpha);
        }
    }
}
