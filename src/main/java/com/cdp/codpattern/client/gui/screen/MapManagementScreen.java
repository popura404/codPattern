package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.client.gui.map.admin.MapAdminPresenter;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.client.input.MapToolKeyMappings;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.mc.MuiScreen;
import icyllis.modernui.mc.ScreenCallback;
import icyllis.modernui.mc.UIManager;
import icyllis.modernui.view.KeyEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** One native Modern UI fragment for the lifetime of one authorized management window. */
public final class MapManagementScreen extends Screen implements MuiScreen {
    private final ToolGrant grant;
    private final MapToolKeyMappings.CloseKey closeKey = new MapToolKeyMappings.CloseKey(ToolKind.MANAGEMENT);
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

    public MapManagementScreen(ToolGrant grant) {
        super(Component.translatable("screen.codpattern.map_admin.title"));
        this.grant = grant;
        presenter = new MapAdminPresenter(this::finish, this::active);
    }

    public ToolGrant grant() { return grant; }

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
        return !disposed && minecraft != null && minecraft.screen == this && MapToolsClient.active(grant);
    }

    public void accept(MapAdminResponsePacket response) {
        if (active()) presenter.accept(response);
    }

    @Override
    public void tick() {
        if (!minecraft.isWindowActive()) escapeHeld = false;
        if (active()) presenter.tick();
        else if (!MapToolsClient.expireInvalid(grant)) finish();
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
            MapToolsClient.close(grant);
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
    @Override public boolean mouseClicked(double x, double y, int button) {
        if (!closeKey.mouse(button, presenter.editing())) return false;
        requestBack();
        return true;
    }
    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) { return true; }
    @Override public boolean mouseScrolled(double x, double y, double delta) { return true; }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == KeyEvent.KEY_ESCAPE) {
            if (escapeHeld) return true;
            escapeHeld = true;
        } else if (closeKey.pressed(key, scanCode, presenter.editing())) {
            requestBack();
            return true;
        }
        UIManager.getInstance().onKeyPress(key, scanCode, modifiers);
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (key == KeyEvent.KEY_ESCAPE) escapeHeld = false;
        closeKey.released(key, scanCode);
        UIManager.getInstance().onKeyRelease(key, scanCode, modifiers);
        return true;
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return UIManager.getInstance().onCharTyped(character);
    }
}
