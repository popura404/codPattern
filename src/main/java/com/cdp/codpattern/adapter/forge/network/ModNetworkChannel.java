package com.cdp.codpattern.adapter.forge.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ModNetworkChannel {
    private static final String PROTOCOL_VERSION = "26";
    static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("codpattern", "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    private static int packetId = 0;

    private ModNetworkChannel() {
    }

    public static int nextMessageId() {
        return packetId++;
    }

    public static SimpleChannel channel() {
        return CHANNEL;
    }

    public static void register() {
        BackpackPacketRegistrar.register();
        ThrowablePacketRegistrar.register();
        RefitPacketRegistrar.register();
        ModeRoomPacketRegistrar.registerInitialRoomPackets();
        ModeRoomPacketRegistrar.registerRoomFeedbackPackets();
        ModeRuntimePacketRegistrar.register();
        ModeRoomPacketRegistrar.registerLateRoomPackets();
        FpsmPacketRegistrar.register();
        MapAdminPacketRegistrar.register();
        ModeRuntimePacketRegistrar.registerDamageDirection();
        CHANNEL.messageBuilder(com.cdp.codpattern.network.match.RoomViewChangePacket.class, nextMessageId(),
                        net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT)
                .encoder(com.cdp.codpattern.network.match.RoomViewChangePacket::encode)
                .decoder(com.cdp.codpattern.network.match.RoomViewChangePacket::decode)
                .consumerMainThread(com.cdp.codpattern.network.match.RoomViewChangePacket::handle)
                .add();
        ModeRoomPacketRegistrar.registerRoomTransferPackets();
        DeploymentPacketRegistrar.register();
        DeploymentChannel.register();
    }

    public static <MSG> void sendToServer(MSG message) {
        CHANNEL.sendToServer(message);
    }

    public static <MSG> void sendToPlayer(MSG message, ServerPlayer player) {
        if (message instanceof com.cdp.codpattern.network.match.RoomViewPacket payload) {
            var scoped = payload.forViewer(player);
            if (scoped != null) com.cdp.codpattern.app.match.service.ServerRoomViews.deliver(player, scoped.frame(),
                    () -> CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), scoped));
            return;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
    }
}
