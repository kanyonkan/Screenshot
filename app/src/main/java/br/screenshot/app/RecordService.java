package br.screenshot.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.media.MediaScannerConnection;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Gravação de tela (com áudio do microfone), tela inteira ou área. */
public class RecordService extends Service {

    static final String ACTION_TOGGLE = "br.screenshot.app.REC_TOGGLE";
    static final String ACTION_STOP = "br.screenshot.app.REC_STOP";
    static final String ACTION_REDEFINE = "br.screenshot.app.REC_REDEFINE";
    private static final String CHANNEL = "record";
    private static final int NOTIF_ID = 2;

    static volatile RecordService instance;

    private final Handler main = new Handler(Looper.getMainLooper());

    private WindowManager wm;
    private MediaProjection projection;
    private VirtualDisplay vd;
    private ImageReader dummy;      // superfície "vazia" enquanto não grava
    private int w, h, dpi;
    private int audioMode; // 0 nenhum, 1 interno, 2 microfone, 3 interno + microfone

    private FloatButtonView btn;
    private WindowManager.LayoutParams btnLp;
    private SelectionView sel;
    private RemoveTarget target;
    private int offX, offY; // diferença entre a posição da janela e a da tela

    private ScreenRecorder recorder;
    private GlCropper gl;
    private File outFile;
    private boolean recording;
    private boolean selecting;
    private long lastToggle;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String a = intent.getAction();
            if (ACTION_STOP.equals(a)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            if (ACTION_TOGGLE.equals(a)) {
                requestToggle();
                return START_NOT_STICKY;
            }
            if (ACTION_REDEFINE.equals(a)) {
                redefineArea();
                return START_NOT_STICKY;
            }
        }
        if (projection != null) return START_NOT_STICKY;

        Diag.log(this, "gravação: serviço iniciando");
        audioMode = intent == null ? 0 : intent.getIntExtra("audioMode", 0);
        if (audioMode != 0 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Diag.log(this, "gravação: sem permissão de áudio, gravando sem som");
            audioMode = 0;
        }
        if ((audioMode == 1 || audioMode == 3) && Build.VERSION.SDK_INT < 29) {
            Diag.log(this, "gravação: áudio interno exige Android 10+, gravando sem som");
            audioMode = 0;
        }
        try {
            startForegroundCompat();
            Diag.log(this, "gravação: foreground OK (áudio: " + (audioMode == 1 ? "interno" : audioMode == 2 ? "microfone" : audioMode == 3 ? "interno + microfone" : "nenhum") + ")");
        } catch (Exception e) {
            Diag.log(this, "ERRO gravação foreground: " + Diag.stack(e));
            toast("Erro ao iniciar o serviço (veja o relatório no app)");
            stopSelf();
            return START_NOT_STICKY;
        }

