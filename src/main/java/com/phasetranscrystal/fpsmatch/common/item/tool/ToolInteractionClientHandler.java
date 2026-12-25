package com.phasetranscrystal.fpsmatch.common.item.tool;

import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorTool;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.mojang.blaze3d.platform.InputConstants;
import com.phasetranscrystal.fpsmatch.FPSMatch;
import com.phasetranscrystal.fpsmatch.common.packet.ToolInteractionC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.util.Objects;

@Mod.EventBusSubscriber(modid = FPSMatch.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ToolInteractionClientHandler {
    private static long lastSentGameTime = Long.MIN_VALUE;
    private static ToolInteractionAction lastSentAction;
    private static BlockPos lastSentPos;
    private static Direction lastSentFace;

    private ToolInteractionClientHandler() {
    }

    private static boolean isControlDown() {
        if (Screen.hasControlDown()) {
            return true;
        }
        Minecraft minecraft = Minecraft.getInstance();
        long window = minecraft.getWindow().getWindow();
        return InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    @SubscribeEvent
    public static void onInteractionKeyMapping(InputEvent.InteractionKeyMappingTriggered event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            return;
        }

        // Forge fires the main-hand input before either hand interacts with the world.
        if (event.isUseItem()) {
            var hand = MapToolItem.priorityHand(minecraft.player);
            if (hand != null) {
                // Use the item path (including hotbar synchronization), never useItemOn.
                if (minecraft.gameMode != null) minecraft.gameMode.useItem(minecraft.player, hand);
                event.setCanceled(true);
                event.setSwingHand(false);
                return;
            }
        }

        ItemStack stack = minecraft.player.getMainHandItem();
        if (!(stack.getItem() instanceof WorldToolItem)) {
            return;
        }

        if (event.isAttack()) {
            BlockHitResult target = targetedBlockHit(minecraft);
            if (target == null) {
                return;
            }
            sendToolInteraction(ToolInteractionAction.LEFT_CLICK_BLOCK, target.getBlockPos(), target.getDirection());
            event.setCanceled(true);
            event.setSwingHand(true);
            return;
        }

        if (!event.isUseItem()) {
            return;
        }

        if (isControlDown()) {
            sendToolInteraction(ToolInteractionAction.CTRL_RIGHT_CLICK, null, null);
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }

        BlockHitResult target = targetedBlockHit(minecraft);
        if (target == null) {
            return;
        }
        sendToolInteraction(ToolInteractionAction.RIGHT_CLICK_BLOCK, target.getBlockPos(), target.getDirection());
        event.setCanceled(true);
        event.setSwingHand(true);
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        Player player = event.getEntity();
        Level level = player.level();
        if (!level.isClientSide || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }

        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof WorldToolItem)) {
            return;
        }

        Direction face = event.getFace();
        if (face == null) {
            return;
        }
        sendToolInteraction(ToolInteractionAction.LEFT_CLICK_BLOCK, event.getPos(), face);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        Level level = player.level();
        if (!level.isClientSide || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }

        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof WorldToolItem)) {
            return;
        }

        ToolInteractionAction action = isControlDown()
                ? ToolInteractionAction.CTRL_RIGHT_CLICK
                : ToolInteractionAction.RIGHT_CLICK_BLOCK;
        if (action == ToolInteractionAction.CTRL_RIGHT_CLICK) {
            sendToolInteraction(action, null, null);
        } else {
            Direction face = event.getFace();
            if (face == null) {
                return;
            }
            sendToolInteraction(action, event.getPos(), face);
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        Player player = event.getEntity();
        Level level = player.level();
        if (!level.isClientSide || event.getHand() != InteractionHand.MAIN_HAND || !isControlDown()) {
            return;
        }

        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof WorldToolItem)) {
            return;
        }

        sendToolInteraction(ToolInteractionAction.CTRL_RIGHT_CLICK, null, null);
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    @SubscribeEvent
    public static void onRightClickEmpty(PlayerInteractEvent.RightClickEmpty event) {
        if (!isControlDown()) {
            return;
        }

        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof WorldToolItem)) {
            return;
        }

        sendToolInteraction(ToolInteractionAction.CTRL_RIGHT_CLICK, null, null);
    }

    private static BlockHitResult targetedBlockHit(Minecraft minecraft) {
        if (minecraft.hitResult instanceof BlockHitResult hitResult
                && hitResult.getType() == HitResult.Type.BLOCK) {
            return hitResult;
        }
        return null;
    }

    private static void sendToolInteraction(ToolInteractionAction action, BlockPos clickedPos, Direction clickedFace) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.player == null || minecraft.level == null) return;
        long gameTime = minecraft.level.getGameTime();
        if (gameTime == lastSentGameTime
                && action == lastSentAction
                && Objects.equals(clickedPos, lastSentPos)
                && clickedFace == lastSentFace) {
            return;
        }
        lastSentGameTime = gameTime;
        lastSentAction = action;
        lastSentPos = clickedPos;
        lastSentFace = clickedFace;
        var item = minecraft.player.getMainHandItem().getItem();
        if (item instanceof MapCreatorTool && action == ToolInteractionAction.CTRL_RIGHT_CLICK) {
            MapToolsClient.legacy(ToolSource.LEGACY_CREATOR, null);
            return;
        }
        if (item instanceof SpawnPointTool) {
            if (action == ToolInteractionAction.CTRL_RIGHT_CLICK) MapToolsClient.legacy(ToolSource.LEGACY_SPAWN, null);
            else if (action == ToolInteractionAction.LEFT_CLICK_BLOCK)
                MapToolsClient.legacy(ToolSource.LEGACY_SPAWN, clickedPos);
            return;
        }
        FPSMatch.sendToServer(new ToolInteractionC2SPacket(action, clickedPos, clickedFace));
    }
}
