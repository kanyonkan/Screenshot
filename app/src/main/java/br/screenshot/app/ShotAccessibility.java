package br.screenshot.app;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Serviço usado para detectar o botão físico de volume+ (capturar / iniciar e parar a gravação)
 * e, se faltar a permissão de sobreposição, para desenhar a marcação de área.
 */
public class ShotAccessibility extends AccessibilityService {

    static volatile ShotAccessibility instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    @Override
    protected boolean onKeyEvent(KeyEvent ev) {
        if (ev.getKeyCode() != KeyEvent.KEYCODE_VOLUME_UP) return false;
        // Só intercepta quando um serviço está ativo e a opção está ligada;
        // fora disso o volume+ funciona normalmente.
        CaptureService cs = CaptureService.instance;
        RecordService rs = RecordService.instance;
        boolean down = ev.getAction() == KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0;
        if (cs != null && Prefs.volKey(this)) {
            if (down) cs.requestCapture();
            return true;
        }
        if (rs != null && Prefs.recVolKey(this)) {
            if (down) rs.requestToggle();
            return true;
        }
        return false;
    }
}
