package com.cdp.codpattern.client.extension;

import net.minecraft.client.gui.components.Tooltip;
import org.jetbrains.annotations.Nullable;

/** Optional client presentation of the room's existing start-vote action. */
@FunctionalInterface
public interface StartVotePresentationRule {
    Result evaluate(Context context);

    record Context(String gameType, String roomKey, boolean coreActive) {}

    /** With replaceTooltip set, a null tooltip clears the previous hint. */
    record Result(boolean allows, boolean replaceTooltip, @Nullable Tooltip tooltip) {
        public static final Result UNCHANGED = new Result(true, false, null);

        public static Result withTooltip(boolean allows, @Nullable Tooltip tooltip) {
            return new Result(allows, true, tooltip);
        }
    }
}
