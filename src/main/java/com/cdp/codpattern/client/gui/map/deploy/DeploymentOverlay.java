package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Arrays;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** World primitives are depth-tested. Only compact, nonoverlapping captions are drawn in GUI space. */
@Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT)
public final class DeploymentOverlay {
    private static final int CORAL = 0xFFFF8372;
    private static final int[] COLORS = {CORAL, BLUE, 0xFFA9E387, 0xFFBD9EF9, 0xFF66E8C9};
    static int color(int key) { return COLORS[Math.floorMod(key, COLORS.length)]; }
    private static final double[] CIRCLE = new double[17];
    static {
        for (int i = 0; i <= 16; ++i) CIRCLE[i] = Math.sin(i * Math.PI / 8) * .36;
    }

    private static final class Marker {
        final Point point;
        final Vec3 foot, anchor, arrow;
        final String label;
        final int color;
        DeploymentCamera.Pixel pixel;

        Marker(Point point, int color, int number) {
            this.point = point;
            this.foot = Vec3.atBottomCenterOf(point.pos()).add(0, .055, 0);
            this.anchor = foot.add(0, .55, 0);
            this.arrow = Vec3.directionFromRotation(0, point.yaw());
            this.label = point.team() + (point.kind() == SpawnPointKind.INITIAL ? " " : " +") + number + (point.source() < 0 ? " *" : "");
            this.color = color;
        }
    }

    private final DeploymentCamera camera;
    final ElementOverlay elements;
    private final ArrayList<Marker> markers = new ArrayList<>();
    private boolean[] occupied = new boolean[0];
    private int left, top, right, bottom, cols;
    private DeploymentSnapshot map;
    private AABB area;
    private Vec3 cornerA, cornerB;
    private BlockPos a, b;
    private AABB usable;
    private String size;

    void selection(BlockPos first, BlockPos second) {
        if (java.util.Objects.equals(a, first) && java.util.Objects.equals(b, second)) return;
        a = first;
        b = second;
        usable = a == null || b == null ? null : new AreaData(a, b).getAABB();
        size = usable == null ? "" : (1 + (int) usable.getXsize()) + " × " + (1 + (int) usable.getYsize())
                + " × " + (1 + (int) usable.getZsize());
    }

    int cornerAt(double x, double y, BlockPos start, BlockPos end) {
        double first = distance(start, x, y);
        double second = distance(end, x, y);
        return Math.min(first, second) > 13 ? 0 : first < second ? 1 : 2;
    }

    private double distance(BlockPos pos, double x, double y) {
        var p = pos == null ? null : camera.project(Vec3.atCenterOf(pos));
        return p == null ? Double.POSITIVE_INFINITY : Math.hypot(x - p.x(), y - p.y());
    }
    private String dimensions;
    private Marker chosen;
    private BlockPos floor;
    private Vec3 ghost, direction;
    private float ghostYaw;

    void ghost(BlockPos ground, float angle) {
        if (ground == null) {
            ghost = null;
            floor = null;
        } else if (!ground.equals(floor) || ghost == null || ghostYaw != angle) {
            floor = ground;
            ghostYaw = angle;
            ghost = Vec3.atBottomCenterOf(ground.above()).add(0, .055, 0);
            direction = Vec3.directionFromRotation(0, angle);
        }
    }
    private Vec3 projectedFrom;
    private double span;
    private float yaw, pitch;
    private Point lastSelected;

    DeploymentOverlay(DeploymentCamera camera) {
        this.camera = camera;
        this.elements = new ElementOverlay(camera);
    }

    void clear() {
        rebuild(null);
        chosen = null;
        lastSelected = null;
        selection(null, null);
        ghost(null, 0);
        elements.clear();
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        if (Minecraft.getInstance().screen instanceof DeploymentScreen screen && screen.viewport() != null)
            screen.viewport().renderWorld(event);
    }

    void resize(int x, int y, int w, int h) {
        if (left == x && top == y && right == x + w && bottom == y + h) return;
        projectedFrom = null;
        left = x;
        top = y;
        right = x + w;
        bottom = y + h;
        cols = Math.max(1, (w + 7) / 8);
        occupied = new boolean[cols * Math.max(1, (h + 3) / 4)];
        elements.resize(x,y,w,h);
    }

