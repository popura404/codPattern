package com.cdp.codpattern.adapter.forge.network;

import com.cdp.codpattern.app.match.runtime.network.ModeNetworkPacketContributions;
import com.cdp.codpattern.app.match.runtime.network.ModeNetworkPacketSlots;
import com.phasetranscrystal.fpsmatch.common.packet.AddAreaDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.AddPointDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.RemoveDebugDataByPrefixS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.ToolInteractionC2SPacket;
import net.minecraftforge.network.NetworkDirection;

final class FpsmPacketRegistrar {
    private FpsmPacketRegistrar() {
    }

    static void register() {
        ModNetworkChannel.CHANNEL.messageBuilder(ToolInteractionC2SPacket.class, ModNetworkChannel.nextMessageId(),
                        NetworkDirection.PLAY_TO_SERVER)
                .decoder(ToolInteractionC2SPacket::decode)
                .encoder(ToolInteractionC2SPacket::encode)
                .consumerMainThread(ToolInteractionC2SPacket::handle)
                .add();

        // Protocol 26 retires the direct legacy mutation packets without shifting unrelated IDs.
        ModNetworkChannel.nextMessageId();
        ModNetworkChannel.nextMessageId();

        ModeNetworkPacketContributions.registerOrReserve(
                ModeNetworkPacketSlots.FPSM_MODE_TOOL_ACTION,
                ModNetworkChannel::nextMessageId);

        ModNetworkChannel.CHANNEL.messageBuilder(AddAreaDataS2CPacket.class, ModNetworkChannel.nextMessageId(),
                        NetworkDirection.PLAY_TO_CLIENT)
                .decoder(AddAreaDataS2CPacket::decode)
                .encoder(AddAreaDataS2CPacket::encode)
                .consumerMainThread(AddAreaDataS2CPacket::handle)
                .add();

        ModNetworkChannel.CHANNEL.messageBuilder(AddPointDataS2CPacket.class, ModNetworkChannel.nextMessageId(),
                        NetworkDirection.PLAY_TO_CLIENT)
                .decoder(AddPointDataS2CPacket::decode)
                .encoder(AddPointDataS2CPacket::encode)
                .consumerMainThread(AddPointDataS2CPacket::handle)
                .add();

        ModNetworkChannel.CHANNEL.messageBuilder(RemoveDebugDataByPrefixS2CPacket.class, ModNetworkChannel.nextMessageId(),
                        NetworkDirection.PLAY_TO_CLIENT)
                .decoder(RemoveDebugDataByPrefixS2CPacket::decode)
                .encoder(RemoveDebugDataByPrefixS2CPacket::encode)
                .consumerMainThread(RemoveDebugDataByPrefixS2CPacket::handle)
                .add();

        // Legacy screens now open through the same grant as the deployment tool.
        ModNetworkChannel.nextMessageId();
        ModNetworkChannel.nextMessageId();

        ModeNetworkPacketContributions.registerOrReserve(
                ModeNetworkPacketSlots.FPSM_MODE_TOOL_SCREEN,
                ModNetworkChannel::nextMessageId);
    }
}
