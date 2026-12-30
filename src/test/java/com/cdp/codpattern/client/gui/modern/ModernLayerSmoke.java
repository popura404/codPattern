package com.cdp.codpattern.client.gui.modern;

import icyllis.modernui.ModernUI;
import icyllis.modernui.core.Core;
import icyllis.modernui.graphics.Bitmap;
import icyllis.modernui.graphics.BitmapFactory;
import icyllis.modernui.graphics.BlendMode;
import icyllis.modernui.graphics.BlendModeColorFilter;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Image;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.graphics.text.FontPaint;
import icyllis.modernui.graphics.text.ShapedText;
import org.lwjgl.BufferUtils;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

/** Optional GPU check. Requires a desktop GL driver and LWJGL natives for the current platform. */
public final class ModernLayerSmoke implements AutoCloseable {
    private static final String BACKGROUND = "/assets/codpattern/textures/gui/backpack/studio_wash.png";
    private static final int CLEAR = 0x203040;
    private final int framebuffer = glGenFramebuffers(), color = glGenTextures();
    private final int vao = glGenVertexArrays(), buffer = glGenBuffers();
    private final int sampler = glGenSamplers(), texture = glGenTextures();
    private final Paint paint = new Paint();
    private int width, height;
    private ByteBuffer pixels;

    public static void main(String[] args) throws IOException {
        GLFWErrorCallback.createPrint(System.err).set();
        Core.initialize();
        long window = 0;
        try {
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_FOCUSED, GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
            glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
            glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
            window = glfwCreateWindow(256, 160, "COD Pattern GL check", 0, 0);
            check(window != 0, "Could not create a hidden OpenGL 3.3 context");
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            System.out.println("OpenGL " + glGetString(GL_VERSION) + " on " + glGetString(GL_RENDERER));
            check(Core.initOpenGL(), "Modern UI initialization failed");
            try (var smoke = new ModernLayerSmoke()) {
                smoke.run();
            } finally {
                glFinish();
                Core.requireImmediateContext().unref();
            }
        } finally {
            if (window != 0) glfwDestroyWindow(window);
            Core.terminate();
        }
        System.out.println("Modern UI passed 6 frames, 12 submissions and a framebuffer resize.");
    }

    private void run() throws IOException {
        var face = new FontPaint();
        face.setFont(ModernUI.getSelectedTypeface());
        face.setLocale(ModernUI.getSelectedLocale());
        face.setFontSize(32);
        face.setLinearMetrics(true);
        face.setAntiAlias(true);
        char[] chars = "背包 COD 29".toCharArray();
        var label = new ShapedText(chars, 0, chars.length, 0, chars.length, ShapedText.BIDI_DEFAULT_LTR, face);

        try (var layer = new ModernLayer();
             var stream = Objects.requireNonNull(getClass().getResourceAsStream(BACKGROUND), BACKGROUND);
             var bitmap = Objects.requireNonNull(BitmapFactory.decodeStream(stream), "Background decode failed");
             var background = Image.createTextureFromBitmap(layer.context, bitmap);
             var icon = icon(layer)) {
            check(background != null && icon != null, "Could not upload test images");
            int sample = bitmap.getPixelARGB(7, 6) & 0xffffff;
            for (int i = 0; i < 6; i++) {
                prepareTarget(i < 3 ? 192 : 232, i < 3 ? 128 : 144, i % 2 == 0);
                var state = captureState();
                var canvas = layer.begin(width, height);
                check(canvas == layer.begin(width, height) && layer.pending(), "Repeated begin lost the frame");
                draw(canvas, label, icon, background, i);
                submit(layer, state);
                verifyPixels(i, sample);

                // A second batch must preserve the first and must not blend its translucent pixels twice.
                paint.setColor(0xffaa55ee);
                layer.begin(width, height).drawRect(160, 79, 180, 94, paint);
                submit(layer, state);
                expect(170, 85, 0xaa55ee);
                expect(65, 12, 0x909820);
            }
        }
    }

