package com.phasetranscrystal.fpsmatch.common.item.tool;

import com.cdp.codpattern.app.match.deployment.ToolKind;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Opening a map tool always consumes the interaction, including clicks on containers and doors. */
public abstract class MapToolItem extends Item {
    private final ToolKind kind;
    private final String tooltipKey;

    protected MapToolItem(Properties properties, ToolKind kind, String tooltipKey) {
        super(properties);
        this.kind = kind;
        this.tooltipKey = tooltipKey;
    }

    /** An empty main hand would otherwise activate the targeted container before the offhand gets a turn. */
    @Nullable
    public static InteractionHand priorityHand(Player player) {
        var main = player.getMainHandItem();
        if (main.getItem() instanceof MapToolItem) return InteractionHand.MAIN_HAND;
        return main.isEmpty() && player.getOffhandItem().getItem() instanceof MapToolItem
                ? InteractionHand.OFF_HAND : null;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide && player.getItemInHand(hand).is(this)) MapToolUseBridge.use(kind, hand);
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        if (context.getLevel().isClientSide && context.getPlayer() != null
                && context.getPlayer().getItemInHand(context.getHand()).is(this)) {
            MapToolUseBridge.use(kind, context.getHand());
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(tooltipKey + ".scope"));
        tooltip.add(Component.translatable(tooltipKey + ".use"));
    }
}
