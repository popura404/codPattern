package com.cdp.codpattern.client.render.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/** Render-thread camera. Never replaces the camera entity, changes game mode or moves the player. */
@Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT)
public final class DeploymentCamera implements AutoCloseable {
    public enum Mode { FREE, TOP, EYE }
    public record Ray(Vec3 origin, Vec3 direction) { }
    public record Pixel(double x, double y, double depth) { }
    private record Pose(Mode mode, Vec3 position, float yaw, float pitch, double span) { }
    private static DeploymentCamera active;
    private static boolean registered;
    private static final double DEFAULT_SPAN = 54;
    private final DeploymentProjection projection = new DeploymentProjection();
    private final CameraGesture gesture = new CameraGesture();
    private Pose pose = new Pose(Mode.FREE, Vec3.ZERO, 0, 0, DEFAULT_SPAN);
    private Pose beforePreview, beforeTop;
    private Screen owner;
    private LocalPlayer player;
    private boolean hudHidden, suspended;
    private int keys;
    private double speed = 12;
    private long frameTime;

    public DeploymentCamera() { update(); }
    public static DeploymentCamera current() {
        var camera = active;
        return camera != null && Minecraft.getInstance().screen == camera.owner ? camera : null;
    }

    // Forge still runs HUD overlays when a Screen is open, even with hideGui set.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideMatchHud(RenderGuiEvent.Pre event) {
        if (current() != null) event.setCanceled(true);
    }

    /** Keep held-gun camera animation and recoil from desynchronizing the inverse projection. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void angles(ViewportEvent.ComputeCameraAngles event) {
        var editor = current();
        if (editor == null || event.getCamera() != Minecraft.getInstance().gameRenderer.getMainCamera()) return;
        event.setYaw(editor.yaw());
        event.setPitch(editor.pitch());
        event.setRoll(0);
    }

    public void open() {
        if (active == this) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen == null) return;
        if (active != null) active.close();
        if (!registered) {
            MinimapClient.registerSuppression(ResourceLocation.fromNamespaceAndPath("codpattern", "deployment"),
                    () -> current() != null);
            registered = true;
        }
        owner = mc.screen;
        player = mc.player;
        hudHidden = mc.options.hideGui;
        mc.options.hideGui = true;
        // Minecraft.setScreen owns mouse capture and restores it only when returning to gameplay.
        if (mc.mouseHandler.isMouseGrabbed()) mc.mouseHandler.releaseMouse();
        active = this;
        if (suspended) {
            suspended = false;
            frameTime = 0;
            update();
        } else home();
    }

    public void suspend() {
        suspended = true;
        detach();
    }

    @Override public void close() {
        suspended = false;
        detach();
        beforeTop = beforePreview = null;
    }

    private void detach() {
        cancel();
        if (active == this) {
            active = null;
            Minecraft.getInstance().options.hideGui = hudHidden;
        }
        player = null;
        owner = null;
    }

    public void viewport(int width, int height, int left, int top, int right, int bottom) {
        if (projection.viewport(width, height, left, top, right, bottom)) {
            gesture.cancel();
            update();
        }
    }

    public Mode mode() { return pose.mode; }
    public Vec3 position() { return pose.position; }
    public float yaw() { return pose.yaw; }
    public float pitch() { return pose.pitch; }
    public double speed() { return speed; }
    public double span() { return pose.span; }
    public boolean contains(double x, double y) { return projection.contains(x, y); }
    public Ray ray(double x, double y) { return projection.ray(x, y); }
    public Pixel project(Vec3 point) { return projection.project(point); }
    public Matrix4f applyProjection(Matrix4f into) { return projection.apply(into); }
    public boolean dragging() { return gesture.dragging(); }
    public boolean detached() { return player != null && player.getEyePosition().distanceToSqr(position()) > 1; }

    private void update() {
        if (pose.span > projection.spanLimit())
            pose = new Pose(mode(), position(), yaw(), pitch(), projection.spanLimit());
        projection.update(mode(), position(), yaw(), pitch(), pose.span);
    }

    private void set(Pose next) {
        pose = next;
        update();
    }

    public void home() {
        cancel();
        beforeTop = beforePreview = null;
        if (player != null) {
            set(new Pose(Mode.FREE, player.getEyePosition(), player.getYRot(), player.getXRot(), DEFAULT_SPAN));
        }
    }

    public void free() {
        leavePreview();
        if (mode() != Mode.TOP) return;
        cancel();
        if (beforeTop != null && allowed(beforeTop.position)) set(beforeTop);
        else home();
        beforeTop = null;
    }

    // Cylindrical terrain fog also uses vertical distance. Leave room for eye height and uneven floors.
    static double topOffset(int chunks) {
        return Mth.clamp(chunks * 16.0 - 10.0, 16.0, 42.0);
    }

    private double topOffset() {
        return player == null ? 42.0 : topOffset(Minecraft.getInstance().options.getEffectiveRenderDistance());
    }

    public void top() {
        leavePreview();
        if (mode() == Mode.TOP) return;
        cancel();
        beforeTop = pose;
        double limit = player == null ? Double.POSITIVE_INFINITY : player.getEyeY() + DeploymentPicking.MAX_CAMERA_Y;
        var up = new Vec3(position().x, Math.min(limit, position().y + topOffset()), position().z);
        set(new Pose(Mode.TOP, up, 180, 90, DEFAULT_SPAN));
    }

    public boolean preview(Vec3 feet, float yaw) {
        var eye = feet.add(0, 1.62, 0);
        if (!Float.isFinite(yaw) || !allowed(eye)) return false;
        cancel();
        if (mode() != Mode.EYE) beforePreview = pose;
        set(new Pose(Mode.EYE, eye, yaw, 0, pose.span));
        return true;
    }

    public boolean leavePreview() {
        if (mode() != Mode.EYE) return false;
        cancel();
        if (beforePreview != null && allowed(beforePreview.position)) set(beforePreview);
        else home();
        beforePreview = null;
        return true;
    }

    public boolean focus(Vec3 point) {
        if (!allowed(point)) return false;
        leavePreview();
        cancel();
        if (mode() == Mode.TOP) {
            double maxY = player == null ? Double.POSITIVE_INFINITY : player.getEyeY() + DeploymentPicking.MAX_CAMERA_Y;
            var above = new Vec3(point.x, Math.min(maxY, Mth.clamp(position().y, point.y + 16, point.y + topOffset())), point.z);
            set(new Pose(Mode.TOP, above, 180, 90, 26));
            return true;
        }
        for (int dz : new int[]{16, -16, 5, -5, 0}) {
            var candidate = point.add(0, 12, dz);
            if (!allowed(candidate)) continue;
            float angle = (float) Math.toDegrees(Math.atan2(12, Math.abs(dz)));
            set(new Pose(Mode.FREE, candidate, dz >= 0 ? 180 : 0, angle, pose.span));
            return true;
        }
        return false;
    }

    public boolean locate(double x, double z) {
        leavePreview();
        cancel();
        return move(new Vec3(x, position().y, z), yaw(), pitch());
    }

    private boolean allowed(Vec3 p) {
        if (!Double.isFinite(p.x) || !Double.isFinite(p.y) || !Double.isFinite(p.z)) return false;
        if (player == null) return true;
        int radius = Math.min(DeploymentPicking.MAX_CAMERA_XZ,
                Math.max(1, Minecraft.getInstance().options.getEffectiveRenderDistance() - 1) * 16);
        return Math.abs(p.y - player.getEyeY()) <= DeploymentPicking.MAX_CAMERA_Y
                && Mth.square(p.x - player.getX()) + Mth.square(p.z - player.getZ()) <= radius * radius
                && player.level().hasChunkAt(BlockPos.containing(p));
    }

    boolean move(Vec3 p, float yaw, float pitch) {
        if (!allowed(p)) return false;
        set(new Pose(mode(), p, Mth.wrapDegrees(yaw), pitch, pose.span));
        return true;
    }

    public boolean press(double x, double y, int button, Vec3 pivot) {
        return gesture.press(this, x, y, button, pivot, modifiers());
    }
    public boolean drag(double x, double y, int button) {
        return gesture.drag(this, x, y, button, modifiers());
    }
    public boolean release(double x, double y, int button) {
        return gesture.release(this, x, y, button, modifiers());
    }
    private static int modifiers() {
        return (Screen.hasControlDown() ? 1 : 0) | (Screen.hasShiftDown() ? 2 : 0) | (Screen.hasAltDown() ? 4 : 0);
    }

    double unitsPerPixel(double depth) { return projection.unitsPerPixel(depth); }

    public boolean scroll(double x, double y, double delta) {
        if (mode() == Mode.EYE || !contains(x, y) || delta == 0) return false;
        gesture.cancel();
        if (mode() == Mode.FREE) speed = Mth.clamp(speed * Math.pow(1.2, delta), 1, 80);
        else {
            var prior = pose;
            var anchor = ray(x, y).origin;
            double span = Mth.clamp(pose.span * Math.pow(.82, delta), 4, projection.spanLimit());
            set(new Pose(mode(), position(), yaw(), pitch(), span));
            if (!move(position().add(anchor.subtract(ray(x, y).origin)), yaw(), pitch())) set(prior);
        }
        return true;
    }

    public boolean key(int key, boolean down) {
        if (mode() == Mode.EYE) return false;
        int mask = switch (key) {
            case GLFW.GLFW_KEY_W -> 1;
            case GLFW.GLFW_KEY_S -> 2;
            case GLFW.GLFW_KEY_A -> 4;
            case GLFW.GLFW_KEY_D -> 8;
            case GLFW.GLFW_KEY_SPACE -> 16;
            case GLFW.GLFW_KEY_LEFT_SHIFT -> 32;
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> 64;
            default -> 0;
        };
        if (!down && (key == GLFW.GLFW_KEY_LEFT_CONTROL || key == GLFW.GLFW_KEY_RIGHT_CONTROL
                || key == GLFW.GLFW_KEY_LEFT_SUPER || key == GLFW.GLFW_KEY_RIGHT_SUPER)) gesture.cancel();
        if (down) keys |= mask;
        else keys &= ~mask;
        return mask != 0;
    }

    public void cancel() {
        keys = 0;
        frameTime = 0;
        gesture.cancel();
    }

    public void tick() {
        var mc = Minecraft.getInstance();
        if (mc.player != player || !mc.isWindowActive() || mc.getOverlay() != null) cancel();
        else if (!allowed(position())) home();
    }

    /** Called before world projection, so the terrain, markers and pointer all use the same pose. */
    public void frame(long now) {
        if (keys != 0 && frameTime != 0) advance(Math.min(.075, (now - frameTime) / 1e9));
        frameTime = now;
    }

    void advance(double seconds) {
        int forward = ((keys & 1) != 0 ? 1 : 0) - ((keys & 2) != 0 ? 1 : 0);
        int side = ((keys & 8) != 0 ? 1 : 0) - ((keys & 4) != 0 ? 1 : 0);
        int up = mode() == Mode.TOP ? 0 : ((keys & 16) != 0 ? 1 : 0) - ((keys & 96) != 0 ? 1 : 0);
        if ((forward | side | up) == 0) return;
        Vec3 movement = CameraGesture.forward(yaw(), mode() == Mode.TOP ? 0 : pitch()).scale(forward)
                .add(CameraGesture.right(yaw()).scale(side)).add(0, up, 0).normalize();
        move(position().add(movement.scale(seconds * speed)), yaw(), pitch());
    }
}
