package com.cdp.codpattern.mixin.client;

import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class DeploymentCameraMixin {
    @Shadow private boolean detached;
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "setup", at = @At("RETURN"))
    private void codpattern$applyEditorPose(BlockGetter level, Entity entity, boolean detached, boolean reverse,
                                           float partialTick, CallbackInfo ci) {
        var editor = DeploymentCamera.current();
        if (editor != null && Minecraft.getInstance().gameRenderer.getMainCamera() == (Object) this) {
            setRotation(editor.yaw(), editor.pitch());
            setPosition(editor.position());
            this.detached = editor.detached();
        }
    }
}
