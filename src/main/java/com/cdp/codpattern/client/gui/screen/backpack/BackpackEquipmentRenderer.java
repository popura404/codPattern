package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.compat.lrtactical.LrTacticalClientApi;
import com.cdp.codpattern.compat.lrtactical.LrTacticalGatewayProvider;
import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.compat.tacz.client.RefitPreviewCamera;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.util.RenderDistance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

public final class BackpackEquipmentRenderer {
    private static final float REFIT_FOV = (float) Math.toRadians(30);

    // The canvas clips its own display list. Minecraft's item renderer draws into the same framebuffer
    // between canvas batches, so only those model draws need a matching GL scissor.
    private record PixelClip(int left, int top, int right, int bottom) {}
    private static PixelClip modelClip;

    public static void clipped(GuiGraphics g, int left, int top, int right, int bottom, Runnable draw) {
        var matrix = g.pose().last().pose();
        double scale = Minecraft.getInstance().getWindow().getGuiScale();
        // Lists and preview columns use axis-aligned scales and translations.
        int l = (int) Math.round((matrix.m00() * left + matrix.m30()) * scale);
        int r = (int) Math.round((matrix.m00() * right + matrix.m30()) * scale);
        int t = (int) Math.round((matrix.m11() * top + matrix.m31()) * scale);
        int b = (int) Math.round((matrix.m11() * bottom + matrix.m31()) * scale);
        var previous = modelClip;
        if (previous != null) {
            l = Math.max(l, previous.left);
            t = Math.max(t, previous.top);
            r = Math.min(r, previous.right);
            b = Math.min(b, previous.bottom);
        }
        UiCanvas.of(g).clipLocal(left, top, right, bottom);
        modelClip = new PixelClip(l, t, r, b);
        try {
            draw.run();
        } finally {
            modelClip = previous;
            UiCanvas.of(g).disableScissor();
        }
    }

    private static void beginModel(GuiGraphics graphics) {
        UiCanvas.flush();
        graphics.flush();
        if (modelClip != null) {
            int y = Minecraft.getInstance().getWindow().getHeight() - modelClip.bottom;
            RenderSystem.enableScissor(modelClip.left, y, Math.max(0, modelClip.right - modelClip.left),
                    Math.max(0, modelClip.bottom - modelClip.top));
        }
    }

    private static void endModel() {
        if (modelClip != null) RenderSystem.disableScissor();
    }

    public static void renderItemIcon(GuiGraphics graphics, ItemStack stack) {
        beginModel(graphics);
        try {
            graphics.renderItem(stack, 0, 0);
        } finally {
            endModel();
        }
    }

    private BackpackEquipmentRenderer() {
    }

    public static Component displayName(ItemStack stack) {
        return stack.isEmpty() ? Component.translatable("screen.codpattern.backpack.tooltip.empty") : stack.getHoverName();
    }

    public static Component category(ItemStack stack) {
        if (TaczClientApi.isGun(stack)) {
            return TaczGatewayProvider.gateway().resolveGunType(stack)
                    .map(type -> Component.translatableWithFallback("tacz.type." + type + ".name", type))
                    .orElseGet(Component::empty);
        }
        if (LrTacticalGatewayProvider.gateway().isMeleeWeapon(stack)) {
            return Component.translatable("lrtactical.type.melee.name");
        }
        if (LrTacticalGatewayProvider.gateway().isThrowableStack(stack)) {
            return Component.translatable("screen.codpattern.weapon.throwable");
        }
        return Component.empty();
    }

    public static Component origin(ItemStack stack) {
        Component name = TaczClientApi.isGun(stack)
                ? TaczClientApi.getGunPackName(stack)
                : LrTacticalClientApi.getLrItemPackName(stack);
        return name == null ? Component.empty() : name.plainCopy();
    }

    public static void renderCardIcon(GuiGraphics graphics, ItemStack stack, int x, int y, int width,
                                      int height, int artPercent, int labelBand) {
        int artWidth = BackpackUi.centeredExtent(Math.round(width * artPercent / 100f), width);
        renderIcon(graphics, stack, x + (width - artWidth) / 2, y + labelBand, artWidth, height - 2 * labelBand);
    }

    public static void renderIcon(GuiGraphics graphics, ItemStack stack, int x, int y, int width, int height) {
        if (stack.isEmpty() || width <= 0 || height <= 0) {
            return;
        }
        ResourceLocation hud = TaczClientApi.isGun(stack) ? TaczClientApi.getGunHudTexture(stack) : null;
        PoseStack pose = graphics.pose();
        if (hud != null && !MissingTextureAtlasSprite.getLocation().equals(hud)) {
            // TaCZ's complete 3:1 HUD canvas stays centered, including transparent pixels.
            int iconHeight = Math.max(1, BackpackUi.centeredExtent(Math.min(width / 3, height), height));
            int iconWidth = Math.min(width, iconHeight * 3);
            int left = x + (width - iconWidth) / 2;
            int top = y + (height - iconHeight) / 2;
            UiCanvas.of(graphics).blit(hud, left, top, 0, 0, iconWidth, iconHeight, iconWidth, iconHeight);
            return;
        }

        int size = Math.min(width, height);
        pose.pushPose();
        try {
            pose.translate(x + (width - size) / 2f, y + (height - size) / 2f, 0);
            pose.scale(size / 16f, size / 16f, 1);
            renderItemIcon(graphics, stack);
        } finally {
            pose.popPose();
        }
    }

