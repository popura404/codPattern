package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.RenameBackpackPacket;
import icyllis.modernui.view.KeyEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RenameBackpackScreen extends RoomDialogScreen {
    private final BackpackMenuScreen parent;
    private final int backpackId;

    public RenameBackpackScreen(BackpackMenuScreen parent, int backpackId, String currentName) {
        super(Component.translatable("screen.codpattern.rename_backpack.header", backpackId),
                Component.translatable("screen.codpattern.rename_backpack.prompt"), Component.empty(),
                ActionDialogFragment.Kind.RENAME, currentName == null ? "" : currentName);
        this.parent = parent;
        this.backpackId = backpackId;
    }

    @Override
    protected void confirm(String name) {
        if (name.isEmpty()) return;
        ModNetworkChannel.sendToServer(new RenameBackpackPacket(backpackId, name));
        onClose();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        // Modern UI normally consumes the first Escape to clear EditText focus.
        if (key == KeyEvent.KEY_ESCAPE) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override public Screen getPreviousScreen() { return parent; }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