        int code = intent == null ? 0 : intent.getIntExtra("code", 0);
        Intent data = intent == null ? null : getProjectionData(intent);
        if (data == null) {
            Diag.log(this, "ERRO gravação: permissão de gravação sem dados");
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            setup(code, data);
        } catch (Exception e) {
            Diag.log(this, "ERRO gravação projeção: " + Diag.stack(e));
            toast("Erro ao iniciar: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        Diag.log(this, "gravação: projeção OK, ativo");
        refresh();
        toast("Gravação pronta. Toque no botão vermelho.");
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private Intent getProjectionData(Intent i) {
        if (Build.VERSION.SDK_INT >= 33) return i.getParcelableExtra("data", Intent.class);
        return i.getParcelableExtra("data");
    }

    private PendingIntent svc(int req, String action) {
        return PendingIntent.getService(this, req,
                new Intent(this, RecordService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Gravação", NotificationManager.IMPORTANCE_LOW));
        PendingIntent openPi = PendingIntent.getActivity(this, 13,
                new Intent(this, RecordActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle(recording ? "Gravando a tela…" : "Gravação de tela pronta")
                .setContentText(recording ? "Toque em Parar para salvar o vídeo"
                        : "Toque no botão vermelho ou em Gravar")
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_camera),
                        recording ? "Parar" : "Gravar", svc(11, ACTION_TOGGLE)).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_crop),
                        "Definir área", svc(14, ACTION_REDEFINE)).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                        "Encerrar", svc(12, ACTION_STOP)).build())
                .build();
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (Build.VERSION.SDK_INT >= 30 && audioMode != 0) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            startForeground(NOTIF_ID, n, type);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotification() {
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF_ID, buildNotification());
        } catch (Exception ignored) { }
    }

    private int[] displaySize() {
        DisplayMetrics dm = new DisplayMetrics();
        DisplayManager dmgr = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        dmgr.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels, dm.densityDpi};
    }

    private void setup(int code, Intent data) {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(code, data);
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                main.post(() -> stopSelf());
            }
        }, main);

        int[] s = displaySize();
        w = s[0];
        h = s[1];
        dpi = s[2];
        dummy = ImageReader.newInstance(64, 64, PixelFormat.RGBA_8888, 2);
        // No Android 14+ só se pode criar UM display virtual por permissão:
        // ele fica vivo e a superfície é trocada a cada gravação.
        vd = projection.createVirtualDisplay("record", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, dummy.getSurface(), null, null);
    }

    // ---------------------------------------------------------------- botão

    void refresh() {
        main.post(() -> {
            if (wm == null) return;
            if (btn == null) addButton();
        });
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private void addButton() {
        try {
            btn = new FloatButtonView(this, true);
            btn.setRecording(recording);
            int size = (int) dp(52);
            btnLp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            btnLp.gravity = Gravity.TOP | Gravity.START;
            btnLp.x = (int) dp(8);
            btnLp.y = (int) dp(300);
            btn.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY;
                int startX, startY;
                boolean moved;
                final Runnable longPress = () -> {
                    if (!moved) {
                        moved = true;
                        redefineArea();
                    }
                };

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = e.getRawX();
                            downY = e.getRawY();
                            startX = btnLp.x;
                            startY = btnLp.y;
                            moved = false;
                            main.postDelayed(longPress, 1000);
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float mx = e.getRawX() - downX, my = e.getRawY() - downY;
                            if (!moved && Math.hypot(mx, my) > dp(8)) {
                                moved = true;
                                main.removeCallbacks(longPress);
                            }
                            if (moved) {
                                if (target == null) {
                                    int[] s = displaySize();
                                    target = new RemoveTarget(RecordService.this, wm, s[0], s[1]);
                                }
                                if (!target.isShown()) {
                                    target.show();
                                    updateMasks();
                                }
                                btnLp.x = (int) (startX + mx);
                                btnLp.y = (int) (startY + my);
                                try { wm.updateViewLayout(btn, btnLp); } catch (Exception ignored) { }
                                btn.setAlpha(target.update(e.getRawX(), e.getRawY()) ? 0.5f : 1f);
                                updateMasks();
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            main.removeCallbacks(longPress);
                            if (target != null && target.isShown()) {
                                boolean remove = target.isHot();
                                target.hide();
                                btn.setAlpha(1f);
                                updateMasks();
                                if (remove) {
                                    Diag.log(RecordService.this, "gravação: encerrada ao arrastar o botão para Remover");
                                    stopSelf();
                                    return true;
                                }
                            }
                            if (!moved) requestToggle();
                            return true;
                        case MotionEvent.ACTION_CANCEL:
                            main.removeCallbacks(longPress);
                            if (target != null) target.hide();
                            btn.setAlpha(1f);
                            updateMasks();
                            return true;
                        default:
                            return true;
                    }
                }
            });
            wm.addView(btn, btnLp);
            btn.post(() -> {
                if (btn == null) return;
                int[] loc = new int[2];
                btn.getLocationOnScreen(loc);
                offX = loc[0] - btnLp.x;
                offY = loc[1] - btnLp.y;
                updateMasks();
            });
            Diag.log(this, "gravação: botão flutuante adicionado");
        } catch (Exception e) {
            Diag.log(this, "ERRO gravação botão flutuante: " + Diag.stack(e));
            btn = null;
            toast("Não foi possível mostrar o botão flutuante (permissão de sobreposição?)");
        }
    }

    /** Informa ao gravador onde estão o botão (e o alvo Remover) para não aparecerem no vídeo. */
    private void updateMasks() {
        GlCropper g = gl;
        if (g == null) return;
        float pad = dp(6);
        java.util.ArrayList<float[]> l = new java.util.ArrayList<>();
        if (btn != null && btnLp != null) {
            float x = btnLp.x + offX, y = btnLp.y + offY;
            l.add(new float[]{x - pad, y - pad, x + btnLp.width + pad, y + btnLp.height + pad});
        }
        if (target != null && target.isShown()) {
            float[] r = target.rect();
            l.add(new float[]{r[0] + offX - pad, r[1] + offY - pad, r[2] + offX + pad, r[3] + offY + pad});
        }
        float[] m = new float[l.size() * 4];
        for (int i = 0; i < l.size(); i++) System.arraycopy(l.get(i), 0, m, i * 4, 4);
        g.setMasks(m);
    }

    // ------------------------------------------------------------ fluxo

    void requestToggle() {
        main.post(this::toggle);
    }

    void redefineArea() {
        main.post(() -> {
            if (recording) {
                toast("Pare a gravação antes de mudar a área");
                return;
            }
            if (selecting) return;
            showSelector();
        });
    }

    private String areaKey(int cw, int ch) {
        return cw > ch ? "rl" : "rp";
    }

    private void toggle() {
        if (vd == null || selecting) return;
        long now = System.currentTimeMillis();
        if (now - lastToggle < 700) return; // evita toque duplo
        lastToggle = now;

        if (recording) {
            stopRecording();
            return;
        }
        int[] s = displaySize();
        w = s[0];
        h = s[1];
        dpi = s[2];
        if (Prefs.recAreaMode(this)) {
            float[] a = Prefs.getArea(this, areaKey(w, h));
            if (a == null) {
                showSelector(); // primeira vez: define a área
                return;
            }
            beginRecording(a);
        } else {
            beginRecording(null);
        }
    }

    private static int even(float v) {
        int i = (int) v;
        i &= ~1;
        return Math.max(16, i);
    }

    private void beginRecording(float[] crop) {
        File dir = null;
        try {
            float[] cr = crop != null ? crop : new float[]{0f, 0f, 1f, 1f};
            int cw = Math.max(16, Math.round((cr[2] - cr[0]) * w));
            int ch = Math.max(16, Math.round((cr[3] - cr[1]) * h));
            float sc = Math.min(1f, 1920f / Math.max(cw, ch));
            int ow = even(cw * sc);
            int oh = even(ch * sc);

            dir = new File(Environment.getExternalStorageDirectory(), "ScreenRecord/Record");
            if (!(dir.exists() || dir.mkdirs()) || !dir.canWrite()) {
                File alt = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
                if (alt == null) throw new Exception("sem pasta para gravar");
                alt.mkdirs();
                dir = alt;
                toast("Sem acesso a todos os arquivos: gravando na pasta do app");
            }
            String name = "Record_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
            outFile = new File(dir, name);

            ScreenRecorder rec = new ScreenRecorder(projection, outFile, ow, oh, audioMode,
                    Prefs.recVolInt(this) / 100f, Prefs.recVolMic(this) / 100f);
            recorder = rec;
            Surface rs = rec.prepare();
            rec.start();

            // Sempre passa pelo OpenGL: assim o botão flutuante é "apagado" do vídeo.
            Surface in = null;
            try {
                gl = new GlCropper(rs, ow, oh, w, h, cr);
                in = gl.start();
            } catch (Exception ge) {
                Diag.log(this, "gravação: OpenGL falhou (" + ge + ")");
                if (gl != null) {
                    gl.release();
                    gl = null;
                }
                if (crop != null) throw ge;
            }
            if (in != null) {
                vd.resize(w, h, dpi);
                vd.setSurface(in);
                updateMasks();
            } else {
                vd.resize(ow, oh, dpi);
                vd.setSurface(rs);
            }
            recording = true;
            if (btn != null) btn.setRecording(true);
            updateNotification();
            Diag.log(this, "gravação: iniciada " + ow + "x" + oh + (audioMode == 1 ? " áudio interno" : audioMode == 2 ? " microfone" : audioMode == 3 ? " áudio interno + microfone" : " sem áudio")
                    + (crop != null ? " (área)" : " (tela inteira)"));
            toast("Gravando…");
        } catch (Exception e) {
            Diag.log(this, "ERRO ao iniciar gravação: " + Diag.stack(e));
            toast("Erro ao iniciar a gravação: " + e.getMessage());
            cleanupRecorder(true);
        }
    }

    private void cleanupRecorder(boolean deleteFile) {
        try {
            if (vd != null && dummy != null) vd.setSurface(dummy.getSurface());
        } catch (Exception ignored) { }
        if (gl != null) {
            gl.release();
            gl = null;
        }
        if (recorder != null) {
            try { recorder.abort(); } catch (Exception ignored) { }
            recorder = null;
        }
        recording = false;
        if (btn != null) btn.setRecording(false);
        updateNotification();
        if (deleteFile && outFile != null) {
            //noinspection ResultOfMethodCallIgnored
            outFile.delete();
        }
    }

    private void stopRecording() {
        if (!recording) return;
        File f = outFile;
        boolean ok = true;
        try {
            if (vd != null && dummy != null) vd.setSurface(dummy.getSurface());
        } catch (Exception ignored) { }
        if (gl != null) {
            gl.release();
            gl = null;
        }
        try {
            ok = recorder.stop();
            if (recorder.lastError != null) Diag.log(this, "gravação: aviso " + recorder.lastError);
        } catch (Exception e) {
            ok = false;
            Diag.log(this, "gravação: erro ao finalizar (" + e + ")");
        }
        recorder = null;
        recording = false;
        if (btn != null) btn.setRecording(false);
        updateNotification();
        if (ok && f != null) {
            MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, new String[]{"video/mp4"}, null);
            Diag.log(this, "gravação: salva " + f.getAbsolutePath());
            toast("Vídeo salvo em " + f.getParentFile().getName() + "/" + f.getName());
        } else {
            if (f != null) f.delete();
            toast("Gravação curta demais, não foi salva");
        }
    }

    // --------------------------------------------------- seleção de área

    private void showSelector() {
        try {
            int[] s = displaySize();
            w = s[0];
            h = s[1];
            dpi = s[2];
            float[] init = Prefs.getArea(this, areaKey(w, h));
            SelectionView v = new SelectionView(this, null, init, this::finishSelection);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    w, h,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            sel = v;
            selecting = true;
            wm.addView(v, lp);
        } catch (Exception e) {
            sel = null;
            selecting = false;
            Diag.log(this, "ERRO seleção de área: " + Diag.stack(e));
            toast("Não foi possível abrir a seleção de área (permissão de sobreposição?)");
        }
    }

    private void finishSelection(Rect r) {
        int vw = w, vh = h;
        if (sel != null) {
            if (sel.getWidth() > 0) vw = sel.getWidth();
            if (sel.getHeight() > 0) vh = sel.getHeight();
            try { wm.removeView(sel); } catch (Exception ignored) { }
            sel = null;
        }
        selecting = false;
        if (r != null) {
            float[] a = new float[]{r.left / (float) vw, r.top / (float) vh,
                    r.right / (float) vw, r.bottom / (float) vh};
            Prefs.setArea(this, areaKey(vw, vh), a);
            Diag.log(this, "gravação: área definida");
            toast("Área definida. Toque no botão para gravar.");
        }
    }

    private void toast(String s) {
        main.post(() -> Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (recording) stopRecording();
        if (target != null) {
            target.hide();
            target = null;
        }
        if (wm != null) {
            if (btn != null) {
                try { wm.removeView(btn); } catch (Exception ignored) { }
                btn = null;
            }
            if (sel != null) {
                try { wm.removeView(sel); } catch (Exception ignored) { }
                sel = null;
            }
        }
        MediaProjection p = projection;
        projection = null;
        if (vd != null) {
            vd.release();
            vd = null;
        }
        if (p != null) {
            try { p.stop(); } catch (Exception ignored) { }
        }
        if (dummy != null) {
            dummy.close();
            dummy = null;
        }
        super.onDestroy();
    }
}
