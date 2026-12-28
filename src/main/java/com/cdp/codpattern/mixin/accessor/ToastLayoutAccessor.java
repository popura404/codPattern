package com.cdp.codpattern.mixin.accessor;

import net.minecraft.client.gui.components.toasts.ToastComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(ToastComponent.class)
public interface ToastLayoutAccessor {
    @Accessor("visible") List<?> codpattern$visibleToasts();
}
