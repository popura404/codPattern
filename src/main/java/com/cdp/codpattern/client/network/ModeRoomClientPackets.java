package com.cdp.codpattern.client.network;

import com.cdp.codpattern.app.match.model.RoomViewContext;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.match.ModeRoomPacketFactory;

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
