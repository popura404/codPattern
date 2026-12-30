package com.cdp.codpattern.client.gui.modern;

import static org.lwjgl.opengl.GL33C.*;

/**
 * The only GL pass for 2D UI. Copy the completed premultiplied Modern UI layer
 * to the caller's framebuffer without touching game matrices or shader caches.
 */
final class LayerComposite implements AutoCloseable {
    private static final String VERTEX = """
            #version 150
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String FRAGMENT = """
            #version 150
            uniform sampler2D layer;
            out vec4 color;
            void main() {
                color = texelFetch(layer, ivec2(gl_FragCoord.xy), 0);
            }
            """;

    private int program, vao, sampler;
    private int oldProgram, oldVao, drawBuffer, readBuffer, arrayBuffer, active, src, dst, srcA, dstA, eq, eqA;
    private int depthFunc, unpackAlignment, unpackRowLength, unpackBuffer, uniformBuffer;
    private final int[] viewport = new int[4], scissor = new int[4];
    private final int[] textures = new int[4], samplers = new int[4];
    private final int[] flags = { GL_BLEND, GL_DEPTH_TEST, GL_CULL_FACE, GL_STENCIL_TEST, GL_SCISSOR_TEST };
    private final boolean[] enabled = new boolean[flags.length];
    private boolean depthMask;

    void capture() {
        oldProgram = glGetInteger(GL_CURRENT_PROGRAM);
        oldVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        drawBuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        readBuffer = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_SCISSOR_BOX, scissor);
        arrayBuffer = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        uniformBuffer = glGetInteger(GL_UNIFORM_BUFFER_BINDING);
        unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        unpackAlignment = glGetInteger(GL_UNPACK_ALIGNMENT);
        unpackRowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
        active = glGetInteger(GL_ACTIVE_TEXTURE);
        for (int i = 0; i < textures.length; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            textures[i] = glGetInteger(GL_TEXTURE_BINDING_2D);
            samplers[i] = glGetInteger(GL_SAMPLER_BINDING);
        }
        glActiveTexture(GL_TEXTURE0);
        for (int i = 0; i < flags.length; i++) enabled[i] = glIsEnabled(flags[i]);
        src = glGetInteger(GL_BLEND_SRC_RGB);
        dst = glGetInteger(GL_BLEND_DST_RGB);
        srcA = glGetInteger(GL_BLEND_SRC_ALPHA);
        dstA = glGetInteger(GL_BLEND_DST_ALPHA);
        eq = glGetInteger(GL_BLEND_EQUATION_RGB);
        eqA = glGetInteger(GL_BLEND_EQUATION_ALPHA);
        depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
        depthFunc = glGetInteger(GL_DEPTH_FUNC);
    }

    void draw(int texture) {
        if (program == 0) init();
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, drawBuffer);
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_STENCIL_TEST);
        glDisable(GL_SCISSOR_TEST);
        glEnable(GL_BLEND);
        glBlendEquation(GL_FUNC_ADD);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, texture);
        glBindSampler(0, sampler);
        glBindVertexArray(vao);
        glUseProgram(program);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    void restore() {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, drawBuffer);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, readBuffer);
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
        glUseProgram(oldProgram);
        glBindVertexArray(oldVao);
        glBindBuffer(GL_ARRAY_BUFFER, arrayBuffer);
        glBindBuffer(GL_UNIFORM_BUFFER, uniformBuffer);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
        glPixelStorei(GL_UNPACK_ALIGNMENT, unpackAlignment);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, unpackRowLength);
        for (int i = 0; i < textures.length; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            glBindTexture(GL_TEXTURE_2D, textures[i]);
            glBindSampler(i, samplers[i]);
        }
        glActiveTexture(active);
        glDepthMask(depthMask);
        glDepthFunc(depthFunc);
        glBlendEquationSeparate(eq, eqA);
        glBlendFuncSeparate(src, dst, srcA, dstA);
        for (int i = 0; i < flags.length; i++) {
            if (enabled[i]) glEnable(flags[i]); else glDisable(flags[i]);
        }
    }

    private void init() {
        int id = glCreateProgram();
        try {
            attach(id, GL_VERTEX_SHADER, VERTEX);
            attach(id, GL_FRAGMENT_SHADER, FRAGMENT);
            glLinkProgram(id);
            if (glGetProgrami(id, GL_LINK_STATUS) == GL_FALSE) throw new IllegalStateException(glGetProgramInfoLog(id));
        } catch (RuntimeException e) {
            glDeleteProgram(id);
            throw e;
        }
        program = id;
        vao = glGenVertexArrays();
        sampler = glGenSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    }

    private static void attach(int program, int type, String source) {
        int shader = glCreateShader(type);
        try {
            glShaderSource(shader, source);
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) throw new IllegalStateException(glGetShaderInfoLog(shader));
            glAttachShader(program, shader);
        } finally {
            glDeleteShader(shader);
        }
    }

    @Override public void close() {
        if (program != 0) {
            glDeleteProgram(program);
            glDeleteVertexArrays(vao);
            glDeleteSamplers(sampler);
        }
    }
}
