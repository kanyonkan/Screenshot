package br.screenshot.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Botão flutuante redondo (estilo obturador). */
class FloatButtonView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

    FloatButtonView(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        fill.setColor(0xB32196F3);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0xFFFFFFFF);
        ring.setStrokeWidth(3 * d);
        dot.setColor(0xFFFFFFFF);
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) / 2f - 2;
        c.drawCircle(cx, cy, r, fill);
        c.drawCircle(cx, cy, r * 0.62f, ring);
        c.drawCircle(cx, cy, r * 0.30f, dot);
    }
}
