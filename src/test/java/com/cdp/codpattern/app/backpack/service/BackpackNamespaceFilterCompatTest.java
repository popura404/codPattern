package com.cdp.codpattern.app.backpack.service;

import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public final class BackpackNamespaceFilterCompatTest {
    public static void main(String[] args) {
        var config = new WeaponFilterConfig();
        config.setBlockedItemNamespaces(List.of("pack"));
        config.setBlockedWeaponIds(List.of("extra:rifle"));
        config.getBlockedItemNamespaces().add("  OtHeR  ");
        config.getBlockedWeaponIds().add("  EXTRA:SMG  ");
        config.getBlockedWeaponIds().add(null);
        var blocked = BackpackNamespaceFilter.snapshotBlockedIds(config);
        for (String key : List.of("pack:rifle", "other:pistol", "extra:rifle", "extra:smg", "extra:pistol", "pack2:rifle")) {
            var id = ResourceLocation.tryParse(key);
            boolean single = ResourceBlocklist.matches(id, config.getBlockedItemNamespaces(), config.getBlockedWeaponIds());
            check(blocked.test(id) == single, "catalog and live checks disagree for " + key);
        }

        var rifle = ResourceLocation.fromNamespaceAndPath("extra", "rifle");
        var pistol = ResourceLocation.fromNamespaceAndPath("extra", "pistol");
        config.getBlockedWeaponIds().clear();
        config.getBlockedWeaponIds().add("extra:pistol");
        var next = BackpackNamespaceFilter.snapshotBlockedIds(config);
        check(blocked.test(rifle) && !blocked.test(pistol) && !next.test(rifle) && next.test(pistol),
                "in-place changes affect only the next catalog");
        check(!BackpackNamespaceFilter.isBlocked(config, ItemStack.EMPTY, pistol)
                && !BackpackNamespaceFilter.snapshotBlockedWeapons(config).test(ItemStack.EMPTY)
                && !BackpackNamespaceFilter.snapshotBlockedWeapons(null).test(null),
                "missing gun IDs never fall back to the registry item");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
