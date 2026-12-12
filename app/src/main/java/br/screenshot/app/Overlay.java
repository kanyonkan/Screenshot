package br.screenshot.app;

import android.content.Context;
import android.provider.Settings;
import android.view.WindowManager;

/**
 * Escolhe como desenhar janelas por cima de outros apps:
 * - com a permissão de sobreposição: janela normal de sobreposição;
 * - sem ela, mas com o serviço de Acessibilidade ativo: janela de acessibilidade
 *   (não precisa da permissão de sobreposição);
 * - nenhuma das duas: não há como desenhar (o app continua funcionando só com volume+ / notificação).
 */
final class Overlay {
    private Overlay() {}

    static boolean hasPermission(Context c) {
        return Settings.canDrawOverlays(c);
    }

    static WindowManager wm(Context c) {
        if (hasPermission(c)) return (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        ShotAccessibility a = ShotAccessibility.instance;
        return a == null ? null : (WindowManager) a.getSystemService(Context.WINDOW_SERVICE);
    }

    static int type(Context c) {
        return hasPermission(c) ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
    }
}
