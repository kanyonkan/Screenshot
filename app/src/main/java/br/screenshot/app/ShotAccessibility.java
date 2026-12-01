package br.screenshot.app;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Serviço usado apenas para detectar o botão físico de volume+. */
public class ShotAccessibility extends AccessibilityService {

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    @Override
    protected boolean onKeyEvent(KeyEvent ev) {
        if (ev.getKeyCode() != KeyEvent.KEYCODE_VOLUME_UP) return false;
        CaptureService s = CaptureService.instance;
        // Só intercepta quando a captura está ativa e a opção está ligada;
        // fora disso o volume+ funciona normalmente.
        if (s == null || !Prefs.volKey(this)) return false;
        if (ev.getAction() == KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0) {
            s.requestCapture();
        }
        return true;
    }
}
