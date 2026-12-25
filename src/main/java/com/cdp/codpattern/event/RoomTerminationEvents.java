package com.cdp.codpattern.event;

import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.runtime.ModeEntityOwnershipRegistry;
import com.cdp.codpattern.app.match.service.RoomTransferService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraft.world.entity.Entity;

@Mod.EventBusSubscriber(modid = "codpattern")
public final class RoomTerminationEvents {
    @SubscribeEvent
    public static void commands(net.minecraftforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("roomforceend")
                .requires(source -> source.hasPermission(2))
                .then(net.minecraft.commands.Commands.argument("mode", com.mojang.brigadier.arguments.StringArgumentType.word())
                .then(net.minecraft.commands.Commands.argument("map", com.mojang.brigadier.arguments.StringArgumentType.string())
                .executes(context -> {
                    var source = context.getSource();
                    var service = RoomTerminationService.get(source.getServer());
                    var room = com.cdp.codpattern.app.match.model.RoomId.of(
                            com.mojang.brigadier.arguments.StringArgumentType.getString(context, "mode"),
                            com.mojang.brigadier.arguments.StringArgumentType.getString(context, "map"));
                    try {
                        var report = service.forceEnd(source, room, service.generation(room));
                        return report.outcome() == com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator.Outcome.COMPLETED ? 1 : 0;
                    } catch (IllegalArgumentException failure) {
                        source.sendFailure(net.minecraft.network.chat.Component.translatable("message.codpattern.force_end.unknown", room.encode()));
                        return 0;
                    }
                }))));
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            RoomTerminationService.get(event.getServer()).tick();
            com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(event.getServer()).tick();
            RoomTransferService.get(event.getServer()).tick();
        }
    }
    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) RoomTransferService.logoutIfPresent(player);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) RoomTerminationService.get(player.server).recoverOnLogin(player);
    }
    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) RoomTerminationService.get(player.server).recoverOnLogin(player);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void entityLoad(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var service = RoomTerminationService.get(level.getServer());
        Entity entity = event.getEntity();
        if (service.entityMustBeReclaimed(entity)) {
            event.setCanceled(true);
            service.reclaimLoadedEntity(entity);
            return;
        }
        service.entityLoaded(entity);
        ModeEntityOwnershipRegistry.forServer(level.getServer()).entryOf(entity);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void suppressTerminatedEntityTick(net.minecraftforge.event.entity.living.LivingEvent.LivingTickEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level
                && RoomTerminationService.get(level.getServer()).entityMustBeReclaimed(event.getEntity())) {
            event.setCanceled(true);
        }
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void suppressTerminatedEntityDamage(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        var service = RoomTerminationService.get(level.getServer());
        Entity owner = event.getSource().getEntity();
        Entity direct = event.getSource().getDirectEntity();
        if (owner != null && service.entityMustBeReclaimed(owner)
                || direct != null && direct != owner && service.entityMustBeReclaimed(direct)) event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void entityLeave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getServer().isStopped()) return;
        var entity = event.getEntity();
        var reason = entity.getRemovalReason();
        if (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED) {
            try {
                RoomTerminationService.get(level.getServer()).acknowledgeRemovedEntity(entity);
            } catch (RuntimeException failure) {
                com.mojang.logging.LogUtils.getLogger().warn("Entity {} removal checkpoint pending", entity.getUUID(), failure);
            }
        }
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void stop(ServerStoppingEvent event) { RoomTransferService.close(event.getServer());
        RoomTerminationService.close(event.getServer());
        com.cdp.codpattern.app.match.management.MapDeletionCoordinator.close(event.getServer()); }
}
