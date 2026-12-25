package com.cdp.codpattern.network.handler;

import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.network.map.MapToolReply;
import com.cdp.codpattern.network.map.DeploymentPage;
import com.cdp.codpattern.network.map.DeploymentReceipt;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.RoomRosterDelta;
import com.cdp.codpattern.network.match.RoomSyncInfo;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ClientPacketBridge {
    private static final Handler NOOP = new Handler() {
    };

    private static volatile Handler handler = NOOP;

    private ClientPacketBridge() {
    }

    public static void install(Handler handler) {
        ClientPacketBridge.handler = handler == null ? NOOP : handler;
    }

    public static void openBackpackScreen() {
        handler.openBackpackScreen();
    }

    public static void openMapManagementScreen() {
        handler.openMapManagementScreen();
    }

    public static void toolReply(Connection connection, MapToolReply reply) {
        handler.toolReply(connection, reply);
    }

    public static void deploymentReceipt(Connection connection, DeploymentReceipt reply) {
        handler.deploymentReceipt(connection, reply);
    }

    public static void deploymentPage(Connection connection, DeploymentPage page) {
        handler.deploymentPage(connection, page);
    }

    public static void mapAdminResponse(MapAdminResponsePacket packet) {
        handler.mapAdminResponse(packet);
    }

    public static void syncBackpackConfig(String configJson) {
        handler.syncBackpackConfig(configJson);
    }

    public static void syncAttachmentPreset(UUID sessionId, int bagId, String slot, String presetPayload,
            String expectedGunId, ItemStack workingGun, int gunSlot) {
        handler.syncAttachmentPreset(sessionId, bagId, slot, presetPayload, expectedGunId, workingGun, gunSlot);
    }

    public static void syncAttachmentCandidates(UUID sessionId, int bagId, String slot, List<ItemStack> attachmentCandidates) {
        handler.syncAttachmentCandidates(sessionId, bagId, slot, attachmentCandidates);
    }

    public static void refitOperationResult(UUID sessionId, boolean success, boolean finished, Component message,
            ItemStack gun, int gunSlot) {
        handler.refitOperationResult(sessionId, success, finished, message, gun, gunSlot);
    }

    public static boolean routeRefitMessage(Object channel, Object message) {
        return handler.routeRefitMessage(channel, message);
    }

    public static void syncAttachmentCandidateChunk(UUID sessionId, int bagId, String slot,
            int offset, int totalBytes, boolean complete, byte[] bytes) {
        handler.syncAttachmentCandidateChunk(sessionId, bagId, slot, offset, totalBytes, complete, bytes);
    }

    public static Inventory resolveAttachmentRefitInventory(Inventory sourceInventory) {
        return handler.resolveAttachmentRefitInventory(sourceInventory);
    }

    public static void updateWeaponResult(boolean success, String code, String message) {
        handler.updateWeaponResult(success, code, message);
    }

    public static void syncThrowableInventory(ItemStack[] stacks, int activeSlot) {
        handler.syncThrowableInventory(stacks, activeSlot);
    }

    public static void voteDialog(String roomName, long voteId, String voteType, String initiatorName,
            int requiredVotes, int totalVoters) {
        handler.voteDialog(roomName, voteId, voteType, initiatorName, requiredVotes, totalVoters);
    }

    public static void roomListSync(long snapshotVersion, Map<RoomId, ? extends RoomSyncInfo> rooms) {
        handler.roomListSync(snapshotVersion, rooms);
    }

    public static void roomListSync(Connection source, long version, Map<RoomId, ? extends RoomSyncInfo> rooms) {
        Handler target = handler;
        if (target.acceptsRoomList(source)) target.roomListSync(version, rooms);
    }

    public static void teamPlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        handler.teamPlayerList(roomKey, rosterVersion, teamPlayers);
    }

    public static void roomPreviewRoster(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        handler.roomPreviewRoster(roomKey, rosterVersion, teamPlayers);
    }

    public static void roomPlayerDelta(
            String roomKey,
            int rosterVersion,
            List<RoomRosterDelta> updates
    ) {
        handler.roomPlayerDelta(roomKey, rosterVersion, updates);
    }

    public static void popupNotice(Component title, Component message) {
        handler.popupNotice(title, message);
    }

    public static void deathCam(String killerName, int deathCamTicks, int respawnDelayTicks, float lockedYaw, float lockedPitch) {
        handler.deathCam(killerName, deathCamTicks, respawnDelayTicks, lockedYaw, lockedPitch);
    }

    public static void damageDirection(RoomId roomId, float worldYaw) {
        handler.damageDirection(roomId, worldYaw);
    }

    public static void killFeed(String killerName, String victimName, ItemStack weaponStack, boolean blunder) {
        handler.killFeed(killerName, victimName, weaponStack, blunder);
    }

    public static void physicsMobRetain(int entityId, double x, double y, double z, float yRot, float xRot,
            float yHeadRot, float yBodyRot, double motionX, double motionY, double motionZ) {
        handler.physicsMobRetain(entityId, x, y, z, yRot, xRot, yHeadRot, yBodyRot, motionX, motionY, motionZ);
    }

    public static void gamePhase(String phase, int remainingTicks) {
        gamePhase(phase, remainingTicks, null);
    }

    public static void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView) {
        gamePhase(phase, remainingTicks, roomView, "", null);
    }

    public static void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView, String forcedWinnerTeam) {
        gamePhase(phase, remainingTicks, roomView, forcedWinnerTeam, null);
    }

    public static void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView, MinimapArea minimap) {
        gamePhase(phase, remainingTicks, roomView, "", minimap);
    }

    public static void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView,
                                 String forcedWinnerTeam, MinimapArea minimap) {
        handler.gamePhase(phase, remainingTicks, roomView, forcedWinnerTeam, minimap);
    }

    public static void countdown(int countdown, boolean blackout) {
        handler.countdown(countdown, blackout);
    }

    public static void scoreUpdate(Map<String, Integer> teamScores, int team1Score, int team2Score,
            int gameTimeTicks) {
        handler.scoreUpdate(teamScores, team1Score, team2Score, gameTimeTicks);
    }

    public static void combatMarkerConfig(float focusHalfAngleDegrees, int focusRequiredTicks,
            double barMaxDistance, int barVisibleGraceTicks) {
        handler.combatMarkerConfig(focusHalfAngleDegrees, focusRequiredTicks, barMaxDistance, barVisibleGraceTicks);
    }

    public static void joinRoomResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        handler.joinRoomResult(success, roomKey, reasonCode, reasonMessage);
    }

    public static void leaveRoomResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        handler.leaveRoomResult(success, roomKey, reasonCode, reasonMessage);
    }

    public static void roomViewChanged(RoomViewContext previous, RoomViewContext next) {
        handler.roomViewChanged(previous, next);
    }

    public interface Handler {
        default void roomViewChanged(RoomViewContext previous, RoomViewContext next) { }

        default void openMapManagementScreen() {
        }

        default void toolReply(Connection connection, MapToolReply reply) {}
        default void deploymentReceipt(Connection connection, DeploymentReceipt reply) {}
        default void deploymentPage(Connection connection, DeploymentPage page) {}

        default void mapAdminResponse(MapAdminResponsePacket packet) {
        }

        default void openBackpackScreen() {
        }

        default void syncBackpackConfig(String configJson) {
        }

        default void syncAttachmentPreset(UUID sessionId, int bagId, String slot, String presetPayload,
                String expectedGunId, ItemStack workingGun, int gunSlot) {
        }

        default void syncAttachmentCandidates(UUID sessionId, int bagId, String slot, List<ItemStack> attachmentCandidates) {
        }

        default void refitOperationResult(UUID sessionId, boolean success, boolean finished, Component message,
                ItemStack gun, int gunSlot) {
        }

        default boolean routeRefitMessage(Object channel, Object message) {
            return false;
        }

        default void syncAttachmentCandidateChunk(UUID sessionId, int bagId, String slot,
                int offset, int totalBytes, boolean complete, byte[] bytes) {
        }

        default Inventory resolveAttachmentRefitInventory(Inventory sourceInventory) {
            return sourceInventory;
        }

        default void updateWeaponResult(boolean success, String code, String message) {
        }

        default void syncThrowableInventory(ItemStack[] stacks, int activeSlot) {
        }

        default void voteDialog(String roomName, long voteId, String voteType, String initiatorName,
                int requiredVotes, int totalVoters) {
        }

        default boolean acceptsRoomList(Connection source) {
            return source.isConnected();
        }

        default void roomListSync(long snapshotVersion, Map<RoomId, ? extends RoomSyncInfo> rooms) {
        }

        default void teamPlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        }

        default void roomPreviewRoster(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        }

        default void roomPlayerDelta(String roomKey, int rosterVersion,
                List<RoomRosterDelta> updates) {
        }

        default void popupNotice(Component title, Component message) {
        }

        default void deathCam(String killerName, int deathCamTicks, int respawnDelayTicks, float lockedYaw, float lockedPitch) {
        }

        default void damageDirection(RoomId roomId, float worldYaw) {
        }

        default void killFeed(String killerName, String victimName, ItemStack weaponStack, boolean blunder) {
        }

        default void physicsMobRetain(int entityId, double x, double y, double z, float yRot, float xRot,
                float yHeadRot, float yBodyRot, double motionX, double motionY, double motionZ) {
        }

        default void gamePhase(String phase, int remainingTicks) {
        }

        default void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView) {
            gamePhase(phase, remainingTicks);
        }

        default void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView, String forcedWinnerTeam) {
            gamePhase(phase, remainingTicks, roomView);
        }

        default void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView, MinimapArea minimap) {
            gamePhase(phase, remainingTicks, roomView);
        }

        default void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView,
                               String forcedWinnerTeam, MinimapArea minimap) {
            if (minimap != null) gamePhase(phase, remainingTicks, roomView, minimap);
            else gamePhase(phase, remainingTicks, roomView, forcedWinnerTeam);
        }

        default void countdown(int countdown, boolean blackout) {
        }

        default void scoreUpdate(Map<String, Integer> teamScores, int team1Score, int team2Score,
                int gameTimeTicks) {
        }

        default void combatMarkerConfig(float focusHalfAngleDegrees, int focusRequiredTicks,
                double barMaxDistance, int barVisibleGraceTicks) {
        }

        default void joinRoomResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        }

        default void leaveRoomResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        }
    }
}
