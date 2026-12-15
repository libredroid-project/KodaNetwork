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
 * Renders the React Bits "Aurora" background (reactbits.dev/backgrounds/aurora) natively.
 *
 * The original component runs a WebGL2 fragment shader. Here the same GLSL ES 3.00 shader
 * is compiled on OpenGL ES 3 and painted into a TextureView, using the exact props from
 * the design: colorStops #7cff67 / #a98d34 / #8f5cff, amplitude 1.55, blend 0.93,
 * height 0.9, speed 3, glow 2, scale 0.8, brightness 1.35 and 3 layers. The pointer
 * "reach" effect follows the finger, just like mouseInteraction in the web version.
 */
public class AuroraBackgroundView extends TextureView implements TextureView.SurfaceTextureListener {

    private static final String TAG = "AuroraGL";

    private static final String[] COLOR_STOPS = {"#7cff67", "#a98d34", "#8f5cff"};
    private static final float AMPLITUDE = 1.55f;
    private static final float BLEND = 0.93f;
    private static final float HEIGHT = 0.9f;
    private static final float SPEED = 3f;
    private static final float GLOW = 2f;
    private static final float SCALE = 0.8f;
    private static final float BRIGHTNESS = 1.35f;
    private static final int LAYERS = 3;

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

        private final float[] palette = new float[15];
        private boolean paletteReady;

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

