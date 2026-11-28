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

public class MainActivity extends Activity {

    private static final int REQ_PROJECTION = 100;
    private static final int REQ_STORAGE = 101;
    private static final int REQ_NOTIF = 102;

    private TextView status;
    private Button btnStart;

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

        addButton(root, "1. Permitir botão flutuante (sobreposição)", v -> {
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
            Toast.makeText(this, "Procure por \"Screenshot\" e ative", Toast.LENGTH_LONG).show();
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
        info.setText("As imagens são salvas na pasta \"Screenshot\" do armazenamento principal.\n\n"
                + "Ao iniciar, o Android pede permissão para gravar a tela: escolha \"Tela inteira\" "
                + "(Android 14 ou superior) e toque em Iniciar agora.\n\n"
                + "No modo área, o primeiro toque abre a marcação: arraste o dedo, ajuste pelos cantos e bordas "
                + "e toque em OK. Depois disso, cada toque captura sempre essa área. Para mudar: toque longo no "
                + "botão flutuante, \"Definir área\" na notificação ou o botão \"Definir / ajustar área agora\".\n\n"
                + "Com a captura ativa e o volume+ habilitado, esse botão deixa de aumentar o volume.");
        info.setTextSize(13);
        info.setPadding(0, dp(16), 0, 0);
        root.addView(info);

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
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Falta o passo 1 (sobreposição)", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hasFiles()) {
            Toast.makeText(this, "Falta o passo 2 (arquivos)", Toast.LENGTH_LONG).show();
            return;
        }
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
    }

    private void updateStatus() {
        boolean active = CaptureService.instance != null;
        status.setText(
                mark(Settings.canDrawOverlays(this)) + " Sobreposição (botão flutuante)\n"
                        + mark(hasFiles()) + " Acesso aos arquivos\n"
                        + mark(hasAccessibility()) + " Volume+ (Acessibilidade)\n"
                        + mark(active) + " Captura ativa");
        btnStart.setText(active ? "Parar" : "Iniciar");
    }

    private String mark(boolean ok) {
        return ok ? "✔" : "✘";
    }
}
