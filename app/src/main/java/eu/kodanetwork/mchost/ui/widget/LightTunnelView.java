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

/**
 * Renders the React Bits "Light Tunnel" background (reactbits.dev/backgrounds/light-tunnel)
 * natively with its exact GLSL ES 3.00 shader. Used for the full screen explosion when the
 * Ultra hold button is filled up. Colours are tuned to the Koda ultra palette
 * (green / gold / violet).
 */
public class LightTunnelView extends TextureView implements TextureView.SurfaceTextureListener {

    private static final String TAG = "LightTunnelGL";

    // React Bits props: pure white/black tunnel
    private static final String CABLE_COLOR = "#ffffff";
    private static final String PULSE_COLOR = "#ffffff";
    private static final String TUNNEL_COLOR = "#9a9a9a";
    private static final float TUNNEL_OPACITY = 0.12f;
    private static final float BASE_SPEED = 0.38f;
    private static final boolean FLOW_OUTWARD = true;
    private static final float PULSE_SPEED = 3.8f;
    private static final float PULSE_LENGTH = 0.36f;
    private static final float PULSE_BLEND = 0.68f;
    private static final float PULSE_WIDTH = 1.0f;
    private static final float PULSE_DENSITY = 0.76f;
    private static final int CABLE_COUNT = 56;
    private static final float THICKNESS = 0.4f;
    private static final float RIM_WIDTH = 0.18f;
    private static final float WAVINESS = 0.24f;
    private static final float SWAY = 0.34f;
    private static final float BEND = 0.26f;
    private static final float SIZE = 1.3f;
    private static final float GLOW = 1.25f;
    private static final float FADE_NEAR = 0.45f;
    private static final float FADE_FAR = 1.9f;
    private static final float BASE_BRIGHTNESS = 1.12f;
    private static final boolean COLOR_VARIANCE = true;
    private static final boolean GRAIN = true;
    private static final float GRAIN_INTENSITY = 0.035f;
    private static final float OPACITY = 1f;
    private static final float INTRO_SECONDS = 0.7f;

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

        private final float[] cable = parseColor(CABLE_COLOR);
        private final float[] pulse = parseColor(PULSE_COLOR);
        private final float[] tunnel = parseColor(TUNNEL_COLOR);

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
                int uScale = GLES30.glGetUniformLocation(program, "uScale");
                int uRatio = GLES30.glGetUniformLocation(program, "uRatio");
                int uTime = GLES30.glGetUniformLocation(program, "uTime");
                int uDrift = GLES30.glGetUniformLocation(program, "uDrift");
                int uSteer = GLES30.glGetUniformLocation(program, "uSteer");
                int uBend = GLES30.glGetUniformLocation(program, "uBend");
                int uCount = GLES30.glGetUniformLocation(program, "uCount");
                int uSwing = GLES30.glGetUniformLocation(program, "uSwing");
                int uWave = GLES30.glGetUniformLocation(program, "uWave");
                int uWidth = GLES30.glGetUniformLocation(program, "uWidth");
                int uPulseWidth = GLES30.glGetUniformLocation(program, "uPulseWidth");
                int uHead = GLES30.glGetUniformLocation(program, "uHead");
                int uTail = GLES30.glGetUniformLocation(program, "uTail");
                int uChance = GLES30.glGetUniformLocation(program, "uChance");
                int uSpacing = GLES30.glGetUniformLocation(program, "uSpacing");
                int uPulseSpeed = GLES30.glGetUniformLocation(program, "uPulseSpeed");
                int uFlow = GLES30.glGetUniformLocation(program, "uFlow");
                int uHalo = GLES30.glGetUniformLocation(program, "uHalo");
                int uGlow = GLES30.glGetUniformLocation(program, "uGlow");
                int uBrightness = GLES30.glGetUniformLocation(program, "uBrightness");
                int uVariance = GLES30.glGetUniformLocation(program, "uVariance");
                int uBody = GLES30.glGetUniformLocation(program, "uBody");
                int uFadeNear = GLES30.glGetUniformLocation(program, "uFadeNear");
                int uFadeFar = GLES30.glGetUniformLocation(program, "uFadeFar");
                int uCable = GLES30.glGetUniformLocation(program, "uCable");
                int uPulse = GLES30.glGetUniformLocation(program, "uPulse");
                int uTunnel = GLES30.glGetUniformLocation(program, "uTunnel");
                int uSurge = GLES30.glGetUniformLocation(program, "uSurge");
                int uReveal = GLES30.glGetUniformLocation(program, "uReveal");
                int uGrain = GLES30.glGetUniformLocation(program, "uGrain");
                int uSeed = GLES30.glGetUniformLocation(program, "uSeed");
                int uLight = GLES30.glGetUniformLocation(program, "uLight");
                int uOpacity = GLES30.glGetUniformLocation(program, "uOpacity");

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
                float drift = 0f;
                float reveal = 0f;
                float surgeAge = 10f;
                float ratio = density;
                float span = 3.4f;
                float flow = FLOW_OUTWARD ? 1f : -1f;
                float length = PULSE_LENGTH * 1.2f;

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
                    float speedMul = 1f + en * 1.1f;
                    time += dt * BASE_SPEED * speedMul;
                    drift += dt * (BASE_SPEED + 0.2f) * speedMul;
                    if (reveal < 1f) reveal = Math.min(1f, reveal + dt / INTRO_SECONDS);
                    surgeAge += dt;

