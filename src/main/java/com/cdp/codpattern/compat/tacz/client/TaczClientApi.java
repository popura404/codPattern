package com.cdp.codpattern.compat.tacz.client;

import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.GunTabType;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.PackInfo;
import com.tacz.guns.item.GunTooltipPart;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.util.AttachmentDataUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@OnlyIn(Dist.CLIENT)
public final class TaczClientApi {
    private static final ResourceLocation AUTO_ICON = ResourceLocation.fromNamespaceAndPath("tacz", "textures/hud/fire_mode_auto.png");
    private static final ResourceLocation BURST_ICON = ResourceLocation.fromNamespaceAndPath("tacz", "textures/hud/fire_mode_burst.png");
    private static final ResourceLocation SEMI_ICON = ResourceLocation.fromNamespaceAndPath("tacz", "textures/hud/fire_mode_semi.png");

    private TaczClientApi() {
    }

    public static boolean isGun(ItemStack stack) {
        return TaczGatewayProvider.gateway().isGun(stack);
    }

    public static int resolveReserveAmmo(ItemStack stack) {
        return TaczGatewayProvider.gateway().resolveReserveAmmo(stack);
    }

    public static int resolveMaxReserveAmmo(ItemStack stack) {
        return TaczGatewayProvider.gateway().resolveMaxReserveAmmo(stack);
    }

    public record WeaponCard(ResourceLocation gunId, ResourceLocation texture, ResourceLocation fireModeIcon,
                             int rounds, String reserve, boolean warning) {}

    public static boolean supportsWeaponCard(ItemStack stack) {
        return weaponCardData(stack).isPresent();
    }

    private static Optional<GunData> weaponCardData(ItemStack stack) {
        // Inventory-fed guns depend on TaCZ's overlay to update their current ammo.
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun gun) || gun.useInventoryAmmo(stack)) {
            return Optional.empty();
        }
        return TimelessAPI.getClientGunIndex(gun.getGunId(stack)).map(index -> index.getGunData());
    }

    public static Optional<WeaponCard> weaponCard(Player player) {
        ItemStack stack = player.getMainHandItem();
        return weaponCardData(stack).map(data -> {
            IGun gun = (IGun) stack.getItem();
            int chambered = gun.hasBulletInBarrel(stack) && data.getBolt() != Bolt.OPEN_BOLT ? 1 : 0;
            int rounds = Math.max(0, gun.getCurrentAmmoCount(stack)) + chambered;
            int capacity = AttachmentDataUtils.getAmmoCountWithAttachment(stack, data);
            boolean warning = rounds <= Math.ceil(capacity / 5f)
                    || (data.hasHeatData() && gun.isOverheatLocked(stack));
            String reserve = !IGunOperator.fromLivingEntity(player).needCheckAmmo() || data.getReloadData().isInfinite() ? "∞"
                    : gun.useDummyAmmo(stack) ? Integer.toString(resolveReserveAmmo(stack))
                    : inventoryReserve(player.getInventory(), stack);
            // Match TaCZ's HUD fallback and re-read the selector even when the gun and ammo are unchanged.
            ResourceLocation fireModeIcon = switch (gun.getFireMode(stack)) {
                case AUTO -> AUTO_ICON;
                case BURST -> BURST_ICON;
                case SEMI, UNKNOWN -> SEMI_ICON;
            };
            return new WeaponCard(gun.getGunId(stack), getGunHudTexture(stack), fireModeIcon, rounds, reserve, warning);
        });
    }

    private static String inventoryReserve(Inventory inventory, ItemStack gun) {
        int rounds = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack item = inventory.getItem(i);
            if (item.getItem() instanceof IAmmo ammo && ammo.isAmmoOfGun(gun, item)) {
                rounds += item.getCount();
            } else if (item.getItem() instanceof IAmmoBox box && box.isAmmoBoxOfGun(gun, item)) {
                if (box.isCreative(item) || box.isAllTypeCreative(item)) return "∞";
                rounds += Math.max(0, box.getAmmoCount(item));
            }
        }
        return Integer.toString(rounds);
    }

    private static GunTabType gunTabType(String tabName) {
        return switch (tabName) {
            case "pistol" -> GunTabType.PISTOL;
            case "rifle" -> GunTabType.RIFLE;
            case "sniper" -> GunTabType.SNIPER;
            case "shotgun" -> GunTabType.SHOTGUN;
            case "smg" -> GunTabType.SMG;
            case "mg" -> GunTabType.MG;
            case "rpg" -> GunTabType.RPG;
            default -> null;
        };
    }

    public static boolean isGunTab(String tabName) {
        return gunTabType(tabName) != null;
    }

    public static List<ItemStack> fillGunItemCategory(String tabName) {
        GunTabType tabType = gunTabType(tabName);
        if (tabType == null) {
            return new ArrayList<>();
        }
        return AbstractGunItem.fillItemCategory(tabType);
    }

    public static ResourceLocation getGunHudTexture(ItemStack weapon) {
        if (weapon == null || weapon.isEmpty()) {
            return null;
        }
        Optional<GunDisplayInstance> display = TimelessAPI.getGunDisplay(weapon);
        return display.map(GunDisplayInstance::getHUDTexture).orElse(null);
    }

    /** Respect the pack's tooltip visibility when rendering a separate description. */
    public static String gunDescriptionKey(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun gun)
                || (GunTooltipPart.getHideFlags(stack) & GunTooltipPart.DESCRIPTION.getMask()) != 0) return "";
        return TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                .map(index -> index.getPojo().getTooltip()).orElse("");
    }

    public static Component getGunPackName(ItemStack weapon) {
        if (weapon == null || weapon.isEmpty()) {
            return null;
        }
        Optional<String> gunId = TaczGatewayProvider.gateway().resolveGunId(weapon);
        if (gunId.isEmpty()) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(gunId.get());
        if (id == null) {
            return null;
        }
        PackInfo packInfo = ClientAssetsManager.INSTANCE.getPackInfo(id);
        if (packInfo == null || packInfo.getName() == null) {
            return null;
        }
        return Component.translatable(packInfo.getName())
                .withStyle(ChatFormatting.BLUE)
                .withStyle(ChatFormatting.ITALIC);
    }
}
