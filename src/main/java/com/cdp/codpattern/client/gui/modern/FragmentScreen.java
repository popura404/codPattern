package com.cdp.codpattern.client.gui.modern;

import icyllis.modernui.mc.MuiScreen;
import icyllis.modernui.mc.ScreenCallback;
import icyllis.modernui.mc.UIManager;
import icyllis.modernui.view.KeyEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Minecraft owns the window and game state. Modern UI owns the fragment tree and input dispatch. */
public abstract class FragmentScreen extends Screen implements MuiScreen {
    private final ScreenCallback callback = new ScreenCallback() {
        @Override public boolean isBackKey(int key, KeyEvent event) { return key == KeyEvent.KEY_ESCAPE; }
        @Override public boolean shouldClose() { onBackPressed(); return false; }
        @Override public boolean hasDefaultBackground() { return false; }
        @Override public boolean shouldBlurBackground() { return false; }
        @Override public boolean isPauseScreen() { return FragmentScreen.this.isPauseScreen(); }
    };
    private volatile long generation;
    private boolean attached;
    private boolean escapeHeld;

    protected FragmentScreen(Component title) {
        super(title);
    }

    protected final void onGameThread(Runnable action) {
        long token = generation;
        Minecraft.getInstance().execute(() -> {
            if (token == generation && attached && minecraft.screen == this) action.run();
        });
    }

    @Override protected void init() {
        super.init();
        attached = true;
        UIManager.getInstance().initScreen(this);
    }

    @Override public void removed() {
        if (attached) {
            attached = false;
            generation++;
            escapeHeld = false;
            UIManager.getInstance().removed(this);
        }
        super.removed();
    }

    @Override public Screen self() { return this; }
    @Override public ScreenCallback getCallback() { return callback; }
    @Override public Screen getPreviousScreen() { return null; }
    @Override public boolean isMenuScreen() { return false; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public void onBackPressed() { onGameThread(this::onClose); }

    @Override public void render(GuiGraphics graphics, int x, int y, float tick) {
        UiCanvas.finish();
        UIManager.getInstance().render(graphics, x, y, tick);
    }

    // Forge delivers pointer buttons and scroll directly to the UI manager.
    @Override public void mouseMoved(double x, double y) { UIManager.getInstance().onHoverMove(true); }
    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) { return true; }
    @Override public boolean mouseScrolled(double x, double y, double delta) { return true; }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == KeyEvent.KEY_ESCAPE) {
            if (escapeHeld) return true;
            escapeHeld = true;
        }
        UIManager.getInstance().onKeyPress(key, scanCode, modifiers);
        return true;
    }

    @Override public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (key == KeyEvent.KEY_ESCAPE) escapeHeld = false;
        UIManager.getInstance().onKeyRelease(key, scanCode, modifiers);
        return true;
    }

    @Override public boolean charTyped(char character, int modifiers) {
        return UIManager.getInstance().onCharTyped(character);
    }
}
