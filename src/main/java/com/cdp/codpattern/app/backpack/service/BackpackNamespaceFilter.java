package com.cdp.codpattern.app.backpack.service;

import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

public final class BackpackNamespaceFilter {
    private BackpackNamespaceFilter() {
    }

    public static boolean isBlocked(WeaponFilterConfig filterConfig, ItemStack stack, ResourceLocation ignoredFallbackItemId) {
        if (filterConfig == null || stack == null || stack.isEmpty() || !TaczGatewayProvider.gateway().isGun(stack)) {
            return false;
        }
        // Rules refer to the TaCZ gun ID, never the shared registry item.
        return TaczGatewayProvider.gateway().resolveGunId(stack)
                .map(ResourceLocation::tryParse)
                .filter(id -> ResourceBlocklist.matches(id, filterConfig.getBlockedItemNamespaces(),
                        filterConfig.getBlockedWeaponIds()))
                .isPresent();
    }
}