                    float minSide = Math.min(w, h);
                    float travel = surgeAge * 2.6f;
                    float surgeDepth = flow > 0f ? span - travel : -0.6f + travel;
                    float surgeLevel = surgeAge < 2.4f
                            ? Math.min(1f, surgeAge / 0.12f) * (float) Math.exp(-surgeAge * 1.1f)
                            : 0f;
                    float eased = reveal * reveal * (3f - 2f * reveal);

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
                    GLES30.glUniform1f(uScale, minSide * 0.5f * SIZE);
                    GLES30.glUniform1f(uRatio, ratio);
                    GLES30.glUniform1f(uTime, time);
                    GLES30.glUniform1f(uDrift, drift);
                    GLES30.glUniform2f(uSteer, 0f, 0f);
                    GLES30.glUniform1f(uBend, BEND * 0.45f);
                    GLES30.glUniform1f(uCount, CABLE_COUNT);
                    GLES30.glUniform1f(uSwing, (float) (Math.sin(drift * 0.9f) * SWAY * 0.5f) / (float) (Math.PI * 2));
                    GLES30.glUniform1f(uWave, WAVINESS * 0.15f);
                    GLES30.glUniform1f(uWidth, (0.25f + THICKNESS * 1.5f) * ratio);
                    GLES30.glUniform1f(uPulseWidth, 0.6f + PULSE_WIDTH * 0.9f);
                    GLES30.glUniform1f(uHead, length * (0.08f + PULSE_BLEND * 0.22f));
                    GLES30.glUniform1f(uTail, length * (0.5f + PULSE_BLEND * 0.7f));
                    GLES30.glUniform1f(uChance, PULSE_DENSITY);
                    GLES30.glUniform1f(uSpacing, 0.4f);
                    GLES30.glUniform1f(uPulseSpeed, PULSE_SPEED * 4f);
                    GLES30.glUniform1f(uFlow, flow);
                    GLES30.glUniform1f(uHalo, 1.2f + RIM_WIDTH * 8f);
                    GLES30.glUniform1f(uGlow, GLOW);
                    GLES30.glUniform1f(uBrightness, BASE_BRIGHTNESS * (1f + en * 0.75f));
                    GLES30.glUniform1f(uVariance, COLOR_VARIANCE ? 1f : 0f);
                    GLES30.glUniform1f(uBody, TUNNEL_OPACITY);
                    GLES30.glUniform1f(uFadeNear, FADE_NEAR);
                    GLES30.glUniform1f(uFadeFar, FADE_FAR);
                    GLES30.glUniform3f(uCable, cable[0], cable[1], cable[2]);
                    GLES30.glUniform3f(uPulse, pulse[0], pulse[1], pulse[2]);
                    GLES30.glUniform3f(uTunnel, tunnel[0], tunnel[1], tunnel[2]);
                    GLES30.glUniform3f(uSurge, surgeDepth, surgeLevel, 0.22f);
                    GLES30.glUniform1f(uReveal, 1.7f - eased * 3.6f);
                    GLES30.glUniform1f(uGrain, GRAIN ? GRAIN_INTENSITY : 0f);
                    GLES30.glUniform1f(uSeed, 0f);
                    GLES30.glUniform1f(uLight, 0f);
                    GLES30.glUniform1f(uOpacity, OPACITY);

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

