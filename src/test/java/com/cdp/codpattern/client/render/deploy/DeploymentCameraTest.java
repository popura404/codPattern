package com.cdp.codpattern.client.render.deploy;

import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;

/** Camera math and gesture state. Actual GPU and Forge integration are checked by runClient. */
public final class DeploymentCameraTest {
    public static void main(String[] args) {
        for (int[] size : new int[][]{{960, 540}, {1280, 720}, {1920, 1080}, {3440, 1440}, {713, 349}}) {
            roundTrip(size[0], size[1]);
        }
        check(DeploymentCamera.topOffset(2) == 22 && DeploymentCamera.topOffset(3) == 38
                && DeploymentCamera.topOffset(6) == 42, "terrain must remain inside low-distance fog");
        gestures();
        navigation();
        for (int count : new int[]{50, 500, 2000}) measure(count);
    }

    private static void roundTrip(int width, int height) {
        var camera = new DeploymentCamera();
        int left = 118, top = 40, right = width - 202, bottom = height - 28;
        camera.viewport(width, height, left, top, right, bottom);
        check(camera.ray(left - .01, 100) == null && camera.ray(right, 100) == null
                && camera.ray(180, bottom) == null, "panel strip is not interactive");
        var center = camera.ray((left + right) / 2d, (top + bottom) / 2d);
        check(center.direction().distanceTo(new Vec3(0, 0, 1)) < 1e-5, "shifted optical center");
        check(camera.project(new Vec3(0, 0, -1)) == null, "behind camera");
        camera.move(new Vec3(29_000_000, 64.25, -28_000_000), -117, 31);
        for (boolean orthographic : new boolean[]{false, true}) {
            if (orthographic) camera.top();
            for (int ix = 1; ix <= 5; ix++) for (int iy = 1; iy <= 5; iy++) {
                double x = left + ix * (right - left) / 6d, y = top + iy * (bottom - top) / 6d;
                var ray = camera.ray(x, y);
                var target = ray.origin().add(ray.direction().scale(30));
                var pixel = camera.project(target);
                check(pixel != null && Math.abs(pixel.x() - x) < .03 && Math.abs(pixel.y() - y) < .03,
                        "projection inverse " + width + " " + height + " " + camera.mode() + " " + pixel);
                if (orthographic) check(ray.direction().equals(new Vec3(0, -1, 0))
                        && ray.origin().y == camera.position().y, "parallel vertical rays at camera height");
                else check(ray.origin().equals(camera.position()), "perspective origin");
            }
        }
        var before = camera.ray(left + 14, top + 30).origin();
        check(before.distanceTo(camera.ray(left + 20, top + 30).origin()) > 0, "orthographic pixel origins");
        camera.scroll(left + 14, top + 30, 2);
        check(before.distanceTo(camera.ray(left + 14, top + 30).origin()) < .0001, "cursor locked zoom");
    }

    private static void gestures() {
        var c = new DeploymentCamera();
        c.viewport(960, 540, 100, 40, 760, 500);
        var g = new CameraGesture();
        var pivot = c.ray(280, 210).direction().scale(28);
        g.press(c, 280, 210, 0, pivot, 1);
        g.drag(c, 313, 245, 0, 1);
        var pixel = c.project(pivot);
        check(pixel != null && Math.abs(pixel.x() - 280) < .01 && Math.abs(pixel.y() - 210) < .01,
                "off-axis orbit preserves pivot under the original cursor");
        check(!g.release(c, 313, 245, 0, 1), "orbit cannot place");
        var start = c.position();
        float yaw = c.yaw(), pitch = c.pitch();
        g.press(c, 300, 200, 1, pivot, 1);
        g.drag(c, 330, 260, 1, 1);
        check(c.position().distanceTo(start) > 1 && c.yaw() == yaw && c.pitch() == pitch, "pan preserves yaw and pitch");
        check(!g.release(c, 330, 260, 1, 0), "modifier released");
        g.press(c, 280, 210, 1, null, 0);
        g.drag(c, 302, 219, 1, 0);
        check(!g.release(c, 280, 210, 1, 0), "drag returning to origin is still a drag");
        g.press(c, 280, 210, 1, null, 0);
        g.drag(c, 90, 210, 1, 0);
        check(!g.release(c, 280, 210, 1, 0), "leaving viewport cancels");
        g.press(c, 280, 210, 1, null, 0);
        g.cancel();
        check(!g.release(c, 280, 210, 1, 0), "focus loss cancels");
        g.press(c, 280, 210, 1, null, 0);
        check(g.release(c, 281, 210, 1, 0) && !g.release(c, 281, 210, 1, 0), "one click, one placement");
    }

    private static void navigation() {
        var camera = new DeploymentCamera();
        camera.viewport(960, 540, 0, 0, 960, 540);
        camera.key(GLFW.GLFW_KEY_W, true);
        camera.key(GLFW.GLFW_KEY_D, true);
        camera.advance(.5);
        check(Math.abs(camera.position().length() - camera.speed() / 2) < .001, "diagonal speed");
        camera.cancel();
        var free = camera.position();
        camera.advance(1);
        check(free.equals(camera.position()), "focus loss cancels held keys");
        camera.top();
        var top = camera.position();
        check(camera.preview(new Vec3(8.5, 65, -2.5), 78) && Math.abs(camera.position().y - 66.62) < .001
                && camera.yaw() == 78, "standing eye position");
        var g = new CameraGesture();
        g.press(camera, 300, 240, 1, null, 0);
        check(!g.release(camera, 300, 240, 1, 0), "preview forbids placement");
        check(camera.leavePreview() && camera.position().equals(top), "restore top");
        camera.free();
        check(camera.position().equals(free), "restore free");
        camera.focus(Vec3.ZERO);
        var p = camera.project(Vec3.ZERO);
        check(p != null && Math.abs(p.x() - 480) < .01 && Math.abs(p.y() - 270) < .01, "focus");
    }

    private static void measure(int count) {
        var c = new DeploymentCamera();
        c.viewport(960, 540, 120, 60, 760, 490);
        var points = new Vec3[count];
        for (int i = 0; i < count; i++) points[i] = new Vec3(i % 73 - 36, 0, (i * 13 % 97) - 48);
        var ns = new long[500];
        long visible = 0;
        for (int run = -200; run < ns.length; run++) {
            c.move(new Vec3(0, 12, 0), run, 25);
            long start = System.nanoTime();
            for (var point : points) if (c.project(point) != null) visible++;
            if (run >= 0) ns[run] = System.nanoTime() - start;
        }
        Arrays.sort(ns);
        check(visible > 0 && visible < 700L * count, "screen culling");
        System.out.printf("Projection only %d markers P50/P95/P99 %.2f/%.2f/%.2f us%n",
                count, ns[249] / 1e3, ns[474] / 1e3, ns[494] / 1e3);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
