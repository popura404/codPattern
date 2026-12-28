package com.cdp.codpattern.mixin.accessor;

import net.minecraft.client.GuiMessage;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

@Mixin(ChatComponent.class)
public interface ChatLayoutAccessor {
    @Accessor("trimmedMessages") List<GuiMessage.Line> codpattern$lines();
    @Accessor("chatScrollbarPos") int codpattern$scrollOffset();
    @Invoker("getLineHeight") int codpattern$lineHeight();
}
