package br.screenshot.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Tela congelada para marcar e ajustar a área de captura:
 * arraste em área vazia para criar, arraste dentro para mover,
 * arraste cantos/bordas para redimensionar e toque em OK para confirmar.
 */
class SelectionView extends View {

    interface Listener {
        /** r em coordenadas do bitmap; null = cancelado. */
        void onResult(Rect r);
    }

    private static final int L = 1, T = 2, R = 4, B = 8;

    private final Bitmap bmp;
    private final Listener listener;
    private final float[] initial;
    private final float d;

    private final Paint dim = new Paint();
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderIn = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint okBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cancelBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clearBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clearText = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF okBtn = new RectF();
    private final RectF cancelBtn = new RectF();
    private final RectF clearBtn = new RectF();
    private Runnable onClear;

    private RectF rect;      // área atual, em coordenadas da view
    private RectF prev;      // área antes de começar a criar outra
    private int mode;        // 0 nada, 1 criar, 2 mover, 3 redimensionar
    private int mask;
    private float lastX, lastY, startX, startY;
    private int pressed;     // 1 = OK, 2 = Cancelar, 3 = Limpar área

    SelectionView(Context c, Bitmap bmp, float[] initial, Listener l) {
        super(c);
        this.bmp = bmp;
        this.initial = initial;
        this.listener = l;
        d = c.getResources().getDisplayMetrics().density;

        dim.setColor(0xA6000000);
        border.setStyle(Paint.Style.STROKE);
        border.setColor(0xFFFFFFFF);
        border.setStrokeWidth(4 * d);
        borderIn.setStyle(Paint.Style.STROKE);
        borderIn.setColor(0xFF2196F3);
        borderIn.setStrokeWidth(2 * d);
        handleFill.setColor(0xFFFFFFFF);
        handleStroke.setStyle(Paint.Style.STROKE);
        handleStroke.setColor(0xFF2196F3);
        handleStroke.setStrokeWidth(2 * d);
        text.setColor(0xFFFFFFFF);
        text.setTextSize(14 * d);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        hint.setColor(0xFFFFFFFF);
        hint.setTextSize(14 * d);
        hint.setTextAlign(Paint.Align.CENTER);
        hint.setShadowLayer(4 * d, 0, 0, 0xFF000000);
        okBg.setColor(0xFF388E3C);
        cancelBg.setColor(0xFFD32F2F);
        clearBg.setColor(0xFFFBC02D);
        clearText.setColor(0xFF212121);
        clearText.setTextSize(14 * d);
        clearText.setTextAlign(Paint.Align.CENTER);
        clearText.setFakeBoldText(true);
    }

    /** Chamado ao tocar em "Limpar área" (apaga a área salva). */
    void setOnClear(Runnable r) {
        onClear = r;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (rect == null && initial != null) {
            rect = new RectF(initial[0] * w, initial[1] * h, initial[2] * w, initial[3] * h);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (bmp != null) c.drawBitmap(bmp, null, new RectF(0, 0, w, h), null);

        if (rect == null) {
            c.drawRect(0, 0, w, h, dim);
        } else {
            // escurece tudo, menos a área marcada (que fica com a cor original)
            c.drawRect(0, 0, w, rect.top, dim);
            c.drawRect(0, rect.bottom, w, h, dim);
            c.drawRect(0, rect.top, rect.left, rect.bottom, dim);
            c.drawRect(rect.right, rect.top, w, rect.bottom, dim);
            c.drawRect(rect, border);
            c.drawRect(rect, borderIn);
            float cx = rect.centerX(), cy = rect.centerY();
            float[] xs = {rect.left, cx, rect.right};
            float[] ys = {rect.top, cy, rect.bottom};
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    if (i == 1 && j == 1) continue;
                    c.drawCircle(xs[i], ys[j], 8 * d, handleFill);
                    c.drawCircle(xs[i], ys[j], 8 * d, handleStroke);
                }
            }
        }

        cancelBtn.set(12 * d, 48 * d, 116 * d, 96 * d);
        okBtn.set(w - 116 * d, 48 * d, w - 12 * d, 96 * d);
        clearBtn.set(w / 2f - 52 * d, 48 * d, w / 2f + 52 * d, 96 * d);
        okBg.setAlpha(rect == null ? 90 : 255);
        c.drawRoundRect(cancelBtn, 8 * d, 8 * d, cancelBg);
        c.drawRoundRect(okBtn, 8 * d, 8 * d, okBg);
        c.drawRoundRect(clearBtn, 8 * d, 8 * d, clearBg);
        c.drawText("Limpar área", clearBtn.centerX(), clearBtn.centerY() + 5 * d, clearText);
        c.drawText("Cancelar", cancelBtn.centerX(), cancelBtn.centerY() + 6 * d, text);
        c.drawText("OK", okBtn.centerX(), okBtn.centerY() + 6 * d, text);

