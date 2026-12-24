package com.cdp.codpattern.app.backpack.service;

import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfigRepository;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Path;
import java.util.function.Predicate;

/** Read-only projection for equipment delivery. Each operation takes a fresh snapshot on first use. */
public record KitFilter(boolean throwablesEnabled, int ammoMultiple, Predicate<ItemStack> blockedWeapon,
                        Predicate<ItemStack> blockedAttachment) {
    private static final ThreadLocal<Batch> ACTIVE = new ThreadLocal<>();

    private static final class Batch {
        Path file;
        long revision;
        KitFilter snapshot;
    }

    /** Keep existing per-player callbacks and their failure handling, including mode overrides. */
    public static void inBatch(Runnable distribution) {
        Batch previous = ACTIVE.get();
        ACTIVE.set(new Batch());
        try {
            distribution.run();
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
        }
    }

    public static KitFilter load(Path file) {
        Batch batch = ACTIVE.get();
        if (batch != null && file.equals(batch.file) && batch.revision == WeaponFilterConfigRepository.revision()) {
            return batch.snapshot;
        }
        KitFilter next = snapshot(WeaponFilterConfigRepository.loadOrCreate(file));
        if (batch != null) {
            batch.file = file;
            batch.revision = WeaponFilterConfigRepository.revision();
            batch.snapshot = next;
        }
        return next;
    }

    static KitFilter snapshot(WeaponFilterConfig config) {
        Integer multiple = config == null ? null : config.getAmmunitionPerMagazineMultiple();
        return new KitFilter(config == null || config.isThrowablesEnabled(), multiple == null ? 6 : Math.max(0, multiple),
                BackpackNamespaceFilter.snapshotBlockedWeapons(config),
                BackpackAttachmentFilter.snapshotBlockedAttachments(config));
    }
}
