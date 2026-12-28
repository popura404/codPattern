package com.cdp.codpattern.mixin.accessor;

import net.minecraft.client.gui.components.toasts.Toast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.components.toasts.ToastComponent$ToastInstance")
public interface ToastEntryAccessor {
    @Accessor("toast") Toast codpattern$toast();
    @Accessor("index") int codpattern$firstSlot();
    @Accessor("slotCount") int codpattern$slots();
}
