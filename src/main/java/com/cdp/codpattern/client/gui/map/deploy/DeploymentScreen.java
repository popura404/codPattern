package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.input.MapToolKeyMappings;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.mc.MuiScreen;
import icyllis.modernui.mc.ScreenCallback;
import icyllis.modernui.mc.UIManager;
import icyllis.modernui.view.KeyEvent;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Draws directly over Minecraft's live world. No background blur, pause or hand interaction. */
public final class DeploymentScreen extends Screen implements MuiScreen {
    private final DeploymentFragment fragment = new DeploymentFragment();
    private final ScreenCallback callback = new ScreenCallback() {
        @Override public boolean isBackKey(int key, KeyEvent event) { return false; }
        @Override public boolean shouldClose() { return false; }
        @Override public boolean hasDefaultBackground() { return false; }
        @Override public boolean shouldBlurBackground() { return false; }
        @Override public boolean isPauseScreen() { return false; }
    };
    private final ToolGrant grant;
    private final MapToolKeyMappings.CloseKey closeKey = new MapToolKeyMappings.CloseKey(ToolKind.DEPLOYMENT);
    private final DeploymentWorkspace workspace;
    private final DeploymentViewport viewport;
    private DeploymentPanel panel;
    private Language language;
    private ElementDraft displayed;
    private boolean closed, escapeHeld, tabHeld, saveHeld, released, suspended;
    private int actionHeld = -1;
    private int canvasWidth, canvasHeight;
    private double zoom, scale, unitX, unitY;

    public DeploymentScreen(ToolGrant grant) {
        this(grant, null);
    }

    public DeploymentScreen(ToolGrant grant, LegacyDeployment legacy) {
        super(Component.translatable("item.codpattern.map_deployment_tool"));
        this.grant = grant;
        workspace = new DeploymentWorkspace(grant,
                new MapCatalogController(MapSelectionModel.current(), ModNetworkChannel::sendToServer, false),
                MapToolsClient::read, System::currentTimeMillis);
        workspace.legacy(legacy);
        viewport = new DeploymentViewport(workspace);
    }

    private DeploymentScreen(DeploymentScreen previous) {
        super(previous.getTitle());
        grant = previous.grant;
        workspace = previous.workspace;
        viewport = previous.viewport;
    }

    void suspend() { suspended = true; }
    DeploymentScreen resume() { return new DeploymentScreen(this); }
    void abandon() {
        workspace.close();
        viewport.close();
    }

    public ToolGrant grant() { return grant; }

