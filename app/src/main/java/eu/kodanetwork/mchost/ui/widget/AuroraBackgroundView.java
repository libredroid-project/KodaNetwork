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

/** Three moving ribbons of light behind the Ultra controls. */
public class AuroraBackgroundView extends TextureView implements TextureView.SurfaceTextureListener {

    private static final String TAG = "AuroraGL";

    private static final float SPEED = 3f;

    private volatile RenderThread renderer;
    private float cornerRadiusPx;

    public AuroraBackgroundView(Context context) {
        this(context, null);
    }

    public AuroraBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOpaque(false);
        setSurfaceTextureListener(this);
        cornerRadiusPx = 22f * context.getResources().getDisplayMetrics().density;
    }

    /** normalized pointer position inside the view, 0..1; drives the shader reach effect. */
    public void setPointer(float nx, float ny) {
        RenderThread r = renderer;
        if (r != null) r.setPointer(nx, ny);
    }

    public void clearPointer() {
        RenderThread r = renderer;
        if (r != null) r.clearPointer();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            cornerRadiusPx = 22f * getResources().getDisplayMetrics().density;
            RenderThread r = renderer;
            if (r != null) r.setSize(w, h, cornerRadiusPx);
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        try {
            surface.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
        } catch (Exception ignored) {
        }
        stopRenderer();
        cornerRadiusPx = 22f * getResources().getDisplayMetrics().density;
        RenderThread r = new RenderThread(surface, Math.max(1, width), Math.max(1, height), cornerRadiusPx);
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
        if (r != null) r.setSize(Math.max(1, width), Math.max(1, height), cornerRadiusPx);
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
    // GL render thread
    // ------------------------------------------------------------------------------------

    private static final class RenderThread extends Thread {

        private final SurfaceTexture surfaceTexture;
        private volatile int width;
        private volatile int height;
        private volatile float radiusPx;
        private volatile boolean running = true;
        private volatile float targetNx = 0.5f;
        private volatile float targetNy = 0.5f;
        private volatile float targetReach = 0f;


        RenderThread(SurfaceTexture st, int w, int h, float r) {
            super("AuroraGL");
            this.surfaceTexture = st;
            this.width = w;
            this.height = h;
            this.radiusPx = r;
        }

        void setSize(int w, int h, float r) {
            width = w;
            height = h;
            radiusPx = r;
        }

        void setPointer(float nx, float ny) {
            targetNx = nx;
            targetNy = ny;
            targetReach = 1f;
        }

        void clearPointer() {
            targetReach = 0f;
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
            int vao = 0;
            try {
                program = buildProgram();
                if (program == 0) {
                    return;
                }
                GLES30.glUseProgram(program);
                int locResolution = GLES30.glGetUniformLocation(program, "uResolution");
                int locTime = GLES30.glGetUniformLocation(program, "uTime");
                int locPointer = GLES30.glGetUniformLocation(program, "uPointer");
                int locReveal = GLES30.glGetUniformLocation(program, "uReveal");
                int locRadius = GLES30.glGetUniformLocation(program, "uRadiusPx");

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
                vao = vaos[0];
                GLES30.glBindVertexArray(vao);
                GLES30.glEnableVertexAttribArray(0);
                GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0);

                long lastNs = System.nanoTime();
                double clock = 0.0;
                float reveal = 0f;
                float px = 0f;
                float reach = 0f;
                boolean revealedOnce = false;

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

                    clock += dt * SPEED;
                    if (reveal < 1f) reveal = Math.min(1f, reveal + dt / 2.4f);
                    if (!revealedOnce && reveal >= 1f) revealedOnce = true;

                    float tpx = (targetNx - 0.5f) * ((float) w / (float) h);
                    float follow = 1f - (float) Math.exp(-dt / 0.6f);
                    px += (tpx - px) * follow;
                    float tr = targetReach;
                    float reachFollow = 1f - (float) Math.exp(-dt / (tr > 0.5f ? 0.9f : 1.4f));
                    reach += (tr - reach) * reachFollow;

                    float revealEase = 1f - (float) Math.pow(1f - reveal, 3.0);

                    GLES30.glViewport(0, 0, w, h);
                    GLES30.glDisable(GLES30.GL_BLEND);
                    GLES30.glDisable(GLES30.GL_DEPTH_TEST);
                    GLES30.glClearColor(0f, 0f, 0f, 0f);
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                    GLES30.glUseProgram(program);
                    GLES30.glBindVertexArray(vao);

                    GLES30.glUniform2f(locResolution, w, h);
                    GLES30.glUniform1f(locTime, (float) clock);
                    GLES30.glUniform3f(locPointer, px, 0.5f, reach);
                    GLES30.glUniform1f(locReveal, revealEase);
                    GLES30.glUniform1f(locRadius, radiusPx);

                    GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
                    EGL14.eglSwapBuffers(display, surface);

                    long frameNs = System.nanoTime() - nowNs;
                    long targetNs = 16_000_000L;
                    if (frameNs < targetNs) {
                        sleepQuiet((targetNs - frameNs) / 1_000_000L);
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "aurora render failed", t);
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
            uniform vec2 uResolution;
            uniform float uTime, uReveal, uRadiusPx;
            uniform vec3 uPointer;
            out vec4 outColor;

            // Each curtain has a bright lower edge and a longer translucent tail.
            float curtain(vec2 p, float t, float phase, float lift) {
                float x = p.x + 0.06 * sin(7.0*p.x - t + phase);
                float h = lift + 0.16*sin(x*3.6 + phase + t) + 0.052*cos(x*9.1 - t*1.3);
                float d = p.y-h;
                float folds = 0.69 + 0.19*sin(46.0*x+phase+t) + 0.12*cos(93.0*x-2.0*t);
                return 0.48*exp(-abs(d)*22.0) + folds*exp(-max(0.0,d)*4.7+min(0.0,d)*10.0);
            }

            void main() {
                vec2 centered = gl_FragCoord.xy - 0.5*uResolution;
                vec2 p = centered/uResolution.y;
                float t = uTime*0.32;
                float touch = (p.x-uPointer.x)*4.0;
                p.y -= 0.15*uPointer.z*exp(-touch*touch);
                float mixPos = smoothstep(-0.49,0.49,centered.x/uResolution.x + 0.09*sin(t+p.y*3.0));
                vec3 lime = vec3(124.0,255.0,103.0)/255.0;
                vec3 gold = vec3(169.0,141.0,52.0)/255.0;
                vec3 violet = vec3(143.0,92.0,255.0)/255.0;
                vec3 tint = mix(mix(lime,gold,smoothstep(0.0,0.5,mixPos)),violet,smoothstep(0.5,1.0,mixPos));
                vec3 color = tint*curtain(p,t,0.2,0.08)
                    + 0.35*mix(violet,lime,mixPos)*curtain(p,t*0.69,2.1,0.20)
                    + 0.25*gold*curtain(p,-t*0.53,4.0,-0.05);
                vec2 d = abs(centered) - 0.5*uResolution + uRadiusPx;
                float border = 1.0-smoothstep(uRadiusPx-1.0,uRadiusPx,length(max(d,0.0)));
                float a = border*uReveal;
                outColor = vec4((1.0-exp(-color*1.32))*a,a);
            }
            """;
}
