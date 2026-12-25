package com.cdp.codpattern.app.backpack.service;

import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;
import java.util.function.Predicate;

public final class BackpackNamespaceFilter {
    private BackpackNamespaceFilter() {
    }

    public static boolean isBlocked(WeaponFilterConfig filterConfig, ItemStack stack, ResourceLocation ignoredFallbackItemId) {
        return filterConfig != null && gunId(stack)
                .filter(id -> ResourceBlocklist.matches(id, filterConfig.getBlockedItemNamespaces(),
                        filterConfig.getBlockedWeaponIds()))
                .isPresent();
    }

    /** Rebuild once per catalog load so replacement and in-place configuration changes are picked up. */
    public static Predicate<ItemStack> snapshotBlockedWeapons(WeaponFilterConfig filterConfig) {
        if (filterConfig == null) return stack -> false;
        var blocked = snapshotBlockedIds(filterConfig);
        return stack -> gunId(stack).filter(blocked).isPresent();
    }

    static Predicate<ResourceLocation> snapshotBlockedIds(WeaponFilterConfig filterConfig) {
        return ResourceBlocklist.snapshot(filterConfig.getBlockedItemNamespaces(), filterConfig.getBlockedWeaponIds());
    }

    // Rules refer to the TaCZ gun ID, never the shared registry item.
    private static Optional<ResourceLocation> gunId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        return TaczGatewayProvider.gateway().resolveGunId(stack).map(ResourceLocation::tryParse);
    }
}
