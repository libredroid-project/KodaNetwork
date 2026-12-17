/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui.widget;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.util.AttributeSet;
import android.util.Log;
import android.view.TextureView;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Monochrome radial light trails revealed from the activation button. */
public class LightTunnelView extends TextureView implements TextureView.SurfaceTextureListener {

    private static final String TAG = "LightTunnelGL";

    private volatile RenderThread renderer;
    private final float density;
    private volatile float centerDx = 0f;
    private volatile float centerDy = 0f;
    private volatile float maskCx = -1f;
    private volatile float maskCy = -1f;
    private volatile float maskRadius = -1f;

    public LightTunnelView(Context context) {
        this(context, null);
    }

    public LightTunnelView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = Math.max(1f, context.getResources().getDisplayMetrics().density);
        setOpaque(false);
        setSurfaceTextureListener(this);
    }

    /** fires the clickSurge light ring through the tunnel. */
    public void triggerSurge() {
        RenderThread r = renderer;
        if (r != null) r.triggerSurge();
    }

    /** 0..1 extra energy: speeds the tunnel up and brightens pulses during the explosion. */
    public void setEnergy(float energy) {
        RenderThread r = renderer;
        if (r != null) r.setEnergy(energy);
    }

    /** moves the tunnel vanishing point away from the screen centre (GL pixel offsets). */
    public void setCenterOffset(float dx, float dy) {
        centerDx = dx;
        centerDy = dy;
        RenderThread r = renderer;
        if (r != null) r.setCenterOffset(dx, dy);
    }

    /** circular reveal mask in GL pixel coordinates; radius <= 0 disables the mask. */
    public void setRevealMask(float cx, float cy, float radius) {
        maskCx = cx;
        maskCy = cy;
        maskRadius = radius;
        RenderThread r = renderer;
        if (r != null) r.setRevealMask(cx, cy, radius);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        try {
            surface.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
        } catch (Exception ignored) {
        }
        stopRenderer();
        RenderThread r = new RenderThread(surface, Math.max(1, width), Math.max(1, height), density);
        r.setCenterOffset(centerDx, centerDy);
        r.setRevealMask(maskCx, maskCy, maskRadius);
        renderer = r;
        r.start();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        try {
            surface.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
        } catch (Exception ignored) {
        }
        RenderThread r = renderer;
        if (r != null) r.setSize(Math.max(1, width), Math.max(1, height));
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        stopRenderer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {
    }

    private void stopRenderer() {
        RenderThread r = renderer;
        renderer = null;
        if (r != null) {
            r.shutdown();
            try {
                r.join(700);
            } catch (InterruptedException ignored) {
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopRenderer();
    }

    // ------------------------------------------------------------------------------------
    // GL thread
    // ------------------------------------------------------------------------------------

    private static final class RenderThread extends Thread {

        private final SurfaceTexture surfaceTexture;
        private volatile int width;
        private volatile int height;
        private final float density;
        private volatile boolean running = true;
        private volatile boolean surgeRequested = false;
        private volatile float energy = 0f;
        private volatile float centerDx = 0f;
        private volatile float centerDy = 0f;
        private volatile float maskCx = -1f;
        private volatile float maskCy = -1f;
        private volatile float maskRadius = -1f;

        RenderThread(SurfaceTexture st, int w, int h, float density) {
            super("LightTunnelGL");
            this.surfaceTexture = st;
            this.width = w;
            this.height = h;
            this.density = density;
        }

        void setSize(int w, int h) {
            width = w;
            height = h;
        }

        void triggerSurge() {
            surgeRequested = true;
        }

        void setEnergy(float e) {
            energy = Math.max(0f, Math.min(1f, e));
        }

        void setCenterOffset(float dx, float dy) {
            centerDx = dx;
            centerDy = dy;
        }

        void setRevealMask(float cx, float cy, float radius) {
            maskCx = cx;
            maskCy = cy;
            maskRadius = radius;
        }

        void shutdown() {
            running = false;
            interrupt();
        }

        @Override
        public void run() {
            EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) {
                Log.e(TAG, "no EGL display");
                return;
            }
            int[] major = new int[1];
            int[] minor = new int[1];
            if (!EGL14.eglInitialize(display, major, 0, minor, 0)) {
                Log.e(TAG, "eglInitialize failed");
                return;
            }
            EGLConfig config = chooseConfig(display);
            if (config == null) {
                Log.e(TAG, "no GLES3 config");
                EGL14.eglTerminate(display);
                return;
            }
            int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE};
            EGLContext context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (context == null || context == EGL14.EGL_NO_CONTEXT) {
                Log.e(TAG, "eglCreateContext failed");
                EGL14.eglTerminate(display);
                return;
            }
            int[] surfAttribs = {EGL14.EGL_NONE};
            EGLSurface surface = null;
            try {
                surface = EGL14.eglCreateWindowSurface(display, config, surfaceTexture, surfAttribs, 0);
            } catch (Throwable t) {
                Log.e(TAG, "eglCreateWindowSurface failed", t);
            }
            if (surface == null || surface == EGL14.EGL_NO_SURFACE) {
                Log.e(TAG, "no EGL surface");
                EGL14.eglDestroyContext(display, context);
                EGL14.eglTerminate(display);
                return;
            }
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                Log.e(TAG, "eglMakeCurrent failed");
                EGL14.eglDestroySurface(display, surface);
                EGL14.eglDestroyContext(display, context);
                EGL14.eglTerminate(display);
                return;
            }

            int program = 0;
            try {
                program = buildProgram();
                if (program == 0) return;
                GLES30.glUseProgram(program);
                int uResolution = GLES30.glGetUniformLocation(program, "uResolution");
                int uCenter = GLES30.glGetUniformLocation(program, "uCenter");
                int uRevealCenter = GLES30.glGetUniformLocation(program, "uRevealCenter");
                int uRevealRadius = GLES30.glGetUniformLocation(program, "uRevealRadius");
                int uMotion = GLES30.glGetUniformLocation(program, "uMotion");

                int[] buffers = new int[1];
                GLES30.glGenBuffers(1, buffers, 0);
                float[] verts = {-1f, -1f, 3f, -1f, -1f, 3f};
                FloatBuffer vb = ByteBuffer.allocateDirect(verts.length * 4)
                        .order(ByteOrder.nativeOrder()).asFloatBuffer();
                vb.put(verts).position(0);
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0]);
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.length * 4, vb, GLES30.GL_STATIC_DRAW);

                int[] vaos = new int[1];
                GLES30.glGenVertexArrays(1, vaos, 0);
                int vao = vaos[0];
                GLES30.glBindVertexArray(vao);
                GLES30.glEnableVertexAttribArray(0);
                GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0);

                long lastNs = System.nanoTime();
                float time = 0f;
                float surgeAge = 10f;

                while (running) {
                    long nowNs = System.nanoTime();
                    float dt = (nowNs - lastNs) / 1_000_000_000f;
                    lastNs = nowNs;
                    dt = Math.max(0.0005f, Math.min(0.05f, dt));

                    int w = width;
                    int h = height;
                    if (w <= 0 || h <= 0) {
                        sleepQuiet(16);
                        continue;
                    }
                    if (surgeRequested) {
                        surgeRequested = false;
                        surgeAge = 0f;
                    }
                    float en = energy;
                    time += dt * (1f + en);
                    surgeAge += dt;

                    GLES30.glViewport(0, 0, w, h);
                    GLES30.glDisable(GLES30.GL_BLEND);
                    GLES30.glDisable(GLES30.GL_DEPTH_TEST);
                    GLES30.glClearColor(0f, 0f, 0f, 0f);
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                    GLES30.glUseProgram(program);
                    GLES30.glBindVertexArray(vao);

                    GLES30.glUniform2f(uResolution, w, h);
                    GLES30.glUniform2f(uCenter, centerDx, centerDy);
                    GLES30.glUniform2f(uRevealCenter, maskCx, maskCy);
                    GLES30.glUniform1f(uRevealRadius, maskRadius);
                    GLES30.glUniform4f(uMotion, time, en, surgeAge, density);
                    GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
                    EGL14.eglSwapBuffers(display, surface);

                    long frameNs = System.nanoTime() - nowNs;
                    long targetNs = 16_000_000L;
                    if (frameNs < targetNs) sleepQuiet((targetNs - frameNs) / 1_000_000L);
                }
            } catch (Throwable t) {
                Log.e(TAG, "light tunnel render failed", t);
            } finally {
                if (program != 0) {
                    GLES30.glUseProgram(program);
                    GLES30.glDeleteProgram(program);
                }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                EGL14.eglDestroySurface(display, surface);
                EGL14.eglDestroyContext(display, context);
                EGL14.eglTerminate(display);
            }
        }

        private void sleepQuiet(long ms) {
            try {
                Thread.sleep(Math.max(1L, ms));
            } catch (InterruptedException ignored) {
            }
        }

        private EGLConfig chooseConfig(EGLDisplay display) {
            int[] attribs = {
                    EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] num = new int[1];
            if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
                return configs[0];
            }
            return null;
        }
    }

    private static int buildProgram() {
        int vs = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs);
            if (fs != 0) GLES30.glDeleteShader(fs);
            return 0;
        }
        int program = GLES30.glCreateProgram();
        if (program == 0) return 0;
        GLES30.glAttachShader(program, vs);
        GLES30.glAttachShader(program, fs);
        GLES30.glBindAttribLocation(program, 0, "aPosition");
        GLES30.glLinkProgram(program);
        int[] linked = new int[1];
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0);
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
        if (linked[0] == 0) {
            Log.e(TAG, "program link failed: " + GLES30.glGetProgramInfoLog(program));
            GLES30.glDeleteProgram(program);
            return 0;
        }
        return program;
    }

    private static int compileShader(int type, String source) {
        int shader = GLES30.glCreateShader(type);
        if (shader == 0) return 0;
        GLES30.glShaderSource(shader, source);
        GLES30.glCompileShader(shader);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e(TAG, "shader compile failed: " + GLES30.glGetShaderInfoLog(shader));
            GLES30.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }

    private static final String VERTEX_SHADER = """
            #version 300 es
            layout(location = 0) in vec2 aPosition;
            void main() {
              gl_Position = vec4(aPosition, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 300 es
            precision highp float;
            uniform vec2 uResolution, uCenter, uRevealCenter;
            uniform float uRevealRadius;
            uniform vec4 uMotion;
            out vec4 outColor;

            void main() {
                vec2 pixel = gl_FragCoord.xy;
                vec2 v = pixel - (0.5*uResolution + uCenter);
                float size = min(uResolution.x,uResolution.y);
                float r = max(0.001,length(v)/size);
                float t = uMotion.x;
                float angle = atan(v.y,v.x+0.001);
                float twist = 0.7*sin(t*1.3 + 3.0*r) + 0.48*cos(angle*3.0+t);
                float track = angle*(56.0/6.2831853) + twist;
                float lane = floor(track);
                float seed = fract(sin(lane*13.39)*387.64);
                float dist = abs(fract(track)-0.5)*r*size/8.9;
                float width = 0.34*uMotion.w + 0.7;
                // A logarithmic radius makes the streaks accelerate towards the viewer.
                float travel = fract(log2(r)*0.46 - t*(0.78+0.62*seed) + seed*3.0);
                float flash = smoothstep(0.10,0.67,travel)*(1.0-smoothstep(0.68,0.79,travel));
                float light = (0.13+flash)*(exp(-dist/width)+0.23*exp(-dist/(width*5.2)));
                float surge = exp(-14.0*abs(r-uMotion.z*1.6));
                float rim = 0.28*exp(-10.0*abs(r-0.18)) + 0.21*surge;
                float strength = smoothstep(0.045,0.19,r)*(light + rim)*(1.15+uMotion.y);
                float mask = uRevealRadius <= 0.0 ? 1.0 :
                    1.0-smoothstep(-1.5,1.5,distance(pixel,uRevealCenter)-uRevealRadius);
                outColor = vec4(vec3(mask*(1.0-exp(-strength))),mask);
            }
            """;
}
