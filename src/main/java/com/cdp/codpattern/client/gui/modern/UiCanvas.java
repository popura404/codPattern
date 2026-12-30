package com.cdp.codpattern.client.gui.modern;

import icyllis.arc3d.core.Matrix4;
import icyllis.arc3d.granite.RecordingContext;
import icyllis.modernui.graphics.*;
import icyllis.modernui.graphics.pipeline.ArcCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import java.io.IOException;
import java.util.*;

/** The game supplies placement and input coordinates. Modern UI records all UI primitives. */
public final class UiCanvas {
    private static UiCanvas current;
    private final ModernLayer layer = new ModernLayer();
    private final CanvasText text = new CanvasText();
    private final Paint paint = new Paint();
    private final Matrix4 matrix = new Matrix4();
    private final Deque<Clip> clips = new ArrayDeque<>();
    private final Map<ResourceLocation, Image> images = new LinkedHashMap<>(64, .75f, true);
    private GuiGraphics host;
    private ArcCanvas canvas;
    private float scale;

    private UiCanvas() {}

    private static UiCanvas instance() {
        if (current == null) current = new UiCanvas();
        return current;
    }

    public static RecordingContext context() { return instance().layer.context; }

    public static UiCanvas of(GuiGraphics graphics) {
        var ui = instance();
        if (ui.host != graphics) {
            if (ui.host != null) finish();
            ui.host = graphics;
            ui.scale = (float) Minecraft.getInstance().getWindow().getGuiScale();
        }
        return ui;
    }

