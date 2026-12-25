package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public final class FpsMatchMapRegistry {
    private FpsMatchMapRegistry() {
    }

    public static Optional<BaseMap> findByName(String gameType, String mapName) {
        if (!FPSMCore.initialized() || mapName == null || mapName.isBlank()) {
            return Optional.empty();
        }
        return FPSMCore.getInstance().getMapByTypeWithName(canonicalGameType(gameType), mapName);
    }

    /** Legacy callers supplied no mode. Probe the exact registration key once per mode, in registry order. */
    public static Stream<BaseMap> namedMaps(String mapName) {
        if (!FPSMCore.initialized() || mapName == null || mapName.isBlank()) return Stream.empty();
        var core = FPSMCore.getInstance();
        return core.getGameTypes().stream().map(FpsMatchMapRegistry::canonicalGameType).distinct()
                .flatMap(type -> core.getMapByTypeWithName(type, mapName).stream());
    }

    public static List<BaseMap> listMaps(String gameType) {
        if (!FPSMCore.initialized()) return List.of();
        return FPSMCore.getInstance()
                .getAllMaps()
                .getOrDefault(canonicalGameType(gameType), List.of());
    }

    public static void register(String gameType, BaseMap map) {
        if (map == null) {
            return;
        }
        FPSMCore.getInstance().registerMap(canonicalGameType(gameType), map);
    }

    private static String canonicalGameType(String gameType) {
        return GameModeRegistry.canonicalize(gameType);
    }
}
