package br.screenshot.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Botão flutuante redondo: azul (screenshot) ou vermelho (gravação). */
class FloatButtonView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean recordStyle;
    private boolean recording;

    FloatButtonView(Context c) {
        this(c, false);
    }

    FloatButtonView(Context c, boolean recordStyle) {
        super(c);
        this.recordStyle = recordStyle;
        float d = c.getResources().getDisplayMetrics().density;
        fill.setColor(recordStyle ? 0xB3B71C1C : 0xB32196F3);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0xFFFFFFFF);
        ring.setStrokeWidth(3 * d);
        dot.setColor(0xFFFFFFFF);
    }

    /** Durante a gravação o botão mostra um quadrado de "parar". */
    void setRecording(boolean r) {
        recording = r;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) / 2f - 2;
        c.drawCircle(cx, cy, r, fill);
        c.drawCircle(cx, cy, r * 0.62f, ring);
        if (recordStyle) {
            if (recording) {
                float s = r * 0.26f;
                c.drawRect(cx - s, cy - s, cx + s, cy + s, dot);
            } else {
                dot.setColor(0xFFFF5252);
                c.drawCircle(cx, cy, r * 0.34f, dot);
                dot.setColor(0xFFFFFFFF);
            }
        } else {
            c.drawCircle(cx, cy, r * 0.30f, dot);
        }
    }
}
