package com.cdp.codpattern.verification;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.tdm.TdmModeModule;

import java.util.List;

/** Install the two bundled modes in an isolated test process. */
public final class MainOnlyVerificationBootstrap {
    private MainOnlyVerificationBootstrap() {
    }

    public static List<String> install() {
        ModeModules.contribute(TdmModeModule.INSTANCE);
        ModeModules.freeze();
        return GameModeRegistry.orderedDefinitions().stream()
                .map(definition -> definition.gameType())
                .toList();
    }
}