    private Matrix4 placement(Matrix4 out, boolean local) {
        var m = host.pose().last().pose();
        if (local) {
            out.set(scale * m.m00(), scale * m.m01(), 0, 0,
                    scale * m.m10(), scale * m.m11(), 0, 0,
                    0, 0, 1, 0, scale * m.m30(), scale * m.m31(), 0, 1);
        } else {
            out.set(scale, 0, 0, 0, 0, scale, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
        }
        return out;
    }

    public Canvas canvas() {
        if (canvas == null) {
            var window = Minecraft.getInstance().getWindow();
            canvas = layer.begin(Math.max(1, window.getWidth()), Math.max(1, window.getHeight()));
            for (Clip clip : clips) clip.apply(canvas);
        }
        canvas.getCanvas().setMatrix(placement(matrix, true));
        return canvas;
    }

    /** Preserve clips when a model or external addon draws between two UI batches. */
    public static void flush() {
        var ui = current;
        if (ui == null || !ui.layer.pending()) return;
        ui.canvas = null;
        if (ui.host != null) ui.host.flush();
        ui.layer.submit();
    }

    static void finish() {
        if (current == null || current.host == null) return;
        try {
            flush();
        } finally {
            current.clips.clear();
            current.host = null;
        }
    }

    static void reload() {
        if (current == null) return;
        current.images.values().forEach(img -> { if (img != null) img.close(); });
        current.images.clear();
        current.text.clear();
    }

    public static void close() {
        if (current != null) {
            reload();
            current.layer.close();
            current = null;
        }
    }

    private record Clip(Matrix4 transform, float l, float t, float r, float b) {
        void apply(ArcCanvas c) {
            c.save();
            c.getCanvas().setMatrix(transform);
            c.clipRect(l, t, r, b);
        }
    }

    public void enableScissor(float l, float t, float r, float b) { clip(false, l, t, r, b); }
    public void clipLocal(float l, float t, float r, float b) { clip(true, l, t, r, b); }

    private void clip(boolean local, float l, float t, float r, float b) {
        Clip clip = new Clip(placement(new Matrix4(), local), l, t, Math.max(l, r), Math.max(t, b));
        clips.addLast(clip);
        if (canvas != null) clip.apply(canvas);
    }

    public void disableScissor() {
        clips.removeLast();
        if (canvas != null) canvas.restore();
    }

    public void fill(float l, float t, float r, float b, int color) {
        if ((color >>> 24) == 0 || l == r || t == b) return;
        paint.setColor(color);
        paint.setAntiAlias(false);
        canvas().drawRect(Math.min(l, r), Math.min(t, b), Math.max(l, r), Math.max(t, b), paint);
    }

    public void renderOutline(int x, int y, int w, int h, int color) {
        fill(x, y, x+w, y+1, color);
        fill(x, y+h-1, x+w, y+h, color);
        fill(x, y+1, x+1, y+h-1, color);
        fill(x+w-1, y+1, x+w, y+h-1, color);
    }

    public void fillGradient(float l, float t, float r, float b, int from, int to) {
        if (t == b || l == r) return;
        if (from == to) { fill(l, t, r, b, from); return; }
        paint.setColor(0xffffffff);
        paint.setShader(new LinearGradient(0, t, 0, b, from, to, Shader.TileMode.CLAMP, null));
        try {
            canvas().drawRect(Math.min(l, r), Math.min(t, b), Math.max(l, r), Math.max(t, b), paint);
        } finally {
            paint.setShader(null);
        }
    }

    public static Image image(ResourceLocation id) {
        var cache = instance().images;
        if (cache.containsKey(id)) return cache.get(id);
        Image image = null;
        try (var input = Minecraft.getInstance().getResourceManager().open(id);
             var pixels = BitmapFactory.decodeStream(input)) {
            if (pixels != null) image = Image.createTextureFromBitmap(context(), pixels);
        } catch (IOException ex) {
            com.mojang.logging.LogUtils.getLogger().debug("Cannot open UI texture {}", id, ex);
        }
        if (cache.size() >= 256) {
            Image old = cache.remove(cache.keySet().iterator().next());
            if (old != null) old.close();
        }
        cache.put(id, image);
        return image;
    }

    public void blit(ResourceLocation id, int x, int y, float u, float v, int w, int h, int tw, int th) {
        blit(id, x, y, w, h, u, v, w, h, tw, th);
    }

    public void blit(ResourceLocation id, int x, int y, float u, float v, int w, int h, int tw, int th, float alpha) {
        blit(id, x, y, w, h, u, v, w, h, tw, th, alpha);
    }

    public void blit(ResourceLocation id, int x, int y, int w, int h, float u, float v,
                     int sw, int sh, int tw, int th, float alpha) {
        drawImage(id, x, y, w, h, u, v, sw, sh, tw, th, (channel(alpha) << 24) | 0xffffff);
    }

    public void blit(ResourceLocation id, int x, int y, int w, int h, float u, float v,
                     int sw, int sh, int tw, int th) {
        drawImage(id, x, y, w, h, u, v, sw, sh, tw, th, 0xffffffff);
    }

    private static int channel(float c) { return Math.max(0, Math.min(255, Math.round(c * 255))); }

    public void blitTinted(ResourceLocation id, int x, int y, int w, int h, int tint) {
        drawImage(id, x, y, w, h, 0, 0, 1, 1, 1, 1, tint);
    }

    private void drawImage(ResourceLocation id, int x, int y, int w, int h, float u, float v,
                           int sw, int sh, int tw, int th, int tint) {
        if (tw <= 0 || th <= 0 || w == 0 || h == 0 || tint >>> 24 == 0) return;
        Image image = image(id);
        if (image == null) return;
        float sx = image.getWidth() / (float) tw, sy = image.getHeight() / (float) th;
        paint.setColor(tint | 0xffffff);
        paint.setFilter(false);
        if ((tint & 0xffffff) != 0xffffff) {
            paint.setColorFilter(new BlendModeColorFilter(tint | 0xff000000, BlendMode.MODULATE));
        }
        try {
            canvas().drawImage(image, u * sx, v * sy, (u + sw) * sx, (v + sh) * sy,
                    x, y, x + w, y + h, paint);
        } finally {
            paint.setColorFilter(null);
        }
    }

    public int drawString(Font font, String s, float x, float y, int argb, boolean shadow) {
        return text.draw(canvas(), font, s, x, y, argb, shadow);
    }

    public void drawCenteredString(Font font, String s, int x, int y, int argb) {
        drawString(font, s, x - font.width(s) / 2, y, argb, true);
    }

    public int drawString(Font font, Component s, float x, float y, int argb, boolean shadow) {
        return drawString(font, s.getVisualOrderText(), x, y, argb, shadow);
    }

    public void drawCenteredString(Font font, Component s, int x, int y, int argb) {
        drawString(font, s, x - font.width(s) / 2, y, argb, true);
    }

    public int drawString(Font font, FormattedCharSequence s, float x, float y, int argb, boolean shadow) {
        return text.draw(canvas(), font, s, x, y, argb, shadow);
    }

    public void drawCenteredString(Font font, FormattedCharSequence s, int x, int y, int argb) {
        drawString(font, s, x - font.width(s) / 2, y, argb, true);
    }

    public void renderTooltip(Font font, Component message, int x, int y) {
        renderTooltip(font, font.split(message, Math.max(40, host.guiWidth() - 24)),
                DefaultTooltipPositioner.INSTANCE, x, y);
    }

    public void renderTooltip(Font font, List<FormattedCharSequence> lines, ClientTooltipPositioner positioner,
                              int x, int y) {
        if (lines.isEmpty()) return;
        int width = lines.stream().mapToInt(font::width).max().orElse(0);
        int height = lines.size() == 1 ? 8 : lines.size() * 10;
        var p = positioner.positionTooltip(host.guiWidth(), host.guiHeight(), x, y, width, height);
        int l = p.x(), t = p.y();
        fill(l - 4, t - 4, l + width + 4, t + height + 4, 0xf0100010);
        renderOutline(l - 3, t - 3, width + 6, height + 6, 0x505000ff);
        for (int i = 0; i < lines.size(); i++) {
            drawString(font, lines.get(i), l, t + i * 10 + (i > 0 ? 2 : 0), 0xffffffff, true);
        }
    }
}