        if (rect == null) {
            c.drawText("Arraste o dedo para marcar a área", w / 2f, 130 * d, hint);
        } else {
            c.drawText("Mova a área ou ajuste pelos cantos e bordas.", w / 2f, 130 * d, hint);
            c.drawText("Quando estiver certo, toque em OK.", w / 2f, 150 * d, hint);
        }
    }

    private int hit(float x, float y) {
        if (rect == null) return 0;
        float s = 28 * d;
        if (x < rect.left - s || x > rect.right + s || y < rect.top - s || y > rect.bottom + s) return 0;
        int m = 0;
        if (Math.abs(x - rect.left) <= s) m |= L;
        else if (Math.abs(x - rect.right) <= s) m |= R;
        if (Math.abs(y - rect.top) <= s) m |= T;
        else if (Math.abs(y - rect.bottom) <= s) m |= B;
        return m;
    }

    private float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        int W = getWidth(), H = getHeight();
        float min = 96 * d;

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (okBtn.contains(x, y)) { pressed = 1; return true; }
                if (cancelBtn.contains(x, y)) { pressed = 2; return true; }
                if (clearBtn.contains(x, y)) { pressed = 3; return true; }
                pressed = 0;
                lastX = x;
                lastY = y;
                mask = hit(x, y);
                if (mask != 0) {
                    mode = 3;
                } else if (rect != null && rect.contains(x, y)) {
                    mode = 2;
                } else {
                    mode = 1;
                    prev = rect == null ? null : new RectF(rect);
                    startX = clamp(x, 0, W);
                    startY = clamp(y, 0, H);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (pressed != 0) return true;
                float dx = x - lastX, dy = y - lastY;
                lastX = x;
                lastY = y;
                if (mode == 1) {
                    float cx = clamp(x, 0, W), cy = clamp(y, 0, H);
                    rect = new RectF(Math.min(startX, cx), Math.min(startY, cy),
                            Math.max(startX, cx), Math.max(startY, cy));
                } else if (mode == 2 && rect != null) {
                    float nl = clamp(rect.left + dx, 0, W - rect.width());
                    float nt = clamp(rect.top + dy, 0, H - rect.height());
                    rect.offsetTo(nl, nt);
                } else if (mode == 3 && rect != null) {
                    if ((mask & L) != 0) rect.left = clamp(rect.left + dx, 0, rect.right - min);
                    if ((mask & R) != 0) rect.right = clamp(rect.right + dx, rect.left + min, W);
                    if ((mask & T) != 0) rect.top = clamp(rect.top + dy, 0, rect.bottom - min);
                    if ((mask & B) != 0) rect.bottom = clamp(rect.bottom + dy, rect.top + min, H);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pressed != 0) {
                    int p = pressed;
                    pressed = 0;
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        if (p == 3 && clearBtn.contains(x, y)) {
                            rect = null;
                            prev = null;
                            mode = 0;
                            if (onClear != null) onClear.run();
                            invalidate();
                        } else if (p == 2 && cancelBtn.contains(x, y)) {
                            listener.onResult(null);
                        } else if (p == 1 && okBtn.contains(x, y) && rect != null) {
                            // bmp == null (gravação): devolve coordenadas da própria view
                            int bw = bmp == null ? W : bmp.getWidth();
                            int bh = bmp == null ? H : bmp.getHeight();
                            float kx = bw / (float) W;
                            float ky = bh / (float) H;
                            int l = Math.max(0, Math.round(rect.left * kx));
                            int t = Math.max(0, Math.round(rect.top * ky));
                            int r = Math.min(bw, Math.round(rect.right * kx));
                            int b = Math.min(bh, Math.round(rect.bottom * ky));
                            if (r - l >= 2 && b - t >= 2) listener.onResult(new Rect(l, t, r, b));
                        }
                    }
                    return true;
                }
                if (mode == 1 && rect != null && (rect.width() < 48 * d || rect.height() < 48 * d)) {
                    rect = prev; // toque simples: mantém a área anterior
                }
                mode = 0;
                invalidate();
                return true;

            default:
                return true;
        }
    }
}
