package com.cdp.codpattern.event.client;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.client.ClientTdmState;
import com.cdp.codpattern.client.TdmCombatMarkerTracker;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.render.CombatMarkerWorldRenderer;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.UUID;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class TdmCombatMarkerWorldRenderer {
    private static final double HEAD_CLEARANCE = 0.04D;

    private TdmCombatMarkerWorldRenderer() {
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        String phase = ClientTdmState.currentPhase();
        boolean playing = "PLAYING".equals(phase);
        if (!playing && !"WARMUP".equals(phase)) return;

        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer localPlayer = minecraft.player;
        ClientLevel level = minecraft.level;
        Camera camera = event.getCamera();
        if (localPlayer == null || level == null || camera == null || !camera.isInitialized()) return;

        var tracker = TdmCombatMarkerTracker.INSTANCE;
        var snapshot = tracker.snapshot();
        if (!snapshot.hasLocalTeam() || !localPlayer.getUUID().equals(snapshot.localPlayerId())) return;

        Vec3 cameraPos = camera.getPosition();
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix())
                .mul(RenderSystem.getModelViewMatrix()).mul(event.getPoseStack().last().pose());
        tracker.captureView(cameraPos, projection);
        float partialTick = event.getPartialTick();
        CombatMarkerWorldRenderer markers = null;
        try {
            for (UUID id : snapshot.teamByPlayer().keySet()) {
                if (id.equals(localPlayer.getUUID()) || !snapshot.isLiving(id)) continue;
                boolean teammate = snapshot.isTeammate(id);
                if (!teammate && !(playing && snapshot.isEnemy(id) && tracker.shouldRenderEnemyHealthBar(id))) continue;
                Player player = level.getPlayerByUUID(id);
                if (player == null || !player.isAlive() || player.isRemoved()
                        || !event.getFrustum().isVisible(player.getBoundingBox().inflate(0.25D))) continue;

                Vec3 head = player.getPosition(partialTick).add(0, player.getBbHeight() + HEAD_CLEARANCE, 0);
                if (markers == null) markers = new CombatMarkerWorldRenderer(minecraft);
                markers.draw(projection, head.subtract(cameraPos), player, teammate, tracker.healthBar(player), partialTick);
            }
            if (markers != null) markers.drawLabels();
        } finally {
            if (markers != null) UiCanvas.flush();
        }
    }
}
