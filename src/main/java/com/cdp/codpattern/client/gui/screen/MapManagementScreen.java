package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.map.admin.MapAdminPresenter;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.mc.MuiScreen;
import icyllis.modernui.mc.ScreenCallback;
import icyllis.modernui.mc.UIManager;
import icyllis.modernui.view.KeyEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;

/** One native Modern UI fragment for the lifetime of one authorized management window. */
public final class MapManagementScreen extends Screen implements MuiScreen {
    private final LocalPlayer owner;
    private final ClientLevel world;
    private final InteractionHand hand;
    private final MapAdminPresenter presenter;
    private final ScreenCallback callback = new ScreenCallback() {
        @Override public boolean isBackKey(int key, KeyEvent event) { return key == KeyEvent.KEY_ESCAPE; }
        @Override public boolean shouldClose() { requestBack(); return false; }
        @Override public boolean hasDefaultBackground() { return false; }
        @Override public boolean shouldBlurBackground() { return false; }
        @Override public boolean isPauseScreen() { return false; }
    };
    private boolean opened;
    private boolean disposed;
    private boolean escapeHeld;

    private MapManagementScreen(LocalPlayer owner, ClientLevel world, InteractionHand hand) {
        super(Component.translatable("screen.codpattern.map_admin.title"));
        this.owner = owner;
        this.world = world;
        this.hand = hand;
        presenter = new MapAdminPresenter(this::finish, this::active);
    }

    /** The legacy server acknowledgement has no hand field. Ignore it if its context is gone. */
    public static void openFromTool() {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (mc.screen != null || player == null || mc.level == null || !player.isAlive()
                || mc.getConnection() == null || !mc.getConnection().getConnection().isConnected()) return;
        for (var hand : InteractionHand.values()) {
            if (player.getItemInHand(hand).is(FPSMItemRegister.MAP_MANAGEMENT_TOOL.get())) {
                mc.setScreen(new MapManagementScreen(player, mc.level, hand));
                return;
            }
        }
    }

    @Override
    protected void init() {
        super.init();
        UIManager.getInstance().initScreen(this);
        if (!opened) {
            opened = true;
            presenter.open();
        }
    }

    private boolean active() {
        return !disposed && minecraft != null && minecraft.screen == this && minecraft.player == owner && minecraft.level == world
                && owner.isAlive() && owner.connection.getConnection().isConnected()
                && owner.getItemInHand(hand).is(FPSMItemRegister.MAP_MANAGEMENT_TOOL.get());
    }

    public void accept(MapAdminResponsePacket response) {
        if (active()) presenter.accept(response);
    }

    @Override
    public void tick() {
        if (!minecraft.isWindowActive()) escapeHeld = false;
        if (active()) presenter.tick();
        else finish();
    }

    private void finish() {
        if (!disposed && minecraft.screen == this) minecraft.setScreen(null);
    }

    private void requestBack() {
        Minecraft.getInstance().execute(() -> {
            if (active()) presenter.back();
        });
    }

    @Override public Screen self() { return this; }
    @Override public Fragment getFragment() { return presenter.fragment(); }
    @Override public ScreenCallback getCallback() { return callback; }
    @Override public Screen getPreviousScreen() { return null; }
    @Override public boolean isMenuScreen() { return false; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public void onClose() { requestBack(); }
    @Override public void onBackPressed() { requestBack(); }

    @Override
    public void removed() {
        if (disposed) return;
        disposed = true;
        try {
            presenter.dispose();
        } finally {
            UIManager.getInstance().removed(this);
            super.removed();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        UIManager.getInstance().render(graphics, mouseX, mouseY, partialTick);
    }

    // Modern UI's Forge hooks already dispatch clicks and scroll in physical pixels.
    @Override public void mouseMoved(double x, double y) { UIManager.getInstance().onHoverMove(true); }
    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) { return true; }
    @Override public boolean mouseScrolled(double x, double y, double delta) { return true; }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == KeyEvent.KEY_ESCAPE) {
            if (escapeHeld) return true;
            escapeHeld = true;
        }
        UIManager.getInstance().onKeyPress(key, scanCode, modifiers);
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (key == KeyEvent.KEY_ESCAPE) escapeHeld = false;
        UIManager.getInstance().onKeyRelease(key, scanCode, modifiers);
        return true;
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return UIManager.getInstance().onCharTyped(character);
    }
}
