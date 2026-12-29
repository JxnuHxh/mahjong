package com.jxnuhxh.mahjong;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

final class TurnLight {
    private static final Rect FAN = new Rect(0, 0, 256, 208);
    private static final Rect TIPS = new Rect(0, 212, 256, 260);
    private static final Rect GLOW = new Rect(0, 264, 256, 328);
    private static final Bitmap atlas = makeAtlas();
    private static final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private static final RectF dst = new RectF();

    private TurnLight() {}

    // 渐变、弧线和光点只在内存位图上绘制一次。各区之间留 4 像素，避免缩放串色。
    private static Bitmap makeAtlas() {
        Bitmap image = Bitmap.createBitmap(256, GLOW.bottom, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(image);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.translate(128, 0);
        p.setShader(new RadialGradient(0, 0, 205,
                new int[]{0x00ffd269, 0x1effdd7e, 0x64ffcc56, 0xaeffec94, 0x00ffcc56},
                new float[]{0, .28f, .84f, .96f, 1}, Shader.TileMode.CLAMP));
        p.setAlpha(220);
        c.drawArc(-205, -205, 205, 205, 54, 72, true, p);
        p.setShader(null);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -6; i <= 6; i++) {
            double a = Math.toRadians(i * 6);
            float x = (float) Math.sin(a), y = (float) Math.cos(a);
            int start = i % 2 == 0 ? 60 : 103;
            p.setColor(Math.abs(i) == 6 ? 0xafffe794 : 0x55fff7c9);
            p.setStrokeWidth(Math.abs(i) == 6 ? 2.5f : 1.2f);
            c.drawLine(start*x, start*y, 198*x, 198*y, p);
            p.setColor(0xfffffbdb);
            c.drawCircle(198*x, TIPS.top + 198*y - 156, 2.5f, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(13);
        p.setColor(0x49ffc34e);
        c.drawArc(-198, -198, 198, 198, 54, 72, false, p);
        p.setStrokeWidth(4);
        p.setColor(0xffffdf87);
        c.drawArc(-198, -198, 198, 198, 54, 72, false, p);
        c.translate(0, GLOW.centerY());
        c.scale(4, 1);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(0, 0, 32,
                new int[]{0xfffff4ba, 0x80ffdc58, 0x00ffa32c}, null, Shader.TileMode.CLAMP));
        c.drawRect(-32, -32, 32, 32, p);
        return image;
    }

    private static void glow(Canvas c, float x, float y, float w, float h) {
        dst.set(x-w, y-h, x+w, y+h);
        c.drawBitmap(atlas, GLOW, dst, paint);
    }

    static void illuminate(Canvas c, int relative, int elapsed) {
        if (relative < 0 || relative > 3) return;
        float t = Math.min(1, Math.max(0, elapsed / 520f));
        float reach = 1 - (1-t)*(1-t);
        float pulse = Math.max(0, 1 - Math.abs(elapsed-400) / 460f);
        float sy = .35f + .65f*reach, half = 128*sy*(.62f + .38f*reach);
        int save = c.save();
        c.translate(640, 295);
        c.rotate(-90 * relative);
        paint.setAlpha(255);
        dst.set(-half, 0, half, 208*sy);
        c.drawBitmap(atlas, FAN, dst, paint);
        if (t < 1) {
            dst.set(-half, 156*sy, half, 204*sy);
            c.drawBitmap(atlas, TIPS, dst, paint);
        }
        paint.setAlpha((int) (158 + 90*pulse));
        glow(c, 0, 198*sy, 122*sy, 19 + 30*pulse);
        if (relative == 0) glow(c, 0, 284, 280 + 195*reach, 26 + 22*pulse);
        else if (relative == 2) glow(c, 0, 216, 84, 7 + 6*pulse);
        else glow(c, relative == 1 ? 37 : -37, 436, 38, 7 + 6*pulse);
        c.restoreToCount(save);
    }
}
