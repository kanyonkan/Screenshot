package br.screenshot.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.WindowManager;
import java.io.File;
import java.io.FileOutputStream;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class ScreenshotActivity extends Activity {

    private static final int REQ_PROJECTION = 100;
    private static final int REQ_STORAGE = 101;
    private static final int REQ_NOTIF = 102;

    private TextView status;
    private TextView diag;
    private Button btnStart;

    private void testOverlay() {
        try {
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            final FloatButtonView tv = new FloatButtonView(this);
            int size = dp(52);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = dp(8);
            lp.y = dp(200);
            tv.setOnClickListener(x -> Toast.makeText(this, "Toque no botão funcionou ✔", Toast.LENGTH_SHORT).show());
            wm.addView(tv, lp);
            Diag.log(this, "TESTE botão flutuante: exibido OK");
            Toast.makeText(this, "Botão de teste no canto esquerdo por 6 s. Toque nele.", Toast.LENGTH_LONG).show();
            tv.postDelayed(() -> {
                try { wm.removeView(tv); } catch (Exception ignored) { }
            }, 6000);
        } catch (Exception e) {
            Diag.log(this, "TESTE botão flutuante: ERRO " + Diag.stack(e));
        }
        showLog();
    }

    private void testWrite() {
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "ScreenRecord/Screenshot");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("não consegui criar " + dir);
            File f = new File(dir, "teste.txt");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write("ok".getBytes());
            }
            f.delete();
            Diag.log(this, "TESTE gravação: OK em " + dir);
        } catch (Exception e) {
            Diag.log(this, "TESTE gravação: ERRO " + e);
        }
        showLog();
    }

    private void testCapture() {
        CaptureService s = CaptureService.instance;
        if (s == null) {
            Diag.log(this, "TESTE captura: serviço parado (toque em Iniciar)");
            showLog();
            return;
        }
        Diag.log(this, "TESTE captura: disparada");
        moveTaskToBack(true);
        btnStart.postDelayed(s::requestCapture, 700);
    }

    private void showLog() {
        if (diag == null) return;
        diag.setText("Versão 2.8 | Serviço: " + (CaptureService.instance != null ? "ativo" : "parado")
                + "\n\n" + Diag.get(this));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private Button addButton(LinearLayout root, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("Screenshot");
        title.setTextSize(24);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);

        addButton(root, "1. (Opcional) Permitir botão flutuante (sobreposição)", v -> {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        });

        addButton(root, "2. Permitir acesso aos arquivos", v -> {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } else {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            }
        });

        addButton(root, "3. Ativar volume+ (Acessibilidade)", v -> {
            Toast.makeText(this, "Procure por \"ScreenRecord\" e ative", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });

        addButton(root, "4. Manter ativo em segundo plano (bateria)", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });

        TextView modeLabel = new TextView(this);
        modeLabel.setText("Modo de captura");
        modeLabel.setTextSize(16);
        modeLabel.setPadding(0, dp(16), 0, 0);
        root.addView(modeLabel);

        RadioGroup rg = new RadioGroup(this);
        RadioButton rbFull = new RadioButton(this);
        rbFull.setText("Tela inteira");
        rbFull.setId(View.generateViewId());
        RadioButton rbArea = new RadioButton(this);
        rbArea.setText("Área da tela (arrastar o dedo)");
        rbArea.setId(View.generateViewId());
        rg.addView(rbFull);
        rg.addView(rbArea);
        rg.check(Prefs.areaMode(this) ? rbArea.getId() : rbFull.getId());
        rg.setOnCheckedChangeListener((g, id) -> Prefs.setAreaMode(this, id == rbArea.getId()));
        root.addView(rg);

        addButton(root, "Definir / ajustar área agora", v -> {
            CaptureService s = CaptureService.instance;
            if (s == null) {
                Toast.makeText(this, "Toque em Iniciar primeiro", Toast.LENGTH_LONG).show();
                return;
            }
            moveTaskToBack(true);
            v.postDelayed(s::redefineArea, 700);
        });

        CheckBox cbFloat = new CheckBox(this);
        cbFloat.setText("Mostrar botão flutuante");
        cbFloat.setChecked(Prefs.floatBtn(this));
        cbFloat.setOnCheckedChangeListener((b, on) -> {
            Prefs.setFloatBtn(this, on);
            CaptureService s = CaptureService.instance;
            if (s != null) s.refresh();
        });
        root.addView(cbFloat);

        CheckBox cbVol = new CheckBox(this);
        cbVol.setText("Capturar com o botão de volume+");
        cbVol.setChecked(Prefs.volKey(this));
        cbVol.setOnCheckedChangeListener((b, on) -> Prefs.setVolKey(this, on));
        root.addView(cbVol);

        btnStart = addButton(root, "Iniciar", v -> toggle());

        TextView info = new TextView(this);
        info.setText("As imagens são salvas em ScreenRecord/Screenshot, no armazenamento principal.\n\n"
                + "COMO USAR SÓ COM O VOLUME+ (sem botão flutuante e sem sobreposição):\n"
                + "1) Faça os passos 2 e 3 (arquivos e Acessibilidade).\n"
                + "2) Desmarque \"Mostrar botão flutuante\" e deixe \"Capturar com o botão de volume+\" marcado.\n"
                + "3) Toque em Iniciar. O Android pede permissão para gravar a tela: escolha \"Tela inteira\" "
                + "(Android 14 ou superior). Nada é capturado ainda.\n"
                + "4) Para capturar só uma área: escolha \"Área da tela\" e toque em \"Definir / ajustar área agora\" "
                + "(ou, na primeira vez, aperte volume+): arraste o dedo, ajuste pelos cantos e bordas e toque em OK. "
                + "A área fica salva.\n"
                + "5) Cada vez que apertar volume+, um screenshot é salvo. Com o serviço ativo, o volume+ deixa de aumentar o volume.\n\n"
                + "Se preferir o botão flutuante azul: cada toque nele captura. Ele some da imagem salva. "
                + "Arraste-o até \"Remover\" para encerrar tudo. Toque longo nele, \"Definir área\" na notificação "
                + "ou o botão \"Definir / ajustar área agora\" mudam a área.\n\n"
                + "Na tela de marcação há três botões: Cancelar (vermelho), Limpar área (amarelo, apaga a área salva e deixa marcar outra) e OK (verde).\n\n"
                + "A marcação da área funciona com a sobreposição permitida (passo 1) ou, sem ela, com a Acessibilidade ativa (passo 3).");
        info.setTextSize(13);
        info.setPadding(0, dp(16), 0, 0);
        root.addView(info);

        TextView diagTitle = new TextView(this);
        diagTitle.setText("Diagnóstico");
        diagTitle.setTextSize(18);
        diagTitle.setPadding(0, dp(24), 0, dp(8));
        root.addView(diagTitle);
        addButton(root, "Testar botão flutuante (6 s)", v -> testOverlay());
        addButton(root, "Testar gravação na pasta Screenshot", v -> testWrite());
        addButton(root, "Testar captura agora", v -> testCapture());
        addButton(root, "Atualizar relatório", v -> showLog());
        addButton(root, "Limpar relatório", v -> {
            Diag.clear(this);
            showLog();
        });
        diag = new TextView(this);
        diag.setTextSize(11);
        diag.setTextIsSelectable(true);
        root.addView(diag);

        setContentView(sv);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private boolean hasFiles() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAccessibility() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName()) && s.contains("ShotAccessibility");
    }

    private void toggle() {
        if (CaptureService.instance != null) {
            stopService(new Intent(this, CaptureService.class));
            btnStart.postDelayed(this::updateStatus, 400);
            return;
        }
        if (!hasFiles()) {
            Toast.makeText(this, "Falta o passo 2 (arquivos)", Toast.LENGTH_LONG).show();
            return;
        }
        stopService(new Intent(this, RecordService.class));
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PROJECTION) {
            if (res == RESULT_OK && data != null) {
                Intent i = new Intent(this, CaptureService.class);
                i.putExtra("code", res);
                i.putExtra("data", data);
                startForegroundService(i);
                btnStart.postDelayed(this::updateStatus, 700);
                moveTaskToBack(true);
            } else {
                Toast.makeText(this, "Permissão de gravação de tela negada", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
        poll.removeCallbacks(pollTask);
        poll.postDelayed(pollTask, 1000);
    }

    @Override
    protected void onPause() {
        poll.removeCallbacks(pollTask);
        super.onPause();
    }

    // mantém "Iniciar/Parar" sempre igual ao estado real (ex.: serviço encerrado pelo botão flutuante)
    private final android.os.Handler poll = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            poll.postDelayed(this, 1000);
        }
    };

    private void updateStatus() {
        boolean active = CaptureService.instance != null;
        status.setText(
                mark(Settings.canDrawOverlays(this)) + " Sobreposição (opcional: botão flutuante)\n"
                        + mark(hasFiles()) + " Acesso aos arquivos\n"
                        + mark(hasAccessibility()) + " Volume+ (Acessibilidade)\n"
                        + mark(active) + " Captura ativa");
        btnStart.setText(active ? "Parar" : "Iniciar");
        if (RecordService.instance != null) {
            status.append("\n⚠ Está ativo o botão vermelho (Record). Arraste-o até \"Remover\" para encerrar.");
        }
        showLog();
    }

    private String mark(boolean ok) {
        return ok ? "✔" : "✘";
    }
}
