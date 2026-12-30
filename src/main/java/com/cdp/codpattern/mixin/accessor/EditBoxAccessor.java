package com.cdp.codpattern.mixin.accessor;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.function.BiFunction;

/** Read the widget's live selection and scroll state without mirroring keyboard or IME edits. */
@Mixin(EditBox.class)
public interface EditBoxAccessor {
    @Accessor("displayPos") int codpattern$displayPos();
    @Accessor("highlightPos") int codpattern$highlightPos();
    @Accessor("maxLength") int codpattern$maxLength();
    @Accessor("frame") int codpattern$frame();
    @Accessor("bordered") boolean codpattern$bordered();
    @Accessor("isEditable") boolean codpattern$editable();
    @Accessor("textColor") int codpattern$textColor();
    @Accessor("textColorUneditable") int codpattern$textColorUneditable();
    @Accessor("hint") Component codpattern$hint();
    @Accessor("suggestion") String codpattern$suggestion();
    @Accessor("formatter") BiFunction<String, Integer, FormattedCharSequence> codpattern$formatter();
}
