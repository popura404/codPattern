package com.phasetranscrystal.fpsmatch.common.item.tool;

import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import net.minecraft.world.InteractionHand;

import java.util.Objects;
import java.util.function.BiConsumer;

/** Physical-client hook for item prediction. The server authenticates the correlated request separately. */
public final class MapToolUseBridge {
    private static volatile BiConsumer<ToolKind, ToolSource> request;

    private MapToolUseBridge() { }

    public static void install(BiConsumer<ToolKind, ToolSource> receiver) {
        request = Objects.requireNonNull(receiver);
    }

    static void use(ToolKind kind, InteractionHand hand) {
        var receiver = request;
        if (receiver != null) receiver.accept(kind, ToolSource.of(hand));
    }
}
