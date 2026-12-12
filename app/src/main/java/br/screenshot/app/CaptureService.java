package br.screenshot.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaScannerConnection;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class CaptureService extends Service {

    static final String ACTION_CAPTURE = "br.screenshot.app.CAPTURE";
    static final String ACTION_STOP = "br.screenshot.app.STOP";
    static final String ACTION_REDEFINE = "br.screenshot.app.REDEFINE";
    private static final String CHANNEL = "screenshot";
    private static final int NOTIF_ID = 1;

    static volatile CaptureService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();

    private HandlerThread ht;
    private Handler bg;
    private WindowManager wm;
    private MediaProjection projection;
    private VirtualDisplay vd;
    private volatile ImageReader reader;
    private Image latest; // último quadro recebido (protegido por lock)
    private int w, h, dpi;

    private FloatButtonView btn;
    private WindowManager.LayoutParams btnLp;
    private SelectionView sel;
    private boolean busy;
    private RemoveTarget target;
    private volatile int frameSeq;

    private final ImageReader.OnImageAvailableListener listener = r -> {
        Image img = null;
        try {
            img = r.acquireLatestImage();
        } catch (Exception ignored) { }
        if (img == null) return;
        if (r != reader) {
            img.close();
            return;
        }
        synchronized (lock) {
            if (latest != null) latest.close();
            latest = img;
            frameSeq++;
        }
    };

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
            if (ACTION_CAPTURE.equals(a)) {
                requestCapture();
                return START_NOT_STICKY;
            }
            if (ACTION_REDEFINE.equals(a)) {
                redefineArea();
                return START_NOT_STICKY;
            }
        }
        if (projection != null) return START_NOT_STICKY;

        Diag.log(this, "serviço: iniciando");
        try {
            startForegroundCompat();
            Diag.log(this, "serviço: notificação/foreground OK");
        } catch (Exception e) {
            Diag.log(this, "ERRO no foreground: " + Diag.stack(e));
            toast("Erro ao iniciar o serviço (veja o relatório no app)");
            stopSelf();
            return START_NOT_STICKY;
        }

        int code = intent == null ? 0 : intent.getIntExtra("code", 0);
        Intent data = intent == null ? null : getProjectionData(intent);
        if (data == null) {
            Diag.log(this, "ERRO: permissão de gravação sem dados");
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            setup(code, data);
        } catch (Exception e) {
            Diag.log(this, "ERRO na projeção: " + Diag.stack(e));
            toast("Erro ao iniciar captura: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        Diag.log(this, "serviço: projeção OK, ativo");
        refresh();
        toast(Prefs.volKey(this) ? "Captura ativa. Use o volume+ para capturar." : "Captura ativa");
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private Intent getProjectionData(Intent i) {
        if (Build.VERSION.SDK_INT >= 33) return i.getParcelableExtra("data", Intent.class);
        return i.getParcelableExtra("data");
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Screenshot", NotificationManager.IMPORTANCE_LOW));

        PendingIntent capPi = PendingIntent.getService(this, 1,
                new Intent(this, CaptureService.class).setAction(ACTION_CAPTURE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getService(this, 2,
                new Intent(this, CaptureService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent redefPi = PendingIntent.getService(this, 4,
                new Intent(this, CaptureService.class).setAction(ACTION_REDEFINE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent openPi =PendingIntent.getActivity(this, 3,
                new Intent(this, ScreenshotActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("Screenshot ativo")
                .setContentText("Use o volume+, o botão flutuante ou Capturar")
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_crop), "Definir área", redefPi).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_camera), "Capturar", capPi).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Parar", stopPi).build())
                .build();

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private int[] displaySize() {
        DisplayMetrics dm = new DisplayMetrics();
        DisplayManager dmgr = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        dmgr.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels, dm.densityDpi};
    }

    private void setup(int code, Intent data) {
        wm = Overlay.wm(this);
        Prefs.migrate(this);
        ht = new HandlerThread("shot-bg");
        ht.start();
        bg = new Handler(ht.getLooper());

        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(code, data);
        // Obrigatório no Android 14+: registrar callback antes de criar o display virtual.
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
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(listener, bg);
        vd = projection.createVirtualDisplay("screenshot", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, null);
    }

    /** Recria o leitor se o tamanho da tela mudou (rotação). */
    private void rebuild() {
        if (vd == null) return;
        int[] s = displaySize();
        if (s[0] == w && s[1] == h) return;
        try {
            ImageReader old = reader;
            ImageReader nr = ImageReader.newInstance(s[0], s[1], PixelFormat.RGBA_8888, 3);
            nr.setOnImageAvailableListener(listener, bg);
            reader = nr;
            synchronized (lock) {
                if (latest != null) {
                    latest.close();
                    latest = null;
                }
            }
            vd.resize(s[0], s[1], s[2]);
            vd.setSurface(nr.getSurface());
            old.close();
            w = s[0];
            h = s[1];
            dpi = s[2];
        } catch (Exception e) {
            toast("Erro ao ajustar rotação: " + e.getMessage());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        main.postDelayed(this::rebuild, 400);
    }

    /** Mostra ou esconde o botão flutuante conforme a configuração. */
    void refresh() {
        main.post(() -> {
            if (Prefs.floatBtn(this)) {
                if (btn == null && ensureWm()) addButton();
            } else if (btn != null) {
                try { wm.removeView(btn); } catch (Exception ignored) { }
                btn = null;
            }
        });
    }

    /** Janela por cima dos apps: sobreposição ou, sem ela, Acessibilidade. */
    private boolean ensureWm() {
        WindowManager w0 = Overlay.wm(this);
        if (w0 != null) wm = w0;
        return w0 != null;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private void addButton() {
        try {
            btn = new FloatButtonView(this);
            int size = (int) dp(52);
            btnLp = new WindowManager.LayoutParams(size, size,
                    Overlay.type(this),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            btnLp.gravity = Gravity.TOP | Gravity.START;
            btnLp.x = (int) dp(8);
            btnLp.y = (int) dp(200);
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
                                    target = new RemoveTarget(CaptureService.this, wm, s[0], s[1]);
                                }
                                target.show();
                                btnLp.x = (int) (startX + mx);
                                btnLp.y = (int) (startY + my);
                                try { wm.updateViewLayout(btn, btnLp); } catch (Exception ignored) { }
                                btn.setAlpha(target.update(e.getRawX(), e.getRawY()) ? 0.5f : 1f);
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            main.removeCallbacks(longPress);
                            if (target != null && target.isShown()) {
                                boolean remove = target.isHot();
                                target.hide();
                                btn.setAlpha(1f);
                                if (remove) {
                                    Diag.log(CaptureService.this, "serviço: encerrado ao arrastar o botão para Remover");
                                    stopSelf();
                                    return true;
                                }
                            }
                            if (!moved) requestCapture();
                            return true;
                        case MotionEvent.ACTION_CANCEL:
                            main.removeCallbacks(longPress);
                            if (target != null) target.hide();
                            btn.setAlpha(1f);
                            return true;
                        default:
                            return true;
                    }
                }
            });
            wm.addView(btn, btnLp);
            Diag.log(this, "botão flutuante: adicionado");
        } catch (Exception e) {
            Diag.log(this, "ERRO botão flutuante: " + Diag.stack(e));
            btn = null;
        }
    }

    private boolean forceSelect;

    void requestCapture() {
        main.post(() -> capture(false));
    }

    /** Pede nova seleção de área (toque longo no botão flutuante). */
    void redefineArea() {
        main.post(() -> capture(true));
    }

    private long busyAt;

    private void capture(boolean force) {
        if (vd == null) return;
        if (busy) {
            // trava de segurança: se ficou "ocupado" sem seletor aberto, libera
            if (sel == null && System.currentTimeMillis() - busyAt > 4000) busy = false;
            else return;
        }
        busy = true;
        busyAt = System.currentTimeMillis();
        forceSelect = force;
        final FloatButtonView b = btn;
        final int seq0 = frameSeq;
        final long t0 = android.os.SystemClock.uptimeMillis();
        if (b != null) b.setVisibility(View.INVISIBLE); // não aparecer na imagem
        final Runnable[] self = new Runnable[1];
        self[0] = () -> {
          // espera chegar um quadro novo, já sem o botão (no máximo ~1 s)
          if (b != null && frameSeq == seq0 && android.os.SystemClock.uptimeMillis() - t0 < 1000) {
              main.postDelayed(self[0], 40);
              return;
          }
          try {
            Bitmap bmp = grab();
            if (b != null && b == btn) b.setVisibility(View.VISIBLE);
            if (bmp == null) {
                toast("Falha ao capturar a tela. Tente de novo.");
                busy = false;
                return;
            }
            if (forceSelect) {
                showSelector(bmp);
            } else if (Prefs.areaMode(this)) {
                float[] a = Prefs.getArea(this, bmp.getWidth() > bmp.getHeight() ? "l" : "p");
                if (a == null) {
                    showSelector(bmp); // primeira vez: define a área arrastando
                } else {
                    cropAndSave(bmp, a);
                    busy = false;
                }
            } else {
                saveAsync(bmp);
                busy = false;
            }
          } catch (Exception e) {
            busy = false;
            if (b != null && b == btn) b.setVisibility(View.VISIBLE);
            Diag.log(this, "ERRO ao capturar: " + Diag.stack(e));
            toast("Erro ao capturar: " + e);
          }
        };
        main.postDelayed(self[0], b != null ? 250 : 30);
    }

    private Bitmap grab() {
        synchronized (lock) {
            if (latest == null) return null;
            try {
                Image.Plane p = latest.getPlanes()[0];
                ByteBuffer buf = p.getBuffer();
                int ps = p.getPixelStride();
                int rs = p.getRowStride();
                int iw = latest.getWidth();
                int ih = latest.getHeight();
                Bitmap tmp = Bitmap.createBitmap(rs / ps, ih, Bitmap.Config.ARGB_8888);
                buf.rewind();
                tmp.copyPixelsFromBuffer(buf);
                Bitmap out = Bitmap.createBitmap(tmp, 0, 0, iw, ih);
                if (out != tmp) tmp.recycle();
                return out;
            } catch (Exception e) {
                return null;
            }
        }
    }

    private void showSelector(Bitmap bmp) {
        try {
            if (!ensureWm()) {
                bmp.recycle();
                busy = false;
                toast("Para marcar a área, permita a sobreposição ou ative a Acessibilidade (volume+)");
                return;
            }
            float[] init = Prefs.getArea(this, bmp.getWidth() > bmp.getHeight() ? "l" : "p");
            SelectionView v = new SelectionView(this, bmp, init, r -> finishSelection(bmp, r));
            final String ori = bmp.getWidth() > bmp.getHeight() ? "l" : "p";
            v.setOnClear(() -> {
                Prefs.clearArea(this, ori);
                toast("Área limpa. Marque outra e toque em OK, ou Cancelar.");
            });
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    w, h,
                    Overlay.type(this),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            sel = v;
            wm.addView(v, lp);
        } catch (Exception e) {
            sel = null;
            bmp.recycle();
            busy = false;
            toast("Não foi possível abrir a seleção de área (permissão de sobreposição?)");
        }
    }

    private void finishSelection(Bitmap bmp, Rect r) {
        if (sel != null) {
            try { wm.removeView(sel); } catch (Exception ignored) { }
            sel = null;
        }
        if (r != null) {
            float bw = bmp.getWidth(), bh = bmp.getHeight();
            float[] a = new float[]{r.left / bw, r.top / bh, r.right / bw, r.bottom / bh};
            Prefs.setArea(this, bw > bh ? "l" : "p", a);
            bmp.recycle();
            toast("Área definida. Agora cada toque captura essa área.");
        } else {
            bmp.recycle();
        }
        busy = false;
        forceSelect = false;
    }

    private void cropAndSave(Bitmap bmp, float[] a) {
        try {
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            int l = Math.max(0, Math.round(a[0] * bw));
            int t = Math.max(0, Math.round(a[1] * bh));
            int rr = Math.min(bw, Math.round(a[2] * bw));
            int b = Math.min(bh, Math.round(a[3] * bh));
            Bitmap crop = Bitmap.createBitmap(bmp, l, t, rr - l, b - t);
            if (crop != bmp) bmp.recycle();
            saveAsync(crop);
        } catch (Exception e) {
            toast("Falha ao recortar a área");
        }
    }

    private void saveAsync(Bitmap bmp) {
        bg.post(() -> {
            save(bmp);
            bmp.recycle();
        });
    }

    private void save(Bitmap bmp) {
        String name = "Screenshot_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "ScreenRecord/Screenshot");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("mkdirs");
            File f = new File(dir, name);
            try (FileOutputStream os = new FileOutputStream(f)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
            }
            MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, new String[]{"image/png"}, null);
            toast("Salvo em ScreenRecord/Screenshot/" + name);
        } catch (Exception e) {
            // Sem acesso total aos arquivos: salva em Pictures/Screenshot via MediaStore
            try {
                ContentResolver cr = getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                if (Build.VERSION.SDK_INT >= 29) {
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ScreenRecord/Screenshot");
                }
                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("uri");
                try (OutputStream os = cr.openOutputStream(uri)) {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                }
                toast("Sem acesso a todos os arquivos: salvo em Pictures/ScreenRecord/Screenshot");
            } catch (Exception e2) {
                toast("Erro ao salvar: " + e2.getMessage());
            }
        }
    }

    private void toast(String s) {
        main.post(() -> Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onDestroy() {
        instance = null;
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
        synchronized (lock) {
            if (latest != null) {
                latest.close();
                latest = null;
            }
        }
        if (reader != null) {
            reader.close();
            reader = null;
        }
        if (ht != null) ht.quitSafely();
        super.onDestroy();
    }
}
