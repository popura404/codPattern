package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.client.gui.overlay.ForgeGui;

/** Receives victim-only bearings on the client thread and draws a short-lived arc around the crosshair. */
public final class DamageDirectionClient {
    private static final DamageDirectionState STATE = new DamageDirectionState();
    private static final float RADIUS_FRACTION = 0.30F;
    private static final float ARC_DEGREES = 48.75F;
    private static final int SEGMENTS = 24;
    private static final float[] UNIT_X = new float[SEGMENTS + 1];
    private static final float[] UNIT_Y = new float[SEGMENTS + 1];
    private static final float[] TAPER = new float[SEGMENTS + 1];
    private static final PulseMesh MESH = new PulseMesh();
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
        Canvas canvas = UiCanvas.of(graphics).canvas();
        Paint paint = Paint.obtain();
        try {
            for (DamageDirectionState.Pulse pulse : STATE.pulses()) {
                int alpha = Math.round(255 * pulse.opacity(owner.tickCount, partialTick));
                if (alpha <= 0) continue;
                MESH.update(width, height, pulse.worldYaw(), cameraYaw, alpha);
                paint.setColor(MESH.color);
                canvas.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, MESH.points.length, MESH.points, 0,
                        null, 0, null, 0, null, 0, 0, null, paint);
            }
        } finally {
            paint.recycle();
        }
    }

    /** One outer and inner vertex at each angle. Modern UI copies the strip when recording a draw. */
    static final class PulseMesh {
        final float[] points = new float[4 * (SEGMENTS + 1)];
        int color;

        void update(int width, int height, float worldYaw, float cameraYaw, int alpha) {
            float radius = Math.min(width, height) * RADIUS_FRACTION;
            float thickness = Math.max(2F, radius * 0.12F);
            double angle = Math.toRadians(worldYaw - cameraYaw);
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            color = (alpha << 24) | 0x991F22;
            for (int i = 0; i <= SEGMENTS; i++) {
                float x = cos * UNIT_X[i] - sin * UNIT_Y[i];
                float y = sin * UNIT_X[i] + cos * UNIT_Y[i];
                float inner = radius - thickness * TAPER[i];
                points[i * 4] = width * .5F + x * radius;
                points[i * 4 + 1] = height * .5F + y * radius;
                points[i * 4 + 2] = width * .5F + x * inner;
                points[i * 4 + 3] = height * .5F + y * inner;
            }
        }
    }
}
