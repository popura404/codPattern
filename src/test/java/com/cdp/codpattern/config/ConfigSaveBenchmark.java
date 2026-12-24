package com.cdp.codpattern.config;

import com.cdp.codpattern.config.backpack.BackpackConfigRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Opt-in comparison of synchronous explicit saves. Run against either revision's main classes. */
public final class ConfigSaveBenchmark {
    private ConfigSaveBenchmark() {}

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory(Path.of("build"), "config-write-");
        Path file = dir.resolve("backpack.json");
        try {
            var config = BackpackConfigRepository.loadOrCreate(file);
            for (int i = 0; i < 16; i++) config.getOrCreatePlayerData("fixture-" + i);
            var player = config.getPlayerData().get("fixture-0");
            for (int round = 0; round <= 3; round++) {
                long[] times = new long[100];
                for (int i = 0; i < times.length; i++) {
                    long start = System.nanoTime();
                    if (!BackpackConfigRepository.renameBackpack(player, 1, (i & 1) == 0 ? "Alpha" : "Bravo")) {
                        throw new AssertionError("missing backpack");
                    }
                    times[i] = System.nanoTime() - start;
                }
                if (!Files.readString(file).contains("Bravo")) throw new AssertionError("missing write");
                if (round == 0) continue;
                Arrays.sort(times);
                System.out.printf(Locale.ROOT, "CONFIG_WRITE round=%d players=16 n=100 bytes=%d "
                                + "mean_ms=%.3f p95_ms=%.3f p99_ms=%.3f max_ms=%.3f%n",
                        round, Files.size(file), Arrays.stream(times).average().orElseThrow() / 1e6,
                        times[94] / 1e6, times[98] / 1e6, times[99] / 1e6);
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }
}
