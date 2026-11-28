package br.screenshot.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Tela congelada em que o usuário arrasta o dedo para escolher a área. */
class SelectionView extends View {

    interface Listener {
        /** r em coordenadas do bitmap; null = cancelado. */
        void onResult(Rect r);
    }

    private final Bitmap bmp;
    private final Listener listener;
    private final float d;
    private final Paint dim = new Paint();
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cancel = new RectF();
    private float sx, sy, ex, ey;
    private boolean has;

    SelectionView(Context c, Bitmap bmp, Listener l) {
        super(c);
        this.bmp = bmp;
        this.listener = l;
        d = c.getResources().getDisplayMetrics().density;
        dim.setColor(0x99000000);
        border.setStyle(Paint.Style.STROKE);
        border.setColor(0xFF2196F3);
        border.setStrokeWidth(2 * d);
        text.setColor(0xFFFFFFFF);
        text.setTextSize(16 * d);
        text.setTextAlign(Paint.Align.CENTER);
        btnBg.setColor(0xCCD32F2F);
    }

    private RectF rect() {
        return new RectF(Math.min(sx, ex), Math.min(sy, ey), Math.max(sx, ex), Math.max(sy, ey));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        RectF dst = new RectF(0, 0, w, h);
        c.drawBitmap(bmp, null, dst, null);
        c.drawRect(0, 0, w, h, dim);
        if (has) {
            RectF r = rect();
            c.save();
            c.clipRect(r);
            c.drawBitmap(bmp, null, dst, null);
            c.restore();
            c.drawRect(r, border);
        } else {
            c.drawText("Arraste o dedo para definir a área (só uma vez)", w / 2f, 120 * d, text);
        }
        cancel.set(w - 126 * d, 48 * d, w - 16 * d, 92 * d);
        c.drawRoundRect(cancel, 8 * d, 8 * d, btnBg);
        c.drawText("Cancelar", cancel.centerX(), cancel.centerY() + 6 * d, text);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (cancel.contains(x, y)) {
                    listener.onResult(null);
                    return true;
                }
                sx = ex = x;
                sy = ey = y;
                has = false;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                ex = x;
                ey = y;
                has = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                ex = x;
                ey = y;
                RectF r = rect();
                if (r.width() < 24 * d || r.height() < 24 * d) {
                    has = false; // seleção minúscula: deixa tentar de novo
                    invalidate();
                    return true;
                }
                float kx = bmp.getWidth() / (float) getWidth();
                float ky = bmp.getHeight() / (float) getHeight();
                int l = Math.max(0, (int) (r.left * kx));
                int t = Math.max(0, (int) (r.top * ky));
                int rr = Math.min(bmp.getWidth(), (int) (r.right * kx));
                int b = Math.min(bmp.getHeight(), (int) (r.bottom * ky));
                if (rr - l < 2 || b - t < 2) {
                    has = false;
                    invalidate();
                    return true;
                }
                listener.onResult(new Rect(l, t, rr, b));
                return true;
            default:
                return true;
        }
    }
}
