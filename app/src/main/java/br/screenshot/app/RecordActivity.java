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
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;

/** Tela do Record: gravação de tela (mp4) com áudio, tela inteira ou área. */
public class RecordActivity extends Activity {

    private static final int REQ_PROJECTION = 200;
    private static final int REQ_STORAGE = 201;
    private static final int REQ_MIC = 202;

    private TextView status;
    private TextView diag;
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
        title.setText("Record");
        title.setTextSize(24);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);

        addButton(root, "1. (Opcional) Permitir botão flutuante (sobreposição)", v ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));

        addButton(root, "2. Permitir acesso aos arquivos", v -> {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } else {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            }
        });

        addButton(root, "3. Permitir áudio (interno / microfone)", v ->
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC));

        addButton(root, "4. Manter ativo em segundo plano (bateria)", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });

        addButton(root, "5. Ativar volume+ (Acessibilidade)", v -> {
            Toast.makeText(this, "Procure por \"ScreenRecord\" e ative", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });

        TextView modeLabel = new TextView(this);
        modeLabel.setText("Área de gravação");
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
        rg.check(Prefs.recAreaMode(this) ? rbArea.getId() : rbFull.getId());
        rg.setOnCheckedChangeListener((g, id) -> Prefs.setRecAreaMode(this, id == rbArea.getId()));
        root.addView(rg);

        TextView audioLabel = new TextView(this);
        audioLabel.setText("Áudio da gravação");
        audioLabel.setTextSize(16);
        audioLabel.setPadding(0, dp(16), 0, 0);
        root.addView(audioLabel);

        RadioGroup ag = new RadioGroup(this);
        RadioButton rbNone = new RadioButton(this);
        rbNone.setText("Sem áudio");
        rbNone.setId(View.generateViewId());
        RadioButton rbInt = new RadioButton(this);
        rbInt.setText("Áudio interno (som do celular)");
        rbInt.setId(View.generateViewId());
        RadioButton rbMic = new RadioButton(this);
        rbMic.setText("Microfone");
        rbMic.setId(View.generateViewId());
        RadioButton rbBoth = new RadioButton(this);
        rbBoth.setText("Áudio interno + Microfone");
        rbBoth.setId(View.generateViewId());
        ag.addView(rbInt);
        ag.addView(rbMic);
        ag.addView(rbBoth);
        ag.addView(rbNone);
        int am = Prefs.recAudioMode(this);
        ag.check(am == 0 ? rbNone.getId() : am == 2 ? rbMic.getId() : am == 3 ? rbBoth.getId() : rbInt.getId());
        ag.setOnCheckedChangeListener((g, id) -> Prefs.setRecAudioMode(this,
                id == rbNone.getId() ? 0 : id == rbMic.getId() ? 2 : id == rbBoth.getId() ? 3 : 1));
        root.addView(ag);

        addVolume(root, "Volume do áudio interno", Prefs.recVolInt(this), v -> Prefs.setRecVolInt(this, v));
        addVolume(root, "Volume do microfone", Prefs.recVolMic(this), v -> Prefs.setRecVolMic(this, v));

        addButton(root, "Definir / ajustar área agora", v -> {
            RecordService s = RecordService.instance;
            if (s == null) {
                Toast.makeText(this, "Toque em Iniciar primeiro", Toast.LENGTH_LONG).show();
                return;
            }
            moveTaskToBack(true);
            v.postDelayed(s::redefineArea, 700);
        });

        CheckBox cbFloat = new CheckBox(this);
        cbFloat.setText("Mostrar botão flutuante");
        cbFloat.setChecked(Prefs.recFloatBtn(this));
        cbFloat.setOnCheckedChangeListener((b, on) -> {
            Prefs.setRecFloatBtn(this, on);
            RecordService s2 = RecordService.instance;
            if (s2 != null) s2.refresh();
        });
        root.addView(cbFloat);

        CheckBox cbVol = new CheckBox(this);
        cbVol.setText("Gravar / parar com o botão de volume+");
        cbVol.setChecked(Prefs.recVolKey(this));
        cbVol.setOnCheckedChangeListener((b, on) -> Prefs.setRecVolKey(this, on));
        root.addView(cbVol);

        btnStart = addButton(root, "Iniciar", v -> toggle());

        TextView info = new TextView(this);
        info.setText("Os vídeos (mp4) são salvos em ScreenRecord/Record, no armazenamento principal.\n\n"
                + "COMO USAR SÓ COM O VOLUME+ (sem botão flutuante e sem sobreposição):\n"
                + "1) Faça os passos 2 e 5 (arquivos e Acessibilidade) e, se usar áudio, o 3.\n"
                + "2) Desmarque \"Mostrar botão flutuante\" e deixe \"Gravar / parar com o botão de volume+\" marcado.\n"
                + "3) Toque em Iniciar. O Android pede permissão para gravar a tela: escolha \"Tela inteira\" "
                + "(Android 14 ou superior). Nada é gravado ainda.\n"
                + "4) Para gravar só uma área: escolha \"Área da tela\" e toque em \"Definir / ajustar área agora\" "
                + "(ou, na primeira vez, aperte volume+): arraste o dedo, ajuste pelos cantos e bordas e toque em OK. "
                + "A área fica salva.\n"
                + "5) Aperte volume+ para começar a gravar e aperte de novo para parar e salvar. "
                + "Com o serviço ativo, o volume+ deixa de aumentar o volume.\n\n"
                + "Se preferir o botão flutuante vermelho: toque nele para gravar e de novo (quadrado) para parar. "
                + "Arraste-o até \"Remover\" para encerrar tudo. Ele pode aparecer no vídeo; "
                + "para isso não acontecer, use o volume+ sem botão. Também dá para usar Gravar/Parar na notificação.\n\n"
                + "Na tela de marcação há três botões: Cancelar (vermelho), Limpar área (amarelo, apaga a área salva e deixa marcar outra) e OK (verde).\n\n"
                + "A marcação da área funciona com a sobreposição permitida (passo 1) ou, sem ela, com a Acessibilidade ativa (passo 5). "
                + "Para mudar a área depois: toque longo no botão, \"Definir área\" na notificação ou o botão acima.\n\n"
                + "Áudio interno grava o som que o celular toca (vídeos, músicas, jogos); alguns apps bloqueiam essa "
                + "captura e ligações não são gravadas. Microfone grava o som do ambiente. Interno + Microfone mistura os dois (por exemplo, o som do vídeo e a sua voz). "
                + "Ambos pedem a permissão de áudio do passo 3. Os controles de volume (0 a 200%) valem na próxima gravação.");
        info.setTextSize(13);
        info.setPadding(0, dp(16), 0, 0);
        root.addView(info);

        TextView diagTitle = new TextView(this);
        diagTitle.setText("Diagnóstico");
        diagTitle.setTextSize(18);
        diagTitle.setPadding(0, dp(24), 0, dp(8));
        root.addView(diagTitle);
        addButton(root, "Testar gravação na pasta Record", v -> testWrite());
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
    }

    private interface IntSetter {
        void set(int v);
    }

    private void addVolume(LinearLayout root, String title, int initial, IntSetter setter) {
        TextView label = new TextView(this);
        label.setTextSize(14);
        label.setPadding(0, dp(12), 0, 0);
        label.setText(title + ": " + initial + "%");
        root.addView(label);
        SeekBar sb = new SeekBar(this);
        sb.setMax(200);
        sb.setProgress(initial);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int p, boolean fromUser) {
                label.setText(title + ": " + p + "%");
                if (fromUser) setter.set(p);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) { }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                setter.set(bar.getProgress());
            }
        });
        root.addView(sb);
    }

    private boolean hasAccessibility() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName()) && s.contains("ShotAccessibility");
    }

    private boolean hasFiles() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void testWrite() {
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "ScreenRecord/Record");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("não consegui criar " + dir);
            File f = new File(dir, "teste.txt");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write("ok".getBytes());
            }
            f.delete();
            Diag.log(this, "TESTE gravação (pasta Record): OK em " + dir);
        } catch (Exception e) {
            Diag.log(this, "TESTE gravação (pasta Record): ERRO " + e);
        }
        showLog();
    }

    private void showLog() {
        if (diag == null) return;
        diag.setText("Versão 2.8 | Gravação: " + (RecordService.instance != null ? "ativa" : "parada")
                + "\n\n" + Diag.get(this));
    }

    private void toggle() {
        if (RecordService.instance != null) {
            stopService(new Intent(this, RecordService.class));
            btnStart.postDelayed(this::updateStatus, 500);
            return;
        }
        if (!hasFiles()) {
            Toast.makeText(this, "Falta o passo 2 (arquivos)", Toast.LENGTH_LONG).show();
            return;
        }
        int mode = Prefs.recAudioMode(this);
        if (mode != 0 && !hasMic()) {
            Toast.makeText(this, "Falta o passo 3 (permissão de áudio) ou escolha \"Sem áudio\"", Toast.LENGTH_LONG).show();
            return;
        }
        if ((mode == 1 || mode == 3) && Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Áudio interno exige Android 10 ou superior. Use só o microfone.", Toast.LENGTH_LONG).show();
            return;
        }
        stopService(new Intent(this, CaptureService.class));
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PROJECTION) {
            if (res == RESULT_OK && data != null) {
                Intent i = new Intent(this, RecordService.class);
                i.putExtra("code", res);
                i.putExtra("data", data);
                i.putExtra("audioMode", Prefs.recAudioMode(this));
                startForegroundService(i);
                btnStart.postDelayed(this::updateStatus, 700);
                moveTaskToBack(true);
            } else {
                Toast.makeText(this, "Permissão de gravação de tela negada", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        updateStatus();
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
        boolean active = RecordService.instance != null;
        status.setText(
                mark(Settings.canDrawOverlays(this)) + " Sobreposição (opcional: botão flutuante)\n"
                        + mark(hasFiles()) + " Acesso aos arquivos\n"
                        + mark(hasMic()) + " Permissão de áudio\n"
                        + mark(hasAccessibility()) + " Volume+ (Acessibilidade)\n"
                        + mark(active) + " Gravação ativa");
        btnStart.setText(active ? "Parar" : "Iniciar");
        if (CaptureService.instance != null) {
            status.append("\n⚠ Está ativo o botão azul (Screenshot). Arraste-o até \"Remover\" para encerrar.");
        }
        showLog();
    }

    private String mark(boolean ok) {
        return ok ? "✔" : "✘";
    }
}
