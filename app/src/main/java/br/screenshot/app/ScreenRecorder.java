package br.screenshot.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;

/**
 * Grava vídeo H.264 (entrada por Surface) + áudio AAC (interno ou microfone)
 * e junta tudo num arquivo mp4 com MediaMuxer.
 */
class ScreenRecorder {

    static final int AUDIO_NONE = 0, AUDIO_INTERNAL = 1, AUDIO_MIC = 2, AUDIO_BOTH = 3;
    private static final int RATE = 44100;

    private static class Pending {
        boolean video;
        byte[] data;
        long pts;
        int flags;
    }

    private final MediaProjection projection;
    private final File file;
    private final int ow, oh, audioMode;
    private final float gainInt, gainMic;

    private MediaCodec vEnc, aEnc;
    private MediaMuxer muxer;
    private AudioRecord ar, ar2; // ar = principal; ar2 = microfone quando mistura
    private Surface inSurface;
    private Thread vThread, aThread;
    private volatile boolean stopAudio, abort;
    private int channels = 1;

    private final Object mux = new Object();
    private int vTrack = -1, aTrack = -1;
    private boolean muxStarted;
    private long baseUs;
    private long lastV = -1, lastA = -1;
    private final ArrayList<Pending> pending = new ArrayList<>();
    volatile String lastError;

    ScreenRecorder(MediaProjection projection, File file, int ow, int oh, int audioMode,
                   float gainInt, float gainMic) {
        this.projection = projection;
        this.file = file;
        this.ow = ow;
        this.oh = oh;
        this.audioMode = audioMode;
        this.gainInt = gainInt;
        this.gainMic = gainMic;
    }

