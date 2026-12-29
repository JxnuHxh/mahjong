package com.jxnuhxh.mahjong;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

import java.util.Random;

public final class Shenzhen {
    private static final Shader.TileMode CLAMP = Shader.TileMode.CLAMP;
    private final Canvas c;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Random rng = new Random(518000);

    private Shenzhen(Canvas canvas) { c = canvas; }

    public static void draw(Canvas c) { new Shenzhen(c).scene(); }

    private void wash(Shader shader, int top, int bottom) {
        p.setColor(0xffffffff);
        p.setShader(shader);
        c.drawRect(-220, top, 1500, bottom, p);
        p.setShader(null);
    }

    private void line(float x, float y, float u, float v, float width, int color) {
        p.setStrokeWidth(width);
        p.setColor(color);
        c.drawLine(x, y, u, v, p);
    }

    private void shape(int color, float... xy) {
        path.rewind();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        path.close();
        p.setColor(color);
        c.drawPath(path, p);
    }

    private void scene() {
        wash(new LinearGradient(0, 0, 0, 452, new int[]{0xff020e21, 0xff063055, 0xff129296},
                new float[]{0, .59f, 1}, CLAMP), 0, 452);
        wash(new RadialGradient(330, 365, 365, 0xb441f5e6, 0x002f9edc, CLAMP), 0, 452);
        for (int i = 0; i < 90; i++) {
            p.setColor(i % 6 == 0 ? 0xb2ffe1a7 : 0x7893ebe9);
            c.drawCircle(rng.nextInt(1080) - 220, rng.nextInt(300), rng.nextFloat() + .3f, p);
        }
        blocks(0xff167281, 130);
        blocks(0xff0a4362, 166);
        landmarks();
        blocks(0xff062543, 72);
        wash(new LinearGradient(0, 452, 0, 696, 0xff09546b, 0xff031225, CLAMP), 452, 720);
        for (int x : new int[]{113, 327, 518, 633}) {
            wash(new RadialGradient(x, 462, 94, 0x7320dedc, 0x0020dedc, CLAMP), 452, 558);
            for (int i = 0; i < 61; i++) {
                float y = 454 + i * 2.4f, u = x + rng.nextInt(42) - 21;
                line(u - 10, y, u + rng.nextInt(22), y, 2, i % 7 == 0 ? 0x88ffe8a6 : 0x6647f9ff);
            }
        }
        line(-220, 452, 1500, 452, 2, 0xff5ffbde);
        for (int x = -205; x < 1060; x += 29) {
            int tint = rng.nextInt(5) == 0 ? 0x63ffae56 : 0x493cebe6;
            for (int i = 0; i < 16; i++) {
                float d = rng.nextFloat();
                float y = 454 + d * d * 157, u = x + (rng.nextFloat() - .5f) * (12 + 40 * d);
                line(u, y, u + 3 + rng.nextInt(23), y, 1.8f - d, tint);
            }
        }
        bridge();
        wash(new LinearGradient(0, 510, 0, 705, 0x0004192b, 0xe0031021, CLAMP), 510, 720);
        wash(new LinearGradient(536, 0, 795, 0, 0x0005172b, 0xed031327, CLAMP), 0, 720);
    }

    private void blocks(int color, int height) {
        for (int x = -220; x < 1500; ) {
            int w = 12 + rng.nextInt(33), y = 432 - rng.nextInt(height);
            p.setColor(color);
            c.drawRect(x, y, x + w, 452, p);
            line(x, y, x + w, y, 2, 0x8844dad5);
            line(x + 2, y, x + 2, 451, 2, 0x770582bc);
            for (int j = y + 7; j < 450; j += 8) {
                int u = x + 3 + rng.nextInt(w - 8);
                line(u, j, u + 5, j, 2, rng.nextInt(5) == 0 ? 0xccffbc6e : 0x9967dee5);
            }
            x += w + rng.nextInt(6);
        }
    }

    private void landmarks() {
        // Ping An Finance Centre
        wash(new RadialGradient(327, 93, 67, 0x813eeaff, 0x000ab8fc, CLAMP), 0, 165);
        wash(new RadialGradient(518, 226, 90, 0x7076fff1, 0x000ab8fc, CLAMP), 136, 316);
        for (int s = -1; s <= 1; s += 2) {
            shape(s < 0 ? 0xff103862 : 0xff06587b, 327,90, 327+s*26,158, 327+s*43,451, 327,451);
            for (int i = 1; i <= 6; i++) {
                line(327+s*i*4, 92+i*11, 327+s*i*7, 451, i%3 == 0 ? 3 : 1,
                        i%3 == 0 ? 0xff7afdf4 : 0xff229fb6);
            }
            line(327, 90, 327+s*25, 158, 2, 0xffdefff8);
            line(327+s*25, 158, 327, 202, 1.5f, 0xff5ee7ef);
        }
        for (int y = 193; y < 422; y += 9) {
            int w = 11 + (y - 193) / 23;
            line(327-w, y, 327+w, y, 2, y%5 == 0 ? 0xccffcb76 : 0x8834b4e7);
        }
        line(327, 90, 327, 408, 2, 0xffb7fffe);
        // China Resources Tower
        path.rewind();
        path.moveTo(518, 207);
        path.quadTo(449, 302, 469, 451);
        path.lineTo(567, 451);
        path.quadTo(587, 302, 518, 207);
        int save = c.save();
        c.clipPath(path);
        wash(new LinearGradient(467, 0, 568, 0, new int[]{0xff061f52, 0xff0e91b3, 0xff092a62},
                null, CLAMP), 206, 452);
        for (int x = 360; x < 675; x += 16) {
            line(x, 207, x + 86, 452, 1.3f, 0xc880f0ff);
            line(x, 207, x - 86, 452, 1.3f, 0x994fddfb);
        }
        c.restoreToCount(save);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(0xff76fff1);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void bridge() {
        for (int x = -210; x < 900; x += 60) {
            line(x, 495, x, 528, 7, 0xff06233b);
            line(x, 495, x, 524, 1, 0xff2da6b4);
        }
        for (int x = 113; x <= 633; x += 520) {
            int tip = x == 113 ? 274 : 342;
            for (int s = -1; s <= 1; s += 2) {
                for (int i = 1; i <= 11; i++) {
                    line(x, tip + i*6, x+s*i*18, 491, 1.3f, 0xb8a9ebee);
                }
                shape(0xff073451, x,tip, x+s*27,534, x+s*13,534);
                line(x, tip, x+s*27, 532, 3, 0xff48efe4);
            }
            line(x, tip, x, tip+61, 5, 0xffe0fff9);
        }
        line(-220, 496, 945, 496, 10, 0xff041c36);
        line(-220, 490, 945, 490, 3, 0xffffaf67);
        line(-220, 500, 945, 500, 2, 0xff3ef4ef);
        for (int x = -220; x < 940; x += 19) line(x, 485, x, 489, 2, 0xffffdfa0);
    }
}
