package com.cdp.codpattern.client;

import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.client.EnemyMarkerFocus.Zone;
import com.cdp.codpattern.client.PlayerHealthBar.Target;
import com.cdp.codpattern.client.state.ClientRosterIndex;
import com.cdp.codpattern.mixin.accessor.EntityAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

import javax.annotation.Nullable;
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
 * - 仅热身阶段高亮敌方，队友血条按实际镜头视野判定
 * - 正式阶段维护敌方“瞄准触发血条”状态
 */
public final class TdmCombatMarkerTracker {
    public static final TdmCombatMarkerTracker INSTANCE = new TdmCombatMarkerTracker();

    private static final float DEFAULT_ENEMY_FOCUS_HALF_ANGLE_DEGREES = 30.0f;
    private static final double DEFAULT_ENEMY_BAR_MAX_DISTANCE = 96.0D;
    private static final int DEFAULT_ENEMY_BAR_VISIBLE_GRACE_TICKS = 3;
    private static final ChatFormatting ENEMY_WARMUP_HIGHLIGHT_COLOR = ChatFormatting.YELLOW;

    private static final float MIN_ENEMY_FOCUS_HALF_ANGLE_DEGREES = 5.0f;
    private static final int MIN_ENEMY_FOCUS_REQUIRED_TICKS = 1;
    private static final int MAX_ENEMY_FOCUS_REQUIRED_TICKS = 200;
    private static final double MIN_ENEMY_BAR_MAX_DISTANCE = 8.0D;
    private static final double MAX_ENEMY_BAR_MAX_DISTANCE = 256.0D;
    private static final int MIN_ENEMY_BAR_VISIBLE_GRACE_TICKS = 0;
    private static final int MAX_ENEMY_BAR_VISIBLE_GRACE_TICKS = 20;

    private final Map<UUID, EnemyMarkerFocus> enemyFocus = new HashMap<>();
    private final Map<UUID, PlayerHealthBar> playerBars = new HashMap<>();
    private Matrix4fc viewProjection;
    private Vec3 cameraPosition;
    private final Set<UUID> highlightedPlayers = new HashSet<>();
    private final Map<String, ChatFormatting> originalTeamColors = new HashMap<>();

