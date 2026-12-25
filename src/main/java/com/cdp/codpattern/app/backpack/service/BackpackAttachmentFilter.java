package com.cdp.codpattern.app.backpack.service;

import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

public final class BackpackAttachmentFilter {
    private BackpackAttachmentFilter() {
    }

    public static boolean isAttachmentBlocked(WeaponFilterConfig filterConfig, ItemStack attachmentStack) {
        return filterConfig != null && attachmentId(attachmentStack)
                .filter(id -> ResourceBlocklist.matches(id, filterConfig.getBlockedAttachmentNamespaces(),
                        filterConfig.getBlockedAttachmentIds()))
                .isPresent();
    }

    /** Capture one batch of rules. A later sync must see changes to the mutable configuration. */
    public static Predicate<ItemStack> snapshotBlockedAttachments(WeaponFilterConfig filterConfig) {
        if (filterConfig == null) return stack -> false;
        var blocked = snapshotBlockedIds(filterConfig);
        return stack -> attachmentId(stack).filter(blocked).isPresent();
    }

    private static Predicate<ResourceLocation> snapshotBlockedIds(WeaponFilterConfig filterConfig) {
        return ResourceBlocklist.snapshot(filterConfig.getBlockedAttachmentNamespaces(), filterConfig.getBlockedAttachmentIds());
    }

    private static Optional<ResourceLocation> attachmentId(ItemStack stack) {
        return TaczGatewayProvider.gateway().resolveAttachmentId(stack).map(ResourceLocation::tryParse);
    }

    public static Optional<ResourceLocation> findFirstBlockedInstalledAttachmentId(WeaponFilterConfig filterConfig,
            ItemStack gunStack) {
        if (filterConfig == null) return Optional.empty();
        return TaczGatewayProvider.gateway().resolveInstalledAttachmentIds(gunStack).stream()
                .map(ResourceLocation::tryParse)
                .filter(Objects::nonNull)
                .filter(snapshotBlockedIds(filterConfig))
                .findFirst();
    }

    public static boolean removeBlockedInstalledAttachments(WeaponFilterConfig filterConfig, ItemStack gunStack) {
        return filterConfig != null && removeMatchingInstalledAttachments(snapshotBlockedAttachments(filterConfig), gunStack);
    }

    static boolean removeMatchingInstalledAttachments(Predicate<ItemStack> blocked, ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) {
            return false;
        }
        IGun iGun = IGun.getIGunOrNull(gunStack);
        if (iGun == null) {
            return false;
        }

        boolean changed = false;
        for (AttachmentType type : AttachmentType.values()) {
            if (type == AttachmentType.NONE || !iGun.allowAttachmentType(gunStack, type)) {
                continue;
            }
            ItemStack attachmentStack = iGun.getAttachment(gunStack, type);
            if (attachmentStack.isEmpty() || !blocked.test(attachmentStack)) {
                continue;
            }
            iGun.unloadAttachment(gunStack, type);
            changed = true;
        }
        return changed;
    }
}
