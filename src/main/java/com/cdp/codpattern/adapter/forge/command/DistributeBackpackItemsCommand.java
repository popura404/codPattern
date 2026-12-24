package com.cdp.codpattern.adapter.forge.command;

import com.cdp.codpattern.app.backpack.service.BackpackDistributor;
import com.cdp.codpattern.app.backpack.service.KitFilter;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class DistributeBackpackItemsCommand {

    public static LiteralArgumentBuilder<CommandSourceStack> buildCommand() {
        return Commands.literal("distribute")
                .requires(source -> source.hasPermission(2))
                .executes(context -> distributeGunsplayer(context.getSource(), getAllOnlinePlayers()))
                .then(Commands.argument("target", EntityArgument.players())
                        .executes(commandContext -> distributeGunsplayer(commandContext.getSource(),
                                EntityArgument.getPlayers(commandContext, "target"))));
    }

    private static List<ServerPlayer> getAllOnlinePlayers() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            return server.getPlayerList().getPlayers();
        }
        return new ArrayList<>();
    }

    private static int distributeGunsplayer(CommandSourceStack pSource, Collection<ServerPlayer> pTargets) {
        if (pTargets == null) {
            pSource.sendFailure(Component.translatable("message.codpattern.command.target_player_empty"));
            return 0;
        }
        KitFilter.inBatch(() -> pTargets.forEach(BackpackDistributor::forceDistributeBackpackItems));
        return 1;
    }
}