    public static void renderModel(GuiGraphics graphics, ItemStack stack, int x, int y, int width, int height) {
        if (stack.isEmpty() || width <= 0 || height <= 0) return;
        beginModel(graphics);
        PoseStack pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x + width / 2f, y + height / 2f, 160);
            renderCenteredModel(graphics, pose, stack, width, height, RefitPreviewCamera.Pose.OVERVIEW);
        } finally {
            pose.popPose();
            // The item mesh writes depth above GUI widgets. Start subsequent labels and controls with clean depth.
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            endModel();
        }
    }

    static void renderRefitModel(GuiGraphics graphics, ItemStack stack, int x, int y, int width, int height,
                                 RefitPreviewCamera.Pose camera) {
        if (stack.isEmpty() || width <= 0 || height <= 0) return;
        UiCanvas.flush();
        graphics.flush();
        // Capture the actual stage after the refit screen and backpack canvas applied their UI scales.
        Matrix4f canvas = graphics.pose().last().pose();
        Vector3f topLeft = canvas.transformPosition(x, y, 0, new Vector3f());
        Vector3f bottomRight = canvas.transformPosition(x + width, y + height, 0, new Vector3f());
        Matrix4f guiProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting guiSorting = RenderSystem.getVertexSorting();
        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            Matrix4f guiToClip = new Matrix4f(guiProjection).mul(RenderSystem.getModelViewMatrix());
            guiToClip.transformProject(topLeft);
            guiToClip.transformProject(bottomRight);
            // The stage frames the camera. During a close-up the gun can extend behind adjacent controls.
            float distance = (float) (height * .5 / Math.tan(REFIT_FOV * .5));
            Matrix4f projection = new Matrix4f()
                    .translation((topLeft.x + bottomRight.x) * .5f, (topLeft.y + bottomRight.y) * .5f, 0)
                    .scale((bottomRight.x - topLeft.x) * .5f, (bottomRight.y - topLeft.y) * .5f, 1)
                    .perspective(REFIT_FOV, (float) width / height, distance * .02f, distance * 12);
            modelView.setIdentity();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(projection, VertexSorting.DISTANCE_TO_ORIGIN);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            PoseStack item = new PoseStack();
            item.translate(0, 0, -distance);
            renderCenteredModel(graphics, item, stack, width, height, camera);
        } finally {
            // Depth written by the 3D model must never occlude widgets drawn with GUI projection.
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.setProjectionMatrix(guiProjection, guiSorting);
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void renderCenteredModel(GuiGraphics graphics, PoseStack pose, ItemStack stack,
                                            int width, int height, RefitPreviewCamera.Pose camera) {
        Minecraft mc = Minecraft.getInstance();
        // FIXED uses the pack's item-frame origin and 3D mesh, including equipped attachments.
        float yaw = 18;
        float roll = 4;
        float scale;
        if (TaczClientApi.isGun(stack)) {
            float length = 3.8f;
            var display = TimelessAPI.getGunDisplay(stack).orElse(null);
            if (display != null && display.getGunModel() != null) {
                var bones = display.getGunModel().getIndexBones();
                var origin = bones.get("fixed");
                var muzzle = bones.get("muzzle_flash");
                // Packs can face either direction in an item frame. Keep the camera on the same side.
                if (origin != null && origin.getRotation() != null) {
                    yaw += 270 - origin.getRotation().get(1);
                }
                if (origin != null && muzzle != null) {
                    var fixedScale = display.getTransform().getScale().getFixed();
                    float halfLength = Math.abs(muzzle.getPivot().get(2) - origin.getPivot().get(2));
                    length = Math.max(1f, halfLength / 8f * (fixedScale == null ? 1f : fixedScale.z()));
                }
            }
            scale = Math.min(width * 0.91f / length, height * 1.16f);
            RenderDistance.markGuiRenderTimestamp();
        } else if (LrTacticalGatewayProvider.gateway().isThrowableStack(stack)) {
            scale = Math.min(width, height) * 1.10f;
        } else {
            scale = Math.min(width * 0.62f, height * 0.85f);
            if (LrTacticalGatewayProvider.gateway().isMeleeWeapon(stack)) {
                roll = -84;
                scale = Math.min(width * .67f, height * .94f);
            }
        }

        try {
            pose.scale(scale, -scale, scale);
            var rollRotation = Axis.ZP.rotationDegrees(roll);
            var pitchRotation = Axis.XP.rotationDegrees(12);
            var yawRotation = Axis.YP.rotationDegrees(yaw);
            if (camera == RefitPreviewCamera.Pose.OVERVIEW) {
                pose.mulPose(rollRotation);
                pose.mulPose(pitchRotation);
                pose.mulPose(yawRotation);
            } else {
                camera.apply(pose, rollRotation.mul(pitchRotation).mul(yawRotation));
            }
            Lighting.setupForFlatItems();
            mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY, pose, graphics.bufferSource(), mc.level, 0);
            graphics.flush();
        } finally {
            Lighting.setupFor3DItems();
        }
    }
}