    private void rebuild(DeploymentSnapshot data) {
        projectedFrom = null;
        markers.clear();
        map = data;
        area = null;
        if (data == null) return;
        area = new AreaData(data.first(), data.second()).getBlockInclusiveAABB();
        cornerA = Vec3.atCenterOf(data.first());
        cornerB = Vec3.atCenterOf(data.second());
        dimensions = (int) area.getXsize() + " × " + (int) area.getYsize() + " × " + (int) area.getZsize();
        int[][] counts = new int[data.teams().size()][SpawnPointKind.values().length];
        for (var point : data.points()) {
            if (!data.dimension().equals(point.dimension())) continue;
            int index = data.teams().indexOf(point.team());
            if (index >= 0) markers.add(new Marker(point, COLORS[index % COLORS.length], ++counts[index][point.kind().ordinal()]));
        }
    }

    Point pointAt(double x, double y) {
        double best = 15 * 15;
        Point result = null;
        for (var marker : markers) {
            var p = marker.pixel;
            if (p == null) continue;
            double dx = p.x() - x, dy = p.y() - y;
            double distance = dx * dx + dy * dy;
            if (distance < best) {
                result = marker.point;
                best = distance;
            }
        }
        return result;
    }

    void renderWorld(RenderLevelStageEvent event, DeploymentSnapshot data, Point selected, BlockPos hover,
                     boolean bounds, boolean grid, BlockPos measureA, BlockPos measureB) {
        if (map != data) rebuild(data);
        var stack = event.getPoseStack();
        var source = Minecraft.getInstance().renderBuffers().bufferSource();
        var lines = source.getBuffer(RenderType.lines());
        Vec3 eye = event.getCamera().getPosition();
        var pen = new Pen(stack, lines, eye);
        if (bounds && area != null) {
            pen.box(area, a != null || b != null ? 0xA0849EB1 : GOLD);
            pen.box(new AABB(map.first()).inflate(.008), CORAL);
            pen.box(new AABB(map.second()).inflate(.008), BLUE);
        }
        if (a != null) pen.box(new AABB(a).inflate(.01), CORAL);
        if (b != null) pen.box(new AABB(b).inflate(.01), BLUE);
        if (usable != null) {
            pen.box(usable.expandTowards(1, 1, 1), GOLD);
            pen.box(usable.inflate(.003), 0xFF66E8C9);
        }
        if (hover != null) pen.box(new AABB(hover).inflate(.006), WHITE);
        if (grid && hover != null) pen.grid(hover);
        if (measureA != null) {
            pen.box(new AABB(measureA).inflate(.01), GOLD);
            var end = measureB == null ? hover : measureB;
            if (end != null) {
                var a = Vec3.atCenterOf(measureA);
                var b = Vec3.atCenterOf(end);
                pen.line(a.x, a.y, a.z, b.x, b.y, b.z, GOLD);
                pen.box(new AABB(end).inflate(.01), BLUE);
            }
        }
        if (ghost != null) pen.marker(ghost, direction, 0xFF66E8C9, false, 0);
        elements.render(pen, bounds && a == null && b == null, usable);
        chosen = null;
        boolean project = !camera.position().equals(projectedFrom) || span != camera.span()
                || yaw != camera.yaw() || pitch != camera.pitch() || selected != lastSelected;
        projectedFrom = camera.position();
        span = camera.span();
        yaw = camera.yaw();
        pitch = camera.pitch();
        lastSelected = selected;
        for (var marker : markers) {
            double distance = marker.foot.distanceToSqr(eye);
            boolean focus = marker.point == selected;
            if (project) marker.pixel = !focus && distance > 224 * 224 ? null : camera.project(marker.anchor);
            if (marker.pixel == null) continue;
            if (focus) chosen = marker;
            int color = usable != null && !usable.contains(marker.foot) ? 0xFFFF364E : marker.color;
            pen.marker(marker.foot, marker.arrow, focus ? GOLD : color, focus, distance);
        }
        source.endBatch(RenderType.lines());
    }

    void drawLabels(GuiGraphics g, boolean labels, boolean bounds) {
        Arrays.fill(occupied, false);
        elements.icons(g);
        if (a != null) caption(g, camera.project(Vec3.atCenterOf(a)), "A", CORAL, true);
        if (b != null) caption(g, camera.project(Vec3.atCenterOf(b)), "B", BLUE, true);
        if (usable != null) caption(g, camera.project(usable.getCenter()), size, GOLD, false);
        elements.labels(this,g,labels,bounds && a == null && b == null);
        if (chosen != null) caption(g, chosen.pixel, chosen.label, GOLD, true);
        if (bounds && area != null && a == null && b == null) {
            caption(g, camera.project(cornerA), "A", CORAL, true);
            caption(g, camera.project(cornerB), "B", BLUE, true);
            caption(g, camera.project(area.getCenter()), dimensions, GOLD, false);
        }
        for (var marker : markers) {
            if (marker == chosen || marker.pixel == null) continue;
            if (labels) caption(g, marker.pixel, marker.label, marker.color, false);
            else {
                int x = (int) marker.pixel.x(), y = (int) marker.pixel.y();
                UiCanvas.of(g).fill(x - 1, y - 1, x + 2, y + 2, marker.color);
            }
        }
    }

