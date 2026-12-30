package com.cdp.codpattern.mixin.accessor;

import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the live title and action bar timers, including server overrides and clears. */
@Mixin(Gui.class)
public interface GuiMessageAccessor {
    @Accessor("overlayMessageString") Component codpattern$actionBar();
    @Accessor("overlayMessageTime") int codpattern$actionBarTicks();
    @Accessor("title") Component codpattern$title();
    @Accessor("subtitle") Component codpattern$subtitle();
    @Accessor("titleTime") int codpattern$titleTicks();
    @Accessor("titleFadeInTime") int codpattern$fadeIn();
    @Accessor("titleStayTime") int codpattern$stay();
    @Accessor("titleFadeOutTime") int codpattern$fadeOut();
}
