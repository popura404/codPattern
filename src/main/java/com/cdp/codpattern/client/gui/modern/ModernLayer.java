package com.cdp.codpattern.client.gui.modern;

import icyllis.arc3d.core.ColorInfo;
import icyllis.arc3d.core.ColorSpace;
import icyllis.arc3d.core.ImageInfo;
import icyllis.arc3d.engine.Engine;
import icyllis.arc3d.granite.GraniteSurface;
import icyllis.arc3d.granite.RecordingContext;
import icyllis.arc3d.opengl.GLDevice;
import icyllis.arc3d.opengl.GLTexture;
import icyllis.modernui.core.Core;
import icyllis.modernui.graphics.BlendMode;
import icyllis.modernui.graphics.pipeline.ArcCanvas;

import java.util.Objects;

/**
 * Modern UI's view hierarchy records on its own thread. HUD and world previews instead
 * need this frame's game state and the render thread's ordering relative to item models.
 * Use a separate Arc3D recorder on that thread, sharing Modern UI's GL device.
 */
final class ModernLayer implements AutoCloseable {
    final RecordingContext context = Objects.requireNonNull(RecordingContext.makeRecordingContext(
            Core.requireImmediateContext(), new RecordingContext.Options()), "Modern UI recording context");
    private final LayerComposite composite = new LayerComposite();
    private GraniteSurface surface;
    private ArcCanvas canvas;
    private long lastCleanup;
    private boolean pending;

    ArcCanvas begin(int width, int height) {
        if (surface == null || surface.getWidth() != width || surface.getHeight() != height) {
            if (surface != null) surface.unref();
            var info = ImageInfo.make(width, height, ColorInfo.CT_RGBA_8888, ColorInfo.AT_PREMUL,
                    ColorSpace.get(ColorSpace.Named.SRGB));
            surface = Objects.requireNonNull(GraniteSurface.makeRenderTarget(context, info, false,
                    Engine.SurfaceOrigin.kLowerLeft, "COD Pattern UI"), "Modern UI render target");
            canvas = new ArcCanvas(surface.getCanvas());
            pending = false;
        }
        if (!pending) {
            canvas.restoreToCount(1);
            canvas.getCanvas().resetMatrix();
            canvas.drawColor(0, BlendMode.SRC);
            pending = true;
        }
        return canvas;
    }

    boolean pending() { return pending; }

    void submit() {
        if (!pending) return;
        pending = false;
        canvas.restoreToCount(1);
        var immediate = Core.requireImmediateContext();
        try (var frame = context.snap()) {
            if (frame == null) return;
            composite.capture();
            try {
                immediate.resetContext(~0);
                if (!immediate.addTask(frame)) throw new IllegalStateException("Modern UI rejected frame");
                ((GLDevice) immediate.getDevice()).flushRenderCalls();
                if (!immediate.submit()) throw new IllegalStateException("Modern UI submission failed");
                var view = surface.getDevice().getReadView();
                if (view.getImage() instanceof GLTexture texture) composite.draw(texture.getHandle());
            } finally {
                composite.restore();
            }
        }
        long now = System.nanoTime();
        if (now - lastCleanup > 5_000_000_000L) {
            context.performDeferredCleanup(30_000L);
            lastCleanup = now;
        }
    }

    @Override public void close() {
        if (surface != null) surface.unref();
        context.unref();
        composite.close();
    }
}
