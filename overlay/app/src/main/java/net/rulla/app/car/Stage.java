// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The place between the player and the car. The player draws into {@link #input}; while the car wants pictures,
 * each one is drawn with black bars into the input surface of an H.264 encoder. Its own thread does all of it.
 */
final class Stage extends MediaCodec.Callback implements SurfaceTexture.OnFrameAvailableListener {
    private static final long KEY_NS = 2000000000L;
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    private final CarServer server;
    private final HandlerThread thread = new HandlerThread("car-picture");
    private final Handler handler;
    private final Film.Rate rate = new Film.Rate();
    private final float[] matrix = new float[16];

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context;
    private EGLConfig config;
    /** Current while no encoder is there. */
    private EGLSurface none;
    private EGLSurface out;
    private int program;
    private int texture;
    private SurfaceTexture source;
    private Surface input;

    private MediaCodec codec;
    private Surface encoderSurface;
    private byte[] parameters;
    private int width;
    private int height;
    private int filmWidth;
    private int filmHeight;
    private float pixel = 1;
    private long lastKey;
    /** The time of the last picture that went into the encoder. */
    private long lastNs;
    private boolean hasPicture;

    /** In place of a film, for a song: a picture that is made once and encoded a few times a second. */
    private Bitmap still;
    private int stillTexture;
    private int stillProgram;
    private static final long STILL_MS = 200;
    private final Runnable stillPicture = new Runnable() {
        @Override
        public void run() {
            if (codec != null && still != null) {
                if (!paused) {
                    draw(System.nanoTime());
                }
                handler.postDelayed(this, STILL_MS);
            }
        }
    };

    /** True: nothing goes to the car. */
    volatile boolean paused;
    /** The picture comes this much after the time of the player, in ms; can be negative. */
    volatile int delayMs;
    volatile int bitRate;
    /** The picture has the shape of the film: the film fills it, without the thin bars of the rounding. */
    volatile boolean whole;
    private volatile boolean glow;
    private final int[] glowTexture = new int[1];
    private final int[] glowFrame = new int[1];
    private ByteBuffer glowPoints;
    private volatile byte[] glowSent;
    private long glowAt;
    private long glowTook;
    private int glowReads;

    Stage(CarServer server) {
        this.server = server;
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** Send GLOW with the colours of the pictures, from now. */
    void glow(boolean on) {
        if (on && !glow) {
            glowSent = null;    // the car may hold the grid of a thumbnail: send even if nothing has changed
        }
        glow = on;
    }

    /** The surface for the player, or null if the phone cannot make it. */
    Surface input() {
        CountDownLatch made = new CountDownLatch(1);
        handler.post(() -> {
            try {
                setUp();
            } catch (RuntimeException e) {
                Journal.error("picture", e);
            }
            made.countDown();
        });
        try {
            made.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return input;
    }

    void film(int width, int height, float pixelShape) {
        handler.post(() -> {
            filmWidth = width;
            filmHeight = height;
            pixel = pixelShape;
        });
    }

    /** A still picture of 16:9 in place of the film; null: the film again. */
    void still(Bitmap next) {
        handler.post(() -> {
            handler.removeCallbacks(stillPicture);
            still = next;
            if (next == null) {
                hasPicture = false;     // the last picture of the film before the song is not shown again
                return;
            }
            if (stillTexture == 0) {
                stillSetUp();
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stillTexture);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, next, 0);
            filmWidth = next.getWidth();
            filmHeight = next.getHeight();
            pixel = 1;
            glowSent = null;
            glowAt = 0;
            stillPicture.run();
        });
    }

    private void stillSetUp() {
        stillProgram = GLES20.glCreateProgram();
        GLES20.glAttachShader(stillProgram, shader(GLES20.GL_VERTEX_SHADER,
                "attribute vec4 at; attribute vec2 from; varying vec2 p; void main() { gl_Position = at; p = from; }"));
        GLES20.glAttachShader(stillProgram, shader(GLES20.GL_FRAGMENT_SHADER,
                "precision mediump float; varying vec2 p; uniform sampler2D s; void main() { gl_FragColor = texture2D(s, p); }"));
        GLES20.glLinkProgram(stillProgram);
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        stillTexture = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stillTexture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }

    void start(int width, int height) {
        handler.post(() -> {
            stopEncoder();
            this.width = width;
            this.height = height;
            try {
                startEncoder();
                handler.removeCallbacks(stillPicture);
                if (still != null) {
                    stillPicture.run();
                } else if (hasPicture && !paused) {
                    draw(System.nanoTime());    // a film that stands still gives no new picture
                }
            } catch (IOException | RuntimeException e) {
                Journal.error("encoder", e);
                stopEncoder();
                server.videoFailed();
            }
        });
    }

    void stop() {
        handler.post(this::stopEncoder);
    }

    void keyFrame() {
        handler.post(() -> {
            if (codec == null) {
                return;
            }
            sync();
            // A film whose picture stands still brings no new picture: draw the last one again.
            long asked = System.nanoTime();
            handler.postDelayed(() -> {
                if (codec != null && !paused && (hasPicture || still != null) && lastNs < asked) {
                    draw(System.nanoTime());
                }
            }, 150);
        });
    }

    /** Ends the thread. The player must not use the surface any more. */
    void close() {
        handler.post(() -> {
            stopEncoder();
            if (input != null) {
                input.release();
                source.release();
                input = null;
            }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                EGL14.eglDestroySurface(display, none);
                EGL14.eglDestroyContext(display, context);
                display = EGL14.EGL_NO_DISPLAY;
            }
        });
        thread.quitSafely();
    }

