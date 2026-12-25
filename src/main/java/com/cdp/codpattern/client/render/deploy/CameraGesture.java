package com.cdp.codpattern.client.render.deploy;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import static com.cdp.codpattern.client.render.deploy.DeploymentCamera.Mode;

/** One pointer gesture. Modifier changes and leaving the viewport invalidate the entire click. */
final class CameraGesture {
    private static final int CTRL = 1;
    private static final double THRESHOLD_SQUARED = 9;
    private int button = -1, modifiers;
    private double x0, y0;
    private boolean moved;
    private Vec3 start, pivot, offset;
    private float yaw, pitch;
    private double scale;

    boolean dragging() { return button >= 0 && moved; }
    void cancel() {
        button = -1;
        start = pivot = offset = null;
    }

    boolean press(DeploymentCamera c, double x, double y, int button, Vec3 target, int modifiers) {
        if (this.button >= 0 || !c.contains(x, y) || button < 0 || button > 1 || (modifiers & 4) != 0) {
            cancel();
            return false;
        }
        this.button = button;
        this.modifiers = modifiers;
        moved = false;
        x0 = x;
        y0 = y;
        start = c.position();
        yaw = c.yaw();
        pitch = c.pitch();
        pivot = target == null ? start.add(c.ray(x, y).direction().scale(24)) : target;
        Vec3 delta = start.subtract(pivot);
        Vec3 forward = forward(yaw, pitch), right = right(yaw);
        offset = new Vec3(delta.dot(right), delta.dot(right.cross(forward)), delta.dot(forward));
        scale = c.unitsPerPixel(Math.max(.25, -offset.z));
        return true;
    }

    boolean drag(DeploymentCamera c, double x, double y, int button, int modifiers) {
        if (this.button != button || this.modifiers != modifiers || !c.contains(x, y)) {
            cancel();
            return false;
        }
        double dx = x - x0, dy = y - y0;
        if (!moved && dx * dx + dy * dy < THRESHOLD_SQUARED) return true;
        moved = true;
        boolean ctrl = (modifiers & CTRL) != 0;
        if (c.mode() == Mode.TOP) {
            if (button == 0 || ctrl) c.move(start.add(-dx * scale, 0, -dy * scale), yaw, pitch);
        } else if (c.mode() == Mode.FREE && ctrl && button == 1) {
            var right = right(yaw);
            var up = right.cross(forward(yaw, pitch));
            c.move(start.add(right.scale(-dx * scale)).add(up.scale(dy * scale)), yaw, pitch);
        } else {
            float turn = yaw + (float) (dx * .32);
            float tilt = Mth.clamp(pitch + (float) (dy * .32), -89.5f, 89.5f);
            var next = start;
            if (c.mode() == Mode.FREE && ctrl) {
                // Keep the pivot's full view-space offset, including its off-axis displacement.
                var right = right(turn);
                var forward = forward(turn, tilt);
                next = pivot.add(right.scale(offset.x)).add(right.cross(forward).scale(offset.y))
                        .add(forward.scale(offset.z));
            }
            c.move(next, turn, tilt);
        }
        return true;
    }

    boolean release(DeploymentCamera c, double x, double y, int button, int modifiers) {
        boolean pick = this.button == 1 && button == 1 && this.modifiers == 0 && modifiers == 0
                && !moved && c.mode() != Mode.EYE && c.contains(x, y)
                && Mth.square(x - x0) + Mth.square(y - y0) < THRESHOLD_SQUARED;
        cancel();
        return pick;
    }

    static Vec3 forward(float yaw, float pitch) {
        double a = Math.toRadians(yaw), b = Math.toRadians(pitch);
        return new Vec3(-Math.sin(a) * Math.cos(b), -Math.sin(b), Math.cos(a) * Math.cos(b));
    }

    static Vec3 right(float yaw) {
        double a = Math.toRadians(yaw);
        return new Vec3(-Math.cos(a), 0, -Math.sin(a));
    }
}