    void caption(GuiGraphics g, DeploymentCamera.Pixel p, String label, int color, boolean priority) {
        if (p == null || occupied.length == 0) return;
        int x = (int) p.x(), y = (int) p.y();
        if (x < left || x >= right || y < top || y >= bottom) return;
        if (!priority && (y > bottom - 27 || occupied[(y - top) / 4 * cols + (x - left) / 8])) return;
        var font = Minecraft.getInstance().font;
        String text = font.width(label) > 104 ? font.plainSubstrByWidth(label, 98) + "…" : label;
        int w = font.width(text);
        int x0 = Math.max(left + 5, Math.min(right - w - 5, x - w / 2));
        int y0 = Math.max(top + 4, y - 15);
        int start = Math.max(0, (x0 - left - 5) / 8);
        int end = Math.min(cols, (x0 + w + 12 - left) / 8);
        int last = Math.min(occupied.length / cols, (y0 + 15 - top) / 4);
        int first = (y0 - 4 - top) / 4;
        if (start >= end) return;
        if (!priority) {
            for (int row = first; row < last; row++)
                for (int col = start; col < end; col++)
                    if (occupied[row * cols + col]) return;
        }
        for (int row = first; row < last; row++)
            Arrays.fill(occupied, row * cols + start, row * cols + end, true);
        var ui = UiCanvas.of(g);
        ui.fill(x0 - 4, y0 - 3, x0 + w + 4, y0 + 11, 0xDF0D151C);
        ui.fill(x0 - 4, y0 - 3, x0 - 2, y0 + 11, color);
        ui.drawString(font, text, x0, y0, color, false);
    }

    /** Subtract the double-precision camera position before emitting float vertices, even near world limits. */
    record Pen(PoseStack stack, VertexConsumer vertices, Vec3 eye) {
        void box(AABB b, int color) {
            LevelRenderer.renderLineBox(stack, vertices, b.minX - eye.x, b.minY - eye.y, b.minZ - eye.z,
                    b.maxX - eye.x, b.maxY - eye.y, b.maxZ - eye.z,
                    (color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, 1);
        }

        void grid(BlockPos pos) {
            double y = pos.getY() + 1.012;
            for (int i = -8; i <= 8; i++) {
                line(pos.getX() + i, y, pos.getZ() - 8, pos.getX() + i, y, pos.getZ() + 8, 0x708ACFD8);
                line(pos.getX() - 8, y, pos.getZ() + i, pos.getX() + 8, y, pos.getZ() + i, 0x708ACFD8);
            }
        }

        void marker(Vec3 foot, Vec3 arrow, int color, boolean selected, double distance) {
            double x = foot.x, y = foot.y, z = foot.z;
            line(x, y, z, x, y + .46, z, color);
            if (!selected && distance > 80 * 80) return;
            int step = distance < 32 * 32 || selected ? 1 : 2;
            for (int i = 0; i < 16; i += step)
                line(x + CIRCLE[i], y, z + CIRCLE[(i+4)%16],
                        x + CIRCLE[i+step], y, z + CIRCLE[(i+step+4)%16], color);
            double dx = arrow.x, dz = arrow.z;
            line(x, y, z, x + dx * .87, y, z + dz * .87, color);
            for (int side = -1; side <= 1; side += 2)
                line(x + dx * .87, y, z + dz * .87, x + dx * .62 + dz * .18 * side, y,
                        z + dz * .62 - dx * .18 * side, color);
        }

        void line(double ax, double ay, double az, double bx, double by, double bz, int color) {
            float x = (float) (bx - ax), y = (float) (by - ay), z = (float) (bz - az);
            float length = (float) Math.sqrt(x*x + y*y + z*z);
            if (length < 1e-5f) return;
            var pose = stack.last();
            vertices.vertex(pose.pose(), (float)(ax-eye.x), (float)(ay-eye.y), (float)(az-eye.z))
                    .color(color).normal(pose.normal(), x/length, y/length, z/length).endVertex();
            vertices.vertex(pose.pose(), (float)(bx-eye.x), (float)(by-eye.y), (float)(bz-eye.z))
                    .color(color).normal(pose.normal(), x/length, y/length, z/length).endVertex();
        }

        void link(Vec3 a, Vec3 b, int color) { line(a.x,a.y,a.z,b.x,b.y,b.z,color); }
    }
}
