package com.cdp.codpattern.client;

import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.client.state.ClientRosterIndex;
import com.cdp.codpattern.mixin.accessor.EntityAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 客户端战斗标识追踪器：
 * - 每 tick 维护房间敌我关系快照
 * - 热身/正式阶段维护敌我高光状态
 * - 正式阶段维护敌方“瞄准触发血条”状态
 */
public final class TdmCombatMarkerTracker {
    public static final TdmCombatMarkerTracker INSTANCE = new TdmCombatMarkerTracker();

    private static final float DEFAULT_ENEMY_FOCUS_HALF_ANGLE_DEGREES = 30.0f;
    private static final double DEFAULT_ENEMY_BAR_MAX_DISTANCE = 96.0D;
    private static final int DEFAULT_ENEMY_BAR_VISIBLE_GRACE_TICKS = 3;
    private static final ChatFormatting TEAM_HIGHLIGHT_COLOR = ChatFormatting.WHITE;
    private static final ChatFormatting ENEMY_WARMUP_HIGHLIGHT_COLOR = ChatFormatting.YELLOW;

    private static final float MIN_ENEMY_FOCUS_HALF_ANGLE_DEGREES = 5.0f;
    private static final float MAX_ENEMY_FOCUS_HALF_ANGLE_DEGREES = 80.0f;
    private static final int MIN_ENEMY_FOCUS_REQUIRED_TICKS = 1;
    private static final int MAX_ENEMY_FOCUS_REQUIRED_TICKS = 200;
    private static final double MIN_ENEMY_BAR_MAX_DISTANCE = 8.0D;
    private static final double MAX_ENEMY_BAR_MAX_DISTANCE = 256.0D;
    private static final int MIN_ENEMY_BAR_VISIBLE_GRACE_TICKS = 0;
    private static final int MAX_ENEMY_BAR_VISIBLE_GRACE_TICKS = 20;

    private final Map<UUID, EnemyMarkerFocus> enemyFocus = new HashMap<>();
    private final Set<UUID> highlightedPlayers = new HashSet<>();
    private final Map<String, ChatFormatting> originalTeamColors = new HashMap<>();

    private float enemyFocusHalfAngleDegrees = DEFAULT_ENEMY_FOCUS_HALF_ANGLE_DEGREES;
    private int enemyFocusRequiredTicks = CodTdmConfig.DEFAULT_MARKER_FOCUS_REQUIRED_TICKS;
    private double enemyBarMaxDistance = DEFAULT_ENEMY_BAR_MAX_DISTANCE;
    private int enemyBarVisibleGraceTicks = DEFAULT_ENEMY_BAR_VISIBLE_GRACE_TICKS;
    private double enemyFocusCosThreshold = Math.cos(Math.toRadians(DEFAULT_ENEMY_FOCUS_HALF_ANGLE_DEGREES));

    private TeamVisionSnapshot latestSnapshot = TeamVisionSnapshot.empty();

    private TdmCombatMarkerTracker() {
    }

    public void clientTick() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer localPlayer = minecraft.player;
        ClientLevel level = minecraft.level;
        if (level == null) {
            clear();
            return;
        }
        if (localPlayer == null) {
            latestSnapshot = TeamVisionSnapshot.empty();
            clearEnemyTrackingOnly();
            clearHighlighting(level);
            return;
        }
        if (minecraft.isPaused()) {
            return;
        }

        latestSnapshot = buildSnapshot(localPlayer.getUUID(), ClientMatchState.rosterIndex());
        String phase = ClientTdmState.currentPhase();
        boolean warmup = "WARMUP".equals(phase);
        boolean playing = "PLAYING".equals(phase);

        if ((!warmup && !playing) || !latestSnapshot.hasLocalTeam()) {
            clearEnemyTrackingOnly();
            clearHighlighting(level);
            return;
        }

        updateHighlights(level, localPlayer, warmup);

        if (!playing) {
            clearEnemyTrackingOnly();
            return;
        }

