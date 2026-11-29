package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.state.ClientMatchStateStore;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class DamageDirectionClientCompatTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        checkPulses();
        checkArc(0, 0, 0);
        checkArc(90, 0, 90);
        checkArc(-90, 0, -90);
        checkArc(180, 0, 180);
        checkArc(0, 90, -90);
        checkArc(179, -179, -2);
        checkLifecycle();
        System.out.println("PASS damage direction merging, fade, rendered geometry and room lifecycle");
    }

    private static void checkPulses() {
        DamageDirectionState state = new DamageDirectionState();
        state.add(171, 10);
        state.add(-166, 12);
        require(state.pulses().equals(List.of(new DamageDirectionState.Pulse(-166, 12))), "wraparound refresh");
        DamageDirectionState.Pulse pulse = state.pulses().get(0);
        near(.65, pulse.opacity(15, .99F));
        near(.65, pulse.opacity(16, 0));
        near(.325, pulse.opacity(24, 0));
        near(.0203125, pulse.opacity(31, .5F));
        near(0, pulse.opacity(32, 0));
        state.expire(32);
        require(state.pulses().isEmpty(), "expired entry");
        for (int yaw : new int[]{0, 40, 115, 23, 180}) state.add(yaw, 40);
        require(state.pulses().stream().map(DamageDirectionState.Pulse::worldYaw).toList()
                .equals(List.of(115F, 23F, 180F)), "nearest sector and least-recent eviction");
        state.clear();
        state.add(0, 41);
        state.add(25, 42);
        state.add(Float.NaN, 42);
        require(state.pulses().equals(List.of(new DamageDirectionState.Pulse(25, 42))), "inclusive merge edge");
    }

    private static void checkArc(float sourceYaw, float cameraYaw, float expectedAngle) {
        List<Vector3f> points = new ArrayList<>();
        VertexConsumer collector = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
                new Class<?>[]{VertexConsumer.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "vertex" -> points.add(((Matrix4f) args[0]).transformPosition(
                                (float) args[1], (float) args[2], (float) args[3], new Vector3f()));
                        case "color" -> require((int) args[0] == 0xA6991F22, "dark red arc at 65% opacity");
                        case "endVertex" -> { return null; }
                        default -> throw new AssertionError(method.getName());
                    }
                    return proxy;
                });
        DamageDirectionState.Pulse pulse = new DamageDirectionState.Pulse(sourceYaw, 0);
        DamageDirectionClient.drawPulse(collector, new PoseStack(), 500, 240, sourceYaw, cameraYaw,
                Math.round(255 * pulse.opacity(0, 0)));
        require(!points.isEmpty() && points.size() % 4 == 0, "quad mesh");
        double min = 360, max = -360, outerRadius = 0;
        for (Vector3f point : points) {
            double x = point.x - 250, y = point.y - 120;
            double angle = Math.IEEEremainder(Math.toDegrees(Math.atan2(x, -y)) - expectedAngle, 360);
            min = Math.min(min, angle);
            max = Math.max(max, angle);
            outerRadius = Math.max(outerRadius, Math.hypot(x, y));
        }
        near(-24.375, min);
        near(24.375, max);
        near(240 * .30, outerRadius);
    }

    private static void checkLifecycle() throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Field bootstrapFlag = Bootstrap.class.getDeclaredField("isBootstrapped");
        bootstrapFlag.setAccessible(true);
        bootstrapFlag.setBoolean(null, true);
        require(!BuiltInRegistries.REGISTRY.keySet().isEmpty(), "registry bootstrap");
        ClientMatchStateStore store = new ClientMatchStateStore();
        String room = "frontline|alpha";
        String addon = "example|beta";
        Field stateField = DamageDirectionClient.class.getDeclaredField("STATE");
        stateField.setAccessible(true);
        DamageDirectionState state = (DamageDirectionState) stateField.get(null);
        store.setRoomContext(room);
        state.add(0, 0);
        store.setRoomContext(room);
        require(state.pulses().size() == 1, "roster refresh in same room");
        store.setDeathCam("attacker", 20, false, Float.NaN, Float.NaN);
        require(state.pulses().isEmpty(), "death camera");
        store.clearDeathCam();
        state.add(0, 0);
        store.updatePhase("PLAYING", 200);
        require(state.pulses().isEmpty(), "phase transition");
        state.add(0, 0);
        store.updatePhase("PLAYING", 180);
        require(state.pulses().size() == 1, "phase refresh");
        store.updateTeamPlayers(addon, 1, Map.of());
        require(state.pulses().isEmpty(), "room change by roster");
        Field roomKey = DamageDirectionClient.class.getDeclaredField("roomKey");
        roomKey.setAccessible(true);
        roomKey.set(null, addon);
        state.add(0, 0);
        ClientModeRuntimeState.update(snapshot(addon, "ALIVE", 1));
        ClientModeRuntimeState.update(snapshot(addon, "BUY", 0));
        require(state.pulses().size() == 1, "stale addon snapshot");
        ClientModeRuntimeState.update(snapshot(addon, "BUY", 2));
        require(state.pulses().isEmpty(), "addon phase transition");
        state.add(0, 0);
        store.clearRoomContext();
        require(state.pulses().isEmpty(), "leave");
        state.add(0, 0);
        store.resetMatchState();
        require(state.pulses().isEmpty(), "disconnect");
        ClientModeRuntimeState.clear(addon);
        ModeModules.freeze();
        ClientMatchState.setRoomContext(addon);
        DamageDirectionClient.receive(RoomId.decode(addon), 90);
        require(state.pulses().isEmpty() && "".equals(roomKey.get(null)), "unregistered mode ignores direction packets");
        DamageDirectionClient.receive(RoomId.decode(room), 90);
        require(state.pulses().isEmpty() && "".equals(roomKey.get(null)), "delayed packet from previous room");
        ClientMatchState.clearRoomContext();
    }

    private static ModeRuntimeStateSnapshot snapshot(String room, String phase, int revision) {
        return new ModeRuntimeStateSnapshot(room, phase, 200, List.of(), Map.of(), List.of(), revision);
    }

    private static void near(double expected, double actual) {
        require(Math.abs(expected - actual) < .001, "expected " + expected + " got " + actual);
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
