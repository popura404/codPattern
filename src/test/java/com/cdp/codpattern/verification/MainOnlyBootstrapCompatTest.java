package com.cdp.codpattern.verification;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.GameModeRuntimeRegistry;
import com.cdp.codpattern.app.match.editor.ModeMapEditorSchemaRegistry;
import com.cdp.codpattern.app.match.model.ClientModePresentationRegistry;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;

import java.util.List;

public final class MainOnlyBootstrapCompatTest {
    private MainOnlyBootstrapCompatTest() {
    }

    public static void main(String[] args) throws ClassNotFoundException {
        require("codpattern".equals(CodPatternConstants.MOD_ID),
                "main-owned mod identity must retain the existing namespace");
        ClassLoader loader = MainOnlyBootstrapCompatTest.class.getClassLoader();
        Class.forName("com.cdp.codpattern.CodPattern", false, loader);
        for (String className : List.of(
                "com.cdp.codpattern.app.zombies.bootstrap.ZombiesBootstrap",
                "com.cdp.codpattern.app.zombies.model.ZombiesGameModeDefinitions",
                "com.cdp.codpattern.compat.fpsmatch.map.zombies.ZombiesRuntimeProvider")) {
            require(loader.getResource(className.replace('.', '/') + ".class") == null,
                    "addon implementation leaked into the main-only classpath: " + className);
        }

        List<String> definitions = MainOnlyVerificationBootstrap.install();
        DeploymentCatalogChecks.verify();
        DeploymentTransportChecks.verify();
        require(definitions.equals(List.of(BuiltInGameModes.FRONTLINE, BuiltInGameModes.TEAM_DEATHMATCH)),
                "fresh main-only bootstrap must install exactly Frontline then Team Deathmatch: " + definitions);
        require(BuiltInGameModes.FRONTLINE.equals(
                        GameModeRegistry.canonicalize(BuiltInGameModes.LEGACY_CDP_TDM)),
                "Frontline legacy alias must remain available in the main-only bootstrap");
        require(BuiltInGameModes.TEAM_DEATHMATCH.equals(
                        GameModeRegistry.canonicalize(BuiltInGameModes.LEGACY_CDP_TACTICAL_TDM)),
                "Team Deathmatch legacy alias must remain available in the main-only bootstrap");

        List<String> runtimeProviders = GameModeRuntimeRegistry.providers().stream()
                .map(provider -> provider.gameType())
                .toList();
        require(runtimeProviders.equals(definitions),
                "main-only runtime providers must match the two installed definitions: " + runtimeProviders);
        List<String> persistenceProviders = ModeMapPersistenceRegistry.providers().stream()
                .map(provider -> provider.gameType())
                .toList();
        require(persistenceProviders.equals(definitions),
                "main-only persistence providers must match the two installed definitions: "
                        + persistenceProviders);

        for (String gameType : definitions) {
            require(ModeMapEditorSchemaRegistry.find(gameType).isPresent(),
                    "missing main-only editor schema for " + gameType);
            require(ClientModePresentationRegistry.find(gameType).isPresent(),
                    "missing main-only client presentation for " + gameType);
        }

        require(GameModeRegistry.findDefinition(BuiltInGameModes.ZOMBIES).isEmpty(),
                "fresh main-only bootstrap must not inherit a Zombies definition");
        require(GameModeRuntimeRegistry.find(BuiltInGameModes.ZOMBIES).isEmpty(),
                "fresh main-only bootstrap must not inherit a Zombies runtime provider");
        require(ModeMapPersistenceRegistry.find(BuiltInGameModes.ZOMBIES).isEmpty(),
                "fresh main-only bootstrap must not inherit a Zombies persistence provider");
        require(ModeMapEditorSchemaRegistry.find(BuiltInGameModes.ZOMBIES).isEmpty(),
                "fresh main-only bootstrap must not inherit a Zombies editor schema");
        require(ClientModePresentationRegistry.find(BuiltInGameModes.ZOMBIES).isEmpty(),
                "fresh main-only bootstrap must not inherit a Zombies client presentation");

        System.out.println("PASS main-only bootstrap");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
