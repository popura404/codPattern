package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.client.input.MapToolKeyMappings;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Draws directly over Minecraft's live world. No background blur, pause or hand interaction. */
public final class DeploymentScreen extends Screen {
    private final ToolGrant grant;
    private final MapToolKeyMappings.CloseKey closeKey = new MapToolKeyMappings.CloseKey(ToolKind.DEPLOYMENT);
    private final DeploymentWorkspace workspace;
    private DeploymentPanel panel;
    private Language language;
    private boolean closed, escapeHeld, released;
    private int canvasWidth, canvasHeight;
    private double scale, unitX, unitY;

    public DeploymentScreen(ToolGrant grant) {
        super(Component.translatable("item.codpattern.map_deployment_tool"));
        this.grant = grant;
        workspace = new DeploymentWorkspace(grant,
                new MapCatalogController(MapSelectionModel.current(), ModNetworkChannel::sendToServer, false),
                MapToolsClient::read, System::currentTimeMillis);
    }

    public ToolGrant grant() { return grant; }
    public DeploymentWorkspace workspace() { return workspace; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override protected void init() {
        var window = minecraft.getWindow();
        double zoom = Math.min(window.getWidth() / 960d, window.getHeight() / 540d);
        canvasWidth = (int) Math.ceil(window.getWidth() / zoom);
        canvasHeight = (int) Math.ceil(window.getHeight() / zoom);
        scale = zoom / window.getGuiScale();
        unitX = window.getWidth() / (zoom * width);
        unitY = window.getHeight() / (zoom * height);
        if (panel == null) {
            panel = new DeploymentPanel(workspace, font, this::onClose);
            workspace.refresh();
        }
        panel.resize(canvasWidth, canvasHeight);
    }

    private boolean active() { return !closed && minecraft != null && minecraft.screen == this && MapToolsClient.active(grant); }

    public void accept(MapAdminResponsePacket response) {
        if (!active()) return;
        workspace.accept(response);
        panel.changed();
    }

    public void snapshot(long request, RoomId room, DeploymentSnapshot data, String error) {
        if (active() && workspace.receive(request, room, data, error)) panel.changed();
    }

    @Override public void tick() {
        if (!active()) {
            if (!closed && minecraft.screen == this) minecraft.setScreen(null);
            return;
        }
        if (!minecraft.isWindowActive()) escapeHeld = released = false;
        else if (!released) {
            long handle = minecraft.getWindow().getWindow();
            released = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_RELEASE
                    && GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_RELEASE;
        }
        boolean loading = workspace.loading();
        workspace.tick();
        if (language != Language.getInstance() || loading != workspace.loading()) {
            language = Language.getInstance();
            panel.changed();
        }
        panel.tick();
    }

    @Override public void render(GuiGraphics graphics, int mx, int my, float partial) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.scale((float) scale, (float) scale, 1);
            panel.render(graphics, (int) (mx * unitX), (int) (my * unitY), partial);
        } finally {
            pose.popPose();
        }
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (!active() || !released) return true;
        if (closeKey.mouse(button, panel.typing())) onClose();
        else panel.click(x * unitX, y * unitY, button);
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double delta) {
        panel.scroll(x * unitX, y * unitY, delta);
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (closeKey.pressed(key, scan, panel.typing())) onClose();
        else if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (!escapeHeld) onClose();
            escapeHeld = true;
        } else panel.key(key, scan, modifiers);
        return true;
    }

    @Override public boolean keyReleased(int key, int scan, int modifiers) {
        closeKey.released(key, scan);
        if (key == GLFW.GLFW_KEY_ESCAPE) escapeHeld = false;
        return true;
    }

    @Override public boolean charTyped(char character, int modifiers) {
        return panel.character(character, modifiers);
    }

    @Override public void onClose() {
        if (!closed && !panel.back()) minecraft.setScreen(null);
    }

    @Override public void removed() {
        if (closed) return;
        closed = true;
        MapToolsClient.close(grant);
        super.removed();
    }
}
