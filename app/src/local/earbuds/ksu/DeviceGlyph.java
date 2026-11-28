package local.earbuds.ksu;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

final class DeviceGlyph extends View {
    enum Icon {
        BACK, PHONE, OFF, HEAR, ANC, SPACE_OFF, SPACE_FIXED, SPACE_HEAD,
        HAND, HEAD, WEAR, SETTINGS, RADIO, CASE
    }

    private final Icon icon;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);

    DeviceGlyph(Context context, Icon icon, int color) {
        super(context);
        this.icon = icon;
        pen.setColor(color);
        pen.setStrokeWidth(1.7f);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        float size = Math.min(getWidth(), getHeight()) / 24f;
        canvas.save();
        canvas.translate((getWidth() - 24 * size) / 2, (getHeight() - 24 * size) / 2);
        canvas.scale(size, size);
        pen.setStyle(Paint.Style.STROKE);
        switch (icon) {
            case BACK -> {
                canvas.drawLine(4, 12, 21, 12, pen);
                canvas.drawLine(4, 12, 11, 5, pen);
                canvas.drawLine(4, 12, 11, 19, pen);
            }
            case PHONE -> {
                canvas.drawRoundRect(6, 2, 18, 22, 2, 2, pen);
                canvas.drawLine(10, 19, 14, 19, pen);
            }
            case OFF, HEAR, ANC -> {
                if (icon == Icon.HEAR) {
                    pen.setPathEffect(new android.graphics.DashPathEffect(new float[]{0.6f, 2.4f}, 0));
                }
                canvas.drawArc(3, 3, 21, 21, 133, 285, false, pen);
                pen.setPathEffect(null);
                fillCircle(canvas, 12, 11, 3.5f);
                canvas.drawLine(9.5f, 12, 9.5f, 20, pen);
                if (icon == Icon.OFF) canvas.drawLine(3, 4, 21, 21, pen);
            }
            case SPACE_OFF, SPACE_FIXED, SPACE_HEAD -> {
                fillCircle(canvas, 12, 10.5f, 3.5f);
                fillBody(canvas, 12, 21);
                canvas.drawArc(1, 6, 8, 16, 92, 176, false, pen);
                canvas.drawArc(16, 6, 23, 16, -88, 176, false, pen);
                if (icon != Icon.SPACE_OFF) canvas.drawArc(8, 0.5f, 16, 5, 10, 160, false, pen);
                if (icon == Icon.SPACE_HEAD) canvas.drawLine(19, 19, 21, 20.5f, pen);
            }
            case HAND -> {
                canvas.drawCircle(10, 7, 5, pen);
                pen.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(8, 6, 12, 18, 2, 2, pen);
                canvas.drawRoundRect(7, 13, 19, 22, 4, 4, pen);
            }
            case HEAD -> {
                canvas.drawArc(4, 2, 20, 18, 158, 224, false, pen);
                fillCircle(canvas, 12, 10, 4.5f);
                fillBody(canvas, 12, 22);
            }
            case WEAR -> {
                canvas.drawArc(1, 5, 7, 17, 109, 140, false, pen);
                canvas.drawArc(4, 7, 10, 15, 110, 140, false, pen);
                fillCircle(canvas, 14, 9, 5.5f);
                pen.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(10, 9, 15, 21, 2.5f, 2.5f, pen);
            }
            case SETTINGS -> {
                canvas.drawCircle(12, 12, 6, pen);
                canvas.drawCircle(12, 12, 2, pen);
                for (int i = 0; i < 8; i++) {
                    canvas.drawLine(12, 4, 12, 6, pen);
                    canvas.rotate(45, 12, 12);
                }
            }
            case RADIO -> {
                pen.setStrokeWidth(5);
                canvas.drawCircle(12, 12, 8, pen);
            }
            case CASE -> {
                canvas.drawRoundRect(4, 5, 20, 20, 6, 6, pen);
                canvas.drawLine(5, 11, 19, 11, pen);
            }
        }
        canvas.restore();
    }

    private void fillCircle(Canvas canvas, float x, float y, float radius) {
        pen.setStyle(Paint.Style.FILL);
        canvas.drawCircle(x, y, radius, pen);
        pen.setStyle(Paint.Style.STROKE);
    }

    private void fillBody(Canvas canvas, float x, float y) {
        pen.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(x - 7, y - 6, x + 7, y, 3, 3, pen);
        pen.setStyle(Paint.Style.STROKE);
    }
}
