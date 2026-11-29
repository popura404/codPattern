package com.cdp.codpattern.adapter.forge.combat;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.extension.DamageDirectionResolver;
import com.cdp.codpattern.app.match.model.DamageDirectionAngles;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.port.ModeRoomSummaryPort;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import com.cdp.codpattern.network.match.DamageDirectionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Server-thread entry points for damage already settled by an addon. */
@Mod.EventBusSubscriber(modid = "codpattern", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DamageDirections {
    private record Hit(RoomId room, ServerLevel level, float yaw, LivingDamageEvent event) {
        boolean confirmed() {
            return event == null || (!event.isCanceled() && event.getAmount() > 0.0F);
        }
    }

    private static final Map<ServerPlayer, List<Hit>> PENDING = new HashMap<>();

    private DamageDirections() {}

    /** Call on the server thread after a custom hit removed health, with its actual world-space origin. */
    public static void reportFromPoint(ServerPlayer victim, Vec3 origin) {
        if (victim != null && origin != null) {
            reportDirection(victim, origin.subtract(victim.position()));
        }
    }

    /** The vector points from the victim towards the source, opposite the incoming projectile velocity. */
    public static void reportDirection(ServerPlayer victim, Vec3 towardsSource) {
        activeRoom(victim).ifPresent(room -> enqueue(room, victim, towardsSource, null));
    }

    // Another listener can still change the final amount or cancellation after this callback.
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onDamage(LivingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)) {
            return;
        }
        activeRoom(victim).ifPresent(room -> resolve(room, victim, event.getSource())
                .ifPresent(direction -> enqueue(room, victim, direction, event)));
    }

    private static Optional<RoomId> activeRoom(ServerPlayer victim) {
        if (victim == null || !victim.serverLevel().getServer().isSameThread()
                || !victim.isAlive() || victim.isRemoved() || victim.isSpectator()) {
            return Optional.empty();
        }
        return FpsMatchGatewayProvider.gateway().findParticipantRoom(victim)
                .filter(room -> GameModeRegistry.hasCapability(room.gameType(), ModeCapability.DAMAGE_DIRECTION_INDICATOR))
                .filter(room -> room.allowsDamageDirection(victim))
                .map(ModeRoomSummaryPort::roomId);
    }

    private static Optional<Vec3> resolve(RoomId room, ServerPlayer victim, DamageSource source) {
        for (DamageDirectionResolver resolver : ModeModules.catalog().damageDirectionResolvers()) {
            Optional<Vec3> direction = resolver.directionToSource(room, victim, source);
            if (direction.isPresent()) {
                return direction;
            }
        }
        return DamageDirectionSources.resolve(victim, source);
    }

    private static void enqueue(RoomId room, ServerPlayer victim, Vec3 direction, LivingDamageEvent event) {
        DamageDirectionAngles.worldYaw(direction).ifPresent(yaw -> PENDING
                .computeIfAbsent(victim, ignored -> new ArrayList<>())
                .add(new Hit(room, victim.serverLevel(), yaw, event)));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            PENDING.forEach((victim, hits) -> activeRoom(victim).ifPresent(room -> flush(victim, room, hits)));
            PENDING.clear();
            DamageDirectionSources.endTick();
        }
    }

    private static void flush(ServerPlayer victim, RoomId room, List<Hit> hits) {
        List<Float> yaws = new ArrayList<>();
        for (Hit hit : hits) {
            if (!hit.confirmed() || hit.level() != victim.serverLevel() || !room.equals(hit.room())) {
                continue;
            }
            int duplicate = DamageDirectionAngles.closest(yaws, Float::floatValue, hit.yaw());
            if (duplicate >= 0) {
                yaws.remove(duplicate);
            }
            yaws.add(hit.yaw());
        }
        for (float yaw : yaws) {
            ModNetworkChannel.sendToPlayer(new DamageDirectionPacket(room, yaw), victim);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer victim) {
            PENDING.remove(victim);
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        PENDING.clear();
        DamageDirectionSources.endTick();
    }
}
