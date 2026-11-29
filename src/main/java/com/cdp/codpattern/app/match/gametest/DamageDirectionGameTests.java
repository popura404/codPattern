package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.network.match.DamageDirectionPacket;
import com.mojang.authlib.GameProfile;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.init.ModDamageTypes;
import com.tacz.guns.init.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.network.NetworkDirection;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Exercises real team rooms and captures encoded Forge channel traffic at the recipient's connection. */
@GameTestHolder("cdp_damage_direction")
@PrefixGameTestTemplate(false)
public final class DamageDirectionGameTests {
    @GameTest(template = "empty", templateNamespace = "cdp_damage_direction", batch = "damage_direction", timeoutTicks = 200)
    public static void frontlineDamageDirection(GameTestHelper helper) throws Exception {
        exercise(helper, false);
    }

    @GameTest(template = "empty", templateNamespace = "cdp_damage_direction", batch = "damage_direction", timeoutTicks = 200)
    public static void teamDeathmatchDamageDirection(GameTestHelper helper) throws Exception {
        exercise(helper, true);
    }

    private static void exercise(GameTestHelper helper, boolean tactical) throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos spawn = helper.absolutePos(new BlockPos(1, 2, 1));
        level.setBlockAndUpdate(spawn.below(), Blocks.STONE.defaultBlockState());
        var area = new AreaData(spawn.offset(-3, -2, -3), spawn.offset(3, 3, 3));
        String name = "direction-" + UUID.randomUUID().toString().substring(0, 8);
        CodTdmMap map = tactical ? new CodTacticalTdmMap(level, name, area) : new CodTdmMap(level, name, area);
        RoomId room = map.readPort().roomId();
        var spawnData = new SpawnPointData(level.dimension(), spawn, 0, 0);
        map.addTeam(TdmTeamNames.KORTAC, 4).addSpawnPointData(spawnData);
        map.addTeam(TdmTeamNames.SPECGRU, 4).addSpawnPointData(spawnData);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);

        int packetId = packetId(room);
        List<DamageDirectionPacket> received = new ArrayList<>();
        List<DamageDirectionPacket> attackerPackets = new ArrayList<>();
        ServerPlayer victim = player(level, spawn, packetId, received);
        ServerPlayer attacker = player(level, spawn, packetId, attackerPackets);
        ServerPlayer teammate = player(level, spawn, packetId, new ArrayList<>());
        map.join(TdmTeamNames.KORTAC, victim);
        map.join(TdmTeamNames.SPECGRU, attacker);
        map.join(TdmTeamNames.KORTAC, teammate);
        // A newly created vanilla ServerPlayer starts with an additional 60-tick spawn shield.
        for (int i = 0; i < 65; i++) victim.tick();
        map.startGame();
        hurt(victim, level.damageSources().playerAttack(attacker), 3);
        var sequence = helper.startSequence();
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room);
            tickUntil(helper, map, () -> map.readPort().isPlayingPhase() && !map.readPort().isPlayerInvincible(victim.getUUID()));
            attacker.setPos(victim.position().add(0, 0, -2));
            float health = victim.getHealth();
            hurt(victim, level.damageSources().playerAttack(attacker), 3);
            helper.assertTrue(victim.getHealth() < health, "enemy attack must deduct health in " + room);
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room, -180F);
            helper.assertTrue(attackerPackets.isEmpty(), "only victim receives the packet");
            shoot(victim, attacker, new Vec3(0, 0, -1), false);
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room, 0F);
            shoot(victim, attacker, new Vec3(1, 0, 0), false);
            shoot(victim, attacker, new Vec3(1, 0, 0), true);
            shoot(victim, attacker, new Vec3(-1, 0, 0), false);
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room, 90F, -90F);
            float before = victim.getHealth();
            hurt(victim, level.damageSources().playerAttack(teammate), 1);
            helper.assertTrue(victim.getHealth() == before, "friendly fire is blocked");
            victim.setHealth(victim.getMaxHealth());
            victim.invulnerableTime = 0;
            Vec3 center = victim.position().add(1.75, 0.5, 0);
            withPvp(victim, () -> level.explode(new PrimedTnt(level, center.x, center.y, center.z, victim),
                    center.x, center.y, center.z, 1.5F, Level.ExplosionInteraction.NONE));
            helper.assertTrue(victim.getHealth() < victim.getMaxHealth(), "own explosion deals damage");
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room, -90F);
            victim.setAbsorptionAmount(8);
            hurt(victim, level.damageSources().playerAttack(attacker), 2);
            helper.assertTrue(victim.getAbsorptionAmount() < 8, "absorption consumes the hit");
            victim.setAbsorptionAmount(0);
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room);
            hurt(victim, level.damageSources().playerAttack(attacker), 1000);
            helper.assertTrue(victim.isSpectator(), "lethal damage enters the death camera");
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room);
            tickUntil(helper, map, () -> !victim.isSpectator());
            helper.assertTrue(map.readPort().isPlayerInvincible(victim.getUUID()), "respawn protection is active");
            float health = victim.getHealth();
            hurt(victim, level.damageSources().playerAttack(attacker), 3);
            helper.assertTrue(victim.getHealth() == health, "spawn protection prevents damage");
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room);
            tickUntil(helper, map, () -> !map.readPort().isPlayerInvincible(victim.getUUID()));
            attacker.setPos(victim.position().add(0, 0, 2));
            hurt(victim, level.damageSources().playerAttack(attacker), 2);
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room, 0F);
            victim.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            victim.startUsingItem(InteractionHand.OFF_HAND);
            for (int i = 0; i < 6; i++) victim.doTick();
            victim.setYRot(0);
            victim.setXRot(0);
            attacker.setPos(victim.position().add(0, 0, 2));
            DamageSource source = level.damageSources().playerAttack(attacker);
            helper.assertTrue(victim.isDamageSourceBlocked(source), "shield raised facing the attacker");
            float before = victim.getHealth();
            hurt(victim, source, 4);
            helper.assertTrue(victim.getHealth() == before && victim.getOffhandItem().getDamageValue() > 0,
                    "shield took the hit without losing health");
            victim.stopUsingItem();
            victim.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        });
        sequence.thenExecuteAfter(2, () -> {
            expect(helper, received, room);
            hitWithEdits(helper, victim, attacker, new Vec3(0, 0, -2), e -> {}, e -> e.setCanceled(true), 0);
            hitWithEdits(helper, victim, attacker, new Vec3(0, 0, 2), e -> {}, e -> e.setAmount(0), 0);
            hitWithEdits(helper, victim, attacker, new Vec3(-2, 0, 0), e -> e.setCanceled(true), e -> e.setCanceled(false), 2);
            hitWithEdits(helper, victim, attacker, new Vec3(2, 0, 0), e -> e.setAmount(0), e -> e.setAmount(2), 2);
        });
        sequence.thenExecuteAfter(2, () -> expect(helper, received, room, 90F, -90F));
        if (ModList.get().isLoaded("direction_test")) {
            sequence.thenExecute(() -> {
                victim.invulnerableTime = 0;
                addonHit("applyLocatedMagic", victim, victim.position().add(-3, 0, 0));
            });
            sequence.thenExecuteAfter(2, () -> {
                expect(helper, received, room, 90F);
                float before = victim.getHealth();
                addonHit("applyDirectHit", victim, victim.position().add(3, 0, 0));
                helper.assertTrue(victim.getHealth() < before, "addon direct hit must consume health");
            });
            sequence.thenExecuteAfter(2, () -> expect(helper, received, room, -90F));
        }
        sequence.thenExecute(() -> {
            FPSMCore.getInstance().unregisterMap(map);
            for (ServerPlayer player : List.of(victim, attacker, teammate)) {
                try {
                    MapDeletionGameTests.online(player, false);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
        });
        sequence.thenSucceed();
    }

    private static void hurt(ServerPlayer victim, DamageSource source, float amount) {
        victim.invulnerableTime = 0;
        withPvp(victim, () -> victim.hurt(source, amount));
    }

    private static void hitWithEdits(GameTestHelper helper, ServerPlayer victim, ServerPlayer attacker, Vec3 offset,
            Consumer<LivingDamageEvent> early, Consumer<LivingDamageEvent> late, float expectedDamage) {
        attacker.setPos(victim.position().add(offset));
        DamageSource source = victim.damageSources().playerAttack(attacker);
        boolean[] settled = {false};
        Consumer<LivingDamageEvent> first = e -> {
            if (e.getEntity() == victim && e.getSource() == source) early.accept(e);
        };
        Consumer<LivingDamageEvent> last = e -> {
            if (e.getEntity() == victim && e.getSource() == source) {
                late.accept(e);
                settled[0] = true;
            }
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, true, LivingDamageEvent.class, first);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, LivingDamageEvent.class, last);
        try {
            float before = victim.getHealth();
            hurt(victim, source, 2);
            helper.assertTrue(settled[0] && before - victim.getHealth() == expectedDamage,
                    "late Forge decision must settle " + expectedDamage + " damage");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(last);
            MinecraftForge.EVENT_BUS.unregister(first);
        }
    }

    private static void withPvp(ServerPlayer victim, Runnable hit) {
        // GameTestServer defaults to disabled PvP; restore it before other tests get a turn.
        boolean saved = victim.server.isPvpAllowed();
        victim.server.setPvpAllowed(true);
        try {
            hit.run();
        } finally {
            victim.server.setPvpAllowed(saved);
        }
    }

    private static void shoot(ServerPlayer victim, ServerPlayer attacker, Vec3 travel, boolean piercing) {
        var level = victim.serverLevel();
        var bullet = new EntityKineticBullet(ModEntities.BULLET.get(), level);
        bullet.setOwner(attacker);
        bullet.setPos(victim.position());
        bullet.setDeltaMovement(travel);
        hurt(victim, ModDamageTypes.Sources.bullet(level.registryAccess(), bullet, attacker, piercing), 1);
    }

    private static void addonHit(String method, ServerPlayer victim, Vec3 point) {
        try {
            Class.forName("com.cdp.codpattern.fixture.direction.DirectionTestAddon")
                    .getMethod(method, ServerPlayer.class, Vec3.class).invoke(null, victim, point);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void expect(GameTestHelper helper, List<DamageDirectionPacket> received, RoomId room, float... expected) {
        helper.assertTrue(received.size() == expected.length, room + " expected " + expected.length + " packets, got " + received);
        for (int i = 0; i < expected.length; i++) {
            var packet = received.get(i);
            helper.assertTrue(room.equals(packet.roomId()) && Math.abs(Math.IEEEremainder(packet.worldYaw() - expected[i], 360)) < 0.01,
                    "unexpected damage direction " + packet);
        }
        received.clear();
    }

    private static void tickUntil(GameTestHelper helper, CodTdmMap map, BooleanSupplier condition) {
        for (int i = 0; i < 1000 && !condition.getAsBoolean(); i++) map.tick();
        helper.assertTrue(condition.getAsBoolean(), "match state timed out in " + map.readPort().phaseName());
    }

    private static int packetId(RoomId room) {
        var sample = (ClientboundCustomPayloadPacket) ModNetworkChannel.channel().toVanillaPacket(
                new DamageDirectionPacket(room, 0), NetworkDirection.PLAY_TO_CLIENT);
        FriendlyByteBuf data = sample.getData();
        try {
            return data.readVarInt();
        } finally {
            data.release();
        }
    }

    private static ServerPlayer player(ServerLevel level, BlockPos spawn, int packetId, List<DamageDirectionPacket> received) throws Exception {
        UUID id = UUID.randomUUID();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(id, "dir-" + id.toString().substring(0, 8)));
        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket payload && payload.getIdentifier().toString().equals("codpattern:main")) {
                    FriendlyByteBuf data = payload.getData();
                    try {
                        if (data.readVarInt() == packetId) received.add(DamageDirectionPacket.decode(data));
                    } finally {
                        data.release();
                    }
                }
            }
            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                send(packet);
            }
        };
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), connection, player);
        player.setPos(Vec3.atBottomCenterOf(spawn));
        MapDeletionGameTests.online(player, true);
        level.addNewPlayer(player);
        return player;
    }
}
