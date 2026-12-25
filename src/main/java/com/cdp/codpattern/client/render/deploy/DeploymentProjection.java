package com.cdp.codpattern.client.render.deploy;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.cdp.codpattern.client.render.deploy.DeploymentCamera.*;

/** Projects relative to the camera, retaining precision near Minecraft's world border. */
final class DeploymentProjection {
    private static final float NEAR = .05f;
    private static final float FAR = 2048;
    private final Matrix4f projection = new Matrix4f();
    private final Matrix4f clip = new Matrix4f();
    private final Matrix4f inverse = new Matrix4f();
    private int width = 1, height = 1, left, top, right = 1, bottom = 1;
    private Vec3 origin = Vec3.ZERO;
    private boolean orthographic;
    private double scale;

    boolean viewport(int width, int height, int left, int top, int right, int bottom) {
        if (width == this.width && height == this.height && this.left == left && this.top == top
                && this.right == right && this.bottom == bottom) return false;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        return true;
    }

    boolean contains(double x, double y) {
        return left <= x && x < right && top <= y && y < bottom;
    }

    double spanLimit() {
        return Math.max(4, 192 * Math.min(1, Math.max(1, bottom - top) / (double) Math.max(1, right - left)));
    }

    void update(Mode mode, Vec3 position, float yaw, float pitch, double span) {
        origin = position;
        orthographic = mode == Mode.TOP;
        float w = Math.max(1, right - left), h = Math.max(1, bottom - top);
        float aspect = w / h;
        // The render target stays full size. Move the optical axis into the unobscured workspace.
        projection.translation((left + right) / (float) width - 1, 1 - (top + bottom) / (float) height, 0)
                .scale(w / width, h / height, 1);
        if (orthographic) {
            float y = (float) span / 2, x = y * aspect;
            projection.ortho(-x, x, -y, y, NEAR, FAR);
            scale = span / h;
        } else {
            float fov = (float) Math.toRadians(mode == Mode.EYE ? 74 : 64);
            projection.perspective(fov, aspect, NEAR, FAR);
            scale = 2 * Math.tan(fov / 2) / h;
        }
        // GameRenderer applies pitch first, then Minecraft yaw plus 180 degrees.
        clip.set(projection).rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw + 180f));
        clip.invert(inverse);
    }

    Matrix4f apply(Matrix4f destination) { return destination.set(projection); }
    double unitsPerPixel(double depth) { return orthographic ? scale : scale * depth; }

    Ray ray(double x, double y) {
        if (!contains(x, y)) return null;
        var p = new Vector3f((float) (2 * x / width - 1), (float) (1 - 2 * y / height), -1).mulProject(inverse);
        if (orthographic) {
            // A different entry point per pixel; preserve the exact authorized camera altitude.
            return new Ray(origin.add(p.x, 0, p.z), new Vec3(0, -1, 0));
        }
        return new Ray(origin, new Vec3(p.x, p.y, p.z).normalize());
    }

    Pixel project(Vec3 point) {
        // Do not allocate a temporary vector for every off-screen marker.
        double x = point.x - origin.x, y = point.y - origin.y, z = point.z - origin.z;
        double w = clip.m03()*x + clip.m13()*y + clip.m23()*z + clip.m33();
        double depth = orthographic ? -y : w;
        if (depth < NEAR || depth > FAR) return null;
        double sx = ((clip.m00()*x + clip.m10()*y + clip.m20()*z + clip.m30()) / w + 1) * width / 2;
        double sy = (1 - (clip.m01()*x + clip.m11()*y + clip.m21()*z + clip.m31()) / w) * height / 2;
        return contains(sx, sy) ? new Pixel(sx, sy, depth) : null;
    }
}
