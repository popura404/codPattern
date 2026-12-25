package com.cdp.codpattern.mixin.client;

import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public abstract class DeploymentRendererMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void codpattern$advanceCamera(float partial, long endTime, PoseStack stack, CallbackInfo ci) {
        var editor = DeploymentCamera.current();
        if (editor != null) editor.frame(System.nanoTime());
    }

    // Modify the frame's own matrix so RenderSystem and LevelRenderer receive identical projections.
    @ModifyArg(method = "renderLevel", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/GameRenderer;resetProjectionMatrix(Lorg/joml/Matrix4f;)V"), index = 0)
    private Matrix4f codpattern$worldProjection(Matrix4f matrix) {
        var editor = DeploymentCamera.current();
        return editor == null ? matrix : editor.applyProjection(matrix);
    }

    @ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareCullFrustum(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;Lorg/joml/Matrix4f;)V"), index = 2)
    private Matrix4f codpattern$cullingProjection(Matrix4f matrix) {
        var editor = DeploymentCamera.current();
        return editor == null ? matrix : editor.applyProjection(matrix);
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void codpattern$hideHands(PoseStack stack, Camera camera, float partial, CallbackInfo ci) {
        if (DeploymentCamera.current() != null) ci.cancel();
    }

    @Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void codpattern$hidePlayerTarget(CallbackInfoReturnable<Boolean> ci) {
        if (DeploymentCamera.current() != null) ci.setReturnValue(false);
    }
}
