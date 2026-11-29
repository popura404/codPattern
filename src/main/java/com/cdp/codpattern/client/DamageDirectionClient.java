package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.RoomId;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import org.joml.Matrix4f;

/** Receives victim-only bearings on the client thread and draws a short-lived arc around the crosshair. */
public final class DamageDirectionClient {
    private static final DamageDirectionState STATE = new DamageDirectionState();
    private static final float RADIUS_FRACTION = 0.30F;
    private static final float ARC_DEGREES = 48.75F;
    private static final int SEGMENTS = 24;
    private static final float[] UNIT_X = new float[SEGMENTS + 1];
    private static final float[] UNIT_Y = new float[SEGMENTS + 1];
    private static final float[] TAPER = new float[SEGMENTS + 1];
    private static String roomKey = "";
    private static boolean builtInMode;
    private static ClientLevel level;
    private static LocalPlayer owner;

    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            float t = (float) i / SEGMENTS;
            double angle = Math.toRadians((t - 0.5F) * ARC_DEGREES);
            UNIT_X[i] = (float) Math.sin(angle);
            UNIT_Y[i] = -(float) Math.cos(angle);
            TAPER[i] = (float) Math.sin(Math.PI * t);
        }
    }

    private DamageDirectionClient() {
    }

    public static void receive(RoomId room, float worldYaw) {
        Minecraft mc = Minecraft.getInstance();
        if (room == null || !Float.isFinite(worldYaw)) return;
        String nextRoom = room.encode();
        if (!nextRoom.equals(ClientMatchState.roomContextName())
                || !GameModeRegistry.hasCapability(room.gameType(), ModeCapability.DAMAGE_DIRECTION_INDICATOR)) return;
        if (owner != mc.player || level != mc.level || !roomKey.equals(nextRoom)) {
            clear();
            roomKey = nextRoom;
            builtInMode = BuiltInGameModes.isTeamMatchRoom(nextRoom);
            owner = mc.player;
            level = mc.level;
        }
        if (canDisplay(mc)) STATE.add(worldYaw, owner.tickCount);
        else clear();
    }

    private static boolean canDisplay(Minecraft mc) {
        return owner != null && owner == mc.player && level != null && level == mc.level
                && mc.getCameraEntity() == owner && owner.isAlive() && !owner.isSpectator()
                && roomKey.equals(ClientMatchState.roomContextName())
                && !ClientMatchState.isDead() && !ClientMatchState.isBlackoutActive()
                && ClientMatchState.settlement() == null
                && (!builtInMode || "PLAYING".equals(ClientMatchState.currentPhase()));
    }

    public static void clear() {
        STATE.clear();
        roomKey = "";
        owner = null;
        level = null;
    }

    static void clearRoom(String changedRoom) {
        if (roomKey.equals(changedRoom)) clear();
    }

    public static void clientTick() {
        if (owner == null) return;
        if (!canDisplay(Minecraft.getInstance())) {
            clear();
            return;
        }
        STATE.expire(owner.tickCount);
        if (STATE.pulses().isEmpty()) clear();
    }

    public static void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (STATE.pulses().isEmpty() || mc.options.hideGui || !canDisplay(mc)) return;
        float cameraYaw = mc.gameRenderer.getMainCamera().getYRot();
        PoseStack poses = graphics.pose();
        VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
        for (DamageDirectionState.Pulse pulse : STATE.pulses()) {
            int alpha = Math.round(255 * pulse.opacity(owner.tickCount, partialTick));
            if (alpha <= 0) continue;
            drawPulse(vertices, poses, width, height, pulse.worldYaw(), cameraYaw, alpha);
        }
        graphics.flush();
    }

    static void drawPulse(VertexConsumer vertices, PoseStack poses, int width, int height,
            float worldYaw, float cameraYaw, int alpha) {
        poses.pushPose();
        poses.translate(width * 0.5F, height * 0.5F, 0);
        poses.mulPose(Axis.ZP.rotationDegrees(worldYaw - cameraYaw));
        Matrix4f pose = poses.last().pose();
        float radius = Math.min(width, height) * RADIUS_FRACTION;
        float thickness = Math.max(2F, radius * 0.12F);
        int color = (alpha << 24) | 0x991F22;
        for (int i = 0; i < SEGMENTS; i++) {
            int next = i + 1;
            float innerLeft = radius - thickness * TAPER[i];
            float innerRight = radius - thickness * TAPER[next];
            vertices.vertex(pose, UNIT_X[i] * radius, UNIT_Y[i] * radius, 0F).color(color).endVertex();
            vertices.vertex(pose, UNIT_X[i] * innerLeft, UNIT_Y[i] * innerLeft, 0F).color(color).endVertex();
            vertices.vertex(pose, UNIT_X[next] * innerRight, UNIT_Y[next] * innerRight, 0F).color(color).endVertex();
            vertices.vertex(pose, UNIT_X[next] * radius, UNIT_Y[next] * radius, 0F).color(color).endVertex();
        }
        poses.popPose();
    }
}
