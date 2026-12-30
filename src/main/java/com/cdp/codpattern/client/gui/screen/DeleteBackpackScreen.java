package com.cdp.codpattern.client.gui.screen;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.network.chat.Component;

final class DeleteBackpackScreen extends RoomDialogScreen {
    private final BooleanConsumer callback;

    DeleteBackpackScreen(BooleanConsumer callback, Component title, Component message) {
        super(title, message, Component.empty(), ActionDialogFragment.Kind.DELETE, "");
        this.callback = callback;
    }

    @Override protected void confirm(String ignored) { callback.accept(true); }
    @Override public void onClose() { callback.accept(false); }
}
