package com.cdp.codpattern.app.backpack.service;

import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfigRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** Runs with ordinary files and the actual filter repository. Pass --measure for the optional timed comparison. */
public final class KitFilterBatchCompatTest {
    private KitFilterBatchCompatTest() {}

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("cdp-kit-filter-");
        Path first = root.resolve("world-a/filter.json"), second = root.resolve("world-b/filter.json");
        try {
            var base = WeaponFilterConfigRepository.loadOrCreate(first);
            base.setThrowablesEnabled(false);
            base.setAmmunitionPerMagazineMultiple(3);
            WeaponFilterConfigRepository.save(base);
            var other = WeaponFilterConfigRepository.loadOrCreate(second);
            other.setAmmunitionPerMagazineMultiple(11);
            WeaponFilterConfigRepository.save(other);
            long before = WeaponFilterConfigRepository.revision();
            KitFilter.inBatch(() -> {
                var filter = KitFilter.load(first);
                require(!filter.throwablesEnabled() && filter.ammoMultiple() == 3, "wrong world A rules");
                for (int player = 1; player < 16; player++) {
                    require(KitFilter.load(first) == filter, "one prepared filter per batch");
                }
            });
            require(WeaponFilterConfigRepository.revision() == before + 1, "16 equipment lookups should read once");
            KitFilter.inBatch(() -> {
                var filter = KitFilter.load(first);
                KitFilter.inBatch(() -> require(KitFilter.load(second).ammoMultiple() == 11, "nested world B"));
                require(KitFilter.load(first).ammoMultiple() == 3, "nested operation changed original rules");
                require(KitFilter.load(second).throwablesEnabled(), "world switch reused A");
                require(!KitFilter.load(first).throwablesEnabled(), "world switch reused B");
                var edit = WeaponFilterConfigRepository.getConfig();
                edit.setThrowablesEnabled(true);
                edit.setAmmunitionPerMagazineMultiple(-1);
                require(!filter.throwablesEnabled() && filter.ammoMultiple() == 3, "snapshot followed mutable source");
                WeaponFilterConfigRepository.save(edit);
                var changed = KitFilter.load(first);
                require(changed.throwablesEnabled() && changed.ammoMultiple() == 0, "save did not invalidate old rules");
                WeaponFilterConfigRepository.clear();
                require(KitFilter.load(first) != changed, "server reset retained snapshot");
            });

            String valid = Files.readString(first);
            KitFilter.inBatch(() -> {
                var current = KitFilter.load(first);
                replace(first, "{broken");
                require(KitFilter.load(first) == current, "the operation must use one consistent snapshot");
                expectParseFailure(() -> WeaponFilterConfigRepository.loadOrCreate(first));
                expectParseFailure(() -> KitFilter.load(first));
                replace(first, valid);
                require(KitFilter.load(first).throwablesEnabled(), "failure cached past repair");
            });
            try {
                KitFilter.inBatch(() -> {
                    KitFilter.load(first);
                    throw new IllegalArgumentException("injected");
                });
                throw new AssertionError("batch swallowed delivery failure");
            } catch (IllegalArgumentException expected) {
                require("injected".equals(expected.getMessage()), "unexpected batch failure");
            }
            replace(first, "{broken");
            expectParseFailure(() -> KitFilter.load(first));
            require(Files.readString(first).equals("{broken"), "corrupt filter overwritten");
            Files.delete(first);
            KitFilter.inBatch(() -> require(KitFilter.load(first).ammoMultiple() == 6, "deleted config must be recreated"));
            replace(first, "{\"ammunitionPerMagazineMultiple\":9}");
            KitFilter.inBatch(() -> require(KitFilter.load(first).ammoMultiple() == 9, "manual edit not applied next batch"));
            if (Arrays.asList(args).contains("--measure")) measure(first);
            System.out.println("PASS equipment filter batch reuse, path isolation, reload, failure, recovery and cleanup");
        } finally {
            WeaponFilterConfigRepository.clear();
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void expectParseFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("invalid filter silently reused");
        } catch (WeaponFilterConfigRepository.RepositoryException failure) {
            require(failure.getOperation() == WeaponFilterConfigRepository.Operation.PARSE, "lost parse feedback");
        }
    }

    private static void replace(Path file, String value) {
        try {
            Files.writeString(file, value);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void measure(Path path) throws IOException {
        for (int round = 0; round <= 3; round++) {
            for (boolean batched : new boolean[]{false, true}) {
                int[] parses = {0};
                // On an existing normalized file, each real read and parse publishes a new configuration object.
                WeaponFilterConfig[] last = {WeaponFilterConfigRepository.getConfig()};
                Runnable lookup = () -> {
                    for (int player = 0; player < 16; player++) {
                        int multiple = batched ? KitFilter.load(path).ammoMultiple()
                                : WeaponFilterConfigRepository.loadOrCreate(path).getAmmunitionPerMagazineMultiple();
                        require(multiple == 9, "incorrect equipment configuration");
                        var current = WeaponFilterConfigRepository.getConfig();
                        if (current != last[0]) parses[0]++;
                        last[0] = current;
                    }
                };
                long[] batches = new long[20];
                for (int i = 0; i < batches.length; i++) {
                    long start = System.nanoTime();
                    if (batched) KitFilter.inBatch(lookup);
                    else lookup.run();
                    batches[i] = System.nanoTime() - start;
                }
                require(parses[0] == batches.length * (batched ? 1 : 16), "wrong parse count");
                if (round == 0) continue;
                Arrays.sort(batches);
                System.out.printf(Locale.ROOT, "KIT_FILTER round=%d batched=%b fileBytes=%d batches=20 players=16 "
                                + "readsAndParses=%d meanBatchMs=%.3f p95BatchMs=%.3f maxBatchMs=%.3f%n",
                        round, batched, Files.size(path), parses[0], Arrays.stream(batches).average().orElseThrow() / 1e6,
                        batches[18] / 1e6, batches[19] / 1e6);
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
