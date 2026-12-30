package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.client.gui.modern.ActionControl;
import com.cdp.codpattern.client.gui.screen.BackpackMenuScreen;
import com.cdp.codpattern.client.gui.screen.RenameBackpackScreen;
import com.cdp.codpattern.client.gui.screen.match.LobbySounds;
import com.cdp.codpattern.config.backpack.BackpackNameHelper;
import com.cdp.codpattern.network.CloneBackpackPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.IntConsumer;

public final class BackpackContextMenuCoordinator {
    private static final int WIDTH = 108, ROW = 24;
    private List<ActionControl> actions = List.of();

    public List<ActionControl> actions() { return actions; }
    public boolean isVisible() { return !actions.isEmpty(); }
    public boolean contains(double x, double y) { return actions.stream().anyMatch(a -> a.isMouseOver(x, y)); }
    public void hide() { actions = List.of(); }

    public void show(BackpackMenuScreen parent, int id, String name, int mouseX, int mouseY, int width, int height,
                     Runnable beforeShow, IntConsumer delete) {
        beforeShow.run();
        parent.focusControl(null);
        int x = Math.min(mouseX, width - WIDTH);
        int y = Math.min(mouseY, height - ROW * 3);
        actions = List.of(
                row(x, y, "rename", BackpackUi.INK, () -> Minecraft.getInstance().setScreen(
                        new RenameBackpackScreen(parent, id, BackpackNameHelper.isGeneratedName(name) ? "" : name))),
                row(x, y + ROW, "clone", BackpackUi.INK, () -> ModNetworkChannel.sendToServer(new CloneBackpackPacket(id))),
                row(x, y + ROW * 2, "delete", 0xFFFFA39A, () -> delete.accept(id)));
        LobbySounds.select();
    }

    private ActionControl row(int x, int y, String key, int color, Runnable action) {
        return new ActionControl(x, y, WIDTH, ROW, Component.translatable("screen.codpattern.backpack.context." + key),
                b -> { hide(); action.run(); }) {
            @Override public int textColor() { return color; }
        };
    }
}
