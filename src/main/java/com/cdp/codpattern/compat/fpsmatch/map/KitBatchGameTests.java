package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.backpack.service.KitFilter;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfigRepository;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.online;
import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.player;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class KitBatchGameTests {
    private KitBatchGameTests() {}

    @GameTest(template = "empty", batch = "kit_filter")
    public static void roundStartAndRespawnsShareOneFilterPerDelivery(GameTestHelper helper) throws Exception {
        var members = List.of(player(helper), player(helper), player(helper));
        Map<Field, Object> previous = new HashMap<>();
        for (Field field : WeaponFilterConfigRepository.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || Modifier.isFinal(field.getModifiers())) continue;
            field.setAccessible(true);
            previous.put(field, field.get(null));
        }
        var dir = Files.createTempDirectory("cdp-kit-batch-");
        var path = dir.resolve("filter.json");
        var delivered = new HashMap<UUID, Integer>();
        Consumer<ServerPlayer> give = member -> delivered.merge(member.getUUID(),
                KitFilter.load(path).ammoMultiple(), Integer::sum);
        try {
            for (var player : members) online(player, true);
            WeaponFilterConfigRepository.loadOrCreate(path);
            var coordinator = new CodTdmRoundLifecycleCoordinator(new CodTdmRoundLifecycleMapPortAdapter(
                    () -> members, List::of, List::of, p -> p != members.get(2), give, give, p -> {}, p -> {}));
            long before = WeaponFilterConfigRepository.revision();
            coordinator.teleportAllPlayersToSpawn();
            coordinator.giveAllPlayersKitsSilently();
            helper.assertTrue(delivered.equals(Map.of(members.get(0).getUUID(), 6, members.get(1).getUUID(), 6))
                    && WeaponFilterConfigRepository.revision() == before + 1,
                    "opening must skip the unusable spawn and share one read");
            Files.writeString(path, "{\"ammunitionPerMagazineMultiple\":2}");
            coordinator.giveAllPlayersKits();
            helper.assertTrue(delivered.equals(Map.of(members.get(0).getUUID(), 8, members.get(1).getUUID(), 8))
                    && WeaponFilterConfigRepository.revision() == before + 2,
                    "the next delivery must apply edits exactly once per eligible player");
            var state = new CodTdmPlayerRuntimeState();
            var respawns = new CodTdmRespawnRuntime(state, helper::getLevel, p -> true, p -> true, give,
                    () -> 1, () -> 5);
            members.forEach(p -> state.respawnTimers().put(p.getUUID(), 1));
            respawns.tickRespawn();
            respawns.tickRespawn();
            helper.assertTrue(delivered.equals(Map.of(members.get(0).getUUID(), 10, members.get(1).getUUID(), 10,
                    members.get(2).getUUID(), 2)) && WeaponFilterConfigRepository.revision() == before + 3,
                    "three simultaneous respawns require exactly one new read and no repeated delivery");
            helper.succeed();
        } finally {
            for (var player : members) online(player, false);
            for (var entry : previous.entrySet()) entry.getKey().set(null, entry.getValue());
            Files.deleteIfExists(path);
            Files.deleteIfExists(dir);
        }
    }
}
