package com.cdp.codpattern.event.client;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.client.ClientTdmState;
import com.cdp.codpattern.client.gui.overlay.TdmHudOverlay;
import com.cdp.codpattern.client.runtime.ModeHudReplacementPolicies;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;

import java.util.Set;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class TdmVanillaHudSuppressor {
    private static final ResourceLocation TACZ_GUN_HUD =
            ResourceLocation.fromNamespaceAndPath("tacz", "tac_gun_hud_overlay");
    private static final Set<ResourceLocation> SUPPRESSED_OVERLAY_IDS = Set.of(
            VanillaGuiOverlay.HOTBAR.id(),
            VanillaGuiOverlay.PLAYER_HEALTH.id(),
            VanillaGuiOverlay.EXPERIENCE_BAR.id(),
            VanillaGuiOverlay.FOOD_LEVEL.id());

    private TdmVanillaHudSuppressor() {
    }

    @SubscribeEvent
    public static void positionMatchChat(CustomizeGuiOverlayEvent.Chat event) {
        if (!"PLAYING".equals(ClientTdmState.currentPhase()) || !TdmHudOverlay.shouldReplaceVanillaPlayerHud()) {
            return;
        }
        // Leave the lower corners clear, including the spectator panel on narrow screens.
        int height = event.getWindow().getGuiScaledHeight();
        int baseline = Math.round(height * (event.getWindow().getGuiScaledWidth() < 520 ? .78f : .86f));
        event.setPosY(Math.min(event.getPosY(), baseline));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onSettlementOverlay(RenderGuiOverlayEvent.Pre event) {
        if (TdmHudOverlay.isShowingSettlement() && event.getOverlay().overlay() != TdmHudOverlay.INSTANCE) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGuiOverlay(RenderGuiOverlayEvent.Pre event) {
        if (TACZ_GUN_HUD.equals(event.getOverlay().id()) && TdmHudOverlay.shouldReplaceTaczGunHud()) {
            event.setCanceled(true);
            return;
        }
        if (!ModeHudReplacementPolicies.shouldReplaceVanillaPlayerHud()) {
            return;
        }
        if (SUPPRESSED_OVERLAY_IDS.contains(event.getOverlay().id())) {
            event.setCanceled(true);
        }
    }
}