        Set<UUID> currentEnemies = latestSnapshot.enemyPlayers();
        enemyFocus.keySet().retainAll(currentEnemies);
        if (currentEnemies.isEmpty()) {
            return;
        }

        double maxDistanceSqr = enemyBarMaxDistance * enemyBarMaxDistance;
        Vec3 viewerEye = localPlayer.getEyePosition();
        EntityHitResult aimed = MarkerAim.pick(minecraft, localPlayer, enemyBarMaxDistance);
        MarkerSmoke smoke = null;
        for (UUID enemyId : currentEnemies) {
            Player enemy = latestSnapshot.isLiving(enemyId) ? level.getPlayerByUUID(enemyId) : null;
            if (enemy == null || !enemy.isAlive() || enemy.isRemoved()
                    || localPlayer.distanceToSqr(enemy) > maxDistanceSqr || !localPlayer.hasLineOfSight(enemy)) {
                enemyFocus.remove(enemyId);
                continue;
            }

            boolean centerAim = aimed != null && aimed.getEntity() == enemy;
            boolean focused = centerAim || isInsideEnemyFocusCone(localPlayer, enemy);
            EnemyMarkerFocus observation = enemyFocus.get(enemyId);
            if (!focused && (observation == null || !observation.visible())) {
                enemyFocus.remove(enemyId);
                continue;
            }

            if (smoke == null) {
                smoke = MarkerSmoke.snapshot(minecraft.particleEngine);
            }
            Vec3 target = centerAim ? aimed.getLocation() : enemy.getEyePosition();
            if (observation == null) {
                observation = new EnemyMarkerFocus();
                enemyFocus.put(enemyId, observation);
            }
            observation.tick(focused, centerAim, smoke.obscures(viewerEye, target),
                    enemyFocusRequiredTicks, enemyBarVisibleGraceTicks);
        }
    }

    public void updateConfig(float focusHalfAngleDegrees,
            int focusRequiredTicks,
            double barMaxDistance,
            int barVisibleGraceTicks) {
        this.enemyFocusHalfAngleDegrees = clampFloat(
                focusHalfAngleDegrees,
                MIN_ENEMY_FOCUS_HALF_ANGLE_DEGREES,
                MAX_ENEMY_FOCUS_HALF_ANGLE_DEGREES);
        this.enemyFocusRequiredTicks = clampInt(
                focusRequiredTicks,
                MIN_ENEMY_FOCUS_REQUIRED_TICKS,
                MAX_ENEMY_FOCUS_REQUIRED_TICKS);
        this.enemyBarMaxDistance = clampDouble(
                barMaxDistance,
                MIN_ENEMY_BAR_MAX_DISTANCE,
                MAX_ENEMY_BAR_MAX_DISTANCE);
        this.enemyBarVisibleGraceTicks = clampInt(
                barVisibleGraceTicks,
                MIN_ENEMY_BAR_VISIBLE_GRACE_TICKS,
                MAX_ENEMY_BAR_VISIBLE_GRACE_TICKS);
        this.enemyFocusCosThreshold = Math.cos(Math.toRadians(this.enemyFocusHalfAngleDegrees));
    }

    public TeamVisionSnapshot snapshot() {
        return latestSnapshot;
    }

    public boolean shouldRenderEnemyHealthBar(UUID playerId) {
        EnemyMarkerFocus observation = enemyFocus.get(playerId);
        return observation != null && observation.visible();
    }

    public void clear() {
        latestSnapshot = TeamVisionSnapshot.empty();
        clearEnemyTrackingOnly();
        clearHighlighting(Minecraft.getInstance().level);
    }

    private void clearEnemyTrackingOnly() {
        enemyFocus.clear();
    }

    private void updateHighlights(ClientLevel level, LocalPlayer localPlayer, boolean warmup) {
        Set<UUID> desiredHighlights = new HashSet<>();
        Set<String> activeColorTeams = new HashSet<>();
        applyHighlightColor(resolvePlayerTeam(localPlayer), TEAM_HIGHLIGHT_COLOR, activeColorTeams);

        for (UUID playerId : latestSnapshot.teamByPlayer().keySet()) {
            ChatFormatting color = latestSnapshot.highlightColor(playerId, warmup);
            if (color == null) continue;
            Player tracked = level.getPlayerByUUID(playerId);
            if (tracked == null || !tracked.isAlive() || tracked.isRemoved()) {
                continue;
            }
            desiredHighlights.add(playerId);
            applyHighlightColor(resolvePlayerTeam(tracked), color, activeColorTeams);
        }

        syncHighlightedPlayers(level, desiredHighlights);
        restoreUnusedTeamColors(level, activeColorTeams);
    }

    private void syncHighlightedPlayers(ClientLevel level, Set<UUID> desiredHighlights) {
        for (UUID playerId : highlightedPlayers) {
            if (!desiredHighlights.contains(playerId)) setPlayerHighlight(level, playerId, false);
        }
        for (UUID playerId : desiredHighlights) {
            setPlayerHighlight(level, playerId, true);
        }
        highlightedPlayers.clear();
        highlightedPlayers.addAll(desiredHighlights);
    }

    private void clearHighlighting(ClientLevel level) {
        for (UUID playerId : highlightedPlayers) {
            setPlayerHighlight(level, playerId, false);
        }
        highlightedPlayers.clear();
        restoreUnusedTeamColors(level, Set.of());
    }

    private void setPlayerHighlight(ClientLevel level, UUID playerId, boolean glowing) {
        if (level == null || playerId == null) {
            return;
        }
        Player player = level.getPlayerByUUID(playerId);
        if (player == null || player.isRemoved()) {
            return;
        }
        // Client rendering checks the shared glowing flag, not just hasGlowingTag.
        ((EntityAccessor) player).codpattern$invokeSetSharedFlag(6, glowing);
        player.setGlowingTag(glowing);
    }

    private void applyHighlightColor(PlayerTeam team, ChatFormatting color, Set<String> activeColorTeams) {
        if (team == null || color == null) {
            return;
        }
        String teamName = team.getName();
        if (teamName == null || teamName.isBlank()) {
            return;
        }
        activeColorTeams.add(teamName);
        originalTeamColors.putIfAbsent(teamName, team.getColor());
        if (team.getColor() != color) {
            team.setColor(color);
        }
    }

    private void restoreUnusedTeamColors(ClientLevel level, Set<String> activeColorTeams) {
        if (level == null) {
            originalTeamColors.clear();
            return;
        }
        for (var iterator = originalTeamColors.entrySet().iterator(); iterator.hasNext();) {
            Map.Entry<String, ChatFormatting> entry = iterator.next();
            if (activeColorTeams.contains(entry.getKey())) {
                continue;
            }
            PlayerTeam team = level.getScoreboard().getPlayerTeam(entry.getKey());
            if (team != null && team.getColor() != entry.getValue()) {
                team.setColor(entry.getValue());
            }
            iterator.remove();
        }
    }

    private PlayerTeam resolvePlayerTeam(Player player) {
        return player != null && player.getTeam() instanceof PlayerTeam playerTeam ? playerTeam : null;
    }

    private TeamVisionSnapshot buildSnapshot(UUID localPlayerId, ClientRosterIndex roster) {
        if (localPlayerId == null || roster.isEmpty()) {
            return TeamVisionSnapshot.empty();
        }
        if (!roster.teamByPlayer().containsKey(localPlayerId)) {
            return latestSnapshot.update(localPlayerId, roster, TeamRules.DEFAULT, false);
        }
        var view = ClientRoomViews.current();
        String mode = view == null ? "" : view.room().gameType();
        var rules = TeamRegistry.current().rules(mode);
        boolean individual = GameModeRegistry.findDefinition(mode)
                .map(def -> def.family() == ModeFamily.PVP_FREE_FOR_ALL).orElse(false);
        return latestSnapshot.update(localPlayerId, roster, rules, individual);
    }

    private boolean isInsideEnemyFocusCone(LocalPlayer localPlayer, Player enemy) {
        Vec3 toEnemy = enemy.getEyePosition().subtract(localPlayer.getEyePosition());
        double lengthSqr = toEnemy.lengthSqr();
        if (lengthSqr <= 1.0E-6) {
            return true;
        }
        Vec3 look = localPlayer.getLookAngle();
        double dot = look.dot(toEnemy.scale(1.0D / Math.sqrt(lengthSqr)));
        return dot >= enemyFocusCosThreshold;
    }

    private int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private float clampFloat(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private double clampDouble(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static final class TeamVisionSnapshot {
        private static final TeamVisionSnapshot EMPTY = new TeamVisionSnapshot(null, ClientRosterIndex.EMPTY,
                TeamRules.DEFAULT, false);

        private final UUID localPlayerId;
        private final String localTeam;
        private final ClientRosterIndex roster;
        private final TeamRules rules;
        private final boolean individual;
        private final Set<UUID> teammates;
        private final Set<UUID> enemies;
        private final List<UUID> invincibilityMarkers;

        private TeamVisionSnapshot(UUID localPlayerId, ClientRosterIndex roster, TeamRules rules, boolean individual) {
            this.localPlayerId = localPlayerId;
            this.roster = roster;
            this.rules = rules;
            this.individual = individual;
            localTeam = localPlayerId == null ? null : roster.teamByPlayer().get(localPlayerId);
            if (localTeam == null) {
                teammates = enemies = Set.of();
                invincibilityMarkers = List.of();
                return;
            }
            Set<UUID> allies = new HashSet<>();
            Set<UUID> opponents = new HashSet<>();
            List<UUID> markers = new ArrayList<>();
            roster.teamByPlayer().forEach((id, team) -> {
                if (localPlayerId.equals(id)) return;
                if (roster.isInvincible(id) && roster.isLiving(id)) markers.add(id);
                if (individual || rules.isEnemy(localTeam, team)) opponents.add(id);
                else allies.add(id);
            });
            teammates = Set.copyOf(allies);
            enemies = Set.copyOf(opponents);
            invincibilityMarkers = List.copyOf(markers);
        }

        TeamVisionSnapshot update(UUID viewer, ClientRosterIndex next, TeamRules policy, boolean freeForAll) {
            // Registered rules are stateless. Entity visibility and aim still update every tick.
            if (next == roster && viewer.equals(localPlayerId) && rules == policy && individual == freeForAll) {
                return this;
            }
            return new TeamVisionSnapshot(viewer, next, policy, freeForAll);
        }

        public static TeamVisionSnapshot empty() {
            return EMPTY;
        }

        public UUID localPlayerId() {
            return localPlayerId;
        }

        public String localTeam() {
            return localTeam;
        }

        public boolean hasLocalTeam() {
            return localTeam != null && !localTeam.isBlank();
        }

        public Map<UUID, String> teamByPlayer() {
            return roster.teamByPlayer();
        }

        public boolean isLiving(UUID playerId) {
            return roster.isLiving(playerId);
        }

        public boolean isInvincible(UUID playerId) {
            return roster.isInvincible(playerId);
        }

        public List<UUID> invincibilityMarkers() {
            return invincibilityMarkers;
        }

        ChatFormatting highlightColor(UUID playerId, boolean warmup) {
            if (!isLiving(playerId)) return null;
            if (isTeammate(playerId)) return TEAM_HIGHLIGHT_COLOR;
            return warmup && isEnemy(playerId) ? ENEMY_WARMUP_HIGHLIGHT_COLOR : null;
        }

        public boolean isTeammate(UUID playerId) {
            return playerId != null && teammates.contains(playerId);
        }

        public boolean isEnemy(UUID playerId) {
            return playerId != null && enemies.contains(playerId);
        }

        public Set<UUID> enemyPlayers() {
            return enemies;
        }
    }
}
