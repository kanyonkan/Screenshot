package br.screenshot.app;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Recebe a tela inteira (via display virtual) e desenha apenas um recorte
 * na Surface do MediaRecorder, usando OpenGL.
 */
class GlCropper implements SurfaceTexture.OnFrameAvailableListener {

    private static final String VS =
            "attribute vec4 aPos;attribute vec2 aTex;uniform mat4 uMat;varying vec2 vTex;"
                    + "void main(){gl_Position=aPos;vTex=(uMat*vec4(aTex,0.0,1.0)).xy;}";
    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float;varying vec2 vTex;uniform samplerExternalOES sTex;"
                    + "void main(){gl_FragColor=texture2D(sTex,vTex);}";

    private final Surface outSurface;
    private final int outW, outH, inW, inH;
    private final float[] crop; // esq, topo, dir, base (0..1, origem no topo)

    private final HandlerThread thread = new HandlerThread("gl-crop");
    private Handler handler;
    private volatile boolean released;

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private SurfaceTexture st;
    private Surface inSurface;
    private int texId, program, aPos, aTex, uMat, sTex;
    private final float[] texMat = new float[16];
    private FloatBuffer posBuf, texBuf;

    GlCropper(Surface out, int outW, int outH, int inW, int inH, float[] crop) {
        this.outSurface = out;
        this.outW = outW;
        this.outH = outH;
        this.inW = inW;
        this.inH = inH;
        this.crop = crop;
    }

    /** Prepara o OpenGL e devolve a Surface que deve receber a tela inteira. */
    Surface start() throws Exception {
        thread.start();
        handler = new Handler(thread.getLooper());
        final CountDownLatch latch = new CountDownLatch(1);
        final Exception[] err = new Exception[1];
        handler.post(() -> {
            try {
                initGl();
            } catch (Exception e) {
                err[0] = e;
            }
            latch.countDown();
        });
        if (!latch.await(5, TimeUnit.SECONDS)) throw new Exception("OpenGL não iniciou");
        if (err[0] != null) throw err[0];
        return inSurface;
    }

    private static FloatBuffer buf(float[] a) {
        FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(a).position(0);
        return b;
    }

    private int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private void initGl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] ver = new int[2];
        if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) throw new RuntimeException("eglInitialize");
        int[] cfgAttr = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                0x3142, 1, // EGL_RECORDABLE_ANDROID
                EGL14.EGL_NONE};
        EGLConfig[] cfgs = new EGLConfig[1];
        int[] n = new int[1];
        if (!EGL14.eglChooseConfig(eglDisplay, cfgAttr, 0, cfgs, 0, 1, n, 0) || n[0] < 1) {
            throw new RuntimeException("eglChooseConfig");
        }
        int[] ctxAttr = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
        eglContext = EGL14.eglCreateContext(eglDisplay, cfgs[0], EGL14.EGL_NO_CONTEXT, ctxAttr, 0);
        int[] sAttr = {EGL14.EGL_NONE};
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfgs[0], outSurface, sAttr, 0);
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw new RuntimeException("eglMakeCurrent");
        }

        int vs = compile(GLES20.GL_VERTEX_SHADER, VS);
        int fs = compile(GLES20.GL_FRAGMENT_SHADER, FS);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("link: " + GLES20.glGetProgramInfoLog(program));
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aTex = GLES20.glGetAttribLocation(program, "aTex");
        uMat = GLES20.glGetUniformLocation(program, "uMat");
        sTex = GLES20.glGetUniformLocation(program, "sTex");

        float l = crop[0], t = crop[1], r = crop[2], b = crop[3];
        // ordem: inferior-esq, inferior-dir, superior-esq, superior-dir
        posBuf = buf(new float[]{-1, -1, 1, -1, -1, 1, 1, 1});
        texBuf = buf(new float[]{l, 1 - b, r, 1 - b, l, 1 - t, r, 1 - t});

        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        texId = tex[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        st = new SurfaceTexture(texId);
        st.setDefaultBufferSize(inW, inH);
        inSurface = new Surface(st);
        st.setOnFrameAvailableListener(this, handler);
    }

    @Override
    public void onFrameAvailable(SurfaceTexture s) {
        if (released) return;
        try {
            s.updateTexImage();
            s.getTransformMatrix(texMat);
            GLES20.glViewport(0, 0, outW, outH);
            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
            GLES20.glUniform1i(sTex, 0);
            GLES20.glUniformMatrix4fv(uMat, 1, false, texMat, 0);
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, posBuf);
            GLES20.glEnableVertexAttribArray(aTex);
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texBuf);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, s.getTimestamp());
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);
        } catch (Exception ignored) { }
    }

    /** Para o desenho e libera tudo (espera terminar). */
    void release() {
        released = true;
        if (handler == null) return;
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(() -> {
            try {
                if (st != null) {
                    st.setOnFrameAvailableListener(null);
                    st.release();
                }
                if (inSurface != null) inSurface.release();
                if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
                    if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext);
                    EGL14.eglReleaseThread();
                    EGL14.eglTerminate(eglDisplay);
                }
            } catch (Exception ignored) { }
            latch.countDown();
        });
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) { }
        thread.quitSafely();
    }
}