    /** Invoked after removed() has flushed drafts against the original grant and world. */
    public Component expiryNotice(Component reason) {
        if (workspace.memoryOnly()) return Component.translatable("screen.codpattern.deploy.reopen_memory", reason);
        if (workspace.dirty() || workspace.creation() != null)
            return Component.translatable("screen.codpattern.deploy.reopen_draft", reason);
        return reason;
    }
    public void bindingResult(String code) {
        if (!active()) return;
        workspace.bindingResult(code);
        panel.changed();
    }
    public DeploymentWorkspace workspace() { return workspace; }
    public DeploymentViewport viewport() { return viewport; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override public Screen self() { return this; }
    @Override public Fragment getFragment() { return fragment; }
    @Override public ScreenCallback getCallback() { return callback; }
    @Override public Screen getPreviousScreen() { return null; }
    @Override public boolean isMenuScreen() { return false; }
    @Override public void onBackPressed() {
        minecraft.execute(() -> { if (active()) onClose(); });
    }

    @Override protected void init() {
        var window = minecraft.getWindow();
        zoom = Math.max(.01, Math.min(window.getWidth() / 960d, window.getHeight() / 540d));
        canvasWidth = (int) Math.ceil(window.getWidth() / zoom);
        canvasHeight = (int) Math.ceil(window.getHeight() / zoom);
        scale = zoom / window.getGuiScale();
        unitX = window.getWidth() / (zoom * width);
        unitY = window.getHeight() / (zoom * height);
        if (panel == null) {
            panel = new DeploymentPanel(workspace, viewport, font, this::onClose);
            fragment.bind(input -> minecraft.execute(() -> {
                if (active() && released && minecraft.isWindowActive()) panel.accept(input);
            }));
            viewport.open();
            workspace.refresh();
        }
        viewport.cancel();
        panel.resize(canvasWidth, canvasHeight);
        UIManager.getInstance().initScreen(this);
    }

    private boolean active() { return !closed && minecraft != null && minecraft.screen == this && MapToolsClient.active(grant); }

    public void accept(MapAdminResponsePacket response) {
        if (!active()) return;
        workspace.accept(response);
        if (workspace.needsLegacyChoice()) panel.legacyChoice(workspace.legacyCreator());
        panel.changed();
    }

    public void snapshot(long request, RoomId room, DeploymentSnapshot data, String error) {
        if (active() && workspace.receive(request, room, data, error)) {
            if (workspace.resizing()) viewport.tool("select");
            else if (workspace.beginPlacement()) viewport.tool("place");
            else if (!workspace.editable() && !"measure".equals(viewport.tool())) viewport.tool("select");
            panel.changed();
        }
    }

    @Override public void tick() {
        if (!active() || workspace.finish()) {
            if (!closed && minecraft.screen == this && !MapToolsClient.expireInvalid(grant)) minecraft.setScreen(null);
            return;
        }
        if (!minecraft.isWindowActive()) {
            saveHeld = tabHeld = escapeHeld = released = false;
            actionHeld = -1;
            panel.cancel();
            viewport.cancel();
        }
        else if (!released) {
            long handle = minecraft.getWindow().getWindow();
            released = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_RELEASE
                    && GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_RELEASE;
        }
        boolean loading = workspace.loading();
        workspace.tick();
        if (displayed != workspace.elements()) {
            displayed = workspace.elements();
            viewport.cancel();
            if (displayed != null) {
                if (workspace.resizing()) viewport.tool("select");
                else if (workspace.beginPlacement()) viewport.tool("place");
                else if (!workspace.editable() && !"measure".equals(viewport.tool())) viewport.tool("select");
            }
            panel.changed();
        }
        if (language != Language.getInstance() || loading != workspace.loading()) {
            language = Language.getInstance();
            panel.changed();
        }
        viewport.tick(panel.capturing() || !minecraft.isWindowActive());
        panel.tick();
    }

    @Override public void render(GuiGraphics graphics, int mx, int my, float partial) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.scale((float) scale, (float) scale, 1);
            double x = mx * unitX, y = my * unitY;
            boolean covered = panel.covers(x, y);
            viewport.render(graphics, covered ? -1 : x, covered ? -1 : y, partial);
            panel.render(graphics, fragment, (float) zoom);
        } finally {
            pose.popPose();
        }
        UiCanvas.flush();
        UIManager.getInstance().render(graphics, mx, my, partial);
    }

    @Override public void mouseMoved(double x, double y) {
        UIManager.getInstance().onHoverMove(true);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (!active() || !released) return true;
        if (closeKey.mouse(button, panel.typing())) onClose();
        else if (panel.click(x * unitX, y * unitY, button)) viewport.cancel();
        else viewport.press(x * unitX, y * unitY, button);
        return true;
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        double mx = x * unitX, my = y * unitY;
        if (!panel.drag(mx)) {
            if (panel.covers(mx, my)) viewport.cancel();
            viewport.drag(mx, my, button);
        }
        return true;
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        double mx = x * unitX, my = y * unitY;
        if (panel.covers(mx, my)) viewport.cancel();
        panel.cancel();
        viewport.release(mx, my, button);
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double delta) {
        if (!panel.scroll(x * unitX, y * unitY, delta)) viewport.scroll(x * unitX, y * unitY, delta);
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_S && hasControlDown()) {
            if (!saveHeld) panel.submit();
            saveHeld = true;
            panel.changed();
        } else if (closeKey.pressed(key, scan, panel.typing())) onClose();
        else if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (!escapeHeld) onClose();
            escapeHeld = true;
        } else if (panel.typing()) {
            if (!panel.commitKey(key)) UIManager.getInstance().onKeyPress(key, scan, modifiers);
        } else if (key == GLFW.GLFW_KEY_TAB) {
            if (!tabHeld) panel.toggle();
            tabHeld = true;
        } else if (!panel.capturing()) {
            if (hasControlDown() && (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_Y)
                    || key == GLFW.GLFW_KEY_DELETE) {
                if (actionHeld != key) {
                    if (key == GLFW.GLFW_KEY_DELETE) workspace.delete(workspace.selected());
                    else if (key == GLFW.GLFW_KEY_Z) workspace.undo();
                    else workspace.redo();
                    panel.changed();
                }
                actionHeld = key;
            } else viewport.key(key);
        }
        return true;
    }

    @Override public boolean keyReleased(int key, int scan, int modifiers) {
        closeKey.released(key, scan);
        if (key == GLFW.GLFW_KEY_ESCAPE) escapeHeld = false;
        if (key == GLFW.GLFW_KEY_TAB) tabHeld = false;
        if (key == GLFW.GLFW_KEY_S) saveHeld = false;
        if (key == actionHeld) actionHeld = -1;
        if (panel.typing()) UIManager.getInstance().onKeyRelease(key, scan, modifiers);
        viewport.keyUp(key);
        return true;
    }

    @Override public boolean charTyped(char character, int modifiers) {
        return panel.typing() && UIManager.getInstance().onCharTyped(character);
    }

    @Override public void onClose() {
        if (closed || panel.back() || viewport.back()) return;
        if (!panel.guardExit()) minecraft.setScreen(null);
    }

    @Override public void removed() {
        if (closed) return;
        closed = true;
        fragment.release();
        try {
            if (!suspended) workspace.close();
            if (panel != null) panel.close();
        } finally {
            try {
                displayed = null;
                DeploymentComponents.release();
                if (suspended) viewport.suspend();
                else viewport.close();
            } finally {
                if (!suspended) MapToolsClient.close(grant);
                UIManager.getInstance().removed(this);
                super.removed();
            }
        }
    }
}
