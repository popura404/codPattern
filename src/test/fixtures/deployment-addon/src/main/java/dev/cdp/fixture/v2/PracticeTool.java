package dev.cdp.fixture.v2;

import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

/** Loaded on clients only, after the optional V2 bridge has been selected. */
final class PracticeTool {
    private PracticeTool() {}

    static void install() {
        com.cdp.codpattern.client.gui.map.deploy.DeploymentComponents.register(
                net.minecraft.resources.ResourceLocation.parse("deployment_fixture:gate"), new GateComponent());
        MinecraftForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickItem event) -> request(event));
        MinecraftForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickBlock event) -> request(event));
    }

    private static void request(PlayerInteractEvent event) {
        if (!event.getLevel().isClientSide || !event.getEntity().isShiftKeyDown()
                || !event.getItemStack().is(Items.BLAZE_ROD)) return;
        if (MapToolsClient.requestBound(PracticeDeployment.TOOL, event.getHand())) {
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }
}
