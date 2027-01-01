package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A non-pausing, input-owning screen. No attack, use-item or tool event escapes into the world. */
final class DeploymentPickScreen extends Screen {
    private final DeploymentContentPages.Page page;
    private CameraType previous;
    private String error = "";

    DeploymentPickScreen(DeploymentContentPages.Page page) {
        super(Component.translatable("screen.codpattern.deploy.page_pick"));
        this.page = page;
    }

    @Override protected void init() {
        if (previous == null) previous = minecraft.options.getCameraType();
        minecraft.options.setCameraType(CameraType.FIRST_PERSON);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { page.cancel(); }
    @Override public void removed() {
        if (previous != null) minecraft.options.setCameraType(previous);
        previous = null;
        super.removed();
    }

    void feedback(String failure) { error = failure; }

    private DeploymentPicking.Hit hit(double x, double y) {
        var camera = minecraft.gameRenderer.getMainCamera();
        var ray = camera.getNearPlane().getPointOnPlane((float) (2 * x / width - 1), (float) (1 - 2 * y / height));
        return DeploymentPicking.trace(minecraft.level, minecraft.player.getEyePosition(), ray);
    }

    @Override public void render(GuiGraphics graphics, int x, int y, float partialTick) {
        if (minecraft.player == null || !page.active()) return;
        var hit = hit(x, y);
        graphics.fill(0, height - 38, width, height, 0xc0101419);
        graphics.drawCenteredString(font, title, width / 2, height - 30, 0xfff0d893);
        String message = !error.isEmpty() ? DeploymentReview.reason(error)
                : hit.valid() ? hit.block().toShortString() : DeploymentReview.reason(hit.error());
        graphics.drawCenteredString(font, message, width / 2, height - 16, 0xffefefef);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && minecraft.player != null && page.active()) {
            minecraft.player.turn(dx * 2, dy * 2);
            error = "";
        }
        return true;
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button != 0 && button != 1 || minecraft.player == null || !page.active()) return true;
        var hit = hit(x, y);
        error = hit.error();
        if (hit.valid()) page.click(this, hit, button == 0, hasShiftDown());
        return true;
    }
}
