package com.cdp.codpattern.adapter.forge.network;

import com.cdp.codpattern.network.map.*;
import net.minecraftforge.network.NetworkDirection;

final class DeploymentPacketRegistrar {
    private DeploymentPacketRegistrar() {}

    static void register() {
        var channel = ModNetworkChannel.CHANNEL;
        channel.messageBuilder(MapToolRequest.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(MapToolRequest::encode).decoder(MapToolRequest::decode)
                .consumerMainThread(MapToolRequest::handle).add();
        channel.messageBuilder(MapToolReply.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(MapToolReply::encode).decoder(MapToolReply::decode)
                .consumerMainThread(MapToolReply::handle).add();
        channel.messageBuilder(DeploymentPage.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(DeploymentPage::encode).decoder(DeploymentPage::decode)
                .consumerMainThread(DeploymentPage::handle).add();
        channel.messageBuilder(CreateDeployment.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(CreateDeployment::encode).decoder(CreateDeployment::decode)
                .consumerMainThread(CreateDeployment::handle).add();
        channel.messageBuilder(DeploymentReceipt.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_CLIENT)
                .encoder(DeploymentReceipt::encode).decoder(DeploymentReceipt::decode)
                .consumerMainThread(DeploymentReceipt::handle).add();
        channel.messageBuilder(DeploymentUpload.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(DeploymentUpload::encode).decoder(DeploymentUpload::decode)
                .consumerMainThread(DeploymentUpload::handle).add();
        channel.messageBuilder(LegacyToolBinding.class, ModNetworkChannel.nextMessageId(), NetworkDirection.PLAY_TO_SERVER)
                .encoder(LegacyToolBinding::encode).decoder(LegacyToolBinding::decode)
                .consumerMainThread(LegacyToolBinding::handle).add();
    }
}