        private void buildPalette() {
            float[][] stops = new float[COLOR_STOPS.length][3];
            for (int i = 0; i < COLOR_STOPS.length; i++) {
                stops[i] = toOklch(parseColor(COLOR_STOPS[i]));
            }
            float[][] unwrapped = unwrapHues(stops);
            for (int i = 0; i < 5; i++) {
                float[] s = unwrapped[Math.min(i, unwrapped.length - 1)];
                palette[i * 3] = s[0];
                palette[i * 3 + 1] = s[1];
                palette[i * 3 + 2] = s[2];
            }
            paletteReady = true;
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
                int locStops = GLES30.glGetUniformLocation(program, "uStops");
                if (locStops < 0) locStops = GLES30.glGetUniformLocation(program, "uStops[0]");
                int locStopCount = GLES30.glGetUniformLocation(program, "uStopCount");
                int locAmplitude = GLES30.glGetUniformLocation(program, "uAmplitude");
                int locBlend = GLES30.glGetUniformLocation(program, "uBlend");
                int locHeight = GLES30.glGetUniformLocation(program, "uHeight");
                int locScale = GLES30.glGetUniformLocation(program, "uScale");
                int locGlow = GLES30.glGetUniformLocation(program, "uGlow");
                int locBrightness = GLES30.glGetUniformLocation(program, "uBrightness");
                int locLayers = GLES30.glGetUniformLocation(program, "uLayers");
                int locFlip = GLES30.glGetUniformLocation(program, "uFlip");
                int locPointer = GLES30.glGetUniformLocation(program, "uPointer");
                int locReveal = GLES30.glGetUniformLocation(program, "uReveal");
                int locOpacity = GLES30.glGetUniformLocation(program, "uOpacity");
                int locLightMode = GLES30.glGetUniformLocation(program, "uLightMode");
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

                buildPalette();

                GLES30.glUniform1f(locAmplitude, AMPLITUDE);
                GLES30.glUniform1f(locBlend, BLEND);
                GLES30.glUniform1f(locHeight, HEIGHT);
                GLES30.glUniform1f(locScale, SCALE);
                GLES30.glUniform1f(locGlow, GLOW);
                GLES30.glUniform1f(locBrightness, BRIGHTNESS);
                GLES30.glUniform1i(locLayers, LAYERS);
                GLES30.glUniform1f(locFlip, 0f);
                GLES30.glUniform1i(locStopCount, COLOR_STOPS.length);
                GLES30.glUniform1f(locOpacity, 1f);
                GLES30.glUniform1f(locLightMode, 0f);
                GLES30.glUniform3fv(locStops, 5, palette, 0);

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
                    GLES30.glUniform3fv(locStops, 5, palette, 0);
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

    private static int parseColor(String hex) {
        try {
            return (int) Long.parseLong(hex.replace("#", ""), 16) | 0xFF000000;
        } catch (Exception e) {
            return 0xFFFFFFFF;
        }
    }

    /** same math as the React Bits component: sRGB -> linear -> OKLab -> OKLCH. */
    private static float[] toOklch(int color) {
        float r = ((color >> 16) & 0xFF) / 255f;
        float g = ((color >> 8) & 0xFF) / 255f;
        float b = (color & 0xFF) / 255f;
        r = r <= 0.04045f ? r / 12.92f : (float) Math.pow((r + 0.055f) / 1.055f, 2.4f);
        g = g <= 0.04045f ? g / 12.92f : (float) Math.pow((g + 0.055f) / 1.055f, 2.4f);
        b = b <= 0.04045f ? b / 12.92f : (float) Math.pow((b + 0.055f) / 1.055f, 2.4f);
        float l = (float) Math.cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b);
        float m = (float) Math.cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b);
        float s = (float) Math.cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b);
        float lab0 = 0.2104542553f * l + 0.793617785f * m - 0.0040720468f * s;
        float lab1 = 1.9779984951f * l - 2.428592205f * m + 0.4505937099f * s;
        float lab2 = 0.0259040371f * l + 0.7827717662f * m - 0.808675766f * s;
        return new float[]{lab0, (float) Math.hypot(lab1, lab2), (float) Math.atan2(lab2, lab1)};
    }

    /** keeps hue steps continuous around the colour ramp, like unwrapHues() in the source. */
    private static float[][] unwrapHues(float[][] stops) {
        int known = -1;
        for (int i = 0; i < stops.length; i++) {
            if (stops[i][1] > 0.02f) {
                known = i;
                break;
            }
        }
        float anchor = known == -1 ? 0f : stops[known][2];
        float previous = anchor;
        float[][] out = new float[stops.length][3];
        for (int i = 0; i < stops.length; i++) {
            float hue = stops[i][1] > 0.02f ? stops[i][2] : previous;
            while (hue - previous > Math.PI) hue -= (float) (Math.PI * 2);
            while (hue - previous < -Math.PI) hue += (float) (Math.PI * 2);
            previous = hue;
            out[i][0] = stops[i][0];
            out[i][1] = stops[i][1];
            out[i][2] = hue;
        }
        return out;
    }

    // ------------------------------------------------------------------------------------
    // Shader (React Bits Aurora, reactbits.dev/backgrounds/aurora)
    // ------------------------------------------------------------------------------------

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
            precision highp int;
            uniform vec2 uResolution;
            uniform float uTime;
            uniform vec3 uStops[5];
            uniform int uStopCount;
            uniform float uAmplitude;
            uniform float uBlend;
            uniform float uHeight;
            uniform float uScale;
            uniform float uGlow;
            uniform float uBrightness;
            uniform int uLayers;
            uniform float uFlip;
            uniform vec3 uPointer;
            uniform float uReveal;
            uniform float uOpacity;
            uniform float uLightMode;
            uniform float uRadiusPx;
            out vec4 outColor;

            vec3 permute(vec3 x) {
              return mod(((x * 34.0) + 1.0) * x, 289.0);
            }

            float snoise(vec2 v) {
              const vec4 C = vec4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
              vec2 i = floor(v + dot(v, C.yy));
              vec2 x0 = v - i + dot(i, C.xx);
              vec2 i1;
              i1 = (x0.x > x0.y) ? vec2(1.0, 0.0) : vec2(0.0, 1.0);
              vec4 x12 = x0.xyxy + C.xxzz;
              x12.xy -= i1;
              i = mod(i, 289.0);
              vec3 p = permute(permute(i.y + vec3(0.0, i1.y, 1.0)) + i.x + vec3(0.0, i1.x, 1.0));
              vec3 m = max(0.5 - vec3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
              m = m * m;
              m = m * m;
              vec3 x = 2.0 * fract(p * C.www) - 1.0;
              vec3 h = abs(x) - 0.5;
              vec3 ox = floor(x + 0.5);
              vec3 a0 = x - ox;
              m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
              vec3 g;
              g.x = a0.x * x0.x + h.x * x0.y;
              g.yz = a0.yz * x12.xz + h.yz * x12.yw;
              return 130.0 * dot(m, g);
            }

            float smootherstep(float edge0, float edge1, float x) {
              float t = clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
              return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
            }

            vec3 oklabToLinear(vec3 c) {
              float l = c.x + 0.3963377774 * c.y + 0.2158037573 * c.z;
              float m = c.x - 0.1055613458 * c.y - 0.0638541728 * c.z;
              float s = c.x - 0.0894841775 * c.y - 1.2914855480 * c.z;
              l = l * l * l;
              m = m * m * m;
              s = s * s * s;
              return vec3(
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
              );
            }

            vec3 toSrgb(vec3 c) {
              c = clamp(c, 0.0, 1.0);
              return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
            }

            vec3 ramp(float t) {
              float x = clamp(t, 0.0, 1.0) * float(uStopCount - 1);
              int i = int(min(floor(x), float(uStopCount - 2)));
              float f = x - float(i);
              f = f * f * (3.0 - 2.0 * f);
              vec3 lch = mix(uStops[i], uStops[i + 1], f);
              lch.x = mix(lch.x, min(lch.x, 0.7), uLightMode);
              return toSrgb(oklabToLinear(vec3(lch.x, lch.y * cos(lch.z), lch.y * sin(lch.z))));
            }

            float hash(vec2 p) {
              p = fract(p * vec2(123.34, 456.21));
              p += dot(p, p + 45.32);
              return fract(p.x * p.y);
            }

            void main() {
              vec2 frag = gl_FragCoord.xy;
              float y = 1.0 - frag.y / uResolution.y;
              y = mix(y, 1.0 - y, uFlip);
              float u = frag.x / uResolution.x;
              float X = (frag.x - uResolution.x * 0.5) / uResolution.y;
              float t = uTime;
              float reach = uPointer.z * exp(-pow((X - uPointer.x) / 0.38, 2.0));

              vec3 glow = vec3(0.0);
              float cover = 0.0;
              for (int k = 0; k < 3; k++) {
                if (k >= uLayers) break;
                float layer = float(k);
                float seed = layer * 13.7;
                float pace = t * (1.0 - layer * 0.18);
                float warp = snoise(vec2(X * 0.45 * uScale + pace * 0.02 + seed, pace * 0.05 + seed));
                float wave = snoise(vec2(X * 0.75 * uScale + warp * 0.35 - pace * 0.03 + seed, pace * 0.07 - seed)) * 0.72
                  + snoise(vec2(X * 1.6 * uScale + warp * 0.5 + pace * 0.04 - seed, pace * 0.1 + seed * 0.5)) * 0.28;
                float hem = uHeight + layer * 0.07 + wave * 0.15 * uAmplitude;
                hem += reach * 0.08 * (layer < 0.5 ? 1.0 : 0.4);
                hem = mix(-0.25, hem, uReveal);

                float soft = (0.04 + uBlend * 0.16) * (1.0 + layer * 0.9);
                float rise = hem - y;
                float low = -soft - uGlow * 0.14;
                float high = 0.26 + soft * 0.6;
                float body = pow(smootherstep(low, high, rise), 1.5 + uGlow * 0.6);
                float lobes = 0.86 + 0.14 * snoise(vec2(X * 0.9 * uScale - pace * 0.025 + seed, y * 0.3 + pace * 0.04));
                float alpha = body * lobes * (layer < 0.5 ? 1.0 : 0.32 / layer);
                alpha = clamp(alpha * (1.0 + reach * 0.25 * smootherstep(0.9, 0.0, abs(y - hem))), 0.0, 1.0);

                vec3 tint = ramp(u + 0.05 * sin(pace * 0.08 + layer * 2.3) + layer * 0.1 + max(rise, 0.0) * 0.05);
                glow = 1.0 - (1.0 - glow) * (1.0 - tint * alpha);
                cover = 1.0 - (1.0 - cover) * (1.0 - alpha);
              }

              float fade = smootherstep(0.0, 0.7, uReveal) * uOpacity;
              float strength = clamp(uBrightness, 0.0, 2.0);
              glow *= fade * min(strength, 1.0);
              cover *= fade * min(strength, 1.0);
              glow = 1.0 - pow(1.0 - glow, vec3(max(strength, 1.0)));
              float dither = (hash(frag) - 0.5) / 255.0;

              vec2 hp = frag - uResolution * 0.5;
              vec2 hd = abs(hp) - (uResolution * 0.5 - vec2(uRadiusPx));
              float cornerDist = length(max(hd, vec2(0.0))) + min(max(hd.x, hd.y), 0.0) - uRadiusPx;
              float cornerMask = 1.0 - smoothstep(-1.0, 1.0, cornerDist);

              if (uLightMode > 0.5) {
                vec3 tint = cover > 0.0001 ? glow / cover : vec3(0.0);
                cover *= smootherstep(0.0, 0.25, cover);
                float alpha = cover * 0.7;
                outColor = vec4(tint * alpha + dither, clamp(alpha + dither, 0.0, 1.0)) * cornerMask;
                return;
              }
              outColor = vec4(glow + dither, clamp(cover + dither, 0.0, 1.0)) * cornerMask;
            }
            """;
}