    /** Cria os codificadores e devolve a Surface que recebe a imagem. */
    Surface prepare() throws Exception {
        MediaFormat vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ow, oh);
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        long br = (long) ow * oh * 4L;
        vf.setInteger(MediaFormat.KEY_BIT_RATE, (int) Math.max(2_000_000L, Math.min(12_000_000L, br)));
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        // repete o último quadro quando a tela está parada
        vf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);
        vEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        vEnc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inSurface = vEnc.createInputSurface();

        if (audioMode != AUDIO_NONE) {
            boolean wantInternal = audioMode == AUDIO_INTERNAL || audioMode == AUDIO_BOTH;
            boolean wantMic = audioMode == AUDIO_MIC || audioMode == AUDIO_BOTH;
            channels = wantInternal ? 2 : 1;
            int mask = channels == 2 ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
            int minBuf = AudioRecord.getMinBufferSize(RATE, mask, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf * 2, 16384);
            if (wantInternal) {
                if (Build.VERSION.SDK_INT < 29) {
                    throw new Exception("Áudio interno exige Android 10 ou superior");
                }
                AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();
                ar = new AudioRecord.Builder()
                        .setAudioPlaybackCaptureConfig(cfg)
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(RATE)
                                .setChannelMask(mask)
                                .build())
                        .setBufferSizeInBytes(bufSize)
                        .build();
                if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                    throw new Exception("não foi possível iniciar a captura do áudio interno");
                }
            }
            if (wantMic) {
                int micMask = AudioFormat.CHANNEL_IN_MONO;
                int micMin = AudioRecord.getMinBufferSize(RATE, micMask, AudioFormat.ENCODING_PCM_16BIT);
                AudioRecord m = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, micMask,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(micMin * 2, 16384));
                if (m.getState() != AudioRecord.STATE_INITIALIZED) {
                    m.release();
                    throw new Exception("não foi possível iniciar o microfone");
                }
                if (wantInternal) ar2 = m;
                else ar = m;
            }
            MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, channels);
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            af.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            aEnc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        return inSurface;
    }

    /** Começa a codificar. Chamar ANTES de ligar a Surface ao display virtual. */
    void start() {
        baseUs = System.nanoTime() / 1000;
        vEnc.start();
        if (aEnc != null) {
            aEnc.start();
            ar.startRecording();
            if (ar2 != null) ar2.startRecording();
        }
        vThread = new Thread(this::videoLoop, "rec-video");
        vThread.start();
        if (aEnc != null) {
            Runnable audioTask = ar2 != null ? this::audioLoopMixed : this::audioLoop;
            aThread = new Thread(audioTask, "rec-audio");
            aThread.start();
        }
    }

    // ------------------------------------------------------------ vídeo

    private void videoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (true) {
                int idx = vEnc.dequeueOutputBuffer(info, 10_000);
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (abort) break;
                    continue;
                }
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    onFormat(true, vEnc.getOutputFormat());
                    continue;
                }
                if (idx < 0) continue;
                ByteBuffer buf = vEnc.getOutputBuffer(idx);
                boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (buf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    write(true, buf, info);
                }
                vEnc.releaseOutputBuffer(idx, false);
                if (eos) break;
            }
        } catch (Exception e) {
            lastError = "vídeo: " + e;
        }
    }

    // ------------------------------------------------------------ áudio

    private void audioLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long frames = 0;
        long baseA = -1;
        long lastPts = 0;
        final float g = audioMode == AUDIO_MIC ? gainMic : gainInt;
        try {
            while (!stopAudio && !abort) {
                int idx = aEnc.dequeueInputBuffer(10_000);
                if (idx >= 0) {
                    ByteBuffer in = aEnc.getInputBuffer(idx);
                    in.clear();
                    int n = ar.read(in, Math.min(in.capacity(), 4096));
                    if (n > 0) {
                        if (g != 1f) applyGain(in, n, g);
                        long chunkFrames = n / (2L * channels);
                        long chunkUs = chunkFrames * 1_000_000L / RATE;
                        if (baseA < 0) baseA = System.nanoTime() / 1000 - chunkUs;
                        long pts = baseA + frames * 1_000_000L / RATE;
                        frames += chunkFrames;
                        lastPts = pts;
                        aEnc.queueInputBuffer(idx, 0, n, pts, 0);
                    } else {
                        aEnc.queueInputBuffer(idx, 0, 0, lastPts, 0);
                        if (n < 0) {
                            lastError = "áudio: erro de leitura " + n;
                            break;
                        }
                    }
                }
                drainAudio(info, false);
            }
            int idx = -1;
            for (int i = 0; i < 20 && idx < 0; i++) idx = aEnc.dequeueInputBuffer(100_000);
            if (idx >= 0) aEnc.queueInputBuffer(idx, 0, 0, lastPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drainAudio(info, true);
        } catch (Exception e) {
            lastError = "áudio: " + e;
        }
    }

    /** Lê exatamente buf.length bytes; completa com silêncio se faltar. Retorna bytes lidos ou erro (<0). */
    private static int readFully(AudioRecord r, byte[] buf) {
        int off = 0;
        while (off < buf.length) {
            int n = r.read(buf, off, buf.length - off);
            if (n < 0) {
                if (off == 0) return n;
                break;
            }
            if (n == 0) break;
            off += n;
        }
        java.util.Arrays.fill(buf, off, buf.length, (byte) 0);
        return off;
    }

    /** Aplica ganho (volume) a amostras de 16 bits, no buffer do codificador. */
    private static void applyGain(ByteBuffer b, int n, float g) {
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (short) ((b.get(i) & 0xff) | (b.get(i + 1) << 8));
            short sv = clip(Math.round(v * g));
            b.put(i, (byte) (sv & 0xff));
            b.put(i + 1, (byte) ((sv >> 8) & 0xff));
        }
    }

    private static short clip(int v) {
        return (short) Math.max(-32768, Math.min(32767, v));
    }

    /** Áudio interno (estéreo) + microfone (mono) misturados em estéreo. */
    private void audioLoopMixed() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final int F = 1024;
        byte[] ib = new byte[F * 4];
        byte[] mb = new byte[F * 2];
        byte[] out = new byte[F * 4];
        long frames = 0, baseA = -1, lastPts = 0;
        try {
            while (!stopAudio && !abort) {
                int idx = aEnc.dequeueInputBuffer(10_000);
                if (idx < 0) {
                    drainAudio(info, false);
                    continue;
                }
                int n1 = readFully(ar, ib);
                int n2 = readFully(ar2, mb);
                if (n1 < 0 && n2 < 0) {
                    lastError = "áudio: erro de leitura " + n1 + "/" + n2;
                    aEnc.queueInputBuffer(idx, 0, 0, lastPts, 0);
                    break;
                }
                if (n1 < 0) java.util.Arrays.fill(ib, (byte) 0);
                if (n2 < 0) java.util.Arrays.fill(mb, (byte) 0);
                for (int i = 0; i < F; i++) {
                    int l = (short) ((ib[4 * i] & 0xff) | (ib[4 * i + 1] << 8));
                    int r = (short) ((ib[4 * i + 2] & 0xff) | (ib[4 * i + 3] << 8));
                    int m = (short) ((mb[2 * i] & 0xff) | (mb[2 * i + 1] << 8));
                    short ol = clip(Math.round(l * gainInt + m * gainMic));
                    short or = clip(Math.round(r * gainInt + m * gainMic));
                    out[4 * i] = (byte) (ol & 0xff);
                    out[4 * i + 1] = (byte) ((ol >> 8) & 0xff);
                    out[4 * i + 2] = (byte) (or & 0xff);
                    out[4 * i + 3] = (byte) ((or >> 8) & 0xff);
                }
                ByteBuffer in = aEnc.getInputBuffer(idx);
                in.clear();
                in.put(out, 0, out.length);
                long chunkUs = F * 1_000_000L / RATE;
                if (baseA < 0) baseA = System.nanoTime() / 1000 - chunkUs;
                long pts = baseA + frames * 1_000_000L / RATE;
                frames += F;
                lastPts = pts;
                aEnc.queueInputBuffer(idx, 0, out.length, pts, 0);
                drainAudio(info, false);
            }
            int idx = -1;
            for (int i = 0; i < 20 && idx < 0; i++) idx = aEnc.dequeueInputBuffer(100_000);
            if (idx >= 0) aEnc.queueInputBuffer(idx, 0, 0, lastPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drainAudio(info, true);
        } catch (Exception e) {
            lastError = "áudio (mistura): " + e;
        }
    }

    private void drainAudio(MediaCodec.BufferInfo info, boolean untilEos) {
        while (true) {
            int idx = aEnc.dequeueOutputBuffer(info, untilEos ? 10_000 : 0);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEos || abort) return;
                continue;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                onFormat(false, aEnc.getOutputFormat());
                continue;
            }
            if (idx < 0) continue;
            ByteBuffer buf = aEnc.getOutputBuffer(idx);
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (buf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                write(false, buf, info);
            }
            aEnc.releaseOutputBuffer(idx, false);
            if (eos) return;
        }
    }

    // ------------------------------------------------------------ muxer

    private void onFormat(boolean video, MediaFormat format) {
        synchronized (mux) {
            if (muxStarted) return;
            if (video) vTrack = muxer.addTrack(format);
            else aTrack = muxer.addTrack(format);
            if (vTrack >= 0 && (aEnc == null || aTrack >= 0)) {
                muxer.start();
                muxStarted = true;
                MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                for (Pending p : pending) {
                    bi.set(0, p.data.length, p.pts, p.flags);
                    muxer.writeSampleData(p.video ? vTrack : aTrack, ByteBuffer.wrap(p.data), bi);
                }
                pending.clear();
            }
        }
    }

    private void write(boolean video, ByteBuffer buf, MediaCodec.BufferInfo info) {
        long pts = info.presentationTimeUs - baseUs;
        if (pts < 0) pts = 0;
        synchronized (mux) {
            long last = video ? lastV : lastA;
            if (pts <= last) pts = last + 1;
            if (video) lastV = pts;
            else lastA = pts;
            buf.position(info.offset);
            buf.limit(info.offset + info.size);
            if (muxStarted) {
                MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                bi.set(info.offset, info.size, pts, info.flags);
                muxer.writeSampleData(video ? vTrack : aTrack, buf, bi);
            } else {
                Pending p = new Pending();
                p.video = video;
                p.data = new byte[info.size];
                buf.get(p.data);
                p.pts = pts;
                p.flags = info.flags;
                pending.add(p);
            }
        }
    }

    // ------------------------------------------------------------ fim

    private static void join(Thread t, long ms) {
        if (t == null) return;
        try {
            t.join(ms);
        } catch (InterruptedException ignored) { }
    }

    /** Finaliza o arquivo. Retorna false se não houve dados suficientes. */
    boolean stop() {
        boolean ok = false;
        try {
            vEnc.signalEndOfInputStream();
        } catch (Exception e) {
            lastError = "fim do vídeo: " + e;
        }
        stopAudio = true;
        join(aThread, 4000);
        join(vThread, 4000);
        if (aThread != null && aThread.isAlive() || vThread != null && vThread.isAlive()) abort = true;
        synchronized (mux) {
            if (muxStarted && lastV >= 0) {
                try {
                    muxer.stop();
                    ok = true;
                } catch (Exception e) {
                    lastError = "muxer: " + e;
                }
            }
        }
        releaseAll();
        return ok;
    }

    /** Descarta tudo sem salvar. */
    void abort() {
        abort = true;
        stopAudio = true;
        join(aThread, 1500);
        join(vThread, 1500);
        releaseAll();
    }

    private void releaseAll() {
        try { if (muxer != null) muxer.release(); } catch (Exception ignored) { }
        try { if (vEnc != null) vEnc.stop(); } catch (Exception ignored) { }
        try { if (vEnc != null) vEnc.release(); } catch (Exception ignored) { }
        try { if (aEnc != null) aEnc.stop(); } catch (Exception ignored) { }
        try { if (aEnc != null) aEnc.release(); } catch (Exception ignored) { }
        try { if (ar != null) ar.stop(); } catch (Exception ignored) { }
        try { if (ar != null) ar.release(); } catch (Exception ignored) { }
        try { if (ar2 != null) ar2.stop(); } catch (Exception ignored) { }
        try { if (ar2 != null) ar2.release(); } catch (Exception ignored) { }
        try { if (inSurface != null) inSurface.release(); } catch (Exception ignored) { }
        muxer = null;
        vEnc = null;
        aEnc = null;
        ar = null;
        ar2 = null;
    }
}
