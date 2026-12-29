package com.jxnuhxh.mahjong;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

// 四个座位分别用荔枝、白鹭、海豚和簕杜鹃。牌桌和聊天共用小图。
final class Avatar {
    private static final Bitmap[] faces = new Bitmap[4];
    private static final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    static void draw(Canvas c, int seat, float x, float y, float r) {
        c.drawBitmap(image(seat), null, new RectF(x-r, y-r, x+r, y+r), ink);
    }

    static Bitmap image(int seat) {
        if (faces[seat] != null) return faces[seat];
        Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.translate(64, 64);
        ink.setColor(0xffffe6ac);
        c.drawCircle(0, 0, 64, ink);
        ink.setColor(new int[]{0xff853048, 0xffc76a1d, 0xff1550a2, 0xff622b89}[seat]);
        c.drawCircle(0, 0, 59, ink);
        if (seat == 0) {
            ink.setColor(0xffff534b);
            c.drawCircle(0, 8, 44, ink);
            ink.setColor(0xff96ed7e);
            c.rotate(-25);
            c.drawOval(-8,-44,40,-23,ink);
            c.rotate(25);
            ink.setColor(0xff25bf89);
            c.drawOval(-36,-41,2,-27,ink);
        } else if (seat == 1) {
            ink.setColor(0xfffffae5);
            c.drawOval(-40,-40,39,50,ink);
            c.drawOval(-20,-39,30,-21,ink);
            ink.setColor(0xffffac26);
            c.drawOval(-16,7,16,25,ink);
        } else if (seat == 2) {
            ink.setColor(0xff50dfff);
            c.drawOval(-41,-32,41,45,ink);
            c.drawOval(-6,-49,12,-15,ink);
            c.drawOval(-52,4,52,24,ink);
            ink.setColor(0xffecffff);
            c.drawOval(-32,9,32,41,ink);
        } else {
            ink.setColor(0xffff61aa);
            for (int i=0; i<6; i++) {
                c.drawOval(-21,-53,21,0,ink);
                c.rotate(60);
            }
            ink.setColor(0xffffdb8f);
            c.drawCircle(0,0,30,ink);
        }
        for (int x : new int[]{-16, 16}) {
            ink.setColor(0xff122940);
            c.drawOval(x-5,-7,x+5,7,ink);
            ink.setColor(0xffffffff);
            c.drawCircle(x-1,-3,2,ink);
            ink.setColor(0x99ff8777);
            c.drawOval(x*1.5f-6,8,x*1.5f+6,14,ink);
        }
        ink.setColor(0xff442336);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(4);
        c.drawArc(-9,4,9,18,10,160,false,ink);
        ink.setStyle(Paint.Style.FILL);
        faces[seat] = b;
        return b;
    }
}
