package com.jxnuhxh.mahjong;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;

public final class Tiles {
    private Tiles() {}

    private static final String[] NUMBERS = {"一", "二", "三", "四", "五", "六", "七", "八", "九"};
    private static final Paint INK = color(0xff18283b), BLUE = color(0xff163e83);
    private static final Paint RED = color(0xffcb2420), GREEN = color(0xff00734e);
    private static final Paint CREAM = color(0xfffff9e8), GOLD = color(0xffe5a339);
    private static final Paint SHADOW = color(0x65001012), RIM = color(0xffb7a584);
    private static final Paint EDGE = gradient(0xfff5ebce, 0xffd4c29f);
    private static final Paint FACE = gradient(0xfffffff9, 0xfff7efd9);
    private static final Paint BACK = gradient(0xff20a992, 0xff00635e);
    private static final Paint MINT = color(0xff83d8bb), GLEAM = color(0x66ffffff);
    private static final Paint NUMBER = text(INK, 54), WAN = text(RED, 57), ZHONG = text(RED, 90);
    private static final Paint DOT_RANK = text(BLUE, 29), BAMBOO_RANK = text(GREEN, 29);

    private static Paint color(int argb) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(argb);
        return p;
    }

    private static Paint gradient(int top, int bottom) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 25, 124, top, bottom, Shader.TileMode.CLAMP));
        return p;
    }

    private static Paint text(Paint ink, int size) {
        Paint p = new Paint(ink);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        return p;
    }

    public static void draw(Canvas c, int tile, float x, float y, float w, float h) {
        int save = c.save();
        try {
            c.translate(x, y);
            c.scale(w / 100f, h / 136f);
            // The face is 124 units tall. The foot and shadow share the last 12.
            c.drawRoundRect(2, 6, 100, 136, 11, 11, SHADOW);
            c.drawRoundRect(1, 1, 99, 133, 10, 10, RIM);
            c.drawRoundRect(2, 1, 98, 131, 9, 9, EDGE);
            c.drawRoundRect(1, 0, 99, 124, 10, 10, CREAM);
            c.drawRoundRect(3, 2, 97, 122, 8, 8, FACE);
            if (tile < 0) {
                c.drawRoundRect(4, 3, 96, 121, 8, 8, BACK);
                c.drawRoundRect(9, 8, 91, 116, 6, 6, MINT);
                c.drawRoundRect(11, 10, 89, 114, 5, 5, BACK);
                for (int i = 0; i < 8; i++) {
                    c.drawOval(46, 33, 54, 57, MINT);
                    c.rotate(45, 50, 62);
                }
                c.drawCircle(50, 62, 5, CREAM);
            } else if (tile < 9) {
                c.drawText(NUMBERS[tile], 50, 52, NUMBER);
                c.drawText("萬", 50, 111, WAN);
            } else if (tile < 27) {
                boolean dots = tile < 18;
                int rank = tile % 9 + 1;
                c.drawText(Integer.toString(rank), 17, 27, dots ? DOT_RANK : BAMBOO_RANK);
                c.translate(6, 23);
                c.scale(.9f, .80f);
                if (dots) circles(c, rank);
                else bamboo(c, rank);
            } else {
                c.drawText("中", 50, 96, ZHONG);
            }
        } finally {
            c.restoreToCount(save);
        }
    }

    private static void dot(Canvas c, int x, int y, int r, Paint ink) {
        c.drawCircle(x, y, r, ink);
        c.drawCircle(x, y, r * .62f, CREAM);
        c.drawCircle(x, y, r * .37f, ink);
    }

    private static void circles(Canvas c, int n) {
        if (n == 1) {
            c.drawCircle(50, 62, 40, BLUE);
            c.drawCircle(50, 62, 35, CREAM);
            for (int i = 0; i < 12; i++) {
                c.drawOval(45, 29, 55, 46, GREEN);
                c.rotate(30, 50, 62);
            }
            dot(c, 50, 62, 15, RED);
        } else if (n == 2) {
            dot(c, 50, 36, 21, GREEN);
            dot(c, 50, 88, 21, BLUE);
        } else if (n == 3) {
            dot(c, 25, 29, 16, BLUE);
            dot(c, 50, 62, 16, RED);
            dot(c, 75, 95, 16, GREEN);
        } else if (n <= 5) {
            int r = n == 4 ? 17 : 15;
            dot(c, 27, 34, r, BLUE);
            dot(c, 73, 34, r, GREEN);
            dot(c, 27, 90, r, GREEN);
            dot(c, 73, 90, r, BLUE);
            if (n == 5) dot(c, 50, 62, r, RED);
        } else if (n == 6) {
            for (int x = 31; x <= 69; x += 38) {
                dot(c, x, 28, 15, GREEN);
                dot(c, x, 62, 15, RED);
                dot(c, x, 96, 15, RED);
            }
        } else if (n == 7) {
            for (int i = 0; i < 3; i++) dot(c, 23 + i * 27, 21 + i * 11, 12, GREEN);
            for (int x = 31; x <= 69; x += 38) {
                dot(c, x, 73, 12, RED);
                dot(c, x, 101, 12, RED);
            }
        } else if (n == 8) {
            for (int y = 20; y <= 104; y += 28) {
                dot(c, 31, y, 12, BLUE);
                dot(c, 69, y, 12, BLUE);
            }
        } else {
            for (int x = 22; x <= 78; x += 28) {
                dot(c, x, 29, 12, BLUE);
                dot(c, x, 62, 12, RED);
                dot(c, x, 95, 12, GREEN);
            }
        }
    }

    private static void stick(Canvas c, int x, int y, int half, Paint ink) {
        c.drawRoundRect(x - 5, y - half, x + 5, y + half, 3, 3, ink);
        c.drawRoundRect(x - 3, y - half, x - 1, y + half, 1, 1, GLEAM);
        for (int dy = 2 - half; dy < half; dy += half - 2) {
            c.drawRoundRect(x - 7, y + dy - 2, x + 7, y + dy + 2, 2, 2, ink);
        }
    }

    private static void bamboo(Canvas c, int n) {
        if (n == 1) {
            // A sparrow with long tail feathers perched on a bamboo stem.
            c.drawRoundRect(16, 96, 84, 102, 3, 3, GREEN);
            c.drawRect(44, 76, 49, 97, GOLD);
            c.drawRect(55, 76, 60, 97, GOLD);
            c.drawOval(16, 30, 42, 38, GOLD);
            c.drawOval(29, 29, 72, 85, GREEN);
            c.drawCircle(41, 32, 16, RED);
            c.drawCircle(36, 30, 6, CREAM);
            c.drawCircle(35, 30, 3, INK);
            c.rotate(-34, 56, 62);
            c.drawOval(50, 56, 65, 119, BLUE);
            c.drawOval(39, 41, 73, 84, CREAM);
            c.drawOval(42, 44, 71, 83, BLUE);
            c.drawOval(50, 49, 61, 75, MINT);
        } else if (n == 2) {
            stick(c, 50, 36, 20, GREEN);
            stick(c, 50, 88, 20, GREEN);
        } else if (n <= 6) {
            if (n == 3) stick(c, 50, 36, 20, GREEN);
            if (n == 5) stick(c, 50, 62, 20, RED);
            for (int x = 24; x <= 76; x += n == 6 ? 26 : 52) {
                if (n >= 4) stick(c, x, 36, 20, GREEN);
                stick(c, x, 88, 20, GREEN);
            }
        } else if (n == 8) {
            // 外四条立住，内四条向心收拢，小牌也能看清每一节。
            for (int i = 0; i < 2; i++) {
                stick(c, 15, 36, 20, GREEN);
                stick(c, 85, 36, 20, GREEN);
                for (int side = -1; side <= 1; side += 2) {
                    c.save();
                    c.translate(50+side*13, 36);
                    c.rotate(side*13);
                    stick(c, 0, 0, 19, BLUE);
                    c.restore();
                }
                c.rotate(180, 50, 62);
            }
        } else {
            if (n == 7) stick(c, 50, 28, 14, RED);
            for (int x = 22; x <= 78; x += 28) {
                Paint ink = n == 9 && x == 50 ? RED : GREEN;
                if (n == 9) stick(c, x, 28, 14, ink);
                stick(c, x, 62, 14, ink);
                stick(c, x, 96, 14, ink);
            }
        }
    }
}