    private int enemyFocusRequiredTicks = CodTdmConfig.DEFAULT_MARKER_FOCUS_REQUIRED_TICKS;
    private double enemyBarMaxDistance = DEFAULT_ENEMY_BAR_MAX_DISTANCE;
    private int enemyBarVisibleGraceTicks = DEFAULT_ENEMY_BAR_VISIBLE_GRACE_TICKS;
    private double enemyCenterCos = Math.cos(Math.toRadians(DEFAULT_ENEMY_FOCUS_HALF_ANGLE_DEGREES));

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
            clearTracking();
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
            clearTracking();
            clearHighlighting(level);
            return;
        }

        MarkerSmoke smoke = null;
        if (warmup) {
            updateHighlights(level);
            enemyFocus.clear();
        } else {
            clearHighlighting(level);
            smoke = updateEnemyFocus(minecraft, level, localPlayer);
        }
        updatePlayerBars(minecraft, level, localPlayer, smoke, playing);
    }

    private MarkerSmoke updateEnemyFocus(Minecraft minecraft, ClientLevel level, LocalPlayer localPlayer) {
        Set<UUID> currentEnemies = latestSnapshot.enemyPlayers();
        enemyFocus.keySet().retainAll(currentEnemies);
        if (currentEnemies.isEmpty()) {
            return null;
        }

        double maxDistanceSqr = enemyBarMaxDistance * enemyBarMaxDistance;
        Vec3 viewerEye = localPlayer.getEyePosition();
        Vec3 look = localPlayer.getLookAngle();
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
            Vec3 eye = enemy.getEyePosition();
            Zone zone = centerAim ? Zone.AIMED : enemyZone(viewerEye, look, eye);
            EnemyMarkerFocus observation = enemyFocus.get(enemyId);
            if (zone == Zone.OUTSIDE && (observation == null || !observation.visible())) {
                enemyFocus.remove(enemyId);
                continue;
            }

            if (smoke == null) {
                smoke = MarkerSmoke.snapshot(minecraft.particleEngine);
            }
            Vec3 target = centerAim ? aimed.getLocation() : eye;
            if (observation == null) {
                observation = new EnemyMarkerFocus();
                enemyFocus.put(enemyId, observation);
            }
            observation.tick(zone, smoke.obscures(viewerEye, target),
                    enemyFocusRequiredTicks, enemyBarVisibleGraceTicks);
        }
        return smoke;
    }

    /** Use the actual zoomed world projection. Minecraft's culling frustum can be wider than the screen. */
    public void captureView(Vec3 camera, Matrix4fc projection) {
        cameraPosition = camera;
        viewProjection = projection;
    }

    private void updatePlayerBars(Minecraft minecraft, ClientLevel level, LocalPlayer viewer,
                                  @Nullable MarkerSmoke smoke, boolean playing) {
        playerBars.keySet().retainAll(latestSnapshot.teamByPlayer().keySet());
        for (UUID id : latestSnapshot.teamByPlayer().keySet()) {
            Target target = latestSnapshot.barTarget(id);
            Player player = switch (target) {
                case LOCAL -> playing && !ClientTdmState.isDead() && !viewer.isSpectator() ? viewer : null;
                case TEAMMATE -> level.getPlayerByUUID(id);
                case ENEMY -> shouldRenderEnemyHealthBar(id) ? level.getPlayerByUUID(id) : null;
            };
            if (player == null || !latestSnapshot.isLiving(id) || !player.isAlive() || player.isRemoved()) {
                playerBars.remove(id);
                continue;
            }
            if (target == Target.TEAMMATE) {
                Vec3 eye = player.getEyePosition();
                if (player == minecraft.getCameraEntity() || !canSeeTeammate(level, viewer, eye)) {
                    playerBars.remove(id);
                    continue;
                }
                if (smoke == null) smoke = MarkerSmoke.snapshot(minecraft.particleEngine);
                if (smoke.obscures(cameraPosition, eye)) {
                    playerBars.remove(id);
                    continue;
                }
            }
            PlayerHealthBar bar = playerBars.get(id);
            if (bar == null || !bar.matches(player.getId(), target)) {
                bar = new PlayerHealthBar(player.getId(), target);
                playerBars.put(id, bar);
            }
            bar.tick(player.getHealth(), player.getMaxHealth());
        }
    }

    private boolean inCameraView(Vec3 eye) {
        if (viewProjection == null) return false;
        Vec3 relative = eye.subtract(cameraPosition);
        return viewProjection.testPoint((float) relative.x, (float) relative.y, (float) relative.z);
    }

    private boolean canSeeTeammate(ClientLevel level, LocalPlayer viewer, Vec3 eye) {
        return inCameraView(eye) && level.clip(new ClipContext(cameraPosition, eye, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS;
    }

    @Nullable
    public PlayerHealthBar healthBar(Player player) {
        UUID id = player.getUUID();
        PlayerHealthBar bar = playerBars.get(id);
        return bar != null && bar.visible() && bar.matches(player.getId(), latestSnapshot.barTarget(id))
                ? bar : null;
    }

    public void updateConfig(float focusHalfAngleDegrees,
            int focusRequiredTicks,
            double barMaxDistance,
            int barVisibleGraceTicks) {
        float centerAngle = clampFloat(
                focusHalfAngleDegrees,
                MIN_ENEMY_FOCUS_HALF_ANGLE_DEGREES,
                EnemyMarkerFocus.OUTER_ANGLE);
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
        this.enemyCenterCos = Math.cos(Math.toRadians(centerAngle));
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
        clearTracking();
        clearHighlighting(Minecraft.getInstance().level);
    }

    private void clearTracking() {
        enemyFocus.clear();
        playerBars.clear();
        viewProjection = null;
        cameraPosition = null;
    }

    private void updateHighlights(ClientLevel level) {
        Set<UUID> desiredHighlights = new HashSet<>();
        Set<String> activeColorTeams = new HashSet<>();

        for (UUID playerId : latestSnapshot.enemyPlayers()) {
            ChatFormatting color = latestSnapshot.highlightColor(playerId, true);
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

    private Zone enemyZone(Vec3 viewerEye, Vec3 look, Vec3 eye) {
        if (!inCameraView(eye)) return Zone.OUTSIDE;
        Vec3 toEnemy = eye.subtract(viewerEye);
        double lengthSqr = toEnemy.lengthSqr();
        if (lengthSqr <= 1.0E-6) return Zone.CENTER;
        return EnemyMarkerFocus.zone(look.dot(toEnemy) / Math.sqrt(lengthSqr), enemyCenterCos);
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
            return warmup && isEnemy(playerId) ? ENEMY_WARMUP_HIGHLIGHT_COLOR : null;
        }

        public boolean isTeammate(UUID playerId) {
            return playerId != null && teammates.contains(playerId);
        }

        private Target barTarget(UUID id) {
            if (id.equals(localPlayerId)) return Target.LOCAL;
            return isTeammate(id) ? Target.TEAMMATE : Target.ENEMY;
        }

        public boolean isEnemy(UUID playerId) {
            return playerId != null && enemies.contains(playerId);
        }

        public Set<UUID> enemyPlayers() {
            return enemies;
        }
    }
}
