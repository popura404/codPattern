package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import icyllis.modernui.graphics.Bitmap;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Image;
import icyllis.modernui.graphics.Paint;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** Mutable RGBA backing for the terrain and settlement masks. Upload only when sampled pixels change. */
public final class HudBitmap implements AutoCloseable {
    private final Bitmap bitmap;
    private final IntBuffer pixels;
    private final int stride;
    private Image snapshot;
    private boolean dirty = true;

    public HudBitmap(int width, int height) {
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Format.RGBA_8888);
        stride = bitmap.getRowBytes() / Integer.BYTES;
        pixels = MemoryUtil.memByteBuffer(bitmap.getAddress(), bitmap.getRowBytes() * height)
                .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
    }

    /** ABGR packed as a little-endian int gives RGBA bytes. */
    public void set(int x, int y, int rgba) {
        int offset = y * stride + x;
        if (pixels.get(offset) != rgba) {
            pixels.put(offset, rgba);
            dirty = true;
        }
    }

    public void draw(Canvas canvas, int srcX, int srcY, int srcW, int srcH, int x, int y, int w, int h,
                     boolean linear, float alpha) {
        if (dirty) {
            Image updated = Image.createTextureFromBitmap(UiCanvas.context(), bitmap);
            if (updated == null) return;
            if (snapshot != null) snapshot.close();
            snapshot = updated;
            dirty = false;
        }
        Paint paint = Paint.obtain();
        try {
            paint.setFilter(linear);
            paint.setAlphaF(alpha);
            canvas.drawImage(snapshot, srcX, srcY, srcX + srcW, srcY + srcH, x, y, x + w, y + h, paint);
        } finally {
            paint.recycle();
        }
    }

    @Override
    public void close() {
        if (snapshot != null) snapshot.close();
        snapshot = null;
        pixels.limit(0);
        bitmap.close();
    }
}