    private static Image icon(ModernLayer layer) {
        try (var bitmap = Bitmap.createBitmap(2, 2, Bitmap.Format.RGBA_8888)) {
            // Match HudBitmap's packed ABGR writes to an RGBA buffer.
            var data = MemoryUtil.memByteBuffer(bitmap.getAddress(), bitmap.getRowBytes() * 2)
                    .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            int stride = bitmap.getRowBytes() / Integer.BYTES;
            data.put(0, 0xffff00ff).put(1, 0xff0033aa);
            data.put(stride, 0xff00eeff).put(stride + 1, 0xff009900);
            return Image.createTextureFromBitmap(layer.context, bitmap);
        }
    }

    private void prepareTarget(int w, int h, boolean enabled) {
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glActiveTexture(GL_TEXTURE0);
        if (w != width || h != height) {
            width = w;
            height = h;
            pixels = BufferUtils.createByteBuffer(w * h * 4);
            glBindTexture(GL_TEXTURE_2D, color);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
            glBindTexture(GL_TEXTURE_2D, 0);
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, "Incomplete framebuffer");
        }
        glViewport(0, 0, w, h);
        glDisable(GL_SCISSOR_TEST);
        glClearColor(32 / 255f, 48 / 255f, 64 / 255f, 1);
        glClear(GL_COLOR_BUFFER_BIT);