    private static float[] parseColor(String hex) {
        try {
            int c = (int) Long.parseLong(hex.replace("#", ""), 16);
            return new float[]{((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f};
        } catch (Exception e) {
            return new float[]{1f, 1f, 1f};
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

    // exact fragment shader from React Bits LightTunnel
    private static final String FRAGMENT_SHADER = """
            #version 300 es
            precision highp float;
            uniform vec2 uResolution;
            uniform vec2 uCenter;
            uniform vec2 uRevealCenter;
            uniform float uRevealRadius;
            uniform float uScale;
            uniform float uRatio;
            uniform float uTime;
            uniform float uDrift;
            uniform vec2 uSteer;
            uniform float uBend;
            uniform float uCount;
            uniform float uSwing;
            uniform float uWave;
            uniform float uWidth;
            uniform float uPulseWidth;
            uniform float uHead;
            uniform float uTail;
            uniform float uChance;
            uniform float uSpacing;
            uniform float uPulseSpeed;
            uniform float uFlow;
            uniform float uHalo;
            uniform float uGlow;
            uniform float uBrightness;
            uniform float uVariance;
            uniform float uBody;
            uniform float uFadeNear;
            uniform float uFadeFar;
            uniform vec3 uCable;
            uniform vec3 uPulse;
            uniform vec3 uTunnel;
            uniform vec3 uSurge;
            uniform float uReveal;
            uniform float uGrain;
            uniform float uSeed;
            uniform float uLight;
            uniform float uOpacity;
            out vec4 outColor;

            const float TAU = 6.2831853;

            vec3 inkOf(vec3 color, float depthOfInk) {
              float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
              float peak = max(color.r, max(color.g, color.b));
              float chroma = (peak - min(color.r, min(color.g, color.b))) / max(peak, 0.001);
              return color * min(1.0, mix(depthOfInk, depthOfInk * 1.7, chroma) / max(luma, 0.001));
            }

            float hash(float n) {
              return fract(sin(n * 127.1 + uSeed * 311.7) * 43758.5453);
            }

            vec2 bendAt(float depth) {
              float reach = 1.0 - exp(-max(depth, 0.0) * 0.55);
              vec2 wobble = vec2(sin(uDrift * 0.37 + depth * 0.31), cos(uDrift * 0.29 + depth * 0.23)) * uBend;
              return (wobble + uSteer) * reach;
            }

            void main() {
              vec2 p = (gl_FragCoord.xy - 0.5 * uResolution - uCenter) / uScale;
              float depth = -log(max(length(p), 1e-5));
              vec2 q = p;
              for (int i = 0; i < 4; i++) {
                q = p - bendAt(depth);
                depth = -log(max(length(q), 1e-5));
              }
              float r = length(q);
              float px = r * uScale;
              float turn = atan(q.y, q.x) / TAU;
              float s = turn - uSwing - uWave * sin(depth * 1.2 + uDrift * 0.5);
              float cell = floor(s * uCount);
              float spacing = TAU * px / uCount;
              float near = smoothstep(0.55, 1.25, r);
              float width = uWidth * (1.0 + near * 1.2);
              float soft = uRatio * (0.55 + near * 0.9);
              float tight = uRatio * uHalo * (1.0 + near);
              float wide = tight * 4.5;

              float lines = 0.0;
              float body = 0.0;
              vec3 glow = vec3(0.0);
              float strokes = 0.0;
              for (int k = -3; k <= 3; k++) {
                float i = cell + float(k);
                float id = mod(i, uCount);
                float h1 = hash(id);
                float h2 = hash(id + 17.0);
                float h3 = hash(id + 41.0);
                float h4 = hash(id + 73.0);
                float center = (i + 0.5 + (h1 - 0.5) * 0.55) / uCount;
                center += 0.12 * sin(depth * (0.8 + h2 * 0.9) + uDrift * (0.4 + h3 * 0.5) + h4 * TAU) / uCount;
                float d = abs(s - center) * TAU * px;
                float shade = 1.0 + uVariance * (h3 - 0.5) * 0.9;
                float reach = smoothstep(spacing * 2.4, spacing * 1.4, d);

                lines += smoothstep(width + soft, width - soft, d) * shade;
                body += exp(-d / max(spacing * 0.22, 0.001)) * shade * reach;

                float x = depth * uSpacing + uTime * uPulseSpeed * (0.55 + h2 * 0.6) * uFlow + h4 * 7.0;
                float lead = (fract(x) - 0.5) / uSpacing * uFlow;
                float lit = step(hash(id * 3.7 + floor(x) * 13.1), uChance);
                float limit = 0.5 / uSpacing;
                float head = exp(-pow(max(-lead, 0.0) / uHead, 2.0)) * smoothstep(-limit, -limit * 0.8, lead);
                float tail = exp(-max(lead, 0.0) / uTail) * smoothstep(limit, limit * 0.55, lead);
                float pulse = (lead < 0.0 ? head : tail) * lit;
                float ring = uSurge.y * exp(-pow((depth - uSurge.x) / uSurge.z, 2.0));
                pulse = max(pulse, ring);
                float hot = pulse * (lead < 0.0 ? 1.0 : exp(-max(lead, 0.0) / (uTail * 0.35)));

                float core = uPulseWidth * width + 0.35 * uRatio;
                float stroke = smoothstep(core + soft, core - soft, d);
                float bloom = (exp(-d / tight) * 0.7 + exp(-d / wide) * 0.18) * uGlow * reach;
                vec3 tint = mix(uPulse, vec3(1.0), hot * 0.55 * (1.0 - uLight));
                glow += tint * pulse * (stroke * 1.5 + bloom) * shade;
                strokes += pulse * stroke * shade;
              }

              float lod = smoothstep(4.0, 1.2, spacing);
              float average = min(2.0 * uWidth / max(spacing, 0.001), 1.0);
              lines = mix(lines, average, lod);
              glow = mix(glow, uPulse * average * 0.6 * uChance, lod);
              strokes = mix(strokes, average * 0.6 * uChance, lod);
              body = mix(body, 1.0, lod) * uBody;

              float rr = r * 0.25;
              float fade = smoothstep(0.0, uFadeNear, rr) * smoothstep(uFadeFar, uFadeFar * 0.55, rr);
              fade *= smoothstep(uReveal - 0.6, uReveal, depth);

              float grain = 1.0;
              if (uGrain > 0.0) {
                grain += (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233)) + uTime * 7.0) * 43758.5453) - 0.5) * uGrain * 4.0;
              }

              if (uLight > 0.5) {
                float hairline = clamp(lines * 0.26 + body * 0.2, 0.0, 1.0);
                float stroke = clamp(strokes * 1.6, 0.0, 1.0);
                float haze = clamp(length(glow) * 0.12, 0.0, 0.25);
                float ink = clamp(hairline + stroke + haze, 0.0, 1.0) * fade * uOpacity * grain;
                vec3 tone = mix(inkOf(uCable, 0.3), inkOf(uPulse, 0.16), clamp(stroke + haze * 2.0, 0.0, 1.0));
                tone = mix(tone, inkOf(uTunnel, 0.3), clamp(body * uBody, 0.0, 1.0) * 0.5);
                outColor = vec4(tone * ink, ink);
              } else {
                vec3 light = (uCable * lines * 0.12 + uTunnel * body * 0.35 + glow) * uBrightness * fade * grain;
                vec3 mapped = (1.0 - exp(-light * 1.4)) * uOpacity;
                outColor = vec4(mapped, max(mapped.r, max(mapped.g, mapped.b)));
              }
              if (uRevealRadius > 0.0) {
                float maskDist = length(gl_FragCoord.xy - uRevealCenter) - uRevealRadius;
                outColor *= 1.0 - smoothstep(-1.5, 1.5, maskDist);
              }
            }
            """;
}
