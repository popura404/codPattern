package com.cdp.codpattern.mixin.client;

import com.cdp.codpattern.client.compat.ModernUiCompatibility;
import net.minecraft.server.packs.PathPackResources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(PathPackResources.class)
abstract class ModernUiFontLicenseMixin {
    // Remap both the synthetic method and tryBuild through the 1.20.1 refmap.
    // Only the logical identifier changes. The IoSupplier still reads the signed OFL.txt.
    @ModifyArg(
            method = "lambda$listPath$5(Ljava/nio/file/Path;Ljava/lang/String;Lnet/minecraft/server/packs/PackResources$ResourceOutput;Ljava/nio/file/Path;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/resources/ResourceLocation;tryBuild(Ljava/lang/String;Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;"),
            index = 1, require = 1, allow = 1)
    private static String codpattern$fontLicensePath(String namespace, String path) {
        return ModernUiCompatibility.resourcePath(namespace, path);
    }
}
