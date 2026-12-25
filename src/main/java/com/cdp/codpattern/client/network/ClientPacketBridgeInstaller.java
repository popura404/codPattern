package com.cdp.codpattern.client.network;

import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.DamageDirectionClient;
import com.cdp.codpattern.client.refit.AttachmentRefitClientState;
import com.cdp.codpattern.client.refit.TaczRefitMessageRouter;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.client.gui.screen.MapManagementScreen;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentScreen;
import com.cdp.codpattern.network.map.*;
import com.cdp.codpattern.app.match.deployment.*;
import net.minecraft.network.Connection;
import com.cdp.codpattern.network.handler.ClientPacketHandler;
import com.cdp.codpattern.network.match.RoomRosterDelta;
import com.cdp.codpattern.network.match.RoomSyncInfo;
import com.phasetranscrystal.fpsmatch.common.client.FpsmClientPacketHandler;
import com.phasetranscrystal.fpsmatch.common.packet.FpsmClientPacketBridge;
import com.phasetranscrystal.fpsmatch.common.packet.OpenMapCreatorToolScreenS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.OpenSpawnPointToolScreenS2CPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ClientPacketBridgeInstaller {
    private ClientPacketBridgeInstaller() {
    }

    public static void install() {
        ClientPacketBridge.install(new ClientPacketBridge.Handler() {
            @Override
            public void openMapManagementScreen() {
                // Legacy ID can only request a fresh authorization.
                MapToolsClient.request(ToolKind.MANAGEMENT, ToolSource.MAIN_HAND);
            }

            @Override public void toolReply(Connection connection, MapToolReply reply) {
                MapToolsClient.reply(connection, reply);
            }

            @Override public void deploymentReceipt(Connection connection, DeploymentReceipt reply) {
                MapToolsClient.receipt(connection, reply);
            }

            @Override public void deploymentPage(Connection connection, DeploymentPage page) {
                MapToolsClient.page(connection, page);
            }

            @Override
            public void mapAdminResponse(MapAdminResponsePacket packet) {
                if (Minecraft.getInstance().screen instanceof MapManagementScreen host) host.accept(packet);
                else if (Minecraft.getInstance().screen instanceof DeploymentScreen deploy) deploy.accept(packet);
            }

            @Override
            public void openBackpackScreen() {
                ClientPacketHandler.handleOpenBackpackScreen();
            }

            @Override
            public void syncBackpackConfig(String configJson) {
                ClientPacketHandler.handleSyncBackpackConfig(configJson);
            }

            @Override
            public void syncAttachmentPreset(UUID sessionId, int bagId, String slot, String presetPayload,
                    String expectedGunId, ItemStack workingGun, int gunSlot) {
                ClientPacketHandler.handleSyncAttachmentPreset(sessionId, bagId, slot, presetPayload,
                        expectedGunId, workingGun, gunSlot);
            }

            @Override
            public void syncAttachmentCandidates(UUID sessionId, int bagId, String slot,
                    List<ItemStack> attachmentCandidates) {
                ClientPacketHandler.handleSyncAttachmentCandidates(sessionId, bagId, slot, attachmentCandidates);
            }

            @Override
            public void refitOperationResult(UUID sessionId, boolean success, boolean finished, Component message,
                    ItemStack workingGun, int gunSlot) {
                AttachmentRefitClientState.onOperationResult(sessionId, success, finished, message, workingGun, gunSlot);
            }

            @Override
            public boolean routeRefitMessage(Object channel, Object message) {
                return TaczRefitMessageRouter.route(channel, message);
            }

            @Override
            public void syncAttachmentCandidateChunk(UUID sessionId, int bagId, String slot,
                    int offset, int totalBytes, boolean complete, byte[] bytes) {
                AttachmentRefitClientState.onAttachmentCandidateChunk(sessionId, bagId, slot,
                        offset, totalBytes, complete, bytes);
            }

            @Override
            public Inventory resolveAttachmentRefitInventory(Inventory sourceInventory) {
                if (sourceInventory != null && sourceInventory.player instanceof LocalPlayer player) {
                    Inventory refitInventory = AttachmentRefitClientState.resolveRefitScreenInventory(player);
                    if (refitInventory != null) {
                        return refitInventory;
                    }
                }
                return sourceInventory;
            }

            @Override
            public void updateWeaponResult(boolean success, String code, String message) {
                ClientPacketHandler.handleUpdateWeaponResult(success, code, message);
            }

            @Override
            public void syncThrowableInventory(ItemStack[] stacks, int activeSlot) {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.player != null) {
                    ThrowableInventoryService.applyClientSync(minecraft.player, stacks, activeSlot);
                }
            }

            @Override
            public void voteDialog(String roomName, long voteId, String voteType, String initiatorName,
                    int requiredVotes, int totalVoters) {
                ClientPacketHandler.handleVoteDialog(
                        roomName,
                        voteId,
                        voteType,
                        initiatorName,
                        requiredVotes,
                        totalVoters);
            }

            @Override
            public boolean acceptsRoomList(net.minecraft.network.Connection source) {
                var current = Minecraft.getInstance().getConnection();
                return current != null && current.getConnection() == source && source.isConnected();
            }

            @Override
            public void roomListSync(long snapshotVersion, Map<RoomId, ? extends RoomSyncInfo> rooms) {
                ClientPacketHandler.handleRoomListSync(snapshotVersion, rooms);
            }

            @Override
            public void teamPlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
                ClientPacketHandler.handleTeamPlayerList(roomKey, rosterVersion, teamPlayers);
            }

            @Override
            public void roomPreviewRoster(String roomKey, int rosterVersion,
                    Map<String, List<PlayerInfo>> teamPlayers) {
                ClientPacketHandler.handleRoomPreviewRoster(roomKey, rosterVersion, teamPlayers);
            }

            @Override
            public void roomPlayerDelta(String roomKey, int rosterVersion,
                    List<RoomRosterDelta> updates) {
                ClientPacketHandler.handleRoomPlayerDelta(roomKey, rosterVersion, updates);
            }

            @Override
            public void popupNotice(Component title, Component message) {
                ClientPacketHandler.handlePopupNotice(title, message);
            }

            @Override
            public void deathCam(String killerName, int deathCamTicks, int respawnDelayTicks, float lockedYaw,
                    float lockedPitch) {
                ClientPacketHandler.handleDeathCam(killerName, deathCamTicks, respawnDelayTicks, lockedYaw, lockedPitch);
            }

            @Override
            public void damageDirection(RoomId roomId, float worldYaw) {
                DamageDirectionClient.receive(roomId, worldYaw);
            }

            @Override
            public void killFeed(String killerName, String victimName, ItemStack weaponStack, boolean blunder) {
                ClientPacketHandler.handleKillFeed(killerName, victimName, weaponStack, blunder);
            }

            @Override
            public void physicsMobRetain(int entityId, double x, double y, double z, float yRot, float xRot,
                    float yHeadRot, float yBodyRot, double motionX, double motionY, double motionZ) {
                ClientPacketHandler.handlePhysicsMobRetain(
                        entityId,
                        x,
                        y,
                        z,
                        yRot,
                        xRot,
                        yHeadRot,
                        yBodyRot,
                        motionX,
                        motionY,
                        motionZ);
            }

            @Override
            public void gamePhase(String phase, int remainingTicks, ModeRuntimeStateSnapshot roomView,
                                  String forcedWinnerTeam, MinimapArea minimap) {
                ClientPacketHandler.handleGamePhase(phase, remainingTicks, roomView, forcedWinnerTeam, minimap);
            }

            @Override
            public void countdown(int countdown, boolean blackout) {
                ClientPacketHandler.handleCountdown(countdown, blackout);
            }

            @Override
            public void scoreUpdate(Map<String, Integer> teamScores, int team1Score, int team2Score,
                    int gameTimeTicks) {
                ClientPacketHandler.handleScoreUpdate(teamScores, team1Score, team2Score, gameTimeTicks);
            }

            @Override
            public void combatMarkerConfig(float focusHalfAngleDegrees, int focusRequiredTicks,
                    double barMaxDistance, int barVisibleGraceTicks) {
                ClientPacketHandler.handleCombatMarkerConfig(
                        focusHalfAngleDegrees,
                        focusRequiredTicks,
                        barMaxDistance,
                        barVisibleGraceTicks);
            }

            @Override
            public void roomViewChanged(RoomViewContext previous, RoomViewContext next) {
                ClientPacketHandler.handleRoomViewChanged(previous, next);
            }

            @Override
            public void joinRoomResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
                ClientPacketHandler.handleJoinRoomResult(success, roomKey, reasonCode, reasonMessage);
            }

            @Override
            public void leaveRoomResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
                ClientPacketHandler.handleLeaveRoomResult(success, roomKey, reasonCode, reasonMessage);
            }
        });

        FpsmClientPacketBridge.install(new FpsmClientPacketBridge.Handler() {
            @Override
            public void openMapCreatorToolScreen(OpenMapCreatorToolScreenS2CPacket packet) {
                FpsmClientPacketHandler.handleOpenMapCreatorToolScreen(packet);
            }

            @Override
            public void openSpawnPointToolScreen(OpenSpawnPointToolScreenS2CPacket packet) {
                FpsmClientPacketHandler.handleOpenSpawnPointToolScreen(packet);
            }
        });
    }
}
