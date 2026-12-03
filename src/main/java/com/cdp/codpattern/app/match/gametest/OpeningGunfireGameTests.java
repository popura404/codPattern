package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class OpeningGunfireGameTests {
    @GameTest(template = "empty", batch = "opening_gunfire")
    public static void bothTeamOpeningsBlockGunfire(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        BlockPos spawn = helper.absolutePos(new BlockPos(1, 2, 1));
        var area = new AreaData(spawn.offset(-3, -2, -3), spawn.offset(3, 3, 3));
        String name = "opening-" + UUID.randomUUID();
        for (CodTdmMap map : new CodTdmMap[]{new CodTdmMap(level, name, area), new CodTacticalTdmMap(level, name, area)}) {
            var point = new SpawnPointData(level.dimension(), spawn, 0, 0);
            map.addTeam(TdmTeamNames.KORTAC, 4).addSpawnPointData(point);
            map.addTeam(TdmTeamNames.SPECGRU, 4).addSpawnPointData(point);
            map.setMatchEndTeleportPoint(point);
            var player = MapDeletionGameTests.player(helper);
            var spectator = MapDeletionGameTests.player(helper);
            FPSMCore.getInstance().registerMap(map.getGameType(), map);
            try {
                MapDeletionGameTests.online(player, true);
                MapDeletionGameTests.online(spectator, true);
                map.join(TdmTeamNames.KORTAC, player);
                map.joinSpec(spectator);
                assertGunfire(helper, player, false);
                map.startGame();
                helper.assertTrue("COUNTDOWN".equals(map.readPort().phaseName()), "Start in lobby countdown");
                assertGunfire(helper, player, true);
                assertGunfire(helper, spectator, true);
                map.leave(spectator);
                assertGunfire(helper, spectator, false);
                for (int tick = 0; tick < 100; tick++) map.tick();
                helper.assertTrue("WARMUP".equals(map.readPort().phaseName()), "Teleport enters preparation");
                assertGunfire(helper, player, true);
                for (int tick = 0; tick < 300; tick++) map.tick();
                helper.assertTrue("PLAYING".equals(map.readPort().phaseName()), "Preparation ends at the combat boundary");
                assertGunfire(helper, player, false);
            } finally {
                map.resetGame();
                MapDeletionGameTests.online(player, false);
                MapDeletionGameTests.online(spectator, false);
                FPSMCore.getInstance().unregisterMap(map);
            }
        }
        helper.succeed();
    }

    private static void assertGunfire(GameTestHelper helper, ServerPlayer player, boolean locked) {
        var operator = IGunOperator.fromLivingEntity(player);
        var holder = operator.getDataHolder();
        var originalDrawn = holder.currentGunItem;
        var originalHand = player.getMainHandItem();
        var gun = GunItemBuilder.create().setId(ResourceLocation.fromNamespaceAndPath("tacz", "ak47"))
                .setAmmoCount(7).setAmmoInBarrel(false).forceBuild();
        helper.assertTrue(gun.getItem() instanceof IGun item && item.getCurrentAmmoCount(gun) == 7
                && !item.hasBulletInBarrel(gun), "Fixture must have seven rounds and an empty chamber");
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, gun);
            holder.currentGunItem = locked ? player::getMainHandItem : null;
            var before = gun.copy();
            var result = operator.shoot(player::getXRot, player::getYRot, 0L);
            helper.assertTrue(result == (locked ? ShootResult.FORGE_EVENT_CANCEL : ShootResult.NOT_DRAW),
                    "Wrong TaCZ shoot result: " + result);
            helper.assertTrue(ItemStack.matches(gun, before), "Blocked shot changed the magazine or chamber");
            var queuedRound = new GunFireEvent(player, gun, LogicalSide.SERVER);
            helper.assertTrue(MinecraftForge.EVENT_BUS.post(queuedRound) == locked, "Wrong gate for a queued burst round");
        } finally {
            holder.currentGunItem = originalDrawn;
            player.setItemInHand(InteractionHand.MAIN_HAND, originalHand);
        }
    }
}