    private void setUp() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        EGL14.eglInitialize(display, version, 0, version, 1);
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        EGL14.eglChooseConfig(display, new int[] {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT | EGL14.EGL_WINDOW_BIT, EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE}, 0, configs, 0, 1, count, 0);
        config = configs[0];
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        none = EGL14.eglCreatePbufferSurface(display, config,
                new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, none, none, context)) {
            throw new IllegalStateException("EGL " + EGL14.eglGetError());
        }
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER,
                "attribute vec4 at; attribute vec4 from; uniform mat4 turn; varying vec2 p;"
                        + "void main() { gl_Position = at; p = (turn * from).xy; }"));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER,
                "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 p;"
                        + "uniform samplerExternalOES film; void main() { gl_FragColor = texture2D(film, p); }"));
        GLES20.glLinkProgram(program);
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        texture = id[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        source = new SurfaceTexture(texture);
        source.setOnFrameAvailableListener(this, handler);
        input = new Surface(source);
    }

    private static int shader(int type, String text) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, text);
        GLES20.glCompileShader(shader);
        return shader;
    }

    @Override
    public void onFrameAvailable(SurfaceTexture s) {
        if (input == null) {
            return;
        }
        s.updateTexImage();             // always, or the player waits for room
        s.getTransformMatrix(matrix);
        hasPicture = true;
        long now = System.nanoTime();
        long time = s.getTimestamp();   // when the player wants the picture to be seen
        if (Math.abs(time - now) > 500000000L) {
            time = now;
        }
        if (codec != null && !paused && still == null && rate.take(time)) {
            draw(time);
        }
    }

    private void draw(long ns) {
        int[] at = Film.place(filmWidth, filmHeight, pixel, width, height);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (whole && width - at[2] < 8 && height - at[3] < 8) {
            film(0, 0, width, height);
        } else {
            film(at[0], at[1], at[2], at[3]);
        }
        if (ns - lastKey >= KEY_NS) {
            sync();
            lastKey = ns;
        }
        lastNs = ns;
        EGLExt.eglPresentationTimeANDROID(display, out, ns + delayMs * 1000000L);
        EGL14.eglSwapBuffers(display, out);
        if (glow && ns - glowAt >= Glow.STEP_NS) {
            glowAt = ns;
            glow((int) ((ns + delayMs * 1000000L) / 1000000), at);
        }
    }

    /** Draws the film into this rectangle of the current frame buffer. */
    private void film(int x, int y, int w, int h) {
        GLES20.glViewport(x, y, w, h);
        if (still != null) {
            GLES20.glUseProgram(stillProgram);
            attribute(stillProgram, "at", new float[] {-1, -1, 1, -1, -1, 1, 1, 1});
            // a bitmap has its top row first
            attribute(stillProgram, "from", new float[] {0, 1, 1, 1, 0, 0, 1, 0});
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stillTexture);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            return;
        }
        GLES20.glUseProgram(program);
        attribute(program, "at", new float[] {-1, -1, 1, -1, -1, 1, 1, 1});
        attribute(program, "from", new float[] {0, 0, 1, 0, 0, 1, 1, 1});
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "turn"), 1, false, matrix, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /**
     * The colours of the film, without the bars: a second, tiny picture in its own frame buffer, so that only a few
     * points are read back. timeMs: the time of the FRAME of this picture.
     */
    private void glow(int timeMs, int[] place) {
        long begin = System.nanoTime();
        int[] grid = Glow.grid(place[2], place[3]);
        int w = grid[0] * Glow.POINTS;
        int h = grid[1] * Glow.POINTS;
        if (glowFrame[0] == 0) {
            GLES20.glGenTextures(1, glowTexture, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexture[0]);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, Glow.COLUMNS * Glow.POINTS,
                    Glow.ROWS * Glow.POINTS, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glGenFramebuffers(1, glowFrame, 0);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFrame[0]);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D,
                    glowTexture[0], 0);
            glowPoints = ByteBuffer.allocateDirect(Glow.COLUMNS * Glow.ROWS * Glow.POINTS * Glow.POINTS * 4)
                    .order(ByteOrder.nativeOrder());
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFrame[0]);
        film(0, 0, w, h);
        glowPoints.clear();
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, glowPoints);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        byte[] colours = Glow.mean(glowPoints, grid[0], grid[1]);
        glowTook += System.nanoTime() - begin;
        glowReads++;
        if (!Arrays.equals(colours, glowSent)) {
            glowSent = colours;
            server.glow(Glow.message(timeMs, grid[0], grid[1], colours));
        }
    }

    private static void attribute(int program, String name, float[] values) {
        FloatBuffer b = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(values).position(0);
        int at = GLES20.glGetAttribLocation(program, name);
        GLES20.glEnableVertexAttribArray(at);
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, b);
    }

    private void startEncoder() throws IOException {
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        // Not every encoder takes the optional keys, so try without them.
        for (boolean extras = true; ; extras = false) {
            codec.setCallback(this, handler);
            try {
                codec.configure(format(extras), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                break;
            } catch (IllegalArgumentException | MediaCodec.CodecException e) {
                if (!extras) {
                    throw e;
                }
                codec.reset();
            }
        }
        encoderSurface = codec.createInputSurface();
        codec.start();
        out = EGL14.eglCreateWindowSurface(display, config, encoderSurface, new int[] {EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, out, out, context)) {
            throw new IllegalStateException("EGL " + EGL14.eglGetError());
        }
        parameters = null;
        lastKey = 0;
        glowSent = null;
        glowAt = 0;
        Journal.say("encoder " + codec.getName() + ": " + width + "x" + height + ", " + bitRate / 1000 + " kbit/s");
    }

    private MediaFormat format(boolean extras) {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
        f.setInteger(MediaFormat.KEY_LEVEL, level(Sizes.level(width, height, 30, bitRate)));
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        // Key pictures are asked for by the time (draw): a count of pictures gives 2 s only at 30 pictures a second.
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 3600);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        if (extras) {
            f.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1);
            f.setInteger(MediaFormat.KEY_LATENCY, 1);
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        }
        return f;
    }

    private static int level(int level) {
        return level == 31 ? MediaCodecInfo.CodecProfileLevel.AVCLevel31
                : level == 32 ? MediaCodecInfo.CodecProfileLevel.AVCLevel32
                : level == 40 ? MediaCodecInfo.CodecProfileLevel.AVCLevel4
                : MediaCodecInfo.CodecProfileLevel.AVCLevel42;
    }

    private void stopEncoder() {
        if (codec == null) {
            return;
        }
        EGL14.eglMakeCurrent(display, none, none, context);
        if (out != null) {
            EGL14.eglDestroySurface(display, out);
            out = null;
        }
        codec.release();
        codec = null;
        if (glowReads > 0) {
            Journal.say("glow: " + glowReads + " reads, mean " + glowTook / glowReads / 1000 + " us");
            glowReads = 0;
            glowTook = 0;
        }
        if (encoderSurface != null) {
            encoderSurface.release();
            encoderSurface = null;
        }
        Journal.say("encoder stopped");
    }

    /** A new rate for the running encoder; a later one starts with it. */
    void rate(int bitsPerSecond) {
        handler.post(() -> {
            bitRate = bitsPerSecond;
            if (codec != null) {
                Bundle b = new Bundle();
                b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitsPerSecond);
                codec.setParameters(b);
            }
        });
    }

    private void sync() {
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        codec.setParameters(b);
    }

    @Override
    public void onInputBufferAvailable(MediaCodec mc, int index) {
    }

    @Override
    public void onOutputFormatChanged(MediaCodec mc, MediaFormat format) {
        ByteBuffer sps = format.getByteBuffer("csd-0");
        ByteBuffer pps = format.getByteBuffer("csd-1");
        if (mc == codec && sps != null && pps != null) {
            ByteArrayOutputStream both = new ByteArrayOutputStream();
            for (ByteBuffer b : new ByteBuffer[] {sps.duplicate(), pps.duplicate()}) {
                byte[] part = new byte[b.remaining()];
                b.get(part);
                both.write(part, 0, part.length);
            }
            parameters(both.toByteArray());
        }
    }

    private void parameters(byte[] next) {
        if (parameters == null) {
            parameters = next;
            server.config(next);
        }
    }

    @Override
    public void onOutputBufferAvailable(MediaCodec mc, int index, MediaCodec.BufferInfo info) {
        if (mc != codec) {
            return;
        }
        ByteBuffer buffer = mc.getOutputBuffer(index);
        byte[] data = new byte[info.size];
        if (buffer != null && info.size > 0) {
            buffer.position(info.offset);
            buffer.get(data);
        }
        mc.releaseOutputBuffer(index, false);
        if (data.length == 0) {
            return;
        }
        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            parameters(data);
            return;
        }
        boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
        if (key && parameters != null && !hasSps(data)) {
            byte[] whole = new byte[parameters.length + data.length];
            System.arraycopy(parameters, 0, whole, 0, parameters.length);
            System.arraycopy(data, 0, whole, parameters.length, data.length);
            data = whole;
        }
        if (!paused) {                  // a picture that was still in the encoder at the pause
            server.frame(data, key, (int) (info.presentationTimeUs / 1000));
        }
    }

    private static boolean hasSps(byte[] d) {
        for (int i = 0; i + 3 < d.length && i < 128; i++) {
            if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1 && (d[i + 3] & 0x1f) == 7) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onError(MediaCodec mc, MediaCodec.CodecException e) {
        if (mc == codec) {
            Journal.error("encoder", e);
            stopEncoder();
            server.videoFailed();
        }
    }
}
