package com.cdp.codpattern.client.network;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.client.gui.screen.ModeRoomScreen;
import com.cdp.codpattern.network.match.JoinRoomPacket;
import com.cdp.codpattern.network.match.ModeRoomPacketFactory;
import com.cdp.codpattern.network.match.RoomTransferDecisionPacket;
import net.minecraft.client.Minecraft;

import java.util.UUID;

public final class ModeRoomClientPackets {
    private ModeRoomClientPackets() {
    }

    public static void subscribeRoomList() {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.subscribeRoomList());
    }

    public static void unsubscribeRoomList() {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.unsubscribeRoomList());
    }

    public static void joinRoom(String roomKey) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.joinRoom(roomKey));
    }

    public static UUID beginTransfer(String target) {
        UUID id = ClientRoomViews.beginJoin(target);
        ModNetworkChannel.sendToServer(new JoinRoomPacket(target, null, id));
        return id;
    }

    public static void transferReady(UUID id, RoomViewContext source, String target, boolean serverInitiated) {
        if (!ClientRoomViews.acceptTransferReady(id, source, target, serverInitiated)) {
            if (!ClientRoomViews.isPendingJoin(id, target)) sendTransferDecision(id, false);
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            cancelTransfer(id);
            return;
        }
        ModeRoomScreen screen;
        if (minecraft.screen instanceof ModeRoomScreen current && current.canDisplayTransfer(target)) {
            screen = current;
        } else {
            screen = new ModeRoomScreen(RoomId.decode(target).gameType(), minecraft.screen);
            minecraft.setScreen(screen);
            if (minecraft.screen != screen) {
                cancelTransfer(id);
                return;
            }
        }
        screen.transferReady(id, target);
    }

    public static void cancelTransfer(UUID id) {
        if (ClientRoomViews.cancelJoin(id)) sendTransferDecision(id, false);
    }

    public static boolean commitTransfer(UUID id, String target) {
        if (!ClientRoomViews.submitTransfer(id, target)) return false;
        sendTransferDecision(id, true);
        return true;
    }

    private static void sendTransferDecision(UUID id, boolean commit) {
        if (Minecraft.getInstance().getConnection() != null) {
            ModNetworkChannel.sendToServer(new RoomTransferDecisionPacket(id, commit));
        }
    }

    public static void leaveRoom() {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.leaveRoom());
    }

    public static void leaveRoom(RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.leaveRoom(context));
    }

    public static void selectTeam(String roomKey, String teamName) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.selectTeam(roomKey, teamName));
    }

    public static void selectTeam(String roomKey, String teamName, RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.selectTeam(roomKey, teamName, context));
    }

    public static void setReadyState(boolean ready) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.setReadyState(ready));
    }

    public static void setReadyState(boolean ready, RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.setReadyState(ready, context));
    }

    public static void voteStart() {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.voteStart());
    }

    public static void voteStart(RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.voteStart(context));
    }

    public static void voteEnd() {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.voteEnd());
    }

    public static void voteEnd(RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.voteEnd(context));
    }

    public static void respondToVote(long voteId, boolean accepted) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.voteResponse(voteId, accepted));
    }

    public static void respondToVote(long voteId, boolean accepted, RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.voteResponse(voteId, accepted, context));
    }

    public static void requestRoomPreviewRoster(String roomKey) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.requestRoomPreviewRoster(roomKey));
    }

    public static void requestRoomRosterResync() {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.requestRoomRosterResync());
    }

    public static void requestRoomRosterResync(RoomViewContext context) {
        ModNetworkChannel.sendToServer(ModeRoomPacketFactory.requestRoomRosterResync(context));
    }
}
