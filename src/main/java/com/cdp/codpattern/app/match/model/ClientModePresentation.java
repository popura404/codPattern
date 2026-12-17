package com.cdp.codpattern.app.match.model;

import com.cdp.codpattern.CodPatternConstants;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

public record ClientModePresentation(
        ResourceLocation previewTexture,
        int textureWidth,
        int textureHeight,
        int accentColor,
        String descriptionKey,
        String overlayStyle
) {
    public static final ResourceLocation SHARED_PREVIEW = ResourceLocation.fromNamespaceAndPath(
            CodPatternConstants.MOD_ID, "textures/gui/modes/shared_preview.jpg");
    private static final ResourceLocation LEGACY_SHARED_PREVIEW = ResourceLocation.fromNamespaceAndPath(
            CodPatternConstants.MOD_ID, "textures/gui/modes/shared_preview.png");

    public ClientModePresentation {
        // Released Hardpoint versions register the old CDP path. Leave addon-owned textures alone.
        if (LEGACY_SHARED_PREVIEW.equals(previewTexture)) previewTexture = SHARED_PREVIEW;
        Objects.requireNonNull(descriptionKey, "descriptionKey");
        overlayStyle = overlayStyle == null ? "" : overlayStyle;
    }

    /** Compatibility constructor for legacy main-namespace path-only presentations. */
    public ClientModePresentation(
            String previewTexturePath,
            int textureWidth,
            int textureHeight,
            int accentColor,
            String descriptionKey,
            String overlayStyle
    ) {
        this(
                previewTexturePath == null || previewTexturePath.isBlank()
                        ? null
                        : ResourceLocation.fromNamespaceAndPath(CodPatternConstants.MOD_ID, previewTexturePath),
                textureWidth,
                textureHeight,
                accentColor,
                descriptionKey,
                overlayStyle);
    }
}
