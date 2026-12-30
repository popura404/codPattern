package com.cdp.codpattern.client.gui.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class NoticePopupScreen extends RoomDialogScreen {
    private final Screen parent;

    public NoticePopupScreen(Screen parent, Component title, Component message) {
        super(title == null ? Component.translatable("screen.codpattern.popup.title") : title,
                message == null ? Component.empty() : message, Component.empty(), ActionDialogFragment.Kind.NOTICE, "");
        this.parent = parent;
    }

    public Screen parentScreen() { return parent; }
    @Override public Screen getPreviousScreen() { return parent; }
    @Override protected void confirm(String ignored) { onClose(); }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
