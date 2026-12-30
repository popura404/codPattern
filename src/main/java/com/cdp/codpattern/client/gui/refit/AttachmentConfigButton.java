package com.cdp.codpattern.client.gui.refit;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.client.refit.AttachmentRefitClientState;
import com.cdp.codpattern.network.RequestAttachmentPresetPacket;
import net.minecraft.client.gui.screens.Screen;

public final class AttachmentConfigButton {
    private AttachmentConfigButton() {}

    public static void open(int bagId, String slot, String requestedGunId, Screen parent) {
        if (AttachmentRefitClientState.prepareOpenRequest(bagId, slot, requestedGunId, parent)) {
            try {
                ModNetworkChannel.sendToServer(new RequestAttachmentPresetPacket(
                        AttachmentRefitClientState.getSessionId(), bagId, slot));
            } catch (RuntimeException failure) {
                AttachmentRefitClientState.onRequestSendFailed(failure);
            }
        }
    }
}