        // Alternate the caller's GL state so merely restoring default values cannot pass.
        for (int flag : new int[]{GL_SCISSOR_TEST, GL_DEPTH_TEST, GL_CULL_FACE, GL_BLEND}) {
            if (enabled) glEnable(flag);
            else glDisable(flag);
        }
        glScissor(83, 12, 61, 43);
        glDepthFunc(GL_GEQUAL);
        glDepthMask(false);
        glBlendEquationSeparate(GL_FUNC_REVERSE_SUBTRACT, GL_FUNC_ADD);
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, buffer);
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D, enabled ? texture : 0);
        glBindSampler(2, enabled ? sampler : 0);
        if (!enabled) glActiveTexture(GL_TEXTURE0);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 2);
    }

    private void draw(Canvas canvas, ShapedText label, Image icon, Image background, int frame) {
        paint.setColor(0xffff0000);
        canvas.drawRect(6, 6, 20, 20, paint);
        paint.setColor(0xff00ff00);
        canvas.drawRect(6, height - 20, 20, height - 6, paint);
        canvas.save();
        canvas.translate(20, 20);
        canvas.scale(2, 2);
        canvas.clipRect(4, 4, 18, 14);
        paint.setColor(0xff0000ff);
        canvas.drawRect(0, 0, 40, 40, paint);
        canvas.restore();
        paint.setColor(0x80ffff00);
        canvas.drawRect(60, 6, 80, 22, paint);
        paint.setColor(0xffffffff);
        paint.setFilter(false);
        canvas.drawImage(icon, 0, 0, 2, 2, 85, 6, 117, 38, paint);
        canvas.drawImage(background, 0, 0, 16, 16, 154, 4, 170, 20, paint);
        paint.setColor(0x80ffffff);
        paint.setColorFilter(new BlendModeColorFilter(0xff8080ff, BlendMode.MODULATE));
        canvas.drawImage(icon, 0, 0, 1, 1, 151, 25, 169, 38, paint);
        paint.setColorFilter(null);
        paint.setColor(0xffffffff);
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, 8, new float[]{125, 8, 125, 25, 148, 25, 148, 8},
                0, null, 0, new int[]{0xff00ddcc, 0xff00ddcc, 0xff00ddcc, 0xff00ddcc},
                0, new short[]{0, 1, 2, 0, 2, 3}, 0, 6, null, paint);
        canvas.save();
        canvas.translate(8, 77);
        canvas.scale(.5f, .5f);
        canvas.drawShapedText(label, 0, 0, paint);
        canvas.restore();
        paint.setColor(0xff123456);
        canvas.drawRect(115 + 3 * frame, 53, 118 + 3 * frame, 61, paint);
    }

    private static Map<String, Object> captureState() {
        var state = new LinkedHashMap<String, Object>();
        for (int name : new int[]{GL_CURRENT_PROGRAM, GL_VERTEX_ARRAY_BINDING, GL_ARRAY_BUFFER_BINDING,
                GL_UNIFORM_BUFFER_BINDING, GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH, GL_PIXEL_UNPACK_BUFFER_BINDING,
                GL_DRAW_FRAMEBUFFER_BINDING, GL_READ_FRAMEBUFFER_BINDING, GL_ACTIVE_TEXTURE, GL_DEPTH_FUNC,
                GL_DEPTH_WRITEMASK, GL_BLEND_SRC_RGB, GL_BLEND_DST_RGB, GL_BLEND_SRC_ALPHA, GL_BLEND_DST_ALPHA,
                GL_BLEND_EQUATION_RGB, GL_BLEND_EQUATION_ALPHA, GL_FRONT_FACE, GL_CULL_FACE_MODE,
                GL_DEPTH_TEST, GL_CULL_FACE, GL_BLEND, GL_SCISSOR_TEST, GL_STENCIL_TEST}) {
            state.put("0x" + Integer.toHexString(name), glGetInteger(name));
        }
        int[] values = new int[4];
        for (int name : new int[]{GL_VIEWPORT, GL_COLOR_WRITEMASK, GL_SCISSOR_BOX}) {
            glGetIntegerv(name, values);
            state.put("0x" + Integer.toHexString(name), Arrays.toString(values));
        }
        int active = glGetInteger(GL_ACTIVE_TEXTURE);
        for (int i = 0; i < 4; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            state.put("texture" + i, glGetInteger(GL_TEXTURE_BINDING_2D));
            state.put("sampler" + i, glGetInteger(GL_SAMPLER_BINDING));
        }
        glActiveTexture(active);
        return state;
    }

    private void submit(ModernLayer layer, Map<String, Object> expected) {
        layer.submit();
        check(!layer.pending(), "Submission left the layer pending");
        var actual = captureState();
        expected.forEach((key, value) -> check(value.equals(actual.get(key)),
                "GL state " + key + " changed from " + value + " to " + actual.get(key)));
        glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        int error = glGetError();
        check(error == GL_NO_ERROR, "OpenGL error 0x" + Integer.toHexString(error));
    }

    private void verifyPixels(int frame, int sample) {
        expect(10, 10, 0xff0000);
        expect(10, height - 10, 0x00ff00);
        expect(25, 33, CLEAR);
        expect(32, 35, 0x0000ff);
        expect(55, 47, 0x0000ff);
        expect(57, 48, CLEAR);
        expect(65, 12, 0x909820);
        expect(89, 10, 0xff00ff);
        expect(112, 10, 0xaa3300);
        expect(89, 33, 0xffee00);
        expect(112, 33, 0x009900);
        expect(130, 15, 0x00ddcc);
        expect(161, 10, sample);
        expect(160, 32, 0x5018a0);
        expect(116 + 3 * frame, 56, 0x123456);
        if (frame > 0) expect(113 + 3 * frame, 56, CLEAR);
        // Font selection is platform-dependent. Check for ink in a region reserved for text.
        int ink = 0;
        for (int y = 55; y < 84; y++) {
            for (int x = 8; x < 110; x++) if (rgb(x, y) != CLEAR) ink++;
        }
        check(ink > 80, "Missing shaped text on frame " + frame);
    }

    private int rgb(int x, int y) {
        int i = ((height - 1 - y) * width + x) * 4;
        return (pixels.get(i) & 255) << 16 | (pixels.get(i + 1) & 255) << 8 | (pixels.get(i + 2) & 255);
    }

    private void expect(int x, int y, int expected) {
        int actual = rgb(x, y);
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs((actual >> shift & 255) - (expected >> shift & 255)) > 2) {
                throw new AssertionError("Pixel (%d,%d) expected %06x, got %06x".formatted(x, y, expected, actual));
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @Override public void close() {
        glDeleteBuffers(buffer);
        glDeleteSamplers(sampler);
        glDeleteVertexArrays(vao);
        glDeleteTextures(texture);
        glDeleteTextures(color);
        glDeleteFramebuffers(framebuffer);
    }
}
