package br.screenshot.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** Alvo "Remover" que aparece ao arrastar o botão flutuante (soltar nele encerra o serviço). */
class RemoveTarget {

    private final WindowManager wm;
    private final int sw, sh;
    private final float d;
    private final int size;
    private View view;
    private WindowManager.LayoutParams lp;
    private boolean hot;
    private final int type;

    RemoveTarget(Context c, WindowManager wm, int screenW, int screenH) {
        this.wm = wm;
        this.type = Overlay.type(c);
        this.sw = screenW;
        this.sh = screenH;
        this.d = c.getResources().getDisplayMetrics().density;
        this.size = (int) (96 * d);
        final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        fg.setColor(0xFFFFFFFF);
        fg.setStrokeWidth(4 * d);
        fg.setStrokeCap(Paint.Cap.ROUND);
        final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
        tx.setColor(0xFFFFFFFF);
        tx.setTextSize(13 * d);
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setFakeBoldText(true);
        view = new View(c) {
            @Override
            protected void onDraw(Canvas cv) {
                float cx = getWidth() / 2f, cy = getHeight() / 2f - 6 * d;
                float r = (hot ? 38 : 30) * d;
                bg.setColor(hot ? 0xFFD32F2F : 0xCC424242);
                cv.drawCircle(cx, cy, r, bg);
                float k = r * 0.4f;
                cv.drawLine(cx - k, cy - k, cx + k, cy + k, fg);
                cv.drawLine(cx - k, cy + k, cx + k, cy - k, fg);
                cv.drawText("Remover", cx, getHeight() - 4 * d, tx);
            }
        };
    }

    void show() {
        if (lp != null) return;
        try {
            lp = new WindowManager.LayoutParams(size, size,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = (sw - size) / 2;
            lp.y = sh - size - (int) (40 * d);
            wm.addView(view, lp);
        } catch (Exception e) {
            lp = null;
        }
    }

    /** Informa a posição do dedo (tela); devolve true se está sobre o alvo. */
    boolean update(float rawX, float rawY) {
        if (lp == null) return false;
        float cx = lp.x + size / 2f, cy = lp.y + size / 2f;
        boolean h = Math.hypot(rawX - cx, rawY - cy) < size * 0.75f;
        if (h != hot) {
            hot = h;
            view.invalidate();
        }
        return hot;
    }

    boolean isHot() { return hot && lp != null; }

    boolean isShown() { return lp != null; }

    /** Retângulo do alvo na tela: esq, topo, dir, base. */
    float[] rect() {
        if (lp == null) return null;
        return new float[]{lp.x, lp.y, lp.x + size, lp.y + size};
    }

    void hide() {
        if (lp == null) return;
        try { wm.removeView(view); } catch (Exception ignored) { }
        lp = null;
        hot = false;
    }
}
